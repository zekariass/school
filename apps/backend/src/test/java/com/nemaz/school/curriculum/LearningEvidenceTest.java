package com.nemaz.school.curriculum;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.error.ApiException;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The evidence write port (M16a): one row per (student, objective, source), validated before it is written, silent while a
 * school has the feature off, audited without the score, and never readable through the API.
 */
@IntegrationTest
class LearningEvidenceTest extends CurriculumTestSupport {

	@Autowired
	LearningEvidence evidence;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping handlerMappings;

	private record Setup(UUID school, UUID student, Mini curriculum) {
	}

	private Setup setup(String label) {
		UUID school = curriculumSchool(label);
		UUID student = this.personas.newStudent(school, label + "-student");
		return new Setup(school, student, inForce(countryOf(school)));
	}

	private EvidenceRecord record(Setup s, UUID objective, EvidenceSource source, UUID sourceId, String score) {
		return new EvidenceRecord(s.student, s.school, objective, source, sourceId, (score == null) ? null : new BigDecimal(score),
				Instant.parse("2027-01-15T08:30:00Z"), null);
	}

	@Test
	void evidenceIsOneRowPerSourceSoARepeatedCallUpdatesIt() {
		Setup s = setup("ev-once");
		UUID attempt = UUID.randomUUID();
		UUID id = this.evidence.recordEvidence(record(s, s.curriculum.first(), EvidenceSource.QUIZ_ATTEMPT, attempt, "0.5")).orElseThrow();
		UUID again = this.evidence.recordEvidence(record(s, s.curriculum.first(), EvidenceSource.QUIZ_ATTEMPT, attempt, "0.8")).orElseThrow();
		assertThat(again).isEqualTo(id);
		assertThat(this.jdbc.queryForObject("select score_normalized from learning_evidence where id = ?", BigDecimal.class, id))
			.isEqualByComparingTo("0.8");
		// another objective, another source or no score are other rows
		this.evidence.recordEvidence(record(s, s.curriculum.second(), EvidenceSource.QUIZ_ATTEMPT, attempt, "1"));
		this.evidence.recordEvidence(record(s, s.curriculum.first(), EvidenceSource.PORTFOLIO_ITEM, attempt, null));
		assertThat(this.jdbc.queryForObject("select count(*) from learning_evidence where student_id = ?", Integer.class, s.student)).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select school_id from learning_evidence where id = ?", UUID.class, id)).isEqualTo(s.school);
	}

	@Test
	void theScoreMustBeBetweenZeroAndOne() {
		Setup s = setup("ev-score");
		for (String bad : new String[] { "-0.0001", "1.0001", "2" }) {
			assertThatThrownBy(() -> this.evidence.recordEvidence(record(s, s.curriculum.first(), EvidenceSource.ASSESSMENT_RESULT, UUID.randomUUID(), bad)))
				.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("curriculum.evidence_score_invalid"));
		}
		for (String good : new String[] { "0", "1", "0.3333" }) {
			assertThat(this.evidence.recordEvidence(record(s, s.curriculum.first(), EvidenceSource.ASSESSMENT_RESULT, UUID.randomUUID(), good)))
				.isPresent();
		}
	}

	@Test
	void onlyAStudentOfTheSchoolAndARealObjectiveCountAndNothingIsWrittenOtherwise() {
		Setup s = setup("ev-valid");
		UUID otherSchool = this.personas.newSchool("ev-valid-other");
		UUID outsider = this.personas.newStudent(otherSchool, "ev-valid-outsider");
		assertThatThrownBy(() -> this.evidence.recordEvidence(new EvidenceRecord(outsider, s.school, s.curriculum.first(),
				EvidenceSource.QUIZ_ATTEMPT, UUID.randomUUID(), BigDecimal.ONE, Instant.now(), null)))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("curriculum.evidence_student_not_in_school"));
		assertThatThrownBy(() -> this.evidence.recordEvidence(record(s, UUID.randomUUID(), EvidenceSource.QUIZ_ATTEMPT, UUID.randomUUID(), "1")))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("curriculum.objective_unavailable"));
		Mini draft = mini(null, "DRAFT", java.time.LocalDate.now().minusYears(1), null);
		assertThatThrownBy(() -> this.evidence.recordEvidence(record(s, draft.first(), EvidenceSource.QUIZ_ATTEMPT, UUID.randomUUID(), "1")))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("curriculum.objective_unavailable"));
		assertThat(this.jdbc.queryForObject("select count(*) from learning_evidence where school_id = ?", Integer.class, s.school)).isZero();
		// a retired version still takes evidence: the work was done while it was in force
		Mini retired = inForce(countryOf(s.school));
		this.jdbc.update("update curriculum_versions set status = 'RETIRED' where id = ?", retired.version());
		assertThat(this.evidence.recordEvidence(record(s, retired.first(), EvidenceSource.QUIZ_ATTEMPT, UUID.randomUUID(), "1"))).isPresent();
		// a student who has left the school is still the school's student for late results
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = current_date where student_id = ?", s.student);
		assertThat(this.evidence.recordEvidence(record(s, s.curriculum.first(), EvidenceSource.QUIZ_ATTEMPT, UUID.randomUUID(), "1"))).isPresent();
	}

	@Test
	void whileTheFeatureIsOffNothingIsWrittenAndNothingFails() {
		Setup s = setup("ev-off");
		setFeature(s.school, false);
		assertThat(this.evidence.recordEvidence(record(s, s.curriculum.first(), EvidenceSource.QUIZ_ATTEMPT, UUID.randomUUID(), "1"))).isEmpty();
		// not even an invalid student is reported: a listener of a school without the feature must never fail because of it
		assertThat(this.evidence.recordEvidence(new EvidenceRecord(UUID.randomUUID(), s.school, s.curriculum.first(),
				EvidenceSource.QUIZ_ATTEMPT, UUID.randomUUID(), BigDecimal.ONE, Instant.now(), null))).isEmpty();
		assertThat(this.jdbc.queryForObject("select count(*) from learning_evidence where school_id = ?", Integer.class, s.school)).isZero();
		setFeature(s.school, true);
		assertThat(this.evidence.recordEvidence(record(s, s.curriculum.first(), EvidenceSource.QUIZ_ATTEMPT, UUID.randomUUID(), "1"))).isPresent();
	}

	@Test
	void theAuditRowCarriesIdsAndTheKindOfSourceButNeverTheScore() {
		Setup s = setup("ev-audit");
		UUID id = this.evidence.recordEvidence(record(s, s.curriculum.first(), EvidenceSource.ASSESSMENT_RESULT, UUID.randomUUID(), "0.7312"))
			.orElseThrow();
		String metadata = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'curriculum.evidence.record' and target_id = ?",
				String.class, id);
		assertThat(metadata).contains("ASSESSMENT_RESULT").doesNotContain("0.7312").doesNotContain(s.student.toString());
		assertThat(this.jdbc.queryForObject("select school_id from audit_logs where action = 'curriculum.evidence.record' and target_id = ?",
				UUID.class, id)).isEqualTo(s.school);
	}

	@Test
	void onlyTheStudentScopedReadServesEvidence() {
		// evidence is children's data that is never shown to classmates: since M16b the one read is the student's own
		// (the student, their teachers and their guardians; MasteryApiTest), nothing else may name it in a path
		this.handlerMappings.getHandlerMethods().keySet().forEach((info) -> {
			if (info.getPathPatternsCondition() != null) {
				info.getPathPatternsCondition().getPatternValues().forEach((path) -> {
					if (path.contains("evidence")) {
						assertThat(path).isEqualTo("/api/v1/schools/{schoolId}/curriculum/students/{studentId}/evidence");
					}
				});
			}
		});
	}

}
