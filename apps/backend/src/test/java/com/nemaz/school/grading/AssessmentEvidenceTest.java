package com.nemaz.school.grading;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Learning objectives on assessments (M16 tagging, owned by grading's policy) and the evidence feed: publishing the results of a
 * tagged assessment records one piece of evidence per published mark and objective; nothing for absent, excused or blank results,
 * nothing while the curriculum feature is off, and the same row again for a corrected mark.
 */
@IntegrationTest
class AssessmentEvidenceTest extends GradingTestSupport {

	private record Curriculum(UUID version, UUID first, UUID second, UUID draftObjective) {
	}

	@AfterEach
	void removeCurriculumOverrides() {
		this.jdbc.update("delete from feature_overrides where feature_key = 'curriculum'");
	}

	private void curriculumFeature(UUID school, boolean on) {
		this.configuration.setFeatureOverride("curriculum", SettingScope.school(school), on, null, this.personas.platformAdmin().userId());
	}

	/** An ACTIVE curriculum version of the school's country with two objectives, and a draft version with one. */
	private Curriculum curriculum(UUID school) {
		String country = this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, school);
		UUID system = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, ?, ?, 'Test system')", system, country, "EV_" + System.nanoTime());
		UUID version = version(system, "ACTIVE", "current_date - 365");
		UUID first = objective(version, "OBJ-1");
		UUID second = objective(version, "OBJ-2");
		UUID draft = objective(version(system, "DRAFT", "current_date"), "OBJ-D");
		return new Curriculum(version, first, second, draft);
	}

	private UUID version(UUID system, String status, String from) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status) values (?, ?, 'Test curriculum', ?, "
				+ from + ", ?)", id, system, "v" + System.nanoTime(), status);
		return id;
	}

	private UUID objective(UUID version, String code) {
		UUID level = Ids.newId();
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, ?, '{\"en\":\"L\"}'::jsonb, 1)", level, version, code);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, ?, '{\"en\":\"S\"}'::jsonb)", subject, version, code);
		UUID topic = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, title_i18n, sequence)
				values (?, ?, ?, ?, '{"en":"T"}'::jsonb, 1)""", topic, version, subject, level);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, sequence)
				values (?, ?, ?, ?, '{"en":"Do the thing"}'::jsonb, 1)""", id, version, topic, code);
		return id;
	}

	private String objectives(G g, UUID assessment) {
		return g.assessments() + "/" + assessment + "/objectives";
	}

	private List<BigDecimal> evidenceScores(UUID student, UUID objective) {
		return this.jdbc.queryForList("select score_normalized from learning_evidence where student_id = ? and learning_objective_id = ? order by created_at", BigDecimal.class,
				student, objective);
	}

	private int evidenceCount(UUID school) {
		return this.jdbc.queryForObject("select count(*) from learning_evidence where school_id = ?", Integer.class, school);
	}

	private void awaitEvidence(UUID school, int count) {
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(evidenceCount(school)).isEqualTo(count));
	}

	@Test
	void whoMayTagAnAssessmentFollowsTheGradebook() throws Exception {
		G g = g("ev1");
		curriculumFeature(g.schoolId(), true);
		Curriculum c = curriculum(g.schoolId());
		UUID maths = assessment(g, g.class1A(), g.maths(), g.period1(), "Maths", 10, null, g.mathsTeacher());
		Object both = map("objectiveIds", List.of(c.first(), c.second()));
		JsonNode tagged = call(HttpMethod.PUT, objectives(g, maths), g.mathsTeacher(), both, 200);
		assertThat(tagged).hasSize(2);
		assertThat(get(objectives(g, maths), g.lead())).hasSize(2);
		assertThat(get(objectives(g, maths), g.admin())).hasSize(2);
		// an assessment of another subject is not the English teacher's: 404 for reading and tagging
		assertThat(failure(HttpMethod.GET, objectives(g, maths), g.englishTeacher(), null, 404)).isEqualTo("grading.assessment_not_found");
		assertThat(failure(HttpMethod.PUT, objectives(g, maths), g.englishTeacher(), both, 404)).isEqualTo("grading.assessment_not_found");
		// an assistant, a student, a guardian, a stranger, another school's administrator
		assertThat(failure(HttpMethod.PUT, objectives(g, maths), g.assistant(), both, 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.GET, objectives(g, maths), g.studentA1(), null, 403)).isEqualTo("grading.not_allowed");
		for (Persona p : List.of(g.gA1(), g.outsider(), g.otherAdmin())) {
			assertThat(statusOf(HttpMethod.GET, objectives(g, maths), p, null)).isEqualTo(404);
			assertThat(statusOf(HttpMethod.PUT, objectives(g, maths), p, both)).isEqualTo(404);
		}
		// an objective that cannot be tagged, and too many
		assertThat(failure(HttpMethod.PUT, objectives(g, maths), g.lead(), map("objectiveIds", List.of(c.draftObjective())), 422)).isEqualTo("curriculum.objective_unavailable");
		assertThat(statusOf(HttpMethod.PUT, objectives(g, maths), g.lead(), map("objectiveIds", java.util.Collections.nCopies(51, c.first())))).isEqualTo(400);
		// the policy is the owner's: the port itself answers the same way to the same people
		call(HttpMethod.PUT, objectives(g, maths), g.lead(), map("objectiveIds", List.of(c.first())), 200);
		assertThat(get(objectives(g, maths), g.mathsTeacher())).hasSize(1);
		// deleting an assessment takes its tags with it
		UUID empty = assessment(g, g.class1A(), g.maths(), g.period1(), "Empty", 10, null, g.lead());
		call(HttpMethod.PUT, objectives(g, empty), g.lead(), both, 200);
		call(HttpMethod.DELETE, g.assessments() + "/" + empty, g.lead(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where target_type = 'ASSESSMENT' and target_id = ?", Integer.class, empty)).isZero();
	}

	@Test
	void theFeatureShipsOffAndAPublishedAssessmentTakesNoNewTags() throws Exception {
		G g = g("ev2");
		Curriculum c = curriculum(g.schoolId());
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Maths", 10, null, g.lead());
		// curriculum off: nothing to read, nothing to write
		assertThat(get(objectives(g, exam), g.lead())).isEmpty();
		assertThat(failure(HttpMethod.PUT, objectives(g, exam), g.lead(), map("objectiveIds", List.of(c.first())), 403)).isEqualTo("curriculum.feature_disabled");
		curriculumFeature(g.schoolId(), true);
		call(HttpMethod.PUT, objectives(g, exam), g.lead(), map("objectiveIds", List.of(c.first())), 200);
		enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 5));
		publishAssessment(g, g.class1A(), exam, g.lead());
		assertThat(failure(HttpMethod.PUT, objectives(g, exam), g.lead(), map("objectiveIds", List.of(c.second())), 409)).isEqualTo("grading.assessment_published");
		// readable still
		assertThat(get(objectives(g, exam), g.mathsTeacher())).hasSize(1);
	}

	@Test
	void publishingFeedsOneEvidenceRowPerMarkAndObjectiveNotMastery() throws Exception {
		G g = g("ev3");
		curriculumFeature(g.schoolId(), true);
		Curriculum c = curriculum(g.schoolId());
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Maths", 40, null, g.mathsTeacher());
		call(HttpMethod.PUT, objectives(g, exam), g.mathsTeacher(), map("objectiveIds", List.of(c.first(), c.second())), 200);
		enter(g, g.class1A(), exam, g.mathsTeacher(), mark(g.a1(), 34), map("studentId", g.a2(), "absent", true));
		// nothing before publication
		assertThat(evidenceCount(g.schoolId())).isZero();
		publishAssessment(g, g.class1A(), exam, g.mathsTeacher());
		awaitEvidence(g.schoolId(), 2);
		assertThat(evidenceScores(g.a1(), c.first())).hasSize(1);
		assertThat(evidenceScores(g.a1(), c.first()).get(0)).isEqualByComparingTo("0.85");
		assertThat(evidenceScores(g.a1(), c.second()).get(0)).isEqualByComparingTo("0.85");
		// absent: no evidence; the source is the result, the recorder the teacher
		assertThat(evidenceScores(g.a2(), c.first())).isEmpty();
		UUID result = this.jdbc.queryForObject("select id from assessment_results where assessment_id = ? and student_id = ?", UUID.class, exam, g.a1());
		assertThat(this.jdbc.queryForObject("select source_type || ':' || source_id || ':' || recorded_by from learning_evidence where student_id = ? and learning_objective_id = ?",
				String.class, g.a1(), c.first())).isEqualTo("ASSESSMENT_RESULT:" + result + ":" + g.mathsTeacher().userId());
		// no mastery is written by anything here (evidence is not mastery: only a teacher writes mastery, through the curriculum module)
		assertThat(this.jdbc.queryForObject("select count(*) from mastery_records where school_id = ?", Integer.class, g.schoolId())).isZero();
		// a corrected mark after taking results back replaces the row (same source), it does not add one
		call(HttpMethod.POST, g.assessments() + "/" + exam + "/unpublish", g.admin(), map("reasonCode", "CORRECTION"), 200);
		assertThat(evidenceCount(g.schoolId())).isEqualTo(2);
		enter(g, g.class1A(), exam, g.mathsTeacher(), markAt(g.a1(), 20, 2));
		publishAssessment(g, g.class1A(), exam, g.mathsTeacher());
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(evidenceScores(g.a1(), c.first()).get(0)).isEqualByComparingTo("0.5"));
		assertThat(evidenceCount(g.schoolId())).isEqualTo(2);
	}

	@Test
	void anUntaggedAssessmentOrASchoolWithTheFeatureOffFeedsNothing() throws Exception {
		G g = g("ev4");
		Curriculum c = curriculum(g.schoolId());
		// no tags
		UUID plain = assessment(g, g.class1A(), g.maths(), g.period1(), "Plain", 10, null, g.lead());
		enter(g, g.class1A(), plain, g.lead(), mark(g.a1(), 5));
		publishAssessment(g, g.class1A(), plain, g.lead());
		// tagged while the feature was on, published after it was switched off: the publication works and writes no evidence
		curriculumFeature(g.schoolId(), true);
		UUID tagged = assessment(g, g.class1A(), g.maths(), g.period1(), "Tagged", 10, null, g.lead());
		call(HttpMethod.PUT, objectives(g, tagged), g.lead(), map("objectiveIds", List.of(c.first())), 200);
		enter(g, g.class1A(), tagged, g.lead(), mark(g.a1(), 5));
		curriculumFeature(g.schoolId(), false);
		publishAssessment(g, g.class1A(), tagged, g.lead());
		settle(g.schoolId());
		assertThat(evidenceCount(g.schoolId())).isZero();
		// the results are published all the same
		assertThat(get(g.grading() + "/results?studentId=" + g.a1(), g.gA1()).get("items")).hasSize(2);
	}

	@Test
	void evidenceNeverLeaksIntoAuditEventsOrNotifications() throws Exception {
		G g = g("ev5");
		curriculumFeature(g.schoolId(), true);
		Curriculum c = curriculum(g.schoolId());
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Maths", 100, null, g.lead());
		call(HttpMethod.PUT, objectives(g, exam), g.lead(), map("objectiveIds", List.of(c.first())), 200);
		enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 63.37));
		publishAssessment(g, g.class1A(), exam, g.lead());
		awaitEvidence(g.schoolId(), 1);
		awaitInbox(g.gA1().userId(), 1);
		settle(g.schoolId());
		String events = String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication where event_type like 'com.nemaz.school.grading.%'", String.class));
		assertThat(events).doesNotContain("63.37").doesNotContain("0.6337").contains(c.first().toString());
		String audit = String.join("\n", this.jdbc.queryForList("select action || coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, g.schoolId()));
		assertThat(audit).doesNotContain("63.37").doesNotContain("0.6337");
		Map<String, Object> row = this.jdbc.queryForMap("select count(*) as n from notifications where school_id = ? and (body like '%63%' or title like '%63%')", g.schoolId());
		assertThat(row.get("n")).isEqualTo(0L);
	}

}
