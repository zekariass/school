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
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21a for grading: the export holds only the person's own published results, the erasure removes the student's marks (and keeps
 * a held school's), and the retention purge removes the marks of students whose record ended long ago, never an enrolled
 * student's, never a held one's, and only while retention is switched on.
 */
@IntegrationTest
class GradingGovernanceTest extends GradingTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	List<RetentionPurge> purges;

	@Autowired
	CacheManager caches;

	private final List<UUID> holds = new java.util.ArrayList<>();

	@AfterEach
	void restore() {
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.caches.getCache("school-configuration").clear();
		this.holds.forEach((id) -> this.jdbc.update(
				"update legal_holds set released_at = greatest(now(), placed_at), released_by = placed_by where id = ? and released_at is null", id));
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("grading")).findFirst().orElseThrow();
	}

	private RetentionPurge purge() {
		return this.purges.stream().filter((p) -> p.module().equals("grading")).findFirst().orElseThrow();
	}

	private void retentionOn() {
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	private void hold(String type, UUID target) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into legal_holds (id, target_type, target_id, reason_code, placed_by, placed_at) values (?, ?, ?, 'LITIGATION', ?, now())", id, type,
				target, this.personas.platformAdmin().userId());
		this.holds.add(id);
	}

	/** One published exam (a1: 34, a2: 12) with feedback and an unpublished one (a1: 5), and a published period line for a1. */
	private void marks(G g) throws Exception {
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Unit test", 40, 100.0, g.mathsTeacher());
		enter(g, g.class1A(), exam, g.mathsTeacher(), map("studentId", g.a1(), "score", 34, "feedback", "Well done"), mark(g.a2(), 12));
		publishAssessment(g, g.class1A(), exam, g.mathsTeacher());
		call(org.springframework.http.HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/publish", g.mathsTeacher(),
				map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		UUID secret = assessment(g, g.class1A(), g.maths(), g.period2(), "Not yet", 10, null, g.mathsTeacher());
		enter(g, g.class1A(), secret, g.mathsTeacher(), mark(g.a1(), 5));
	}

	private int rows(String table, UUID student) {
		return this.jdbc.queryForObject("select count(*) from " + table + " where student_id = ?", Integer.class, student);
	}

	@Test
	void theExportHoldsTheStudentsOwnPublishedMarksOnly() throws Exception {
		G g = g("gov1");
		marks(g);
		JsonNode export = this.json.valueToTree(hook().export(new DataSubject(g.a1())).data());
		assertThat(hook().export(new DataSubject(g.a1())).module()).isEqualTo("grading");
		assertThat(export.get("publishedResults")).hasSize(1);
		JsonNode r = export.get("publishedResults").get(0);
		assertThat(r.get("title").asString()).isEqualTo("Unit test");
		assertThat(r.get("score").asString()).isEqualTo("34.00");
		assertThat(r.get("feedback").asString()).isEqualTo("Well done");
		assertThat(export.get("publishedPeriodGrades")).hasSize(1);
		// nothing of the classmate, nothing unpublished
		String text = export.toString();
		assertThat(text).doesNotContain("Not yet").doesNotContain("12.00").doesNotContain(g.a2().toString());
		// a teacher's export holds what they wrote and created, no child's mark
		JsonNode teacher = this.json.valueToTree(hook().export(new DataSubject(g.mathsTeacher().userId())).data());
		assertThat(teacher.get("assessmentsCreated")).hasSize(2);
		assertThat(teacher.get("publishedResults")).isEmpty();
		assertThat(teacher.toString()).doesNotContain("34.00").doesNotContain("Well done");
		// somebody with nothing in grading has an empty section
		ExportSection none = hook().export(new DataSubject(g.outsider().userId()));
		assertThat(none.isEmpty()).isTrue();
	}

	@Test
	void theErasureRemovesTheStudentsMarksAndNobodyElses() throws Exception {
		G g = g("gov2");
		marks(g);
		assertThat(rows("assessment_results", g.a1())).isEqualTo(2);
		ErasureResult result = hook().erase(new ErasureContext(UUID.randomUUID(), g.a1(), g.a1(), Set.of()));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(rows("assessment_results", g.a1())).isZero();
		assertThat(rows("period_grades", g.a1())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from assessment_result_rubric_scores", Integer.class)).isNotNull();
		// the classmate keeps theirs; a second erasure finds nothing
		assertThat(rows("assessment_results", g.a2())).isEqualTo(1);
		assertThat(rows("period_grades", g.a2())).isEqualTo(1);
		assertThat(hook().erase(new ErasureContext(UUID.randomUUID(), g.a1(), g.a1(), Set.of())).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
		// the assessments themselves are the school's records
		assertThat(this.jdbc.queryForObject("select count(*) from assessments where class_id = ?", Integer.class, g.class1A())).isEqualTo(2);
	}

	@Test
	void aSchoolUnderALegalHoldKeepsItsMarks() throws Exception {
		G g = g("gov3");
		marks(g);
		ErasureResult result = hook().erase(new ErasureContext(UUID.randomUUID(), g.a2(), g.a2(), Set.of(g.schoolId())));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.PARTLY_RETAINED);
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_HOLD);
		assertThat(rows("assessment_results", g.a2())).isEqualTo(1);
		assertThat(rows("period_grades", g.a2())).isEqualTo(1);
	}

	@Test
	void retentionRemovesTheMarksOfFormerStudentsOnlyWhenOnAndNotForTheHeldOrTheEnrolled() throws Exception {
		G g = g("gov4");
		marks(g);
		UUID b = this.personas.newStudent(g.schoolId(), "Former");
		this.personas.addStudentToClass(g.schoolId(), g.class1A(), b);
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Second", 10, null, g.lead());
		enter(g, g.class1A(), exam, g.lead(), mark(b, 7), mark(g.a1(), 8), mark(g.a2(), 9));
		// a1 left long ago, b left long ago but is under a hold, a2 is enrolled
		String old = LocalDate.now().minusYears(30).toString();
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = cast(? as date) where student_id in (?, ?)", old, g.a1(), b);
		// off: nothing happens
		assertThat(purge().purgeExpired()).isZero();
		assertThat(rows("assessment_results", g.a1())).isEqualTo(3);
		retentionOn();
		hold("USER", b);
		int purged = purge().purgeExpired();
		assertThat(purged).isGreaterThanOrEqualTo(1);
		assertThat(rows("assessment_results", g.a1())).isZero();
		assertThat(rows("period_grades", g.a1())).isZero();
		assertThat(rows("assessment_results", b)).isEqualTo(1);
		assertThat(rows("assessment_results", g.a2())).isEqualTo(2);
		// a student who left only recently, or who came back, keeps theirs
		this.jdbc.update("update school_students set left_on = current_date where student_id = ?", b);
		hold("SCHOOL", g.schoolId());
		purge().purgeExpired();
		assertThat(rows("assessment_results", b)).isEqualTo(1);
		assertThat(purge().categories()).containsOnlyKeys("GRADING_RECORDS", "EXAM_INTEGRITY_RECORDS");
	}

}
