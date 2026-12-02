package com.nemaz.school.people;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.people.application.StudentNumberFormat;
import com.nemaz.school.people.application.StudentNumberFormat.ResetPolicy;
import com.nemaz.school.support.IdCardsSwitch;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.SchoolApiTestSupport;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Student numbers (M35, D21): off until the school has the feature and a format, allocated inside the admission transaction under
 * a locked counter (never twice, never reused), a manual number still allowed, the bulk numbering of existing students (dry run,
 * confirmed run, stable order, idempotent) and who may do all of it.
 */
@IntegrationTest
class StudentNumberApiTest extends SchoolApiTestSupport {

	@Autowired
	PlatformConfigurationService configuration;

	private UUID schoolId;

	private Persona admin;

	@BeforeEach
	void school() {
		this.schoolId = this.personas.newSchool("Numbers school");
		this.admin = this.personas.schoolAdmin(this.schoolId, "numbers-admin");
	}

	private void featureOn() {
		IdCardsSwitch.on(this.jdbc, this.configuration, this.personas, this.schoolId);
	}

	private String formats() {
		return school(this.schoolId) + "/student-number-formats";
	}

	private JsonNode format(Map<String, Object> body) throws Exception {
		return post(formats(), this.admin, body, 201);
	}

	private JsonNode admit(String given, String admissionOn) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("givenName", given);
		body.put("familyName", "Pupil");
		if (admissionOn != null) {
			body.put("admissionOn", admissionOn);
		}
		return post(school(this.schoolId) + "/students", this.admin, body, 201);
	}

	private static String number(JsonNode student) {
		return student.has("studentNumber") && !student.get("studentNumber").isNull() ? student.get("studentNumber").asString() : null;
	}

	private static StudentNumberFormat aas() {
		return new StudentNumberFormat(null, null, null, "AAS", true, 5, true, ResetPolicy.NEVER, true);
	}

	@Test
	void numberingShipsOffAndAnAdmissionWithoutAFormatHasNoNumber() throws Exception {
		// the feature is off: the endpoints say so (after the permission check) and an admission gets no number
		assertThat(errorCode(call(HttpMethod.GET, formats(), this.admin, null, 403))).contains("idcard.feature_disabled");
		assertThat(number(admit("Plain", "2026-09-01"))).isNull();
		// the feature on but no format yet: still nothing, and a number typed by hand is kept
		featureOn();
		assertThat(number(admit("Still plain", "2026-09-01"))).isNull();
		JsonNode manual = post(school(this.schoolId) + "/students", this.admin, Map.of("givenName", "Hand", "studentNumber", "H-1"), 201);
		assertThat(number(manual)).isEqualTo("H-1");
	}

	@Test
	void aFormatNumbersEachAdmissionInSequenceWithACheckDigitAndKeepsManualNumbers() throws Exception {
		featureOn();
		JsonNode created = format(Map.of("prefix", "aas", "seqWidth", 5));
		assertThat(created.get("prefix").asString()).isEqualTo("AAS");
		assertThat(created.get("active").asBoolean()).isTrue();
		assertThat(created.get("checkDigit").asBoolean()).isTrue();
		assertThat(created.get("nextNumber").asString()).matches("^AAS/\\d{2}/00001-\\d$");
		StudentNumberFormat f = aas();
		assertThat(number(admit("Abel", "2026-09-01"))).isEqualTo(f.render(2026, 1));
		assertThat(number(admit("Bethlehem", "2026-09-02"))).isEqualTo(f.render(2026, 2));
		// a number typed by hand is kept, and does not move the counter
		assertThat(number(post(school(this.schoolId) + "/students", this.admin, Map.of("givenName", "Hand", "studentNumber", "H-1"), 201))).isEqualTo("H-1");
		// ... but a typed number that is the next one in the sequence is skipped by the allocator: the unique index is never hit
		post(school(this.schoolId) + "/students", this.admin, Map.of("givenName", "Typed", "admissionOn", "2026-09-03", "studentNumber", f.render(2026, 3)), 201);
		assertThat(number(admit("Chala", "2026-09-03"))).isEqualTo(f.render(2026, 4));
		assertThat(number(admit("Dawit", "2026-09-04"))).isEqualTo(f.render(2026, 5));
		assertThat(this.jdbc.queryForObject("select next_value from student_number_counters where school_id = ? and scope_key = 'SCHOOL:ALL'", Long.class,
				this.schoolId)).isEqualTo(6L);
		// every number has a valid check digit
		for (String n : this.jdbc.queryForList("select student_number from school_students where school_id = ? and student_number like 'AAS/%'", String.class,
				this.schoolId)) {
			assertThat(f.checkDigitValid(n)).as(n).isTrue();
		}
		// the audit rows carry ids and counts, never a number
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action = 'student_number.format.create'", Integer.class,
				this.schoolId)).isEqualTo(1);
	}

	@Test
	void aNumberIsNeverReusedNotEvenAfterAWithdrawalAndANewFormatContinuesTheSequence() throws Exception {
		featureOn();
		format(Map.of("prefix", "AAS", "seqWidth", 4, "checkDigit", false));
		StudentNumberFormat f = new StudentNumberFormat(null, null, null, "AAS", true, 4, false, ResetPolicy.NEVER, true);
		JsonNode first = admit("First", "2026-09-01");
		assertThat(number(first)).isEqualTo(f.render(2026, 1));
		post(school(this.schoolId) + "/students/" + uuid(first, "id") + "/withdraw", this.admin, null, 200);
		assertThat(number(admit("Second", "2026-09-01"))).isEqualTo(f.render(2026, 2));
		// the withdrawn student keeps theirs
		assertThat(this.jdbc.queryForObject("select student_number from school_students where student_id = ?", String.class, uuid(first, "id")))
			.isEqualTo(f.render(2026, 1));
		// a new format replaces the active one (the old stays as history) and the sequence goes on under the new prefix
		JsonNode replaced = format(Map.of("prefix", "NEW", "seqWidth", 4, "checkDigit", false));
		assertThat(this.jdbc.queryForObject("select count(*) from student_number_formats where school_id = ? and is_active", Integer.class, this.schoolId))
			.isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from student_number_formats where school_id = ?", Integer.class, this.schoolId)).isEqualTo(2);
		assertThat(number(admit("Third", "2026-09-01"))).isEqualTo("NEW/26/0003");
		// taking the format out of use stops numbering; deactivating it twice is refused
		post(formats() + "/" + uuid(replaced, "id") + "/deactivate", this.admin, null, 200);
		assertThat(number(admit("Fourth", "2026-09-01"))).isNull();
		assertThat(errorCode(call(HttpMethod.POST, formats() + "/" + uuid(replaced, "id") + "/deactivate", this.admin, null, 409)))
			.contains("student_number.format_inactive");
		assertThat(call(HttpMethod.POST, formats() + "/" + Ids.newId() + "/deactivate", this.admin, null, 404)).isNotNull();
	}

	@Test
	void aYearlyFormatRestartsEachAdmissionYearAndACampusHasItsOwnSequence() throws Exception {
		featureOn();
		format(Map.of("prefix", "Y", "seqWidth", 3, "checkDigit", false, "resetPolicy", "YEARLY"));
		assertThat(number(admit("A", "2026-09-01"))).isEqualTo("Y/26/001");
		assertThat(number(admit("B", "2026-09-02"))).isEqualTo("Y/26/002");
		assertThat(number(admit("C", "2027-09-01"))).isEqualTo("Y/27/001");
		assertThat(number(admit("D", "2026-09-05"))).isEqualTo("Y/26/003");
		// a campus with its own format; the others keep the school's
		UUID campus = Ids.newId();
		this.jdbc.update("insert into campuses (id, school_id, name, code) values (?, ?, 'North', 'N')", campus, this.schoolId);
		format(Map.of("prefix", "N", "seqWidth", 3, "checkDigit", false, "includeYear", false, "campusId", campus));
		JsonNode north = post(school(this.schoolId) + "/students", this.admin, Map.of("givenName", "North", "campusId", campus, "admissionOn", "2026-09-01"), 201);
		assertThat(number(north)).isEqualTo("N/001");
		assertThat(number(admit("E", "2026-09-06"))).isEqualTo("Y/26/004");
		// the campus sequence is its own
		assertThat(number(post(school(this.schoolId) + "/students", this.admin, Map.of("givenName", "North2", "campusId", campus), 201))).isEqualTo("N/002");
	}

	@Test
	void aYearlyFormatNeedsTheYearAndAFormatIsValidated() throws Exception {
		featureOn();
		assertThat(errorCode(call(HttpMethod.POST, formats(), this.admin, Map.of("resetPolicy", "YEARLY", "includeYear", false), 400)))
			.contains("student_number.yearly_needs_year");
		call(HttpMethod.POST, formats(), this.admin, Map.of("prefix", "BAD PREFIX!"), 400);
		call(HttpMethod.POST, formats(), this.admin, Map.of("seqWidth", 2), 400);
		call(HttpMethod.POST, formats(), this.admin, Map.of("seqWidth", 10), 400);
		call(HttpMethod.POST, formats(), this.admin, Map.of("campusId", Ids.newId()), 404);
		JsonNode preview = call(HttpMethod.POST, formats() + "/preview?year=2031", this.admin, Map.of("prefix", "pv", "seqWidth", 4), 200);
		assertThat(preview.get("year").asInt()).isEqualTo(2031);
		assertThat(preview.get("examples")).hasSize(3);
		assertThat(preview.get("examples").get(0).asString()).startsWith("PV/31/0001-");
		// a preview saves nothing
		assertThat(this.jdbc.queryForObject("select count(*) from student_number_formats where school_id = ?", Integer.class, this.schoolId)).isZero();
	}

	@Test
	void concurrentAdmissionsNeverProduceADuplicateOrAGap() throws Exception {
		featureOn();
		format(Map.of("prefix", "C", "seqWidth", 4, "checkDigit", false));
		ExecutorService pool = Executors.newFixedThreadPool(8);
		try {
			List<Callable<String>> jobs = new ArrayList<>();
			for (int i = 0; i < 40; i++) {
				String name = "Kid" + i;
				jobs.add(() -> number(admit(name, "2026-09-01")));
			}
			Set<String> numbers = new HashSet<>();
			for (Future<String> future : pool.invokeAll(jobs)) {
				assertThat(numbers.add(future.get())).as("a number given twice").isTrue();
			}
			assertThat(numbers).hasSize(40);
			StudentNumberFormat f = new StudentNumberFormat(null, null, null, "C", true, 4, false, ResetPolicy.NEVER, true);
			for (int seq = 1; seq <= 40; seq++) {
				assertThat(numbers).contains(f.render(2026, seq));
			}
			assertThat(this.jdbc.queryForObject("select count(distinct student_number) from school_students where school_id = ?", Integer.class, this.schoolId))
				.isEqualTo(40);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void bulkNumberingListsTheOrderFirstThenNumbersInAStableOrderAndRunsOnce() throws Exception {
		featureOn();
		// four students admitted before there was a format (so without a number), one with a hand-typed number
		JsonNode zed = admit("Zed", "2026-01-02");
		JsonNode yan = admit("Yan", "2026-01-01");
		JsonNode abe = admit("Abe", "2026-01-01");
		JsonNode late = admit("Late", "2026-03-01");
		post(school(this.schoolId) + "/students", this.admin, Map.of("givenName", "Typed", "admissionOn", "2026-01-01", "studentNumber", "OLD-1"), 201);
		format(Map.of("prefix", "B", "seqWidth", 3, "checkDigit", false));
		String generation = school(this.schoolId) + "/student-numbers/generation";

		// the dry run (the default) lists the order: admission date, then the name key; nothing changes
		JsonNode dry = post(generation, this.admin, null, 200);
		assertThat(dry.get("dryRun").asBoolean()).isTrue();
		assertThat(dry.get("total").asInt()).isEqualTo(4);
		assertThat(dry.get("batch").asInt()).isEqualTo(4);
		List<String> order = new ArrayList<>();
		dry.get("order").forEach((item) -> order.add(item.get("studentId").asString()));
		assertThat(order).containsExactly(uuid(abe, "id").toString(), uuid(yan, "id").toString(), uuid(zed, "id").toString(), uuid(late, "id").toString());
		assertThat(dry.get("first").asString()).isEqualTo("B/26/001");
		assertThat(dry.get("last").asString()).isEqualTo("B/26/004");
		assertThat(dry.get("order").get(0).get("number").asString()).isEqualTo("B/26/001");
		assertThat(this.jdbc.queryForObject("select count(*) from school_students where school_id = ? and student_number like 'B/%'", Integer.class, this.schoolId)).isZero();
		assertThat(this.jdbc.queryForList("select 1 from student_number_counters where school_id = ?", this.schoolId)).isEmpty();

		// a run needs the count the dry run showed
		call(HttpMethod.POST, generation, this.admin, Map.of("dryRun", false), 400);
		assertThat(errorCode(call(HttpMethod.POST, generation, this.admin, Map.of("dryRun", false, "expectedCount", 3), 409)))
			.contains("student_number.generation_changed");
		JsonNode run = post(generation, this.admin, Map.of("dryRun", false, "expectedCount", 4), 200);
		assertThat(run.get("dryRun").asBoolean()).isFalse();
		assertThat(run.get("batch").asInt()).isEqualTo(4);
		assertThat(this.jdbc.queryForObject("select student_number from school_students where student_id = ?", String.class, uuid(abe, "id"))).isEqualTo("B/26/001");
		assertThat(this.jdbc.queryForObject("select student_number from school_students where student_id = ?", String.class, uuid(yan, "id"))).isEqualTo("B/26/002");
		assertThat(this.jdbc.queryForObject("select student_number from school_students where student_id = ?", String.class, uuid(zed, "id"))).isEqualTo("B/26/003");
		assertThat(this.jdbc.queryForObject("select student_number from school_students where student_id = ?", String.class, uuid(late, "id"))).isEqualTo("B/26/004");
		// the typed number was left alone, and the run is audited with counts only
		assertThat(this.jdbc.queryForObject("select count(*) from school_students where school_id = ? and student_number = 'OLD-1'", Integer.class, this.schoolId)).isEqualTo(1);
		String audit = this.jdbc.queryForObject("select cast(metadata as text) from audit_logs where school_id = ? and action = 'student_number.generate'", String.class,
				this.schoolId);
		assertThat(audit).contains("\"numbered\"").doesNotContain("B/26");

		// a rerun finds nobody left: idempotent; the next admission continues the sequence
		JsonNode again = post(generation, this.admin, Map.of("dryRun", false, "expectedCount", 0), 200);
		assertThat(again.get("batch").asInt()).isZero();
		assertThat(again.path("first").isMissingNode() || again.get("first").isNull()).isTrue();
		assertThat(number(admit("After", "2026-04-01"))).isEqualTo("B/26/005");
	}

	@Test
	void onlyTheSchoolsManagersMayManageNumbers() throws Exception {
		featureOn();
		UUID teacherId = this.personas.newTeacher(this.schoolId, "numbers-teacher");
		Persona teacher = this.personas.personaFor("numbers-teacher", teacherId);
		UUID otherSchool = this.personas.newSchool("Numbers other school");
		Persona otherAdmin = this.personas.schoolAdmin(otherSchool, "numbers-other-admin");
		String generation = school(this.schoolId) + "/student-numbers/generation";
		for (Persona denied : List.of(teacher)) {
			call(HttpMethod.GET, formats(), denied, null, 403);
			call(HttpMethod.POST, formats(), denied, Map.of("prefix", "X"), 403);
			call(HttpMethod.POST, generation, denied, Map.of(), 403);
		}
		call(HttpMethod.GET, formats(), otherAdmin, null, 404);
		call(HttpMethod.POST, generation, otherAdmin, Map.of(), 404);
		call(HttpMethod.GET, formats(), null, null, 401);
		// another school's admin cannot deactivate this school's format
		JsonNode created = format(Map.of("prefix", "P"));
		call(HttpMethod.POST, formats() + "/" + uuid(created, "id") + "/deactivate", otherAdmin, null, 404);
		assertThat(this.jdbc.queryForObject("select is_active from student_number_formats where id = ?", Boolean.class, uuid(created, "id"))).isTrue();
	}

}
