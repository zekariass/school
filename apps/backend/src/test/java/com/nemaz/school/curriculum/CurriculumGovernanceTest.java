package com.nemaz.school.curriculum;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.curriculum.application.CurriculumRetention;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.support.MutableClock;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Curriculum in the data-governance framework (M21a rules, registered by M16b): the export holds a student's own evidence and
 * mastery (never the teacher's note, never a classmate), an erasure removes them (a school under a legal hold keeps them), the
 * retention purge removes old rows by the policy's period and never touches a held school or student.
 */
@IntegrationTest
class CurriculumGovernanceTest extends CurriculumApiSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	LearningEvidence evidence;

	@Autowired
	CurriculumRetention retention;

	@Autowired
	SettingsService settings;

	@Autowired
	JsonMapper mapper;

	@Autowired
	MutableClock clock;

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("curriculum")).findFirst().orElseThrow();
	}

	@AfterEach
	void restore() {
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.jdbc.update("update legal_holds set released_at = greatest(now(), placed_at), released_by = placed_by where released_at is null");
		this.caches.getCache("school-configuration").clear();
		this.clock.reset();
	}

	private record Kid(UUID school, UUID student, UUID classmate, UUID teacher, Mini curriculum) {
	}

	private Kid kid(String label) {
		UUID school = curriculumSchool(label);
		Mini curriculum = inForce(countryOf(school));
		UUID student = this.personas.newStudent(school, label + "-kid");
		UUID classmate = this.personas.newStudent(school, label + "-mate");
		UUID teacher = this.personas.newTeacher(school, label + "-teacher");
		return new Kid(school, student, classmate, teacher, curriculum);
	}

	private UUID evidenceFor(UUID school, UUID student, UUID objective, UUID teacher, Instant observed) {
		return this.evidence.recordEvidence(new EvidenceRecord(student, school, objective, EvidenceSource.QUIZ_ATTEMPT, Ids.newId(), new BigDecimal("0.9"),
				observed, teacher)).orElseThrow();
	}

	private UUID decision(UUID school, UUID student, UUID objective, UUID teacher, String note, Instant at) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into mastery_records (id, student_id, learning_objective_id, school_id, level, basis_note, decided_by, decided_at)
				values (?, ?, ?, ?, 'MASTERED', ?, ?, ?)""", id, student, objective, school, note, teacher, Timestamp.from(at));
		return id;
	}

	private boolean exists(String table, UUID id) {
		return this.jdbc.queryForObject("select exists (select 1 from " + table + " where id = ?)", Boolean.class, id);
	}

	@Test
	void theExportHoldsTheStudentsOwnEvidenceAndMasteryButNeverTheNoteOrAClassmate() {
		Kid k = kid("gov-export");
		evidenceFor(k.school, k.student, k.curriculum.first(), k.teacher, Instant.parse("2027-01-10T08:00:00Z"));
		evidenceFor(k.school, k.classmate, k.curriculum.first(), k.teacher, Instant.parse("2027-01-10T08:00:00Z"));
		decision(k.school, k.student, k.curriculum.first(), k.teacher, "Private reasoning about the child", Instant.parse("2027-01-11T08:00:00Z"));
		decision(k.school, k.classmate, k.curriculum.first(), k.teacher, "About the classmate", Instant.parse("2027-01-11T08:00:00Z"));

		ExportSection section = hook().export(new DataSubject(k.student));
		String text = this.mapper.writeValueAsString(section.data());
		assertThat(section.module()).isEqualTo("curriculum");
		assertThat(text).contains(k.school.toString(), k.curriculum.first().toString(), "QUIZ_ATTEMPT", "MASTERED", "0.9000");
		assertThat(text).doesNotContain("Private reasoning", "About the classmate", k.classmate.toString(), k.teacher.toString());
		assertThat(hook().export(new DataSubject(k.teacher)).isEmpty()).as("a teacher's export holds no decision about a child").isTrue();
		assertThat(hook().export(new DataSubject(this.personas.newUser("gov-export-nobody").userId())).isEmpty()).isTrue();
	}

	@Test
	void anErasureRemovesTheStudentsRecordsAndNamesNoOneElse() {
		Kid k = kid("gov-erase");
		UUID mine = evidenceFor(k.school, k.student, k.curriculum.first(), k.teacher, Instant.parse("2027-01-10T08:00:00Z"));
		UUID theirs = evidenceFor(k.school, k.classmate, k.curriculum.first(), k.teacher, Instant.parse("2027-01-10T08:00:00Z"));
		UUID myDecision = decision(k.school, k.student, k.curriculum.first(), k.teacher, "note", Instant.parse("2027-01-11T08:00:00Z"));
		UUID theirDecision = decision(k.school, k.classmate, k.curriculum.first(), k.teacher, "note", Instant.parse("2027-01-11T08:00:00Z"));

		ErasureResult result = hook().erase(new ErasureContext(Ids.newId(), k.student, k.student, Set.of()));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(exists("learning_evidence", mine)).isFalse();
		assertThat(exists("mastery_records", myDecision)).isFalse();
		assertThat(exists("learning_evidence", theirs)).isTrue();
		assertThat(exists("mastery_records", theirDecision)).isTrue();
		assertThat(hook().erase(new ErasureContext(Ids.newId(), k.student, k.student, Set.of())).outcome()).as("idempotent").isEqualTo(ErasureResult.Outcome.NOTHING_HELD);

		// a teacher's name leaves the rows they wrote for other people; the decisions about students stay
		this.jdbc.update("insert into curriculum_mappings (learning_objective_id, target_type, target_id, tagged_by) values (?, 'ASSIGNMENT', ?, ?)", k.curriculum.first(),
				Ids.newId(), k.teacher);
		hook().erase(new ErasureContext(Ids.newId(), k.teacher, k.teacher, Set.of()));
		assertThat(this.jdbc.queryForObject("select recorded_by from learning_evidence where id = ?", UUID.class, theirs)).isNull();
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where tagged_by = ?", Integer.class, k.teacher)).isZero();
		assertThat(exists("mastery_records", theirDecision)).isTrue();
	}

	@Test
	void aSchoolUnderALegalHoldKeepsTheRecordsAndTheResultSaysSo() {
		Kid k = kid("gov-hold");
		UUID kept = evidenceFor(k.school, k.student, k.curriculum.first(), k.teacher, Instant.parse("2027-01-10T08:00:00Z"));
		ErasureResult result = hook().erase(new ErasureContext(Ids.newId(), k.student, k.student, Set.of(k.school)));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.RETAINED);
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_HOLD);
		assertThat(exists("learning_evidence", kept)).isTrue();
	}

	private void retentionOn() {
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.mapper.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	private void hold(String type, UUID target) {
		this.jdbc.update("insert into legal_holds (id, target_type, target_id, reason_code, placed_by, placed_at) values (?, ?, ?, 'LITIGATION', ?, now())", Ids.newId(),
				type, target, this.personas.platformAdmin().userId());
	}

	@Test
	void theRetentionPurgeFollowsThePolicyAndSkipsHeldSchoolsAndStudents() {
		Kid k = kid("gov-retention");
		Kid heldSchool = kid("gov-retention-school");
		Kid heldStudent = kid("gov-retention-student");
		Instant old = this.clock.instant().minus(Duration.ofDays(2000));
		Instant recent = this.clock.instant().minus(Duration.ofDays(30));
		UUID oldEvidence = evidenceFor(k.school, k.student, k.curriculum.first(), null, old);
		UUID recentEvidence = evidenceFor(k.school, k.classmate, k.curriculum.first(), null, recent);
		UUID oldDecision = decision(k.school, k.student, k.curriculum.first(), k.teacher, "n", old);
		UUID recentDecision = decision(k.school, k.classmate, k.curriculum.first(), k.teacher, "n", recent);
		UUID heldSchoolEvidence = evidenceFor(heldSchool.school, heldSchool.student, heldSchool.curriculum.first(), null, old);
		UUID heldStudentEvidence = evidenceFor(heldStudent.school, heldStudent.student, heldStudent.curriculum.first(), null, old);
		UUID heldStudentDecision = decision(heldStudent.school, heldStudent.student, heldStudent.curriculum.first(), heldStudent.teacher, "n", old);
		hold("SCHOOL", heldSchool.school);
		hold("USER", heldStudent.student);

		assertThat(this.retention.purgeExpired()).as("nothing runs while retention is off").isZero();
		assertThat(exists("learning_evidence", oldEvidence)).isTrue();
		retentionOn();
		assertThat(this.retention.purgeExpired()).isGreaterThanOrEqualTo(2);
		assertThat(exists("learning_evidence", oldEvidence)).isFalse();
		assertThat(exists("mastery_records", oldDecision)).isFalse();
		assertThat(exists("learning_evidence", recentEvidence)).isTrue();
		assertThat(exists("mastery_records", recentDecision)).isTrue();
		assertThat(exists("learning_evidence", heldSchoolEvidence)).as("a school under a hold").isTrue();
		assertThat(exists("learning_evidence", heldStudentEvidence)).as("a student under a hold").isTrue();
		assertThat(exists("mastery_records", heldStudentDecision)).isTrue();
		this.retention.purgeExpired();
		assertThat(exists("learning_evidence", recentEvidence)).as("a second pass finds nothing more").isTrue();
		assertThat(this.retention.categories()).containsOnlyKeys("LEARNING_EVIDENCE", "MASTERY_RECORDS");
		assertThat(Map.of("module", this.retention.module())).containsEntry("module", "curriculum");
	}

}
