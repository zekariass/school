package com.nemaz.school.fees;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fee desk's student picker: bursars and finance managers, who may not list the school's students, find a student by name
 * or number and learn nothing else about the child; a campus grant sees its campus only; everybody else is refused.
 */
@IntegrationTest
class FeeStudentSearchTest extends FeesTestSupport {

	@Autowired
	ControllableRateLimitStore store;

	@AfterEach
	void redisBack() {
		this.store.restore();
	}

	private Persona bursar(Fx f, String label) {
		return this.personas.withRole(label, "SCHOOL_BURSAR", AccessScope.school(f.schoolId()));
	}

	/** A student whose folded name key is set, as it is for every student made through the API (so punctuation searches are real). */
	private UUID named(Fx f, String name) {
		UUID id = student(f, name);
		this.jdbc.update("update student_profiles set name_fold = ? where user_id = ?", com.nemaz.school.common.text.PersonNames.fold(name), id);
		return id;
	}

	private static String url(Fx f, String query) {
		return f.api() + "/student-search" + query;
	}

	private static List<String> names(JsonNode page) {
		List<String> names = new ArrayList<>();
		page.get("items").forEach((i) -> names.add(i.get("displayName").asString()));
		return names;
	}

	@Test
	void aBursarAndAFinanceManagerFindStudentsByNameOrNumberAndLearnNothingElse() throws Exception {
		Fx f = fees("fss-find");
		UUID abel = named(f, "Abel Kebede");
		UUID bethlehem = named(f, "Bethlehem Tadesse");
		// everything else about the children that the picker must never show
		this.jdbc.update("update users set date_of_birth = '2012-03-04', gender = 'F', username = 'secretname7', phone_e164 = '+15550001234', "
				+ "email = 'child@example.org', family_name = 'Tadesse', given_name = 'Bethlehem' where id = ?", bethlehem);
		this.jdbc.update("update school_students set student_number = 'STU-90210' where school_id = ? and student_id = ?", f.schoolId(), bethlehem);
		UUID guardian = guardian(bethlehem, "fss-find-guardian").userId();
		this.jdbc.update("update users set display_name = 'Guardian Gebre' where id = ?", guardian);
		Persona bursar = bursar(f, "fss-find-bursar");
		Fx other = fees("fss-find-other");
		named(other, "Abel Foreign");

		for (Persona reader : List.of(bursar, f.manager(), f.admin())) {
			assertThat(names(get(url(f, "?q=abel"), reader))).as(reader.toString()).containsExactly("Abel Kebede");
		}
		assertThat(names(get(url(f, ""), bursar))).containsExactly("Abel Kebede", "Bethlehem Tadesse");
		assertThat(names(get(url(f, "?q=STU-902"), bursar))).containsExactly("Bethlehem Tadesse");
		assertThat(names(get(url(f, "?q=nobody-by-this-name"), bursar))).isEmpty();
		assertThat(names(get(url(f, "?q=%25"), bursar))).as("a wildcard is text, not a pattern").isEmpty();
		// text that folds to nothing (punctuation) must not turn into "match every name key"
		for (String punctuation : List.of("_", "%23", "%28%29", "%25%25")) {
			assertThat(names(get(url(f, "?q=" + punctuation), bursar))).as(punctuation).isEmpty();
		}

		JsonNode page = get(url(f, "?q=beth"), bursar);
		JsonNode item = page.get("items").get(0);
		assertThat(UUID.fromString(item.get("id").asString())).isEqualTo(bethlehem);
		assertThat(item.get("classLabel").asString()).startsWith("Fee class");
		// the answer carries these fields and no others, and none of the child's private data
		Set<String> fields = new TreeSet<>();
		item.propertyNames().forEach(fields::add);
		assertThat(fields).isSubsetOf("id", "displayName", "classLabel", "campusLabel");
		String raw = get(url(f, ""), bursar).toString();
		assertThat(raw).doesNotContain("2012").doesNotContain("secretname7").doesNotContain("+1555").doesNotContain("child@example.org")
			.doesNotContain("STU-90210").doesNotContain("Guardian Gebre").doesNotContain("Foreign").doesNotContain("dateOfBirth")
			.doesNotContain("gender").doesNotContain("username").doesNotContain("studentNumber").doesNotContain(guardian.toString());
		assertThat(abel).isNotNull();
	}

	@Test
	void theListIsPagedByKeysetAndFormerStudentsOnlyOnRequest() throws Exception {
		Fx f = fees("fss-page");
		Persona bursar = bursar(f, "fss-page-bursar");
		for (String name : List.of("Almaz", "Berhane", "Chaltu", "Dawit")) {
			named(f, name);
		}
		UUID gone = named(f, "Eden Left");
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = current_date where school_id = ? and student_id = ?",
				f.schoolId(), gone);
		JsonNode first = get(url(f, "?limit=3"), bursar);
		assertThat(names(first)).containsExactly("Almaz", "Berhane", "Chaltu");
		String cursor = first.get("nextCursor").asString();
		JsonNode second = get(url(f, "?limit=3&cursor=" + cursor), bursar);
		assertThat(names(second)).containsExactly("Dawit");
		assertThat(second.get("nextCursor") == null || second.get("nextCursor").isNull()).isTrue();
		assertThat(names(get(url(f, "?includeFormer=true"), bursar))).containsExactly("Almaz", "Berhane", "Chaltu", "Dawit", "Eden Left");
		assertThat(codeOf(HttpMethod.GET, url(f, "?cursor=not-a-cursor"), bursar, null, 400)).isEqualTo("invalid_cursor");
		assertThat(codeOf(HttpMethod.GET, url(f, "?q=" + "x".repeat(101)), bursar, null, 400)).isEqualTo("fee.student_search_invalid");
	}

	@Test
	void aCampusGrantSeesOnlyItsCampusAndNothingWithoutOne() throws Exception {
		Fx f = fees("fss-campus");
		UUID north = named(f, "Nardos North");
		UUID south = named(f, "Samuel South");
		named(f, "Nobody Campus");
		UUID northCampus = Ids.newId();
		UUID southCampus = Ids.newId();
		this.jdbc.update("insert into campuses (id, school_id, name) values (?, ?, 'North'), (?, ?, 'South')", northCampus, f.schoolId(),
				southCampus, f.schoolId());
		this.jdbc.update("update school_students set campus_id = ? where school_id = ? and student_id = ?", northCampus, f.schoolId(), north);
		this.jdbc.update("update school_students set campus_id = ? where school_id = ? and student_id = ?", southCampus, f.schoolId(), south);
		Persona northBursar = this.personas.withRole("fss-campus-north", "SCHOOL_BURSAR", AccessScope.campus(f.schoolId(), northCampus));
		JsonNode page = get(url(f, ""), northBursar);
		assertThat(names(page)).containsExactly("Nardos North");
		assertThat(page.get("items").get(0).get("campusLabel").asString()).isEqualTo("North");
		// a campus grant of another school covers nothing here
		Fx other = fees("fss-campus-other");
		UUID foreignCampus = Ids.newId();
		this.jdbc.update("insert into campuses (id, school_id, name) values (?, ?, 'North')", foreignCampus, other.schoolId());
		Persona foreign = this.personas.withRole("fss-campus-foreign", "SCHOOL_BURSAR", AccessScope.campus(other.schoolId(), foreignCampus));
		assertThat(statusOf(HttpMethod.GET, url(f, ""), foreign, null)).isEqualTo(404);
		// the fee report permission at a campus is no reason to search students
		Persona campusAdmin = this.personas.withRole("fss-campus-admin", "CAMPUS_ADMIN", AccessScope.campus(f.schoolId(), northCampus));
		assertThat(statusOf(HttpMethod.GET, url(f, ""), campusAdmin, null)).isEqualTo(403);
	}

	@Test
	void everybodyElseIsRefusedAndTheFeatureMustBeOn() throws Exception {
		Fx f = fees("fss-deny");
		UUID studentId = named(f, "Abel");
		Persona student = this.personas.personaFor("fss-deny-student", studentId);
		Persona teacher = this.personas.personaFor("fss-deny-teacher", this.personas.newTeacher(f.schoolId(), "fss-deny-teacher"));
		Persona guardian = guardian(studentId, "fss-deny-guardian");
		Fx other = fees("fss-deny-other");
		assertThat(statusOf(HttpMethod.GET, url(f, ""), student, null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, url(f, ""), teacher, null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, url(f, ""), guardian, null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, url(f, ""), other.admin(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, url(f, ""), null, null)).isEqualTo(401);
		setFeature(f.schoolId(), false);
		assertThat(codeOf(HttpMethod.GET, url(f, ""), f.manager(), null, 403)).isEqualTo("fee.feature_disabled");
	}

	@Test
	void searchesAreRateLimitedPerPersonAndFailClosed() throws Exception {
		Fx f = fees("fss-rate");
		named(f, "Abel");
		Persona bursar = bursar(f, "fss-rate-bursar");
		Persona second = bursar(f, "fss-rate-second");
		for (int i = 0; i < 120; i++) {
			assertThat(statusOf(HttpMethod.GET, url(f, "?limit=1"), bursar, null)).isEqualTo(200);
		}
		assertThat(codeOf(HttpMethod.GET, url(f, "?limit=1"), bursar, null, 429)).isEqualTo("fee.rate_limited");
		assertThat(statusOf(HttpMethod.GET, url(f, "?limit=1"), second, null)).as("another person has their own count").isEqualTo(200);
		this.store.set(State.DOWN);
		assertThat(codeOf(HttpMethod.GET, url(f, "?limit=1"), second, null, 503)).isEqualTo("rate_limit.unavailable");
	}

}
