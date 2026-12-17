package com.nemaz.school.academic;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.SchoolApiTestSupport;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A child enrolled in two schools: what a teacher of one school may do with the child is decided by that school's classes only.
 * The teacher also works in the other school, in a class that does not hold the child.
 */
@IntegrationTest
class ClassMembershipsSchoolScopeTest extends SchoolApiTestSupport {

	@Autowired
	ClassMemberships memberships;

	private record Fixture(UUID schoolA, UUID schoolB, UUID classA, UUID classB1, UUID classB2, UUID teacher, UUID student,
			UUID colleagueB) {
	}

	private Fixture fixture(String label) {
		UUID a = this.personas.newSchool(label + "-a");
		UUID b = this.personas.newSchool(label + "-b");
		UUID classA = this.personas.newClass(a, "1A");
		UUID classB1 = this.personas.newClass(b, "1B");
		UUID classB2 = this.personas.newClass(b, "2B");
		UUID teacher = this.personas.newTeacher(a, label + "-teacher");
		// the same person is a teacher of a class of school B that does not hold the child
		this.jdbc.update("""
				insert into school_staff (id, school_id, user_id, staff_type, status, started_on)
				values (?, ?, ?, 'TEACHER', 'ACTIVE', current_date)""", Ids.newId(), b, teacher);
		this.personas.addTeacherToClass(a, classA, teacher, "LEAD", null);
		this.personas.addTeacherToClass(b, classB2, teacher, "LEAD", null);
		// a teacher who really teaches the child in school B
		UUID colleagueB = this.personas.newTeacher(b, label + "-colleague");
		this.personas.addTeacherToClass(b, classB1, colleagueB, "LEAD", null);
		// the child is enrolled in both schools
		UUID student = this.personas.newStudent(a, label + "-child");
		this.personas.addStudentToClass(a, classA, student);
		this.jdbc.update("""
				insert into school_students (id, school_id, student_id, status, admission_on)
				values (?, ?, ?, 'ACTIVE', current_date)""", Ids.newId(), b, student);
		this.personas.addStudentToClass(b, classB1, student);
		return new Fixture(a, b, classA, classB1, classB2, teacher, student, colleagueB);
	}

	@Test
	void everyMembershipQuestionIsAskedInOneSchool() {
		Fixture f = fixture("scope-memberships");
		assertThat(this.memberships.teachesStudent(f.schoolA(), f.teacher(), f.student())).isTrue();
		assertThat(this.memberships.teachesStudent(f.schoolB(), f.teacher(), f.student())).isFalse();
		assertThat(this.memberships.teachesStudent(f.schoolB(), f.colleagueB(), f.student())).isTrue();
		assertThat(this.memberships.teachesStudent(f.schoolA(), f.colleagueB(), f.student())).isFalse();

		assertThat(this.memberships.shareActiveClass(f.schoolA(), f.teacher(), f.student())).isTrue();
		assertThat(this.memberships.shareActiveClass(f.schoolB(), f.teacher(), f.student())).isFalse();

		assertThat(this.memberships.activeStudentIdsOfTeacher(f.schoolA(), f.teacher())).containsExactly(f.student());
		assertThat(this.memberships.activeStudentIdsOfTeacher(f.schoolB(), f.teacher())).isEmpty();

		assertThat(classIds(f.schoolA(), f.student())).containsExactly(f.classA());
		assertThat(classIds(f.schoolB(), f.student())).containsExactly(f.classB1());
	}

	private Set<UUID> classIds(UUID school, UUID student) {
		return new java.util.LinkedHashSet<>(this.memberships.activeClassesOf(school, List.of(student))
			.getOrDefault(student, List.of())
			.stream()
			.map(ClassMemberships.StudentClass::classId)
			.toList());
	}

	@Test
	void aTeacherOfOneSchoolHasNoRightsOverTheChildInTheOther() throws Exception {
		Fixture f = fixture("scope-api");
		Persona teacher = this.personas.personaFor("scope-api-teacher", f.teacher());
		Persona colleague = this.personas.personaFor("scope-api-colleague", f.colleagueB());
		// in school A the teacher teaches the child and sees the full record
		call(HttpMethod.GET, school(f.schoolA()) + "/students/" + f.student(), teacher, null, 200);
		// in school B the same person teaches another class: the child is not theirs there
		call(HttpMethod.GET, school(f.schoolB()) + "/students/" + f.student(), teacher, null, 404);
		call(HttpMethod.GET, school(f.schoolB()) + "/students/" + f.student(), colleague, null, 200);
		call(HttpMethod.GET, school(f.schoolA()) + "/students/" + f.student(), colleague, null, 404);
	}

}
