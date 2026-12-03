package com.nemaz.school.grading;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The tables of banks and exams: their constraints, and M21a for them (export, erasure, retention). */
@IntegrationTest
class ExamDataTest extends ExamTestSupport {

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

	@Test
	void theTablesRefuseWhatTheRulesForbid() throws Exception {
		G g = e("exam-db");
		UUID bank = bank(g, g.lead(), "SCHOOL", null);
		UUID q = approved(g, g.lead(), bank, "A fact");
		// a question stays in its bank's school; a type but ESSAY has a solution; an approval names who
		assertThatThrownBy(() -> this.jdbc.update("update bank_questions set school_id = ? where id = ?", g.otherSchool(), q)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("update bank_questions set school_id = null where id = ?", q)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("update bank_questions set correct_answer = null where id = ?", q)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("update bank_questions set approved_by = null where id = ?", q)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("update question_banks set visibility = 'SUBJECT_TEAM' where id = ?", bank)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("update question_banks set school_id = null where id = ?", bank)).isInstanceOf(DataIntegrityViolationException.class);
		UUID quiz = exam(g, 0);
		UUID question = this.jdbc.queryForObject("select id from quiz_questions where quiz_id = ? limit 1", UUID.class, quiz);
		assertThatThrownBy(() -> this.jdbc.update("update quiz_questions set bank_question_id = ? where id = ?", q, question)).isInstanceOf(DataIntegrityViolationException.class);
		// one sitting that is not cancelled per quiz; a window is a window; the reason list is closed
		UUID sitting = sittingId(quiz);
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into exam_sittings (school_id, class_id, assessment_id, quiz_id, opens_at, closes_at, duration_s, created_by)
				select school_id, class_id, assessment_id, quiz_id, opens_at, closes_at, duration_s, created_by from exam_sittings where id = ?""", sitting))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("update exam_sittings set closes_at = opens_at where id = ?", sitting)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into exam_accommodations (id, exam_sitting_id, student_id, school_id, extra_time_pct, reason_code, granted_by) values (?, ?, ?, ?, 10, 'DIAGNOSIS', ?)""",
				Ids.newId(), sitting, g.a1(), g.schoolId(), g.leadId())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into exam_accommodations (id, exam_sitting_id, student_id, school_id, extra_time_pct, reason_code, granted_by) values (?, ?, ?, ?, 10, 'OTHER', ?)""",
				Ids.newId(), sitting, g.a1(), g.otherSchool(), g.leadId())).isInstanceOf(DataIntegrityViolationException.class);
		startExam(g, quiz, g.studentA1(), DEVICE, null, 200);
		assertThatThrownBy(() -> this.jdbc.update("insert into quiz_attempt_events (attempt_id, school_id, event_type, occurred_at) values (?, ?, 'CAMERA', now())",
				attemptId(quiz, g.a1()), g.schoolId())).isInstanceOf(DataIntegrityViolationException.class);
		// the device key itself is never stored
		assertThat(this.jdbc.queryForObject("select device_hash from quiz_attempts where id = ?", String.class, attemptId(quiz, g.a1()))).hasSize(64)
			.doesNotContain(DEVICE);
	}

	private UUID sat(G g) throws Exception {
		UUID quiz = exam(g, 0);
		call(HttpMethod.PUT, sitting(g, quiz) + "/accommodations/" + g.a1(), g.lead(), map("extraTimePct", 25, "reasonCode", "LANGUAGE_SUPPORT"), 200);
		call(HttpMethod.PUT, sitting(g, quiz) + "/accommodations/" + g.a2(), g.lead(), map("extraTimePct", 25, "reasonCode", "OTHER"), 200);
		startExam(g, quiz, g.studentA1(), DEVICE, null, 200);
		startExam(g, quiz, g.studentA2(), OTHER_DEVICE, null, 200);
		signals(g, quiz, g.studentA1(), DEVICE, 204, "FOCUS_LOST");
		signals(g, quiz, g.studentA2(), OTHER_DEVICE, 204, "OFFLINE");
		return quiz;
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("grading")).findFirst().orElseThrow();
	}

	@Test
	void theExportHoldsOnlyThePersonsOwnAndTheErasureRemovesIt() throws Exception {
		G g = e("exam-gov");
		UUID bank = bank(g, g.lead(), "SCHOOL", null);
		approved(g, g.lead(), bank, "CANARY-BANK-PROMPT");
		sat(g);
		JsonNode export = this.json.valueToTree(hook().export(new DataSubject(g.a1())).data());
		assertThat(export.get("examAccommodations")).hasSize(1);
		assertThat(export.get("examAccommodations").get(0).get("reason").asString()).isEqualTo("LANGUAGE_SUPPORT");
		assertThat(export.get("examSignals")).hasSize(1);
		assertThat(export.get("examSignals").get(0).get("type").asString()).isEqualTo("FOCUS_LOST");
		JsonNode teacher = this.json.valueToTree(hook().export(new DataSubject(g.leadId())).data());
		assertThat(teacher.get("questionBanksOwned")).hasSize(1);
		assertThat(teacher.get("bankQuestionsWritten")).hasSize(1);
		assertThat(teacher.get("bankQuestionsWritten").toString()).as("the school's questions and solutions stay with the school").doesNotContain("CANARY");

		hook().erase(new ErasureContext(UUID.randomUUID(), g.a1(), g.a1(), Set.of()));
		assertThat(count("exam_accommodations where student_id = ?", g.a1())).isZero();
		assertThat(count("quiz_attempt_events e join quiz_attempts t on t.id = e.attempt_id where t.student_id = ?", g.a1())).isZero();
		assertThat(count("exam_accommodations where student_id = ?", g.a2())).isEqualTo(1);
		assertThat(count("quiz_attempt_events e join quiz_attempts t on t.id = e.attempt_id where t.student_id = ?", g.a2())).isEqualTo(1);
	}

	@Test
	void retentionRemovesOldSignalsAndAccommodationsOnlyWhenSwitchedOn() throws Exception {
		G g = e("exam-ret");
		sat(g);
		RetentionPurge purge = this.purges.stream().filter((p) -> p.module().equals("grading")).findFirst().orElseThrow();
		this.clock.advance(Duration.ofDays(400));
		purge.purgeExpired();
		assertThat(count("exam_accommodations where student_id = ?", g.a1())).as("off by default").isEqualTo(1);
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
		purge.purgeExpired();
		assertThat(count("exam_accommodations where student_id = ?", g.a1())).isZero();
		assertThat(count("quiz_attempt_events e join quiz_attempts t on t.id = e.attempt_id where t.student_id = ?", g.a1())).isZero();
		assertThat(count("quiz_attempts where student_id = ?", g.a1())).as("the attempt follows the marks' own period").isEqualTo(1);
	}

	private int count(String from, Object... args) {
		return this.jdbc.queryForObject("select count(*) from " + from, Integer.class, args);
	}

}
