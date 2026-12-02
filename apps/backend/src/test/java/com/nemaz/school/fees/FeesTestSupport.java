package com.nemaz.school.fees;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.fees.application.FeeMaintenance;
import com.nemaz.school.fees.application.InvoiceRunService;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * A school with the fees feature on (SCHOOL_PREMIUM plus an override, since the flag ships off), an academic year that covers the
 * dates the tests move the clock to, a grade, a fee manager and the calls of the fee API.
 */
public abstract class FeesTestSupport extends AuthTestSupport {

	@Autowired
	protected SettingsService settings;

	@Autowired
	protected FeeMaintenance maintenance;

	@Autowired
	protected InvoiceRunService runs;

	@Autowired
	private CacheManager caches;

	/** A fee school: {@code manager} is a finance manager and {@code admin} the school administrator (both hold school.fees.manage). */
	protected record Fx(UUID schoolId, Persona admin, Persona manager, UUID yearId, UUID gradeId, LocalDate yearStart) {

		public String api() {
			return "/api/v1/schools/" + this.schoolId + "/fees";
		}

	}

	protected Fx fees(String label) {
		UUID school = this.personas.newSchool(label);
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_PREMIUM'", school);
		setFeature(school, true);
		Persona admin = this.personas.schoolAdmin(school, label + "-admin");
		Persona manager = this.personas.withRole(label + "-manager", "SCHOOL_FINANCE_MANAGER", AccessScope.school(school));
		LocalDate start = LocalDate.now(zoneOf(school)).withDayOfMonth(1).minusMonths(2);
		UUID year = Ids.newId();
		this.jdbc.update("""
				insert into academic_years (id, school_id, name, starts_on, ends_on, status, is_current)
				values (?, ?, 'Fee year', ?, ?, 'PLANNED', false)""", year, school, java.sql.Date.valueOf(start),
				java.sql.Date.valueOf(start.plusMonths(14).minusDays(1)));
		UUID grade = Ids.newId();
		this.jdbc.update("insert into grade_levels (id, school_id, name, code, sequence) values (?, ?, 'Grade 5', '5', 5)", grade, school);
		return new Fx(school, admin, manager, year, grade, start);
	}

	protected void setFeature(UUID school, boolean on) {
		this.jdbc.update("delete from feature_overrides where feature_key = 'fees' and school_id = ?", school);
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) values ('fees', 'SCHOOL', ?, ?)",
				school, on);
		this.caches.getCache("school-configuration").clear();
	}

	protected void setting(UUID school, String key, Object value) {
		this.settings.set(key, SettingScope.school(school), this.json.valueToTree(value), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	protected ZoneId zoneOf(UUID school) {
		return ZoneId.of(this.jdbc.queryForObject("select timezone from schools where id = ?", String.class, school));
	}

	protected LocalDate today(Fx f) {
		return LocalDate.now(this.clock.withZone(zoneOf(f.schoolId())));
	}

	/** Moves the application clock to 10:00 UTC of the date (the school's own date is the same one, east or west of UTC by less than 10 hours). */
	protected void moveTo(LocalDate date) {
		this.clock.moveTo(date.atTime(10, 0).toInstant(ZoneOffset.UTC));
	}

	// --- people -------------------------------------------------------------------------------------

	/** An ACTIVE student of the school in a class of the fee year and grade. */
	protected UUID student(Fx f, String name) {
		return student(f, name, f.gradeId());
	}

	protected UUID student(Fx f, String name, UUID grade) {
		UUID student = this.personas.newStudent(f.schoolId(), name);
		UUID classId = this.jdbc.query("select id from classes where school_id = ? and academic_year_id = ? and "
				+ "grade_level_id is not distinct from ? limit 1", (rs, i) -> rs.getObject(1, UUID.class), f.schoolId(), f.yearId(), grade)
			.stream()
			.findFirst()
			.orElseGet(() -> {
				UUID id = Ids.newId();
				this.jdbc.update("insert into classes (id, school_id, academic_year_id, grade_level_id, name) values (?, ?, ?, ?, ?)", id,
						f.schoolId(), f.yearId(), grade, "Fee class " + id.toString().substring(24));
				return id;
			});
		this.personas.addStudentToClass(f.schoolId(), classId, student);
		return student;
	}

	protected Persona guardian(UUID student, String label) {
		Persona g = this.personas.newUser(label);
		this.personas.linkGuardian(student, g.userId(), "ACTIVE", false);
		return g;
	}

	// --- set-up through the API ---------------------------------------------------------------------

	protected UUID item(Fx f, String name, String category, long amountMinor) throws Exception {
		return id(call(HttpMethod.POST, f.api() + "/items", f.manager, body("name", name, "category", category, "amountMinor", amountMinor), 201));
	}

	/** An ACTIVE structure for the fee year and grade; {@code items} are {feeItemId, billingCycle, optional}. */
	protected UUID structure(Fx f, String name, List<Map<String, Object>> items) throws Exception {
		UUID id = id(call(HttpMethod.POST, f.api() + "/structures",
				f.manager, body("name", name, "academicYearId", f.yearId(), "gradeLevelId", f.gradeId(), "items", items), 201));
		call(HttpMethod.POST, f.api() + "/structures/" + id + "/activate", f.manager, null, 200);
		return id;
	}

	protected static Map<String, Object> line(UUID item, String cycle, boolean optional) {
		return body("feeItemId", item, "billingCycle", cycle, "optional", optional);
	}

	protected JsonNode assign(Fx f, UUID student, UUID structure) throws Exception {
		return call(HttpMethod.POST, f.api() + "/assignments", f.manager, body("studentId", student, "feeStructureId", structure), 201);
	}

	/** A DRAFT schedule created by the manager and activated by the administrator (two people); returns its id. */
	protected UUID activeSchedule(Fx f, UUID structure, String cycle, int day, LocalDate startsOn) throws Exception {
		UUID id = id(call(HttpMethod.POST, f.api() + "/schedules", f.manager,
				body("feeStructureId", structure, "cycle", cycle, "dayOfMonth", day, "dueAfterDays", 10, "startsOn", startsOn.toString()), 201));
		call(HttpMethod.POST, f.api() + "/schedules/" + id + "/activate", f.admin, null, 200);
		return id;
	}

	// --- calls --------------------------------------------------------------------------------------

	protected ResultActions perform(HttpMethod method, String url, Persona as, Object body) throws Exception {
		MockHttpServletRequestBuilder builder = request(method, url);
		if (body != null) {
			builder = builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body));
		}
		if (as != null) {
			builder = builder.with(as.bearer());
		}
		return this.mvc.perform(builder);
	}

	protected JsonNode call(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		var response = perform(method, url, as, body).andReturn().getResponse();
		assertThat(response.getStatus()).as(method + " " + url + " -> " + response.getContentAsString()).isEqualTo(status);
		String content = response.getContentAsString();
		return content.isBlank() ? null : this.json.readTree(content);
	}

	protected JsonNode get(String url, Persona as) throws Exception {
		return call(HttpMethod.GET, url, as, null, 200);
	}

	protected int statusOf(HttpMethod method, String url, Persona as, Object body) throws Exception {
		return perform(method, url, as, body).andReturn().getResponse().getStatus();
	}

	protected String codeOf(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		return call(method, url, as, body, status).get("code").asString();
	}

	protected static UUID id(JsonNode node) {
		return UUID.fromString(node.get("id").asString());
	}

	protected static Map<String, Object> body(Object... pairs) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			map.put((String) pairs[i], pairs[i + 1]);
		}
		return map;
	}

	protected List<JsonNode> items(JsonNode page) {
		List<JsonNode> list = new ArrayList<>();
		page.get("items").forEach(list::add);
		return list;
	}

	protected int count(String sql, Object... args) {
		return this.jdbc.queryForObject(sql, Integer.class, args);
	}

	/**
	 * The invoicing job for one school (the real job, {@code maintenance.runSchedules()}, works on every school of the shared test
	 * database, so counting what it returns would count other tests' schools): every ACTIVE schedule of the school, as the job does.
	 */
	protected int runSchedules(Fx f) {
		int created = 0;
		for (UUID schedule : this.jdbc.queryForList("select id from fee_billing_schedules where school_id = ? and status = 'ACTIVE' order by id",
				UUID.class, f.schoolId())) {
			created += this.runs.runSchedule(f.schoolId(), schedule);
		}
		return created;
	}

	protected int invoices(UUID school) {
		return count("select count(*) from invoices where school_id = ?", school);
	}

}
