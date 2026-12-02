package com.nemaz.school.grading;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The tables of the quiz engine: their constraints, and M21a for them (export of a student's own answers, erasure, retention). */
@IntegrationTest
class QuizDataTest extends QuizTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	List<RetentionPurge> purges;

	@Autowired
	CacheManager caches;

	@AfterEach
	void restore() {
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.caches.getCache("school-configuration").clear();
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("grading")).findFirst().orElseThrow();
	}

	// --- constraints ------------------------------------------------------------------------------------------------------------

	@Test
	void theTablesRefuseWhatTheRulesForbid() throws Exception {
		G g = g("quiz-db");
		UUID quiz = openQuiz(g, g.lead());
		UUID question = this.jdbc.queryForObject("select id from quiz_questions where quiz_id = ? and question_type = 'ESSAY'", UUID.class, quiz);
		// an essay has no key, any other type has one
		assertThatThrownBy(() -> this.jdbc.update("update quiz_questions set correct_answer = '{\"value\":true}'::jsonb where id = ?", question)).isInstanceOf(DataIntegrityViolationException.class);
		UUID other = this.jdbc.queryForObject("select id from quiz_questions where quiz_id = ? and question_type = 'TRUE_FALSE'", UUID.class, quiz);
		assertThatThrownBy(() -> this.jdbc.update("update quiz_questions set correct_answer = null where id = ?", other)).isInstanceOf(DataIntegrityViolationException.class);
		// two questions cannot share a place once the transaction ends; a school quiz names its school
		assertThatThrownBy(() -> this.jdbc.update("update quiz_questions set sort_order = 0 where quiz_id = ? and sort_order = 1", quiz)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("update quizzes set school_id = null where id = ?", quiz)).isInstanceOf(DataIntegrityViolationException.class);
		// one attempt in progress per student and quiz, and one attempt number
		UUID assessment = this.jdbc.queryForObject("select id from assessments where quiz_id = ?", UUID.class, quiz);
		insertAttempt(g, quiz, assessment, g.a1(), 1, "IN_PROGRESS");
		assertThatThrownBy(() -> insertAttempt(g, quiz, assessment, g.a1(), 2, "IN_PROGRESS")).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> insertAttempt(g, quiz, assessment, g.a1(), 1, "SUBMITTED")).isInstanceOf(DataIntegrityViolationException.class);
		// a graded attempt has a score; an attempt in progress has no submission time
		assertThatThrownBy(() -> this.jdbc.update("update quiz_attempts set status = 'GRADED', submitted_at = now() where quiz_id = ? and student_id = ?", quiz, g.a1()))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("update quiz_attempts set submitted_at = now() where quiz_id = ? and student_id = ?", quiz, g.a1()))
			.isInstanceOf(DataIntegrityViolationException.class);
		// an assessment can only point at a quiz of its own school
		UUID otherSchool = this.personas.newSchool("quiz-db-other");
		assertThatThrownBy(() -> this.jdbc.update("update assessments set school_id = ? where quiz_id = ?", otherSchool, quiz)).isInstanceOf(DataIntegrityViolationException.class);
		// the bundle of the question types is closed
		assertThatThrownBy(() -> this.jdbc.update("update quiz_questions set question_type = 'WHATEVER' where id = ?", other)).isInstanceOf(DataIntegrityViolationException.class);
	}

	private void insertAttempt(G g, UUID quiz, UUID assessment, UUID student, int number, String status) {
		this.jdbc.update("""
				insert into quiz_attempts (id, school_id, quiz_id, student_id, assessment_id, attempt_number, status, shuffle_seed, started_at, submitted_at)
				values (?, ?, ?, ?, ?, ?, ?, 7, now(), case when ? = 'IN_PROGRESS' then null else now() end)""", Ids.newId(), g.schoolId(), quiz, student, assessment, number, status,
				status);
	}

	// --- governance -------------------------------------------------------------------------------------------------------------

	private UUID taken(G g, UUID student, Persona who) throws Exception {
		UUID quiz = openQuiz(g, g.lead());
		JsonNode paper = startOk(g, quiz, who);
		UUID attempt = UUID.fromString(paper.get("attemptId").asString());
		save(g, quiz, attempt, who, UUID.randomUUID(), rightAnswers(paper), 200);
		submit(g, quiz, attempt, who, 200);
		return quiz;
	}

	@Test
	void theExportHoldsTheStudentsOwnAnswersAndNoKeyAndTheErasureRemovesThem() throws Exception {
		G g = g("quiz-gov");
		UUID quiz = taken(g, g.a1(), g.studentA1());
		taken(g, g.a2(), g.studentA2());
		JsonNode export = this.json.valueToTree(hook().export(new DataSubject(g.a1())).data());
		assertThat(export.get("quizAttempts")).hasSize(1);
		JsonNode attempt = export.get("quizAttempts").get(0);
		assertThat(attempt.get("quizId").asString()).isEqualTo(quiz.toString());
		assertThat(attempt.get("yourAnswers").asString()).contains("Water evaporates");
		assertThat(attempt.has("score")).as("the score is told only when the marks are published").isFalse();
		String text = export.toString();
		for (String secret : CANARIES) {
			assertThat(text).doesNotContain(secret);
		}
		assertThat(text).doesNotContain("correctAnswer").doesNotContain("correct_answer");
		assertThat(rows(g.a1())).isEqualTo(1);
		ErasureResult result = hook().erase(new ErasureContext(UUID.randomUUID(), g.a1(), g.a1(), Set.of()));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(rows(g.a1())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_attempt_answers a join quiz_attempts t on t.id = a.attempt_id where t.student_id = ?", Integer.class, g.a1()))
			.isZero();
		assertThat(rows(g.a2())).as("the classmate keeps theirs").isEqualTo(1);
		// a school under a legal hold keeps the attempts
		ErasureResult held = hook().erase(new ErasureContext(UUID.randomUUID(), g.a2(), g.a2(), Set.of(g.schoolId())));
		assertThat(held.outcome()).isEqualTo(ErasureResult.Outcome.PARTLY_RETAINED);
		assertThat(rows(g.a2())).isEqualTo(1);
	}

	@Test
	void retentionRemovesTheAttemptsOfFormerStudents() throws Exception {
		G g = g("quiz-ret");
		taken(g, g.a1(), g.studentA1());
		taken(g, g.a2(), g.studentA2());
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = cast(? as date) where student_id = ?", LocalDate.now().minusYears(30).toString(), g.a1());
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
		this.purges.stream().filter((p) -> p.module().equals("grading")).findFirst().orElseThrow().purgeExpired();
		assertThat(rows(g.a1())).isZero();
		assertThat(rows(g.a2())).isEqualTo(1);
	}

	private int rows(UUID student) {
		return this.jdbc.queryForObject("select count(*) from quiz_attempts where student_id = ?", Integer.class, student);
	}

}
