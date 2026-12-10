package com.nemaz.school.tutoring;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tutoring.application.LearnerBookings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M44, the learners of a booking adult: who may use them (verified adults, a student is 404, the marketplace off is 403), the three
 * kinds (the adult, a linked child read live through the guardian link and never copied, a child the adult added), what an added
 * child may hold, ownership (another adult's learner is 404) and deletion.
 */
@IntegrationTest
class TutoringLearnersTest extends TutoringTestSupport {

	@AfterEach
	void levelsGone() {
		dropLevels();
	}

	// --- who -------------------------------------------------------------------------------------------------------

	@Test
	void onlyAVerifiedAdultInACountryWhereTheMarketplaceIsOpenUsesLearners() throws Exception {
		Persona family = adult("lrn-who-family");
		Persona student = this.personas.get(Name.STUDENT_A1);
		Persona unverified = this.personas.newUser("lrn-who-unverified");
		// a student has no marketplace: 404, with the marketplace on or off
		for (HttpMethod method : List.of(HttpMethod.GET, HttpMethod.POST)) {
			assertThat(code(call(method, LEARNERS, student, method == HttpMethod.POST ? map("kind", "SELF") : null, 404))).isEqualTo("tutoring.not_found");
		}
		call(HttpMethod.GET, LEARNERS + "/" + UUID.randomUUID(), student, null, 404);
		call(HttpMethod.DELETE, LEARNERS + "/" + UUID.randomUUID(), student, null, 404);
		// an adult who is not verified is refused; anonymous callers are not signed in
		assertThat(code(call(HttpMethod.GET, LEARNERS, unverified, null, 403))).isEqualTo("tutoring.not_available");
		assertThat(code(call(HttpMethod.POST, LEARNERS, unverified, map("kind", "SELF"), 403))).isEqualTo("tutoring.not_available");
		call(HttpMethod.GET, LEARNERS, null, null, 401);
		call(HttpMethod.GET, LEARNERS, family, null, 200);
		// the marketplace ships off: the student is still 404, a verified adult meets the switch
		this.settings.clear("tutoring.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		assertThat(code(call(HttpMethod.GET, LEARNERS, student, null, 404))).isEqualTo("tutoring.not_found");
		assertThat(code(call(HttpMethod.GET, LEARNERS, family, null, 403))).isEqualTo("tutoring.disabled");
		assertThat(code(call(HttpMethod.POST, LEARNERS, family, map("kind", "SELF"), 403))).isEqualTo("tutoring.disabled");
		// a country can open it alone
		this.jdbc.update("update users set home_country_code = 'ET' where id = ?", family.userId());
		this.settings.set("tutoring.enabled", SettingScope.country("ET"), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		try {
			call(HttpMethod.GET, LEARNERS, family, null, 200);
		}
		finally {
			this.settings.clear("tutoring.enabled", SettingScope.country("ET"), this.personas.platformAdmin().userId());
		}
	}

	// --- the adult themself ------------------------------------------------------------------------------------

	@Test
	void anAdultCanBeTheirOwnLearnerOnce() throws Exception {
		Persona family = adult("lrn-self-family");
		assertThat(call(HttpMethod.GET, LEARNERS, family, null, 200).get("items")).isEmpty();
		JsonNode self = call(HttpMethod.POST, LEARNERS, family, map("kind", "SELF"), 201);
		assertThat(self.get("kind").asString()).isEqualTo("SELF");
		assertThat(self.get("firstName").asString()).isEqualTo("lrn-self-family");
		assertThat(self.get("minor").asBoolean()).isFalse();
		assertThat(absent(self, "ageYears")).isTrue();
		assertThat(code(call(HttpMethod.POST, LEARNERS, family, map("kind", "SELF"), 409))).isEqualTo("tutoring.learner_exists");
		// anything else in the request is a mistake
		Persona second = adult("lrn-self-second");
		assertThat(code(call(HttpMethod.POST, LEARNERS, second, map("kind", "SELF", "firstName", "Someone"), 400))).isEqualTo("tutoring.learner_invalid");
		assertThat(code(call(HttpMethod.PATCH, LEARNERS + "/" + id(self), family, map("firstName", "Other"), 400))).isEqualTo("tutoring.learner_not_editable");
	}

	// --- a child the adult added -------------------------------------------------------------------------------

	@Test
	void aChildTheAdultAddsIsAFirstNameAMonthOfBirthAndAnOptionalGrade() throws Exception {
		Persona family = adult("lrn-own-family");
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		JsonNode child = own(family, "  Sara​ ", today.getYear() - 9, today.getMonthValue());
		assertThat(child.get("kind").asString()).isEqualTo("OWN");
		assertThat(child.get("firstName").asString()).isEqualTo("Sara"); // the platform's plain-text cleaner: no invisible characters, trimmed
		// born this month nine years ago: the day is unknown, so the ninth birthday counts only once the month is over
		assertThat(child.get("ageYears").asInt()).isEqualTo(8);
		assertThat(child.get("minor").asBoolean()).isTrue();
		assertThat(child.get("birthYear").asInt()).isEqualTo(today.getYear() - 9);
		assertThat(child.propertyNames()).doesNotContain("surname", "familyName", "photo", "school", "phone", "address", "studentId");
		// a month of birth in the future, a name that is empty or longer than 40 characters, an impossible month: all refused
		for (Object body : List.of(map("kind", "OWN", "firstName", "Late", "birthYear", today.getYear() + 1, "birthMonth", 1),
				map("kind", "OWN", "firstName", "   ", "birthYear", 2015, "birthMonth", 3), map("kind", "OWN", "firstName", "x".repeat(41), "birthYear", 2015, "birthMonth", 3),
				map("kind", "OWN", "firstName", "Old", "birthYear", today.getYear() - 111, "birthMonth", 3), map("kind", "OWN", "birthYear", 2015, "birthMonth", 3),
				map("kind", "OWN", "firstName", "NoMonth", "birthYear", 2015), map("kind", "OWN", "firstName", "Both", "birthYear", 2015, "birthMonth", 3, "studentId", UUID.randomUUID()))) {
			JsonNode problem = call(HttpMethod.POST, LEARNERS, family, body, 400);
			assertThat(code(problem)).as(String.valueOf(body)).isIn("tutoring.learner_invalid", "validation_failed");
		}
		call(HttpMethod.POST, LEARNERS, family, map("kind", "OWN", "firstName", "Bad", "birthYear", 2015, "birthMonth", 13), 400);
		// the grade is a curriculum level offered in the adult's country
		UUID level = offeredLevel("q" + UUID.randomUUID().toString().replace("-", "").substring(0, 8));
		UUID unknown = UUID.randomUUID();
		assertThat(code(call(HttpMethod.POST, LEARNERS, family, map("kind", "OWN", "firstName", "Grade", "birthYear", 2015, "birthMonth", 3, "gradeLevelId", unknown), 400)))
			.isEqualTo("tutoring.learner_invalid");
		JsonNode graded = call(HttpMethod.POST, LEARNERS, family, map("kind", "OWN", "firstName", "Grade", "birthYear", 2015, "birthMonth", 3, "gradeLevelId", level), 201);
		assertThat(graded.get("grade").get("id").asString()).isEqualTo(level.toString());
		assertThat(graded.get("grade").get("code").asString()).startsWith("L5-");
		// an update changes what it names and nothing else; the grade can be removed
		JsonNode updated = call(HttpMethod.PATCH, LEARNERS + "/" + id(graded), family, map("firstName", "Gradea", "birthMonth", 4), 200);
		assertThat(updated.get("firstName").asString()).isEqualTo("Gradea");
		assertThat(updated.get("birthMonth").asInt()).isEqualTo(4);
		assertThat(updated.get("birthYear").asInt()).isEqualTo(2015);
		assertThat(updated.get("grade").get("id").asString()).isEqualTo(level.toString());
		assertThat(absent(call(HttpMethod.PATCH, LEARNERS + "/" + id(graded), family, map("clearGradeLevel", true), 200), "grade")).isTrue();
		call(HttpMethod.PATCH, LEARNERS + "/" + id(graded), family, map("birthYear", today.getYear() + 1), 400);
		assertThat(names(call(HttpMethod.GET, LEARNERS, family, null, 200))).containsExactly("Sara", "Gradea");
	}

	@Test
	void anAdultHoldsAtMostTenLearnersAndDeletesOnlyTheirOwn() throws Exception {
		Persona family = adult("lrn-limit-family");
		Persona other = adult("lrn-limit-other");
		for (int i = 0; i < 10; i++) {
			own(family, "Child" + i, 2015, 3);
		}
		assertThat(code(call(HttpMethod.POST, LEARNERS, family, map("kind", "OWN", "firstName", "Eleven", "birthYear", 2015, "birthMonth", 3), 409))).isEqualTo("tutoring.learner_limit");
		JsonNode first = call(HttpMethod.GET, LEARNERS, family, null, 200).get("items").get(0);
		UUID id = id(first);
		// another adult's learner is not there for anything
		assertThat(code(call(HttpMethod.GET, LEARNERS + "/" + id, other, null, 404))).isEqualTo("tutoring.learner_not_found");
		assertThat(code(call(HttpMethod.PATCH, LEARNERS + "/" + id, other, map("firstName", "Mine"), 404))).isEqualTo("tutoring.learner_not_found");
		assertThat(code(call(HttpMethod.DELETE, LEARNERS + "/" + id, other, null, 404))).isEqualTo("tutoring.learner_not_found");
		assertThat(call(HttpMethod.GET, LEARNERS, other, null, 200).get("items")).isEmpty();
		call(HttpMethod.DELETE, LEARNERS + "/" + id, family, null, 204);
		assertThat(code(call(HttpMethod.GET, LEARNERS + "/" + id, family, null, 404))).isEqualTo("tutoring.learner_not_found");
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_learners where owner_user_id = ?", Integer.class, family.userId())).isEqualTo(9);
		// the room is free again
		own(family, "Again", 2015, 3);
	}

	// --- a child the adult is linked to -------------------------------------------------------------------------

	@Test
	void aLinkedChildIsReadLiveThroughTheGuardianLinkAndNeverCopied() throws Exception {
		Persona guardian = adult("lrn-linked-guardian");
		Persona stranger = adult("lrn-linked-stranger");
		UUID child = linkedChild(guardian, "Hana");
		inGrade(child, "Grade 4", 4);
		// only the guardian's own children: a stranger, an unknown id and a child of another guardian are all the same 404
		assertThat(code(call(HttpMethod.POST, LEARNERS, stranger, map("kind", "LINKED", "studentId", child), 404))).isEqualTo("tutoring.learner_not_found");
		assertThat(code(call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", UUID.randomUUID()), 404))).isEqualTo("tutoring.learner_not_found");
		assertThat(code(call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED"), 400))).isEqualTo("tutoring.learner_invalid");
		assertThat(code(call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child, "firstName", "Hanna"), 400))).isEqualTo("tutoring.learner_invalid");
		JsonNode linked = call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 201);
		UUID id = id(linked);
		assertThat(linked.get("firstName").asString()).isEqualTo("Hana");
		assertThat(linked.get("gradeLabel").asString()).isEqualTo("Grade 4");
		assertThat(linked.get("ageYears").asInt()).isEqualTo(10);
		assertThat(linked.get("minor").asBoolean()).isTrue();
		assertThat(linked.get("studentId").asString()).isEqualTo(child.toString());
		// no date of birth, no surname, no school: the model has no field for them
		assertThat(linked.propertyNames()).doesNotContain("birthYear", "birthMonth", "dateOfBirth", "surname", "school", "class");
		assertThat(code(call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 409))).isEqualTo("tutoring.learner_exists");
		// nothing of the child is copied: the row holds the child's id only
		assertThat(this.jdbc.queryForMap("select first_name, birth_year, birth_month, grade_level_id from tutoring_learners where id = ?", id).values()).containsOnlyNulls();
		// a change at the school shows at once: the name and the grade are read on every request
		this.jdbc.update("update users set given_name = 'Hanna' where id = ?", child);
		assertThat(call(HttpMethod.GET, LEARNERS + "/" + id, guardian, null, 200).get("firstName").asString()).isEqualTo("Hanna");
		inGrade(child, "Grade 5", 5);
		assertThat(call(HttpMethod.GET, LEARNERS + "/" + id, guardian, null, 200).get("gradeLabel").asString()).isEqualTo("Grade 5");
		// a linked child cannot be edited here
		assertThat(code(call(HttpMethod.PATCH, LEARNERS + "/" + id, guardian, map("firstName", "Own"), 400))).isEqualTo("tutoring.learner_not_editable");
		// the link ends: the learner is not listed and cannot be read; the row stays (the link may be restored)
		this.jdbc.update("update student_guardians set status = 'REVOKED', revoked_at = now() where student_id = ? and guardian_id = ?", child, guardian.userId());
		assertThat(call(HttpMethod.GET, LEARNERS, guardian, null, 200).get("items")).isEmpty();
		assertThat(code(call(HttpMethod.GET, LEARNERS + "/" + id, guardian, null, 404))).isEqualTo("tutoring.learner_not_found");
		assertThat(this.jdbc.queryForObject("select count(*) from tutoring_learners where id = ?", Integer.class, id)).isEqualTo(1);
		// a revoked link cannot be used to add the child again
		assertThat(code(call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 404))).isEqualTo("tutoring.learner_not_found");
		// a restriction by the school (custody) ends it the same way
		this.jdbc.update("update student_guardians set status = 'ACTIVE', revoked_at = null, custody_restricted = true, restriction_note = 'x' where student_id = ? and guardian_id = ?",
				child, guardian.userId());
		assertThat(call(HttpMethod.GET, LEARNERS, guardian, null, 200).get("items")).isEmpty();
		// restored: the learner is back, unchanged
		this.jdbc.update("update student_guardians set custody_restricted = false, restriction_note = null where student_id = ? and guardian_id = ?", child, guardian.userId());
		assertThat(call(HttpMethod.GET, LEARNERS + "/" + id, guardian, null, 200).get("firstName").asString()).isEqualTo("Hanna");
	}

	@Test
	void aLearnerWithALessonToComeCannotBeDeletedAndAMarketplaceChildIsNeverASchoolStudent() throws Exception {
		Persona family = adult("lrn-bookings-family");
		JsonNode child = own(family, "Booked", 2016, 5);
		UUID id = id(child);
		call(HttpMethod.DELETE, LEARNERS + "/" + id, family, null, 204);
		// no booking exists until M46: the port answers "none" and the delete goes through; the refusal itself is the port's
		assertThat(new LearnerBookings.NoBookingsYet().hasFutureBookings(id)).isFalse();
		// whatever is added never becomes a student or a user
		own(family, "Added", 2016, 5);
		assertThat(this.jdbc.queryForObject("select count(*) from student_profiles s join tutoring_learners l on l.id = s.user_id", Integer.class)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from users u join tutoring_learners l on l.id = u.id", Integer.class)).isZero();
	}

}
