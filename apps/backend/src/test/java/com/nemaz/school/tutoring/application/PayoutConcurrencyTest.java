package com.nemaz.school.tutoring.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.support.DatabaseAdmin;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutCreateRequest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * No double spending (M49, docs 6.5): the available balance is read under the tutor's wallet lock, which every debit of it takes too.
 * Two requests racing for the same money: exactly one wins (the other meets the open request). A refund after release racing a request:
 * the request waits for the reversal's transaction and sees it, so it cannot take money that is no longer there.
 */
@IntegrationTest
class PayoutConcurrencyTest {

	private static final String METHOD = "M49_RACE_BANK";

	@Autowired
	Payouts payouts;

	@Autowired
	TutorWallet wallet;

	@Autowired
	BookingStore bookings;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	DatabaseAdmin databaseAdmin;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	Personas personas;

	private UUID tutor;

	private UUID account;

	private UUID booking;

	@BeforeEach
	void tutorWithMoney() {
		Persona p = this.personas.newUser("payout-race-tutor");
		this.tutor = p.userId();
		this.jdbc.update("""
				insert into tutor_profiles (user_id, country_code, headline, bio, adult_confirmed_at, verification_status, verified_at, listing_status, listing_content_rev)
				values (?, 'ET', 'Maths', 'Maths lessons', now(), 'VERIFIED', now(), 'LISTED', 1)""", this.tutor);
		this.jdbc.update("insert into tutor_payout_methods (code, country_code, kind, name) values (?, 'ET', 'BANK', 'Race bank') on conflict do nothing", METHOD);
		this.account = Ids.newId();
		UUID verifier = this.personas.newUser("payout-race-verifier").userId();
		this.jdbc.update("""
				insert into tutor_payout_accounts (id, tutor_id, method_code, country_code, holder_name, account_envelope, account_last4, status, verified_by, verified_at)
				values (?, ?, ?, 'ET', 'Race Tutor', 'v1.test.nonce.sealed-number-placeholder', '0000', 'VERIFIED', ?, now())""", this.account, this.tutor,
				METHOD, verifier);
		this.booking = Ids.newId();
		Instant start = Instant.parse("2026-02-02T10:00:00Z");
		this.jdbc.update("""
				insert into tutoring_bookings (id, tutor_id, media_format, starts_at, ends_at, time_zone, buffer_minutes, duration_minutes, price_minor,
				                               currency_code, country_code, status, hold_expires_at)
				values (?, ?, 'VIDEO', ?, ?, 'UTC', 0, 60, 10000, 'ETB', 'ET', 'HELD', ?)""", this.booking, this.tutor, Timestamp.from(start),
				Timestamp.from(start.plusSeconds(3600)), Timestamp.from(start.minusSeconds(60)));
		this.jdbc.update("""
				insert into tutor_wallet_entries (tutor_id, booking_id, entry_type, amount_minor, currency_code, created_at)
				values (?, ?, 'EARNING_PENDING', 10000, 'ETB', now()), (?, ?, 'EARNING_RELEASED', 10000, 'ETB', now())""", this.tutor, this.booking,
				this.tutor, this.booking);
	}

	@AfterEach
	void wipe() {
		this.databaseAdmin.withoutTriggers((admin) -> {
			admin.update("delete from tutor_wallet_entries where tutor_id = ?", this.tutor);
			admin.update("delete from tutor_payout_requests where tutor_id = ?", this.tutor);
			admin.update("delete from tutor_payout_accounts where tutor_id = ?", this.tutor);
			admin.update("delete from tutoring_bookings where tutor_id = ?", this.tutor);
			admin.update("delete from tutor_profiles where user_id = ?", this.tutor);
		});
	}

	private CurrentUser me() {
		return new CurrentUser(this.tutor, Ids.newId(), Locale.ENGLISH, List.of());
	}

	private String attempt(long amount) {
		try {
			this.payouts.request(me(), new PayoutCreateRequest(this.account, amount, "ETB"));
			return "OK";
		}
		catch (ApiException ex) {
			return ex.code();
		}
	}

	@Test
	void twoRequestsRacingForTheSameMoneyExactlyOneWins() throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<String>> results = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				results.add(pool.submit(() -> {
					go.await();
					return attempt(10_000);
				}));
			}
			go.countDown();
			List<String> outcomes = new ArrayList<>();
			for (Future<String> f : results) {
				outcomes.add(f.get(30, TimeUnit.SECONDS));
			}
			assertThat(outcomes).filteredOn("OK"::equals).hasSize(1);
			assertThat(outcomes).filteredOn((o) -> !"OK".equals(o)).allMatch("tutoring.payout_open_exists"::equals);
			assertThat(this.jdbc.queryForObject("select count(*) from tutor_payout_requests where tutor_id = ?", Integer.class, this.tutor)).isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void aRequestRacingARefundAfterReleaseWaitsForItAndSeesTheMoneyGone() throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch reversed = new CountDownLatch(1);
			// the refund's transaction writes the reversal (taking the wallet lock) and stays open a while before it commits
			Future<?> refund = pool.submit(() -> this.tx.executeWithoutResult((status) -> {
				this.wallet.reverse(this.bookings.find(this.booking, true).orElseThrow(), Instant.now());
				reversed.countDown();
				try {
					Thread.sleep(800);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}));
			assertThat(reversed.await(20, TimeUnit.SECONDS)).isTrue();
			// started while the reversal is not committed: without the lock it would read 10,000 available and win
			Future<String> request = pool.submit(() -> attempt(10_000));
			refund.get(30, TimeUnit.SECONDS);
			assertThat(request.get(30, TimeUnit.SECONDS)).isEqualTo("tutoring.payout_exceeds_balance");
			assertThat(this.jdbc.queryForObject("select count(*) from tutor_payout_requests where tutor_id = ?", Integer.class, this.tutor)).isZero();
			assertThat(this.wallet.available(this.tutor, "ETB")).isZero();
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void aWithdrawalRacingTheFirstApprovalHasExactlyOneWinner() throws Exception {
		for (int round = 0; round < 5; round++) {
			CurrentUser finance = new CurrentUser(this.personas.newUser("payout-race-finance-" + round).userId(), Ids.newId(), Locale.ENGLISH, List.of());
			UUID id = this.payouts.request(me(), new PayoutCreateRequest(this.account, 10_000L, "ETB")).id();
			ExecutorService pool = Executors.newFixedThreadPool(2);
			try {
				CountDownLatch go = new CountDownLatch(1);
				Future<String> withdraw = pool.submit(() -> {
					go.await();
					try {
						this.payouts.withdraw(me(), id);
						return "OK";
					}
					catch (ApiException ex) {
						return ex.code();
					}
				});
				Future<String> approve = pool.submit(() -> {
					go.await();
					try {
						this.payouts.approve(finance, id);
						return "OK";
					}
					catch (ApiException ex) {
						return ex.code();
					}
				});
				go.countDown();
				String w = withdraw.get(30, TimeUnit.SECONDS);
				String a = approve.get(30, TimeUnit.SECONDS);
				String status = this.jdbc.queryForObject("select status from tutor_payout_requests where id = ?", String.class, id);
				if ("OK".equals(w)) {
					assertThat(a).isEqualTo("tutoring.payout_invalid_state");
					assertThat(status).isEqualTo("WITHDRAWN");
				}
				else {
					assertThat(w).isEqualTo("tutoring.payout_invalid_state");
					assertThat(a).isEqualTo("OK");
					assertThat(status).isEqualTo("APPROVED");
				}
			}
			finally {
				pool.shutdownNow();
			}
			// make room for the next round: finance rejects an approved one
			if ("APPROVED".equals(this.jdbc.queryForObject("select status from tutor_payout_requests where id = ?", String.class, id))) {
				this.payouts.reject(finance, id, PayoutModels.PayoutRejectReason.NOT_TRANSFERRED);
			}
		}
	}

}
