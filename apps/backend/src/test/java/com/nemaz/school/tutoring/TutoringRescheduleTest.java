package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.BookingService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import org.springframework.http.HttpMethod;

/**
 * Platform operations move a CONFIRMED lesson that has not started to another start of the same length (docs/as-built/MK-small-gaps.md):
 * the booking, the tutor's block and the learner's block move together under the booking's lock, the database's constraints decide a
 * clash, no money changes, both sides get a generic notice and the audit row carries ids, instants and a code.
 */
@IntegrationTest
class TutoringRescheduleTest extends BookingTestSupport {

	private static String move(UUID booking) {
		return PLATFORM + "/bookings/" + booking + "/reschedule";
	}

	private static java.util.Map<String, Object> to(Instant start, int minutes) {
		return map("startsAt", start.toString(), "durationMinutes", minutes, "reasonCode", "SCHEDULING_ERROR");
	}

	private Instant startOf(UUID booking) {
		return this.jdbc.queryForObject("select starts_at from tutoring_bookings where id = ?", java.sql.Timestamp.class, booking).toInstant();
	}

	@Test
	void aConfirmedLessonMovesWithItsBlocksAndNoMoneyChangesAndBothSidesAreToldOnce() throws Exception {
		Tutor tutor = tutor("mv-tutor", 15, true);
		Persona family = adult("mv-family");
		UUID learner = learner(family, "Mover");
		Instant from = at(3, 10);
		Instant target = at(4, 14);
		UUID booking = booked(family, learner, tutor, from);
		Long price = this.jdbc.queryForObject("select price_minor from tutoring_bookings where id = ?", Long.class, booking);
		UUID payment = this.jdbc.queryForObject("select payment_id from tutoring_bookings where id = ?", UUID.class, booking);
		int refundsBefore = count("select count(*) from tutoring_refunds where booking_id = ?", booking);
		Persona ops = admin("mv-ops");

		JsonNode moved = call(HttpMethod.POST, move(booking), ops, to(target, 60), 200);
		assertThat(Instant.parse(moved.get("startsAt").asString())).isEqualTo(target);
		assertThat(Instant.parse(moved.get("endsAt").asString())).isEqualTo(target.plus(Duration.ofMinutes(60)));
		assertThat(moved.get("status").asString()).isEqualTo("CONFIRMED");
		assertThat(moved.get("rescheduleCount").asInt()).isEqualTo(1);

		// the tutor's block (widened by the lesson's own 15 minutes) and the learner's block follow the booking
		assertThat(this.jdbc.queryForObject("select lower(period) from tutor_time_blocks where source_type = 'BOOKING' and source_id = ? and active", java.sql.Timestamp.class,
				booking).toInstant()).isEqualTo(target.minus(Duration.ofMinutes(15)));
		assertThat(this.jdbc.queryForObject("select upper(period) from tutor_time_blocks where source_type = 'BOOKING' and source_id = ? and active", java.sql.Timestamp.class,
				booking).toInstant()).isEqualTo(target.plus(Duration.ofMinutes(75)));
		assertThat(this.jdbc.queryForObject("select lower(period) from tutoring_learner_blocks where source_type = 'BOOKING' and source_id = ?", java.sql.Timestamp.class,
				booking).toInstant()).isEqualTo(target);
		// the old time is free for somebody else; the new one is not
		Persona other = adult("mv-other");
		hold(other, learner(other, "Next"), tutor, from, 60, 201);
		Persona late = adult("mv-late");
		assertThat(code(hold(late, learner(late, "Late"), tutor, target, 60, 409))).isEqualTo("tutoring.slot_taken");

		// no money moved: same price and payment, no refund, nothing in the ledger beyond the sale
		assertThat(this.jdbc.queryForObject("select price_minor from tutoring_bookings where id = ?", Long.class, booking)).isEqualTo(price);
		assertThat(this.jdbc.queryForObject("select payment_id from tutoring_bookings where id = ?", UUID.class, booking)).isEqualTo(payment);
		assertThat(count("select count(*) from tutoring_refunds where booking_id = ?", booking)).isEqualTo(refundsBefore);

		// both sides are told once, in generic words, and the audit row has ids, instants and a code only
		assertThat(notices(family.userId(), "TUTORING_LESSON_RESCHEDULED")).isEqualTo(1);
		assertThat(notices(tutor.id(), "TUTORING_LESSON_RESCHEDULED")).isEqualTo(1);
		String text = String.join("\n", this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where type_code = 'TUTORING_LESSON_RESCHEDULED'", String.class));
		assertThat(text).contains("/tutoring/bookings/" + booking).contains("/tutoring/lessons/" + booking).doesNotContain("SCHEDULING_ERROR").doesNotContain(target.toString());
		String audit = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'tutoring.booking.reschedule' and target_id = ?", String.class, booking);
		assertThat(audit).contains(from.toString()).contains(target.toString()).contains("SCHEDULING_ERROR").doesNotContain("Mover");
	}

	@Test
	void aDifferentLengthIsRefusedAndSoIsATimeTheTutorDoesNotOfferOrTheSameTime() throws Exception {
		Tutor tutor = tutor("mv-refuse-tutor");
		Persona family = adult("mv-refuse-family");
		Instant from = at(3, 10);
		UUID booking = booked(family, learner(family, "Refuse"), tutor, from);
		Persona ops = admin("mv-refuse-ops");

		assertThat(code(call(HttpMethod.POST, move(booking), ops, to(at(4, 10), 30), 422))).isEqualTo("tutoring.reschedule_length_differs");
		assertThat(code(call(HttpMethod.POST, move(booking), ops, to(at(4, 10).plusSeconds(600), 60), 422))).isEqualTo("tutoring.slot_not_offered");
		assertThat(code(call(HttpMethod.POST, move(booking), ops, to(at(60, 10), 60), 422))).isEqualTo("tutoring.slot_not_offered");
		assertThat(code(call(HttpMethod.POST, move(booking), ops, to(from, 60), 422))).isEqualTo("tutoring.reschedule_same_time");
		call(HttpMethod.POST, move(booking), ops, map("startsAt", at(4, 10).toString(), "durationMinutes", 60, "reasonCode", "TEXT_NOT_ALLOWED"), 400);
		assertThat(startOf(booking)).isEqualTo(from);
		assertThat(this.jdbc.queryForObject("select reschedule_count from tutoring_bookings where id = ?", Integer.class, booking)).isZero();
		assertThat(notices(tutor.id(), "TUTORING_LESSON_RESCHEDULED")).isZero();
	}

	@Test
	void aClashIsTheDatabasesAnswerAndNothingMoves() throws Exception {
		Tutor tutor = tutor("mv-clash-tutor");
		Persona family = adult("mv-clash-family");
		UUID learner = learner(family, "Clash");
		Persona taken = adult("mv-clash-taken");
		Instant from = at(3, 10);
		Instant busyTutor = at(4, 10);
		UUID booking = booked(family, learner, tutor, from);
		booked(taken, learner(taken, "Taker"), tutor, busyTutor);
		Persona ops = admin("mv-clash-ops");
		// the tutor is busy then
		assertThat(code(call(HttpMethod.POST, move(booking), ops, to(busyTutor, 60), 409))).isEqualTo("tutoring.slot_taken");
		// the learner is busy then (a lesson of the same child with another tutor)
		Tutor second = tutor("mv-clash-second");
		Instant busyLearner = at(5, 12);
		booked(family, learner, second, busyLearner);
		assertThat(code(call(HttpMethod.POST, move(booking), ops, to(busyLearner, 60), 409))).isEqualTo("tutoring.learner_busy");
		assertThat(startOf(booking)).isEqualTo(from);
		assertThat(this.jdbc.queryForObject("select lower(period) from tutor_time_blocks where source_type = 'BOOKING' and source_id = ?", java.sql.Timestamp.class, booking)
			.toInstant()).isEqualTo(from);
		assertThat(this.jdbc.queryForObject("select lower(period) from tutoring_learner_blocks where source_type = 'BOOKING' and source_id = ?", java.sql.Timestamp.class,
				booking).toInstant()).isEqualTo(from);
		assertThat(notices(family.userId(), "TUTORING_LESSON_RESCHEDULED")).isZero();
	}

	@Test
	void onlyAConfirmedLessonThatHasNotStartedOrBeenEnteredMovesAndOnlyAFewTimes() throws Exception {
		Tutor tutor = tutor("mv-state-tutor");
		Persona family = adult("mv-state-family");
		Persona ops = admin("mv-state-ops");
		// a hold, and a cancelled lesson
		UUID held = held(family, learner(family, "Held"), tutor, at(3, 10));
		assertThat(code(call(HttpMethod.POST, move(held), ops, to(at(4, 10), 60), 409))).isEqualTo("tutoring.invalid_state");
		Persona cancelFamily = adult("mv-state-cancelled");
		UUID cancelled = booked(cancelFamily, learner(cancelFamily, "Cancelled"), tutor, at(6, 10));
		call(HttpMethod.POST, PLATFORM + "/bookings/" + cancelled + "/cancel", ops, map("reasonCode", "SAFETY"), 200);
		assertThat(code(call(HttpMethod.POST, move(cancelled), ops, to(at(7, 10), 60), 409))).isEqualTo("tutoring.invalid_state");

		// a lesson whose time came without anybody entering it cannot be moved either
		Persona lateFamily = adult("mv-state-late");
		Instant lateStart = at(2, 10);
		UUID late = booked(lateFamily, learner(lateFamily, "Late"), tutor, lateStart);
		Instant tomorrow = at(8, 10);
		this.clock.moveTo(lateStart.plus(Duration.ofMinutes(5)));
		assertThat(code(call(HttpMethod.POST, move(late), ops, to(tomorrow, 60), 409))).isEqualTo("tutoring.reschedule_started");
		this.clock.reset();

		// a lesson somebody is in (IN_PROGRESS) is not CONFIRMED any more
		Persona busyFamily = adult("mv-state-busy");
		UUID busy = booked(busyFamily, learner(busyFamily, "Busy"), tutor, at(3, 15));
		this.jdbc.update("update tutoring_bookings set status = 'IN_PROGRESS', started_at = now() where id = ?", busy);
		assertThat(code(call(HttpMethod.POST, move(busy), ops, to(at(9, 10), 60), 409))).isEqualTo("tutoring.invalid_state");

		// at most five moves; a loop of corrections ends
		Persona loopFamily = adult("mv-state-loop");
		UUID loop = booked(loopFamily, learner(loopFamily, "Loop"), tutor, at(10, 10));
		for (int i = 1; i <= 5; i++) {
			call(HttpMethod.POST, move(loop), ops, to(at(10 + i, 10), 60), 200);
		}
		assertThat(code(call(HttpMethod.POST, move(loop), ops, to(at(20, 10), 60), 409))).isEqualTo("tutoring.reschedule_limit");
		assertThat(this.jdbc.queryForObject("select reschedule_count from tutoring_bookings where id = ?", Integer.class, loop)).isEqualTo(5);
	}

	@Test
	void nobodyMovesALessonTheyBookedAndNobodyWithoutThePermissionMovesAnything() throws Exception {
		Tutor tutor = tutor("mv-own-tutor");
		Persona adminFamily = admin("mv-own-admin");
		this.personas.setDateOfBirth(adminFamily.userId(), LocalDate.now(ZoneOffset.UTC).minusYears(40));
		acceptNotice(adminFamily);
		UUID own = booked(adminFamily, selfLearner(adminFamily), tutor, at(3, 10));
		assertThat(code(call(HttpMethod.POST, move(own), adminFamily, to(at(4, 10), 60), 409))).isEqualTo("tutoring.own_lesson");
		Persona family = adult("mv-own-family");
		UUID booking = booked(family, learner(family, "Plain"), tutor, at(5, 10));
		// the family and the tutor cannot move a lesson themselves: the platform's endpoint is operations' only
		call(HttpMethod.POST, move(booking), family, to(at(6, 10), 60), 403);
		call(HttpMethod.POST, move(booking), tutor.persona(), to(at(6, 10), 60), 403);
		call(HttpMethod.POST, move(UUID.randomUUID()), admin("mv-own-missing"), to(at(6, 10), 60), 404);
	}

	@Test
	void aMovedLessonIsRemindedAgainForItsNewTime() throws Exception {
		Tutor tutor = tutor("mv-remind-tutor");
		Persona family = adult("mv-remind-family");
		Instant start = at(4, 10);
		Instant target = at(4, 14);
		UUID booking = booked(family, learner(family, "Remind"), tutor, start);
		this.clock.moveTo(start.minus(Duration.ofHours(23)));
		assertThat(this.jobs.remind()).isEqualTo(2);
		call(HttpMethod.POST, move(booking), admin("mv-remind-ops"), to(target, 60), 200);
		// the moved lesson is not reminded for its old time, and is reminded once for the new one
		assertThat(this.jobs.remind()).isZero();
		this.clock.moveTo(target.minus(Duration.ofHours(23)));
		assertThat(this.jobs.remind()).isEqualTo(2);
		assertThat(this.jobs.remind()).isZero();
		assertThat(notices(family.userId(), "TUTORING_LESSON_REMINDER")).isEqualTo(2);
	}

	@Autowired
	BookingService bookingService;

	@Test
	void aLessonIsNotMovedOnceJoiningHasOpened() throws Exception {
		Tutor tutor = tutor("mv-join-tutor");
		Persona family = adult("mv-join-family");
		Instant start = at(3, 10);
		UUID booking = booked(family, learner(family, "Joiner"), tutor, start);
		Persona ops = admin("mv-join-ops");
		Instant target = at(5, 10);
		// joining opens ten minutes before the start (classroom.join_opens_minutes): from then on the lesson stays where it is
		this.clock.moveTo(start.minus(Duration.ofMinutes(10)));
		assertThat(code(call(HttpMethod.POST, move(booking), ops, to(target, 60), 409))).isEqualTo("tutoring.reschedule_started");
		this.clock.moveTo(start.minus(Duration.ofMinutes(11)));
		call(HttpMethod.POST, move(booking), ops, to(target, 60), 200);
	}

	@Test
	void aJoinThatBeganBeforeAMoveDoesNotStartTheLessonAtItsNewTimeAndItsRoomIsRevoked() throws Exception {
		Tutor tutor = tutor("mv-race-tutor");
		Persona family = adult("mv-race-family");
		Instant start = at(3, 10);
		UUID booking = booked(family, learner(family, "Racer"), tutor, start);
		call(HttpMethod.POST, move(booking), admin("mv-race-ops"), to(at(5, 10), 60), 200);
		// the join read the lesson at its old start, made its seat and now takes the last step
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.bookingService.startLesson(booking, start))
			.isInstanceOfSatisfying(com.nemaz.school.common.error.ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("tutoring.reschedule_started"));
		assertThat(status(booking)).isEqualTo("CONFIRMED");
		// a join that read the lesson at its new start does start it
		this.bookingService.startLesson(booking, at(5, 10));
		assertThat(status(booking)).isEqualTo("IN_PROGRESS");
	}

	@Test
	void aMoveNeverShortensTheFamilysFreeCancellationAndALaterOneExtendsIt() throws Exception {
		Tutor tutor = tutor("mv-free-tutor");
		Persona family = adult("mv-free-family");
		Persona ops = admin("mv-free-ops");
		Instant start = at(6, 10);
		UUID early = booked(family, learner(family, "Early"), tutor, start);
		Instant paidFree = start.minus(Duration.ofHours(24));
		assertThat(Instant.parse(call(HttpMethod.GET, BOOKINGS + "/" + early, family, null, 200).get("capabilities").get("cancelFreeUntil").asString())).isEqualTo(paidFree);
		// earlier: the recomputed deadline would be earlier, the stored one stays
		Instant earlier = at(4, 10);
		call(HttpMethod.POST, move(early), ops, to(earlier, 60), 200);
		assertThat(Instant.parse(call(HttpMethod.GET, BOOKINGS + "/" + early, family, null, 200).get("capabilities").get("cancelFreeUntil").asString())).isEqualTo(paidFree);
		// 12 hours before the new start (inside what would have been the closed window) the family still cancels for free
		this.clock.moveTo(earlier.minus(Duration.ofHours(12)));
		call(HttpMethod.POST, BOOKINGS + "/" + early + "/cancel", family, map("reasonCode", "OTHER"), 200);
		this.clock.reset();

		// later: the deadline moves with it
		Persona second = adult("mv-free-second");
		UUID late = booked(second, learner(second, "Late"), tutor, at(5, 14));
		Instant later = at(9, 14);
		call(HttpMethod.POST, move(late), ops, to(later, 60), 200);
		assertThat(Instant.parse(call(HttpMethod.GET, BOOKINGS + "/" + late, second, null, 200).get("capabilities").get("cancelFreeUntil").asString()))
			.isEqualTo(later.minus(Duration.ofHours(24)));
		this.clock.moveTo(at(5, 14).minus(Duration.ofHours(1)));
		call(HttpMethod.POST, BOOKINGS + "/" + late + "/cancel", second, map("reasonCode", "OTHER"), 200);
	}

	@Test
	void aHoldThatRanOutButWasNotSweptYetDoesNotBlockAMove() throws Exception {
		Tutor tutor = tutor("mv-expired-tutor");
		Persona family = adult("mv-expired-family");
		UUID booking = booked(family, learner(family, "Mover"), tutor, at(3, 10));
		Persona other = adult("mv-expired-other");
		Instant target = at(5, 10);
		UUID hold = held(other, learner(other, "Holder"), tutor, target);
		// while the hold runs the time is taken; once it ran out (the sweeping job has not run) the move goes through
		assertThat(code(call(HttpMethod.POST, move(booking), admin("mv-expired-ops"), to(target, 60), 409))).isEqualTo("tutoring.slot_taken");
		this.clock.advance(Duration.ofHours(2));
		call(HttpMethod.POST, move(booking), admin("mv-expired-ops2"), to(target, 60), 200);
		assertThat(status(hold)).isEqualTo("EXPIRED");
	}

}
