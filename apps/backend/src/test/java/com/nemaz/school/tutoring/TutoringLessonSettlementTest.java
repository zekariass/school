package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.classroom.ClassroomOwnerPolicy;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * M46 the lesson itself and the money out: joining (the people, the window, the token never cached), the first join starts the lesson,
 * the settlement from the classroom's presence (the tutor's presence decides; it waits for the nightly reconciliation or the configured
 * wait), the append-only wallet (commission in integer arithmetic, pending, released after the hold, reversed on a refund), disputes
 * and the platform's refund of a completed lesson.
 */
@IntegrationTest
class TutoringLessonSettlementTest extends BookingTestSupport {

	@Autowired
	java.util.List<ClassroomOwnerPolicy> policies;

	private ClassroomOwnerPolicy policy() {
		return this.policies.stream().filter((p) -> "TUTORING_BOOKING".equals(p.ownerType())).findFirst().orElseThrow();
	}

	@Test
	void theTutorAndTheBookingAdultJoinInTheWindowOnlyAndTheFirstJoinStartsTheLesson() throws Exception {
		Tutor tutor = tutor("join-tutor");
		Persona family = adult("join-family");
		Instant start = at(2, 10);
		UUID booking = booked(family, learner(family, "Joiner"), tutor, start);
		// before the window
		MockHttpServletResponse early = join(family, booking, false);
		assertThat(early.getStatus()).isEqualTo(409);
		assertThat(early.getContentAsString()).contains("classroom.join_not_open");
		this.clock.moveTo(start.minus(Duration.ofMinutes(5)));
		// somebody else, another tutor included, is not part of the booking
		assertThat(join(adult("join-stranger"), booking, false).getStatus()).isEqualTo(404);
		assertThat(join(tutor("join-other-tutor").persona(), booking, false).getStatus()).isEqualTo(404);
		// the tutor hosts; the token is never cached
		MockHttpServletResponse host = join(tutor.persona(), booking, false);
		assertThat(host.getStatus()).isEqualTo(200);
		assertThat(host.getHeader("Cache-Control")).contains("no-store");
		JsonNode ticket = this.json.readTree(host.getContentAsString());
		assertThat(ticket.get("role").asString()).isEqualTo("HOST");
		assertThat(ticket.get("token").asString()).isNotBlank();
		assertThat(status(booking)).isEqualTo("IN_PROGRESS");
		// the family takes the learner's seat, named with the learner's first name, and may watch as an observer
		MockHttpServletResponse learnerSeat = join(family, booking, false);
		assertThat(learnerSeat.getStatus()).isEqualTo(200);
		assertThat(this.json.readTree(learnerSeat.getContentAsString()).get("role").asString()).isEqualTo("LEARNER");
		assertThat(this.jdbc.queryForObject("""
				select s.display_name from classroom_seats s join classroom_rooms r on r.id = s.room_id
				 where r.owner_id = ? and s.role = 'LEARNER'""", String.class, booking)).isEqualTo("Joiner");
		MockHttpServletResponse observer = join(family, booking, true);
		assertThat(observer.getStatus()).isEqualTo(200);
		assertThat(this.json.readTree(observer.getContentAsString()).get("role").asString()).isEqualTo("OBSERVER");
		assertThat(this.jdbc.queryForObject("select media_format from classroom_rooms where owner_id = ?", String.class, booking)).isEqualTo("VIDEO");
		// the policy asked again at every join: the wrong person, the wrong role and a cancelled lesson are refused
		Instant now = this.clock.instant();
		assertThat(policy().mayJoin(booking, family.userId(), SeatRole.HOST, now)).isFalse();
		assertThat(policy().mayJoin(booking, tutor.id(), SeatRole.LEARNER, now)).isFalse();
		assertThat(policy().mayJoin(UUID.randomUUID(), family.userId(), SeatRole.LEARNER, now)).isFalse();
		assertThat(policy().mayJoin(booking, family.userId(), SeatRole.LEARNER, now)).isTrue();
		// a tutor suspended meanwhile no longer hosts
		this.jdbc.update("update tutor_profiles set listing_status = 'SUSPENDED' where user_id = ?", tutor.id());
		assertThat(policy().mayJoin(booking, tutor.id(), SeatRole.HOST, now)).isFalse();
		this.jdbc.update("update tutor_profiles set listing_status = 'LISTED' where user_id = ?", tutor.id());
		call(HttpMethod.POST, LESSONS + "/" + booking + "/cancel", tutor.persona(), map("reasonCode", "TUTOR_UNAVAILABLE"), 200);
		assertThat(policy().mayJoin(booking, family.userId(), SeatRole.LEARNER, now)).isFalse();
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + booking + "/join", family, map("observe", false), 409))).isEqualTo("tutoring.not_joinable");
		// the classroom is revoked (after the commit, at least once)
		await().atMost(Duration.ofSeconds(15))
			.until(() -> "REVOKED".equals(this.jdbc.queryForObject("select status from classroom_rooms where owner_id = ?", String.class, booking)));
	}

	@Test
	void aLessonTheTutorTaughtIsCompletedOnceTheEarningIsPendingThenReleased() throws Exception {
		Tutor tutor = tutor("settle-tutor");
		Persona family = adult("settle-family");
		Instant start = at(2, 10);
		UUID booking = booked(family, learner(family, "Settled"), tutor, start);
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		assertThat(join(tutor.persona(), booking, false).getStatus()).isEqualTo(200);
		assertThat(join(family, booking, false).getStatus()).isEqualTo(200);
		present(booking, tutor.id(), start, start.plus(Duration.ofMinutes(58)));
		// the learner never came: the tutor is paid all the same
		// not before the end plus 15 minutes
		this.clock.moveTo(start.plus(Duration.ofMinutes(70)));
		assertThat(this.jobs.settle()).isZero();
		assertThat(status(booking)).isEqualTo("IN_PROGRESS");
		// after it, but the nightly reconciliation has not covered the room and the wait has not passed: still waiting
		this.clock.moveTo(start.plus(Duration.ofMinutes(80)));
		assertThat(this.jobs.settle()).isZero();
		reconciled(booking);
		assertThat(this.jobs.settle()).isEqualTo(1);
		assertThat(status(booking)).isEqualTo("COMPLETED");
		// 15 % of 35,000: 5,250 to the platform, 29,750 pending for the tutor; never twice
		assertThat(ledger(booking, "COMMISSION")).isEqualTo(5_250);
		assertThat(ledger(booking, "EARNING_PENDING")).isEqualTo(29_750);
		assertThat(this.jobs.settle()).isZero();
		assertThat(count("select count(*) from tutor_wallet_entries where booking_id = ?", booking)).isEqualTo(2);
		JsonNode wallet = call(HttpMethod.GET, WALLET, tutor.persona(), null, 200).get("balances").get(0);
		assertThat(wallet.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(wallet.get("pendingMinor").asLong()).isEqualTo(29_750);
		assertThat(wallet.get("availableMinor").asLong()).isZero();
		assertThat(wallet.get("commissionTotalMinor").asLong()).isEqualTo(5_250);
		assertThat(wallet.get("payoutsTotalMinor").asLong()).isZero();
		// the room is ended
		await().atMost(Duration.ofSeconds(15))
			.until(() -> "CLOSED".equals(this.jdbc.queryForObject("select status from classroom_rooms where owner_id = ?", String.class, booking)));
		// released after the hold of three days, once, with a notice
		this.clock.advance(Duration.ofDays(3).plusMinutes(1));
		assertThat(this.jobs.settle()).isEqualTo(1);
		assertThat(this.jobs.settle()).isZero();
		assertThat(ledger(booking, "EARNING_RELEASED")).isEqualTo(29_750);
		wallet = call(HttpMethod.GET, WALLET, tutor.persona(), null, 200).get("balances").get(0);
		assertThat(wallet.get("pendingMinor").asLong()).isZero();
		assertThat(wallet.get("availableMinor").asLong()).isEqualTo(29_750);
		assertThat(notices(tutor.id(), "TUTORING_EARNINGS_RELEASED")).isEqualTo(1);
		JsonNode entries = call(HttpMethod.GET, WALLET + "/entries?limit=2", tutor.persona(), null, 200);
		assertThat(entries.get("items")).hasSize(2);
		assertThat(entries.get("items").get(0).get("entryType").asString()).isEqualTo("EARNING_RELEASED");
		JsonNode rest = call(HttpMethod.GET, WALLET + "/entries?cursor=" + entries.get("nextCursor").asString(), tutor.persona(), null, 200);
		assertThat(rest.get("items")).hasSize(1);
		// the ledger refuses edits
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update tutor_wallet_entries set amount_minor = 1 where booking_id = ?", booking))
			.hasMessageContaining("tutor_wallet_entries is append-only");
		// the wallet is the tutor's only
		call(HttpMethod.GET, WALLET, family, null, 404);
	}

	@Test
	void aTutorWhoDidNotComeIsNotPaidTheFamilyIsRefundedAndANobodyLessonToo() throws Exception {
		Tutor tutor = tutor("noshow-tutor");
		Persona family = adult("noshow-family");
		UUID learner = learner(family, "Waited");
		Instant start = at(2, 10);
		UUID absent = booked(family, learner, tutor, start);
		UUID nobody = booked(family, learner, tutor, at(2, 14));
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		join(family, absent, false);
		present(absent, family.userId(), start, start.plus(Duration.ofMinutes(20)));
		// the reconciliation never covers it: the wait of 26 hours decides
		this.clock.moveTo(start.plus(Duration.ofHours(27)));
		assertThat(this.jobs.settle()).isEqualTo(2);
		assertThat(status(absent)).isEqualTo("REFUNDED");
		assertThat(status(nobody)).isEqualTo("REFUNDED");
		assertThat(this.jdbc.queryForObject("select settlement from tutoring_bookings where id = ?", String.class, absent)).isEqualTo("TUTOR_ABSENT");
		assertThat(this.jdbc.queryForObject("select reason_code from tutoring_refunds where booking_id = ?", String.class, absent)).isEqualTo("TUTOR_ABSENT");
		assertThat(count("select count(*) from tutor_wallet_entries where booking_id in (?, ?)", absent, nobody)).isZero();
		assertThat(count("select count(*) from tutor_time_blocks where source_id in (?, ?) and active", absent, nobody)).isZero();
	}

	@Test
	void aDisputeHoldsTheEarningAndARefundReversesItFromPendingOrFromReleased() throws Exception {
		Tutor tutor = tutor("dispute-tutor");
		Persona family = adult("dispute-family");
		UUID learner = learner(family, "Disputed");
		Instant start = at(2, 10);
		UUID disputed = booked(family, learner, tutor, start);
		UUID refunded = booked(family, learner, tutor, at(2, 12));
		for (UUID b : new UUID[] { disputed, refunded }) {
			Instant s = this.jdbc.queryForObject("select starts_at from tutoring_bookings where id = ?", java.sql.Timestamp.class, b).toInstant();
			this.clock.moveTo(s.minus(Duration.ofMinutes(2)));
			join(tutor.persona(), b, false);
			present(b, tutor.id(), s, s.plus(Duration.ofMinutes(50)));
			reconciled(b);
		}
		this.clock.moveTo(at(2, 14));
		assertThat(this.jobs.settle()).isEqualTo(2);
		// a dispute inside the hold: the earning stays pending past the hold, a second dispute is refused
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + disputed + "/dispute", adult("dispute-stranger"), map("reasonCode", "OTHER"), 404)))
			.isEqualTo("tutoring.booking_not_found");
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + disputed + "/dispute", family, map("reasonCode", "OTHER", "note", "x".repeat(1001)), 400)))
			.isEqualTo("validation_failed");
		JsonNode opened = call(HttpMethod.POST, BOOKINGS + "/" + disputed + "/dispute", family, map("reasonCode", "LESSON_CUT_SHORT", "note", "It ended early."), 200);
		assertThat(opened.get("status").asString()).isEqualTo("DISPUTED");
		assertThat(opened.get("dispute").get("reasonCode").asString()).isEqualTo("LESSON_CUT_SHORT");
		assertThat(opened.toString()).doesNotContain("It ended early.");
		call(HttpMethod.POST, BOOKINGS + "/" + disputed + "/dispute", family, map("reasonCode", "OTHER"), 409);
		this.clock.advance(Duration.ofDays(4));
		this.jobs.settle();
		assertThat(ledger(disputed, "EARNING_RELEASED")).isZero();
		assertThat(ledger(refunded, "EARNING_RELEASED")).isEqualTo(29_750);
		// the dispute window of the other lesson is over
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + refunded + "/dispute", family, map("reasonCode", "OTHER"), 409))).isEqualTo("tutoring.dispute_window_passed");
		// operations read the note and decide for the family: the pending earning and the commission are reversed
		Persona ops = admin("dispute-ops");
		JsonNode read = call(HttpMethod.GET, PLATFORM + "/bookings/" + disputed, ops, null, 200);
		assertThat(read.get("dispute").get("note").asString()).isEqualTo("It ended early.");
		assertThat(call(HttpMethod.GET, PLATFORM + "/bookings?status=DISPUTED&tutorId=" + tutor.id(), ops, null, 200).get("items").get(0).has("dispute")).isTrue();
		call(HttpMethod.POST, PLATFORM + "/bookings/" + disputed + "/dispute-decision", ops, map("outcome", "REFUNDED", "reasonCode", "LESSON_CUT_SHORT"), 200);
		assertThat(status(disputed)).isEqualTo("REFUNDED");
		assertThat(ledger(disputed, "REVERSAL")).isEqualTo(29_750);
		assertThat(this.jdbc.queryForObject("select from_released from tutor_wallet_entries where booking_id = ? and entry_type = 'REVERSAL'", Boolean.class, disputed))
			.isFalse();
		assertThat(ledger(disputed, "COMMISSION_REVERSAL")).isEqualTo(5_250);
		assertThat(this.jdbc.queryForObject("select reason_code from tutoring_refunds where booking_id = ?", String.class, disputed)).isEqualTo("DISPUTE_UPHELD");
		// the platform refunds the other, released lesson: the reversal comes out of the available balance
		call(HttpMethod.POST, PLATFORM + "/bookings/" + refunded + "/refund", ops, map("reasonCode", "SAFETY"), 200);
		assertThat(this.jdbc.queryForObject("select from_released from tutor_wallet_entries where booking_id = ? and entry_type = 'REVERSAL'", Boolean.class, refunded))
			.isTrue();
		JsonNode wallet = call(HttpMethod.GET, WALLET, tutor.persona(), null, 200).get("balances").get(0);
		assertThat(wallet.get("pendingMinor").asLong()).isZero();
		assertThat(wallet.get("availableMinor").asLong()).isZero();
		assertThat(wallet.get("commissionTotalMinor").asLong()).isZero();
		// the ledger never changes a row: every move was a new one
		assertThat(count("select count(*) from tutor_wallet_entries where booking_id in (?, ?)", disputed, refunded)).isEqualTo(9);
		// a refunded lesson cannot be refunded again
		call(HttpMethod.POST, PLATFORM + "/bookings/" + refunded + "/refund", ops, map("reasonCode", "SAFETY"), 409);
	}

	@Test
	void aDisputeDecidedForTheTutorReleasesTheEarningAfterwards() throws Exception {
		Tutor tutor = tutor("upheld-tutor");
		Persona family = adult("upheld-family");
		Instant start = at(2, 10);
		UUID booking = booked(family, learner(family, "Kept"), tutor, start);
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		join(tutor.persona(), booking, false);
		present(booking, tutor.id(), start, start.plus(Duration.ofMinutes(60)));
		reconciled(booking);
		this.clock.moveTo(start.plus(Duration.ofHours(2)));
		this.jobs.settle();
		call(HttpMethod.POST, BOOKINGS + "/" + booking + "/dispute", family, map("reasonCode", "TECHNICAL_PROBLEM"), 200);
		call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/dispute-decision", admin("upheld-ops"), map("outcome", "COMPLETED", "reasonCode", "NO_FAULT_FOUND"), 200);
		assertThat(status(booking)).isEqualTo("COMPLETED");
		this.clock.advance(Duration.ofDays(3).plusMinutes(5));
		this.jobs.settle();
		assertThat(ledger(booking, "EARNING_RELEASED")).isEqualTo(29_750);
	}

	@Test
	void theCommissionIsTheRateCopiedAtPaymentAndZeroWhileTheCommissionIsOff() throws Exception {
		set("tutoring.commission_enabled", false);
		Tutor tutor = tutor("free-tutor");
		Persona family = adult("free-family");
		Instant start = at(2, 10);
		UUID booking = booked(family, learner(family, "Free"), tutor, start);
		set("tutoring.commission_enabled", true);
		assertThat(this.jdbc.queryForObject("select commission_bps from tutoring_bookings where id = ?", Integer.class, booking)).isZero();
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		join(tutor.persona(), booking, false);
		present(booking, tutor.id(), start, start.plus(Duration.ofMinutes(60)));
		reconciled(booking);
		this.clock.moveTo(start.plus(Duration.ofHours(2)));
		this.jobs.settle();
		assertThat(ledger(booking, "EARNING_PENDING")).isEqualTo(35_000);
		assertThat(count("select count(*) from tutor_wallet_entries where booking_id = ? and entry_type = 'COMMISSION'", booking)).isZero();
	}

	@Test
	void remindersGoOnceADayAheadAndAQuarterOfAnHourAhead() throws Exception {
		Tutor tutor = tutor("remind-tutor");
		Persona family = adult("remind-family");
		Instant start = at(3, 10);
		UUID booking = booked(family, learner(family, "Remind"), tutor, start);
		this.clock.moveTo(start.minus(Duration.ofHours(23)));
		assertThat(this.jobs.remind()).isEqualTo(2);
		assertThat(this.jobs.remind()).isZero();
		this.clock.moveTo(start.minus(Duration.ofMinutes(10)));
		assertThat(this.jobs.remind()).isEqualTo(2);
		assertThat(this.jobs.remind()).isZero();
		assertThat(notices(family.userId(), "TUTORING_LESSON_REMINDER")).isEqualTo(2);
		assertThat(notices(tutor.id(), "TUTORING_LESSON_REMINDER")).isEqualTo(2);
		assertThat(status(booking)).isEqualTo("CONFIRMED");
	}

}
