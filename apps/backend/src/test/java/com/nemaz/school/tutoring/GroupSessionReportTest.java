package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.GroupReferences;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/**
 * M47b, {@code TUTORING_GROUP_SESSION} as a reportable target (docs/Safeguarding_Rules.md S1.1, CLAUDE.md "a new owner of reportable
 * content"): a session of a weekly time is reported by its tutor or by a booking adult whose enrolment paid for it and by nobody else; the
 * case is a platform case with one open case per session, it keeps the reported party and the reporters out of it, the case-bound read
 * shows facts only (never a family or a child), and there is nothing to hide or remove.
 */
@IntegrationTest
class GroupSessionReportTest extends GroupTestSupport {

	private static final String REPORTS = "/api/v1/moderation/reports";

	private static final String CASES = "/api/v1/moderation/cases/";

	private JsonNode report(Persona who, UUID session, int status) throws Exception {
		return call(HttpMethod.POST, REPORTS, who, map("targetType", "TUTORING_GROUP_SESSION", "targetId", session, "reasonCode", "INAPPROPRIATE"), status);
	}

	private UUID caseOf(UUID session) {
		return this.jdbc.queryForObject("select id from moderation_cases where target_type = 'TUTORING_GROUP_SESSION' and target_id = ?", UUID.class, session);
	}

	@Test
	void theTutorAndAFamilyWithAPaidPlaceMayReportASessionAndNobodyElse() throws Exception {
		Tutor tutor = tutor("grep-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Reported class", 1, 4, 40_000), 5, 10, 2, null);
		List<UUID> sessions = sessionsOf(section);
		Persona family = adult("grep-family");
		Persona second = adult("grep-second");
		enrolled(family, learner(family, "Reported"), section);
		enrolled(second, learner(second, "Another"), section);
		// another adult, another tutor, a family that only holds (not paid) and the platform's people are told the same as for a session that
		// does not exist
		assertThat(code(report(adult("grep-stranger"), sessions.get(0), 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(tutor("grep-other-tutor").persona(), sessions.get(0), 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(admin("grep-admin"), sessions.get(0), 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(family, UUID.randomUUID(), 404))).isEqualTo("moderation.target_not_found");
		Persona holder = adult("grep-holder");
		enrol(holder, learner(holder, "Holder"), section, 201);
		assertThat(code(report(holder, sessions.get(0), 404))).isEqualTo("moderation.target_not_found");
		// a student or a managed account is refused like everybody who cannot see it
		UUID child = linkedChild(family, "Childish");
		Persona childPersona = this.personas.personaFor("grep-child", child);
		assertThat(code(report(childPersona, sessions.get(0), 404))).isEqualTo("moderation.target_not_found");
		// a family reports: the tutor is the subject of the platform case, and nobody else is named
		report(family, sessions.get(0), 201);
		UUID caseId = caseOf(sessions.get(0));
		assertThat(this.jdbc.queryForObject("select queue from moderation_cases where id = ?", String.class, caseId)).isEqualTo("PLATFORM");
		assertThat(this.jdbc.queryForObject("select school_id from moderation_cases where id = ?", UUID.class, caseId)).isNull();
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isEqualTo(tutor.id());
		// the same person's second report of the same open session is the same report (200, not a new one)
		report(family, sessions.get(0), 200);
		// one open case per session: the other family's and the tutor's reports join it
		report(second, sessions.get(0), 201);
		report(tutor.persona(), sessions.get(0), 201);
		assertThat(this.jdbc.queryForObject("select report_count from moderation_cases where id = ?", Integer.class, caseId)).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select count(*) from moderation_cases where target_id = ?", Integer.class, sessions.get(0))).isEqualTo(1);
		// the other session of the same time is another target with its own case
		report(family, sessions.get(1), 201);
		assertThat(caseOf(sessions.get(1))).isNotEqualTo(caseId);
		// a session is the family's to report only while its enrolment pays for it: after a full cancellation (every session refunded) the
		// family has nothing of this time to report, and the tutor still has
		call(HttpMethod.POST, ENROLMENTS + "/" + enrolmentOf(section, second) + "/cancel", second, map("reasonCode", "OTHER"), 200);
		assertThat(code(report(second, sessions.get(1), 404))).isEqualTo("moderation.target_not_found");
		assertThat(code(report(second, sessions.get(0), 404))).isEqualTo("moderation.target_not_found");
		report(tutor.persona(), sessions.get(1), 201);
	}

	private UUID enrolmentOf(UUID section, Persona family) {
		return this.jdbc.queryForObject("select id from tutoring_group_enrolments where section_id = ? and booked_by = ? and status = 'CONFIRMED'", UUID.class,
				section, family.userId());
	}

	@Test
	void theTutorReportingFirstMakesACaseThatNamesNoFamily() throws Exception {
		Tutor tutor = tutor("grep2-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Tutor reports", 1, 4, 40_000), 5, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona family = adult("grep2-family");
		enrolled(family, learner(family, "Firstname"), section);
		report(tutor.persona(), session, 201);
		UUID caseId = caseOf(session);
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isNull();
		// the family's report joins it
		report(family, session, 201);
		assertThat(this.jdbc.queryForObject("select report_count from moderation_cases where id = ?", Integer.class, caseId)).isEqualTo(2);
		Persona moderator = this.personas.platformModerator("grep2-moderator");
		assertThat(call(HttpMethod.GET, "/api/v1/platform/moderation/cases", moderator, null, 200).toString()).contains(caseId.toString());
		JsonNode detail = call(HttpMethod.GET, CASES + caseId, moderator, null, 200);
		assertThat(detail.get("summary").get("targetType").asString()).isEqualTo("TUTORING_GROUP_SESSION");
		// the case-bound read: facts, the session's reference, the tutor's role label and id, and nothing about a family or a child
		JsonNode content = call(HttpMethod.GET, CASES + caseId + "/content", moderator, null, 200);
		assertThat(content.get("kind").asString()).isEqualTo("TEXT");
		String text = content.get("items").get(0).get("text").asString();
		assertThat(text).contains("reference=" + GroupReferences.session(session), "status=SCHEDULED", "session=1 of 1", "timeZone=UTC", "minutes=60",
				"format=VIDEO", "weeklyTime=MIN_REACHED", "paidPlaces=1", "TUTOR=" + tutor.id());
		assertThat(content.get("items").get(0).get("authorRole").asString()).isEqualTo("TUTOR");
		assertThat(content.toString()).doesNotContain("Firstname", family.userId().toString(), "birth", "grade", "age");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'moderation.case.content_read' and target_id = ?", Integer.class,
				caseId)).isEqualTo(1);
		// the people of the case cannot open it
		assertThat(perform(HttpMethod.GET, CASES + caseId, tutor.persona(), null).andReturn().getResponse().getStatus()).isIn(403, 404);
		assertThat(perform(HttpMethod.GET, CASES + caseId, family, null).andReturn().getResponse().getStatus()).isIn(403, 404);
	}

	@Test
	void aTutorWhoReportsFirstCannotShieldThemselfFromAFamilysLaterReport() throws Exception {
		Tutor tutor = tutor("grep4-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Shield class", 1, 4, 40_000), 5, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona family = adult("grep4-family");
		enrolled(family, learner(family, "Shielded"), section);
		report(tutor.persona(), session, 201);
		UUID caseId = caseOf(session);
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isNull();
		// the family's report names the tutor as the subject of the one open case
		report(family, session, 201);
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isEqualTo(tutor.id());
		assertThat(this.jdbc.queryForObject("select count(*) from moderation_cases where target_id = ?", Integer.class, session)).isEqualTo(1);
		Persona moderator = this.personas.platformModerator("grep4-moderator");
		call(HttpMethod.POST, CASES + caseId + "/decision", moderator, map("decision", "WARN_USER", "reason", "A warning for the tutor"), 200);
		assertThat(this.jdbc.queryForObject("select count(*) from account_warnings where user_id = ? and case_id = ?", Integer.class, tutor.id(), caseId))
			.isEqualTo(1);
		// the tutor's report stays as evidence, but the tutor is not told "reviewed" about their own case; the family is
		assertThat(this.jdbc.queryForObject("select count(*) from content_reports where case_id = ?", Integer.class, caseId)).isEqualTo(2);
		assertThat(notices(tutor.id(), "REPORT_REVIEWED")).isZero();
		assertThat(notices(family.userId(), "REPORT_REVIEWED")).isEqualTo(1);
	}

	@Test
	void aFamilyReportingFirstThenTheTutorLeavesTheTutorUnnotifiedAtResolution() throws Exception {
		Tutor tutor = tutor("grep5-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Reverse class", 1, 4, 40_000), 5, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona family = adult("grep5-family");
		enrolled(family, learner(family, "Reverse"), section);
		report(family, session, 201);
		UUID caseId = caseOf(session);
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isEqualTo(tutor.id());
		report(tutor.persona(), session, 201);
		// the later report of the person the case is about does not change the subject
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isEqualTo(tutor.id());
		Persona moderator = this.personas.platformModerator("grep5-moderator");
		call(HttpMethod.POST, CASES + caseId + "/decision", moderator, map("decision", "WARN_USER", "reason", "A warning for the tutor"), 200);
		assertThat(notices(tutor.id(), "REPORT_REVIEWED")).isZero();
		assertThat(notices(family.userId(), "REPORT_REVIEWED")).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from content_reports where case_id = ?", Integer.class, caseId)).isEqualTo(2);
	}

	@Test
	void thereIsNothingToHideOrRemoveButTheCaseCanBeDecidedOtherwise() throws Exception {
		Tutor tutor = tutor("grep3-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Decided class", 1, 4, 40_000), 5, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona family = adult("grep3-family");
		UUID enrolment = enrolled(family, learner(family, "Decided"), section);
		report(family, session, 201);
		UUID caseId = caseOf(session);
		Persona moderator = this.personas.platformModerator("grep3-moderator");
		for (String decision : new String[] { "HIDE", "REMOVE" }) {
			assertThat(code(call(HttpMethod.POST, CASES + caseId + "/decision", moderator, map("decision", decision, "reason", "Taking it down"), 400)))
				.isEqualTo("moderation.decision_not_applicable");
		}
		assertThat(this.jdbc.queryForObject("select status from moderation_cases where id = ?", String.class, caseId)).isEqualTo("OPEN");
		// the enrolment and the weekly time are untouched by anything the case did
		assertThat(enrolmentStatus(enrolment)).isEqualTo("CONFIRMED");
		call(HttpMethod.POST, CASES + caseId + "/decision", moderator, map("decision", "NO_ACTION", "reason", "Looked at, nothing found"), 200);
		assertThat(this.jdbc.queryForObject("select status from moderation_cases where id = ?", String.class, caseId)).isEqualTo("RESOLVED");
		assertThat(enrolmentStatus(enrolment)).isEqualTo("CONFIRMED");
		assertThat(sectionStatus(section)).isEqualTo("MIN_REACHED");
	}

}
