package com.nemaz.school.fees;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Fees ship switched off; the set-up (items, structures, plans) and who may do it. */
@IntegrationTest
class FeeSetupTest extends FeesTestSupport {

	@Test
	void feesAreOffUntilTheFeatureIsGivenAndEntitled() throws Exception {
		UUID school = this.personas.newSchool("fees-off");
		Persona admin = this.personas.schoolAdmin(school, "fees-off-admin");
		String api = "/api/v1/schools/" + school + "/fees";
		// the flag defaults to off, and the free plan does not entitle it
		assertThat(codeOf(HttpMethod.GET, api + "/items", admin, null, 403)).isEqualTo("fee.feature_disabled");
		assertThat(codeOf(HttpMethod.POST, api + "/items", admin, Map.of("name", "x", "category", "TUITION", "amountMinor", 100), 403))
			.isEqualTo("fee.feature_disabled");
		// an override alone does not help a plan that does not entitle the feature
		setFeature(school, true);
		assertThat(codeOf(HttpMethod.GET, api + "/items", admin, null, 403)).isEqualTo("fee.feature_disabled");
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_PREMIUM'", school);
		this.caches().clear();
		assertThat(get(api + "/items", admin).get("items")).isEmpty();
		// and switching it off again hides it at once
		setFeature(school, false);
		assertThat(codeOf(HttpMethod.GET, api + "/items", admin, null, 403)).isEqualTo("fee.feature_disabled");
	}

	@Test
	void theFlagAndTheSettingsAreSeededRestrictively() {
		assertThat(this.jdbc.queryForObject("select default_enabled from feature_definitions where key = 'fees'", Boolean.class)).isFalse();
		assertThat(this.jdbc.queryForObject("select default_value::text from setting_definitions where key = 'fees.second_approval'", String.class))
			.isEqualTo("true");
		assertThat(this.jdbc.queryForObject("select default_value::text from setting_definitions where key = 'fees.single_person_mode'", String.class))
			.isEqualTo("false");
		assertThat(this.jdbc.queryForObject("select enabled from plan_entitlements pe join subscription_plans p on p.id = pe.plan_id "
				+ "where p.code = 'SCHOOL_FREE' and pe.feature_key = 'fees'", Boolean.class)).isFalse();
		assertThat(this.jdbc.queryForObject("select enabled from plan_entitlements pe join subscription_plans p on p.id = pe.plan_id "
				+ "where p.code = 'SCHOOL_PREMIUM' and pe.feature_key = 'fees'", Boolean.class)).isTrue();
	}

	@Test
	void onlyFeeStaffReadAndOnlyManagersWriteAndOtherSchoolsSeeNothing() throws Exception {
		Fx f = fees("fees-access");
		UUID bursarId = this.personas.newStaff(f.schoolId(), "fees-access-bursar", "SUPPORT_STAFF");
		this.personas.grant(bursarId, "SCHOOL_BURSAR", com.nemaz.school.common.security.AccessScope.school(f.schoolId()));
		Persona bursar = this.personas.personaFor("fees-access-bursar", bursarId);
		UUID teacher = this.personas.newTeacher(f.schoolId(), "fees-access-teacher");
		Persona teacherP = this.personas.personaFor("fees-access-teacher", teacher);
		UUID studentId = student(f, "Abel");
		Persona student = this.personas.personaFor("abel", studentId);
		Fx other = fees("fees-access-other");
		JsonNode item = call(HttpMethod.POST, f.api() + "/items", f.manager(), Map.of("name", "Tuition", "category", "TUITION", "amountMinor", 100_000), 201);
		UUID itemId = id(item);
		// reading: managers, administrators and the bursar (read) may; a teacher and a student are members who may not (403)
		for (Persona reader : List.of(f.manager(), f.admin(), bursar)) {
			assertThat(get(f.api() + "/items/" + itemId, reader).get("name").asString()).isEqualTo("Tuition");
		}
		for (Persona denied : List.of(teacherP, student)) {
			assertThat(statusOf(HttpMethod.GET, f.api() + "/items", denied, null)).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, f.api() + "/invoices", denied, null)).isEqualTo(403);
			assertThat(statusOf(HttpMethod.GET, f.api() + "/students/" + studentId + "/statement", denied, null)).isEqualTo(403);
		}
		// writing: the bursar reads and records, but cannot manage the set-up
		assertThat(statusOf(HttpMethod.POST, f.api() + "/items", bursar, Map.of("name", "x", "category", "TUITION", "amountMinor", 1))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.PATCH, f.api() + "/items/" + itemId, bursar, Map.of("amountMinor", 1))).isEqualTo(403);
		// another school's administrator cannot even tell that the school or the item exists
		assertThat(statusOf(HttpMethod.GET, f.api() + "/items", other.admin(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, f.api() + "/items/" + itemId, other.admin(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, f.api() + "/items", other.admin(), Map.of("name", "x", "category", "TUITION", "amountMinor", 1))).isEqualTo(404);
		// the same id read through the other school's own endpoint is not found either
		assertThat(codeOf(HttpMethod.GET, other.api() + "/items/" + itemId, other.admin(), null, 404)).isEqualTo("fee.item_not_found");
		assertThat(statusOf(HttpMethod.GET, f.api() + "/items", null, null)).isEqualTo(401);
	}

	@Test
	void anItemChecksItsInputAndTakesTheCurrencyOfTheSchoolsCountry() throws Exception {
		Fx f = fees("fees-items");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/items", f.manager(), Map.of("name", " ", "category", "TUITION", "amountMinor", 100), 400))
			.isEqualTo("validation_failed");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/items", f.manager(), Map.of("name", "x", "category", "TUITION", "amountMinor", 0), 400))
			.isEqualTo("fee.amount_invalid");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/items", f.manager(), Map.of("name", "x", "category", "TUITION", "amountMinor", -5), 400))
			.isEqualTo("fee.amount_invalid");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/items", f.manager(),
				Map.of("name", "x", "category", "TUITION", "amountMinor", 1_000_000_000_001L), 400)).isEqualTo("fee.amount_invalid");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/items", f.manager(),
				Map.of("name", "x", "category", "TUITION", "amountMinor", 100, "academicYearId", UUID.randomUUID()), 400))
			.isEqualTo("fee.year_invalid");
		assertThat(statusOf(HttpMethod.POST, f.api() + "/items", f.manager(), Map.of("name", "x", "category", "BOGUS", "amountMinor", 100))).isEqualTo(400);
		JsonNode created = call(HttpMethod.POST, f.api() + "/items", f.manager(),
				Map.of("name", "Tuition", "category", "TUITION", "amountMinor", 123_456, "academicYearId", f.yearId()), 201);
		String expected = this.jdbc.queryForObject("select c.default_currency_code from countries c join schools s on s.country_code = c.code where s.id = ?",
				String.class, f.schoolId());
		assertThat(created.get("currencyCode").asString()).isEqualTo(expected.trim());
		// a school of another country is charged in its own currency
		UUID ke = this.personas.newSchoolIn("KE", "fees-ke");
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_PREMIUM'", ke);
		setFeature(ke, true);
		Persona keAdmin = this.personas.schoolAdmin(ke, "fees-ke-admin");
		JsonNode keItem = call(HttpMethod.POST, "/api/v1/schools/" + ke + "/fees/items", keAdmin,
				Map.of("name", "Fees", "category", "TUITION", "amountMinor", 5_000), 201);
		assertThat(keItem.get("currencyCode").asString())
			.isEqualTo(this.jdbc.queryForObject("select default_currency_code from countries where code = 'KE'", String.class).trim());
		assertThat(keItem.get("currencyCode").asString()).isNotEqualTo(created.get("currencyCode").asString());
		// changing the price keeps the item; retiring it hides it from the active list
		UUID itemId = id(created);
		call(HttpMethod.PATCH, f.api() + "/items/" + itemId, f.manager(), Map.of("amountMinor", 200_000), 200);
		assertThat(get(f.api() + "/items/" + itemId, f.admin()).get("amountMinor").asLong()).isEqualTo(200_000L);
		call(HttpMethod.PATCH, f.api() + "/items/" + itemId, f.manager(), Map.of("active", false), 200);
		assertThat(get(f.api() + "/items?active=true", f.admin()).get("items")).isEmpty();
		assertThat(get(f.api() + "/items?active=false", f.admin()).get("items")).hasSize(1);
	}

	@Test
	void aStructureIsBuiltAsADraftActivatedAndItsItemsAreCheckedAgainstTheSchool() throws Exception {
		Fx f = fees("fees-structure");
		UUID tuition = item(f, "Tuition", "TUITION", 100_000);
		UUID transport = item(f, "Transport", "TRANSPORT", 20_000);
		Fx other = fees("fees-structure-other");
		UUID foreign = item(other, "Foreign", "TUITION", 1);
		// an item of another school is not found, a duplicate is refused
		assertThat(codeOf(HttpMethod.POST, f.api() + "/structures", f.manager(), Map.of("name", "S", "academicYearId", f.yearId(),
				"items", List.of(line(foreign, "MONTHLY", false))), 404)).isEqualTo("fee.item_not_found");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/structures", f.manager(), Map.of("name", "S", "academicYearId", f.yearId(),
				"items", List.of(line(tuition, "MONTHLY", false), line(tuition, "YEARLY", false))), 400)).isEqualTo("fee.items_duplicate");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/structures", f.manager(), Map.of("name", "S", "academicYearId", other.yearId()), 400))
			.isEqualTo("fee.year_invalid");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/structures", f.manager(),
				Map.of("name", "S", "academicYearId", f.yearId(), "gradeLevelId", other.gradeId()), 400)).isEqualTo("fee.grade_invalid");
		JsonNode created = call(HttpMethod.POST, f.api() + "/structures", f.manager(), Map.of("name", "Grade 5", "academicYearId", f.yearId(),
				"gradeLevelId", f.gradeId(), "items", List.of(line(tuition, "MONTHLY", false), line(transport, "MONTHLY", true))), 201);
		UUID structure = id(created);
		assertThat(created.get("status").asString()).isEqualTo("DRAFT");
		assertThat(created.get("items")).hasSize(2);
		// a draft cannot be assigned or scheduled; an empty one cannot be activated
		UUID student = student(f, "Abel");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/assignments", f.manager(), Map.of("studentId", student, "feeStructureId", structure), 409))
			.isEqualTo("fee.structure_not_active");
		UUID empty = id(call(HttpMethod.POST, f.api() + "/structures", f.manager(), Map.of("name", "Empty", "academicYearId", f.yearId()), 201));
		assertThat(codeOf(HttpMethod.POST, f.api() + "/structures/" + empty + "/activate", f.manager(), null, 409)).isEqualTo("fee.structure_empty");
		// items can be replaced while DRAFT, not after the activation
		call(HttpMethod.PATCH, f.api() + "/structures/" + structure, f.manager(), Map.of("items", List.of(line(tuition, "MONTHLY", false))), 200);
		assertThat(get(f.api() + "/structures/" + structure, f.admin()).get("items")).hasSize(1);
		call(HttpMethod.POST, f.api() + "/structures/" + structure + "/activate", f.manager(), null, 200);
		assertThat(codeOf(HttpMethod.PATCH, f.api() + "/structures/" + structure, f.manager(),
				Map.of("items", List.of(line(tuition, "YEARLY", false))), 409)).isEqualTo("fee.structure_not_draft");
		call(HttpMethod.PATCH, f.api() + "/structures/" + structure, f.manager(), Map.of("name", "Grade 5 (2026)"), 200);
		// an ACTIVE structure is assigned; a retired item cannot be put into a new structure
		assign(f, student, structure);
		call(HttpMethod.PATCH, f.api() + "/items/" + transport, f.manager(), Map.of("active", false), 200);
		assertThat(codeOf(HttpMethod.POST, f.api() + "/structures", f.manager(), Map.of("name", "S2", "academicYearId", f.yearId(),
				"items", List.of(line(transport, "MONTHLY", true))), 409)).isEqualTo("fee.item_inactive");
		// archiving works when no live schedule uses the structure
		call(HttpMethod.POST, f.api() + "/structures/" + structure + "/archive", f.manager(), null, 200);
		assertThat(get(f.api() + "/structures/" + structure, f.admin()).get("status").asString()).isEqualTo("ARCHIVED");
		assertThat(get(f.api() + "/structures?status=ARCHIVED", f.admin()).get("items")).hasSize(1);
	}

	@Test
	void aPaymentPlanMustAddUpToOneHundredPercent() throws Exception {
		Fx f = fees("fees-plan");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/payment-plans", f.manager(), Map.of("name", "Bad", "installments",
				List.of(Map.of("shareBps", 5_000, "dueOffsetDays", 0), Map.of("shareBps", 4_000, "dueOffsetDays", 30))), 400))
			.isEqualTo("fee.plan_invalid");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/payment-plans", f.manager(), Map.of("name", "Back", "installments",
				List.of(Map.of("shareBps", 5_000, "dueOffsetDays", 30), Map.of("shareBps", 5_000, "dueOffsetDays", 0))), 400))
			.isEqualTo("fee.plan_invalid");
		JsonNode plan = call(HttpMethod.POST, f.api() + "/payment-plans", f.manager(), Map.of("name", "Half and half", "installments",
				List.of(Map.of("shareBps", 5_000, "dueOffsetDays", 0), Map.of("shareBps", 5_000, "dueOffsetDays", 45))), 201);
		assertThat(plan.get("installments")).hasSize(2);
		UUID id = id(plan);
		call(HttpMethod.PATCH, f.api() + "/payment-plans/" + id, f.manager(), Map.of("active", false), 200);
		assertThat(get(f.api() + "/payment-plans?active=true", f.admin()).get("items")).isEmpty();
		// a retired plan cannot be assigned
		UUID tuition = item(f, "Tuition", "TUITION", 1_000);
		UUID structure = structure(f, "S", List.of(line(tuition, "MONTHLY", false)));
		assertThat(codeOf(HttpMethod.POST, f.api() + "/assignments", f.manager(),
				Map.of("studentId", student(f, "Abel"), "feeStructureId", structure, "paymentPlanId", id), 409)).isEqualTo("fee.plan_inactive");
	}

	@Test
	void assignmentsAreOnePerStudentAndYearAndBulkAssignmentSkipsThoseAlreadyAssigned() throws Exception {
		Fx f = fees("fees-assign");
		UUID tuition = item(f, "Tuition", "TUITION", 1_000);
		UUID transport = item(f, "Transport", "TRANSPORT", 200);
		UUID structure = structure(f, "S", List.of(line(tuition, "MONTHLY", false), line(transport, "MONTHLY", true)));
		UUID a = student(f, "Abel");
		UUID b = student(f, "Bethlehem");
		UUID c = student(f, "Chala");
		UUID otherGrade = this.personas.newStudent(f.schoolId(), "Dawit");
		assertThat(statusOf(HttpMethod.POST, f.api() + "/assignments", f.manager(), Map.of("studentId", this.personas.newStudent(
				this.personas.newSchool("fees-assign-elsewhere"), "Elsewhere"), "feeStructureId", structure))).isEqualTo(404);
		JsonNode first = assign(f, a, structure);
		assertThat(codeOf(HttpMethod.POST, f.api() + "/assignments", f.manager(), Map.of("studentId", a, "feeStructureId", structure), 409))
			.isEqualTo("fee.assignment_exists");
		// bulk by grade: Bethlehem and Chala are assigned, Abel is already; a student in no class of the grade is not touched
		JsonNode bulk = call(HttpMethod.POST, f.api() + "/assignments/bulk", f.manager(),
				Map.of("feeStructureId", structure, "gradeLevelId", f.gradeId()), 200);
		assertThat(bulk.get("considered").asInt()).isEqualTo(3);
		assertThat(bulk.get("assigned").asInt()).isEqualTo(2);
		assertThat(bulk.get("alreadyAssigned").asInt()).isEqualTo(1);
		assertThat(count("select count(*) from student_fee_assignments where student_id = ?", otherGrade)).isZero();
		assertThat(codeOf(HttpMethod.POST, f.api() + "/assignments/bulk", f.manager(), Map.of("feeStructureId", structure), 400))
			.isEqualTo("fee.bulk_target_invalid");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/assignments/bulk", f.manager(),
				Map.of("feeStructureId", structure, "gradeLevelId", f.gradeId(), "classId", UUID.randomUUID()), 400)).isEqualTo("fee.bulk_target_invalid");
		// optional items: only the structure's own optional items
		JsonNode lines = get(f.api() + "/structures/" + structure, f.admin()).get("items");
		UUID transportLine = lineId(lines, true);
		UUID tuitionLine = lineId(lines, false);
		UUID assignment = id(first);
		call(HttpMethod.PUT, f.api() + "/assignments/" + assignment + "/optional-items", f.manager(), Map.of("optionalItemIds", List.of(transportLine)), 200);
		assertThat(get(f.api() + "/assignments/" + assignment, f.admin()).get("optionalItemIds")).hasSize(1);
		assertThat(codeOf(HttpMethod.PUT, f.api() + "/assignments/" + assignment + "/optional-items", f.manager(),
				Map.of("optionalItemIds", List.of(tuitionLine)), 400)).isEqualTo("fee.optional_item_invalid");
		// ending frees the year for another assignment; ending twice is harmless
		call(HttpMethod.POST, f.api() + "/assignments/" + assignment + "/end", f.manager(), null, 200);
		call(HttpMethod.POST, f.api() + "/assignments/" + assignment + "/end", f.manager(), null, 200);
		assertThat(codeOf(HttpMethod.PUT, f.api() + "/assignments/" + assignment + "/optional-items", f.manager(),
				Map.of("optionalItemIds", List.of()), 409)).isEqualTo("fee.assignment_ended");
		assign(f, a, structure);
		assertThat(get(f.api() + "/assignments?studentId=" + a + "&status=ACTIVE", f.admin()).get("items")).hasSize(1);
		assertThat(get(f.api() + "/assignments?studentId=" + a, f.admin()).get("items")).hasSize(2);
		assertThat(statusOf(HttpMethod.GET, f.api() + "/assignments", f.admin(), null)).isEqualTo(200);
		assertThat(c).isNotNull();
	}

	@Test
	void aDiscountCarriesAReasonCodeOnlyAndItsInputIsChecked() throws Exception {
		Fx f = fees("fees-discount");
		UUID abel = student(f, "Abel");
		UUID tuition = item(f, "Tuition", "TUITION", 1_000);
		String url = f.api() + "/discounts";
		assertThat(codeOf(HttpMethod.POST, url, f.manager(), Map.of("studentId", abel, "type", "PERCENT", "reasonCode", "SIBLING", "validFrom", "2026-01-01"), 400))
			.isEqualTo("fee.discount_invalid");
		assertThat(codeOf(HttpMethod.POST, url, f.manager(), Map.of("studentId", abel, "type", "PERCENT", "valueBps", 10_001, "reasonCode", "SIBLING",
				"validFrom", "2026-01-01"), 400)).isEqualTo("fee.discount_invalid");
		assertThat(codeOf(HttpMethod.POST, url, f.manager(), Map.of("studentId", abel, "type", "FIXED", "valueBps", 100, "amountMinor", 5, "reasonCode", "SIBLING",
				"validFrom", "2026-01-01"), 400)).isEqualTo("fee.discount_invalid");
		assertThat(codeOf(HttpMethod.POST, url, f.manager(), Map.of("studentId", abel, "type", "FIXED", "amountMinor", 5, "reasonCode", "SIBLING",
				"validFrom", "2026-02-01", "validTo", "2026-01-01"), 400)).isEqualTo("fee.discount_invalid");
		// free text is not a field: a reason that is not one of the codes is refused
		assertThat(statusOf(HttpMethod.POST, url, f.manager(), Map.of("studentId", abel, "type", "FIXED", "amountMinor", 5, "reasonCode", "his father is poor",
				"validFrom", "2026-01-01"))).isEqualTo(400);
		JsonNode discount = call(HttpMethod.POST, url, f.manager(), Map.of("studentId", abel, "feeItemId", tuition, "type", "PERCENT", "valueBps", 2_500,
				"reasonCode", "HARDSHIP", "validFrom", "2026-01-01"), 201);
		assertThat(discount.get("reasonCode").asString()).isEqualTo("HARDSHIP");
		assertThat(discount.get("approvedBy").asString()).isEqualTo(f.manager().userId().toString());
		// the audit row names the discount and the child, never the reason
		assertThat(count("select count(*) from audit_logs where school_id = ? and action like 'fees.discount.%' and metadata::text like '%HARDSHIP%'",
				f.schoolId())).isZero();
		assertThat(count("select count(*) from audit_logs where school_id = ? and action = 'fees.discount.create'", f.schoolId())).isEqualTo(1);
		call(HttpMethod.POST, url + "/" + id(discount) + "/end", f.manager(), null, 200);
		assertThat(get(url + "?studentId=" + abel + "&status=ENDED", f.admin()).get("items")).hasSize(1);
		assertThat(statusOf(HttpMethod.POST, url, f.manager(), Map.of("studentId", UUID.randomUUID(), "type", "FIXED", "amountMinor", 5, "reasonCode", "OTHER",
				"validFrom", "2026-01-01"))).isEqualTo(404);
	}

	private static UUID lineId(JsonNode lines, boolean optional) {
		for (JsonNode line : lines) {
			if (line.get("optional").asBoolean() == optional) {
				return UUID.fromString(line.get("id").asString());
			}
		}
		throw new AssertionError("no line with optional=" + optional);
	}

	private org.springframework.cache.Cache caches() {
		return this.cacheManager.getCache("school-configuration");
	}

	@org.springframework.beans.factory.annotation.Autowired
	private org.springframework.cache.CacheManager cacheManager;

}
