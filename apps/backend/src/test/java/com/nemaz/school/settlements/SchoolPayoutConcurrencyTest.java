package com.nemaz.school.settlements;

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
import com.nemaz.school.settlements.application.SchoolPayouts;
import com.nemaz.school.settlements.application.SettlementModels.PayoutCreateRequest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No double spending (D46): one open payout per school (the database's partial unique index decides a race) and every decision takes the
 * school's settlement lock, which a reversal takes too. Four payouts racing for the same money: exactly one is created. A reversal racing the
 * approval: the approval waits for the reversal's transaction and sees the money gone. Two second approvals racing: exactly one is recorded.
 */
@IntegrationTest
class SchoolPayoutConcurrencyTest extends SettlementTestSupport {

	@Autowired
	SchoolPayouts payouts;

	private static CurrentUser as(UUID user) {
		return new CurrentUser(user, Ids.newId(), Locale.ENGLISH, List.of());
	}

	private String attempt(java.util.concurrent.Callable<?> call) {
		try {
			call.call();
			return "OK";
		}
		catch (ApiException ex) {
			return ex.code();
		}
		catch (Exception ex) {
			return ex.getClass().getSimpleName();
		}
	}

	@Test
	void fourPayoutsRacingForTheSameMoneyExactlyOneIsCreated() throws Exception {
		Sx s = school("Settle race school");
		verifiedAccount(s);
		available(s, 10_000);
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<String>> results = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				UUID financeUser = finance("settle-race-f" + i).userId();
				results.add(pool.submit(() -> {
					go.await();
					return attempt(() -> this.payouts.create(as(financeUser), new PayoutCreateRequest(s.schoolId(), null)));
				}));
			}
			go.countDown();
			List<String> outcomes = new ArrayList<>();
			for (Future<String> f : results) {
				outcomes.add(f.get(30, TimeUnit.SECONDS));
			}
			assertThat(outcomes).filteredOn("OK"::equals).hasSize(1);
			assertThat(outcomes).filteredOn((o) -> !"OK".equals(o)).allMatch("settlement.payout_open_exists"::equals);
			assertThat(count("select count(*) from school_payouts where school_id = ?", s.schoolId())).isEqualTo(1);
			assertThat(count("select count(*) from school_payout_lines where school_id = ?", s.schoolId())).isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void twoSecondApprovalsRacingExactlyOneIsRecorded() throws Exception {
		Sx s = school("Settle race second school");
		verifiedAccount(s);
		available(s, 10_000);
		UUID creator = finance("settle-race2-creator").userId();
		UUID payout = this.payouts.create(as(creator), new PayoutCreateRequest(s.schoolId(), null)).id();
		this.payouts.approve(as(creator), payout);
		ExecutorService pool = Executors.newFixedThreadPool(3);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<String>> results = new ArrayList<>();
			for (int i = 0; i < 3; i++) {
				UUID financeUser = finance("settle-race2-f" + i).userId();
				results.add(pool.submit(() -> {
					go.await();
					return attempt(() -> this.payouts.secondApprove(as(financeUser), payout));
				}));
			}
			go.countDown();
			List<String> outcomes = new ArrayList<>();
			for (Future<String> f : results) {
				outcomes.add(f.get(30, TimeUnit.SECONDS));
			}
			assertThat(outcomes).filteredOn("OK"::equals).hasSize(1);
			assertThat(outcomes).filteredOn((o) -> !"OK".equals(o)).allMatch("settlement.payout_invalid_state"::equals);
			assertThat(this.jdbc.queryForObject("select status from school_payouts where id = ?", String.class, payout)).isEqualTo("APPROVED");
			assertThat(count("select count(*) from audit_logs where action = 'settlements.payout.second_approve' and target_id = ?", payout)).isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void anApprovalRacingAReversalWaitsForItAndSeesTheMoneyGone() throws Exception {
		Sx s = school("Settle race reversal school");
		verifiedAccount(s);
		UUID payment = available(s, 10_000);
		UUID financeUser = finance("settle-race-approver").userId();
		UUID payout = this.payouts.create(as(financeUser), new PayoutCreateRequest(s.schoolId(), null)).id();
		this.jdbc.update("update payments set status = 'REVERSED' where id = ?", payment);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch reversed = new CountDownLatch(1);
			// the reversal's transaction takes the school's lock, writes the reversal and stays open a while before it commits
			Future<?> reversal = pool.submit(() -> this.tx.executeWithoutResult((status) -> {
				assertThat(this.ledger.reverse(payment)).isTrue();
				reversed.countDown();
				try {
					Thread.sleep(800);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}));
			assertThat(reversed.await(20, TimeUnit.SECONDS)).isTrue();
			// started while the reversal is not committed: without the lock it would read 10,000 available and approve
			Future<String> approval = pool.submit(() -> attempt(() -> this.payouts.approve(as(financeUser), payout)));
			reversal.get(30, TimeUnit.SECONDS);
			assertThat(approval.get(30, TimeUnit.SECONDS)).isEqualTo("settlement.payout_exceeds_balance");
			assertThat(this.jdbc.queryForObject("select status from school_payouts where id = ?", String.class, payout)).isEqualTo("CREATED");
		}
		finally {
			pool.shutdownNow();
		}
	}

}
