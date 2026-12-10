package com.nemaz.school.tutoring;

import java.sql.Date;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.guardians.GuardianLinkChanged;
import com.nemaz.school.guardians.GuardianLinkChanged.Change;
import com.nemaz.school.people.StudentWithdrawnFromSchool;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.LearnerLinkEvents;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * M44 review fixes for the learners: the booking flag of the link decides, the minor flag follows the full date of birth (and, for an
 * added child, the end of the birth month), the grade is the school behind the link's, and a linked learner goes when its basis goes
 * (event, child leaves, sweep) while a restriction only hides it.
 */
@IntegrationTest
class TutoringLearnerLinksTest extends TutoringTestSupport {

	@Autowired
	ApplicationEventPublisher events;

	@Autowired
	LearnerLinkEvents links;

	private int rows(UUID owner) {
		return this.jdbc.queryForObject("select count(*) from tutoring_learners where owner_user_id = ?", Integer.class, owner);
	}

	private void publish(Object event) {
		this.tx.executeWithoutResult((status) -> this.events.publishEvent(event));
	}

	private UUID link(UUID child, Persona guardian) {
		return this.jdbc.queryForObject("select id from student_guardians where student_id = ? and guardian_id = ?", UUID.class, child, guardian.userId());
	}

	// --- the booking flag ---------------------------------------------------------------------------------------------

	@Test
	void aLinkThatDoesNotAllowBookingAndPayingYieldsNoLinkedLearner() throws Exception {
		Persona guardian = adult("lnk-flag-guardian");
		UUID child = linkedChild(guardian, "Flagged");
		UUID id = id(call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 201));
		this.jdbc.update("update student_guardians set can_book_and_pay = false where student_id = ? and guardian_id = ?", child, guardian.userId());
		// listed no more, not readable, and no new one can be made from it
		assertThat(call(HttpMethod.GET, LEARNERS, guardian, null, 200).get("items")).isEmpty();
		assertThat(code(call(HttpMethod.GET, LEARNERS + "/" + id, guardian, null, 404))).isEqualTo("tutoring.learner_not_found");
		this.jdbc.update("delete from tutoring_learners where id = ?", id);
		assertThat(code(call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 404))).isEqualTo("tutoring.learner_not_found");
		// the flag is the school's to give back
		this.jdbc.update("update student_guardians set can_book_and_pay = true where student_id = ? and guardian_id = ?", child, guardian.userId());
		call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 201);
	}

	// --- the minor flag ---------------------------------------------------------------------------------------------------

	@Test
	void theLinkedChildsAgeAndMinorFlagComeFromTheFullDateOfBirth() throws Exception {
		Persona guardian = adult("lnk-age-guardian");
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		UUID almost = linkedChild(guardian, "Almost");
		UUID turned = linkedChild(guardian, "Turned");
		UUID unknown = linkedChild(guardian, "Unknown");
		// one day short of 18 is a child, the day itself is not; the month alone would say the same for both
		this.jdbc.update("update users set date_of_birth = ? where id = ?", Date.valueOf(today.minusYears(18).plusDays(1)), almost);
		this.jdbc.update("update users set date_of_birth = ? where id = ?", Date.valueOf(today.minusYears(18)), turned);
		this.jdbc.update("update users set date_of_birth = null where id = ?", unknown);
		JsonNode a = call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", almost), 201);
		JsonNode t = call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", turned), 201);
		JsonNode u = call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", unknown), 201);
		assertThat(a.get("ageYears").asInt()).isEqualTo(17);
		assertThat(a.get("minor").asBoolean()).isTrue();
		assertThat(t.get("ageYears").asInt()).isEqualTo(18);
		assertThat(t.get("minor").asBoolean()).isFalse();
		// no known date of birth: a child, with no age
		assertThat(absent(u, "ageYears")).isTrue();
		assertThat(u.get("minor").asBoolean()).isTrue();
	}

	@Test
	void anAddedChildStaysAChildThroughTheWholeMonthOfTheEighteenthBirthday() throws Exception {
		Persona family = adult("lnk-month-family");
		YearMonth now = YearMonth.from(LocalDate.now(ZoneOffset.UTC));
		YearMonth thisMonth = now.minusYears(18);
		YearMonth lastMonth = now.minusMonths(1).minusYears(18);
		JsonNode inMonth = own(family, "InMonth", thisMonth.getYear(), thisMonth.getMonthValue());
		JsonNode after = own(family, "After", lastMonth.getYear(), lastMonth.getMonthValue());
		// born in this month 18 years ago: the day is unknown, so not yet 18 until the month is over
		assertThat(inMonth.get("ageYears").asInt()).isEqualTo(17);
		assertThat(inMonth.get("minor").asBoolean()).isTrue();
		// born the month before: 18 now
		assertThat(after.get("ageYears").asInt()).isEqualTo(18);
		assertThat(after.get("minor").asBoolean()).isFalse();
		// the month ends: a month later the first is 18 too (the clock moves, nothing else)
		this.clock.advance(Duration.ofDays(32));
		assertThat(call(HttpMethod.GET, LEARNERS + "/" + id(inMonth), family, null, 200).get("minor").asBoolean()).isFalse();
	}

	@Test
	void theSameAddedChildTwiceIsRefusedAndTheGradeIsTheSchoolBehindTheLinks() throws Exception {
		Persona family = adult("lnk-twin-family");
		own(family, "Twin", 2015, 3);
		assertThat(code(call(HttpMethod.POST, LEARNERS, family, map("kind", "OWN", "firstName", "TWIN", "birthYear", 2015, "birthMonth", 3), 409))).isEqualTo("tutoring.learner_exists");
		JsonNode other = own(family, "Twin", 2015, 4);
		assertThat(code(call(HttpMethod.PATCH, LEARNERS + "/" + id(other), family, map("birthMonth", 3), 409))).isEqualTo("tutoring.learner_exists");
		// the grade of a class in another school of the child is not read: only the school that verified the link
		Persona guardian = adult("lnk-grade-guardian");
		UUID child = linkedChild(guardian, "Graded");
		inGrade(child, "Grade 4", 4);
		UUID school2 = this.personas.newSchool("tutoring-other-" + UUID.randomUUID().toString().substring(0, 8));
		UUID level = Ids.newId();
		this.jdbc.update("insert into grade_levels (id, school_id, name, sequence) values (?, ?, 'Grade 9 elsewhere', 9)", level, school2);
		UUID klass = this.personas.newClass(school2, "Elsewhere");
		this.jdbc.update("update classes set grade_level_id = ? where id = ?", level, klass);
		this.personas.addStudentToClass(school2, klass, child);
		JsonNode linked = call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 201);
		assertThat(linked.get("gradeLabel").asString()).isEqualTo("Grade 4");
		// a link no school verified reads no grade at all
		this.jdbc.update("update student_guardians set verified_by_school_id = null where student_id = ? and guardian_id = ?", child, guardian.userId());
		assertThat(absent(call(HttpMethod.GET, LEARNERS + "/" + id(linked), guardian, null, 200), "gradeLabel")).isTrue();
	}

	// --- a linked learner goes with its basis -----------------------------------------------------------------------------

	@Test
	void aRevokedOrRejectedLinkDeletesTheLearnerAndARestrictionOnlyHidesIt() throws Exception {
		Persona guardian = adult("lnk-event-guardian");
		UUID child = linkedChild(guardian, "Event");
		UUID learner = id(call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 201));
		UUID link = link(child, guardian);
		// a custody restriction or a changed flag is an UPDATE: the row stays
		this.jdbc.update("update student_guardians set custody_restricted = true, restriction_note = 'x' where id = ?", link);
		publish(new GuardianLinkChanged(link, child, guardian.userId(), null, Change.UPDATED, null));
		await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).until(() -> rows(guardian.userId()) == 1);
		assertThat(call(HttpMethod.GET, LEARNERS, guardian, null, 200).get("items")).isEmpty();
		// revoked: gone (twice is the same)
		publish(new GuardianLinkChanged(link, child, guardian.userId(), null, Change.REVOKED, null));
		await().atMost(Duration.ofSeconds(20)).until(() -> rows(guardian.userId()) == 0);
		publish(new GuardianLinkChanged(link, child, guardian.userId(), null, Change.REVOKED, null));
		// rejected works the same, and only for the pair
		Persona sibling = adult("lnk-event-sibling");
		this.personas.linkGuardian(child, sibling.userId(), "ACTIVE", false);
		UUID siblingLearner = id(call(HttpMethod.POST, LEARNERS, sibling, map("kind", "LINKED", "studentId", child), 201));
		publish(new GuardianLinkChanged(link, child, guardian.userId(), null, Change.REJECTED, null));
		await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).until(() -> rows(sibling.userId()) == 1);
		publish(new GuardianLinkChanged(link, child, sibling.userId(), null, Change.REJECTED, null));
		await().atMost(Duration.ofSeconds(20)).until(() -> rows(sibling.userId()) == 0);
		assertThat(learner).isNotEqualTo(siblingLearner);
	}

	@Test
	void whenTheChildHasLeftEverySchoolItsLearnersAreDeletedWhoeverHoldsThem() throws Exception {
		Persona guardian = adult("lnk-leave-guardian");
		Persona sibling = adult("lnk-leave-sibling");
		UUID child = linkedChild(guardian, "Leaver");
		this.personas.linkGuardian(child, sibling.userId(), "ACTIVE", false);
		call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 201);
		call(HttpMethod.POST, LEARNERS, sibling, map("kind", "LINKED", "studentId", child), 201);
		UUID school = this.jdbc.queryForObject("select school_id from school_students where student_id = ?", UUID.class, child);
		UUID enrolment = this.jdbc.queryForObject("select id from school_students where student_id = ?", UUID.class, child);
		// still enrolled somewhere else: a withdrawal from one school keeps them
		UUID school2 = this.personas.newSchool("tutoring-second-" + UUID.randomUUID().toString().substring(0, 8));
		this.jdbc.update("insert into school_students (id, school_id, student_id, status, admission_on) values (?, ?, ?, 'ACTIVE', current_date)", Ids.newId(), school2, child);
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = current_date where id = ?", enrolment);
		publish(new StudentWithdrawnFromSchool(school, child, enrolment, null));
		await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).until(() -> rows(guardian.userId()) == 1);
		// the last enrolment ends: both go
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = current_date where student_id = ?", child);
		publish(new StudentWithdrawnFromSchool(school2, child, enrolment, null));
		await().atMost(Duration.ofSeconds(20)).until(() -> rows(guardian.userId()) == 0 && rows(sibling.userId()) == 0);
	}

	@Test
	void theSweepDeletesLearnersWhoseBasisHasBeenGoneForThirtyDaysAndNothingElse() throws Exception {
		Persona guardian = adult("lnk-sweep-guardian");
		UUID revoked = linkedChild(guardian, "Revoked");
		UUID restricted = linkedChild(guardian, "Restricted");
		UUID active = linkedChild(guardian, "Active");
		for (UUID child : new UUID[] { revoked, restricted, active }) {
			call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 201);
		}
		Persona other = adult("lnk-sweep-other");
		own(other, "Own", 2015, 3);
		// a link ended by SQL (no event): kept at first, deleted once it has been gone for 30 days
		this.jdbc.update("update student_guardians set status = 'REVOKED', revoked_at = now() where student_id = ? and guardian_id = ?", revoked, guardian.userId());
		this.jdbc.update("update student_guardians set custody_restricted = true, restriction_note = 'x' where student_id = ? and guardian_id = ?", restricted, guardian.userId());
		assertThat(this.links.sweep()).isZero();
		this.clock.advance(Duration.ofDays(29));
		assertThat(this.links.sweep()).isZero();
		this.clock.advance(Duration.ofDays(3));
		assertThat(this.links.sweep()).isEqualTo(1);
		assertThat(this.jdbc.queryForList("select student_id from tutoring_learners where owner_user_id = ?", UUID.class, guardian.userId())).containsExactlyInAnyOrder(restricted, active);
		// the added child of another adult is never touched
		assertThat(rows(other.userId())).isEqualTo(1);
		// a learner that never had a link at all goes after the same grace, counted from its own age
		this.clock.reset();
		UUID orphan = Ids.newId();
		UUID stranger = linkedChild(other, "Stranger");
		this.jdbc.update("insert into tutoring_learners (id, owner_user_id, kind, student_id) values (?, ?, 'LINKED', ?)", orphan, guardian.userId(), stranger);
		assertThat(this.links.sweep()).isZero();
		this.clock.advance(Duration.ofDays(31));
		assertThat(this.links.sweep()).isEqualTo(1);
	}

}
