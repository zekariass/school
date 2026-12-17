package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.BookingModels.DisputeReason;
import com.nemaz.school.tutoring.application.BookingModels.DisputeRequest;
import com.nemaz.school.tutoring.application.BookingModels.PlatformRefundReason;
import com.nemaz.school.tutoring.application.GroupDisputes;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutCreateRequest;
import com.nemaz.school.tutoring.application.Payouts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * M47c money under concurrency: a dispute waits for the settlement of its session (the section's row lock) and then sees it; the release job
 * waits for a refund decided under the enrolment's row lock and then sees the reversal (never releasing what is owed back); a payout request
 * racing a refund of an already released session waits for the reversal's wallet lock and sees the money gone.
 */
@IntegrationTest
class GroupDisputeConcurrencyTest extends GroupTestSupport {

	private static final String METHOD = "M47C_RACE_BANK";

	@Autowired
	GroupDisputes disputes;

	@Autowired
	Payouts payouts;

	private Tutor tutor;

	@BeforeEach
	void presets() {
		set("classroom.presets.group_learner_video", "grp_learner_v");
		set("classroom.presets.learner_video", "one_learner_v");
		set("classroom.presets.host_video", "host_v");
	}

	@AfterEach
	void payoutRows() {
		if (this.tutor != null) {
			UUID id = this.tutor.id();
			this.tx.executeWithoutResult((status) -> {
				this.jdbc.execute("set local session_replication_role = replica");
				this.jdbc.update("delete from tutor_payout_requests where tutor_id = ?", id);
				this.jdbc.update("delete from tutor_payout_accounts where tutor_id = ?", id);
			});
		}
	}

	private Instant startOf(UUID session) {
		return this.jdbc.queryForObject("select starts_at from tutoring_group_sessions where id = ?", java.sql.Timestamp.class, session).toInstant();
	}

	private CurrentUser as(UUID userId) {
		return new CurrentUser(userId, Ids.newId(), Locale.ENGLISH, List.of());
	}

	/** One family enrolled in a one-session weekly time that the tutor hosts in full; the clock stands just after the session's end. */
	private UUID[] heldSession(String label) throws Exception {
		this.tutor = tutor(label + "-tutor");
		UUID section = publishedSection(this.tutor, publishedClass(this.tutor, "Race circle", 1, 4, 40_000), 3, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona family = adult(label + "-family");
		UUID enrolment = enrolled(family, learner(family, "Racer"), section);
		Instant start = startOf(session);
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		assertThat(joinSession(this.tutor.persona(), session, false).getStatus()).isEqualTo(200);
		presentInSession(session, this.tutor.id(), start, start.plus(Duration.ofMinutes(60)));
		reconciledSession(session);
		this.clock.moveTo(start.plus(Duration.ofMinutes(80)));
		return new UUID[] { section, session, enrolment, family.userId() };
	}

	private static void pause(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	@Test
	void aDisputeWaitsForTheSettlementOfItsSessionAndThenSeesIt() throws Exception {
		UUID[] ids = heldSession("gdc-settle");
		ExecutorService pool = Executors.newFixedThreadPool(1);
		try {
			CountDownLatch started = new CountDownLatch(1);
			Future<String>[] dispute = new Future[1];
			AtomicLong disputedAt = new AtomicLong();
			AtomicLong settledAt = new AtomicLong();
			// the settlement holds the section's lock while it decides the session; the family's dispute arrives meanwhile
			this.tx.executeWithoutResult((status) -> {
				this.jdbc.queryForList("select id from tutoring_group_sections where id = ? for update", UUID.class, ids[0]);
				dispute[0] = pool.submit(() -> {
					started.countDown();
					try {
						this.disputes.dispute(as(ids[3]), ids[2], ids[1], new DisputeRequest(DisputeReason.CONDUCT, null));
						disputedAt.set(System.nanoTime());
						return "OK";
					}
					catch (ApiException ex) {
						return ex.code();
					}
				});
				try {
					assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				pause(500);
				// without the section's lock the dispute would have answered "not disputable" already (the session is still SCHEDULED)
				assertThat(dispute[0].isDone()).isFalse();
				assertThat(this.groupJobs.settle()).isEqualTo(1);
				settledAt.set(System.nanoTime());
			});
			assertThat(dispute[0].get(30, TimeUnit.SECONDS)).isEqualTo("OK");
			assertThat(disputedAt.get()).isGreaterThan(settledAt.get());
			assertThat(count("select count(*) from tutoring_disputes where group_enrolment_id = ? and status = 'OPEN'", ids[2])).isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void theReleaseJobWaitsForARefundDecidedUnderTheEnrolmentsLockAndNeverReleasesWhatIsOwedBack() throws Exception {
		UUID[] ids = heldSession("gdc-release");
		this.groupJobs.settle();
		assertThat(groupLedger(ids[2], ids[1], "EARNING_PENDING")).isEqualTo(34_000);
		// the hold has passed: the job may release the share, and finance refunds it at the same time
		this.clock.advance(Duration.ofDays(3).plusMinutes(5));
		UUID finance = this.personas.newUser("gdc-release-finance").userId();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch decided = new CountDownLatch(1);
			CountDownLatch commit = new CountDownLatch(1);
			Future<?> refund = pool.submit(() -> this.tx.executeWithoutResult((status) -> {
				this.disputes.refundSessions(as(finance), ids[2], List.of(ids[1]), PlatformRefundReason.SERVICE_FAILURE);
				decided.countDown();
				try {
					assertThat(commit.await(20, TimeUnit.SECONDS)).isTrue();
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}));
			assertThat(decided.await(20, TimeUnit.SECONDS)).isTrue();
			// started while the refund is not committed: the job lists the share (it sees no reversal yet) and waits for the enrolment's lock
			Future<Integer> job = pool.submit(() -> this.groupJobs.settle());
			pause(600);
			assertThat(job.isDone()).as("the release job blocks on the enrolment's lock while the refund is open").isFalse();
			commit.countDown();
			refund.get(30, TimeUnit.SECONDS);
			assertThat(job.get(30, TimeUnit.SECONDS)).isZero();
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(groupLedger(ids[2], ids[1], "EARNING_RELEASED")).isZero();
		assertThat(groupLedger(ids[2], ids[1], "REVERSAL")).isEqualTo(34_000);
		assertThat(this.jdbc.queryForObject("""
				select from_released from tutor_wallet_entries where group_enrolment_id = ? and group_session_id = ? and entry_type = 'REVERSAL'""", Boolean.class,
				ids[2], ids[1])).isFalse();
		var balance = this.wallet().get(0);
		assertThat(balance.pendingMinor()).isZero();
		assertThat(balance.availableMinor()).isZero();
	}

	/**
	 * A share the release job may release while the family may still dispute it: the session's settlement instant is moved a day later (the
	 * dispute window runs from it) and the clock past the earning's hold (the release counts from the earning). Only the locks decide then.
	 */
	private UUID[] releasableAndDisputable(String label) throws Exception {
		UUID[] ids = heldSession(label);
		this.groupJobs.settle();
		assertThat(groupLedger(ids[2], ids[1], "EARNING_PENDING")).isEqualTo(34_000);
		this.jdbc.update("update tutoring_group_sessions set settled_at = settled_at + interval '1 day' where id = ?", ids[1]);
		this.clock.advance(Duration.ofDays(3).plusMinutes(5));
		return ids;
	}

	@Test
	void aDisputeRacingTheReleaseThatHoldsTheEnrolmentFirstWaitsAndSeesTheShareReleased() throws Exception {
		UUID[] ids = releasableAndDisputable("gdc-release-first");
		ExecutorService pool = Executors.newFixedThreadPool(1);
		try {
			Future<String>[] dispute = new Future[1];
			// the release job's transaction holds the enrolment's lock (the share released, not committed) while the family disputes
			this.tx.executeWithoutResult((status) -> {
				assertThat(this.groupJobs.settle()).isEqualTo(1);
				dispute[0] = pool.submit(() -> {
					try {
						this.disputes.dispute(as(ids[3]), ids[2], ids[1], new DisputeRequest(DisputeReason.OTHER, null));
						return "OK";
					}
					catch (ApiException ex) {
						return ex.code();
					}
				});
				pause(600);
				assertThat(dispute[0].isDone()).as("the dispute blocks on the enrolment's lock").isFalse();
			});
			assertThat(dispute[0].get(30, TimeUnit.SECONDS)).isEqualTo("tutoring.group_dispute_window_passed");
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(groupLedger(ids[2], ids[1], "EARNING_RELEASED")).isEqualTo(34_000);
		assertThat(count("select count(*) from tutoring_disputes where group_enrolment_id = ?", ids[2])).isZero();
	}

	@Test
	void theReleaseRacingADisputeThatHoldsTheEnrolmentFirstWaitsAndReleasesNothing() throws Exception {
		UUID[] ids = releasableAndDisputable("gdc-dispute-first");
		ExecutorService pool = Executors.newFixedThreadPool(1);
		try {
			Future<Integer>[] job = new Future[1];
			// the dispute's transaction holds the section's and the enrolment's locks (the dispute written, not committed) while the job runs
			this.tx.executeWithoutResult((status) -> {
				this.disputes.dispute(as(ids[3]), ids[2], ids[1], new DisputeRequest(DisputeReason.TECHNICAL_PROBLEM, null));
				job[0] = pool.submit(() -> this.groupJobs.settle());
				pause(600);
				assertThat(job[0].isDone()).as("the release blocks on the enrolment's lock").isFalse();
			});
			assertThat(job[0].get(30, TimeUnit.SECONDS)).isZero();
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(groupLedger(ids[2], ids[1], "EARNING_RELEASED")).isZero();
		assertThat(count("select count(*) from tutoring_disputes where group_enrolment_id = ? and status = 'OPEN'", ids[2])).isEqualTo(1);
		// it stays held on the next runs too
		assertThat(this.groupJobs.settle()).isZero();
	}

	private List<com.nemaz.school.tutoring.application.BookingModels.WalletBalance> wallet() {
		return this.walletService.balances(this.tutor.id());
	}

	@Autowired
	com.nemaz.school.tutoring.application.TutorWallet walletService;

	@Test
	void aPayoutRequestRacingARefundOfAReleasedSessionWaitsForTheReversalAndSeesTheMoneyGone() throws Exception {
		UUID[] ids = heldSession("gdc-payout");
		this.groupJobs.settle();
		this.clock.advance(Duration.ofDays(3).plusMinutes(5));
		assertThat(this.groupJobs.settle()).isEqualTo(1);
		assertThat(this.wallet().get(0).availableMinor()).isEqualTo(34_000);
		// a verified payout account of the tutor (written directly: the account's own steps have their tests)
		this.jdbc.update("insert into tutor_payout_methods (code, country_code, kind, name) values (?, ?, 'BANK', 'Race bank') on conflict do nothing", METHOD,
				COUNTRY);
		UUID account = Ids.newId();
		UUID verifier = this.personas.newUser("gdc-payout-verifier").userId();
		this.jdbc.update("""
				insert into tutor_payout_accounts (id, tutor_id, method_code, country_code, holder_name, account_envelope, account_last4, status, verified_by, verified_at)
				values (?, ?, ?, ?, 'Race Tutor', 'v1.test.nonce.sealed-number-placeholder', '0000', 'VERIFIED', ?, now())""", account, this.tutor.id(), METHOD,
				COUNTRY, verifier);
		UUID finance = this.personas.newUser("gdc-payout-finance").userId();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch reversed = new CountDownLatch(1);
			// the refund's transaction reverses the released share (taking the wallet lock) and stays open a while before it commits
			Future<?> refund = pool.submit(() -> this.tx.executeWithoutResult((status) -> {
				this.disputes.refundSessions(as(finance), ids[2], List.of(ids[1]), PlatformRefundReason.GOODWILL);
				reversed.countDown();
				pause(800);
			}));
			assertThat(reversed.await(20, TimeUnit.SECONDS)).isTrue();
			// started while the reversal is not committed: without the lock it would read 34,000 available and win
			Future<String> request = pool.submit(() -> {
				try {
					this.payouts.request(as(this.tutor.id()), new PayoutCreateRequest(account, 34_000L, "ETB"));
					return "OK";
				}
				catch (ApiException ex) {
					return ex.code();
				}
			});
			refund.get(30, TimeUnit.SECONDS);
			assertThat(request.get(30, TimeUnit.SECONDS)).isEqualTo("tutoring.payout_exceeds_balance");
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(count("select count(*) from tutor_payout_requests where tutor_id = ?", this.tutor.id())).isZero();
		assertThat(this.wallet().get(0).availableMinor()).isZero();
		assertThat(this.jdbc.queryForObject("""
				select from_released from tutor_wallet_entries where group_enrolment_id = ? and group_session_id = ? and entry_type = 'REVERSAL'""", Boolean.class,
				ids[2], ids[1])).isTrue();
	}

}
