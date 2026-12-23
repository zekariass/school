package com.nemaz.school.curriculum;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Mastery and evidence (M16b, spec 127: evidence is not mastery). Only a teacher of the student for that subject writes mastery;
 * only the student, their teachers and their guardians read evidence and mastery, never classmates or other schools; the teacher's
 * note stays with staff; nothing is automatic and nothing about it reaches the audit log in the clear.
 */
@IntegrationTest
class MasteryApiTest extends CurriculumApiSupport {

	@Autowired
	LearningEvidence evidence;

	/** A school with one class (maths, art), a mapped subject, an adopted version, the people of the class and people who must not see it. */
	private record World(UUID school, UUID classId, UUID math, UUID art, Mini curriculum, Mini unmapped, Persona lead, Persona mathTeacher,
			Persona artTeacher, Persona assistant, Persona otherClassTeacher, Persona admin, UUID studentId, Persona student, Persona classmate,
			Persona otherClassStudent, Persona guardian, Persona restrictedGuardian, Persona pendingGuardian, Persona classmateGuardian,
			Persona outsider) {
	}

	private Persona persona(String label, UUID id) {
		return this.personas.personaFor(label, id);
	}

	private World world(String label) {
		UUID school = curriculumSchool(label);
		String country = countryOf(school);
		Mini curriculum = inForce(country);
		Mini unmapped = inForce(country);
		UUID math = schoolSubject(school, "Maths");
		UUID art = schoolSubject(school, "Art");
		this.jdbc.update("update subjects set curriculum_subject_id = ? where id = ?", curriculum.subject(), math);
		this.jdbc.update("insert into school_curriculum_adoptions (school_id, curriculum_version_id, adopted_from) values (?, ?, ?)", school,
				curriculum.version(), java.sql.Date.valueOf(LocalDate.now().minusDays(30)));
		UUID classId = this.personas.newClass(school, label + "-class");
		classTeachesSubject(school, classId, math);
		classTeachesSubject(school, classId, art);
		UUID lead = this.personas.newTeacher(school, label + "-lead");
		this.personas.addTeacherToClass(school, classId, lead, "LEAD", null);
		UUID mathTeacher = this.personas.newTeacher(school, label + "-math");
		this.personas.addTeacherToClass(school, classId, mathTeacher, "SUBJECT_TEACHER", math);
		UUID artTeacher = this.personas.newTeacher(school, label + "-art");
		this.personas.addTeacherToClass(school, classId, artTeacher, "SUBJECT_TEACHER", art);
		UUID assistant = this.personas.newTeacher(school, label + "-assistant");
		this.personas.addTeacherToClass(school, classId, assistant, "ASSISTANT", null);
		UUID otherClass = this.personas.newClass(school, label + "-other");
		UUID otherClassTeacher = this.personas.newTeacher(school, label + "-otherteacher");
		this.personas.addTeacherToClass(school, otherClass, otherClassTeacher, "LEAD", null);
		classTeachesSubject(school, otherClass, math);
		UUID student = this.personas.newStudent(school, label + "-student");
		this.personas.addStudentToClass(school, classId, student);
		UUID classmate = this.personas.newStudent(school, label + "-classmate");
		this.personas.addStudentToClass(school, classId, classmate);
		UUID otherClassStudent = this.personas.newStudent(school, label + "-otherstudent");
		this.personas.addStudentToClass(school, otherClass, otherClassStudent);
		Persona guardian = this.personas.newUser(label + "-guardian");
		this.personas.linkGuardian(student, guardian.userId(), "ACTIVE", false);
		Persona restricted = this.personas.newUser(label + "-restricted");
		this.personas.linkGuardian(student, restricted.userId(), "ACTIVE", true);
		Persona pending = this.personas.newUser(label + "-pending");
		this.personas.linkGuardian(student, pending.userId(), "PENDING", false);
		Persona classmateGuardian = this.personas.newUser(label + "-classmateguardian");
		this.personas.linkGuardian(classmate, classmateGuardian.userId(), "ACTIVE", false);
		return new World(school, classId, math, art, curriculum, unmapped, persona(label + "-lead", lead), persona(label + "-math", mathTeacher),
				persona(label + "-art", artTeacher), persona(label + "-assistant", assistant), persona(label + "-otherteacher", otherClassTeacher),
				this.personas.schoolAdmin(school, label + "-admin"), student, persona(label + "-student", student), persona(label + "-classmate", classmate),
				persona(label + "-otherstudent", otherClassStudent), guardian, restricted, pending, classmateGuardian, this.personas.newUser(label + "-outsider"));
	}

	private static String api(World w) {
		return "/api/v1/schools/" + w.school + "/curriculum";
	}

	private Map<String, Object> decision(World w, UUID objective, String level, String note) {
		java.util.Map<String, Object> body = new java.util.HashMap<>();
		body.put("studentId", w.studentId);
		body.put("objectiveId", objective);
		body.put("level", level);
		if (note != null) {
			body.put("basisNote", note);
		}
		return body;
	}

	private Call record(World w, Persona who, String level) throws Exception {
		return post(api(w) + "/mastery", who, decision(w, w.curriculum.first(), level, null));
	}

	@Test
	void onlyATeacherOfTheStudentForThatSubjectRecordsMastery() throws Exception {
		World w = world("ms-write");
		for (Persona allowed : List.of(w.lead, w.mathTeacher)) {
			Call ok = record(w, allowed, "DEVELOPING");
			assertThat(ok.status()).as(allowed.name() + " " + ok.body()).isEqualTo(201);
			assertThat(ok.body().get("level").asString()).isEqualTo("DEVELOPING");
			assertThat(ok.body().get("decidedBy").asString()).isEqualTo(allowed.userId().toString());
		}
		// a subject teacher of another subject, an assistant, a teacher of another class, an administrator, the student, a guardian,
		// a classmate and a stranger: the same refusal
		for (Persona denied : List.of(w.artTeacher, w.assistant, w.otherClassTeacher, w.admin)) {
			Call refused = record(w, denied, "MASTERED");
			assertThat(refused.status()).as(denied.name()).isIn(403);
		}
		for (Persona denied : List.of(w.artTeacher, w.assistant, w.otherClassTeacher)) {
			assertThat(record(w, denied, "MASTERED").code()).as(denied.name()).isEqualTo("curriculum.mastery_denied");
		}
		for (Persona denied : List.of(w.student, w.classmate, w.otherClassStudent)) {
			assertThat(record(w, denied, "MASTERED").status()).as(denied.name()).isEqualTo(403);
		}
		assertThat(record(w, w.outsider, "MASTERED").status()).isEqualTo(404);
		Persona other = this.personas.schoolAdmin(curriculumSchool("ms-write-other"), "ms-write-other-admin");
		assertThat(record(w, other, "MASTERED").status()).isEqualTo(404);
		assertThat(this.jdbc.queryForObject("select count(*) from mastery_records where student_id = ?", Integer.class, w.studentId)).isEqualTo(2);
	}

	@Test
	void aStudentWhoIsNotInTheTeachersClassesAndAFormerTeacherAreRefusedTheSame() throws Exception {
		World w = world("ms-scope");
		Call otherStudent = post(api(w) + "/mastery", w.lead, Map.of("studentId", w.otherClassStudent.userId(), "objectiveId", w.curriculum.first(), "level", "EMERGING"));
		assertThat(otherStudent.status()).isEqualTo(403);
		assertThat(otherStudent.code()).isEqualTo("curriculum.mastery_denied");
		Call unknown = post(api(w) + "/mastery", w.lead, Map.of("studentId", UUID.randomUUID(), "objectiveId", w.curriculum.first(), "level", "EMERGING"));
		assertThat(unknown.code()).as("the same answer for a student that does not exist").isEqualTo("curriculum.mastery_denied");
		this.jdbc.update("update class_teachers set status = 'FORMER', left_at = now() where teacher_id = ?", w.lead.userId());
		assertThat(record(w, w.lead, "EMERGING").code()).isEqualTo("curriculum.mastery_denied");
		UUID left = this.personas.newStudent(w.school, "ms-scope-left");
		this.personas.addStudentToClass(w.school, w.classId, left);
		this.jdbc.update("update class_students set status = 'FORMER', left_at = now(), left_reason = 'REMOVED' where student_id = ?", left);
		assertThat(post(api(w) + "/mastery", w.mathTeacher, Map.of("studentId", left, "objectiveId", w.curriculum.first(), "level", "EMERGING")).code())
			.isEqualTo("curriculum.mastery_denied");
	}

	/** The classes and subjects a person's capabilities say they may record mastery for, as {classId: subjectIds}. */
	private Map<UUID, java.util.Set<UUID>> scopes(World w, Persona who) throws Exception {
		Call caps = get(api(w) + "/capabilities", who);
		assertThat(caps.status()).as(who.name()).isEqualTo(200);
		Map<UUID, java.util.Set<UUID>> out = new java.util.HashMap<>();
		for (JsonNode scope : caps.body().get("masteryScopes")) {
			java.util.Set<UUID> subjects = new java.util.HashSet<>();
			scope.get("subjectIds").forEach((s) -> subjects.add(UUID.fromString(s.asString())));
			out.put(UUID.fromString(scope.get("classId").asString()), subjects);
		}
		assertThat(caps.body().get("canRecordMastery").asBoolean()).as(who.name() + " flag matches its scopes").isEqualTo(!out.isEmpty());
		return out;
	}

	@Test
	void theMasteryCapabilityIsTheWriteRuleWithoutTheStudentAndTheObjective() throws Exception {
		World w = world("ms-caps");
		// art is mapped as well, so that a record for an art objective is a decision and not a 422
		this.jdbc.update("update subjects set curriculum_subject_id = ? where id = ?", w.unmapped.subject(), w.art);
		assertThat(scopes(w, w.lead)).containsOnlyKeys(w.classId);
		assertThat(scopes(w, w.lead).get(w.classId)).containsExactlyInAnyOrder(w.math, w.art);
		assertThat(scopes(w, w.mathTeacher)).isEqualTo(Map.of(w.classId, java.util.Set.of(w.math)));
		assertThat(scopes(w, w.artTeacher)).isEqualTo(Map.of(w.classId, java.util.Set.of(w.art)));
		// somebody who teaches only another class may record there, never in this one
		assertThat(scopes(w, w.otherClassTeacher)).doesNotContainKey(w.classId).hasSize(1);
		// an assistant, an administrator, a student and a classmate may not record anywhere
		for (Persona none : List.of(w.assistant, w.admin, w.student, w.classmate)) {
			assertThat(scopes(w, none)).as(none.name()).isEmpty();
		}
		// a guardian does not see the curriculum capabilities at all (404), so there is nothing to offer them
		assertThat(get(api(w) + "/capabilities", w.guardian).status()).isEqualTo(404);

		// the capability equals the write rule: for every person, class and subject it says yes exactly where a record is accepted
		for (Persona who : List.of(w.lead, w.mathTeacher, w.artTeacher, w.assistant, w.otherClassTeacher, w.admin, w.student, w.classmate)) {
			java.util.Set<UUID> mayRecord = scopes(w, who).getOrDefault(w.classId, java.util.Set.of());
			Call math = post(api(w) + "/mastery", who, decision(w, w.curriculum.first(), "DEVELOPING", null));
			assertThat(math.status() == 201).as(who.name() + " math " + math.body()).isEqualTo(mayRecord.contains(w.math));
			Call art = post(api(w) + "/mastery", who, decision(w, w.unmapped.first(), "DEVELOPING", null));
			assertThat(art.status() == 201).as(who.name() + " art " + art.body()).isEqualTo(mayRecord.contains(w.art));
		}

		// a teacher who leaves the school or the class loses the capability at once (read live on every request)
		this.jdbc.update("update school_staff set status = 'FORMER', ended_on = current_date where user_id = ? and school_id = ?", w.mathTeacher.userId(), w.school);
		assertThat(get(api(w) + "/capabilities", w.mathTeacher).status()).as("a former member no longer sees the school").isEqualTo(404);
		assertThat(record(w, w.mathTeacher, "MASTERED").status()).isIn(403, 404);
		this.jdbc.update("update class_teachers set status = 'FORMER', left_at = now() where teacher_id = ?", w.lead.userId());
		assertThat(scopes(w, w.lead)).isEmpty();

		// the feature off: nothing is offered
		setFeature(w.school, false);
		JsonNode off = get(api(w) + "/capabilities", w.artTeacher).body();
		assertThat(off.get("enabled").asBoolean()).isFalse();
		assertThat(off.get("canRecordMastery").asBoolean()).isFalse();
		assertThat(off.get("masteryScopes")).isEmpty();
	}

	@Test
	void theObjectiveAndItsSubjectMappingAreChecked() throws Exception {
		World w = world("ms-objective");
		// a subject that the school has not mapped: fail closed, with a clear answer to a teacher of the student
		Call notMapped = post(api(w) + "/mastery", w.lead, decision(w, w.unmapped.first(), "EMERGING", null));
		assertThat(notMapped.status()).isEqualTo(422);
		assertThat(notMapped.code()).isEqualTo("curriculum.subject_not_mapped");
		// a draft version, an unknown objective and another country's objective are not curriculum for this school
		Mini draft = mini(countryOf(w.school), "DRAFT", LocalDate.now().minusYears(1), null);
		String elsewhere = this.jdbc.queryForObject("select code from countries where code <> ? order by code limit 1", String.class, countryOf(w.school));
		for (UUID unavailable : List.of(draft.first(), UUID.randomUUID(), inForce(elsewhere).first())) {
			assertThat(post(api(w) + "/mastery", w.lead, decision(w, unavailable, "EMERGING", null)).code()).isEqualTo("curriculum.objective_unavailable");
		}
		assertThat(post(api(w) + "/mastery", w.lead, decision(w, w.curriculum.first(), "AMAZING", null)).status()).isEqualTo(400);
		assertThat(post(api(w) + "/mastery", w.lead, decision(w, w.curriculum.first(), "MASTERED", "x".repeat(501))).status()).isEqualTo(400);
		assertThat(post(api(w) + "/mastery", w.lead, decision(w, w.curriculum.first(), "MASTERED", "bad\u0007note")).code()).isEqualTo("curriculum.note_invalid");
		// a retired version still takes a decision about work done while it was in force
		this.jdbc.update("update curriculum_versions set status = 'RETIRED' where id = ?", w.curriculum.version());
		assertThat(record(w, w.lead, "PROFICIENT").status()).isEqualTo(201);
		setFeature(w.school, false);
		assertThat(record(w, w.lead, "MASTERED").code()).isEqualTo("curriculum.feature_disabled");
	}

	@Test
	void theNewestDecisionIsTheCurrentLevelAndOnlyStaffSeeTheNoteAndTheTeacher() throws Exception {
		World w = world("ms-read");
		post(api(w) + "/mastery", w.lead, decision(w, w.curriculum.first(), "EMERGING", "Needs the number line"));
		Thread.sleep(5);
		post(api(w) + "/mastery", w.mathTeacher, decision(w, w.curriculum.first(), "MASTERED", "Counted to ten without help"));
		post(api(w) + "/mastery", w.lead, decision(w, w.curriculum.second(), "DEVELOPING", null));
		String url = api(w) + "/students/" + w.studentId + "/mastery";

		JsonNode staff = get(url, w.assistant).body().get("items");
		assertThat(staff.size()).isEqualTo(2);
		JsonNode first = null;
		for (JsonNode item : staff) {
			if (item.get("objective").get("id").asString().equals(w.curriculum.first().toString())) {
				first = item;
			}
		}
		assertThat(first.get("level").asString()).isEqualTo("MASTERED");
		assertThat(first.get("basisNote").asString()).isEqualTo("Counted to ten without help");
		assertThat(first.get("decidedBy").asString()).isEqualTo(w.mathTeacher.userId().toString());
		assertThat(first.get("objective").get("description").get("en").asString()).isEqualTo("Count to ten");

		for (Persona family : List.of(w.student, w.guardian)) {
			JsonNode seen = get(url, family).body().get("items");
			assertThat(seen.size()).as(family.name()).isEqualTo(2);
			assertThat(seen.toString()).as(family.name()).doesNotContain("Counted to ten without help", "Needs the number line", "basisNote", "decidedBy");
			assertThat(seen.toString()).contains("MASTERED");
		}
		// paging by objective, narrowing by subject
		JsonNode page = get(url + "?limit=1", w.lead).body();
		assertThat(page.get("items").size()).isEqualTo(1);
		assertThat(page.has("nextCursor")).isTrue();
		assertThat(get(url + "?limit=1&cursor=" + page.get("nextCursor").asString(), w.lead).body().get("items").size()).isEqualTo(1);
		assertThat(get(url + "?subjectId=" + w.unmapped.subject(), w.lead).body().get("items").size()).isZero();
		assertThat(get(url + "?cursor=bad", w.lead).status()).isEqualTo(400);
	}

	@Test
	void classmatesOtherChildrensGuardiansAdministratorsAndOtherSchoolsNeverReadEvidenceOrMastery() throws Exception {
		World w = world("ms-private");
		record(w, w.lead, "DEVELOPING");
		this.evidence.recordEvidence(new EvidenceRecord(w.studentId, w.school, w.curriculum.first(), EvidenceSource.QUIZ_ATTEMPT, Ids.newId(),
				new BigDecimal("0.7"), Instant.parse("2027-01-15T08:30:00Z"), null));
		Persona otherSchoolTeacher = persona("ms-private-t2", this.personas.newTeacher(curriculumSchool("ms-private-other"), "ms-private-t2"));
		for (String kind : new String[] { "mastery", "evidence" }) {
			String url = api(w) + "/students/" + w.studentId + "/" + kind;
			for (Persona reader : List.of(w.lead, w.mathTeacher, w.artTeacher, w.assistant, w.student, w.guardian)) {
				assertThat(get(url, reader).status()).as(kind + " " + reader.name()).isEqualTo(200);
			}
			for (Persona refused : List.of(w.classmate, w.otherClassStudent, w.classmateGuardian, w.restrictedGuardian, w.pendingGuardian, w.otherClassTeacher,
					w.admin, w.outsider, otherSchoolTeacher)) {
				Call call = get(url, refused);
				assertThat(call.status()).as(kind + " " + refused.name()).isEqualTo(404);
				assertThat(call.code()).isEqualTo("curriculum.student_not_found");
			}
			assertThat(get(api(w) + "/students/" + UUID.randomUUID() + "/" + kind, w.lead).code()).isEqualTo("curriculum.student_not_found");
		}
		// a guardian whose link may not see academics, a revoked one and a former teacher
		this.jdbc.update("update student_guardians set can_view_academics = false where guardian_id = ?", w.guardian.userId());
		assertThat(get(api(w) + "/students/" + w.studentId + "/mastery", w.guardian).status()).isEqualTo(404);
		this.jdbc.update("update class_teachers set status = 'FORMER', left_at = now() where teacher_id = ?", w.assistant.userId());
		assertThat(get(api(w) + "/students/" + w.studentId + "/evidence", w.assistant).status()).isEqualTo(404);
		// the feature off: those who may read are told, nobody else learns anything
		setFeature(w.school, false);
		assertThat(get(api(w) + "/students/" + w.studentId + "/mastery", w.lead).code()).isEqualTo("curriculum.feature_disabled");
		assertThat(get(api(w) + "/students/" + w.studentId + "/mastery", w.classmate).code()).isEqualTo("curriculum.student_not_found");
	}

	@Test
	void onlyAGuardianWhoMayViewAcademicsReadsTheProgressSwitchAndItSaysNothingElse() throws Exception {
		World w = world("ms-switch");
		record(w, w.lead, "DEVELOPING");
		String url = api(w) + "/students/" + w.studentId + "/progress-availability";
		Call on = get(url, w.guardian);
		assertThat(on.status()).isEqualTo(200);
		assertThat(on.body().get("progressAvailable").asBoolean()).isTrue();
		assertThat(on.body().size()).as("on or off, nothing else").isEqualTo(1);
		// it is not a read of the child's levels: nothing is audited
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action = 'curriculum.progress.read'", Integer.class,
				w.school)).isZero();
		// everybody else gets the 404 of an unknown student, the child and the teachers included
		Persona otherSchoolTeacher = persona("ms-switch-t2", this.personas.newTeacher(curriculumSchool("ms-switch-other"), "ms-switch-t2"));
		for (Persona refused : List.of(w.student, w.lead, w.assistant, w.classmate, w.classmateGuardian, w.restrictedGuardian, w.pendingGuardian,
				w.admin, w.outsider, otherSchoolTeacher)) {
			Call call = get(url, refused);
			assertThat(call.status()).as(refused.name()).isEqualTo(404);
			assertThat(call.code()).as(refused.name()).isEqualTo("curriculum.student_not_found");
		}
		assertThat(get(api(w) + "/students/" + UUID.randomUUID() + "/progress-availability", w.guardian).code()).isEqualTo("curriculum.student_not_found");
		// the link is read at every request: a guardian without academics and a revoked one lose it at once
		this.jdbc.update("update student_guardians set can_view_academics = false where guardian_id = ?", w.guardian.userId());
		assertThat(get(url, w.guardian).status()).isEqualTo(404);
		this.jdbc.update("update student_guardians set can_view_academics = true where guardian_id = ?", w.guardian.userId());
		assertThat(get(url, w.guardian).status()).isEqualTo(200);
		// the feature off: still a plain answer, false
		setFeature(w.school, false);
		Call off = get(url, w.guardian);
		assertThat(off.status()).isEqualTo(200);
		assertThat(off.body().get("progressAvailable").asBoolean()).isFalse();
		// a student who left the school
		this.jdbc.update("update school_students set status = 'WITHDRAWN' where student_id = ? and school_id = ?", w.studentId, w.school);
		assertThat(get(url, w.guardian).status()).isEqualTo(404);
	}

	@Test
	void evidenceIsListedNewestFirstWithItsSourceAndNeverMakesMastery() throws Exception {
		World w = world("ms-evidence");
		UUID attempt = Ids.newId();
		this.evidence.recordEvidence(new EvidenceRecord(w.studentId, w.school, w.curriculum.first(), EvidenceSource.QUIZ_ATTEMPT, attempt, new BigDecimal("0.4"),
				Instant.parse("2027-01-10T08:00:00Z"), null));
		this.evidence.recordEvidence(new EvidenceRecord(w.studentId, w.school, w.curriculum.first(), EvidenceSource.PORTFOLIO_ITEM, Ids.newId(), null,
				Instant.parse("2027-01-12T08:00:00Z"), null));
		this.evidence.recordEvidence(new EvidenceRecord(w.studentId, w.school, w.unmapped.first(), EvidenceSource.ASSESSMENT_RESULT, Ids.newId(),
				BigDecimal.ONE, Instant.parse("2027-01-14T08:00:00Z"), null));
		String url = api(w) + "/students/" + w.studentId + "/evidence";
		JsonNode all = get(url, w.student).body().get("items");
		assertThat(all.size()).isEqualTo(3);
		assertThat(all.get(0).get("source").asString()).isEqualTo("ASSESSMENT_RESULT");
		assertThat(all.get(0).get("scoreNormalized").asDouble()).isEqualTo(1.0);
		assertThat(all.get(2).get("sourceId").asString()).isEqualTo(attempt.toString());
		assertThat(all.get(1).has("scoreNormalized")).isFalse();
		JsonNode page = get(url + "?limit=2", w.guardian).body();
		assertThat(page.get("items").size()).isEqualTo(2);
		assertThat(get(url + "?limit=2&cursor=" + page.get("nextCursor").asString(), w.guardian).body().get("items").size()).isEqualTo(1);
		assertThat(get(url + "?subjectId=" + w.curriculum.subject(), w.lead).body().get("items").size()).isEqualTo(2);
		// evidence alone creates no mastery decision, whatever the score
		assertThat(this.jdbc.queryForObject("select count(*) from mastery_records where student_id = ?", Integer.class, w.studentId)).isZero();
		assertThat(get(api(w) + "/students/" + w.studentId + "/mastery", w.lead).body().get("items").size()).isZero();
	}

	@Test
	void auditRowsNameTheStudentAndTheObjectiveNeverTheLevelOrTheNote() throws Exception {
		World w = world("ms-audit");
		Call made = post(api(w) + "/mastery", w.lead, decision(w, w.curriculum.first(), "MASTERED", "Secret reasoning about this child"));
		get(api(w) + "/students/" + w.studentId + "/mastery", w.lead);
		get(api(w) + "/students/" + w.studentId + "/mastery", w.student);
		String rows = String.join(" ", this.jdbc.queryForList(
				"select action || ' ' || coalesce(target_id::text, '') || ' ' || coalesce(metadata::text, '') || ' ' || coalesce(changes::text, '') from audit_logs where school_id = ? and action like 'curriculum.%'",
				String.class, w.school));
		assertThat(rows).contains("curriculum.mastery.record", made.id(), w.studentId.toString(), w.curriculum.first().toString());
		assertThat(rows).doesNotContain("Secret reasoning", "MASTERED", "DEVELOPING");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action = 'curriculum.progress.read'", Integer.class, w.school))
			.as("a read by staff is audited, a student reading their own is not").isEqualTo(1);
	}

}
