package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.classroom.ClassroomOwnerPolicy;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.guardians.GuardianLinkChanged;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;

/**
 * M46 review fixes: the family notice before a hold, the minors rule at every join and at a late payment (a tutor who cannot join is
 * settled as absent), nobody decides about their own lesson, a narrowed guardian link cancels the lessons to come, a late payment for a
 * time the tutor no longer offers is refunded, the minimum presence of the tutor at its boundary, and due lessons settled whatever waits.
 */
@IntegrationTest
class TutoringLessonSafeguardsTest extends BookingTestSupport {

	@Autowired
	java.util.List<ClassroomOwnerPolicy> policies;

	@Autowired
	ApplicationEventPublisher publisher;

	private ClassroomOwnerPolicy policy() {
		return this.policies.stream().filter((p) -> "TUTORING_BOOKING".equals(p.ownerType())).findFirst().orElseThrow();
	}

	/** Takes the tutor's checks for minors back (the accepted documents are rejected). */
	private void unclear(Tutor tutor) {
		this.jdbc.update("""
				update tutor_verification_documents set status = 'REJECTED'
				 where request_id in (select id from tutor_verification_requests where tutor_id = ?)""", tutor.id());
	}

	@Test
	void aHoldNeedsTheFamilyNoticeOfTheCountryAccepted() throws Exception {
		Tutor tutor = tutor("notice-tutor");
		Persona family = unnoticedAdult("notice-family");
		UUID learner = learner(family, "Noticed");
		JsonNode refused = hold(family, learner, tutor, at(2, 10), 60, 409);
		assertThat(code(refused)).isEqualTo("tutoring.family_notice_required");
		JsonNode notice = call(HttpMethod.GET, FAMILY_NOTICE, family, null, 200);
		assertThat(notice.get("accepted").asBoolean()).isFalse();
		assertThat(refused.get("familyNoticeVersionId").asString()).isEqualTo(notice.get("versionId").asString());
		assertThat(notice.get("content").asString()).isNotBlank();
		// an outdated or unknown version is refused; the current one is accepted once
		call(HttpMethod.POST, FAMILY_NOTICE + "/accept", family, map("versionId", UUID.randomUUID()), 409);
		JsonNode accepted = call(HttpMethod.POST, FAMILY_NOTICE + "/accept", family, map("versionId", notice.get("versionId").asString()), 200);
		assertThat(accepted.get("accepted").asBoolean()).isTrue();
		call(HttpMethod.POST, FAMILY_NOTICE + "/accept", family, map("versionId", notice.get("versionId").asString()), 200);
		assertThat(count("select count(*) from consent_records where subject_user_id = ? and consent_type = 'TUTORING_FAMILY_NOTICE'", family.userId())).isEqualTo(1);
		hold(family, learner, tutor, at(2, 10), 60, 201);
		// a student learns nothing about it
		call(HttpMethod.GET, FAMILY_NOTICE, this.personas.get(com.nemaz.school.support.Personas.Name.STUDENT_A1), null, 404);
	}

	@Test
	void aTutorWhoNoLongerPassesTheChecksForMinorsCannotJoinAChildsLessonAndIsSettledAsAbsent() throws Exception {
		Tutor tutor = tutor("minor-tutor");
		Persona family = adult("minor-family");
		Instant start = at(2, 10);
		UUID booking = booked(family, learner(family, "Child"), tutor, start);
		unclear(tutor);
		this.clock.moveTo(start.minus(Duration.ofMinutes(5)));
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + booking + "/join", tutor.persona(), map("observe", false), 409))).isEqualTo("tutoring.not_joinable");
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + booking + "/join", family, map("observe", true), 409))).isEqualTo("tutoring.not_joinable");
		Instant now = this.clock.instant();
		assertThat(policy().mayJoin(booking, tutor.id(), SeatRole.HOST, now)).isFalse();
		assertThat(policy().mayJoin(booking, family.userId(), SeatRole.LEARNER, now)).isFalse();
		// a service that stopped admitting children has the same effect for a cleared tutor
		Tutor second = tutor("minor-second");
		UUID other = booked(family, learner(family, "Other"), second, at(2, 14));
		this.jdbc.update("update tutor_services set age_groups = array['ADULT'] where id = ?", second.serviceId());
		assertThat(policy().mayJoin(other, second.id(), SeatRole.HOST, now)).isFalse();
		// nobody could teach: the family is refunded
		this.clock.moveTo(start.plus(Duration.ofHours(27)));
		this.jobs.settle();
		assertThat(status(booking)).isEqualTo("REFUNDED");
		assertThat(this.jdbc.queryForObject("select reason_code from tutoring_refunds where booking_id = ?", String.class, booking)).isEqualTo("TUTOR_ABSENT");
	}

	@Test
	void aLatePaymentForAChildsLessonWithATutorNoLongerClearedIsRefunded() throws Exception {
		Tutor tutor = tutor("late-minor-tutor");
		Persona family = adult("late-minor-family");
		UUID booking = held(family, learner(family, "LateChild"), tutor, at(3, 10));
		UUID payment = id(startPayment(family, booking, 201));
		unclear(tutor);
		this.provider.succeed(reference(payment));
		call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", family, null, 200);
		awaitStatus(booking, "REFUNDED");
		assertThat(this.jdbc.queryForObject("select reason_code from tutoring_refunds where payment_id = ?", String.class, payment)).isEqualTo("BASIS_GONE");
	}

	@Test
	void aLatePaymentForATimeTheTutorNoLongerOffersIsRefunded() throws Exception {
		Tutor tutor = tutor("late-off-tutor");
		Persona family = adult("late-off-family");
		UUID booking = held(family, learner(family, "Paused"), tutor, at(3, 10));
		UUID payment = id(startPayment(family, booking, 201));
		this.clock.advance(Duration.ofMinutes(16));
		this.jobs.expireHolds();
		this.jdbc.update("update tutor_services set status = 'PAUSED' where id = ?", tutor.serviceId());
		this.provider.succeed(reference(payment));
		call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", family, null, 200);
		awaitStatus(booking, "REFUNDED");
		assertThat(this.jdbc.queryForObject("select reason_code from tutoring_refunds where payment_id = ?", String.class, payment)).isEqualTo("LATE_PAYMENT_NOT_OFFERED");
		assertThat(count("select count(*) from tutor_time_blocks where source_id = ? and active", booking)).isZero();
	}

	@Test
	void nobodyDecidesAboutTheirOwnLesson() throws Exception {
		Tutor tutor = tutor("own-tutor");
		Persona adminFamily = admin("own-admin-family");
		this.personas.setDateOfBirth(adminFamily.userId(), java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(40));
		acceptNotice(adminFamily);
		Instant start = at(2, 10);
		UUID booking = booked(adminFamily, learner(adminFamily, "Own"), tutor, start);
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/cancel", adminFamily, map("reasonCode", "SAFETY"), 409)))
			.isEqualTo("tutoring.own_lesson");
		// the platform's own codes only
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/cancel", admin("own-ops"), map("reasonCode", "LEARNER_LINK_ENDED"), 400)))
			.isEqualTo("tutoring.cancel_reason_invalid");
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		call(HttpMethod.POST, BOOKINGS + "/" + booking + "/join", tutor.persona(), map("observe", false), 200);
		present(booking, tutor.id(), start, start.plus(Duration.ofMinutes(60)));
		reconciled(booking);
		this.clock.moveTo(start.plus(Duration.ofHours(2)));
		this.jobs.settle();
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/refund", adminFamily, map("reasonCode", "SAFETY"), 409)))
			.isEqualTo("tutoring.own_lesson");
		call(HttpMethod.POST, BOOKINGS + "/" + booking + "/dispute", adminFamily, map("reasonCode", "OTHER"), 200);
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/dispute-decision", adminFamily, map("outcome", "REFUNDED", "reasonCode", "TUTOR_ABSENT"),
				409))).isEqualTo("tutoring.own_lesson");
		call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/dispute-decision", admin("own-ops-2"), map("outcome", "COMPLETED", "reasonCode", "NO_FAULT_FOUND"), 200);
	}

	@Test
	void aLinkThatNoLongerAllowsBookingCancelsTheLessonsToComeAndKeepsTheLearner() throws Exception {
		Tutor tutor = tutor("narrow-tutor");
		Persona guardian = adult("narrow-guardian");
		UUID child = linkedChild(guardian, "Narrowed");
		UUID learner = id(linkedLearner(guardian, child));
		UUID booking = booked(guardian, learner, tutor, at(2, 10));
		this.jdbc.update("update student_guardians set custody_restricted = true, restriction_note = 'x' where student_id = ? and guardian_id = ?", child,
				guardian.userId());
		UUID link = this.jdbc.queryForObject("select id from student_guardians where student_id = ? and guardian_id = ?", UUID.class, child, guardian.userId());
		this.tx.executeWithoutResult((s) -> this.publisher.publishEvent(new GuardianLinkChanged(link, child, guardian.userId(), null,
				GuardianLinkChanged.Change.UPDATED, null)));
		awaitStatus(booking, "CANCELLED");
		assertThat(this.jdbc.queryForObject("select cancel_reason from tutoring_bookings where id = ?", String.class, booking)).isEqualTo("LEARNER_LINK_ENDED");
		assertThat(count("select count(*) from tutoring_refunds where booking_id = ?", booking)).isEqualTo(1);
		assertThat(count("select count(*) from tutoring_learners where id = ?", learner)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select learner_id from tutoring_bookings where id = ?", UUID.class, booking)).isEqualTo(learner);
	}

	@Test
	void theTutorIsPresentFromHalfTheScheduledMinutes() throws Exception {
		Tutor tutor = tutor("half-tutor");
		Persona family = adult("half-family");
		UUID learner = learner(family, "Half");
		Instant first = at(2, 10);
		Instant second = at(2, 14);
		UUID enough = booked(family, learner, tutor, first);
		UUID short_ = booked(family, learner, tutor, second);
		for (Instant start : new Instant[] { first, second }) {
			UUID b = start.equals(first) ? enough : short_;
			this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
			call(HttpMethod.POST, BOOKINGS + "/" + b + "/join", tutor.persona(), map("observe", false), 200);
			// exactly 30 of 60 minutes counts; one second less does not
			present(b, tutor.id(), start, start.plus(start.equals(first) ? Duration.ofMinutes(30) : Duration.ofMinutes(30).minusSeconds(1)));
			reconciled(b);
		}
		this.clock.moveTo(at(2, 16));
		assertThat(this.jobs.settle()).isEqualTo(2);
		assertThat(status(enough)).isEqualTo("COMPLETED");
		assertThat(status(short_)).isEqualTo("REFUNDED");
		// a stricter setting needs more
		set("tutoring.min_tutor_presence_pct", 80);
		UUID strict = booked(family, learner, tutor, at(3, 10));
		this.clock.moveTo(at(3, 10).minus(Duration.ofMinutes(2)));
		call(HttpMethod.POST, BOOKINGS + "/" + strict + "/join", tutor.persona(), map("observe", false), 200);
		present(strict, tutor.id(), at(3, 10), at(3, 10).plus(Duration.ofMinutes(45)));
		reconciled(strict);
		this.clock.moveTo(at(3, 12));
		this.jobs.settle();
		assertThat(status(strict)).isEqualTo("REFUNDED");
	}

	@Test
	void aLessonWaitingForTheReconciliationNeverHoldsBackOneThatIsReady() throws Exception {
		Tutor tutor = tutor("wait-tutor");
		Persona family = adult("wait-family");
		UUID learner = learner(family, "Waiting");
		Instant early = at(2, 8);
		Instant later = at(2, 12);
		UUID waiting = booked(family, learner, tutor, early);
		UUID ready = booked(family, learner, tutor, later);
		for (Instant start : new Instant[] { early, later }) {
			UUID b = start.equals(early) ? waiting : ready;
			this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
			call(HttpMethod.POST, BOOKINGS + "/" + b + "/join", tutor.persona(), map("observe", false), 200);
			present(b, tutor.id(), start, start.plus(Duration.ofMinutes(60)));
		}
		reconciled(ready);
		this.clock.moveTo(later.plus(Duration.ofHours(2)));
		assertThat(this.jobs.settle()).isEqualTo(1);
		assertThat(status(waiting)).isEqualTo("IN_PROGRESS");
		assertThat(status(ready)).isEqualTo("COMPLETED");
	}

}
