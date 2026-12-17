package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

/**
 * M47c canary: the family's note on a dispute of a group session (and the learner's first name) stays in {@code tutoring_disputes}: never in
 * audit rows, stored events, notifications, the idempotency store, the application log, the tutor's views, the family's own views, the
 * operations queue or a refund row; the single operations read is the one place it is shown. A class of its own, with its own marker.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class GroupDisputeNoTextLeakTest extends GroupTestSupport {

	private static final String MARK = "M47C-DISPUTE-NOTE-LEAK";

	private static final String CHILD = "Leakchild";

	@Test
	void theFamilysWordsInADisputeOfAGroupSessionStayInTheirOwnRow(CapturedOutput output) throws Exception {
		set("classroom.presets.group_learner_video", "grp_learner_v");
		set("classroom.presets.learner_video", "one_learner_v");
		set("classroom.presets.host_video", "host_v");
		Tutor tutor = tutor("gdleak-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Leak circle", 1, 4, 40_000), 3, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona family = adult("gdleak-family");
		UUID enrolment = enrolled(family, learner(family, CHILD), section);
		Instant start = this.jdbc.queryForObject("select starts_at from tutoring_group_sessions where id = ?", java.sql.Timestamp.class, session).toInstant();
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		assertThat(joinSession(tutor.persona(), session, false).getStatus()).isEqualTo(200);
		presentInSession(session, tutor.id(), start, start.plus(Duration.ofMinutes(60)));
		reconciledSession(session);
		this.clock.moveTo(start.plus(Duration.ofMinutes(80)));
		this.groupJobs.settle();

		JsonNode disputed = call(HttpMethod.POST, ENROLMENTS + "/" + enrolment + "/sessions/" + session + "/dispute", family,
				map("reasonCode", "CONDUCT", "note", MARK + " the tutor was rude to " + CHILD), 200);
		assertThat(disputed.toString()).doesNotContain(MARK);
		assertThat(call(HttpMethod.GET, ENROLMENTS + "/" + enrolment, family, null, 200).toString()).doesNotContain(MARK);
		assertThat(call(HttpMethod.GET, TEACHING + "/group-sections/" + section, tutor.persona(), null, 200).toString()).doesNotContain(MARK);
		Persona ops = admin("gdleak-ops");
		JsonNode queue = call(HttpMethod.GET, PLATFORM + "/group-disputes?limit=100", ops, null, 200);
		assertThat(queue.toString()).doesNotContain(MARK).doesNotContain(CHILD);
		UUID dispute = this.jdbc.queryForObject("select id from tutoring_disputes where group_enrolment_id = ?", UUID.class, enrolment);
		// the single read is where the words are shown
		assertThat(call(HttpMethod.GET, PLATFORM + "/group-disputes/" + dispute, ops, null, 200).get("note").asString()).startsWith(MARK);
		call(HttpMethod.POST, PLATFORM + "/group-disputes/" + dispute + "/decision", ops, map("outcome", "REFUNDED", "reasonCode", "CONDUCT"), 200);
		assertThat(call(HttpMethod.GET, PLATFORM_GROUPS + "/group-enrolments/" + enrolment, ops, null, 200).toString()).doesNotContain(MARK);
		assertThat(call(HttpMethod.GET, PLATFORM + "/refunds?limit=100", admin("gdleak-finance"), null, 200).toString()).doesNotContain(MARK);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs", String.class);
		assertThat(String.join("\n", audit)).doesNotContain(MARK).doesNotContain(CHILD);
		assertThat(count("select count(*) from audit_logs where action like 'tutoring.group_%dispute%'")).isGreaterThanOrEqualTo(3);
		assertThat(String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class))).doesNotContain(MARK);
		assertThat(String.join("\n", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications",
				String.class))).doesNotContain(MARK).doesNotContain(CHILD);
		assertThat(String.join("\n", this.jdbc.queryForList("select coalesce(response_body::text, '') from idempotency_keys", String.class)))
			.doesNotContain(MARK);
		assertThat(output.getAll()).doesNotContain(MARK);
		// the words exist where they belong, once
		assertThat(count("select count(*) from tutoring_disputes where group_enrolment_id = ? and note like ?", enrolment, MARK + "%")).isEqualTo(1);
	}

}
