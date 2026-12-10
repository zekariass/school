package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.LearnerLinkEvents;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

/**
 * M46 what a lesson's basis takes with it: a learner or a service with a lesson to come cannot be deleted; a suspended tutor's, a revoked
 * link's and an erased person's lessons are cancelled with a full refund; the export and the erasure of bookings and money (accounting
 * rows kept with the person's links set to null); and the canary: a learner's first name and a dispute note never reach a log, an
 * audit row, an event, a notification or the idempotency store.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class TutoringLessonGovernanceTest extends BookingTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	LearnerLinkEvents links;

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("tutoring")).findFirst().orElseThrow();
	}

	@Test
	void aLearnerAndAServiceWithALessonToComeCannotBeDeleted() throws Exception {
		Tutor tutor = tutor("ref-tutor");
		Persona family = adult("ref-family");
		UUID learner = learner(family, "Kept");
		UUID booking = held(family, learner, tutor, at(2, 10));
		assertThat(code(call(HttpMethod.DELETE, LEARNERS + "/" + learner, family, null, 409))).isEqualTo("tutoring.learner_has_bookings");
		assertThat(code(call(HttpMethod.DELETE, "/api/v1/tutors/me/services/" + tutor.serviceId(), tutor.persona(), null, 409)))
			.isEqualTo("tutor.service_has_bookings");
		// once the hold ran out the learner may go (the booking keeps its row, its learner set to null); the service still may not
		this.clock.advance(Duration.ofMinutes(16));
		this.jobs.expireHolds();
		call(HttpMethod.DELETE, LEARNERS + "/" + learner, family, null, 204);
		assertThat(this.jdbc.queryForObject("select learner_id from tutoring_bookings where id = ?", UUID.class, booking)).isNull();
		call(HttpMethod.DELETE, "/api/v1/tutors/me/services/" + tutor.serviceId(), tutor.persona(), null, 409);
	}

	@Test
	void aSuspendedTutorsLessonsAreCancelledAndRefunded() throws Exception {
		Tutor tutor = tutor("susp-tutor");
		Persona family = adult("susp-family");
		UUID learner = learner(family, "Suspended");
		UUID paid = booked(family, learner, tutor, at(2, 10));
		UUID hold = held(family, learner(family, "Holding"), tutor, at(2, 14));
		call(HttpMethod.POST, "/api/v1/platform/tutors/" + tutor.id() + "/suspend", this.personas.platformModerator("susp-moderator"), map("reasonCode", "OTHER"), 204);
		awaitStatus(paid, "CANCELLED");
		awaitStatus(hold, "EXPIRED");
		assertThat(this.jdbc.queryForObject("select cancelled_by_role || ':' || cancel_reason from tutoring_bookings where id = ?", String.class, paid))
			.isEqualTo("PLATFORM:TUTOR_SUSPENDED");
		assertThat(this.jdbc.queryForObject("select status from tutoring_refunds where booking_id = ?", String.class, paid)).isEqualTo("REQUESTED");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(family.userId(), "TUTORING_LESSON_CANCELLED") == 1);
	}

	@Test
	void aLinkThatEndedTakesItsLearnerAndCancelsItsLessons() throws Exception {
		Tutor tutor = tutor("link-end-tutor");
		Persona guardian = adult("link-end-guardian");
		UUID child = linkedChild(guardian, "Linked");
		UUID learner = id(linkedLearner(guardian, child));
		UUID booking = booked(guardian, learner, tutor, at(2, 10));
		this.jdbc.update("update student_guardians set status = 'REVOKED', revoked_at = now(), updated_at = now() - interval '31 days' where student_id = ? and guardian_id = ?",
				child, guardian.userId());
		assertThat(this.links.sweep()).isEqualTo(1);
		assertThat(status(booking)).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select cancel_reason from tutoring_bookings where id = ?", String.class, booking)).isEqualTo("LEARNER_LINK_ENDED");
		assertThat(this.jdbc.queryForObject("select learner_id from tutoring_bookings where id = ?", UUID.class, booking)).isNull();
		assertThat(count("select count(*) from tutoring_refunds where booking_id = ?", booking)).isEqualTo(1);
	}

	@Test
	void theExportListsTheLessonsAndTheErasureKeepsTheAccountingRowsWithoutThePerson() throws Exception {
		Tutor tutor = tutor("erase-tutor");
		Persona family = adult("erase-family");
		UUID learner = learner(family, "Erased");
		Instant start = at(2, 10);
		UUID past = booked(family, learner, tutor, start);
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		join(tutor.persona(), past, false);
		present(past, tutor.id(), start, start.plus(Duration.ofMinutes(60)));
		reconciled(past);
		this.clock.moveTo(start.plus(Duration.ofHours(2)));
		this.jobs.settle();
		call(HttpMethod.POST, BOOKINGS + "/" + past + "/dispute", family, map("reasonCode", "OTHER", "note", "A note of the family"), 200);
		this.clock.reset();
		UUID future = booked(family, learner, tutor, at(5, 10));
		// the export: the family's bookings with their own note; the tutor's lessons without the learner, and the ledger
		ExportSection mine = hook().export(new DataSubject(family.userId()));
		String exported = this.json.writeValueAsString(mine);
		assertThat(exported).contains(past.toString(), future.toString(), "A note of the family", "Erased");
		ExportSection taught = hook().export(new DataSubject(tutor.id()));
		String tutorExport = this.json.writeValueAsString(taught);
		assertThat(tutorExport).contains(past.toString(), "EARNING_PENDING").doesNotContain("Erased", "A note of the family", family.userId().toString());
		// the erasure: the future lesson is cancelled and refunded (quietly), the note and the links go, the money rows stay
		// in a transaction, as governance runs it: the hook cancels quietly and publishes the ids; the listener tells the tutor after the commit
		ErasureResult result = this.tx.execute((s) -> hook().erase(new ErasureContext(Ids.newId(), family.userId(), family.userId(), Set.of())));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(status(future)).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select cancel_reason from tutoring_bookings where id = ?", String.class, future)).isEqualTo("ACCOUNT_ERASED");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(tutor.id(), "TUTORING_LESSON_CANCELLED") == 1);
		assertThat(notices(family.userId(), "TUTORING_LESSON_CANCELLED")).isZero();
		assertThat(count("select count(*) from tutoring_bookings where booked_by = ?", family.userId())).isZero();
		assertThat(count("select count(*) from tutoring_bookings where id in (?, ?)", past, future)).isEqualTo(2);
		assertThat(this.jdbc.queryForObject("select note from tutoring_disputes where booking_id = ?", String.class, past)).isNull();
		assertThat(count("select count(*) from tutoring_learners where owner_user_id = ?", family.userId())).isZero();
		assertThat(count("select count(*) from tutoring_refunds where booking_id = ?", future)).isEqualTo(1);
		// the tutor's erasure keeps the ledger as a legal record
		ErasureResult tutorResult = hook().erase(new ErasureContext(Ids.newId(), tutor.id(), tutor.id(), Set.of()));
		assertThat(tutorResult.retained()).contains(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from tutor_wallet_entries where tutor_id = ?", tutor.id())).isEqualTo(2);
		// idempotent
		assertThat(hook().erase(new ErasureContext(Ids.newId(), family.userId(), family.userId(), Set.of())).outcome())
			.isIn(ErasureResult.Outcome.NOTHING_HELD, ErasureResult.Outcome.ERASED);
	}

	private static final String CANARY = "CANARYLESSON";

	@Test
	void aLearnersFirstNameAndADisputeNoteStayInTheirOwnRows(CapturedOutput output) throws Exception {
		Tutor tutor = tutor("canary-tutor");
		Persona family = adult("canary-family");
		UUID learner = learner(family, CANARY + "Child");
		Instant start = at(2, 10);
		// with an Idempotency-Key, so the stored answer is searched too
		var response = this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BOOKINGS)
			.with(family.bearer())
			.header("Idempotency-Key", UUID.randomUUID().toString())
			.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(map("learnerId", learner, "tutorId", tutor.id(), "serviceId", tutor.serviceId(), "durationMinutes", 60,
					"startsAt", start.toString())))).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(201);
		UUID booking = id(this.json.readTree(response.getContentAsString()));
		assertThat(count("select count(*) from idempotency_keys where user_id = ?", family.userId())).isEqualTo(1);
		pay(family, booking);
		hold(family, learner, tutor, start, 60, 409);
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		join(tutor.persona(), booking, false);
		join(family, booking, false);
		call(HttpMethod.GET, LESSONS + "/" + booking, tutor.persona(), null, 200);
		call(HttpMethod.GET, BOOKINGS, family, null, 200);
		present(booking, tutor.id(), start, start.plus(Duration.ofMinutes(60)));
		reconciled(booking);
		this.clock.moveTo(start.plus(Duration.ofHours(2)));
		this.jobs.settle();
		call(HttpMethod.POST, BOOKINGS + "/" + booking + "/dispute", family, map("reasonCode", "CONDUCT", "note", CANARY + " note"), 200);
		call(HttpMethod.GET, PLATFORM + "/bookings/" + booking, admin("canary-ops"), null, 200);
		call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/dispute-decision", admin("canary-ops-2"), map("outcome", "REFUNDED", "reasonCode", "CONDUCT"), 200);
		await().atMost(Duration.ofSeconds(15))
			.until(() -> count("select count(*) from event_publication where completion_date is null and serialized_event like ?", "%" + booking + "%") == 0);

		List<String> audit = this.jdbc.queryForList(
				"select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where action like 'tutoring.%' or action like 'classroom.%'", String.class);
		assertThat(audit).isNotEmpty();
		assertThat(String.join("\n", audit)).doesNotContain(CANARY);
		assertThat(String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class))).doesNotContain(CANARY);
		for (UUID person : new UUID[] { family.userId(), tutor.id() }) {
			assertThat(String.join("\n", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where user_id = ?",
					String.class, person))).doesNotContain(CANARY, "35000", "35,000");
		}
		assertThat(String.join("\n", this.jdbc.queryForList("select coalesce(response_body::text, '') from idempotency_keys where user_id = ?", String.class,
				family.userId()))).doesNotContain(CANARY);
		assertThat(output.getAll()).doesNotContain(CANARY);
		// where they belong
		assertThat(count("select count(*) from tutoring_disputes where note like ?", CANARY + "%")).isEqualTo(1);
	}

}
