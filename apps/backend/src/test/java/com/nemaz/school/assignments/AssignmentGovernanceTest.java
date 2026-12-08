package com.nemaz.school.assignments;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.assignments.application.AssignmentRetention;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ErasureResult.Outcome;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The M21a checklist for the assignments module: the data-subject hook (an export holds the person's own data only; an erasure
 * removes the person's attempts and files, keeps a held school's, and clears a helper's id) and the retention purge of old attempts
 * (off by default, per policy, never for work still being collected, never for a held school or student).
 */
@IntegrationTest
class AssignmentGovernanceTest extends AssignmentTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	AssignmentRetention retention;

	@Autowired
	SettingsService settings;

	@Autowired
	CacheManager caches;

	private final List<UUID> holds = new ArrayList<>();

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
		return this.hooks.stream().filter((h) -> "assignments".equals(h.module())).findFirst().orElseThrow();
	}

	private ErasureContext erasing(UUID user, UUID... heldSchools) {
		return new ErasureContext(Ids.newId(), user, user, Set.of(heldSchools));
	}

	private int count(String table, String where, Object... args) {
		return this.jdbc.queryForObject("select count(*) from " + table + " where " + where, Integer.class, args);
	}

	@Test
	void anExportHoldsThePersonsOwnWorkAndNothingOfAClassmate() throws Exception {
		Pf p = fixture("gov-export");
		UUID a = assignment(p, "title", "Fractions set by the lead");
		UUID photo = submissionPhoto(p.student1(), p.schoolId());
		JsonNode own = call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", newId(), "textContent", "Abel's answer", "mode", "SUBMIT",
				"mediaIds", List.of(photo)), 201);
		review(p, a, id(own), p.lead(), "RETURN", "Good work Abel", 200);
		submitText(p, a, p.student2(), "Bethlehem's private answer");
		start(p, a, p.guardian2(), p.s2(), "helped", "DRAFT", 409); // already handed in: the guardian's help is the child's data anyway

		ExportSection student = hook().export(new DataSubject(p.s1()));
		String json = this.json.writeValueAsString(student.data());
		assertThat(json).contains("Abel's answer", "Good work Abel", photo.toString(), "STUDENT").doesNotContain("Bethlehem").doesNotContain(p.s2().toString());
		// a classmate's export holds the classmate's work only
		String other = this.json.writeValueAsString(hook().export(new DataSubject(p.s2())).data());
		assertThat(other).contains("Bethlehem's private answer").doesNotContain("Abel");
		// a guardian who handed work in for a child exports none of the child's work
		UUID b = assignment(p);
		start(p, b, p.guardian1(), p.s1(), "mum typed this", "SUBMIT", 201);
		assertThat(hook().export(new DataSubject(p.guardian1().userId())).isEmpty()).isTrue();
		// a teacher exports what they set, never what the children handed in
		String teacher = this.json.writeValueAsString(hook().export(new DataSubject(p.lead().userId())).data());
		assertThat(teacher).contains("Fractions set by the lead").doesNotContain("Abel").doesNotContain("Bethlehem");
		assertThat(hook().export(new DataSubject(p.student3().userId())).isEmpty()).isTrue();
	}

	@Test
	void anErasureRemovesTheStudentsWorkAndFilesAndClearsAHelpersId() throws Exception {
		Pf p = fixture("gov-erase");
		UUID a = assignment(p, "targetStudentIds", List.of(p.s1(), p.s2()));
		UUID photo = submissionPhoto(p.student1(), p.schoolId());
		call(HttpMethod.POST, submissions(p, a), p.student1(), body("clientOpId", newId(), "textContent", "Abel's answer", "mode", "SUBMIT",
				"mediaIds", List.of(photo)), 201);
		UUID s2 = id(start(p, a, p.guardian2(), p.s2(), "typed by a parent", "SUBMIT", 201));
		review(p, a, s2, p.lead(), "RETURN", "ok", 200);

		ErasureResult student = hook().erase(erasing(p.s1()));
		assertThat(student.outcome()).isEqualTo(Outcome.ERASED);
		assertThat(count("assignment_submissions", "student_id = ?", p.s1())).isZero();
		assertThat(count("assignment_targets", "student_id = ?", p.s1())).isZero();
		assertThat(count("submission_attachments", "media_id = ?", photo)).isZero();
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
				this.jdbc.queryForObject("select status from media where id = ?", String.class, photo)).isEqualTo("DELETED"));
		// the classmate's attempt is untouched; a second run finds nothing (idempotent)
		assertThat(count("assignment_submissions", "student_id = ?", p.s2())).isEqualTo(1);
		assertThat(hook().erase(erasing(p.s1())).outcome()).isEqualTo(Outcome.NOTHING_HELD);
		// the guardian who handed work in loses their id from the child's attempt, the attempt stays; the teacher who returned it too
		assertThat(hook().erase(erasing(p.guardian2().userId())).outcome()).isEqualTo(Outcome.ERASED);
		assertThat(this.jdbc.queryForObject("select submitted_by is null and created_by is null from assignment_submissions where student_id = ?", Boolean.class,
				p.s2())).isTrue();
		assertThat(hook().erase(erasing(p.lead().userId())).outcome()).isEqualTo(Outcome.ERASED);
		assertThat(this.jdbc.queryForObject("select returned_by is null from assignment_submissions where student_id = ?", Boolean.class, p.s2())).isTrue();
		assertThat(count("assignments", "id = ?", a)).isEqualTo(1);
	}

	@Test
	void aHeldSchoolKeepsItsWork() throws Exception {
		Pf p = fixture("gov-held");
		UUID a = assignment(p);
		submitText(p, a, p.student1(), "kept by the hold");
		ErasureResult result = hook().erase(erasing(p.s1(), p.schoolId()));
		assertThat(result.outcome()).isEqualTo(Outcome.PARTLY_RETAINED);
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_HOLD);
		assertThat(count("assignment_submissions", "student_id = ?", p.s1())).isEqualTo(1);
	}

	// --- retention -----------------------------------------------------------------------------------

	private void retentionOn() {
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	private void age(UUID submission, int days) {
		this.jdbc.update("update assignment_submissions set created_at = ? where id = ?", Timestamp.from(this.clock.instant().minus(Duration.ofDays(days))),
				submission);
	}

	@Test
	void oldAttemptsOfFinishedAssignmentsGoAfterTheirPolicyAndOnlyWhenRetentionIsOn() throws Exception {
		Pf p = fixture("gov-retention");
		UUID closed = assignment(p);
		UUID open = assignment(p);
		UUID old = id(submitText(p, closed, p.student1(), "old closed work"));
		UUID recent = id(submitText(p, closed, p.student2(), "recent closed work"));
		UUID onOpen = id(submitText(p, open, p.student1(), "old but still collecting"));
		call(HttpMethod.POST, one(p, closed) + "/close", p.lead(), null, 200);
		age(old, 1500);
		age(recent, 30);
		age(onOpen, 1500);
		// off by default: nothing runs
		assertThat(this.retention.purgeExpired()).isZero();
		retentionOn();
		// the platform placeholder is 1,095 days: the old attempt of the closed assignment goes, nothing else
		assertThat(this.retention.purgeExpired()).isGreaterThanOrEqualTo(1);
		assertThat(count("assignment_submissions", "id = ?", old)).isZero();
		assertThat(count("assignment_submissions", "id = ?", recent)).isEqualTo(1);
		assertThat(count("assignment_submissions", "id = ?", onOpen)).isEqualTo(1);
		assertThat(count("assignments", "id = ?", closed)).isEqualTo(1);
		assertThat(this.retention.purgeExpired()).isZero(); // idempotent
	}

	@Test
	void aLegalHoldKeepsTheWorkOfAHeldSchoolAndAHeldStudent() throws Exception {
		Pf p = fixture("gov-retention-held");
		Pf school = fixture("gov-retention-school");
		Pf free = fixture("gov-retention-free");
		UUID heldStudent = oldClosedWork(p, p.student1());
		UUID classmate = oldClosedWork(p, p.student2());
		UUID heldSchoolWork = oldClosedWork(school, school.student1());
		UUID freeWork = oldClosedWork(free, free.student1());
		hold("USER", p.s1());
		hold("SCHOOL", school.schoolId());
		retentionOn();
		this.retention.purgeExpired();
		assertThat(count("assignment_submissions", "id = ?", heldStudent)).isEqualTo(1);
		assertThat(count("assignment_submissions", "id = ?", heldSchoolWork)).isEqualTo(1);
		assertThat(count("assignment_submissions", "id = ?", classmate)).isZero();
		assertThat(count("assignment_submissions", "id = ?", freeWork)).isZero();
	}

	@Test
	void aGroupsOldWorkGoesTooButNotWhileAnyMemberIsHeld() throws Exception {
		Pf p = fixture("gov-retention-team");
		Pf free = fixture("gov-retention-team-free");
		UUID held = oldClosedTeamWork(p);
		UUID gone = oldClosedTeamWork(free);
		hold("USER", p.s2()); // the member who did not hand it in
		retentionOn();
		this.retention.purgeExpired();
		assertThat(count("assignment_submissions", "id = ?", held)).isEqualTo(1);
		assertThat(count("assignment_submissions", "id = ?", gone)).isZero();
		assertThat(count("submission_contributions", "submission_id = ?", gone)).isZero();
	}

	/** The shared work of Abel's and Bethlehem's group, 1,500 days old, at an assignment that was closed since. */
	private UUID oldClosedTeamWork(Pf p) throws Exception {
		UUID a = assignment(p, "groupWork", true);
		call(HttpMethod.POST, one(p, a) + "/groups", p.lead(), body("name", "Team 1", "memberIds", List.of(p.s1(), p.s2())), 201);
		UUID work = id(submitText(p, a, p.student1(), "old team work"));
		this.jdbc.update("update assignments set status = 'CLOSED', closed_at = now() where id = ?", a);
		age(work, 1500);
		return work;
	}

	/** A student's attempt, 1,500 days old, at an assignment that was closed since. */
	private UUID oldClosedWork(Pf p, com.nemaz.school.support.Persona student) throws Exception {
		UUID a = assignment(p);
		UUID work = id(submitText(p, a, student, "old work"));
		this.jdbc.update("update assignments set status = 'CLOSED', closed_at = now() where id = ?", a);
		age(work, 1500);
		return work;
	}

	private void hold(String type, UUID target) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into legal_holds (id, target_type, target_id, reason_code, placed_by, placed_at) values (?, ?, ?, 'LITIGATION', ?, now())", id,
				type, target, this.personas.platformAdmin().userId());
		this.holds.add(id);
	}

}
