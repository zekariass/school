package com.nemaz.school.authorization;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas;
import com.nemaz.school.support.Personas.Fixture;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestMethodOrder;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static com.nemaz.school.support.Personas.Name.CAMPUS_ADMIN_A;
import static com.nemaz.school.support.Personas.Name.COUNTRY_ADMIN_ET;
import static com.nemaz.school.support.Personas.Name.COUNTRY_ADMIN_KE;
import static com.nemaz.school.support.Personas.Name.GUARDIAN_A1;
import static com.nemaz.school.support.Personas.Name.GUARDIAN_OF_A2;
import static com.nemaz.school.support.Personas.Name.GUARDIAN_PENDING_A1;
import static com.nemaz.school.support.Personas.Name.GUARDIAN_RESTRICTED_A1;
import static com.nemaz.school.support.Personas.Name.GUARDIAN_REVOKED_A1;
import static com.nemaz.school.support.Personas.Name.UNRELATED_ADULT;
import static com.nemaz.school.support.Personas.Name.ORG_ADMIN;
import static com.nemaz.school.support.Personas.Name.PLAIN_USER;
import static com.nemaz.school.support.Personas.Name.STUDENT_A1;
import static com.nemaz.school.support.Personas.Name.STUDENT_A2;
import static com.nemaz.school.support.Personas.Name.STUDENT_B1;
import static com.nemaz.school.support.Personas.Name.STUDENT_FORMER_A;
import static com.nemaz.school.support.Personas.Name.TEACHER_LEAD_A;
import static com.nemaz.school.support.Personas.Name.TEACHER_OTHER_A;
import static com.nemaz.school.support.Personas.Name.TEACHER_SUBJECT_A;
import static com.nemaz.school.support.Personas.Name.PLATFORM_ADMIN;
import static com.nemaz.school.support.Personas.Name.SCHOOL_ADMIN_A;
import static com.nemaz.school.support.Personas.Name.SCHOOL_ADMIN_B;
import static com.nemaz.school.support.Personas.Name.SUSPENDED_USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Every platform/admin endpoint against every persona (Implementation Plan, definition of
 * done 3): the listed personas get the given success status, every other signed-in persona
 * gets 403, the suspended user and anonymous callers get 401.
 *
 * <p>
 * <b>Adding an endpoint:</b> add a {@link Case} to {@link #cases()} with the personas allowed
 * and their status. {@code url} and {@code body} are functions of the fixture and run once per
 * call, so they can create what the call needs (unique slugs, a fresh role assignment, a
 * setting to delete). <b>Adding a persona:</b> add it to {@link Personas.Name}; it is then
 * expected to get 403 everywhere until a case allows it.
 */
@IntegrationTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthorizationMatrixTest {

	/** The generated, committed documents (the tests run in apps/backend). */
	static final Path MATRIX_DOCUMENT = Path.of("../../docs/security/Authorization_Matrix.md");

	static final Path MATRIX_GRID = Path.of("../../docs/security/authorization_matrix.csv");

	private static final String PLATFORM = "/api/v1/platform";

	@Autowired
	MockMvc mvc;

	@Autowired
	org.springframework.context.ApplicationContext applicationContext;

	@Autowired
	JsonMapper json;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	com.nemaz.school.support.DatabaseAdmin databaseAdmin;

	@Autowired
	Personas personas;

	@Autowired
	CacheManager caches;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping handlerMappings;

	@AfterEach
	void removeConfigurationWrittenByTheMatrix() {
		if (this.portfolioPlanAdded || this.feesPlanAdded) {
			this.jdbc.update("delete from subscriptions where school_id = ?", this.personas.fixture().schoolA());
			this.portfolioPlanAdded = false;
			this.feesPlanAdded = false;
		}
		this.jdbc.update("delete from settings");
		this.jdbc.update("delete from feature_overrides");
		// t6 governance (M21a): holds and school policies the matrix placed must not stop other tests' purges
		this.jdbc.update("update legal_holds set released_at = greatest(now(), placed_at), released_by = placed_by where released_at is null");
		this.jdbc.update("delete from retention_policies where scope_type <> 'PLATFORM'");
		// t4 tutors (M25): the cases give profiles to people; nothing of it outlives the run
		this.jdbc.update("delete from tutor_verification_requests");
		this.jdbc.update("delete from tutor_profiles");
		// u62 tutor requirements: the requirements the cases added go, the seeded ones are as the seed has them
		this.jdbc.update("delete from tutor_verification_documents where requirement_id in (select id from verification_requirements where code like 'MX\\_%')");
		this.jdbc.update("delete from verification_requirements where code like 'MX\\_%'");
		this.jdbc.update("update verification_requirements set active = true, retired_at = null, validity_months = null where not active or validity_months is not null");
		// t4 tutors (M27 part B): the accounting rows of the billing cases (they refuse deletes, so in a test's own transaction without triggers)
		this.databaseAdmin.withoutTriggers((admin) -> {
			admin.update("delete from platform_invoice_payments");
			admin.update("delete from platform_invoices");
			// t5 school billing (M31): the discounts of the platform cases
			admin.update("delete from school_billing_discounts");
			admin.update("delete from subscriptions where subscriber_type = 'TUTOR'");
			admin.update("delete from plan_prices where plan_id = (select id from subscription_plans where code = 'TUTOR_PRO')");
			admin.update("update subscription_plans set billing_period = 'MONTHLY', is_active = true where code = 'TUTOR_PRO'");
			// t4 tutor marketplace (M46): the lessons of the booking cases and what hangs off them
			admin.update("delete from tutor_wallet_entries");
			admin.update("delete from tutoring_refunds");
			admin.update("delete from tutoring_disputes");
			admin.update("delete from payments where payable_type = 'TUTORING_BOOKING'");
			admin.update("delete from tutor_time_blocks");
			admin.update("delete from tutoring_bookings");
			String rooms = "select id from classroom_rooms where owner_type = 'TUTORING_BOOKING'";
			admin.update("delete from classroom_presence where seat_id in (select id from classroom_seats where room_id in (" + rooms + "))");
			admin.update("delete from classroom_usage where room_id in (" + rooms + ")");
			admin.update("delete from classroom_seats where room_id in (" + rooms + ")");
			admin.update("delete from classroom_rooms where owner_type = 'TUTORING_BOOKING'");
		});
		this.caches.getCache("school-configuration").clear();
	}

	/** An endpoint call and who may make it. */
	record Case(String name, HttpMethod method, Function<Fixture, String> url, Function<Fixture, Object> body,
			Map<Name, Integer> allowed, int denied, int anonymous) {

		/** Personas not listed are answered {@code denied}; anonymous callers (and the suspended user) 401. */
		Case(String name, HttpMethod method, Function<Fixture, String> url, Function<Fixture, Object> body,
				Map<Name, Integer> allowed, int denied) {
			this(name, method, url, body, allowed, denied, 401);
		}

		/** Personas not listed are answered 403. */
		Case(String name, HttpMethod method, Function<Fixture, String> url, Function<Fixture, Object> body,
				Map<Name, Integer> allowed) {
			this(name, method, url, body, allowed, 403);
		}

	}

	private static Map<Name, Integer> allow(int status, Name... names) {
		Map<Name, Integer> allowed = new EnumMap<>(Name.class);
		for (Name name : names) {
			allowed.put(name, status);
		}
		return allowed;
	}

	private static final Name[] EVERY_ACTIVE_PERSONA = { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, COUNTRY_ADMIN_KE, ORG_ADMIN,
			SCHOOL_ADMIN_A, SCHOOL_ADMIN_B, CAMPUS_ADMIN_A, PLAIN_USER, TEACHER_LEAD_A, TEACHER_SUBJECT_A,
			TEACHER_OTHER_A, STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A, STUDENT_B1, GUARDIAN_A1, GUARDIAN_PENDING_A1,
			GUARDIAN_RESTRICTED_A1, GUARDIAN_REVOKED_A1, GUARDIAN_OF_A2, UNRELATED_ADULT };

	private static final Name[] READERS_OF_SCHOOL_A = { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A,
			CAMPUS_ADMIN_A };

	private static final Name[] MANAGERS_OF_SCHOOL_A = { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A };

	List<Case> cases() {
		List<Case> cases = new ArrayList<>();
		cases.addAll(schoolCases());
		// --- account and reference data: any signed-in user
		cases.add(new Case("GET /me", HttpMethod.GET, (f) -> "/api/v1/me", null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET /reference/countries", HttpMethod.GET, (f) -> "/api/v1/reference/countries", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET /reference/languages", HttpMethod.GET, (f) -> "/api/v1/reference/languages", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET /reference/countries/{code}/administrative-areas", HttpMethod.GET,
				(f) -> "/api/v1/reference/countries/ET/administrative-areas?limit=5", null, allow(200, EVERY_ACTIVE_PERSONA)));
		// an empty update changes nothing: every signed-in persona may edit their own profile (no id in the path: never somebody else's)
		cases.add(new Case("PATCH /me (own profile)", HttpMethod.PATCH, (f) -> "/api/v1/me", (f) -> Map.of(),
				allow(200, EVERY_ACTIVE_PERSONA)));
		// a too-short new password is refused with 400 for everybody who is signed in; setting a real one would change the shared personas
		cases.add(new Case("PUT /me/password (weak password: refused for every signed-in persona)", HttpMethod.PUT,
				(f) -> "/api/v1/me/password", (f) -> Map.of("newPassword", "short"), allow(400, EVERY_ACTIVE_PERSONA)));
		// u51: one's own second factor (no id in the path: never somebody else's); the changes are in MatrixAllowList (SecondFactorTest)
		cases.add(new Case("GET /me/mfa (own second factor)", HttpMethod.GET, (f) -> "/api/v1/me/mfa", null, allow(200, EVERY_ACTIVE_PERSONA)));

		// --- organizations: platform.organizations.manage (platform, country)
		cases.add(new Case("GET organizations", HttpMethod.GET, (f) -> PLATFORM + "/organizations", null,
				allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, COUNTRY_ADMIN_KE)));
		cases.add(new Case("POST organization in ET", HttpMethod.POST, (f) -> PLATFORM + "/organizations",
				(f) -> Map.of("countryCode", "ET", "name", "Matrix org", "slug", Personas.newSlug("matrix-org")),
				allow(201, PLATFORM_ADMIN, COUNTRY_ADMIN_ET)));
		cases.add(new Case("GET organization", HttpMethod.GET, (f) -> PLATFORM + "/organizations/" + f.organization(),
				null, allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET)));
		cases.add(new Case("PUT organization", HttpMethod.PUT, (f) -> PLATFORM + "/organizations/" + f.organization(),
				(f) -> Map.of("name", "Persona Org", "status", "ACTIVE"), allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET)));

		// --- schools
		cases.add(new Case("GET schools (filtered)", HttpMethod.GET, (f) -> PLATFORM + "/schools", null,
				allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, COUNTRY_ADMIN_KE, ORG_ADMIN, SCHOOL_ADMIN_A, SCHOOL_ADMIN_B,
						CAMPUS_ADMIN_A)));
		cases.add(new Case("POST school in the organization", HttpMethod.POST, (f) -> PLATFORM + "/schools",
				(f) -> Map.of("countryCode", "ET", "organizationId", f.organization(), "name", "Matrix school", "slug",
						Personas.newSlug("matrix-school")),
				allow(201, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN)));
		cases.add(new Case("POST independent school in ET", HttpMethod.POST, (f) -> PLATFORM + "/schools",
				(f) -> Map.of("countryCode", "ET", "name", "Matrix school", "slug", Personas.newSlug("matrix-school")),
				allow(201, PLATFORM_ADMIN, COUNTRY_ADMIN_ET)));
		cases.add(new Case("GET school A", HttpMethod.GET, (f) -> PLATFORM + "/schools/" + f.schoolA(), null,
				allow(200, READERS_OF_SCHOOL_A)));
		cases.add(new Case("GET school KE", HttpMethod.GET, (f) -> PLATFORM + "/schools/" + f.schoolKe(), null,
				allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_KE)));
		cases.add(new Case("GET unknown school", HttpMethod.GET, (f) -> PLATFORM + "/schools/" + UUID.randomUUID(), null,
				allow(404, PLATFORM_ADMIN)));
		cases.add(new Case("PUT school A status", HttpMethod.PUT, (f) -> PLATFORM + "/schools/" + f.schoolA() + "/status",
				(f) -> Map.of("status", "ACTIVE"), allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN)));
		cases.add(new Case("GET school A campuses", HttpMethod.GET,
				(f) -> PLATFORM + "/schools/" + f.schoolA() + "/campuses", null, allow(200, READERS_OF_SCHOOL_A)));
		cases.add(new Case("POST campus in school A", HttpMethod.POST,
				(f) -> PLATFORM + "/schools/" + f.schoolA() + "/campuses", (f) -> Map.of("name", "Matrix campus"),
				allow(201, MANAGERS_OF_SCHOOL_A)));
		cases.add(new Case("PUT campus A", HttpMethod.PUT,
				(f) -> PLATFORM + "/schools/" + f.schoolA() + "/campuses/" + f.campusA(),
				(f) -> Map.of("name", "Campus A", "code", "A", "status", "ACTIVE"), allow(200, MANAGERS_OF_SCHOOL_A)));
		cases.add(new Case("PUT school A subscription", HttpMethod.PUT,
				(f) -> PLATFORM + "/schools/" + f.schoolA() + "/subscription", (f) -> Map.of("planCode", "SCHOOL_BASIC"),
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET school A configuration", HttpMethod.GET,
				(f) -> PLATFORM + "/schools/" + f.schoolA() + "/configuration", null, allow(200, READERS_OF_SCHOOL_A)));

		// --- feature overrides: platform administrators only
		cases.add(new Case("GET platform feature overrides", HttpMethod.GET,
				(f) -> PLATFORM + "/feature-overrides?scopeType=PLATFORM", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("PUT ET feature override", HttpMethod.PUT, (f) -> PLATFORM + "/feature-overrides",
				(f) -> Map.of("featureKey", "feed", "scope", Map.of("type", "COUNTRY", "countryCode", "ET"), "enabled", true),
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("DELETE platform feature override", HttpMethod.DELETE, (f) -> {
			this.jdbc.update("insert into feature_overrides (feature_key, scope_type, enabled) values ('feed', 'PLATFORM', true) "
					+ "on conflict do nothing");
			return PLATFORM + "/feature-overrides?featureKey=feed&scopeType=PLATFORM";
		}, null, allow(204, PLATFORM_ADMIN)));

		// --- settings: platform.settings.manage covering the scope, or school.settings.manage for a school
		cases.add(new Case("GET platform settings", HttpMethod.GET, (f) -> PLATFORM + "/settings?scopeType=PLATFORM",
				null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET organization settings", HttpMethod.GET,
				(f) -> PLATFORM + "/settings?scopeType=ORGANIZATION&organizationId=" + f.organization(), null,
				allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET)));
		cases.add(new Case("PUT ET setting", HttpMethod.PUT, (f) -> PLATFORM + "/settings",
				(f) -> Map.of("key", "engagement.badges.enabled", "scope", Map.of("type", "COUNTRY", "countryCode", "ET"),
						"value", true),
				allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET)));
		cases.add(new Case("PUT school A setting", HttpMethod.PUT, (f) -> PLATFORM + "/settings",
				(f) -> Map.of("key", "engagement.badges.enabled", "scope", Map.of("type", "SCHOOL", "schoolId", f.schoolA()),
						"value", true),
				allow(200, MANAGERS_OF_SCHOOL_A)));
		cases.add(new Case("DELETE school A setting", HttpMethod.DELETE, (f) -> {
			this.jdbc.update("insert into settings (key, scope_type, school_id, value) "
					+ "values ('engagement.badges.enabled', 'SCHOOL', ?, 'true') on conflict do nothing", f.schoolA());
			return PLATFORM + "/settings?key=engagement.badges.enabled&scopeType=SCHOOL&schoolId=" + f.schoolA();
		}, null, allow(204, MANAGERS_OF_SCHOOL_A)));

		// --- role assignments: platform.roles.manage covering the scope, never above it
		cases.add(new Case("GET role assignments of a user", HttpMethod.GET,
				(f) -> PLATFORM + "/role-assignments?userId=" + this.personas.get(SCHOOL_ADMIN_A).userId(), null,
				allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, COUNTRY_ADMIN_KE, ORG_ADMIN)));
		cases.add(new Case("POST SCHOOL_ADMIN of school A", HttpMethod.POST, (f) -> PLATFORM + "/role-assignments",
				(f) -> Map.of("userId", this.personas.newUser("matrix-grantee").userId(), "roleCode", "SCHOOL_ADMIN", "scope",
						Map.of("type", "SCHOOL", "schoolId", f.schoolA())),
				allow(201, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN)));
		cases.add(new Case("POST PLATFORM_ADMIN", HttpMethod.POST, (f) -> PLATFORM + "/role-assignments",
				(f) -> Map.of("userId", this.personas.newUser("matrix-grantee").userId(), "roleCode", "PLATFORM_ADMIN",
						"scope", Map.of("type", "PLATFORM")),
				allow(201, PLATFORM_ADMIN)));
		cases.add(new Case("DELETE a school A role assignment", HttpMethod.DELETE, (f) -> {
			UUID user = this.personas.newUser("matrix-revokee").userId();
			this.personas.grant(user, "CAMPUS_ADMIN", AccessScope.campus(f.schoolA(), f.campusA()));
			UUID id = this.jdbc.queryForObject("select id from role_assignments where user_id = ?", UUID.class, user);
			return PLATFORM + "/role-assignments/" + id;
		}, null, allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN)));

		// --- user provisioning: platform.roles.manage at any scope
		Name[] roleManagers = { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, COUNTRY_ADMIN_KE, ORG_ADMIN };
		cases.add(new Case("POST user", HttpMethod.POST, (f) -> PLATFORM + "/users",
				(f) -> Map.of("phone", Personas.newPhone(), "givenName", "Matrix", "familyName", "User"),
				allow(201, roleManagers)));
		// the phone number travels in the body, never in the URL
		cases.add(new Case("POST user lookup", HttpMethod.POST, (f) -> PLATFORM + "/users/lookup",
				(f) -> Map.of("phone", this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class,
						this.personas.get(PLAIN_USER).userId())),
				merge(allow(200, PLATFORM_ADMIN), allow(404, COUNTRY_ADMIN_ET, COUNTRY_ADMIN_KE, ORG_ADMIN))));
		// below the platform a person is found only inside the caller's own scope: the administrator of school A is in the
		// organization and in ET, not in KE
		cases.add(new Case("POST user lookup (a person of school A)", HttpMethod.POST, (f) -> PLATFORM + "/users/lookup",
				(f) -> Map.of("phone", this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class,
						this.personas.get(SCHOOL_ADMIN_A).userId())),
				merge(allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN), allow(404, COUNTRY_ADMIN_KE))));

		cases.add(new Case("GET user by id", HttpMethod.GET,
				(f) -> PLATFORM + "/users/" + this.personas.get(PLAIN_USER).userId(), null,
				merge(allow(200, PLATFORM_ADMIN), allow(404, COUNTRY_ADMIN_ET, COUNTRY_ADMIN_KE, ORG_ADMIN))));
		cases.add(new Case("GET user by id (a person of school A)", HttpMethod.GET,
				(f) -> PLATFORM + "/users/" + this.personas.get(SCHOOL_ADMIN_A).userId(), null,
				merge(allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN), allow(404, COUNTRY_ADMIN_KE))));

		// --- school by slug: school.read on the school; everyone else gets 404, as for an unknown slug
		cases.add(new Case("GET school A by slug", HttpMethod.GET,
				(f) -> "/api/v1/schools/by-slug/" + this.jdbc.queryForObject("select slug from schools where id = ?",
						String.class, f.schoolA()),
				null, allow(200, READERS_OF_SCHOOL_A), 404));
		cases.add(new Case("GET unknown school by slug", HttpMethod.GET, (f) -> "/api/v1/schools/by-slug/nope-nope",
				null, allow(404, EVERY_ACTIVE_PERSONA), 404));

		// --- catalogs for the console editors
		cases.add(new Case("GET configuration definitions", HttpMethod.GET, (f) -> PLATFORM + "/definitions", null,
				allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET, COUNTRY_ADMIN_KE, ORG_ADMIN, SCHOOL_ADMIN_A,
						SCHOOL_ADMIN_B)));
		cases.add(new Case("GET school plans", HttpMethod.GET, (f) -> PLATFORM + "/plans", null,
				allow(200, PLATFORM_ADMIN)));

		// --- media (R-30: access follows the owning object; there is no role check on the media endpoints)
		cases.add(new Case("GET media policies", HttpMethod.GET, (f) -> "/api/v1/media/policies", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("POST AVATAR upload", HttpMethod.POST, (f) -> "/api/v1/media/uploads",
				(f) -> Map.of("purpose", "AVATAR", "filename", "me.jpg", "mimeType", "image/jpeg", "sizeBytes", 1000),
				allow(201, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("POST BRANDING upload for school A", HttpMethod.POST, (f) -> "/api/v1/media/uploads",
				(f) -> Map.of("purpose", "BRANDING", "filename", "logo.png", "mimeType", "image/png", "sizeBytes", 1000,
						"context", Map.of("type", "SCHOOL", "id", f.schoolA())),
				allow(201, MANAGERS_OF_SCHOOL_A)));
		cases.add(new Case("POST BRANDING upload for the organization", HttpMethod.POST, (f) -> "/api/v1/media/uploads",
				(f) -> Map.of("purpose", "BRANDING", "filename", "logo.png", "mimeType", "image/png", "sizeBytes", 1000,
						"context", Map.of("type", "ORGANIZATION", "id", f.organization())),
				allow(201, PLATFORM_ADMIN, COUNTRY_ADMIN_ET)));
		cases.add(new Case("POST upload for a purpose without a policy", HttpMethod.POST, (f) -> "/api/v1/media/uploads",
				(f) -> Map.of("purpose", "REPORT", "filename", "x.jpg", "mimeType", "image/jpeg", "sizeBytes", 1000,
						"context", Map.of("type", "SCHOOL", "id", f.schoolA())),
				allow(403)));
		cases.add(new Case("GET READY branding media", HttpMethod.GET,
				(f) -> "/api/v1/media/" + brandingMedia(f, "READY"), null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET branding media url", HttpMethod.GET,
				(f) -> "/api/v1/media/" + brandingMedia(f, "READY") + "/url?variant=THUMB", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET branding media original url", HttpMethod.GET,
				(f) -> "/api/v1/media/" + brandingMedia(f, "READY") + "/url?variant=ORIGINAL", null,
				allow(400, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET pending branding media (uploader and managers only)", HttpMethod.GET,
				(f) -> "/api/v1/media/" + brandingMedia(f, "PENDING_UPLOAD"), null,
				allow(200, MANAGERS_OF_SCHOOL_A), 404));
		// U-11: a document that is being scanned or was quarantined is never readable; who may see its state follows the purpose's policy
		cases.add(new Case("GET import file being scanned (uploader and managers only)", HttpMethod.GET,
				(f) -> "/api/v1/media/" + documentMedia(f, "SCANNING"), null, allow(200, MANAGERS_OF_SCHOOL_A), 404));
		cases.add(new Case("GET url of an import file being scanned", HttpMethod.GET,
				(f) -> "/api/v1/media/" + documentMedia(f, "SCANNING") + "/url", null, allow(409, MANAGERS_OF_SCHOOL_A), 404));
		cases.add(new Case("GET preview url of an import file being scanned", HttpMethod.GET,
				(f) -> "/api/v1/media/" + documentMedia(f, "SCANNING") + "/url?variant=PDF_PREVIEW", null,
				allow(409, MANAGERS_OF_SCHOOL_A), 404));
		cases.add(new Case("GET quarantined import file (uploader and managers only)", HttpMethod.GET,
				(f) -> "/api/v1/media/" + documentMedia(f, "QUARANTINED"), null, allow(200, MANAGERS_OF_SCHOOL_A), 404));
		cases.add(new Case("GET url of a quarantined import file", HttpMethod.GET,
				(f) -> "/api/v1/media/" + documentMedia(f, "QUARANTINED") + "/url", null, allow(409, MANAGERS_OF_SCHOOL_A), 404));
		cases.add(school("POST import from a file that is being scanned", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/imports", (f) -> Map.of("importType", "STUDENTS", "mediaId", documentMedia(f, "SCANNING")), 409,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST import from a quarantined file", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/imports", (f) -> Map.of("importType", "STUDENTS", "mediaId", documentMedia(f, "QUARANTINED")), 409,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(new Case("POST complete for somebody else's media", HttpMethod.POST,
				(f) -> "/api/v1/media/" + brandingMedia(f, "READY") + "/complete", null,
				allow(200, SCHOOL_ADMIN_A), 404));
		cases.add(new Case("DELETE branding media", HttpMethod.DELETE, (f) -> "/api/v1/media/" + brandingMedia(f, "READY"),
				null, allow(204, MANAGERS_OF_SCHOOL_A)));
		cases.add(new Case("PUT my avatar (unknown media)", HttpMethod.PUT, (f) -> "/api/v1/me/avatar",
				(f) -> Map.of("mediaId", UUID.randomUUID()), allow(404, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("DELETE my avatar", HttpMethod.DELETE, (f) -> "/api/v1/me/avatar", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("PUT school A logo", HttpMethod.PUT, (f) -> PLATFORM + "/schools/" + f.schoolA() + "/logo",
				(f) -> Map.of("mediaId", UUID.randomUUID()), allow(404, MANAGERS_OF_SCHOOL_A)));
		cases.add(new Case("DELETE school A logo", HttpMethod.DELETE,
				(f) -> PLATFORM + "/schools/" + f.schoolA() + "/logo", null, allow(200, MANAGERS_OF_SCHOOL_A)));
		cases.add(new Case("PUT school A cover", HttpMethod.PUT, (f) -> PLATFORM + "/schools/" + f.schoolA() + "/cover",
				(f) -> Map.of("mediaId", UUID.randomUUID()), allow(404, MANAGERS_OF_SCHOOL_A)));
		cases.add(new Case("DELETE school A cover", HttpMethod.DELETE,
				(f) -> PLATFORM + "/schools/" + f.schoolA() + "/cover", null, allow(200, MANAGERS_OF_SCHOOL_A)));
		cases.add(new Case("PUT organization logo", HttpMethod.PUT,
				(f) -> PLATFORM + "/organizations/" + f.organization() + "/logo",
				(f) -> Map.of("mediaId", UUID.randomUUID()), allow(404, PLATFORM_ADMIN, COUNTRY_ADMIN_ET)));
		cases.add(new Case("DELETE organization logo", HttpMethod.DELETE,
				(f) -> PLATFORM + "/organizations/" + f.organization() + "/logo", null,
				allow(200, PLATFORM_ADMIN, COUNTRY_ADMIN_ET)));

		// --- notifications, preferences, push devices and real-time tickets: any signed-in user, own data only
		cases.add(new Case("GET notifications", HttpMethod.GET, (f) -> "/api/v1/notifications?limit=5", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET unread notification count", HttpMethod.GET, (f) -> "/api/v1/notifications/unread-count",
				null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("POST mark a (somebody else's) notification read", HttpMethod.POST,
				(f) -> "/api/v1/notifications/" + UUID.randomUUID() + "/read", null, allow(404, EVERY_ACTIVE_PERSONA), 404));
		cases.add(new Case("POST mark all notifications read", HttpMethod.POST, (f) -> "/api/v1/notifications/read-all",
				null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("POST archive a (somebody else's) notification", HttpMethod.POST,
				(f) -> "/api/v1/notifications/" + UUID.randomUUID() + "/archive", null, allow(404, EVERY_ACTIVE_PERSONA),
				404));
		cases.add(new Case("POST test notification", HttpMethod.POST, (f) -> "/api/v1/notifications/test", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET notification preferences", HttpMethod.GET, (f) -> "/api/v1/me/notification-preferences",
				null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("PUT notification preferences", HttpMethod.PUT, (f) -> "/api/v1/me/notification-preferences",
				(f) -> Map.of("changes", List.of(Map.of("typeCode", "NEW_POST", "channel", "PUSH", "enabled", true))),
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET notification settings", HttpMethod.GET, (f) -> "/api/v1/me/notification-settings", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("PUT notification settings", HttpMethod.PUT, (f) -> "/api/v1/me/notification-settings",
				(f) -> Map.of("quietHoursStart", "22:00", "quietHoursEnd", "06:00"), allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("POST push device", HttpMethod.POST, (f) -> "/api/v1/me/push-devices",
				(f) -> Map.of("platform", "ANDROID", "provider", "EXPO", "token",
						"ExponentPushToken[" + Ids.newId().toString().replace("-", "") + "]"),
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET my push devices", HttpMethod.GET, (f) -> "/api/v1/me/push-devices", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET browser push config", HttpMethod.GET, (f) -> "/api/v1/me/push-devices/web-config", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("DELETE a (somebody else's) push device", HttpMethod.DELETE,
				(f) -> "/api/v1/me/push-devices/" + UUID.randomUUID(), null, allow(404, EVERY_ACTIVE_PERSONA), 404));
		cases.add(new Case("POST realtime ticket", HttpMethod.POST, (f) -> "/api/v1/realtime/tickets", null,
				allow(200, EVERY_ACTIVE_PERSONA)));

		// --- audit log: platform only
		cases.add(new Case("GET audit logs", HttpMethod.GET, (f) -> PLATFORM + "/audit-logs?limit=5", null,
				allow(200, PLATFORM_ADMIN)));
		// t6 governance (M21a)
		cases.addAll(governanceCases());
		// t3 payments (M22a)
		cases.addAll(paymentCases());
		// t2 idcards (M35)
		cases.addAll(idcardCases());
		// d75 badge certificates
		cases.addAll(certificateCases());
		// t0 rollover (U-13)
		cases.addAll(rolloverCases());
		// t3 fees (M31b)
		cases.addAll(feePaymentCases());
		// t3 fees (M31b follow-up, D47): a credit in use
		cases.addAll(feeCreditCases());
		cases.addAll(feeCashSessionCases());
		// t3 fees (M31d): the fee reports
		cases.addAll(feeReportCases());
		// d46 school payouts
		cases.addAll(schoolPayoutCases());
		// u34 background reports
		cases.addAll(reportJobCases());
		// u62 tutor requirements: adding, retiring and restoring (platform administrators only)
		cases.addAll(tutorRequirementCases());
		// m29 payment reconciliation
		cases.addAll(paymentReconciliationCases());
		return cases;
	}

	/** A fresh student of school A with an open invoice, enrolled at campus A or at no campus. */
	private UUID feeReportStudent(Fixture f, boolean onCampusA) {
		UUID invoice = feeInvoiceFor(f, null, 1000);
		UUID student = this.jdbc.queryForObject("select student_id from invoices where id = ?", UUID.class, invoice);
		this.jdbc.update("update school_students set campus_id = ? where school_id = ? and student_id = ?", onCampusA ? f.campusA() : null,
				f.schoolA(), student);
		return student;
	}

	List<Case> feeReportCases() {
		List<Case> cases = new ArrayList<>();
		// school.fees.report: the administrators of school A for the whole school and the campus administrator for the students of
		// campus A only (a student of no campus is not found for them); teachers and students see the school but no report (403);
		// everybody else finds no school (404)
		Name[] reporters = concat(SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS);
		java.util.function.Function<Fixture, String> base = (f) -> {
			ensureFees(f);
			return SCHOOLS + f.schoolA() + "/fees/reports";
		};
		for (String report : new String[] { "", "/arrears", "/arrears.csv", "/collections", "/collections.csv", "/cash-book", "/cash-book.csv",
				"/receipt-register", "/receipt-register.csv" }) {
			cases.add(school("GET fee report" + (report.isEmpty() ? " access" : " " + report.substring(1)), HttpMethod.GET,
					(f) -> base.apply(f) + report, null, 200, reporters, SCHOOL_A_MEMBERS));
		}
		for (String file : new String[] { "statement", "statement.csv" }) {
			cases.add(school("GET the fee " + file + " of a student of campus A", HttpMethod.GET,
					(f) -> base.apply(f) + "/students/" + feeReportStudent(f, true) + "/" + file, null, 200, reporters, SCHOOL_A_MEMBERS));
		}
		cases.add(school("GET the fee statement of a student of no campus", HttpMethod.GET,
				(f) -> base.apply(f) + "/students/" + feeReportStudent(f, false) + "/statement", null, 200, SCHOOL_A_MANAGERS,
				SCHOOL_A_MEMBERS));
		return cases;
	}


	// ---- school structure, people and classes (M3a) ---------------------------------------------------

	private static final String SCHOOLS = "/api/v1/schools/";

	/** Hold the school-operations permissions over school A (platform, its country, its organization, the school). */
	private static final Name[] SCHOOL_A_MANAGERS = { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A };

	/** See school A (school.read) but run nothing in it (the campus administrator manages classes of campus A only). */
	private static final Name[] SCHOOL_A_VISITING_ADMINS = { CAMPUS_ADMIN_A };

	private static final Name[] SCHOOL_A_MEMBERS = { TEACHER_LEAD_A, TEACHER_SUBJECT_A, TEACHER_OTHER_A, STUDENT_A1,
			STUDENT_A2, STUDENT_FORMER_A };

	private static final Name[] SCHOOL_A_TEACHERS = { TEACHER_LEAD_A, TEACHER_SUBJECT_A, TEACHER_OTHER_A };

	private static final Name[] SCHOOL_A_STUDENTS = { STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A };

	@SafeVarargs
	private static Map<Name, Integer> merge(Map<Name, Integer>... maps) {
		Map<Name, Integer> merged = new EnumMap<>(Name.class);
		for (Map<Name, Integer> map : maps) {
			merged.putAll(map);
		}
		return merged;
	}

	private static Name[] concat(Name[]... groups) {
		return java.util.Arrays.stream(groups).flatMap(java.util.Arrays::stream).toArray(Name[]::new);
	}

	/** Visible people of school A without the permission get 403, everybody else (not named) 404. */
	private static Case school(String name, HttpMethod method, Function<Fixture, String> url,
			Function<Fixture, Object> body, int success, Name[] allowed, Name[]... forbidden) {
		Map<Name, Integer> expected = merge(allow(success, allowed), allow(403, concat(forbidden)));
		return new Case(name, method, url, body, expected, 404);
	}

	private UUID userOf(Name name) {
		return this.personas.get(name).userId();
	}

	/** A class of school A with the lead (TEACHER_LEAD_A), a subject teacher and student A1, fresh per call. */
	private UUID freshClass(Fixture f) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into classes (id, school_id, academic_year_id, name) values (?, ?, ?, ?)", id, f.schoolA(),
				f.yearA(), "Matrix " + id.toString().substring(24));
		this.personas.addTeacherToClass(f.schoolA(), id, userOf(TEACHER_LEAD_A), "LEAD", null);
		this.personas.addTeacherToClass(f.schoolA(), id, userOf(TEACHER_SUBJECT_A), "SUBJECT_TEACHER", f.subjectA());
		this.personas.addStudentToClass(f.schoolA(), id, userOf(STUDENT_A1));
		return id;
	}

	private UUID freshYear(Fixture f) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into academic_years (id, school_id, name, starts_on, ends_on) values (?, ?, 'Matrix year', date '2030-01-01',
				                                                                              date '2030-12-31')""", id, f.schoolA());
		return id;
	}

	/** A grade level of school A that nothing refers to, fresh per call. */
	private UUID freshGrade(Fixture f) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into grade_levels (id, school_id, name, sequence) values (?, ?, ?, "
				+ "(select coalesce(max(sequence), 0) + 1 from grade_levels where school_id = ?))", id, f.schoolA(),
				"Matrix grade " + id.toString().substring(24), f.schoolA());
		return id;
	}

	/** A subject of school A that nothing refers to, fresh per call. */
	private UUID freshSubject(Fixture f) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name) values (?, ?, ?)", id, f.schoolA(),
				"Matrix subject " + id.toString().substring(24));
		return id;
	}

	/** The URL of a period of a fresh year of school A. */
	private String periodUrl(Fixture f) {
		UUID year = freshYear(f);
		UUID period = Ids.newId();
		this.jdbc.update("""
				insert into academic_periods (id, academic_year_id, school_id, name, period_type, sequence, starts_on, ends_on)
				values (?, ?, ?, 'Matrix term', 'TERM', 1, date '2030-02-01', date '2030-03-01')""", period, year, f.schoolA());
		return SCHOOLS + f.schoolA() + "/academic-years/" + year + "/periods/" + period;
	}

	private UUID staffIdOf(Name name) {
		return this.jdbc.queryForObject("select id from school_staff where user_id = ?", UUID.class, userOf(name));
	}

	List<Case> schoolCases() {
		List<Case> cases = new ArrayList<>();
		Name[] readers = concat(READERS_OF_SCHOOL_A, SCHOOL_A_MEMBERS);
		Name[] teachingMembers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A };

		// --- academic structure: members read, school.academic.manage writes
		cases.add(school("GET academic years", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/academic-years", null, 200,
				readers));
		cases.add(school("POST academic year", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/academic-years",
				(f) -> Map.of("name", "Matrix", "startsOn", "2031-01-01", "endsOn", "2031-12-31"), 201, SCHOOL_A_MANAGERS,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET academic year", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/academic-years/" + f.yearA(), null, 200, readers));
		cases.add(school("PATCH academic year", HttpMethod.PATCH,
				(f) -> SCHOOLS + f.schoolA() + "/academic-years/" + f.yearA(), (f) -> Map.of("name", "Persona year"), 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST make year current", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/academic-years/" + f.yearA() + "/make-current", null, 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("DELETE academic year", HttpMethod.DELETE,
				(f) -> SCHOOLS + f.schoolA() + "/academic-years/" + freshYear(f), null, 204, SCHOOL_A_MANAGERS,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET periods", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/academic-years/" + f.yearA() + "/periods", null, 200, readers));
		cases.add(school("POST period", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/academic-years/" + freshYear(f) + "/periods",
				(f) -> Map.of("name", "Term 1", "periodType", "TERM", "startsOn", "2030-02-01", "endsOn", "2030-03-01"), 201,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET grade levels", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/grade-levels", null, 200,
				readers));
		cases.add(school("POST grade level", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/grade-levels",
				(f) -> Map.of("name", "Matrix grade"), 201, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET subjects", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/subjects", null, 200, readers));
		cases.add(school("POST subject", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/subjects",
				(f) -> Map.of("name", "Matrix subject"), 201, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS,
				SCHOOL_A_MEMBERS));
		cases.add(school("PATCH period", HttpMethod.PATCH, (f) -> periodUrl(f), (f) -> Map.of("name", "Renamed term"), 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("DELETE period", HttpMethod.DELETE, (f) -> periodUrl(f), null, 204, SCHOOL_A_MANAGERS,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("PATCH grade level", HttpMethod.PATCH, (f) -> SCHOOLS + f.schoolA() + "/grade-levels/" + freshGrade(f),
				(f) -> Map.of("name", "Renamed grade"), 200, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("DELETE grade level", HttpMethod.DELETE, (f) -> SCHOOLS + f.schoolA() + "/grade-levels/" + freshGrade(f), null,
				204, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("PATCH subject", HttpMethod.PATCH, (f) -> SCHOOLS + f.schoolA() + "/subjects/" + freshSubject(f),
				(f) -> Map.of("name", "Renamed subject"), 200, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("DELETE subject", HttpMethod.DELETE, (f) -> SCHOOLS + f.schoolA() + "/subjects/" + freshSubject(f), null, 204,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));

		// --- classes
		Name[] classAdmins = SCHOOL_A_MANAGERS;
		Name[] classViewers8A = concat(classAdmins, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1 });
		cases.add(school("GET classes (filtered to what the caller may see)", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/classes", null, 200, readers));
		cases.add(school("POST class", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/classes",
				(f) -> Map.of("name", "Matrix class"), 201, concat(classAdmins, SCHOOL_A_TEACHERS),
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		// M5: guardian A1 sees the class (metadata, teachers) through the link, never the roster
		Name[] classMetadataViewers8A = concat(classViewers8A, new Name[] { GUARDIAN_A1 });
		cases.add(school("GET class 8A", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/classes/" + f.class8A(), null,
				200, classMetadataViewers8A));
		cases.add(school("PATCH class 8A", HttpMethod.PATCH, (f) -> SCHOOLS + f.schoolA() + "/classes/" + f.class8A(),
				(f) -> Map.of("name", "8A"), 200, concat(classAdmins, new Name[] { TEACHER_LEAD_A }),
				new Name[] { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("POST archive class", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + freshClass(f) + "/archive", null, 200,
				concat(classAdmins, new Name[] { TEACHER_LEAD_A }), new Name[] { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("POST restore class", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + freshClass(f) + "/restore", null, 200,
				concat(classAdmins, new Name[] { TEACHER_LEAD_A }), new Name[] { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("DELETE empty class", HttpMethod.DELETE, (f) -> {
			UUID id = Ids.newId();
			this.jdbc.update("insert into classes (id, school_id, academic_year_id, name) values (?, ?, ?, 'Empty')", id,
					f.schoolA(), f.yearA());
			return SCHOOLS + f.schoolA() + "/classes/" + id;
		}, null, 204, classAdmins));

		// --- rosters
		Name[] classTeachers = concat(classAdmins, teachingMembers);
		cases.add(school("GET class students", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + f.class8A() + "/students", null, 200, classViewers8A));
		cases.add(school("POST class students", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + freshClass(f) + "/students",
				(f) -> Map.of("studentIds", List.of(this.personas.newStudent(f.schoolA(), "matrix-new"))), 200,
				classTeachers, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("DELETE class student", HttpMethod.DELETE,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + freshClass(f) + "/students/" + userOf(STUDENT_A1), null, 204,
				classTeachers, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("POST move class student", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + freshClass(f) + "/students/" + userOf(STUDENT_A1) + "/move",
				(f) -> Map.of("toClassId", freshClassWithoutStudents(f)), 204, classTeachers,
				new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("GET class teachers", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + f.class8A() + "/teachers", null, 200, classMetadataViewers8A));
		cases.add(school("POST class teacher", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + freshClass(f) + "/teachers",
				(f) -> Map.of("teacherId", this.personas.newTeacher(f.schoolA(), "matrix-co-teacher"), "role", "CO_TEACHER"),
				200,
				concat(classAdmins, new Name[] { TEACHER_LEAD_A }), new Name[] { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("DELETE class teacher (the subject teacher's own row)", HttpMethod.DELETE, (f) -> {
			UUID id = freshClass(f);
			UUID row = this.jdbc.queryForObject(
					"select id from class_teachers where class_id = ? and role = 'SUBJECT_TEACHER'", UUID.class, id);
			return SCHOOLS + f.schoolA() + "/classes/" + id + "/teachers/" + row;
		}, null, 204, concat(classAdmins, teachingMembers), new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("GET class groups", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + f.class8A() + "/groups", null, 200, classTeachers,
				new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("POST class group", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + freshClass(f) + "/groups",
				(f) -> Map.of("name", "Group", "studentIds", List.of(userOf(STUDENT_A1))), 201, classTeachers,
				new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("DELETE class group", HttpMethod.DELETE, (f) -> {
			UUID id = freshClass(f);
			UUID group = Ids.newId();
			this.jdbc.update("insert into student_groups (id, class_id, school_id, name, created_by) values (?, ?, ?, 'G', ?)",
					group, id, f.schoolA(), userOf(TEACHER_LEAD_A));
			return SCHOOLS + f.schoolA() + "/classes/" + id + "/groups/" + group;
		}, null, 204, classTeachers, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("POST class login codes", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + freshClass(f) + "/login-codes", (f) -> Map.of("type", "TEXT"),
				200, classTeachers, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("DELETE class login code", HttpMethod.DELETE, (f) -> {
			UUID id = freshClass(f);
			UUID code = Ids.newId();
			this.jdbc.update("""
					insert into student_login_codes (id, student_id, school_id, class_id, code_type, code_hash, issued_by)
					values (?, ?, ?, ?, 'TEXT', ?, ?)""", code, userOf(STUDENT_A1), f.schoolA(), id, "matrix-" + code,
					userOf(TEACHER_LEAD_A));
			return SCHOOLS + f.schoolA() + "/classes/" + id + "/login-codes/" + code;
		}, null, 204, classTeachers, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(new Case("GET my classes", HttpMethod.GET, (f) -> "/api/v1/me/classes", null,
				allow(200, EVERY_ACTIVE_PERSONA)));

		// --- staff
		Name[] colleagues = SCHOOL_A_TEACHERS;
		cases.add(school("POST staff", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/staff",
				(f) -> Map.of("phone", Personas.newPhone(), "givenName", "Matrix", "staffType", "TEACHER"), 201,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET staff", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/staff", null, 200,
				concat(SCHOOL_A_MANAGERS, colleagues), SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		cases.add(school("GET one staff member", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/staff/" + staffIdOf(TEACHER_LEAD_A), null, 200,
				concat(SCHOOL_A_MANAGERS, colleagues), SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		cases.add(school("PATCH staff", HttpMethod.PATCH,
				(f) -> SCHOOLS + f.schoolA() + "/staff/" + staffIdOf(TEACHER_OTHER_A), (f) -> Map.of("jobTitle", "Teacher"),
				200, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST deactivate staff", HttpMethod.POST, (f) -> {
			UUID teacher = this.personas.newTeacher(f.schoolA(), "matrix-leaver");
			UUID staff = this.jdbc.queryForObject("select id from school_staff where user_id = ?", UUID.class, teacher);
			return SCHOOLS + f.schoolA() + "/staff/" + staff + "/deactivate";
		}, null, 200, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));

		cases.add(school("GET school summary", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/summary", null, 200,
				concat(SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS), SCHOOL_A_MEMBERS));

		// --- roster imports: school.import.manage (administrators); members get 403, outsiders 404
		String imports = "/imports";
		Name[] importers = SCHOOL_A_MANAGERS;
		cases.add(school("GET import types", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + imports + "/types", null, 200,
				importers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET import template", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + imports + "/templates/STUDENTS?format=csv", null, 200, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET imports", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + imports, null, 200, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST import", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + imports,
				(f) -> Map.of("importType", "STUDENTS", "mediaId", importMedia(f)), 201, importers, SCHOOL_A_VISITING_ADMINS,
				SCHOOL_A_MEMBERS));
		cases.add(school("GET import", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + imports + "/" + importJob(f, "PREVIEWED"),
				null, 200, importers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET import preview", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + imports + "/" + importJob(f, "PREVIEWED") + "/preview", null, 200, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("PUT import mapping", HttpMethod.PUT,
				(f) -> SCHOOLS + f.schoolA() + imports + "/" + importJob(f, "PREVIEWED") + "/mapping",
				(f) -> Map.of("columnMapping", Map.of("given_name", 0, "father_name", 1, "date_of_birth", 2)), 200, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST import dry run", HttpMethod.POST,
				(f) -> {
					// every allowed call leaves a dry run VALIDATING until its listener ends it (the file is a fake), and a school
					// runs at most `school.imports.running-per-school` at once: start each call from none running (429 otherwise)
					awaitNoRunningImports(f);
					return SCHOOLS + f.schoolA() + imports + "/" + importJob(f, "PREVIEWED") + "/dry-run";
				}, null, 202, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET import rows", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + imports + "/" + importJob(f, "VALIDATED") + "/rows", null, 200, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST resolve import row", HttpMethod.POST, (f) -> {
			UUID job = importJob(f, "VALIDATED");
			UUID row = this.jdbc.queryForObject("select id from import_job_rows where import_job_id = ?", UUID.class, job);
			return SCHOOLS + f.schoolA() + imports + "/" + job + "/rows/" + row + "/resolve";
		}, (f) -> Map.of("resolution", "SKIP"), 200, importers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET import error report", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + imports + "/" + importJob(f, "VALIDATED") + "/error-report", null, 200, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		// the job's hash does not match its mapping: the permission passes, the state refuses (409)
		cases.add(school("POST import commit (changed since the dry run)", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + imports + "/" + importJob(f, "VALIDATED") + "/commit", null, 409, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST cancel import", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + imports + "/" + importJob(f, "PREVIEWED") + "/cancel", null, 200, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("DELETE import", HttpMethod.DELETE,
				(f) -> SCHOOLS + f.schoolA() + imports + "/" + importJob(f, "PREVIEWED"), null, 204, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET import mapping profiles", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + imports + "/mapping-profiles",
				null, 200, importers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST import mapping profile", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + imports + "/mapping-profiles",
				(f) -> Map.of("name", "Matrix " + Ids.newId(), "importType", "STUDENTS", "columnMapping",
						Map.of("given_name", "a", "father_name", "b", "date_of_birth", "c")), 201, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("PUT import mapping profile", HttpMethod.PUT,
				(f) -> SCHOOLS + f.schoolA() + imports + "/mapping-profiles/" + importProfile(f),
				(f) -> Map.of("name", "Matrix " + Ids.newId(), "columnMapping",
						Map.of("given_name", "a", "father_name", "b", "date_of_birth", "c")), 200, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("DELETE import mapping profile", HttpMethod.DELETE,
				(f) -> SCHOOLS + f.schoolA() + imports + "/mapping-profiles/" + importProfile(f), null, 204, importers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));

		// --- students
		Name[] studentsOf8A = concat(SCHOOL_A_MANAGERS, teachingMembers);
		cases.add(school("POST student (no class)", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/students",
				(f) -> Map.of("givenName", "Matrix"), 201, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST student into class 8A", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/students",
				(f) -> Map.of("givenName", "Matrix", "classId", f.class8A()), 201, studentsOf8A, new Name[] { STUDENT_A1 }));
		cases.add(school("GET students", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/students", null, 200,
				concat(SCHOOL_A_MANAGERS, colleagues), SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		cases.add(school("GET student A1", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + userOf(STUDENT_A1), null, 200,
				concat(studentsOf8A, new Name[] { STUDENT_A1, GUARDIAN_A1 })));
		cases.add(school("PATCH student A1", HttpMethod.PATCH,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + userOf(STUDENT_A1),
				(f) -> Map.of("studentNumber", "M-" + Ids.newId()), 200, SCHOOL_A_MANAGERS,
				new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1 }));
		cases.add(school("PATCH own avatar (student A1)", HttpMethod.PATCH,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + userOf(STUDENT_A1),
				(f) -> Map.of("avatarConfig", Map.of("hat", "red")), 200, concat(SCHOOL_A_MANAGERS, new Name[] { STUDENT_A1 }),
				new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }));
		cases.add(school("POST withdraw student", HttpMethod.POST, (f) -> {
			UUID student = this.personas.newStudent(f.schoolA(), "matrix-leaver");
			return SCHOOLS + f.schoolA() + "/students/" + student + "/withdraw";
		}, null, 200, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST student password (school setting is off)", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/password",
				(f) -> Map.of("password", "a-long-password"), 409, studentsOf8A, new Name[] { STUDENT_A1 }));
		cases.add(school("GET student login codes", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/login-codes", null, 200, studentsOf8A,
				new Name[] { STUDENT_A1 }));
		cases.add(school("POST revoke student login codes", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/login-codes/revoke", null, 200,
				studentsOf8A, new Name[] { STUDENT_A1 }));
		cases.addAll(guardianCases());
		cases.addAll(pointsCases());
		cases.addAll(attendanceCases());
		cases.addAll(staffAttendanceCases());
		cases.addAll(attendanceCheckinCases());
		cases.addAll(feedCases());
		cases.addAll(announcementCases());
		cases.addAll(messagingCases());
		cases.addAll(calendarCases());
		cases.addAll(translationCases());
		cases.addAll(portfolioCases());
		cases.addAll(portfolioFullCases());
		cases.addAll(timetableCases());
		cases.addAll(curriculumCases());
		cases.addAll(curriculumEditorCases());
		cases.addAll(feesCases());
		cases.addAll(assignmentCases());
		cases.addAll(gradingCases());
		cases.addAll(libraryCases());
		cases.addAll(quizCases()); // t1 quizzes (M18b)
		cases.addAll(marklistCases()); // t1 marklists (M40)
		cases.addAll(lessonPlanCases()); // t2 lesson planning (M39)
		cases.addAll(examCases()); // t1 exams (M42)
		cases.addAll(reportCardCases()); // t1 report cards (M41)
		cases.addAll(assignmentGroupCases()); // t1 assignment groups and extensions (M17c)
		cases.addAll(assignmentGradebookCases()); // t1 assignment gradebook link
		cases.addAll(examFamilyCases()); // t1 exams: a guardian's view (M42 follow-up)
		cases.addAll(lessonPlanPrintCases()); // t2 lesson planning: the PDF of a plan (M39-pdf)
		cases.addAll(schoolBillingCases()); // t5 school billing (M31)
		cases.addAll(examFollowups2Cases()); // t1 exams: the education systems of the platform banks' picker (M42 follow-up 2)
		cases.addAll(timetableGeneratorCases()); // t2 timetable generator (M38)
		return cases;
	}

	// ---- guardians and consent (M5a) ---------------------------------------------------------------

	private static final Name[] SCHOOL_A_STUDENTS_AND_ADMIN_VISITORS = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);

	/** Every active persona with a STANDARD account (not a school-managed student). */
	private static final Name[] ADULTS = java.util.Arrays.stream(EVERY_ACTIVE_PERSONA)
		.filter((n) -> !java.util.List.of(STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A, STUDENT_B1).contains(n))
		.toArray(Name[]::new);

	List<Case> guardianCases() {
		List<Case> cases = new ArrayList<>();
		Name[] inviters = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A });
		Name[] verifiers = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A });

		// --- roster privacy: guardians see their child's classes and record, never the roster or other children
		cases.add(school("GET class 7B", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/classes/" + f.class7B(), null,
				200, concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_OTHER_A, STUDENT_A2, GUARDIAN_OF_A2 })));
		cases.add(school("GET class 7B students", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + f.class7B() + "/students", null, 200,
				concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_OTHER_A, STUDENT_A2 })));
		cases.add(school("GET student A2", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/students/" + userOf(STUDENT_A2),
				null, 200, concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_OTHER_A, STUDENT_A2, GUARDIAN_OF_A2 })));

		// --- invitations
		cases.add(school("POST guardian invitation", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + freshChild(f) + "/guardian-invitations",
				(f) -> Map.of("phone", Personas.newPhone(), "relationshipType", "MOTHER"), 201, inviters));
		cases.add(school("GET guardian invitations", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + freshChild(f) + "/guardian-invitations", null, 200, inviters));
		cases.add(school("POST revoke guardian invitation", HttpMethod.POST, (f) -> {
			UUID child = freshChild(f);
			return SCHOOLS + f.schoolA() + "/guardian-invitations/" + invitation(f, child, "matrix-" + Ids.newId())
					+ "/revoke";
		}, null, 200, inviters));
		cases.add(school("POST parent codes", HttpMethod.POST, (f) -> {
			UUID classId = freshClass(f);
			UUID child = this.personas.newStudent(f.schoolA(), "matrix-coded");
			this.personas.addStudentToClass(f.schoolA(), classId, child);
			this.lastChild = child;
			return SCHOOLS + f.schoolA() + "/classes/" + classId + "/parent-codes";
		}, (f) -> Map.of("studentIds", List.of(this.lastChild)), 200, inviters, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(new Case("POST invitation preview (public)", HttpMethod.POST, (f) -> "/api/v1/invitations/preview",
				(f) -> Map.of("token", freshToken(f)), allow(200, EVERY_ACTIVE_PERSONA), 200, 200));
		cases.add(new Case("POST redeem an invitation while signed in", HttpMethod.POST,
				(f) -> "/api/v1/me/guardian-links", (f) -> Map.of("token", freshToken(f)), allow(200, ADULTS), 403));
		cases.add(new Case("GET my children", HttpMethod.GET, (f) -> "/api/v1/me/children", null,
				allow(200, EVERY_ACTIVE_PERSONA)));

		// --- verification and management
		// Lead teachers of any class of the school see the queue (filtered). "POST class" (and other tests) make the
		// subject teacher the lead of classes they create: end those rows first so the subject teacher is no lead.
		cases.add(school("GET guardian link queue", HttpMethod.GET, (f) -> {
			this.jdbc.update("""
					update class_teachers set status = 'REMOVED', left_at = now()
					where teacher_id = ? and role = 'LEAD' and status = 'ACTIVE'""", userOf(TEACHER_SUBJECT_A));
			return SCHOOLS + f.schoolA() + "/guardian-links";
		}, null, 200, concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_OTHER_A }),
				new Name[] { TEACHER_SUBJECT_A, CAMPUS_ADMIN_A, STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A }));
		cases.add(school("POST approve guardian link", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/guardian-links/" + freshLink(f, "PENDING") + "/approve", null, 200,
				verifiers, new Name[] { TEACHER_SUBJECT_A }));
		cases.add(school("POST reject guardian link", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/guardian-links/" + freshLink(f, "PENDING") + "/reject",
				(f) -> Map.of("note", "Unknown to the school"), 200, verifiers, new Name[] { TEACHER_SUBJECT_A }));
		cases.add(school("PATCH guardian link", HttpMethod.PATCH,
				(f) -> SCHOOLS + f.schoolA() + "/guardian-links/" + freshLink(f, "ACTIVE"),
				(f) -> Map.of("permissions", Map.of("canAwardPoints", false)), 200, SCHOOL_A_MANAGERS,
				new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }));
		cases.add(school("POST revoke guardian link", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/guardian-links/" + freshLink(f, "ACTIVE") + "/revoke", null, 200,
				SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }));
		cases.add(school("GET student A1 guardians", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/guardians", null, 200, inviters));
		cases.add(school("POST student guardian (created by the school)", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + freshChild(f) + "/guardians",
				(f) -> Map.of("phone", Personas.newPhone(), "name", "Matrix parent", "relationshipType", "FATHER"), 201,
				SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }));

		// --- policies
		cases.add(new Case("GET policy text (public)", HttpMethod.GET,
				(f) -> "/api/v1/policies/MEDIA_PUBLICATION?schoolId=" + f.schoolA() + "&lang=am", null,
				allow(200, EVERY_ACTIVE_PERSONA), 200, 200));
		cases.add(school("GET school policies", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/policies", null, 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_STUDENTS_AND_ADMIN_VISITORS));
		cases.add(school("POST school policy", HttpMethod.POST, (f) -> {
			removeSchoolPolicy(f);
			return SCHOOLS + f.schoolA() + "/policies";
		}, (f) -> Map.of("policyType", "ACCOUNT_PARTICIPATION", "title", "Matrix policy"), 201, SCHOOL_A_MANAGERS,
				SCHOOL_A_STUDENTS_AND_ADMIN_VISITORS));
		cases.add(school("PUT school policy", HttpMethod.PUT,
				(f) -> SCHOOLS + f.schoolA() + "/policies/" + freshSchoolPolicy(f), (f) -> Map.of("title", "Renamed"), 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_STUDENTS_AND_ADMIN_VISITORS));
		cases.add(school("POST school policy version", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/policies/" + freshSchoolPolicy(f) + "/versions",
				(f) -> Map.of("versionLabel", "v1", "languageCode", "en", "content", "Matrix text"), 201,
				SCHOOL_A_MANAGERS, SCHOOL_A_STUDENTS_AND_ADMIN_VISITORS));
		cases.add(school("PUT school policy version", HttpMethod.PUT, (f) -> {
			UUID doc = freshSchoolPolicy(f);
			return SCHOOLS + f.schoolA() + "/policies/" + doc + "/versions/" + draftVersion(doc);
		}, (f) -> Map.of("content", "Changed text"), 200, SCHOOL_A_MANAGERS, SCHOOL_A_STUDENTS_AND_ADMIN_VISITORS));
		cases.add(school("POST publish school policy version", HttpMethod.POST, (f) -> {
			UUID doc = freshSchoolPolicy(f);
			return SCHOOLS + f.schoolA() + "/policies/" + doc + "/versions/" + draftVersion(doc) + "/publish";
		}, null, 200, SCHOOL_A_MANAGERS, SCHOOL_A_STUDENTS_AND_ADMIN_VISITORS));

		// --- consent
		cases.add(new Case("GET my consents", HttpMethod.GET, (f) -> "/api/v1/me/consents", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("POST my own TERMS acceptance", HttpMethod.POST, (f) -> "/api/v1/me/consents",
				(f) -> Map.of("consentType", "TERMS", "policyVersionId", countryVersion("TERMS"), "decision", "GRANTED"),
				allow(201, ADULTS)));
		cases.add(new Case("POST consent for child A1 (guardians who may give consent)", HttpMethod.POST,
				(f) -> "/api/v1/me/consents",
				(f) -> Map.of("studentId", userOf(STUDENT_A1), "consentType", "MEDIA_PUBLICATION", "policyVersionId",
						countryVersion("MEDIA_PUBLICATION"), "decision", "GRANTED"),
				allow(201, GUARDIAN_A1), 404));
		cases.add(school("POST paper consent", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + this.personas.newStudent(f.schoolA(), "matrix-paper")
						+ "/consents",
				(f) -> Map.of("consentType", "MEDIA_PUBLICATION", "policyVersionId", countryVersion("MEDIA_PUBLICATION"),
						"decision", "DENIED", "guardianName", "Matrix grandmother", "method", "PAPER_RECORDED_BY_SCHOOL"),
				201, SCHOOL_A_MANAGERS, SCHOOL_A_STUDENTS_AND_ADMIN_VISITORS));
		cases.add(school("GET student A1 consents", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/consents", null, 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_STUDENTS_AND_ADMIN_VISITORS));
		cases.add(school("GET class 8A consent summary", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/classes/" + f.class8A() + "/consent-summary", null, 200, inviters,
				new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		return cases;
	}

	/** The child created by the last {@code url} function (for a body function of the same call). */
	private UUID lastChild;

	/** A new student of school A in a fresh class (lead TEACHER_LEAD_A, subject teacher TEACHER_SUBJECT_A). */
	private UUID freshChild(Fixture f) {
		UUID classId = freshClass(f);
		UUID child = this.personas.newStudent(f.schoolA(), "matrix-child");
		this.personas.addStudentToClass(f.schoolA(), classId, child);
		return child;
	}

	/** A live SMS invitation of school A for the child under a known token; returns the invitation id. */
	private UUID invitation(Fixture f, UUID child, String token) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into invitations (id, invitation_type, school_id, student_id, relationship_type, channel,
				                         destination_e164, token_hash, status, max_uses, invited_by, expires_at)
				values (?, 'GUARDIAN_LINK', ?, ?, 'MOTHER', 'SMS', ?, encode(sha256(convert_to(?, 'UTF8')), 'hex'), 'SENT', 1,
				        ?, now() + interval '1 day')""", id, f.schoolA(), child, Personas.newPhone(), token,
				userOf(SCHOOL_ADMIN_A));
		return id;
	}

	/** A token (43 base64url characters) of a fresh live invitation for a new student of school A. */
	private String freshToken(Fixture f) {
		String token = (Ids.newId().toString() + Ids.newId().toString()).replace("-", "").substring(0, 43);
		invitation(f, this.personas.newStudent(f.schoolA(), "matrix-invited"), token);
		return token;
	}

	private UUID freshLink(Fixture f, String status) {
		return this.personas.linkGuardian(freshChild(f), this.personas.newUser("matrix-parent").userId(), status, false);
	}

	/** Removes school A's own ACCOUNT_PARTICIPATION wording (matrix data only). */
	private void removeSchoolPolicy(Fixture f) {
		this.jdbc.update("""
				delete from policy_versions where policy_document_id in (select id from policy_documents
				  where school_id = ? and policy_type = 'ACCOUNT_PARTICIPATION')""", f.schoolA());
		this.jdbc.update("delete from policy_documents where school_id = ? and policy_type = 'ACCOUNT_PARTICIPATION'",
				f.schoolA());
	}

	private UUID freshSchoolPolicy(Fixture f) {
		removeSchoolPolicy(f);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into policy_documents (id, policy_type, school_id, title) values (?, 'ACCOUNT_PARTICIPATION', ?, 'Matrix')""",
				id, f.schoolA());
		return id;
	}

	private UUID draftVersion(UUID documentId) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into policy_versions (id, policy_document_id, version_label, language_code, content, effective_from)
				values (?, ?, 'draft', 'en', 'Draft text', now())""", id, documentId);
		return id;
	}

	/** The seeded Ethiopian English version of a policy type. */
	private UUID countryVersion(String type) {
		return this.jdbc.queryForObject("""
				select v.id from policy_versions v join policy_documents d on d.id = v.policy_document_id
				where d.policy_type = ? and d.country_code = 'ET' and d.school_id is null and v.language_code = 'en'
				  and v.version_label = '2026-11-draft'""", UUID.class, type);
	}

	/** An empty class of school A (a move target); the lead is the teacher of the fresh source class. */
	private UUID freshClassWithoutStudents(Fixture f) {
		UUID id = freshClass(f);
		this.jdbc.update("delete from class_students where class_id = ?", id);
		return id;
	}

	@Autowired
	com.nemaz.school.media.domain.ObjectStorage storage;

	private static final String IMPORT_CSV = "given_name,father_name,date_of_birth\nAbebe,Kebede,2012-05-14\n";

	/** A READY import file of school A, uploaded by its administrator, with its bytes in storage (a fresh one per call). */
	private String importMedia(Fixture f) {
		UUID id = Ids.newId();
		String key = "schools/" + f.schoolA() + "/import-file/" + id + "/original";
		this.storage.put(key, IMPORT_CSV.getBytes(java.nio.charset.StandardCharsets.UTF_8), "text/csv");
		this.jdbc.update("""
				insert into media (id, owner_id, school_id, purpose, context_type, context_id, bucket, object_key, mime_type,
				                   media_kind, size_bytes, status, original_filename)
				values (?, ?, ?, 'IMPORT_FILE', 'SCHOOL', ?, 'school-media-test', ?, 'text/csv', 'OTHER', ?, 'READY', 'matrix.csv')""",
				id, this.personas.get(SCHOOL_ADMIN_A).userId(), f.schoolA(), f.schoolA(), key, IMPORT_CSV.length());
		return id.toString();
	}

	/** Waits until no import of school A is VALIDATING or COMMITTING, so the per-school limit of running imports cannot answer 429. */
	private void awaitNoRunningImports(Fixture f) {
		org.awaitility.Awaitility.await("running imports of school A")
			.atMost(java.time.Duration.ofSeconds(30))
			.until(() -> this.jdbc.queryForObject(
					"select count(*) from import_jobs where school_id = ? and status in ('VALIDATING', 'COMMITTING')", Integer.class,
					f.schoolA()) == 0);
	}

	/** An import job of school A in the given state (a VALIDATED one has a row that is a possible duplicate). */
	private UUID importJob(Fixture f, String status) {
		UUID media = UUID.fromString(importMedia(f));
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into import_jobs (id, school_id, import_type, source_media_id, source_filename, content_fingerprint,
				                         column_mapping, headers, status, initiated_by, total_rows, progress_total, validated_hash,
				                         valid_rows, error_rows, duplicate_rows)
				values (?, ?, 'STUDENTS', ?, 'matrix.csv', repeat('a', 64), '{"given_name":0,"father_name":1,"date_of_birth":2}'::jsonb,
				        '["given_name","father_name","date_of_birth"]'::jsonb, ?, ?, 1, 1, ?, 0, 0, 1)""", id, f.schoolA(), media, status,
				this.personas.get(SCHOOL_ADMIN_A).userId(), "VALIDATED".equals(status) ? "not-the-real-hash" : null);
		if ("VALIDATED".equals(status)) {
			this.jdbc.update("""
					insert into import_job_rows (import_job_id, school_id, row_number, raw_data, normalized_data, status,
					                             duplicate_candidates)
					values (?, ?, 2, '["Abebe","Kebede","2012-05-14"]'::jsonb, '{"givenName":"Abebe"}'::jsonb, 'DUPLICATE',
					        '[{"studentId":"00000000-0000-0000-0000-000000000001"}]'::jsonb)""", id, f.schoolA());
		}
		return id;
	}

	private UUID importProfile(Fixture f) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into import_mapping_profiles (id, school_id, name, import_type, column_mapping, created_by)
				values (?, ?, ?, 'STUDENTS', '{"given_name":"a","father_name":"b","date_of_birth":"c"}'::jsonb, ?)""", id,
				f.schoolA(), "Matrix profile " + id, this.personas.get(SCHOOL_ADMIN_A).userId());
		return id;
	}

	/** An import file (a document) of school A uploaded by its administrator, SCANNING or QUARANTINED (a fresh one per call). */
	private UUID documentMedia(Fixture f, String status) {
		UUID id = Ids.newId();
		String key = "schools/" + f.schoolA() + "/import-file/" + id + "/original";
		this.jdbc.update("""
				insert into media (id, owner_id, school_id, purpose, context_type, context_id, bucket, object_key, mime_type,
				                   media_kind, size_bytes, status, original_filename, scan_started_at, scan_next_at, quarantined_at,
				                   failure_reason)
				values (?, ?, ?, 'IMPORT_FILE', 'SCHOOL', ?, 'school-media-test', ?, 'text/csv', 'OTHER', ?, ?, 'matrix.csv', now(),
				        case when ? = 'SCANNING' then now() + interval '1 day' end,
				        case when ? = 'QUARANTINED' then now() end, case when ? = 'QUARANTINED' then 'scan_infected' end)""",
				id, this.personas.get(SCHOOL_ADMIN_A).userId(), f.schoolA(), f.schoolA(), key, IMPORT_CSV.length(), status, status, status,
				status);
		return id;
	}

	/** A branding media row of school A uploaded by its administrator, in the given status (a fresh one per call). */
	private UUID brandingMedia(Fixture f, String status) {
		UUID id = Ids.newId();
		String key = "schools/" + f.schoolA() + "/branding/" + id + "/original";
		this.jdbc.update("""
				insert into media (id, owner_id, school_id, purpose, context_type, context_id, bucket, object_key, mime_type,
				                   media_kind, size_bytes, status, width, height)
				values (?, ?, ?, 'BRANDING', 'SCHOOL', ?, 'school-media-test', ?, 'image/png', 'IMAGE', 1000, ?, 100, 100)""",
				id, this.personas.get(SCHOOL_ADMIN_A).userId(), f.schoolA(), f.schoolA(), key, status);
		this.jdbc.update("""
				insert into media_variants (media_id, variant, object_key, mime_type, width, height, size_bytes)
				values (?, 'THUMB', ?, 'image/jpeg', 100, 100, 500)""", id, key.replace("original", "thumb"));
		return id;
	}

	// ---- classroom engagement (M6a) ----------------------------------------------------------------

	@Autowired
	com.nemaz.school.tenancy.SettingsService settingsService;

	/** School A's own copy of a default category (the first call makes the copy, as the API does). */
	private UUID pointCategory(Fixture f, String code) {
		try {
			this.mvc.perform(request(HttpMethod.GET, SCHOOLS + f.schoolA() + "/point-categories")
				.with(this.personas.get(SCHOOL_ADMIN_A).bearer())).andReturn();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
		return this.jdbc.queryForObject("select id from point_categories where school_id = ? and template_code = ?", UUID.class,
				f.schoolA(), code);
	}

	/** An AWARD row of student A1 in the class, written by the lead teacher (fixtures; the API path is tested elsewhere). */
	private UUID ledgerRow(Fixture f, UUID classId, UUID batch) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into point_transactions (id, school_id, student_id, context, class_id, academic_year_id, category_id, polarity,
				                                points, transaction_type, awarded_by, awarder_role, award_batch_id)
				values (?, ?, ?, 'CLASS', ?, ?, ?, 'POSITIVE', 1, 'AWARD', ?, 'TEACHER', ?)""", id, f.schoolA(), userOf(STUDENT_A1),
				classId, f.yearA(), pointCategory(f, "kindness"), userOf(TEACHER_LEAD_A), batch);
		return id;
	}

	private UUID classCategory(Fixture f, UUID classId) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into point_categories (id, school_id, class_id, name_i18n) values (?, ?, ?, '{\"en\": \"Matrix\"}')",
				id, f.schoolA(), classId);
		return id;
	}

	private UUID matrixTemplate(Fixture f, String visibility) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into classroom_activity_templates (id, school_id, owner_id, template_type, title, visibility)
				values (?, ?, ?, 'ROUTINE', 'Matrix routine', ?)""", id, f.schoolA(), userOf(TEACHER_OTHER_A), visibility);
		return id;
	}

	List<Case> pointsCases() {
		List<Case> cases = new ArrayList<>();
		String schools = SCHOOLS;
		Name[] managers = SCHOOL_A_MANAGERS;
		Name[] visitorsAndMembers = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		Name[] classTeachers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A };
		Name[] classBystanders = { STUDENT_A1, GUARDIAN_A1 };
		Name[] staffAndManagers = concat(managers, SCHOOL_A_TEACHERS);

		// --- categories
		cases.add(school("GET point categories", HttpMethod.GET, (f) -> schools + f.schoolA() + "/point-categories", null, 200,
				staffAndManagers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		cases.add(school("GET point categories of a class", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/point-categories?classId=" + freshClass(f), null, 200,
				concat(managers, classTeachers), classBystanders));
		cases.add(school("POST point category", HttpMethod.POST, (f) -> schools + f.schoolA() + "/point-categories",
				(f) -> Map.of("names", Map.of("en", "Matrix skill")), 201, managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("PATCH point category", HttpMethod.PATCH,
				(f) -> schools + f.schoolA() + "/point-categories/" + pointCategory(f, "helping"), (f) -> Map.of("sortOrder", 11),
				200, managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST class point category", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/point-categories",
				(f) -> Map.of("names", Map.of("en", "Matrix class skill")), 201, concat(managers, new Name[] { TEACHER_LEAD_A }),
				new Name[] { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("PATCH class point category", HttpMethod.PATCH, (f) -> {
			UUID classId = freshClass(f);
			return schools + f.schoolA() + "/classes/" + classId + "/point-categories/" + classCategory(f, classId);
		}, (f) -> Map.of("active", false), 200, concat(managers, new Name[] { TEACHER_LEAD_A }),
				new Name[] { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 }));

		// --- awards: teachers of the class and managers; students and guardians of the class see it and may not
		cases.add(school("POST class points award", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/points/awards",
				(f) -> Map.of("categoryId", pointCategory(f, "kindness"), "studentIds", List.of(userOf(STUDENT_A1))), 201,
				concat(managers, classTeachers), classBystanders));
		cases.add(school("POST school-wide points award", HttpMethod.POST, (f) -> schools + f.schoolA() + "/points/awards",
				(f) -> Map.of("categoryId", pointCategory(f, "kindness"), "studentIds", List.of(userOf(STUDENT_A1))), 201,
				managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		// home points: only an ACTIVE, unrestricted guardian of the child with can_award_points; everybody else is told nothing
		cases.add(new Case("GET home point categories", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/home-point-categories", null,
				allow(200, GUARDIAN_A1), 404));
		cases.add(new Case("POST home points", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/home-points",
				(f) -> Map.of("categoryId", pointCategory(f, "home_homework")), allow(201, GUARDIAN_A1), 404));

		// --- undo: the awarder (lead teacher here) and managers; another class teacher sees it and may not; the rest cannot find it
		cases.add(new Case("POST reverse a point transaction", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/points/transactions/" + ledgerRow(f, freshClass(f), null) + "/reverse", null,
				merge(allow(201, managers), allow(201, TEACHER_LEAD_A), allow(403, TEACHER_SUBJECT_A)), 404));
		cases.add(new Case("POST reverse a point batch", HttpMethod.POST, (f) -> {
			UUID classId = freshClass(f);
			UUID batch = Ids.newId();
			ledgerRow(f, classId, batch);
			ledgerRow(f, classId, batch);
			return schools + f.schoolA() + "/points/batches/" + batch + "/reverse";
		}, null, merge(allow(201, managers), allow(201, TEACHER_LEAD_A), allow(403, TEACHER_SUBJECT_A)), 404));

		// --- reads
		cases.add(school("GET class points overview", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/points", null, 200,
				concat(managers, classTeachers), classBystanders));
		cases.add(school("GET class leaderboard (off by default)", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/leaderboard", null, 403,
				concat(managers, classTeachers, new Name[] { STUDENT_A1 })));
		cases.add(school("GET class leaderboard (switched on): never for guardians", HttpMethod.GET, (f) -> {
			this.settingsService.set("engagement.leaderboard.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()),
					this.json.valueToTree(true), this.personas.platformAdmin().userId());
			return schools + f.schoolA() + "/classes/" + freshClass(f) + "/leaderboard";
		}, null, 200, concat(managers, classTeachers, new Name[] { STUDENT_A1 })));
		String studentPoints = "/students/";
		Name[] childAndFamilyAndTeachers = concat(managers, classTeachers, new Name[] { STUDENT_A1, GUARDIAN_A1 });
		cases.add(new Case("GET student points", HttpMethod.GET,
				(f) -> schools + f.schoolA() + studentPoints + userOf(STUDENT_A1) + "/points", null,
				allow(200, childAndFamilyAndTeachers), 404));
		cases.add(new Case("GET student point transactions", HttpMethod.GET,
				(f) -> schools + f.schoolA() + studentPoints + userOf(STUDENT_A1) + "/points/transactions", null,
				allow(200, childAndFamilyAndTeachers), 404));
		cases.add(new Case("GET student HOME point transactions: family only", HttpMethod.GET,
				(f) -> schools + f.schoolA() + studentPoints + userOf(STUDENT_A1) + "/points/transactions?section=HOME", null,
				merge(allow(200, STUDENT_A1, GUARDIAN_A1), allow(403, concat(managers, classTeachers))), 404));

		// --- badges
		cases.add(school("GET badges", HttpMethod.GET, (f) -> schools + f.schoolA() + "/badges", null, 200,
				concat(managers, visitorsAndMembers)));
		cases.add(school("POST badge", HttpMethod.POST, (f) -> schools + f.schoolA() + "/badges",
				(f) -> Map.of("code", "matrix_" + Ids.newId().toString().substring(24), "names", Map.of("en", "Matrix badge"),
						"criteriaType", "MANUAL"),
				201, managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("PATCH badge", HttpMethod.PATCH, (f) -> {
			pointCategory(f, "helping");
			UUID badge = this.jdbc.queryForObject("select id from badges where school_id = ? and code = 'teachers_pick'", UUID.class,
					f.schoolA());
			return schools + f.schoolA() + "/badges/" + badge;
		}, (f) -> Map.of("sortOrder", 95), 200, managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(new Case("POST manual badge", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/badges", (f) -> {
					pointCategory(f, "helping");
					return Map.of("badgeId", this.jdbc.queryForObject(
							"select id from badges where school_id = ? and code = 'teachers_pick'", UUID.class, f.schoolA()));
				}, merge(allow(200, concat(managers, classTeachers)), allow(403, STUDENT_A1, GUARDIAN_A1)), 404));

		// --- reports
		cases.add(school("GET points report of a class", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/points/report?classId=" + freshClass(f), null, 200,
				concat(managers, classTeachers), classBystanders));
		cases.add(school("GET points report of the school", HttpMethod.GET, (f) -> schools + f.schoolA() + "/points/report", null,
				200, managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET points report CSV of a class", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/points/report.csv?classId=" + freshClass(f), null, 200,
				concat(managers, classTeachers), classBystanders));
		cases.add(school("GET points report CSV of the school", HttpMethod.GET, (f) -> schools + f.schoolA() + "/points/report.csv",
				null, 200, managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));

		// --- toolkit: saved groups and activity templates
		cases.add(school("POST class group set", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/group-sets",
				(f) -> Map.of("groups", List.of(Map.of("name", "Matrix group", "studentIds", List.of(userOf(STUDENT_A1))))), 201,
				concat(managers, classTeachers), classBystanders));
		cases.add(school("PATCH class group", HttpMethod.PATCH, (f) -> {
			UUID classId = freshClass(f);
			UUID group = Ids.newId();
			this.jdbc.update("insert into student_groups (id, class_id, school_id, name, created_by) values (?, ?, ?, 'Matrix', ?)",
					group, classId, f.schoolA(), userOf(TEACHER_LEAD_A));
			return schools + f.schoolA() + "/classes/" + classId + "/groups/" + group;
		}, (f) -> Map.of("name", "Renamed"), 200, concat(managers, classTeachers), classBystanders));
		String templates = "/activity-templates";
		cases.add(school("GET activity templates", HttpMethod.GET, (f) -> schools + f.schoolA() + templates, null, 200,
				staffAndManagers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		cases.add(school("POST activity template", HttpMethod.POST, (f) -> schools + f.schoolA() + templates,
				(f) -> Map.of("templateType", "CHECKLIST", "title", "Matrix checklist"), 201, staffAndManagers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		cases.add(school("GET activity template", HttpMethod.GET,
				(f) -> schools + f.schoolA() + templates + "/" + matrixTemplate(f, "SCHOOL"), null, 200, staffAndManagers,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		cases.add(school("PATCH activity template (owner or points manager)", HttpMethod.PATCH,
				(f) -> schools + f.schoolA() + templates + "/" + matrixTemplate(f, "SCHOOL"), (f) -> Map.of("title", "Renamed"), 200,
				concat(managers, new Name[] { TEACHER_OTHER_A }),
				concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A })));
		cases.add(school("DELETE activity template (owner or points manager)", HttpMethod.DELETE,
				(f) -> schools + f.schoolA() + templates + "/" + matrixTemplate(f, "SCHOOL"), null, 204,
				concat(managers, new Name[] { TEACHER_OTHER_A }),
				concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A })));
		return cases;
	}

	// ---- attendance, absence reports and offline sync (M7a) --------------------------------------------

	private java.time.LocalDate matrixToday() {
		return java.time.LocalDate.now(java.time.ZoneId.of("Africa/Addis_Ababa"));
	}

	/** A SUBMITTED absence report of student A1 filed by guardian A1 (fixtures; the API path is tested elsewhere). */
	private UUID absenceReport(Fixture f) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into absence_reports (id, school_id, student_id, reported_by, from_date, to_date, reason_code)
				values (?, ?, ?, ?, ?, ?, 'ILLNESS')""", id, f.schoolA(), userOf(STUDENT_A1), userOf(GUARDIAN_A1),
				java.sql.Date.valueOf(matrixToday()), java.sql.Date.valueOf(matrixToday()));
		return id;
	}

	List<Case> attendanceCases() {
		List<Case> cases = new ArrayList<>();
		String schools = SCHOOLS;
		Name[] managers = SCHOOL_A_MANAGERS;
		Name[] classTeachers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A };
		Name[] classBystanders = { STUDENT_A1, GUARDIAN_A1 };

		// --- rolls: the class's teachers and attendance managers; children and guardians who see the class may not; the rest cannot find it
		cases.add(school("GET class roll", HttpMethod.GET, (f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/attendance",
				null, 200, concat(managers, classTeachers), classBystanders));
		cases.add(school("PUT class roll", HttpMethod.PUT, (f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/attendance",
				(f) -> Map.of("date", matrixToday().toString(), "markAllPresent", true), 200, concat(managers, classTeachers),
				classBystanders));

		// --- a student's history: the child, their guardians, their teachers and attendance readers; nobody else is told the child exists
		cases.add(new Case("GET student attendance history", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/attendance", null,
				allow(200, concat(managers, classTeachers, classBystanders)), 404));

		// --- dashboard and reports
		cases.add(school("GET attendance dashboard", HttpMethod.GET, (f) -> schools + f.schoolA() + "/attendance/dashboard", null,
				200, concat(managers, SCHOOL_A_TEACHERS), SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		// my lessons (M7d with M37): about the caller only, so every member of the school (and whoever holds school.read) gets an
		// answer (an empty list for whoever teaches nothing); guardians are not members of the school and, like everybody else, cannot find it
		cases.add(school("GET attendance my lessons", HttpMethod.GET, (f) -> schools + f.schoolA() + "/attendance/my-lessons", null, 200,
				concat(managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS)));
		cases.add(school("GET attendance report of the school", HttpMethod.GET, (f) -> schools + f.schoolA() + "/attendance/report",
				null, 200, managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET attendance report of a class", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/attendance/report?classId=" + freshClass(f), null, 200,
				concat(managers, classTeachers), classBystanders));
		cases.add(school("GET attendance report CSV of the school", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/attendance/report.csv", null, 200, managers, SCHOOL_A_VISITING_ADMINS,
				SCHOOL_A_MEMBERS));
		cases.add(school("GET attendance report CSV of a class", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/attendance/report.csv?classId=" + freshClass(f), null, 200,
				concat(managers, classTeachers), classBystanders));

		// --- per-period summary (M7d): the same people as the daily summary
		cases.add(school("GET attendance period report of the school", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/attendance/period-report", null, 200, managers, SCHOOL_A_VISITING_ADMINS,
				SCHOOL_A_MEMBERS));
		cases.add(school("GET attendance period report of a class", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/attendance/period-report?classId=" + freshClass(f), null, 200,
				concat(managers, classTeachers), classBystanders));
		cases.add(school("GET attendance period report CSV of the school", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/attendance/period-report.csv", null, 200, managers, SCHOOL_A_VISITING_ADMINS,
				SCHOOL_A_MEMBERS));
		cases.add(school("GET attendance period report CSV of a class", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/attendance/period-report.csv?classId=" + freshClass(f), null, 200,
				concat(managers, classTeachers), classBystanders));

		// --- absence reports: only the child's own guardian files; the student's teachers and attendance managers decide
		cases.add(new Case("POST absence report", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/absence-reports",
				(f) -> Map.of("fromDate", matrixToday().toString(), "toDate", matrixToday().plusDays(1).toString(), "reasonCode",
						"ILLNESS", "note", "matrix"),
				allow(201, GUARDIAN_A1), 404));
		cases.add(new Case("GET student absence reports", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/absence-reports", null,
				allow(200, concat(managers, classTeachers, new Name[] { GUARDIAN_A1 })), 404));
		cases.add(school("GET class absence reports", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/absence-reports", null, 200,
				concat(managers, classTeachers), classBystanders));
		for (String verb : List.of("acknowledge", "decline")) {
			cases.add(new Case("POST " + verb + " absence report", HttpMethod.POST,
					(f) -> schools + f.schoolA() + "/absence-reports/" + absenceReport(f) + "/" + verb, null,
					merge(allow(200, concat(managers, classTeachers)), allow(403, GUARDIAN_A1)), 404));
		}
		cases.add(new Case("POST cancel absence report", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/absence-reports/" + absenceReport(f) + "/cancel", null,
				merge(allow(200, GUARDIAN_A1), allow(403, concat(managers, classTeachers))), 404));

		// --- sync: open to every signed-in user; each operation is authorized as its online endpoint (SyncApiTest)
		cases.add(new Case("POST sync", HttpMethod.POST, (f) -> "/api/v1/sync", (f) -> Map.of("operations", List.of()),
				allow(200, EVERY_ACTIVE_PERSONA)));
		return cases;
	}

	// ---- staff attendance (M7d) ---------------------------------------------------------------------------

	/** Staff attendance is off by default: the matrix switches it on for school A (the afterEach clears the settings). */
	private String staffBase(Fixture f) {
		this.settingsService.set("attendance.staff.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()),
				this.json.valueToTree(true), this.personas.platformAdmin().userId());
		return SCHOOLS + f.schoolA() + "/staff-attendance";
	}

	private static final java.util.concurrent.atomic.AtomicInteger STAFF_DAY = new java.util.concurrent.atomic.AtomicInteger();

	/** A record of the staff member (fixtures; the API path is tested in StaffAttendanceApiTest), on a day nobody else uses. */
	private UUID staffRecord(Fixture f, Name staff) {
		UUID id = Ids.newId();
		UUID staffId = this.jdbc.queryForObject("select id from school_staff where school_id = ? and user_id = ?", UUID.class,
				f.schoolA(), userOf(staff));
		java.time.LocalDate date = java.time.LocalDate.of(2000, 1, 1).plusDays(STAFF_DAY.incrementAndGet());
		this.jdbc.update("""
				insert into staff_attendance_records (id, school_id, staff_id, attendance_date, status, recorded_by)
				values (?, ?, ?, ?, 'LATE', ?)""", id, f.schoolA(), staffId, java.sql.Date.valueOf(date), userOf(SCHOOL_ADMIN_A));
		return id;
	}

	List<Case> staffAttendanceCases() {
		List<Case> cases = new ArrayList<>();
		Name[] managers = SCHOOL_A_MANAGERS;
		// The permission holders; every other member of the school gets 403 (a teacher is a staff member and nothing more), people
		// who cannot see the school 404.
		Name[] members = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		cases.add(school("GET staff attendance day", HttpMethod.GET,
				(f) -> staffBase(f) + "/days/" + matrixToday().minusDays(1), null, 200, managers, members));
		cases.add(school("PUT staff attendance day", HttpMethod.PUT,
				(f) -> staffBase(f) + "/days/" + matrixToday().minusDays(1), (f) -> Map.of("markRestPresent", true), 200, managers,
				members));
		cases.add(school("GET staff attendance records", HttpMethod.GET, (f) -> staffBase(f) + "/records", null, 200, managers,
				members));
		// Own records: any ACTIVE staff member of the school; students, administrators who are not staff and the campus
		// administrator have none (403); everybody else cannot see the school.
		cases.add(school("GET my staff attendance", HttpMethod.GET, (f) -> staffBase(f) + "/me", null, 200, SCHOOL_A_TEACHERS,
				managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS));
		// One record: the permission holders and the staff member it belongs to; for everybody else, a colleague included, it
		// does not exist.
		cases.add(new Case("GET staff attendance record", HttpMethod.GET,
				(f) -> staffBase(f) + "/records/" + staffRecord(f, TEACHER_LEAD_A), null,
				allow(200, concat(managers, new Name[] { TEACHER_LEAD_A })), 404));
		cases.add(school("POST staff attendance correction", HttpMethod.POST,
				(f) -> staffBase(f) + "/records/" + staffRecord(f, TEACHER_LEAD_A) + "/corrections",
				(f) -> Map.of("status", "ABSENT", "reason", "matrix", "expectedVersion", 0), 201, managers, members));
		for (String report : List.of("/reports/daily", "/reports/daily.csv", "/reports/monthly", "/reports/monthly.csv")) {
			cases.add(school("GET staff attendance " + report.substring(9), HttpMethod.GET, (f) -> staffBase(f) + report, null, 200,
					managers, members));
		}
		return cases;
	}

	// ---- attendance QR check-in (M7e) ---------------------------------------------------------------------

	private UUID lastQrSession;

	/** The QR methods on for school A (the afterEach clears the settings) and staff attendance on. */
	private void qrOn(Fixture f) {
		this.settingsService.set("attendance.methods.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()),
				this.json.valueToTree(List.of("MANUAL", "QR_ROTATING", "QR_STATIC")), this.personas.platformAdmin().userId());
		this.settingsService.set("attendance.staff.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()),
				this.json.valueToTree(true), this.personas.platformAdmin().userId());
	}

	/** A student of a fresh class that TEACHER_LEAD_A leads (fixtures; the API paths are tested in the attendance package). */
	private UUID cardStudent(Fixture f) {
		UUID classId = freshClass(f);
		UUID student = this.personas.newStudent(f.schoolA(), "matrix-card");
		this.personas.addStudentToClass(f.schoolA(), classId, student);
		return student;
	}

	private void liveCredential(Fixture f, UUID student, UUID staff) {
		this.jdbc.update("""
				insert into attendance_credentials (id, school_id, student_id, staff_id, token_hash, key_id, issued_by, issued_at, expires_at)
				values (?, ?, ?, ?, ?, 't1', ?, now(), now() + interval '30 days')""", Ids.newId(), f.schoolA(), student, staff,
				"matrix" + Ids.newId(), userOf(SCHOOL_ADMIN_A));
	}

	private UUID freshStaff(Fixture f) {
		UUID teacher = this.personas.newTeacher(f.schoolA(), "matrix-staff");
		return this.jdbc.queryForObject("select id from school_staff where user_id = ?", UUID.class, teacher);
	}

	/** An OPEN rotating session of the class (or, without a class, of the staff of school A), valid now. */
	private UUID qrSession(Fixture f, UUID classId) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into attendance_qr_sessions (id, school_id, subject_kind, class_id, attendance_date, slot, opened_by, opens_at,
				                                    closes_at, rotation_s)
				values (?, ?, ?, ?, ?, ?, ?, now() - interval '1 minute', now() + interval '1 hour', 30)""", id, f.schoolA(),
				(classId != null) ? "STUDENT" : "STAFF", classId, java.sql.Date.valueOf(matrixToday()), (classId != null) ? "DAY" : null,
				userOf((classId != null) ? TEACHER_LEAD_A : SCHOOL_ADMIN_A));
		this.lastQrSession = id;
		return id;
	}

	/** A session of a fresh class with an accepted check-in of student A1 (a mark that nobody has changed). */
	private String qrEntry(Fixture f) {
		UUID classId = freshClass(f);
		UUID session = qrSession(f, classId);
		UUID roll = Ids.newId();
		UUID checkin = Ids.newId();
		this.jdbc.update("""
				insert into attendance_sessions (id, school_id, class_id, attendance_date, slot, taken_by, taken_at)
				values (?, ?, ?, ?, 'DAY', ?, now())""", roll, f.schoolA(), classId, java.sql.Date.valueOf(matrixToday()), userOf(TEACHER_LEAD_A));
		this.jdbc.update("""
				insert into attendance_checkins (id, school_id, subject_type, student_id, class_id, attendance_date, slot, attendance_session_id,
				                                 method, scanner_user_id, qr_session_id, result, marked_status, checked_in_at)
				values (?, ?, 'STUDENT', ?, ?, ?, 'DAY', ?, 'QR_ROTATING', ?, ?, 'ACCEPTED', 'PRESENT', now())""", checkin, f.schoolA(),
				userOf(STUDENT_A1), classId, java.sql.Date.valueOf(matrixToday()), roll, userOf(STUDENT_A1), session);
		this.jdbc.update("""
				insert into attendance_records (id, attendance_session_id, school_id, class_id, attendance_date, student_id, status, recorded_by,
				                                recorded_at, source, checkin_id)
				values (?, ?, ?, ?, ?, ?, 'PRESENT', ?, now(), 'QR_ROTATING', ?)""", Ids.newId(), roll, f.schoolA(), classId,
				java.sql.Date.valueOf(matrixToday()), userOf(STUDENT_A1), userOf(STUDENT_A1), checkin);
		return SCHOOLS + f.schoolA() + "/attendance/qr-sessions/" + session + "/check-ins/" + checkin;
	}

	private static String currentQrCode(UUID session) {
		return com.nemaz.school.attendance.QrTestSupport.code(session, java.time.Instant.now().getEpochSecond() / 30);
	}

	List<Case> attendanceCheckinCases() {
		List<Case> cases = new ArrayList<>();
		String schools = SCHOOLS;
		Name[] managers = SCHOOL_A_MANAGERS;
		Name[] classTeachers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A };
		Name[] classBystanders = { STUDENT_A1, GUARDIAN_A1 };
		Name[] visitingOrMember = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		Name[] everyoneWhoSeesTheSchool = concat(managers, visitingOrMember);

		// --- which methods are on: every member of the school; guardians and outsiders are not told
		cases.add(school("GET attendance methods", HttpMethod.GET, (f) -> schools + f.schoolA() + "/attendance/methods", null, 200,
				everyoneWhoSeesTheSchool));

		// --- student credentials: the credential managers and the LEAD of the student's class; every other member 403, before anything is said about the student
		Name[] cardIssuers = concat(managers, new Name[] { TEACHER_LEAD_A });
		Name[] cardRefused = concat(SCHOOL_A_VISITING_ADMINS, new Name[] { TEACHER_SUBJECT_A, TEACHER_OTHER_A }, SCHOOL_A_STUDENTS);
		cases.add(school("POST issue student attendance credential", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/students/" + cardStudent(f) + "/attendance-credentials", null, 201, cardIssuers, cardRefused));
		cases.add(school("POST reissue student attendance credential", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/students/" + cardStudent(f) + "/attendance-credentials/reissue", null, 201, cardIssuers,
				cardRefused));
		cases.add(school("POST revoke student attendance credential", HttpMethod.POST, (f) -> {
			UUID student = cardStudent(f);
			liveCredential(f, student, null);
			return schools + f.schoolA() + "/students/" + student + "/attendance-credentials/revoke";
		}, (f) -> Map.of("reason", "LOST"), 200, cardIssuers, cardRefused));
		cases.add(school("GET student attendance credentials", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/students/" + cardStudent(f) + "/attendance-credentials", null, 200, cardIssuers, cardRefused));

		// --- staff credentials: the credential managers only
		Name[] staffCardRefused = visitingOrMember;
		cases.add(school("POST issue staff attendance credential", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/staff/" + freshStaff(f) + "/attendance-credentials", null, 201, managers, staffCardRefused));
		cases.add(school("POST reissue staff attendance credential", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/staff/" + freshStaff(f) + "/attendance-credentials/reissue", null, 201, managers, staffCardRefused));
		cases.add(school("POST revoke staff attendance credential", HttpMethod.POST, (f) -> {
			UUID staff = freshStaff(f);
			liveCredential(f, null, staff);
			return schools + f.schoolA() + "/staff/" + staff + "/attendance-credentials/revoke";
		}, (f) -> Map.of("reason", "LOST"), 200, managers, staffCardRefused));
		cases.add(school("GET staff attendance credentials", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/staff/" + freshStaff(f) + "/attendance-credentials", null, 200, managers, staffCardRefused));

		// --- the class sheet and the school's list
		cases.add(school("POST class attendance credential sheet", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/attendance-credentials", null, 200, cardIssuers,
				new Name[] { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("GET school attendance credentials", HttpMethod.GET, (f) -> schools + f.schoolA() + "/attendance/credentials", null, 200,
				managers, visitingOrMember));

		// --- a class's rotating code: the people who take the roll (the guardian is no member of the school: 404)
		cases.add(school("POST open class QR session", HttpMethod.POST, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/classes/" + freshClass(f) + "/attendance/qr-sessions";
		}, (f) -> Map.of(), 201, concat(managers, classTeachers), classBystanders));
		Name[] runners = concat(managers, classTeachers);
		cases.add(school("GET class QR session", HttpMethod.GET, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/attendance/qr-sessions/" + qrSession(f, freshClass(f));
		}, null, 200, runners, new Name[] { STUDENT_A1 }));
		cases.add(school("GET class QR session codes", HttpMethod.GET, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/attendance/qr-sessions/" + qrSession(f, freshClass(f)) + "/codes";
		}, null, 200, runners, new Name[] { STUDENT_A1 }));
		cases.add(school("POST close class QR session", HttpMethod.POST, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/attendance/qr-sessions/" + qrSession(f, freshClass(f)) + "/close";
		}, null, 200, runners, new Name[] { STUDENT_A1 }));
		cases.add(school("DELETE class QR check-in", HttpMethod.DELETE, (f) -> {
			qrOn(f);
			return qrEntry(f);
		}, null, 200, runners, new Name[] { STUDENT_A1 }));

		// --- the student's own check-in: students of the class get in (200), other students of the school are logged as not enrolled (409), everybody else is refused
		cases.add(new Case("POST check in to a class QR session", HttpMethod.POST, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/attendance/qr-sessions/" + qrSession(f, freshClass(f)) + "/check-ins";
		}, (f) -> Map.of("code", currentQrCode(this.lastQrSession)),
				merge(allow(200, STUDENT_A1), allow(409, STUDENT_A2, STUDENT_FORMER_A),
						allow(403, concat(managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_TEACHERS))),
				404));

		// --- the teacher scans a card: the people who take the roll (an unknown card is answered 409 REJECTED_INVALID)
		cases.add(school("POST scan a student card", HttpMethod.POST, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/classes/" + freshClass(f) + "/attendance/scans";
		}, (f) -> Map.of("token", "AAAAAAAAAAAAAAAAAAAAAA"), 409, concat(managers, classTeachers), classBystanders));

		// --- staff: the managers run the code and scan the cards; every staff member checks in
		cases.add(school("POST open staff QR session", HttpMethod.POST, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/staff-attendance/qr-sessions";
		}, (f) -> Map.of(), 201, managers, visitingOrMember));
		cases.add(school("GET staff QR session", HttpMethod.GET, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/attendance/qr-sessions/" + qrSession(f, null);
		}, null, 200, managers, visitingOrMember));
		cases.add(school("GET staff QR session codes", HttpMethod.GET, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/attendance/qr-sessions/" + qrSession(f, null) + "/codes";
		}, null, 200, managers, visitingOrMember));
		cases.add(school("POST close staff QR session", HttpMethod.POST, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/attendance/qr-sessions/" + qrSession(f, null) + "/close";
		}, null, 200, managers, visitingOrMember));
		cases.add(school("POST scan a staff card", HttpMethod.POST, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/staff-attendance/scans";
		}, (f) -> Map.of("token", "AAAAAAAAAAAAAAAAAAAAAA"), 409, managers, visitingOrMember));
		cases.add(new Case("POST check in to a staff QR session", HttpMethod.POST, (f) -> {
			qrOn(f);
			return schools + f.schoolA() + "/attendance/qr-sessions/" + qrSession(f, null) + "/check-ins";
		}, (f) -> Map.of("code", currentQrCode(this.lastQrSession)),
				merge(allow(200, SCHOOL_A_TEACHERS), allow(403, concat(managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS))), 404));
		return cases;
	}

	// ---- school communications centre: announcements (M10a) -----------------------------------------------

	/** A row of the communications centre as the fixtures need it (the API paths are tested in the communications package). */
	private UUID announcementRow(Fixture f, String status, boolean acknowledgement) {
		UUID id = Ids.newId();
		boolean published = "PUBLISHED".equals(status);
		boolean scheduled = "SCHEDULED".equals(status);
		this.jdbc.update("""
				insert into announcements (id, school_id, author_id, title, body, status, published_at, scheduled_for,
				                           announcement_type, requires_acknowledgement, recipient_count, authored_as)
				values (?, ?, ?, 'Matrix', 'Matrix body', ?, ?, ?, ?, ?, ?, 'TEACHER')""", id, f.schoolA(), userOf(TEACHER_LEAD_A),
				status, published ? new java.sql.Timestamp(System.currentTimeMillis()) : null,
				scheduled ? new java.sql.Timestamp(System.currentTimeMillis() + 100L * 86_400_000L) : null,
				acknowledgement ? "IMPORTANT" : "NORMAL", acknowledgement, published ? 1 : null);
		this.jdbc.update("""
				insert into announcement_audiences (announcement_id, audience_type, class_id, recipient_roles)
				values (?, 'CLASS', ?, '{GUARDIAN}')""", id, f.class8A());
		if (published) {
			this.jdbc.update("""
					insert into announcement_recipients (announcement_id, school_id, user_id, recipient_role, via_student_id, notified_at)
					values (?, ?, ?, 'GUARDIAN', ?, now())""", id, f.schoolA(), userOf(GUARDIAN_A1), userOf(STUDENT_A1));
		}
		return id;
	}

	List<Case> announcementCases() {
		List<Case> cases = new ArrayList<>();
		String base = "/announcements";
		// who sees school A at all: members, administrators, and guardians with an ACTIVE link to one of its students
		Name[] sees = concat(READERS_OF_SCHOOL_A, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 });
		// the author (lead of 8A) and the school's announcement managers act on an announcement; its recipient reads it
		Name[] acts = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A });
		Name[] reads = concat(acts, new Name[] { GUARDIAN_A1 });
		Name[] readerOnly = { GUARDIAN_A1 };
		String schools = SCHOOLS;

		// --- composing: managers, the class's lead teacher; the class's other people see the class but may not announce to it
		cases.add(school("POST announcement to a class", HttpMethod.POST, (f) -> schools + f.schoolA() + base,
				(f) -> Map.of("title", "Matrix", "body", "Matrix body", "audiences", List.of(Map.of("type", "CLASS", "classId", f.class8A()))),
				201, acts, new Name[] { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("POST school-wide announcement", HttpMethod.POST, (f) -> schools + f.schoolA() + base,
				(f) -> Map.of("title", "Matrix", "body", "Matrix body", "audiences", List.of(Map.of("type", "SCHOOL"))), 201,
				SCHOOL_A_MANAGERS, concat(new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, TEACHER_OTHER_A, STUDENT_A1, STUDENT_A2,
						STUDENT_FORMER_A, GUARDIAN_A1, GUARDIAN_OF_A2 }, SCHOOL_A_VISITING_ADMINS)));
		cases.add(school("POST urgent announcement needs the urgent permission", HttpMethod.POST, (f) -> schools + f.schoolA() + base,
				(f) -> Map.of("title", "Matrix", "body", "Matrix body", "type", "URGENT", "audiences",
						List.of(Map.of("type", "CLASS", "classId", f.class8A()))),
				201, SCHOOL_A_MANAGERS, concat(SCHOOL_A_MEMBERS, SCHOOL_A_VISITING_ADMINS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 })));
		cases.add(school("GET announcement capabilities", HttpMethod.GET, (f) -> schools + f.schoolA() + base + "/capabilities", null, 200,
				sees));
		cases.add(school("GET authored announcements", HttpMethod.GET, (f) -> schools + f.schoolA() + base + "/authored", null, 200,
				sees));
		cases.add(school("GET school announcements", HttpMethod.GET, (f) -> schools + f.schoolA() + base, null, 200, sees));

		// --- the caller's own side: every signed-in user
		cases.add(new Case("GET my announcements", HttpMethod.GET, (f) -> "/api/v1/me/announcements", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET my announcement summary", HttpMethod.GET, (f) -> "/api/v1/me/announcements/summary", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET my communication channels", HttpMethod.GET, (f) -> "/api/v1/me/communication-channels", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("PUT my communication channels", HttpMethod.PUT, (f) -> "/api/v1/me/communication-channels",
				(f) -> Map.of("email", true), allow(200, EVERY_ACTIVE_PERSONA)));

		// --- one published announcement
		cases.add(school("GET announcement (published)", HttpMethod.GET,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", false), null, 200, reads));
		cases.add(school("GET announcement (draft: author and managers only)", HttpMethod.GET,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "DRAFT", false), null, 200, acts));
		cases.add(school("PATCH announcement (author and managers)", HttpMethod.PATCH,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", false),
				(f) -> Map.of("title", "Edited", "material", false), 200, acts, readerOnly));
		cases.add(school("DELETE draft announcement", HttpMethod.DELETE,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "DRAFT", false), null, 204, acts));
		cases.add(school("GET announcement audience preview", HttpMethod.GET,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "DRAFT", false) + "/preview", null, 200, acts));
		cases.add(school("POST publish announcement", HttpMethod.POST,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "DRAFT", false) + "/publish", null, 200, acts));
		cases.add(school("POST schedule announcement", HttpMethod.POST,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "DRAFT", false) + "/schedule",
				(f) -> Map.of("scheduledFor", java.time.Instant.now().plus(java.time.Duration.ofDays(100)).toString()), 200, acts));
		cases.add(school("POST unschedule announcement", HttpMethod.POST,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "SCHEDULED", false) + "/unschedule", null, 200, acts));
		cases.add(school("POST withdraw announcement", HttpMethod.POST,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", false) + "/withdraw",
				(f) -> Map.of("reason", "Matrix"), 200, acts, readerOnly));
		cases.add(school("GET announcement revisions", HttpMethod.GET,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", false) + "/revisions", null, 200, acts,
				readerOnly));

		// --- reading and acknowledging: whoever may read it
		cases.add(school("POST mark announcement read", HttpMethod.POST,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", false) + "/read", null, 204, reads));
		cases.add(school("POST acknowledge announcement", HttpMethod.POST,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", true) + "/acknowledge", null, 200, reads));

		// --- the delivery report: the author and managers (a recipient may read the announcement, not its report)
		cases.add(school("GET announcement report", HttpMethod.GET,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", false) + "/report", null, 200, acts,
				readerOnly));
		cases.add(school("GET announcement report recipients", HttpMethod.GET,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", false) + "/report/recipients", null, 200,
				acts, readerOnly));
		cases.add(school("GET announcement report CSV", HttpMethod.GET,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", false) + "/report.csv", null, 200, acts,
				readerOnly));
		cases.add(school("POST remind the unacknowledged", HttpMethod.POST,
				(f) -> schools + f.schoolA() + base + "/" + announcementRow(f, "PUBLISHED", true) + "/remind", null, 200, acts,
				readerOnly));
		return cases;
	}

	// ---- calendar and events (M11a) ---------------------------------------------------------------------------

	/** A native event row as the fixtures need it (the API paths are tested in the calendar package). */
	private UUID calendarRow(Fixture f, String scope, UUID classId, UUID owner, boolean cancelled, boolean rsvp, String rule) {
		UUID id = Ids.newId();
		boolean personal = "PERSONAL".equals(scope);
		boolean meeting = "INVITEES".equals(scope);
		java.sql.Timestamp start = new java.sql.Timestamp((rule != null) ? java.time.Instant.parse("2027-03-01T06:00:00Z").toEpochMilli()
				: System.currentTimeMillis() + 5L * 86_400_000L);
		this.jdbc.update("""
				insert into events (id, scope_type, school_id, class_id, owner_id, event_type, title, start_at, end_at, timezone,
				                    recurrence_rule, rsvp_enabled, regarding_student_id, status, cancelled_at, created_by)
				values (?, ?, ?, ?, ?, ?, 'Matrix', ?, ?, 'Africa/Addis_Ababa', ?, ?, ?, ?, ?, ?)""", id, scope,
				personal ? null : f.schoolA(), classId, personal ? owner : null,
				meeting ? "PARENT_MEETING" : ("CLASS".equals(scope) ? "CLASS_EVENT" : (personal ? "OTHER" : "SCHOOL_EVENT")), start,
				new java.sql.Timestamp(start.getTime() + 3_600_000L), rule, rsvp || meeting,
				meeting ? userOf(STUDENT_A1) : null, cancelled ? "CANCELLED" : "SCHEDULED",
				cancelled ? new java.sql.Timestamp(System.currentTimeMillis()) : null, owner);
		if (meeting) {
			this.jdbc.update("insert into event_participants (event_id, user_id, role) values (?, ?, 'ORGANIZER')", id, owner);
			this.jdbc.update("insert into event_participants (event_id, user_id, role, rsvp_status) values (?, ?, 'ATTENDEE', 'PENDING')", id,
					userOf(GUARDIAN_A1));
		}
		return id;
	}

	// ---- student portfolios (M12a) ------------------------------------------------------------------------------

	/** Portfolios are part of SCHOOL_BASIC and up: school A gets that plan for the portfolio cases (removed after the run). */
	private boolean portfolioPlanAdded;

	private void ensurePortfolioPlan(Fixture f) {
		boolean has = this.jdbc.queryForObject("select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class,
				f.schoolA());
		if (!has) {
			this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", f.schoolA());
			this.portfolioPlanAdded = true;
		}
		// students add items only where a school turned it on (the seed default is off); removed with every setting after the run
		this.jdbc.update("insert into settings (key, scope_type, school_id, value) select 'portfolio.student_create.enabled', 'SCHOOL', ?, 'true'::jsonb "
				+ "where not exists (select 1 from settings where key = 'portfolio.student_create.enabled' and scope_type = 'SCHOOL' and school_id = ?)",
				f.schoolA(), f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	/** A fresh item of student A1 in class 8A (subject Mathematics, which the subject teacher reviews). */
	private UUID pfItem(Fixture f, String status, String visibility) {
		ensurePortfolioPlan(f);
		UUID student = userOf(STUDENT_A1);
		UUID portfolio = this.jdbc.query("select id from portfolios where student_id = ? and school_id = ?", (rs, i) -> rs.getObject(1, UUID.class),
				student, f.schoolA()).stream().findFirst().orElse(null);
		if (portfolio == null) {
			portfolio = Ids.newId();
			this.jdbc.update("insert into portfolios (id, student_id, school_id) values (?, ?, ?)", portfolio, student, f.schoolA());
		}
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into portfolio_items (id, portfolio_id, school_id, student_id, class_id, subject_id, created_by, item_type, title,
				  text_content, work_date, status, visibility, submitted_at, archived_at)
				values (?, ?, ?, ?, ?, ?, ?, 'TEXT', 'Matrix item', 'text', current_date, ?, ?, case when ? = 'DRAFT' then null else now() end,
				  case when ? = 'ARCHIVED' then now() end)""", id, portfolio, f.schoolA(), student, f.class8A(), f.subjectA(), student, status,
				visibility, status, status);
		return id;
	}

	private UUID pfComment(UUID item, Name author, String role) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into portfolio_comments (id, item_id, school_id, author_id, author_role, body) "
				+ "select ?, i.id, i.school_id, ?, ?, 'matrix comment' from portfolio_items i where i.id = ?", id, userOf(author), role, item);
		return id;
	}

	List<Case> portfolioCases() {
		List<Case> cases = new ArrayList<>();
		String items = SCHOOLS;
		Name[] sees = concat(READERS_OF_SCHOOL_A, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 });
		// reviewers of an item of class 8A (subject Mathematics): its lead, the Maths subject teacher, and the administrators who
		// hold school.portfolios.review over school A; the campus administrator does not (class 8A has no campus)
		Name[] reviewers = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A });
		Name[] student = { STUDENT_A1 };
		Name[] writer = concat(reviewers, student);
		Name[] students = { STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A };

		// --- writing: students about their own work, teachers by quick capture
		cases.add(school("POST create portfolio item (students of the school only)", HttpMethod.POST, (f) -> {
			ensurePortfolioPlan(f);
			return items + f.schoolA() + "/portfolio/items";
		}, (f) -> Map.of("itemType", "TEXT", "title", "Matrix", "textContent", "x"), 201, students, minus(sees, students)));
		cases.add(school("POST quick-capture a portfolio item (the class's teachers)", HttpMethod.POST, (f) -> {
			ensurePortfolioPlan(f);
			return items + f.schoolA() + "/classes/" + f.class8A() + "/portfolio/quick-capture";
		}, (f) -> Map.of("studentId", userOf(STUDENT_A1), "itemType", "TEXT", "title", "Matrix", "textContent", "x"), 201,
				new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A },
				new Name[] { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A, STUDENT_A1, GUARDIAN_A1 }));
		cases.add(new Case("POST upload for a portfolio (students and teachers of the school)", HttpMethod.POST, (f) -> {
			ensurePortfolioPlan(f);
			return "/api/v1/media/uploads";
		}, (f) -> Map.of("purpose", "PORTFOLIO", "filename", "work.jpg", "mimeType", "image/jpeg", "sizeBytes", 1000, "context",
				Map.of("type", "SCHOOL", "id", f.schoolA())), allow(201, STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A, TEACHER_LEAD_A, TEACHER_SUBJECT_A,
						TEACHER_OTHER_A)));
		cases.add(school("PATCH a draft (its student only; a draft is invisible to everybody else)", HttpMethod.PATCH,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "DRAFT", "GUARDIANS"), (f) -> Map.of("title", "Edited"), 200, student));
		cases.add(school("POST submit a draft", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "DRAFT", "GUARDIANS") + "/submit", null, 200, student));
		cases.add(school("DELETE a submitted item (its student or a reviewer)", HttpMethod.DELETE,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "SUBMITTED", "GUARDIANS"), null, 204, writer));

		// --- the review workflow
		cases.add(school("POST review a submitted item (reviewers)", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "SUBMITTED", "GUARDIANS") + "/review",
				(f) -> Map.of("decision", "APPROVE"), 200, reviewers, student));
		cases.add(school("POST archive an approved item (its student or a reviewer)", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "APPROVED", "GUARDIANS") + "/archive", (f) -> Map.of(), 200, writer,
				new Name[] { GUARDIAN_A1 }));
		cases.add(school("POST unarchive (reviewers)", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "ARCHIVED", "GUARDIANS") + "/unarchive", (f) -> Map.of(), 200, reviewers,
				student));
		cases.add(school("PUT feature an approved item (reviewers)", HttpMethod.PUT,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "APPROVED", "GUARDIANS") + "/featured", null, 200, reviewers,
				new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("DELETE the featured mark (reviewers)", HttpMethod.DELETE,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "APPROVED", "GUARDIANS") + "/featured", null, 200, reviewers,
				new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		// U-26: with the school switch on, whoever leads or manages the class reaches the eligibility check (the item is a text-only one, so 409
		// portfolio.share_no_images: a real share is in PortfolioShareTest); the other reviewers are 403 portfolio.share_not_allowed
		cases.add(school("POST share to the class story (the class's lead and managers; other reviewers and the student 403)", HttpMethod.POST, (f) -> {
			this.settingsService.set("portfolio.share_to_story.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()),
					this.json.valueToTree(true), this.personas.platformAdmin().userId());
			return items + f.schoolA() + "/portfolio/items/" + pfItem(f, "APPROVED", "CLASS") + "/share-to-story";
		}, null, 409, new Name[] { TEACHER_LEAD_A, SCHOOL_ADMIN_A, ORG_ADMIN, COUNTRY_ADMIN_ET, PLATFORM_ADMIN },
				new Name[] { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("GET the history of an item (the student and reviewers)", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "SUBMITTED", "GUARDIANS") + "/history", null, 200, writer));

		// --- reading: a submitted item is for its student and its reviewers; an approved one reaches the guardian
		cases.add(school("GET a submitted item (the student and reviewers)", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "SUBMITTED", "CLASS"), null, 200, writer));
		cases.add(school("GET an approved guardian-level item (adds the guardian)", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "APPROVED", "GUARDIANS"), null, 200,
				concat(writer, new Name[] { GUARDIAN_A1 })));
		cases.add(school("GET an archived item (the student and reviewers)", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "ARCHIVED", "SCHOOL"), null, 200, writer));
		cases.add(school("GET the portfolio of a student", HttpMethod.GET, (f) -> {
			ensurePortfolioPlan(f);
			return items + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/portfolio";
		}, null, 200, concat(writer, new Name[] { GUARDIAN_A1 })));
		cases.add(school("GET my portfolio items", HttpMethod.GET, (f) -> {
			ensurePortfolioPlan(f);
			return items + f.schoolA() + "/portfolio/mine";
		}, null, 200, sees));
		cases.add(school("GET the portfolio capabilities", HttpMethod.GET, (f) -> {
			ensurePortfolioPlan(f);
			return items + f.schoolA() + "/portfolio/capabilities";
		}, null, 200, sees));
		cases.add(school("GET the review queue of a class (reviewers; members who see the class get 403)", HttpMethod.GET, (f) -> {
			ensurePortfolioPlan(f);
			return items + f.schoolA() + "/classes/" + f.class8A() + "/portfolio/review-queue";
		}, null, 200, reviewers, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("GET the class gallery", HttpMethod.GET, (f) -> {
			ensurePortfolioPlan(f);
			return items + f.schoolA() + "/classes/" + f.class8A() + "/portfolio/gallery";
		}, null, 200, concat(reviewers, new Name[] { STUDENT_A1, GUARDIAN_A1 })));
		cases.add(school("GET the school gallery (members of the school, not guardians)", HttpMethod.GET, (f) -> {
			ensurePortfolioPlan(f);
			return items + f.schoolA() + "/portfolio/gallery";
		}, null, 200, concat(SCHOOL_A_MANAGERS, SCHOOL_A_MEMBERS), new Name[] { CAMPUS_ADMIN_A, GUARDIAN_A1, GUARDIAN_OF_A2 }));
		cases.add(new Case("GET my children's portfolio", HttpMethod.GET, (f) -> "/api/v1/me/portfolio", null, allow(200, EVERY_ACTIVE_PERSONA)));

		// --- comments: the student, their own guardian and the reviewers; everybody else who sees the item is refused or finds nothing
		cases.add(school("GET comments of an approved item", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "APPROVED", "GUARDIANS") + "/comments", null, 200,
				concat(writer, new Name[] { GUARDIAN_A1 })));
		cases.add(school("POST a comment", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfItem(f, "APPROVED", "GUARDIANS") + "/comments",
				(f) -> Map.of("body", "Well done"), 201, concat(writer, new Name[] { GUARDIAN_A1 })));
		cases.add(school("POST hide a comment (reviewers)", HttpMethod.POST, (f) -> {
			UUID item = pfItem(f, "APPROVED", "GUARDIANS");
			return items + f.schoolA() + "/portfolio/items/" + item + "/comments/" + pfComment(item, GUARDIAN_A1, "GUARDIAN") + "/hide";
		}, (f) -> Map.of("reason", "off topic"), 200, reviewers, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("DELETE a comment (its author only)", HttpMethod.DELETE, (f) -> {
			UUID item = pfItem(f, "APPROVED", "GUARDIANS");
			return items + f.schoolA() + "/portfolio/items/" + item + "/comments/" + pfComment(item, GUARDIAN_A1, "GUARDIAN");
		}, null, 204, new Name[] { GUARDIAN_A1 }, concat(reviewers, student)));
		return cases;
	}

	// ---- t1 portfolio, full (M20): collections, feedback with rubrics, objectives, showcases -------------------------

	/** The portfolio plan and student creation of {@link #ensurePortfolioPlan}, plus the full portfolio and the curriculum feature for school A. */
	private void ensurePortfolioFull(Fixture f) {
		ensurePortfolioPlan(f);
		this.jdbc.update("insert into settings (key, scope_type, school_id, value) select 'portfolio.full.enabled', 'SCHOOL', ?, 'true'::jsonb "
				+ "where not exists (select 1 from settings where key = 'portfolio.full.enabled' and scope_type = 'SCHOOL' and school_id = ?)",
				f.schoolA(), f.schoolA());
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'curriculum', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'curriculum' and scope_type = 'SCHOOL' and school_id = ?)",
				f.schoolA(), f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	/** A fresh collection of student A1 in class 8A (subject Mathematics, which the subject teacher reviews) holding one item. */
	private UUID pfCollection(Fixture f, String status, String visibility) {
		ensurePortfolioFull(f);
		UUID item = pfItem(f, "APPROVED", "GUARDIANS");
		UUID student = userOf(STUDENT_A1);
		UUID portfolio = this.jdbc.queryForObject("select id from portfolios where student_id = ? and school_id = ?", UUID.class, student, f.schoolA());
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into portfolio_collections (id, portfolio_id, school_id, student_id, class_id, subject_id, created_by, title, status, visibility,
				  submitted_at, archived_at)
				values (?, ?, ?, ?, ?, ?, ?, 'Matrix collection', ?, ?, case when ? = 'DRAFT' then null else now() end,
				  case when ? = 'ARCHIVED' then now() end)""", id, portfolio, f.schoolA(), student, f.class8A(), f.subjectA(), student, status, visibility, status, status);
		this.jdbc.update("insert into portfolio_collection_items (collection_id, item_id, school_id) values (?, ?, ?)", id, item, f.schoolA());
		return id;
	}

	/** A published feedback of {@code author} on an approved item of student A1. */
	private UUID pfFeedback(UUID item, Name author) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into portfolio_feedback (id, item_id, school_id, author_id, body) select ?, i.id, i.school_id, ?, 'matrix feedback' "
				+ "from portfolio_items i where i.id = ?", id, userOf(author), item);
		return id;
	}

	List<Case> portfolioFullCases() {
		List<Case> cases = new ArrayList<>();
		String items = SCHOOLS;
		Name[] sees = concat(READERS_OF_SCHOOL_A, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 });
		Name[] reviewers = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A });
		Name[] student = { STUDENT_A1 };
		Name[] writer = concat(reviewers, student);
		Name[] students = { STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A };
		Name[] guardian = { GUARDIAN_A1 };

		// --- collections
		cases.add(school("POST create a portfolio collection (students of the school only)", HttpMethod.POST, (f) -> {
			ensurePortfolioFull(f);
			return items + f.schoolA() + "/portfolio/collections";
		}, (f) -> Map.of("title", "Matrix"), 201, students, minus(sees, students)));
		cases.add(school("GET an approved collection (its student, its reviewers and the student's own guardian)", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "APPROVED", "GUARDIANS"), null, 200, concat(writer, guardian)));
		cases.add(school("GET a submitted collection (its student and its reviewers, not the guardian)", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "SUBMITTED", "GUARDIANS"), null, 200, writer));
		cases.add(school("PATCH a draft collection (its student only; a draft is invisible to everybody else)", HttpMethod.PATCH,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "DRAFT", "GUARDIANS"), (f) -> Map.of("title", "Edited"), 200, student));
		cases.add(school("DELETE a submitted collection (its student or a reviewer)", HttpMethod.DELETE,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "SUBMITTED", "GUARDIANS"), null, 204, writer));
		cases.add(school("POST submit a draft collection (its student)", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "DRAFT", "GUARDIANS") + "/submit", null, 200, student));
		cases.add(school("POST review a submitted collection (reviewers)", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "SUBMITTED", "GUARDIANS") + "/review",
				(f) -> Map.of("decision", "APPROVE"), 200, reviewers, student));
		cases.add(school("POST archive an approved collection (its student or a reviewer)", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "APPROVED", "GUARDIANS") + "/archive", (f) -> Map.of(), 200, writer,
				guardian));
		cases.add(school("POST unarchive a collection (reviewers)", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "ARCHIVED", "GUARDIANS") + "/unarchive", (f) -> Map.of(), 200,
				reviewers, student));
		cases.add(school("POST reopen an approved collection (its student)", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "APPROVED", "GUARDIANS") + "/reopen", null, 200, student,
				concat(reviewers, guardian)));
		cases.add(school("GET the history of a collection (its student and reviewers)", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/collections/" + pfCollection(f, "SUBMITTED", "GUARDIANS") + "/history", null, 200, writer));
		cases.add(school("GET the collections of a student (the student, their guardian, reviewers)", HttpMethod.GET, (f) -> {
			ensurePortfolioFull(f);
			return items + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/portfolio/collections";
		}, null, 200, concat(writer, guardian)));
		cases.add(school("GET the review queue of collections of a class (reviewers; members who see the class get 403)", HttpMethod.GET, (f) -> {
			ensurePortfolioFull(f);
			return items + f.schoolA() + "/classes/" + f.class8A() + "/portfolio/collections/review-queue";
		}, null, 200, reviewers, new Name[] { STUDENT_A1, GUARDIAN_A1 }));

		// --- formal feedback with rubrics: the student, their own guardian and the reviewers read it, reviewers write it, its author changes it
		cases.add(school("POST formal feedback on an item (its reviewers; the student and the guardian who see it get 403)", HttpMethod.POST,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfFullItem(f) + "/feedback", (f) -> Map.of("body", "Well done"), 201, reviewers,
				concat(student, guardian)));
		cases.add(school("GET the feedback of an item (the student, their guardian and the reviewers)", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfFullItem(f) + "/feedback", null, 200, concat(writer, guardian)));
		cases.add(school("PATCH a feedback (its author only)", HttpMethod.PATCH, (f) -> {
			UUID item = pfFullItem(f);
			return items + f.schoolA() + "/portfolio/items/" + item + "/feedback/" + pfFeedback(item, TEACHER_LEAD_A);
		}, (f) -> Map.of("body", "Changed"), 200, new Name[] { TEACHER_LEAD_A },
				concat(minus(reviewers, TEACHER_LEAD_A), student, guardian)));
		cases.add(school("DELETE a feedback (its author only)", HttpMethod.DELETE, (f) -> {
			UUID item = pfFullItem(f);
			return items + f.schoolA() + "/portfolio/items/" + item + "/feedback/" + pfFeedback(item, TEACHER_LEAD_A);
		}, null, 204, new Name[] { TEACHER_LEAD_A }, concat(minus(reviewers, TEACHER_LEAD_A), student, guardian)));

		// --- learning-objective tags (M16a port): whoever may read the item reads them, the reviewers change them
		cases.add(school("GET the learning objectives of an item (whoever may read the item)", HttpMethod.GET,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfFullItem(f) + "/objectives", null, 200, concat(writer, guardian)));
		cases.add(school("PUT the learning objectives of an item (reviewers; readers get 403)", HttpMethod.PUT,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfFullItem(f) + "/objectives", (f) -> Map.of("objectiveIds", List.of()), 200, reviewers,
				concat(student, guardian)));

		// --- featured work and the showcases
		cases.add(school("PUT feature an item for the whole school (holders of school.portfolios.review; class teachers get 403)", HttpMethod.PUT,
				(f) -> items + f.schoolA() + "/portfolio/items/" + pfFullItem(f) + "/featured?scope=SCHOOL", null, 200, SCHOOL_A_MANAGERS,
				concat(new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }, student, guardian)));
		cases.add(school("GET the class showcase of featured work", HttpMethod.GET, (f) -> {
			ensurePortfolioFull(f);
			return items + f.schoolA() + "/classes/" + f.class8A() + "/portfolio/featured";
		}, null, 200, concat(reviewers, new Name[] { STUDENT_A1, GUARDIAN_A1 })));
		cases.add(school("GET the school showcase of featured work (members of the school, not guardians)", HttpMethod.GET, (f) -> {
			ensurePortfolioFull(f);
			return items + f.schoolA() + "/portfolio/featured";
		}, null, 200, concat(SCHOOL_A_MANAGERS, SCHOOL_A_MEMBERS), new Name[] { CAMPUS_ADMIN_A, GUARDIAN_A1, GUARDIAN_OF_A2 }));
		return cases;
	}

	/** A fresh approved, guardian-visible item of student A1 in class 8A whose full portfolio is on. */
	private UUID pfFullItem(Fixture f) {
		ensurePortfolioFull(f);
		return pfItem(f, "APPROVED", "GUARDIANS");
	}

	// ---- school fees, part 1 (M31a) -------------------------------------------------------------------------------

	/** Fees are on a PREMIUM plan and a feature override (the flag ships off): school A gets both for the fee cases (removed after the run). */
	private boolean feesPlanAdded;

	private void ensureFees(Fixture f) {
		boolean has = this.jdbc.queryForObject("select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class,
				f.schoolA());
		if (!has) {
			this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_PREMIUM'", f.schoolA());
			this.feesPlanAdded = true;
		}
		else if (this.portfolioPlanAdded || this.feesPlanAdded) {
			this.jdbc.update("update subscriptions set plan_id = (select id from subscription_plans where code = 'SCHOOL_PREMIUM') "
					+ "where school_id = ? and status = 'ACTIVE'", f.schoolA());
			this.feesPlanAdded = true;
		}
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'fees', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'fees' and scope_type = 'SCHOOL' and school_id = ?)",
				f.schoolA(), f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	/** A fee year of school A around today, so that periods lie ahead whenever the matrix runs. */
	private UUID feeYear(Fixture f) {
		ensureFees(f);
		UUID id = Ids.newId();
		java.time.LocalDate start = java.time.LocalDate.now().withDayOfMonth(1).minusMonths(1);
		this.jdbc.update("insert into academic_years (id, school_id, name, starts_on, ends_on) values (?, ?, 'Matrix fee year', ?, ?)", id, f.schoolA(),
				java.sql.Date.valueOf(start), java.sql.Date.valueOf(start.plusMonths(14).minusDays(1)));
		return id;
	}

	private UUID feeItem(Fixture f) {
		ensureFees(f);
		UUID id = Ids.newId();
		this.jdbc.update("insert into fee_items (id, school_id, name, category, amount_minor, currency_code) "
				+ "select ?, id, 'Matrix tuition', 'TUITION', 10000, currency_code from schools where id = ?", id, f.schoolA());
		return id;
	}

	/** A structure of a fresh fee year with one MONTHLY item (optionally optional), in the given status. */
	private UUID feeStructure(Fixture f, String status, boolean optionalItem) {
		UUID year = feeYear(f);
		UUID item = feeItem(f);
		UUID id = Ids.newId();
		this.jdbc.update("insert into fee_structures (id, school_id, name, academic_year_id, currency_code, status) "
				+ "select ?, id, 'Matrix structure', ?, currency_code, ? from schools where id = ?", id, year, status, f.schoolA());
		this.jdbc.update("insert into fee_structure_items (id, structure_id, school_id, fee_item_id, billing_cycle, is_optional) values (?, ?, ?, ?, 'MONTHLY', ?)",
				Ids.newId(), id, f.schoolA(), item, optionalItem);
		return id;
	}

	private UUID feePlan(Fixture f) {
		ensureFees(f);
		UUID id = Ids.newId();
		this.jdbc.update("insert into payment_plans (id, school_id, name, installments) values (?, ?, 'Matrix plan', "
				+ "'[{\"shareBps\":10000,\"dueOffsetDays\":0}]'::jsonb)", id, f.schoolA());
		return id;
	}

	private UUID feeAssignment(Fixture f, UUID structure) {
		UUID student = this.personas.newStudent(f.schoolA(), "matrix-fee-student");
		UUID id = Ids.newId();
		this.jdbc.update("insert into student_fee_assignments (id, school_id, student_id, academic_year_id, fee_structure_id, effective_on, assigned_by) "
				+ "select ?, ?, ?, academic_year_id, id, current_date, ? from fee_structures where id = ?", id, f.schoolA(), student,
				userOf(PLATFORM_ADMIN), structure);
		return id;
	}

	private UUID feeDiscount(Fixture f, String status) {
		UUID student = this.personas.newStudent(f.schoolA(), "matrix-fee-discount");
		UUID id = Ids.newId();
		this.jdbc.update("insert into fee_discounts (id, school_id, student_id, discount_type, value_bps, reason_code, valid_from, approved_by, status) "
				+ "values (?, ?, ?, 'PERCENT', 1000, 'OTHER', current_date, ?, ?)", id, f.schoolA(), student, userOf(PLATFORM_ADMIN), status);
		return id;
	}

	/** A schedule created by somebody who is none of the personas, so that every administrator is a second person. */
	private UUID feeSchedule(Fixture f, String status) {
		UUID structure = feeStructure(f, "ACTIVE", false);
		UUID creator = this.personas.newUser("matrix-fee-creator").userId();
		UUID id = Ids.newId();
		this.jdbc.update("insert into fee_billing_schedules (id, school_id, fee_structure_id, cycle, starts_on, status, created_by) values (?, ?, ?, 'MONTHLY', ?, 'DRAFT', ?)",
				id, f.schoolA(), structure, java.sql.Date.valueOf(java.time.LocalDate.now()), creator);
		if (status.equals("ACTIVE") || status.equals("PAUSED")) {
			this.jdbc.update("update fee_billing_schedules set status = ?, approved_by = ?, approved_at = now(), activation_mode = 'SECOND_PERSON', "
					+ "next_run_on = case when ? = 'ACTIVE' then current_date + 400 end where id = ?", status, userOf(PLATFORM_ADMIN), status, id);
		}
		return id;
	}

	/** A run in the given shape: a manual real run waiting for approval (QUEUED) or a finished dry run. */
	private UUID feeRun(Fixture f, boolean dry) {
		UUID structure = feeStructure(f, "ACTIVE", false);
		UUID creator = this.personas.newUser("matrix-fee-requester").userId();
		UUID id = Ids.newId();
		this.jdbc.update("insert into invoice_runs (id, school_id, fee_structure_id, billing_cycle, billing_key, issue_date, due_after_days, trigger, dry_run, status, "
				+ "requested_by) values (?, ?, ?, 'MONTHLY', 'MONTH|2999-01', current_date, 14, 'MANUAL', ?, ?, ?)", id, f.schoolA(), structure, dry,
				dry ? "DONE" : "QUEUED", creator);
		return id;
	}

	private UUID feeInvoice(Fixture f) {
		ensureFees(f);
		UUID student = this.personas.newStudent(f.schoolA(), "matrix-fee-invoiced");
		UUID id = Ids.newId();
		this.jdbc.update("insert into invoices (id, school_id, invoice_number, student_id, currency_code, issue_date, due_date, subtotal_minor, total_minor, status) "
				+ "select ?, id, ?, ?, currency_code, current_date, current_date + 14, 10000, 10000, 'ISSUED' from schools where id = ?", id,
				"MX-" + id.toString().substring(24), student, f.schoolA());
		return id;
	}

	List<Case> feesCases() {
		List<Case> cases = new ArrayList<>();
		String fees = SCHOOLS;
		// school.fees.read and school.fees.manage are held by the administrators of school A (platform, country, organization, school):
		// teachers and students are members without the permission (403), the campus administrator sees the school but not its fees (403),
		// everybody else (guardians, another school's staff, another country) finds no school (404)
		Name[] fee = SCHOOL_A_MANAGERS;
		Name[] visible = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		java.util.function.Function<Fixture, String> base = (f) -> fees + f.schoolA() + "/fees";
		String today = java.time.LocalDate.now().toString();

		// --- items, structures, payment plans
		cases.add(school("GET fee items", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/items";
		}, null, 200, fee, visible));
		cases.add(school("POST fee item", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/items";
		}, (f) -> Map.of("name", "Matrix item", "category", "TUITION", "amountMinor", 5000), 201, fee, visible));
		cases.add(school("GET a fee item", HttpMethod.GET, (f) -> base.apply(f) + "/items/" + feeItem(f), null, 200, fee, visible));
		cases.add(school("PATCH a fee item", HttpMethod.PATCH, (f) -> base.apply(f) + "/items/" + feeItem(f), (f) -> Map.of("amountMinor", 9000), 200, fee,
				visible));
		cases.add(school("GET fee structures", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/structures";
		}, null, 200, fee, visible));
		cases.add(school("POST fee structure", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/structures";
		}, (f) -> Map.of("name", "Matrix structure", "academicYearId", feeYear(f)), 201, fee, visible));
		cases.add(school("GET a fee structure", HttpMethod.GET, (f) -> base.apply(f) + "/structures/" + feeStructure(f, "DRAFT", false), null, 200, fee,
				visible));
		cases.add(school("PATCH a fee structure", HttpMethod.PATCH, (f) -> base.apply(f) + "/structures/" + feeStructure(f, "DRAFT", false),
				(f) -> Map.of("name", "Renamed"), 200, fee, visible));
		cases.add(school("POST activate a fee structure", HttpMethod.POST, (f) -> base.apply(f) + "/structures/" + feeStructure(f, "DRAFT", false) + "/activate",
				null, 200, fee, visible));
		cases.add(school("POST archive a fee structure", HttpMethod.POST, (f) -> base.apply(f) + "/structures/" + feeStructure(f, "ACTIVE", false) + "/archive",
				null, 200, fee, visible));
		cases.add(school("GET payment plans", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/payment-plans";
		}, null, 200, fee, visible));
		cases.add(school("POST payment plan", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/payment-plans";
		}, (f) -> Map.of("name", "Matrix plan", "installments", List.of(Map.of("shareBps", 10000, "dueOffsetDays", 0))), 201, fee, visible));
		cases.add(school("GET a payment plan", HttpMethod.GET, (f) -> base.apply(f) + "/payment-plans/" + feePlan(f), null, 200, fee, visible));
		cases.add(school("PATCH a payment plan", HttpMethod.PATCH, (f) -> base.apply(f) + "/payment-plans/" + feePlan(f), (f) -> Map.of("active", false), 200,
				fee, visible));

		// --- the picker of the fee screens: school.fees.read, .manage or .record; the answer is id, name, classes and campus only
		cases.add(school("GET fee student search (the fee desk's student picker)", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/student-search?q=a";
		}, null, 200, fee, visible));

		// --- assignments and discounts
		cases.add(school("GET fee assignments", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/assignments";
		}, null, 200, fee, visible));
		cases.add(school("POST fee assignment", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/assignments";
		}, (f) -> Map.of("studentId", this.personas.newStudent(f.schoolA(), "matrix-fee-assignee"), "feeStructureId", feeStructure(f, "ACTIVE", false)), 201,
				fee, visible));
		cases.add(school("POST bulk fee assignment", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/assignments/bulk";
		}, (f) -> Map.of("feeStructureId", feeStructure(f, "ACTIVE", false), "classId", f.class8A()), 200, fee, visible));
		cases.add(school("GET a fee assignment", HttpMethod.GET, (f) -> base.apply(f) + "/assignments/" + feeAssignment(f, feeStructure(f, "ACTIVE", false)),
				null, 200, fee, visible));
		cases.add(school("PUT optional items of a fee assignment", HttpMethod.PUT,
				(f) -> base.apply(f) + "/assignments/" + feeAssignment(f, feeStructure(f, "ACTIVE", true)) + "/optional-items",
				(f) -> Map.of("optionalItemIds", List.of()), 200, fee, visible));
		cases.add(school("POST end a fee assignment", HttpMethod.POST,
				(f) -> base.apply(f) + "/assignments/" + feeAssignment(f, feeStructure(f, "ACTIVE", false)) + "/end", null, 200, fee, visible));
		cases.add(school("GET fee discounts", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/discounts";
		}, null, 200, fee, visible));
		cases.add(school("POST fee discount", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/discounts";
		}, (f) -> Map.of("studentId", this.personas.newStudent(f.schoolA(), "matrix-fee-discounted"), "type", "PERCENT", "valueBps", 500, "reasonCode", "OTHER",
				"validFrom", today), 201, fee, visible));
		cases.add(school("POST end a fee discount", HttpMethod.POST, (f) -> base.apply(f) + "/discounts/" + feeDiscount(f, "ACTIVE") + "/end", null, 200, fee,
				visible));

		// --- schedules and runs (every administrator is a second person for a schedule created by somebody else)
		cases.add(school("GET fee schedules", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/schedules";
		}, null, 200, fee, visible));
		cases.add(school("POST fee schedule", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/schedules";
		}, (f) -> Map.of("feeStructureId", feeStructure(f, "ACTIVE", false), "cycle", "MONTHLY", "startsOn", today), 201, fee, visible));
		cases.add(school("GET a fee schedule", HttpMethod.GET, (f) -> base.apply(f) + "/schedules/" + feeSchedule(f, "DRAFT"), null, 200, fee, visible));
		cases.add(school("PATCH a fee schedule", HttpMethod.PATCH, (f) -> base.apply(f) + "/schedules/" + feeSchedule(f, "DRAFT"),
				(f) -> Map.of("dueAfterDays", 7), 200, fee, visible));
		cases.add(school("POST activate a fee schedule (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/schedules/" + feeSchedule(f, "DRAFT") + "/activate", null, 200, fee, visible));
		cases.add(school("POST pause a fee schedule", HttpMethod.POST, (f) -> base.apply(f) + "/schedules/" + feeSchedule(f, "ACTIVE") + "/pause", null, 200,
				fee, visible));
		cases.add(school("POST resume a fee schedule", HttpMethod.POST, (f) -> base.apply(f) + "/schedules/" + feeSchedule(f, "PAUSED") + "/resume", null, 200,
				fee, visible));
		cases.add(school("POST end a fee schedule", HttpMethod.POST, (f) -> base.apply(f) + "/schedules/" + feeSchedule(f, "ACTIVE") + "/end", null, 200, fee,
				visible));
		cases.add(school("GET invoice runs", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/runs";
		}, null, 200, fee, visible));
		cases.add(school("POST invoice run (a dry run)", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/runs";
		}, (f) -> Map.of("feeStructureId", feeStructure(f, "ACTIVE", false), "billingCycle", "MONTHLY", "periodDate", today, "dryRun", true), 201, fee,
				visible));
		cases.add(school("GET an invoice run", HttpMethod.GET, (f) -> base.apply(f) + "/runs/" + feeRun(f, true), null, 200, fee, visible));
		cases.add(school("GET the exceptions of an invoice run", HttpMethod.GET, (f) -> base.apply(f) + "/runs/" + feeRun(f, true) + "/exceptions", null, 200,
				fee, visible));
		cases.add(school("POST approve an invoice run (a second person)", HttpMethod.POST, (f) -> base.apply(f) + "/runs/" + feeRun(f, false) + "/approve",
				null, 200, fee, visible));
		cases.add(school("POST cancel an invoice run", HttpMethod.POST, (f) -> base.apply(f) + "/runs/" + feeRun(f, false) + "/cancel", null, 200, fee,
				visible));

		// --- invoices, statements, finance roles
		cases.add(school("GET fee invoices", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/invoices";
		}, null, 200, fee, visible));
		cases.add(school("GET a fee invoice", HttpMethod.GET, (f) -> base.apply(f) + "/invoices/" + feeInvoice(f), null, 200, fee, visible));
		cases.add(school("POST cancel a fee invoice", HttpMethod.POST, (f) -> base.apply(f) + "/invoices/" + feeInvoice(f) + "/cancel",
				(f) -> Map.of("reasonCode", "ERROR"), 200, fee, visible));
		cases.add(school("GET the fee statement of a student", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/students/" + userOf(STUDENT_A1) + "/statement";
		}, null, 200, fee, visible));
		cases.add(school("GET the finance roles", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/roles";
		}, null, 200, fee, visible));
		cases.add(school("POST a finance role to a staff member", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/roles";
		}, (f) -> Map.of("userId", this.personas.newStaff(f.schoolA(), "matrix-fee-staff", "SUPPORT_STAFF"), "role", "BURSAR"), 200, fee, visible));
		cases.add(school("DELETE a finance role", HttpMethod.DELETE, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/roles/" + this.personas.newStaff(f.schoolA(), "matrix-fee-staff", "SUPPORT_STAFF") + "/BURSAR";
		}, null, 200, fee, visible));

		// --- what a guardian sees: every signed-in persona may call, and sees only what their own links give
		cases.add(new Case("GET my children's fee balances", HttpMethod.GET, (f) -> "/api/v1/me/fees/balances", null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET my children's invoices", HttpMethod.GET, (f) -> "/api/v1/me/fees/invoices", null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET one invoice of my child (404 for everybody without a link: the invoice's family is another)", HttpMethod.GET,
				(f) -> "/api/v1/me/fees/invoices/" + feeInvoice(f), null, Map.of(), 404));
		return cases;
	}

	List<Case> calendarCases() {
		List<Case> cases = new ArrayList<>();
		String events = "/events";
		// who sees school A (members, administrators, guardians with an ACTIVE link to one of its students)
		Name[] sees = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MANAGERS, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 });
		Name[] seesWithoutManaging = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 });
		// class events: managers of the class, its teachers, its students, their guardians
		Name[] class8AViewers = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 });
		Name[] class8AReadOnly = { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 };
		Name[] class8AChangers = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A });

		// --- creating
		cases.add(school("POST school-wide event", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + events,
				(f) -> Map.of("title", "Matrix", "scope", "SCHOOL", "startAt", "2027-04-01T06:00:00Z", "endAt", "2027-04-01T07:00:00Z"), 201,
				SCHOOL_A_MANAGERS, seesWithoutManaging));
		cases.add(school("POST campus event", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + events,
				(f) -> Map.of("title", "Matrix", "scope", "CAMPUS", "campusId", f.campusA(), "allDay", true, "startDate", "2027-04-01",
						"endDate", "2027-04-02"), 201, SCHOOL_A_MANAGERS, seesWithoutManaging));
		cases.add(school("POST grade event", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + events,
				(f) -> Map.of("title", "Matrix", "scope", "GRADE_LEVEL", "gradeLevelId", f.gradeA(), "startAt", "2027-04-01T06:00:00Z",
						"endAt", "2027-04-01T07:00:00Z"), 201, SCHOOL_A_MANAGERS, seesWithoutManaging));
		Map<Name, Integer> classCreate = merge(allow(201, class8AChangers), allow(403, TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1));
		cases.add(new Case("POST class event (lead, managers)", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + events,
				(f) -> Map.of("title", "Matrix", "scope", "CLASS", "classId", f.class8A(), "startAt", "2027-04-01T06:00:00Z", "endAt",
						"2027-04-01T07:00:00Z", "recurrenceRule", "FREQ=WEEKLY;COUNT=3"), classCreate, 404));
		cases.add(school("POST parent meeting (teachers of the student)", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + events,
				(f) -> Map.of("title", "Matrix", "eventType", "PARENT_MEETING", "regardingStudentId", userOf(STUDENT_A1), "startAt",
						java.time.Instant.now().plus(java.time.Duration.ofDays(3)).toString(), "endAt",
						java.time.Instant.now().plus(java.time.Duration.ofDays(3)).plusSeconds(1800).toString()), 201,
				new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }, concat(SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS,
						new Name[] { TEACHER_OTHER_A, STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A, GUARDIAN_A1, GUARDIAN_OF_A2 })));
		cases.add(school("GET calendar capabilities", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + events + "/capabilities", null, 200,
				sees));
		cases.add(new Case("POST personal event", HttpMethod.POST, (f) -> "/api/v1/me/events",
				(f) -> Map.of("title", "Matrix", "startAt", "2027-04-01T06:00:00Z", "endAt", "2027-04-01T07:00:00Z"),
				allow(201, EVERY_ACTIVE_PERSONA)));

		// --- the union: every signed-in user has one
		cases.add(new Case("GET calendar", HttpMethod.GET,
				(f) -> "/api/v1/calendar?from=2027-04-01T00:00:00Z&to=2027-05-01T00:00:00Z", null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(school("GET calendar of school A", HttpMethod.GET,
				(f) -> "/api/v1/calendar?from=2027-04-01T00:00:00Z&to=2027-05-01T00:00:00Z&schoolId=" + f.schoolA(), null, 200, sees));

		// --- a school-wide event: everybody who sees the school reads it; managers change it
		cases.add(school("GET school event", HttpMethod.GET,
				(f) -> "/api/v1/events/" + calendarRow(f, "SCHOOL", null, userOf(SCHOOL_ADMIN_A), false, false, null), null, 200, sees));
		cases.add(school("PATCH school event", HttpMethod.PATCH,
				(f) -> "/api/v1/events/" + calendarRow(f, "SCHOOL", null, userOf(SCHOOL_ADMIN_A), false, false, null),
				(f) -> Map.of("title", "Edited"), 200, SCHOOL_A_MANAGERS, seesWithoutManaging));
		cases.add(school("POST cancel school event", HttpMethod.POST,
				(f) -> "/api/v1/events/" + calendarRow(f, "SCHOOL", null, userOf(SCHOOL_ADMIN_A), false, false, null) + "/cancel",
				(f) -> Map.of("reason", "Matrix"), 200, SCHOOL_A_MANAGERS, seesWithoutManaging));
		cases.add(school("DELETE cancelled school event", HttpMethod.DELETE,
				(f) -> "/api/v1/events/" + calendarRow(f, "SCHOOL", null, userOf(SCHOOL_ADMIN_A), true, false, null), null, 204,
				SCHOOL_A_MANAGERS, seesWithoutManaging));
		cases.add(school("PUT answer a school event", HttpMethod.PUT,
				(f) -> "/api/v1/events/" + calendarRow(f, "SCHOOL", null, userOf(SCHOOL_ADMIN_A), false, true, null) + "/rsvp",
				(f) -> Map.of("status", "YES"), 200, sees));

		// --- a class event: the class's people read it, its lead and the managers change it
		cases.add(school("GET class event", HttpMethod.GET,
				(f) -> "/api/v1/events/" + calendarRow(f, "CLASS", f.class8A(), userOf(TEACHER_LEAD_A), false, false, null), null, 200,
				class8AViewers));
		cases.add(school("PATCH class event", HttpMethod.PATCH,
				(f) -> "/api/v1/events/" + calendarRow(f, "CLASS", f.class8A(), userOf(TEACHER_LEAD_A), false, false, null),
				(f) -> Map.of("title", "Edited"), 200, class8AChangers, class8AReadOnly));
		cases.add(school("POST cancel class event", HttpMethod.POST,
				(f) -> "/api/v1/events/" + calendarRow(f, "CLASS", f.class8A(), userOf(TEACHER_LEAD_A), false, false, null) + "/cancel",
				null, 200, class8AChangers, class8AReadOnly));
		cases.add(school("DELETE cancelled class event", HttpMethod.DELETE,
				(f) -> "/api/v1/events/" + calendarRow(f, "CLASS", f.class8A(), userOf(TEACHER_LEAD_A), true, false, null), null, 204,
				class8AChangers, class8AReadOnly));

		// --- exceptions of a repeating class event
		String occurrence = "20270301T060000Z";
		cases.add(school("POST cancel one occurrence", HttpMethod.POST,
				(f) -> "/api/v1/events/" + calendarRow(f, "CLASS", f.class8A(), userOf(TEACHER_LEAD_A), false, false, "FREQ=WEEKLY")
						+ "/occurrences/" + occurrence + "/cancel",
				null, 200, class8AChangers, class8AReadOnly));
		cases.add(school("PATCH one occurrence", HttpMethod.PATCH,
				(f) -> "/api/v1/events/" + calendarRow(f, "CLASS", f.class8A(), userOf(TEACHER_LEAD_A), false, false, "FREQ=WEEKLY")
						+ "/occurrences/" + occurrence,
				(f) -> Map.of("title", "One-off title"), 200, class8AChangers, class8AReadOnly));
		cases.add(school("DELETE one occurrence's exception", HttpMethod.DELETE,
				(f) -> "/api/v1/events/" + calendarRow(f, "CLASS", f.class8A(), userOf(TEACHER_LEAD_A), false, false, "FREQ=WEEKLY")
						+ "/occurrences/" + occurrence,
				null, 200, class8AChangers, class8AReadOnly));

		// --- a personal event: its owner only (everybody else is told it does not exist, even administrators)
		cases.add(new Case("GET personal event", HttpMethod.GET,
				(f) -> "/api/v1/events/" + calendarRow(f, "PERSONAL", null, userOf(TEACHER_LEAD_A), false, false, null), null,
				allow(200, TEACHER_LEAD_A), 404));
		cases.add(new Case("PATCH personal event", HttpMethod.PATCH,
				(f) -> "/api/v1/events/" + calendarRow(f, "PERSONAL", null, userOf(TEACHER_LEAD_A), false, false, null),
				(f) -> Map.of("title", "Mine"), allow(200, TEACHER_LEAD_A), 404));
		cases.add(new Case("DELETE personal event", HttpMethod.DELETE,
				(f) -> "/api/v1/events/" + calendarRow(f, "PERSONAL", null, userOf(TEACHER_LEAD_A), false, false, null), null,
				allow(204, TEACHER_LEAD_A), 404));

		// --- a parent meeting: its organiser and the invited guardian only, administrators included
		cases.add(new Case("GET parent meeting", HttpMethod.GET,
				(f) -> "/api/v1/events/" + calendarRow(f, "INVITEES", null, userOf(TEACHER_LEAD_A), false, true, null), null,
				allow(200, TEACHER_LEAD_A, GUARDIAN_A1), 404));
		cases.add(new Case("PATCH parent meeting", HttpMethod.PATCH,
				(f) -> "/api/v1/events/" + calendarRow(f, "INVITEES", null, userOf(TEACHER_LEAD_A), false, true, null),
				(f) -> Map.of("title", "Edited"), merge(allow(200, TEACHER_LEAD_A), allow(403, GUARDIAN_A1)), 404));
		cases.add(new Case("POST cancel parent meeting", HttpMethod.POST,
				(f) -> "/api/v1/events/" + calendarRow(f, "INVITEES", null, userOf(TEACHER_LEAD_A), false, true, null) + "/cancel", null,
				merge(allow(200, TEACHER_LEAD_A), allow(403, GUARDIAN_A1)), 404));
		cases.add(new Case("PUT answer a parent meeting", HttpMethod.PUT,
				(f) -> "/api/v1/events/" + calendarRow(f, "INVITEES", null, userOf(TEACHER_LEAD_A), false, true, null) + "/rsvp",
				(f) -> Map.of("status", "MAYBE"), merge(allow(200, GUARDIAN_A1), allow(403, TEACHER_LEAD_A)), 404));
		return cases;
	}

	// ---- class story, school story and feed (M8a) ---------------------------------------------------------

	/** A row of the feed as the fixtures need it (the API paths are tested in the feed package). */
	private UUID feedPost(Fixture f, UUID classId, String status, boolean contribution, Name author, String authorRole) {
		UUID id = Ids.newId();
		boolean published = "PUBLISHED".equals(status);
		this.jdbc.update("""
				insert into posts (id, scope_type, school_id, class_id, author_id, author_role, status, published_at, body,
				                   is_contribution, created_at, updated_at)
				values (?, 'CLASS', ?, ?, ?, ?, ?, ?, 'matrix post', ?, now(), now())""", id, f.schoolA(), classId, userOf(author),
				authorRole, status, published ? new java.sql.Timestamp(System.currentTimeMillis()) : null, contribution);
		return id;
	}

	private UUID feedStory(Fixture f, UUID classId) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into stories (id, scope_type, school_id, class_id, author_id, author_role, caption, status, published_at,
				                     expires_at)
				values (?, 'CLASS', ?, ?, ?, 'TEACHER', 'matrix story', 'PUBLISHED', now(), now() + interval '24 hours')""", id,
				f.schoolA(), classId, userOf(TEACHER_LEAD_A));
		return id;
	}

	private String publishedPostUrl(Fixture f, String suffix) {
		UUID post = feedPost(f, freshClass(f), "PUBLISHED", false, TEACHER_LEAD_A, "TEACHER");
		return SCHOOLS + f.schoolA() + "/posts/" + post + suffix;
	}

	/** A comment of the guardian of student A1 on a fresh published post of the lead teacher; the URL ends with {@code suffix}. */
	private String commentUrl(Fixture f, String suffix) {
		UUID post = feedPost(f, freshClass(f), "PUBLISHED", false, TEACHER_LEAD_A, "TEACHER");
		UUID comment = Ids.newId();
		this.jdbc.update("""
				insert into post_comments (id, post_id, school_id, author_id, author_role, body)
				values (?, ?, ?, ?, 'GUARDIAN', 'matrix comment')""", comment, post, f.schoolA(), userOf(GUARDIAN_A1));
		return SCHOOLS + f.schoolA() + "/posts/" + post + "/comments/" + comment + suffix;
	}

	List<Case> feedCases() {
		List<Case> cases = new ArrayList<>();
		String schools = SCHOOLS;
		Name[] managers = SCHOOL_A_MANAGERS;
		Name[] poster = concat(managers, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A });
		Name[] moderators = concat(managers, new Name[] { TEACHER_LEAD_A });
		// who sees a published post of the fixture class: the class's teachers and managers, its student and its guardian
		Name[] viewers = concat(managers, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 });
		Name[] viewerOnly = { TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 };
		Name[] schoolSeers = concat(managers, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 });
		Name[] schoolNoFeed = concat(SCHOOL_A_VISITING_ADMINS, new Name[] { });

		// --- posting
		cases.add(school("POST class post", HttpMethod.POST, (f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/posts",
				(f) -> Map.of("body", "matrix"), 201, poster, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("POST school post", HttpMethod.POST, (f) -> schools + f.schoolA() + "/posts", (f) -> Map.of("body", "matrix"),
				201, managers, concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 })));

		// --- feeds
		cases.add(school("GET class feed", HttpMethod.GET, (f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/feed", null,
				200, viewers, new Name[] { }));
		cases.add(school("GET school feed", HttpMethod.GET, (f) -> schools + f.schoolA() + "/feed", null, 200, schoolSeers,
				schoolNoFeed));
		cases.add(school("GET my posts", HttpMethod.GET, (f) -> schools + f.schoolA() + "/my-posts", null, 200,
				concat(READERS_OF_SCHOOL_A, schoolSeers), new Name[] { }));
		cases.add(school("GET feed capabilities", HttpMethod.GET, (f) -> schools + f.schoolA() + "/feed/capabilities", null, 200,
				concat(READERS_OF_SCHOOL_A, schoolSeers), new Name[] { }));
		cases.add(new Case("GET my feed", HttpMethod.GET, (f) -> "/api/v1/me/feed", null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET my stories", HttpMethod.GET, (f) -> "/api/v1/me/stories", null, allow(200, EVERY_ACTIVE_PERSONA)));

		// --- one post: readable by those who see the class, changed by its author, moderated by the lead and administrators
		cases.add(school("GET post", HttpMethod.GET, (f) -> publishedPostUrl(f, ""), null, 200, viewers, new Name[] { }));
		cases.add(school("PATCH post (author only)", HttpMethod.PATCH, (f) -> publishedPostUrl(f, ""),
				(f) -> Map.of("body", "edited"), 200, new Name[] { TEACHER_LEAD_A },
				concat(managers, viewerOnly)));
		cases.add(school("DELETE post (author or moderator)", HttpMethod.DELETE, (f) -> publishedPostUrl(f, ""), null, 204, moderators,
				viewerOnly));
		cases.add(school("POST hide post (moderators)", HttpMethod.POST, (f) -> publishedPostUrl(f, "/hide"), (f) -> Map.of(), 200,
				moderators, viewerOnly));
		cases.add(school("PUT pin post", HttpMethod.PUT, (f) -> publishedPostUrl(f, "/pin"), null, 200, moderators, viewerOnly));
		cases.add(school("POST archive post", HttpMethod.POST, (f) -> publishedPostUrl(f, "/archive"), null, 200, moderators,
				viewerOnly));
		cases.add(school("POST publish a draft (author or moderator)", HttpMethod.POST, (f) -> {
			UUID draft = feedPost(f, freshClass(f), "DRAFT", false, TEACHER_LEAD_A, "TEACHER");
			return schools + f.schoolA() + "/posts/" + draft + "/publish";
		}, null, 200, moderators, new Name[] { }));

		// --- interactions
		cases.add(school("POST comment", HttpMethod.POST, (f) -> publishedPostUrl(f, "/comments"), (f) -> Map.of("body", "nice"), 201,
				concat(managers, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, GUARDIAN_A1 }), new Name[] { STUDENT_A1 }));
		cases.add(school("GET comments", HttpMethod.GET, (f) -> publishedPostUrl(f, "/comments"), null, 200, viewers, new Name[] { }));
		cases.add(school("PUT reaction", HttpMethod.PUT, (f) -> publishedPostUrl(f, "/reaction"), (f) -> Map.of("reaction", "LIKE"), 200,
				viewers, new Name[] { }));
		cases.add(school("DELETE reaction", HttpMethod.DELETE, (f) -> publishedPostUrl(f, "/reaction"), null, 200, viewers, new Name[] { }));
		cases.add(school("POST seen", HttpMethod.POST, (f) -> publishedPostUrl(f, "/view"), null, 204, viewers, new Name[] { }));
		cases.add(school("POST report post", HttpMethod.POST, (f) -> publishedPostUrl(f, "/report"), (f) -> Map.of("reason", "SPAM"), 202,
				viewers, new Name[] { }));
		// translation is off by default: those who see the post are told so, the others find nothing
		cases.add(school("POST translation (off by default)", HttpMethod.POST, (f) -> publishedPostUrl(f, "/translation?language=am"), null,
				403, viewers, new Name[] { }));

		// --- contributions: off by default; the queue and decisions belong to the lead and managers
		cases.add(school("POST contribution (off by default)", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/contributions", (f) -> Map.of("body", "matrix"), 403,
				viewers, new Name[] { }));
		cases.add(school("GET pending contributions of a class", HttpMethod.GET,
				(f) -> schools + f.schoolA() + "/contributions/pending?classId=" + freshClass(f), null, 200, moderators, viewerOnly));
		cases.add(school("POST approve contribution", HttpMethod.POST, (f) -> {
			UUID pending = feedPost(f, freshClass(f), "PENDING_APPROVAL", true, GUARDIAN_A1, "GUARDIAN");
			return schools + f.schoolA() + "/contributions/" + pending + "/approve";
		}, (f) -> Map.of(), 200, moderators, new Name[] { GUARDIAN_A1 }));
		cases.add(school("POST reject contribution", HttpMethod.POST, (f) -> {
			UUID pending = feedPost(f, freshClass(f), "PENDING_APPROVAL", true, GUARDIAN_A1, "GUARDIAN");
			return schools + f.schoolA() + "/contributions/" + pending + "/reject";
		}, (f) -> Map.of("reason", "not suitable"), 200, moderators, new Name[] { GUARDIAN_A1 }));

		// --- stories
		cases.add(school("POST class story", HttpMethod.POST, (f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/stories",
				(f) -> Map.of("caption", "matrix"), 201, poster, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("POST school story", HttpMethod.POST, (f) -> schools + f.schoolA() + "/stories", (f) -> Map.of("caption", "matrix"),
				201, managers, concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 })));
		cases.add(school("GET class stories", HttpMethod.GET, (f) -> schools + f.schoolA() + "/classes/" + freshClass(f) + "/stories", null,
				200, viewers, new Name[] { }));
		cases.add(school("GET school stories", HttpMethod.GET, (f) -> schools + f.schoolA() + "/stories", null, 200, schoolSeers,
				schoolNoFeed));
		cases.add(school("GET story", HttpMethod.GET, (f) -> schools + f.schoolA() + "/stories/" + feedStory(f, freshClass(f)), null, 200,
				viewers, new Name[] { }));
		cases.add(school("POST story view", HttpMethod.POST,
				(f) -> schools + f.schoolA() + "/stories/" + feedStory(f, freshClass(f)) + "/view", null, 204, viewers, new Name[] { }));
		cases.add(school("DELETE story (author or moderator)", HttpMethod.DELETE,
				(f) -> schools + f.schoolA() + "/stories/" + feedStory(f, freshClass(f)), null, 204, moderators, viewerOnly));

		// --- the rest of the post lifecycle: unpin, unhide, schedule, unschedule
		cases.add(school("DELETE unpin post", HttpMethod.DELETE, (f) -> publishedPostUrl(f, "/pin"), null, 200, moderators, viewerOnly));
		cases.add(school("POST unhide post (moderators)", HttpMethod.POST, (f) -> {
			UUID hidden = feedPost(f, freshClass(f), "HIDDEN", false, TEACHER_LEAD_A, "TEACHER");
			return schools + f.schoolA() + "/posts/" + hidden + "/unhide";
		}, (f) -> Map.of(), 200, moderators, new Name[] { }));
		// scheduling is the author's alone (an administrator may publish a draft, see above, but not schedule it): 403 for them, 404 for the rest
		cases.add(school("POST schedule a draft (author only)", HttpMethod.POST, (f) -> {
			UUID draft = feedPost(f, freshClass(f), "DRAFT", false, TEACHER_LEAD_A, "TEACHER");
			return schools + f.schoolA() + "/posts/" + draft + "/schedule";
		}, (f) -> Map.of("scheduledFor", java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString()), 200,
				new Name[] { TEACHER_LEAD_A }, managers));
		cases.add(school("POST unschedule (author only)", HttpMethod.POST, (f) -> {
			UUID scheduled = Ids.newId();
			this.jdbc.update("""
					insert into posts (id, scope_type, school_id, class_id, author_id, author_role, status, scheduled_for, body,
					                   is_contribution)
					values (?, 'CLASS', ?, ?, ?, 'TEACHER', 'SCHEDULED', now() + interval '2 days', 'matrix post', false)""", scheduled,
					f.schoolA(), freshClass(f), userOf(TEACHER_LEAD_A));
			return schools + f.schoolA() + "/posts/" + scheduled + "/unschedule";
		}, null, 200, new Name[] { TEACHER_LEAD_A }, managers));

		// --- comments: deleted by their author or a moderator; hidden and shown again by moderators; translation is off by default
		cases.add(school("DELETE comment (author or moderator)", HttpMethod.DELETE, (f) -> commentUrl(f, ""), null, 204,
				concat(moderators, new Name[] { GUARDIAN_A1 }), new Name[] { TEACHER_SUBJECT_A, STUDENT_A1 }));
		cases.add(school("POST hide comment (moderators)", HttpMethod.POST, (f) -> commentUrl(f, "/hide"), (f) -> Map.of(), 200, moderators,
				viewerOnly));
		cases.add(school("POST unhide comment (moderators)", HttpMethod.POST, (f) -> commentUrl(f, "/unhide"), (f) -> Map.of(), 200,
				moderators, viewerOnly));
		cases.add(school("POST comment translation (off by default)", HttpMethod.POST, (f) -> commentUrl(f, "/translation?language=am"), null,
				403, viewers, new Name[] { }));
		return cases;
	}

	// ---- messaging (M9a) ---------------------------------------------------------------------------------

	@Autowired
	com.nemaz.school.tenancy.SettingsService messagingSettings;

	private UUID msgThread;

	private UUID msgMessage;

	private UUID msgOther;

	private UUID msgBlock;

	private static Name[] minus(Name[] all, Name... removed) {
		java.util.Set<Name> out = new java.util.LinkedHashSet<>(java.util.Arrays.asList(all));
		java.util.Arrays.asList(removed).forEach(out::remove);
		return out.toArray(Name[]::new);
	}

	/** Removes every messaging row of school A: each call of the matrix starts from nothing. */
	private void resetMessaging(Fixture f) {
		// Student messaging is off in a new school until it has a safeguarding lead and switches it on: the rows below are about who may
		// do what once it is on (rows about the setting being off are in the messaging tests).
		this.personas.ensureSafeguardingLead(f.schoolA());
		this.messagingSettings.set("messaging.student.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()),
				this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.jdbc.update("delete from messages where school_id = ?", f.schoolA());
		this.jdbc.update("delete from user_blocks where school_id = ?", f.schoolA());
		this.jdbc.update("delete from conversation_members where school_id = ?", f.schoolA());
		this.jdbc.update("delete from conversations where school_id = ?", f.schoolA());
		NotificationFanoutSupport.deleteNotifications(this.jdbc, f.schoolA(), "%MESSAGE%");
	}

	private UUID msgConversation(Fixture f, String type, String directKind, String groupKind, UUID classId, UUID student,
			boolean safeguarded, UUID createdBy, String title, String status) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into conversations (id, conversation_type, school_id, class_id, context_student_id, direct_kind, direct_key,
				                           group_kind, title, safeguarded, created_by, status)
				values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", id, type, f.schoolA(), classId, student, directKind,
				(directKind != null) ? "matrix:" + id : null, groupKind, title, safeguarded, createdBy, status);
		return id;
	}

	private UUID msgMember(Fixture f, UUID conversation, Name who, String role, String acting, UUID onBehalf) {
		return msgMemberOf(f, conversation, userOf(who), role, acting, onBehalf);
	}

	private UUID msgMemberOf(Fixture f, UUID conversation, UUID user, String role, String acting, UUID onBehalf) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into conversation_members (id, conversation_id, school_id, user_id, member_role, acting_as, on_behalf_of_student_id)
				values (?, ?, ?, ?, ?, ?, ?)""", id, conversation, f.schoolA(), user, role, acting, onBehalf);
		return id;
	}

	private UUID msgMessageRow(Fixture f, UUID conversation, UUID member, UUID sender, String body, String status) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into messages (id, conversation_id, school_id, sender_id, sender_member_id, message_type, body, client_message_id,
				                      status, seq, sent_at)
				values (?, ?, ?, ?, ?, 'TEXT', ?, ?, ?, nextval('message_seq'), now())""", id, conversation, f.schoolA(), sender, member,
				body, Ids.newId(), status);
		return id;
	}

	/** Guardian A1 and the lead teacher about student A1, with a message of the guardian. */
	private String parentThread(Fixture f, String suffix) {
		resetMessaging(f);
		UUID a1 = userOf(STUDENT_A1);
		this.msgThread = msgConversation(f, "DIRECT", "GUARDIAN_TEACHER", null, null, a1, false, userOf(GUARDIAN_A1), null, "ACTIVE");
		UUID guardian = msgMember(f, this.msgThread, GUARDIAN_A1, "MEMBER", "GUARDIAN", a1);
		msgMember(f, this.msgThread, TEACHER_LEAD_A, "MEMBER", "TEACHER", null);
		this.msgMessage = msgMessageRow(f, this.msgThread, guardian, userOf(GUARDIAN_A1), "matrix message", "SENT");
		return "/api/v1/conversations/" + this.msgThread + suffix;
	}

	private String messageUrl(Fixture f, String suffix) {
		parentThread(f, "");
		return "/api/v1/conversations/" + this.msgThread + "/messages/" + this.msgMessage + suffix;
	}

	/** A fresh class of school A with lead, subject teacher, student A1 and one more student, and its class conversation. */
	private String classThread(Fixture f, String suffix, boolean pendingMessage) {
		resetMessaging(f);
		UUID classId = freshClass(f);
		UUID other = this.personas.newStudent(f.schoolA(), "matrix-classmate");
		this.personas.addStudentToClass(f.schoolA(), classId, other);
		this.msgThread = msgConversation(f, "CLASS", null, "CLASS_STUDENTS", classId, null, false, userOf(TEACHER_LEAD_A), null, "ACTIVE");
		msgMember(f, this.msgThread, TEACHER_LEAD_A, "OWNER", "TEACHER", null);
		msgMember(f, this.msgThread, TEACHER_SUBJECT_A, "MEMBER", "TEACHER", null);
		UUID a1 = msgMember(f, this.msgThread, STUDENT_A1, "MEMBER", "STUDENT", null);
		msgMemberOf(f, this.msgThread, other, "MEMBER", "STUDENT", null);
		this.msgMessage = msgMessageRow(f, this.msgThread, a1, userOf(STUDENT_A1), "matrix class message",
				pendingMessage ? "HIDDEN" : "SENT");
		return "/api/v1/conversations/" + this.msgThread + suffix;
	}

	private String classMessageUrl(Fixture f, String suffix, boolean hidden) {
		classThread(f, "", hidden);
		return "/api/v1/conversations/" + this.msgThread + "/messages/" + this.msgMessage + suffix;
	}

	private String staffMemberUrl(Fixture f, String suffix) {
		staffGroup(f, "");
		return "/api/v1/conversations/" + this.msgThread + "/members/" + this.msgOther + suffix;
	}

	/** A staff group of the lead (owner) and the subject teacher (member). */
	private String staffGroup(Fixture f, String suffix) {
		resetMessaging(f);
		this.msgThread = msgConversation(f, "GROUP", null, "STAFF", null, null, false, userOf(TEACHER_LEAD_A), "Staff room", "ACTIVE");
		msgMember(f, this.msgThread, TEACHER_LEAD_A, "OWNER", "TEACHER", null);
		this.msgOther = msgMember(f, this.msgThread, TEACHER_SUBJECT_A, "MEMBER", "TEACHER", null);
		return "/api/v1/conversations/" + this.msgThread + suffix;
	}

	/** A conversation of the lead and a student without guardian: admin-visible, reportable. */
	private String adminVisible(Fixture f, String suffix) {
		resetMessaging(f);
		UUID classId = freshClass(f);
		UUID alone = this.personas.newStudent(f.schoolA(), "matrix-alone");
		this.personas.addStudentToClass(f.schoolA(), classId, alone);
		this.msgThread = msgConversation(f, "DIRECT", "TEACHER_STUDENT", null, null, alone, true, userOf(TEACHER_LEAD_A), null, "ACTIVE");
		UUID lead = msgMember(f, this.msgThread, TEACHER_LEAD_A, "MEMBER", "TEACHER", null);
		msgMemberOf(f, this.msgThread, alone, "MEMBER", "STUDENT", null);
		this.msgMessage = msgMessageRow(f, this.msgThread, lead, userOf(TEACHER_LEAD_A), "matrix reviewed message", "SENT");
		this.personas.ensureSafeguardingLead(f.schoolA());
		this.messagingSettings.set("messaging.student.teacher_direct.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()),
				this.json.valueToTree(true), this.personas.platformAdmin().userId());
		return suffix;
	}

	List<Case> messagingCases() {
		List<Case> cases = new ArrayList<>();
		String api = "/api/v1/";
		Name[] sees = concat(READERS_OF_SCHOOL_A, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 });
		Name[] managers = SCHOOL_A_MANAGERS;
		Name[] members2 = { GUARDIAN_A1, TEACHER_LEAD_A };
		String m = "/messaging";

		// --- the school's messaging: who sees it, what they may start
		cases.add(school("GET messaging capabilities", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + m + "/capabilities", null, 200, sees));
		cases.add(school("GET messaging contacts of a child", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + m + "/contacts?studentId=" + userOf(STUDENT_A1), null, 200,
				new Name[] { GUARDIAN_A1, TEACHER_LEAD_A, TEACHER_SUBJECT_A }, minus(sees, GUARDIAN_A1, TEACHER_LEAD_A, TEACHER_SUBJECT_A)));
		cases.add(school("GET group conversations", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + m + "/groups", null, 200, sees));
		cases.add(school("POST start parent-teacher conversation", HttpMethod.POST, (f) -> {
			resetMessaging(f);
			return SCHOOLS + f.schoolA() + m + "/conversations/direct";
		}, (f) -> Map.of("recipientUserId", userOf(TEACHER_LEAD_A), "studentId", userOf(STUDENT_A1)), 201, new Name[] { GUARDIAN_A1 },
				minus(sees, GUARDIAN_A1)));
		cases.add(school("POST start teacher-guardian conversation", HttpMethod.POST, (f) -> {
			resetMessaging(f);
			return SCHOOLS + f.schoolA() + m + "/conversations/direct";
		}, (f) -> Map.of("recipientUserId", userOf(GUARDIAN_A1), "studentId", userOf(STUDENT_A1)), 201,
				new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }, minus(sees, TEACHER_LEAD_A, TEACHER_SUBJECT_A)));
		cases.add(school("POST start teacher-student conversation", HttpMethod.POST, (f) -> {
			resetMessaging(f);
			this.personas.ensureSafeguardingLead(f.schoolA());
		this.messagingSettings.set("messaging.student.teacher_direct.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()),
					this.json.valueToTree(true), this.personas.platformAdmin().userId());
			return SCHOOLS + f.schoolA() + m + "/conversations/direct";
		}, (f) -> Map.of("recipientUserId", userOf(STUDENT_A1)), 201, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A },
				minus(sees, TEACHER_LEAD_A, TEACHER_SUBJECT_A)));
		cases.add(new Case("POST create class conversation", HttpMethod.POST, (f) -> {
			resetMessaging(f);
			this.msgThread = freshClass(f);
			return SCHOOLS + f.schoolA() + m + "/groups";
		}, (f) -> Map.of("kind", "CLASS_STUDENTS", "classId", this.msgThread),
				merge(allow(201, concat(managers, new Name[] { TEACHER_LEAD_A })), allow(403, TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1)), 404));
		cases.add(school("POST create school conversation (moderators only)", HttpMethod.POST, (f) -> {
			resetMessaging(f);
			return SCHOOLS + f.schoolA() + m + "/groups";
		}, (f) -> Map.of("kind", "SCHOOL_STAFF", "title", "All staff"), 201, managers, minus(sees, managers)));

		// --- the caller's own data
		cases.add(new Case("GET my conversations", HttpMethod.GET, (f) -> api + "me/conversations", null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET my messaging unread count", HttpMethod.GET, (f) -> api + "me/messaging/unread-count", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET my scheduled messages", HttpMethod.GET, (f) -> api + "me/scheduled-messages", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET my blocks", HttpMethod.GET, (f) -> api + "me/blocks", null, allow(200, EVERY_ACTIVE_PERSONA)));

		// --- one conversation: its people only (everybody else, a stranger, another school's administrator, a former member: 404)
		cases.add(new Case("GET conversation", HttpMethod.GET, (f) -> parentThread(f, ""), null, allow(200, members2), 404));
		cases.add(new Case("GET conversation members", HttpMethod.GET, (f) -> parentThread(f, "/members"), null, allow(200, members2), 404));
		cases.add(new Case("GET messages", HttpMethod.GET, (f) -> parentThread(f, "/messages"), null, allow(200, members2), 404));
		cases.add(new Case("GET one message", HttpMethod.GET, (f) -> messageUrl(f, ""), null, allow(200, members2), 404));
		cases.add(new Case("POST send message", HttpMethod.POST, (f) -> parentThread(f, "/messages"),
				(f) -> Map.of("clientMessageId", Ids.newId(), "body", "matrix"), allow(201, members2), 404));
		cases.add(new Case("PATCH edit own message", HttpMethod.PATCH, (f) -> messageUrl(f, ""), (f) -> Map.of("body", "edited"),
				merge(allow(200, GUARDIAN_A1), allow(403, TEACHER_LEAD_A)), 404));
		cases.add(new Case("DELETE own message", HttpMethod.DELETE, (f) -> messageUrl(f, ""), null,
				merge(allow(204, GUARDIAN_A1), allow(403, TEACHER_LEAD_A)), 404));
		cases.add(new Case("PUT message reaction", HttpMethod.PUT, (f) -> messageUrl(f, "/reaction"),
				(f) -> Map.of("emoji", "👍"), allow(200, members2), 404));
		cases.add(new Case("DELETE message reaction", HttpMethod.DELETE,
				(f) -> messageUrl(f, "/reaction?emoji=" + java.net.URLEncoder.encode("👍", java.nio.charset.StandardCharsets.UTF_8)),
				null, allow(200, members2), 404));
		cases.add(new Case("POST report message", HttpMethod.POST, (f) -> messageUrl(f, "/report"), (f) -> Map.of("reason", "SPAM"),
				merge(allow(204, TEACHER_LEAD_A), allow(409, GUARDIAN_A1)), 404));
		cases.add(new Case("POST translate message", HttpMethod.POST, (f) -> messageUrl(f, "/translation?language=am"), null,
				allow(403, members2), 404));
		cases.add(new Case("POST mark conversation read", HttpMethod.POST, (f) -> parentThread(f, "/read"), (f) -> Map.of(),
				allow(204, members2), 404));
		cases.add(new Case("PUT mute conversation", HttpMethod.PUT, (f) -> parentThread(f, "/mute"),
				(f) -> Map.of("until", java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString()), allow(200, members2), 404));
		cases.add(new Case("DELETE mute conversation", HttpMethod.DELETE, (f) -> parentThread(f, "/mute"), null, allow(204, members2), 404));
		cases.add(new Case("POST leave direct conversation (never allowed)", HttpMethod.POST, (f) -> parentThread(f, "/leave"), null,
				allow(403, members2), 404));

		// --- moderation of a class conversation: its owner and moderators, the school's moderators from outside, nobody else
		Name[] moderators = concat(managers, new Name[] { TEACHER_LEAD_A });
		cases.add(new Case("PATCH conversation settings", HttpMethod.PATCH, (f) -> classThread(f, "", false),
				(f) -> Map.of("postingPolicy", "ALL_MEMBERS"), merge(allow(200, moderators), allow(403, TEACHER_SUBJECT_A, STUDENT_A1)), 404));
		cases.add(new Case("POST hide message", HttpMethod.POST, (f) -> classMessageUrl(f, "/hide", false),
				(f) -> Map.of("reason", "off topic"), merge(allow(204, moderators), allow(403, TEACHER_SUBJECT_A, STUDENT_A1)), 404));
		cases.add(new Case("POST unhide message", HttpMethod.POST, (f) -> classMessageUrl(f, "/unhide", true),
				null, merge(allow(204, moderators), allow(403, TEACHER_SUBJECT_A, STUDENT_A1)), 404));
		cases.add(new Case("POST add group members", HttpMethod.POST, (f) -> staffGroup(f, "/members"),
				(f) -> Map.of("userIds", List.of(userOf(TEACHER_SUBJECT_A))),
				merge(allow(200, concat(managers, new Name[] { TEACHER_LEAD_A })), allow(403, TEACHER_SUBJECT_A)), 404));
		cases.add(new Case("POST remove group member", HttpMethod.POST, (f) -> staffMemberUrl(f, "/remove"),
				(f) -> Map.of("reason", "left the team"),
				merge(allow(200, concat(managers, new Name[] { TEACHER_LEAD_A })), allow(403, TEACHER_SUBJECT_A)), 404));
		cases.add(new Case("POST leave group", HttpMethod.POST, (f) -> staffGroup(f, "/leave"), null,
				allow(204, TEACHER_LEAD_A, TEACHER_SUBJECT_A), 404));
		cases.add(new Case("POST approve student group", HttpMethod.POST, (f) -> pendingGroup(f, "/approve"), null,
				merge(allow(200, concat(managers, new Name[] { TEACHER_LEAD_A })), allow(403, STUDENT_A1)), 404));
		cases.add(new Case("POST reject student group", HttpMethod.POST, (f) -> pendingGroup(f, "/reject"), null,
				merge(allow(200, concat(managers, new Name[] { TEACHER_LEAD_A })), allow(403, STUDENT_A1)), 404));

		// --- blocks
		cases.add(new Case("POST block a member", HttpMethod.POST, (f) -> {
			classThread(f, "", false);
			this.msgOther = this.jdbc.queryForObject("select id from conversation_members where conversation_id = ? and user_id = ?",
					UUID.class, this.msgThread, userOf(TEACHER_SUBJECT_A));
			return api + "me/blocks";
		}, (f) -> Map.of("conversationId", this.msgThread, "memberId", this.msgOther),
				merge(allow(201, TEACHER_LEAD_A, STUDENT_A1), allow(400, TEACHER_SUBJECT_A)), 404));
		cases.add(new Case("DELETE a block of the caller", HttpMethod.DELETE, (f) -> {
			classThread(f, "", false);
			this.msgBlock = Ids.newId();
			this.jdbc.update("insert into user_blocks (id, blocker_id, blocked_id, school_id) values (?, ?, ?, ?)", this.msgBlock,
					userOf(STUDENT_A1), userOf(TEACHER_SUBJECT_A), f.schoolA());
			return api + "me/blocks/" + this.msgBlock;
		}, null, allow(204, STUDENT_A1), 404));

		// --- the audited review: administrators of the school and the safeguarding lead; everybody else who sees the school: 403
		cases.add(school("GET reviewable conversations", HttpMethod.GET, (f) -> {
			adminVisible(f, "");
			return SCHOOLS + f.schoolA() + m + "/review/conversations";
		}, null, 200, managers, minus(sees, concat(managers, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 }))));
		cases.add(school("POST review a conversation", HttpMethod.POST, (f) -> {
			adminVisible(f, "");
			return SCHOOLS + f.schoolA() + m + "/review/conversations/" + this.msgThread + "/read";
		}, (f) -> Map.of("reason", "matrix review of an admin-visible thread"), 200, managers,
				minus(sees, concat(managers, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 }))));
		Name[] notReviewers = minus(sees, concat(managers, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 }));
		cases.add(school("GET message reports", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + m + "/review/reports", null, 200, managers,
				notReviewers));
		cases.add(school("GET students' blocks of adults", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + m + "/review/blocks", null, 200,
				managers, notReviewers));
		return cases;
	}

	/** A student group proposed by A1 that waits for approval in a fresh class of the lead. */
	private String pendingGroup(Fixture f, String suffix) {
		resetMessaging(f);
		UUID classId = freshClass(f);
		UUID other = this.personas.newStudent(f.schoolA(), "matrix-proposed");
		this.personas.addStudentToClass(f.schoolA(), classId, other);
		this.msgThread = msgConversation(f, "GROUP", null, "STUDENT_GROUP", classId, null, false, userOf(STUDENT_A1), "Maths club", "PENDING_APPROVAL");
		msgMember(f, this.msgThread, STUDENT_A1, "MEMBER", "STUDENT", null);
		msgMemberOf(f, this.msgThread, other, "MEMBER", "STUDENT", null);
		return "/api/v1/conversations/" + this.msgThread + suffix;
	}

	// ---- moderation, safeguarding and the platform lock (M13a) -------------------------------------------------------

	/**
	 * The M13 endpoints against every persona of the fixture plus the new roles: a safeguarding lead of school A and of school B,
	 * a platform moderator, a support agent and a platform safeguarding lead. Personas are keyed by name (the fixture names and
	 * the extra ones); the suspended user and anonymous callers get 401. Safeguarding endpoints answer 404 as if nothing existed.
	 */
	private record M13Case(String name, HttpMethod method, Function<Fixture, String> url, Function<Fixture, Object> body,
			Map<String, Integer> allowed, int denied, boolean open) {

		M13Case(String name, HttpMethod method, Function<Fixture, String> url, Function<Fixture, Object> body,
				Map<String, Integer> allowed, int denied) {
			this(name, method, url, body, allowed, denied, false);
		}

	}

	private static Map<String, Integer> m13(int status, String... keys) {
		Map<String, Integer> map = new HashMap<>();
		for (String key : keys) {
			map.put(key, status);
		}
		return map;
	}

	private static Map<String, Integer> m13(Map<String, Integer> a, Map<String, Integer> b) {
		Map<String, Integer> map = new HashMap<>(a);
		map.putAll(b);
		return map;
	}

	private static final String[] M13_MODERATORS_A = { "PLATFORM_ADMIN", "COUNTRY_ADMIN_ET", "ORG_ADMIN", "SCHOOL_ADMIN_A", "LEAD_A",
			"PLATFORM_LEAD" };

	private static final String[] M13_LEADS = { "LEAD_A", "PLATFORM_LEAD" };

	private static final String[] M13_ADMINS = { "PLATFORM_ADMIN", "COUNTRY_ADMIN_ET", "ORG_ADMIN", "SCHOOL_ADMIN_A" };

	/** Members of school A and the roles that see the school (school.read) without the permission: 403 where others get 404. */
	private static final String[] M13_SEE_SCHOOL_A = { "TEACHER_LEAD_A", "TEACHER_SUBJECT_A", "TEACHER_OTHER_A", "STUDENT_A1",
			"STUDENT_A2", "STUDENT_FORMER_A", "CAMPUS_ADMIN_A", "SUPPORT_AGENT" };

	private static final String[] M13_SEE_SCHOOL_A_AND_LEADS = { "TEACHER_LEAD_A", "TEACHER_SUBJECT_A", "TEACHER_OTHER_A", "STUDENT_A1",
			"STUDENT_A2", "STUDENT_FORMER_A", "CAMPUS_ADMIN_A", "SUPPORT_AGENT", "LEAD_A", "PLATFORM_LEAD" };

	private Map<String, Persona> m13Personas(Fixture f) {
		Map<String, Persona> personas = new java.util.LinkedHashMap<>();
		for (Name name : Name.values()) {
			personas.put(name.name(), this.personas.get(name));
		}
		personas.put("LEAD_A", this.personas.safeguardingLead(f.schoolA(), "matrix-lead-a"));
		personas.put("LEAD_B", this.personas.safeguardingLead(f.schoolB(), "matrix-lead-b"));
		personas.put("PLATFORM_MODERATOR", this.personas.platformModerator("matrix-platform-moderator"));
		personas.put("SUPPORT_AGENT", this.personas.supportAgent("matrix-support-agent"));
		this.m13dAgent = personas.get("SUPPORT_AGENT").userId();
		personas.put("PLATFORM_LEAD", this.personas.platformLead("matrix-platform-lead"));
		// an adult with a tutor profile (M25): the owner of the "me" cases of the tutor module
		this.m25Tutor = this.personas.createUser("matrix-tutor", "ACTIVE");
		m25Profile(this.m25Tutor, "UNVERIFIED", "DRAFT");
		personas.put("TUTOR", this.personas.personaFor("matrix-tutor", this.m25Tutor));
		// a verified adult for the tutor directory (M26): a verified phone and a date of birth of 40 years ago, no link to any child
		UUID directoryAdult = this.personas.createUser("matrix-directory-adult", "ACTIVE");
		this.personas.setDateOfBirth(directoryAdult, java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(40));
		personas.put("DIRECTORY_ADULT", this.personas.personaFor("matrix-directory-adult", directoryAdult));
		this.m27Adult = directoryAdult;
		// M49: the marketplace's two platform permissions apart (operations cannot reach money, finance cannot act on listings)
		personas.put("TUTORING_OPS", this.personas.withPlatformPermissions(Permissions.PLATFORM_TUTORING_MANAGE));
		personas.put("TUTORING_FINANCE", this.personas.withPlatformPermissions(Permissions.PLATFORM_TUTORING_FINANCE));
		return personas;
	}

	/** The matrix's support agent (set when the M13 personas are made): the owner of {@link #m13dSession()}. */
	private UUID m13dAgent;

	/** A fresh open support session of the matrix's support agent on a fresh account. */
	private UUID m13dSession() {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into support_access_sessions (id, agent_id, target_user_id, reason_code, reason, opened_at, expires_at)
				values (?, ?, ?, 'OTHER', 'A matrix support session', now(), now() + interval '30 minutes')""", id, this.m13dAgent,
				this.personas.createUser("m13d-session-target", "ACTIVE"));
		return id;
	}

	private UUID m13Post(Fixture f) {
		return feedPost(f, f.class8A(), "PUBLISHED", false, TEACHER_LEAD_A, "TEACHER");
	}

	/** A case of school A about a post of the lead teacher, reported by somebody who is no persona. */
	private UUID m13Case(Fixture f, String status, String decision) {
		UUID post = m13Post(f);
		UUID id = Ids.newId();
		boolean resolved = !"OPEN".equals(status);
		this.jdbc.update("""
				insert into moderation_cases (id, school_id, queue, target_type, target_id, subject_user_id, priority, status, decision,
				                              resolved_at, report_count, reporter_count)
				values (?, ?, 'SCHOOL', 'POST', ?, ?, 'NORMAL', ?, ?, ?, 1, 1)""", id, f.schoolA(), post, userOf(TEACHER_LEAD_A), status, decision,
				resolved ? new java.sql.Timestamp(System.currentTimeMillis()) : null);
		UUID reporter = this.personas.createUser("m13-reporter", "ACTIVE");
		this.jdbc.update("""
				insert into content_reports (id, case_id, reporter_id, reporter_role, school_id, target_type, target_id, reason_code, status)
				values (?, ?, ?, 'GUARDIAN', ?, 'POST', ?, 'OTHER', ?)""", Ids.newId(), id, reporter, f.schoolA(), post, resolved ? "CLOSED" : "OPEN");
		if ("HIDE".equals(decision)) {
			this.jdbc.update("update posts set status = 'HIDDEN', moderation_case_id = ?, moderation_hidden_at = now() where id = ?", id, post);
			this.jdbc.update("insert into moderation_actions (id, case_id, actor_id, action, notes) values (?, ?, ?, 'HIDE', 'matrix hide')", Ids.newId(), id,
					userOf(PLATFORM_ADMIN));
		}
		return id;
	}

	private String m13CaseUrl(Fixture f, String suffix) {
		return "/api/v1/moderation/cases/" + m13Case(f, "OPEN", null) + suffix;
	}

	private UUID m13Incident(Fixture f) {
		try {
			// a fresh teacher each time: raising concerns is rate limited per person
			Persona raiser = this.personas.personaFor("m13-raiser", this.personas.newTeacher(f.schoolA(), "m13-raiser"));
			String response = this.mvc.perform(request(HttpMethod.POST, SCHOOLS + f.schoolA() + "/safeguarding/concerns")
				.with(raiser.bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content(this.json.writeValueAsString(Map.of("category", "CONDUCT", "severity", "LOW", "narrative", "A matrix concern raised by a teacher"))))
				.andReturn()
				.getResponse()
				.getContentAsString();
			return UUID.fromString(this.json.readTree(response).get("id").asString());
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private String m13IncidentUrl(Fixture f, String suffix) {
		return "/api/v1/safeguarding/incidents/" + m13Incident(f) + suffix;
	}

	List<M13Case> moderationCases() {
		List<M13Case> cases = new ArrayList<>();
		Map<String, Integer> moderators = m13(200, M13_MODERATORS_A);
		Map<String, Integer> queueSeers = m13(m13(200, M13_MODERATORS_A), m13(403, M13_SEE_SCHOOL_A));
		Map<String, Integer> adminsWithSchoolRead = m13(m13(200, M13_ADMINS), m13(403, M13_SEE_SCHOOL_A_AND_LEADS));
		String[] everyActive = java.util.Arrays.stream(Name.values()).map(Enum::name).filter((n) -> !n.equals("SUSPENDED_USER")).toArray(String[]::new);

		// --- reporting: any signed-in person who can SEE the target; the author cannot report their own post
		cases.add(new M13Case("POST report a post", HttpMethod.POST, (f) -> "/api/v1/moderation/reports",
				(f) -> Map.of("targetType", "POST", "targetId", m13Post(f), "reasonCode", "SPAM"),
				m13(m13(201, "PLATFORM_ADMIN", "COUNTRY_ADMIN_ET", "ORG_ADMIN", "SCHOOL_ADMIN_A", "TEACHER_SUBJECT_A", "STUDENT_A1", "GUARDIAN_A1"),
						m13(409, "TEACHER_LEAD_A")), 404));
		// --- U-27: a portfolio item is reportable by exactly those who may read it (the one visibility predicate): an approved
		// guardian-level item of student A1 reaches its reviewers (the lead, the Maths subject teacher and the administrators who hold
		// school.portfolios.review) and the student's own guardian; its creator (the student) cannot report their own item; nobody
		// else sees it, so they get the generic 404 (the other student, the former student, a restricted, pending or revoked
		// guardian, the other school's people, the campus administrator, the safeguarding leads)
		cases.add(new M13Case("POST report a portfolio item", HttpMethod.POST, (f) -> "/api/v1/moderation/reports",
				(f) -> Map.of("targetType", "PORTFOLIO_ITEM", "targetId", pfItem(f, "APPROVED", "GUARDIANS"), "reasonCode", "SPAM"),
				m13(m13(201, "PLATFORM_ADMIN", "COUNTRY_ADMIN_ET", "ORG_ADMIN", "SCHOOL_ADMIN_A", "TEACHER_LEAD_A", "TEACHER_SUBJECT_A", "GUARDIAN_A1"),
						m13(409, "STUDENT_A1")), 404));
		// --- U-27: an announcement is reportable by those it reached as an audience member (here: the guardians of class 8A, of whom
		// only GUARDIAN_A1 is in the recipient snapshot); its author cannot report it; managers and the class's other people are not
		// its audience, so they get the generic 404 (the pending, restricted and revoked guardians and the other school's people too)
		cases.add(new M13Case("POST report an announcement", HttpMethod.POST, (f) -> "/api/v1/moderation/reports",
				(f) -> Map.of("targetType", "ANNOUNCEMENT", "targetId", announcementRow(f, "PUBLISHED", false), "reasonCode", "SPAM"),
				m13(m13(201, "GUARDIAN_A1"), m13(409, "TEACHER_LEAD_A")), 404));
		// public (a child on the sign-in screen must see it): nobody is refused, a suspended account and an anonymous caller included
		cases.add(new M13Case("GET emergency information (public)", HttpMethod.GET, (f) -> "/api/v1/safety/emergency-info?country=ET", null,
				m13(200), 200, true));

		// t1 report cards (M41): public like the emergency information (a printed document is checked by anybody who holds it)
		cases.add(new M13Case("POST check a printed document (public)", HttpMethod.POST, (f) -> "/api/v1/documents/verify",
				(f) -> Map.of("token", Ids.newId().toString().replace("-", "").substring(10)), m13(200), 200, true));

		// --- queues and cases
		cases.add(new M13Case("GET the school's moderation queue", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/moderation/cases", null, queueSeers, 404));
		cases.add(new M13Case("GET the platform moderation queue", HttpMethod.GET, (f) -> "/api/v1/platform/moderation/cases", null,
				m13(200, "PLATFORM_ADMIN", "PLATFORM_MODERATOR", "PLATFORM_LEAD"), 403));
		cases.add(new M13Case("GET a case", HttpMethod.GET, (f) -> m13CaseUrl(f, ""), null, moderators, 404));
		cases.add(new M13Case("GET the case-bound content", HttpMethod.GET, (f) -> m13CaseUrl(f, "/content"), null, moderators, 404));
		cases.add(new M13Case("POST assign a case", HttpMethod.POST, (f) -> m13CaseUrl(f, "/assign"), (f) -> Map.of(), moderators, 404));
		cases.add(new M13Case("POST decide a case", HttpMethod.POST, (f) -> m13CaseUrl(f, "/decision"),
				(f) -> Map.of("decision", "NO_ACTION", "reason", "Reviewed by the matrix, nothing to do"), moderators, 404));
		cases.add(new M13Case("POST refer a case up", HttpMethod.POST, (f) -> m13CaseUrl(f, "/refer-up"),
				(f) -> Map.of("reason", "Handing it up to the platform queue"), moderators, 404));
		cases.add(new M13Case("POST reopen a case", HttpMethod.POST, (f) -> "/api/v1/moderation/cases/" + m13Case(f, "RESOLVED", "NO_ACTION") + "/reopen",
				(f) -> Map.of("reason", "New information, opening it again"), moderators, 404));
		cases.add(new M13Case("POST restore hidden content", HttpMethod.POST, (f) -> "/api/v1/moderation/cases/" + m13Case(f, "RESOLVED", "HIDE") + "/restore",
				(f) -> Map.of("reason", "Restoring the content as agreed"), moderators, 404));
		cases.add(new M13Case("POST lift a suspension", HttpMethod.POST, (f) -> "/api/v1/moderation/cases/" + m13Case(f, "RESOLVED", "NO_ACTION") + "/lift-suspension",
				(f) -> Map.of("reason", "Lifting the suspension of the case"), m13(409, M13_MODERATORS_A), 404));
		cases.add(new M13Case("PUT case priority (leads only)", HttpMethod.PUT, (f) -> m13CaseUrl(f, "/priority"), (f) -> Map.of("priority", "HIGH"),
				m13(m13(200, M13_LEADS), m13(403, M13_ADMINS)), 404));
		cases.add(new M13Case("PUT case legal hold", HttpMethod.PUT, (f) -> m13CaseUrl(f, "/legal-hold"), (f) -> Map.of("held", true),
				m13(200, "LEAD_A", "PLATFORM_LEAD", "PLATFORM_ADMIN", "PLATFORM_MODERATOR"), 404));
		// --- platform administration (M13d): exact search, locks, the support view, health and the audit counts
		String[] lockers = { "PLATFORM_ADMIN", "PLATFORM_MODERATOR" };
		cases.add(new M13Case("POST search one account", HttpMethod.POST, (f) -> "/api/v1/platform/users/search",
				(f) -> Map.of("id", this.personas.createUser("m13d-search", "ACTIVE").toString()),
				m13(200, "PLATFORM_ADMIN", "PLATFORM_MODERATOR", "SUPPORT_AGENT"), 403));
		cases.add(new M13Case("POST lock an account", HttpMethod.POST, (f) -> "/api/v1/platform/users/" + this.personas.createUser("m13-lock", "ACTIVE") + "/lock",
				(f) -> Map.of("reasonCode", "ABUSE", "note", "Locked by the matrix"), m13(200, lockers), 403));
		cases.add(new M13Case("POST unlock an account", HttpMethod.POST, (f) -> "/api/v1/platform/users/" + this.personas.createUser("m13-unlock", "LOCKED") + "/unlock",
				(f) -> Map.of("reasonCode", "OTHER"), m13(200, lockers), 403));
		cases.add(new M13Case("GET an account's lock history", HttpMethod.GET,
				(f) -> "/api/v1/platform/users/" + this.personas.createUser("m13d-history", "ACTIVE") + "/lock-history", null, m13(200, lockers), 403));
		// u51: only platform administrators reset another account's second factor (this account has none: 409 mfa.not_enrolled)
		cases.add(new M13Case("POST reset an account's second factor", HttpMethod.POST,
				(f) -> "/api/v1/platform/users/" + this.personas.createUser("u51-reset", "ACTIVE") + "/mfa/reset",
				(f) -> Map.of("reasonCode", "LOST_DEVICE"), m13(409, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("POST open a support session", HttpMethod.POST, (f) -> "/api/v1/platform/support/sessions",
				(f) -> Map.of("userId", this.personas.createUser("m13d-support-target", "ACTIVE"), "reasonCode", "SIGN_IN_PROBLEM",
						"reason", "The matrix checks who may open a support view"),
				m13(201, "PLATFORM_ADMIN", "SUPPORT_AGENT"), 403));
		cases.add(new M13Case("GET my open support sessions", HttpMethod.GET, (f) -> "/api/v1/platform/support/sessions/mine", null,
				m13(200, "PLATFORM_ADMIN", "SUPPORT_AGENT"), 403));
		// the session belongs to the matrix support agent: a platform administrator may use the endpoint but not this session (404)
		cases.add(new M13Case("GET the support view of a session", HttpMethod.GET, (f) -> "/api/v1/platform/support/sessions/" + m13dSession() + "/account",
				null, m13(m13(200, "SUPPORT_AGENT"), m13(404, "PLATFORM_ADMIN")), 403));
		cases.add(new M13Case("POST close a support session", HttpMethod.POST, (f) -> "/api/v1/platform/support/sessions/" + m13dSession() + "/close",
				null, m13(m13(204, "SUPPORT_AGENT"), m13(404, "PLATFORM_ADMIN")), 403));
		cases.add(new M13Case("GET the support session oversight list", HttpMethod.GET, (f) -> "/api/v1/platform/support/sessions", null,
				m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("GET the system health overview", HttpMethod.GET, (f) -> "/api/v1/platform/health/overview", null,
				m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("GET audit counts per action", HttpMethod.GET, (f) -> "/api/v1/platform/audit-logs/counts?actionPrefix=safeguarding.", null,
				m13(200, "PLATFORM_ADMIN"), 403));
		// --- release-gate analytics (M14a): the platform report is for platform administrators; a school's own numbers for the
		// holders of school.settings.manage there (members without it get 403, strangers 404)
		cases.add(new M13Case("GET the platform release-gate analytics", HttpMethod.GET, (f) -> "/api/v1/platform/analytics/release-gates", null,
				m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("GET the platform release-gate analytics of one school", HttpMethod.GET,
				(f) -> "/api/v1/platform/analytics/release-gates?schoolId=" + f.schoolA(), null, m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("GET a school's analytics summary", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/analytics/summary", null,
				m13(m13(200, M13_ADMINS), m13(403, M13_SEE_SCHOOL_A_AND_LEADS)), 404));

		// --- leads and the capability the settings screens need
		cases.add(new M13Case("GET safeguarding capability", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/safeguarding/capability", null, adminsWithSchoolRead, 404));
		cases.add(new M13Case("GET safeguarding leads", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/safeguarding/leads", null, adminsWithSchoolRead, 404));
		cases.add(new M13Case("POST designate a safeguarding lead", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/safeguarding/leads",
				(f) -> Map.of("userId", this.personas.newStaff(f.schoolA(), "m13-new-lead", "SUPPORT_STAFF")),
				m13(m13(201, M13_ADMINS), m13(403, M13_SEE_SCHOOL_A_AND_LEADS)), 404));
		cases.add(new M13Case("DELETE a safeguarding lead", HttpMethod.DELETE, (f) -> {
			this.personas.ensureSafeguardingLead(f.schoolA());
			UUID extra = this.personas.newStaff(f.schoolA(), "m13-removable-lead", "SUPPORT_STAFF");
			this.personas.grant(extra, com.nemaz.school.authorization.RoleCodes.SAFEGUARDING_LEAD, AccessScope.school(f.schoolA()));
			return SCHOOLS + f.schoolA() + "/safeguarding/leads/" + extra;
		}, null, m13(m13(204, M13_ADMINS), m13(403, M13_SEE_SCHOOL_A_AND_LEADS)), 404));

		// --- incidents: leads only; everybody else, administrators and platform administrators included, gets 404
		cases.add(new M13Case("POST raise a concern (active staff)", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/safeguarding/concerns",
				(f) -> Map.of("category", "WELLBEING", "severity", "LOW", "narrative", "A matrix concern about a pupil's wellbeing"),
				m13(201, "TEACHER_LEAD_A", "TEACHER_SUBJECT_A", "TEACHER_OTHER_A", "LEAD_A", "PLATFORM_LEAD"), 404));
		cases.add(new M13Case("GET the school's incidents", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/safeguarding/incidents", null, m13(200, M13_LEADS), 404));
		cases.add(new M13Case("GET the platform's incidents", HttpMethod.GET, (f) -> "/api/v1/platform/safeguarding/incidents", null, m13(200, "PLATFORM_LEAD"), 404));
		cases.add(new M13Case("GET an incident's metadata", HttpMethod.GET, (f) -> m13IncidentUrl(f, ""), null, m13(200, M13_LEADS), 404));
		cases.add(new M13Case("POST open an incident", HttpMethod.POST, (f) -> m13IncidentUrl(f, "/open"), (f) -> Map.of("reason", "TRIAGE"), m13(200, M13_LEADS), 404));
		cases.add(new M13Case("POST add an incident note", HttpMethod.POST, (f) -> m13IncidentUrl(f, "/notes"), (f) -> Map.of("note", "A matrix note"), m13(201, M13_LEADS), 404));
		cases.add(new M13Case("POST change an incident's status", HttpMethod.POST, (f) -> m13IncidentUrl(f, "/status"), (f) -> Map.of("status", "INVESTIGATING"),
				m13(200, M13_LEADS), 404));
		cases.add(new M13Case("POST assign an incident", HttpMethod.POST, (f) -> m13IncidentUrl(f, "/assign"), (f) -> Map.of("assigneeId", userOf(PLATFORM_ADMIN)),
				m13(400, M13_LEADS), 404));
		cases.add(new M13Case("POST record guardians informed", HttpMethod.POST, (f) -> m13IncidentUrl(f, "/guardian-informed"), (f) -> Map.of(), m13(200, M13_LEADS), 404));
		cases.add(new M13Case("POST record a referral", HttpMethod.POST, (f) -> m13IncidentUrl(f, "/referral"), (f) -> Map.of("referredTo", "The local authority"),
				m13(200, M13_LEADS), 404));
		cases.add(new M13Case("PUT incident legal hold", HttpMethod.PUT, (f) -> m13IncidentUrl(f, "/legal-hold"), (f) -> Map.of("held", true), m13(200, M13_LEADS), 404));
		cases.add(new M13Case("PUT platform incident legal hold", HttpMethod.PUT, (f) -> "/api/v1/platform/safeguarding/incidents/" + m13Incident(f) + "/legal-hold",
				(f) -> Map.of("held", true), m13(200, "PLATFORM_ADMIN", "PLATFORM_MODERATOR", "PLATFORM_LEAD"), 403));
		// --- sms production delivery: configuration, limits, alerts, the summary and the test message are for platform administrators
		// (platform.sms.read / platform.sms.manage, PLATFORM scope only: a country, organization or school administrator gets 403)
		String sms = "/api/v1/platform/sms";
		cases.add(new M13Case("GET the SMS delivery overview", HttpMethod.GET, (f) -> sms + "/overview", null, m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("GET the SMS delivery summary", HttpMethod.GET, (f) -> sms + "/summary?hours=24", null,
				m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("GET the SMS alerts", HttpMethod.GET, (f) -> sms + "/alerts", null, m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("PUT an SMS provider", HttpMethod.PUT, (f) -> sms + "/providers/matrix-provider",
				(f) -> Map.of("kind", "AFRICASTALKING", "displayName", "Matrix provider", "enabled", false, "config",
						Map.of("username", "school", "apiKeySecretRef", "SCHOOL_SMS_SECRET_MATRIX")),
				m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("PUT an SMS country", HttpMethod.PUT, (f) -> sms + "/countries/KE",
				(f) -> Map.of("signinEnabled", false, "providerIds", List.of()), m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("PUT the SMS limits", HttpMethod.PUT, (f) -> sms + "/limits",
				(f) -> Map.of("values", Map.of("sms.signin.codes_per_phone_per_hour", 5)), m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("PUT the SMS deny list", HttpMethod.PUT, (f) -> sms + "/deny-prefixes",
				(f) -> Map.of("prefixes", com.nemaz.school.sms.application.SmsLimitKeys.BASELINE_DENY_PREFIXES), m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("POST acknowledge an unknown SMS alert", HttpMethod.POST,
				(f) -> sms + "/alerts/00000000-0000-7000-8000-000000000001/acknowledge", null, m13(404, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("POST an SMS test message to one's own number", HttpMethod.POST, (f) -> sms + "/test-send", null,
				m13(200, "PLATFORM_ADMIN"), 403));
		cases.addAll(tutorCases());
		return cases;
	}

	// ---- t4 tutors: onboarding and verification (M25) ---------------------------------------------------------------

	/** The matrix's tutor (set when the M13 personas are made): an adult with a tutor profile, the owner of the "me" cases. */
	private UUID m25Tutor;

	private static final String TUTORS = "/api/v1/tutors";

	private static final String TUTOR_REVIEW = "/api/v1/platform/tutors";

	private static final String TUTOR_DIRECTORY = "/api/v1/tutor-directory";

	/** The directory is switched off by default: the cases that reach tutor endpoints turn it on (the matrix clears settings after each run). */
	private void tutorsOn() {
		this.settingsService.set("tutor_directory.enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(true),
				userOf(PLATFORM_ADMIN));
	}

	private UUID m25Media(UUID owner) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status)
				values (?, ?, 'VERIFICATION_DOC', 'USER', ?, 'school-media-test', ?, 'application/pdf', 'DOCUMENT', 1000, 'READY')""", id, owner, owner,
				"users/" + owner + "/verification-doc/" + id + "/original");
		return id;
	}

	private void m25Profile(UUID user, String verification, String listing) {
		this.jdbc.update("""
				insert into tutor_profiles (user_id, country_code, headline, bio, adult_confirmed_at, verification_status, verified_at, listing_status,
				                            listing_submitted_at, listing_content_rev)
				values (?, 'ET', 'Matrix headline', 'Matrix bio', now(), ?, case when ? = 'VERIFIED' then now() end, ?, case when ? = 'PENDING_REVIEW' then now() end, 1)""",
				user, verification, verification, listing, listing);
	}

	private static final String BILLING = "/api/v1/platform/billing";

	/** A price version of the tutor plan (a standard price started a random time ago so that rows never collide). */
	private UUID m27Price() {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into plan_prices (id, plan_id, country_code, currency_code, amount_minor, kind, effective_from)
				select ?, id, 'ET', 'ETB', 100000, 'STANDARD', now() - make_interval(secs => ?) from subscription_plans where code = 'TUTOR_PRO'""", id,
				(double) (3600 + (id.getLeastSignificantBits() & 0xFFFFF)));
		return id;
	}

	/** An invoice of the tutor in the given state (VOID and ISSUED only: a paid one needs a payment). The matrix removes them after the run. */
	private UUID m27Invoice(UUID tutor, String status) {
		UUID id = Ids.newId();
		UUID price = m27Price();
		Integer profiles = this.jdbc.queryForObject("select count(*) from tutor_profiles where user_id = ?", Integer.class, tutor);
		if (profiles == null || profiles == 0) {
			m25Profile(tutor, "UNVERIFIED", "DRAFT");
		}
		this.jdbc.update("""
				insert into platform_invoices (id, invoice_no, subscriber_type, tutor_id, plan_id, price_id, country_code, billing_period, description, period_start,
				                               period_end, currency_code, amount_minor, standard_amount_minor, status, issued_at, due_date, void_reason_code, voided_at)
				select ?, ?, 'TUTOR', ?, p.id, ?, 'ET', 'MONTHLY', 'TUTOR_PRO MONTHLY', current_date, current_date + 30, 'ETB', 100000, 100000, ?, now(),
				       current_date + 14, case when ? = 'VOID' then 'OTHER' end, case when ? = 'VOID' then now() end
				  from subscription_plans p where p.code = 'TUTOR_PRO'""", id, "PI-9999-" + id.toString().substring(24), tutor, price, status, status, status);
		return id;
	}

	/** A request of the tutor in the given status with a pending document for the national id. */
	private UUID m25Request(UUID tutor, String status) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into tutor_verification_requests (id, tutor_id, country_code, status, submitted_at) values (?, ?, 'ET', ?, case when ? = 'DRAFT' then null else now() end)",
				id, tutor, status, status);
		this.jdbc.update("""
				insert into tutor_verification_documents (request_id, requirement_id, media_id)
				select ?, id, ? from verification_requirements where country_code = 'ET' and code = 'NATIONAL_ID'""", id, m25Media(tutor));
		return id;
	}

	/** Puts the matrix's own tutor into a known state: "fresh", "draft" (a draft with its document), "verified" or "submitted". */
	private UUID m25Reset(String stage) {
		tutorsOn();
		UUID t = this.m25Tutor;
		this.jdbc.update("delete from tutor_verification_requests where tutor_id = ?", t);
		this.jdbc.update("delete from tutor_qualifications where tutor_id = ?", t);
		this.jdbc.update("""
				update tutor_profiles set verification_status = ?, verified_at = case when ? = 'VERIFIED' then now() end, listing_status = 'DRAFT',
				       headline = 'Matrix headline', bio = 'Matrix bio', photo_media_id = null where user_id = ?""",
				"verified".equals(stage) ? "VERIFIED" : "submitted".equals(stage) ? "PENDING_REVIEW" : "UNVERIFIED", "verified".equals(stage) ? "VERIFIED" : "", t);
		if ("draft".equals(stage)) {
			m25Request(t, "DRAFT");
		}
		if ("submitted".equals(stage)) {
			m25Request(t, "PENDING_REVIEW");
		}
		return t;
	}

	private UUID m25Qualification() {
		m25Reset("fresh");
		UUID id = Ids.newId();
		this.jdbc.update("insert into tutor_qualifications (id, tutor_id, qualification_type, title) values (?, ?, 'DEGREE', 'Matrix degree')", id, this.m25Tutor);
		return id;
	}

	/** A tutor who is somebody else (not a persona), UNVERIFIED with a submitted request: for the reviewers' cases. */
	private UUID m25Submitted() {
		UUID tutor = this.personas.createUser("m25-submitted", "ACTIVE");
		m25Profile(tutor, "PENDING_REVIEW", "DRAFT");
		this.m25Request = m25Request(tutor, "PENDING_REVIEW");
		return tutor;
	}

	private UUID m25Request;

	private UUID m25RequestId() {
		m25Submitted();
		return this.m25Request;
	}

	// ---- t4 tutor inquiries (M27a, Messaging_Rules R14) -------------------------------------------------------------

	@Autowired
	com.nemaz.school.consent.PlatformNotices platformNotices;

	/** The matrix's verified adult (DIRECTORY_ADULT): the inquirer of the inquiries the member cases read. */
	private UUID m27Adult;

	/** The case-bound read needs the case of the conversation its URL names: the URL lambda sets it, the body lambda reads it. */
	private UUID m27Case;

	private static final String TUTOR_INQUIRIES = "/api/v1/tutor-inquiries";

	private UUID m27Version(com.nemaz.school.consent.PlatformNotices.Notice notice) {
		return this.platformNotices.current(notice, "ET", "en").orElseThrow().versionId();
	}

	private void m27AcceptTerms(UUID tutor) {
		this.platformNotices.accept(tutor, com.nemaz.school.consent.PlatformNotices.Notice.TUTOR_TERMS, "ET",
				m27Version(com.nemaz.school.consent.PlatformNotices.Notice.TUTOR_TERMS));
	}

	/** A live paid run of the tutor's listing subscription (M27 part B), unless one exists. */
	private void m27aSubscribe(UUID tutor) {
		this.jdbc.update("""
				insert into subscriptions (plan_id, subscriber_type, tutor_id, status, current_period_start, current_period_end, grace_ends_at)
				select id, 'TUTOR', ?, 'ACTIVE', now() - interval '1 day', now() + interval '10 years', now() + interval '10 years 7 days'
				  from subscription_plans where code = 'TUTOR_PRO'
				   and not exists (select 1 from subscriptions s where s.tutor_id = ? and s.status in ('TRIALING', 'ACTIVE', 'PAST_DUE'))""", tutor, tutor);
	}

	/** A fresh tutor in the directory (verified, listed, subscribed, the terms accepted) who is no persona. */
	private UUID m27ListedTutor() {
		tutorsOn();
		UUID tutor = this.personas.createUser("m27-listed", "ACTIVE");
		m25Profile(tutor, "VERIFIED", "LISTED");
		m27aSubscribe(tutor);
		m27AcceptTerms(tutor);
		return tutor;
	}

	/**
	 * A fresh, open inquiry between the matrix's tutor (VERIFIED, so in good standing) and DIRECTORY_ADULT, with one message; the
	 * pair's earlier inquiries are closed and their blocks lifted first. Returns the inquiry id.
	 */
	private UUID m27Inquiry() {
		m25Reset("verified");
		UUID tutor = this.m25Tutor;
		UUID adult = this.m27Adult;
		// a live listing: an inquiry is writable only while the tutor's listing is live
		this.jdbc.update("update tutor_profiles set listing_status = 'LISTED', listing_approved_rev = listing_content_rev where user_id = ?", tutor);
		m27aSubscribe(tutor);
		this.jdbc.update("delete from tutor_inquiry_blocks where blocker_id in (?, ?)", tutor, adult);
		this.jdbc.update("""
				update tutor_inquiries set status = 'CLOSED', closed_reason = 'INQUIRER', closed_at = now()
				 where tutor_id = ? and inquirer_id = ? and status in ('OPEN', 'REPLIED')""", tutor, adult);
		UUID conversation = Ids.newId();
		this.jdbc.update("""
				insert into conversations (id, conversation_type, school_id, created_by, status, last_message_at, activity_at)
				values (?, 'TUTOR_INQUIRY', null, ?, 'ACTIVE', now(), now())""", conversation, adult);
		UUID adultMember = Ids.newId();
		this.jdbc.update("insert into conversation_members (id, conversation_id, school_id, user_id, member_role, acting_as) values (?, ?, null, ?, 'MEMBER', 'INQUIRER')",
				adultMember, conversation, adult);
		this.jdbc.update("insert into conversation_members (id, conversation_id, school_id, user_id, member_role, acting_as) values (?, ?, null, ?, 'MEMBER', 'TUTOR')",
				Ids.newId(), conversation, tutor);
		UUID inquiry = Ids.newId();
		this.jdbc.update("""
				insert into tutor_inquiries (id, tutor_id, inquirer_id, inquirer_role, learner_age_band, conversation_id, family_notice_version_id,
				                             client_request_id)
				values (?, ?, ?, 'PARENT', 'PRIMARY', ?, ?, ?)""", inquiry, tutor, adult, conversation,
				m27Version(com.nemaz.school.consent.PlatformNotices.Notice.TUTOR_FAMILY_NOTICE), Ids.newId());
		this.jdbc.update("""
				insert into messages (id, conversation_id, school_id, sender_id, sender_member_id, message_type, body, client_message_id, status, seq, sent_at,
				                      notified_at)
				values (?, ?, null, ?, ?, 'TEXT', 'A matrix question', ?, 'SENT', nextval('message_seq'), now(), now())""", Ids.newId(), conversation,
				adult, adultMember, Ids.newId());
		return inquiry;
	}

	private String m27Url(String suffix) {
		return TUTOR_INQUIRIES + "/" + m27Inquiry() + suffix;
	}

	/** An open PLATFORM case about the message of a fresh inquiry, reported by somebody who is no persona; returns the conversation. */
	private UUID m27ReportedConversation() {
		UUID inquiry = m27Inquiry();
		UUID conversation = this.jdbc.queryForObject("select conversation_id from tutor_inquiries where id = ?", UUID.class, inquiry);
		UUID message = this.jdbc.queryForObject("select id from messages where conversation_id = ? limit 1", UUID.class, conversation);
		UUID caseId = Ids.newId();
		this.jdbc.update("""
				insert into moderation_cases (id, school_id, queue, target_type, target_id, subject_user_id, priority, status, report_count, reporter_count)
				values (?, null, 'PLATFORM', 'MESSAGE', ?, ?, 'NORMAL', 'OPEN', 1, 1)""", caseId, message, this.m27Adult);
		this.jdbc.update("""
				insert into content_reports (id, case_id, reporter_id, reporter_role, school_id, target_type, target_id, reason_code, status)
				values (?, ?, ?, 'OTHER', null, 'MESSAGE', ?, 'OTHER', 'OPEN')""", Ids.newId(), caseId, this.personas.createUser("m27-reporter", "ACTIVE"),
				message);
		this.m27Case = caseId;
		return conversation;
	}

	List<M13Case> tutorInquiryCases() {
		List<M13Case> cases = new ArrayList<>();
		Map<String, Integer> students = m13(404, "STUDENT_A1", "STUDENT_A2", "STUDENT_FORMER_A", "STUDENT_B1");
		Map<String, Integer> members = m13(200, "TUTOR", "DIRECTORY_ADULT");
		// what every adult may ask; a child account has no tutor inquiry at all (404)
		cases.add(new M13Case("GET tutor inquiry capabilities", HttpMethod.GET, (f) -> {
			tutorsOn();
			return TUTOR_INQUIRIES + "/capabilities";
		}, null, students, 200));
		cases.add(new M13Case("GET my tutor inquiries", HttpMethod.GET, (f) -> {
			tutorsOn();
			return TUTOR_INQUIRIES;
		}, null, students, 200));
		cases.add(new M13Case("GET my tutor inquiry blocks", HttpMethod.GET, (f) -> {
			tutorsOn();
			return TUTOR_INQUIRIES + "/blocks";
		}, null, students, 200));
		// starting: verified adults only (a guardian with an ACTIVE link, an adult with a date of birth); a tutor never starts (403);
		// everybody else is refused (403), students meet 404
		cases.add(new M13Case("POST start a tutor inquiry", HttpMethod.POST, (f) -> {
			tutorsOn();
			return TUTOR_INQUIRIES;
		}, (f) -> Map.of("tutorId", m27ListedTutor(), "inquirerRole", "PARENT", "ageBand", "PRIMARY", "body", "A matrix question",
				"clientRequestId", Ids.newId(), "familyNoticeVersionId", m27Version(com.nemaz.school.consent.PlatformNotices.Notice.TUTOR_FAMILY_NOTICE)),
				m13(m13(201, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT"), students), 403));
		// one inquiry: its two members only; everybody else (school staff, reviewers and platform staff included) meets 404
		cases.add(new M13Case("GET a tutor inquiry", HttpMethod.GET, (f) -> m27Url(""), null, members, 404));
		cases.add(new M13Case("GET tutor inquiry messages", HttpMethod.GET, (f) -> m27Url("/messages"), null, members, 404));
		cases.add(new M13Case("POST a tutor inquiry message", HttpMethod.POST, (f) -> m27Url("/messages"),
				(f) -> Map.of("body", "A matrix reply", "clientMessageId", Ids.newId()), m13(201, "TUTOR", "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("POST mark a tutor inquiry read", HttpMethod.POST, (f) -> m27Url("/read"), null, m13(204, "TUTOR", "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("POST close a tutor inquiry", HttpMethod.POST, (f) -> m27Url("/close"), null, members, 404));
		cases.add(new M13Case("POST block in a tutor inquiry", HttpMethod.POST, (f) -> m27Url("/block"), null, m13(201, "TUTOR", "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("DELETE a tutor inquiry block", HttpMethod.DELETE, (f) -> {
			tutorsOn();
			UUID id = Ids.newId();
			this.jdbc.update("insert into tutor_inquiry_blocks (id, blocker_id, blocked_id) values (?, ?, ?)", id, this.m27Adult,
					this.personas.createUser("m27-blocked", "ACTIVE"));
			return TUTOR_INQUIRIES + "/blocks/" + id;
		}, null, m13(204, "DIRECTORY_ADULT"), 404));
		// the case-bound read: platform moderators through an open case of the conversation; nobody else, whatever their role
		cases.add(new M13Case("POST case-read a tutor conversation", HttpMethod.POST,
				(f) -> "/api/v1/platform/tutor-inquiries/conversations/" + m27ReportedConversation() + "/case-read",
				(f) -> Map.of("caseId", this.m27Case, "reason", "A matrix read of a reported conversation"),
				m13(200, "PLATFORM_ADMIN", "PLATFORM_MODERATOR", "PLATFORM_LEAD"), 403));
		// the ban markers of a case: platform moderators only (kinds and dates, never a value), clearing one with a reason
		Map<String, Integer> platformModerators = m13(200, "PLATFORM_ADMIN", "PLATFORM_MODERATOR", "PLATFORM_LEAD");
		cases.add(new M13Case("GET the tutor ban markers of a case", HttpMethod.GET, (f) -> "/api/v1/platform/tutors/ban-markers?caseId=" + Ids.newId(), null,
				platformModerators, 403));
		cases.add(new M13Case("POST clear a tutor ban marker", HttpMethod.POST, (f) -> {
			UUID id = Ids.newId();
			this.jdbc.update("insert into tutor_ban_markers (id, kind, key_id, marker_hash, case_id) values (?, 'PHONE', 't1', ?, ?)", id,
					String.format("%064x", new java.math.BigInteger(1, java.nio.ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
						.putLong(id.getLeastSignificantBits()).array())), Ids.newId());
			return "/api/v1/platform/tutors/ban-markers/" + id + "/clear";
		}, (f) -> Map.of("reason", "A matrix check of the clear path"), m13(204, "PLATFORM_ADMIN", "PLATFORM_MODERATOR", "PLATFORM_LEAD"), 403));
		// the tutor terms: the tutor's own, everybody else has no profile (404)
		cases.add(new M13Case("GET my tutor terms", HttpMethod.GET, (f) -> {
			m25Reset("fresh");
			return TUTORS + "/me/terms";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST accept my tutor terms", HttpMethod.POST, (f) -> {
			m25Reset("fresh");
			return TUTORS + "/me/terms/accept";
		}, (f) -> Map.of("versionId", m27Version(com.nemaz.school.consent.PlatformNotices.Notice.TUTOR_TERMS)), m13(200, "TUTOR"), 404));
		return cases;
	}

	// ---- t4 tutor marketplace: services, days off, slots, saved tutors and learners (M44) ----------------------------------

	/** The marketplace is open and the platform takes no commission (so no price floor and no exchange rate are in the way of a service). */
	private void m44On() {
		tutorsOn();
		this.settingsService.set("tutoring.enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.settingsService.set("tutoring.commission_enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(false), userOf(PLATFORM_ADMIN));
	}

	/** The subject of the last service made by {@link #m44Service}. */
	private UUID m44Subject;

	/** A service of the tutor (online, video, active, one price) with a subject of its own; the tutor's earlier services are removed first. */
	private UUID m44Service(UUID tutor) {
		this.jdbc.update("delete from tutor_services where tutor_id = ?", tutor);
		this.jdbc.update("delete from tutor_subjects where tutor_id = ?", tutor);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into tutor_subjects (id, tutor_id, subject_name) values (?, ?, 'Matrix maths')", subject, tutor);
		UUID service = Ids.newId();
		this.jdbc.update("""
				insert into tutor_services (id, tutor_id, delivery_mode, media_format, status) values (?, ?, 'ONLINE', 'VIDEO', 'ACTIVE')""", service, tutor);
		this.jdbc.update("insert into tutor_service_subjects (service_id, tutor_subject_id) values (?, ?)", service, subject);
		this.jdbc.update("insert into tutor_service_prices (service_id, duration_minutes, price_minor, currency_code) values (?, 60, 10000, 'ETB')", service);
		this.m44Subject = subject;
		return service;
	}

	/** A tutor in the directory (verified, listed, subscribed) with one service: the answer is the tutor and the service. */
	private UUID[] m44Listed() {
		m44On();
		UUID listed = this.personas.createUser("m44-listed", "ACTIVE");
		m25Profile(listed, "VERIFIED", "LISTED");
		this.jdbc.update("""
				insert into subscriptions (plan_id, subscriber_type, tutor_id, status, current_period_start, current_period_end, grace_ends_at)
				select id, 'TUTOR', ?, 'ACTIVE', now() - interval '1 day', now() + interval '10 years', now() + interval '10 years 7 days'
				  from subscription_plans where code = 'TUTOR_PRO'""", listed);
		return new UUID[] { listed, m44Service(listed) };
	}

	private UUID m44Learner() {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into tutoring_learners (id, owner_user_id, kind, first_name, birth_year, birth_month) values (?, ?, 'OWN', ?, 2015, 3)""", id, this.m27Adult, "Matrix " + id.toString().substring(24));
		return id;
	}

	// ---- t4 tutor marketplace: individual online lessons (M46) -------------------------------------------------------------

	/** The marketplace, its payments and the simulated payment provider of the tutor country are on. */
	private void m46On() {
		m44On();
		this.settingsService.set("tutoring.payments_enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.jdbc.update("""
				insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values ('ET', 'SIMULATED', true, 0)
				on conflict (country_code, provider_code) do update set is_enabled = true""");
		// the verified adults of the matrix accepted the family notice of online lessons (a hold needs it)
		for (UUID adult : new UUID[] { this.m27Adult, userOf(GUARDIAN_A1), userOf(GUARDIAN_OF_A2) }) {
			this.jdbc.update("""
					insert into consent_records (id, policy_version_id, consent_type, subject_user_id, granted_by_user_id, decision, method, created_at)
					select uuidv7(), v.id, 'TUTORING_FAMILY_NOTICE', ?, ?, 'GRANTED', 'IN_APP', now()
					  from policy_versions v join policy_documents d on d.id = v.policy_document_id
					 where d.policy_type = 'TUTORING_FAMILY_NOTICE' and d.country_code = 'ET' and d.school_id is null and v.published_at is not null
					   and not exists (select 1 from consent_records c where c.subject_user_id = ? and c.consent_type = 'TUTORING_FAMILY_NOTICE')
					 order by v.effective_from desc limit 1""", adult, adult, adult);
		}
	}

	/** The current version of the family notice of online lessons of the tutor country. */
	private UUID m46NoticeVersion() {
		return this.jdbc.queryForObject("""
				select v.id from policy_versions v join policy_documents d on d.id = v.policy_document_id
				 where d.policy_type = 'TUTORING_FAMILY_NOTICE' and d.country_code = 'ET' and d.school_id is null and v.published_at is not null
				 order by v.effective_from desc, v.language_code limit 1""", UUID.class);
	}

	/** Distinct start hours for the holds of the matrix's verified adult (a learner is never in two lessons at once). */
	private int m46Slot;

	private UUID[] m46Listed;

	/** A tutor in the directory with one service and weekly windows open all day (UTC): the tutor and the service. */
	private UUID[] m46BookableTutor() {
		UUID[] listed = m44Listed();
		for (int day = 1; day <= 7; day++) {
			this.jdbc.update("insert into tutor_availability (tutor_id, day_of_week, start_time, end_time, timezone) values (?, ?, '00:00', '23:30', 'UTC')", listed[0], day);
		}
		this.m46Listed = listed;
		return listed;
	}

	/** A fresh adult learner (OWN, born 1990) of the matrix's verified adult: no minors rule in the way of the join case. */
	private UUID m46AdultLearner() {
		UUID id = Ids.newId();
		this.jdbc.update("insert into tutoring_learners (id, owner_user_id, kind, first_name, birth_year, birth_month) values (?, ?, 'OWN', ?, 1990, 3)", id,
				this.m27Adult, "Adult " + id.toString().substring(24));
		return id;
	}

	/** The SELF learner of the matrix's verified adult (made once). */
	private UUID m46SelfLearner() {
		this.jdbc.update("insert into tutoring_learners (owner_user_id, kind) values (?, 'SELF') on conflict do nothing", this.m27Adult);
		return this.jdbc.queryForObject("select id from tutoring_learners where owner_user_id = ? and kind = 'SELF'", UUID.class, this.m27Adult);
	}

	/**
	 * A booking of the matrix's verified adult with {@code tutor} in the given status (a succeeded payment when it is paid), starting at
	 * {@code start}; {@code learner} may be null.
	 */
	private UUID m46Booking(UUID tutor, UUID learner, String status, java.time.Instant start) {
		UUID id = Ids.newId();
		boolean paid = !"HELD".equals(status) && !"EXPIRED".equals(status);
		this.jdbc.update("""
				insert into tutoring_bookings (id, learner_id, booked_by, tutor_id, media_format, starts_at, ends_at, time_zone, buffer_minutes, duration_minutes,
				                               price_minor, currency_code, country_code, status, hold_expires_at, created_at)
				values (?, ?, ?, ?, 'VIDEO', ?, ?, 'UTC', 0, 60, 10000, 'ETB', 'ET', 'HELD', ?, now())""", id, learner, this.m27Adult, tutor,
				java.sql.Timestamp.from(start), java.sql.Timestamp.from(start.plusSeconds(3600)), java.sql.Timestamp.from(start.minusSeconds(3600)));
		if (paid) {
			UUID payment = Ids.newId();
			this.jdbc.update("""
					insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
					                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
					values (?, 'TUTORING_BOOKING', ?, 'ET', ?, 'SIMULATED', 10000, 'ETB', 'SUCCEEDED', 'VERIFIED', ?, ?, now(), now() + interval '1 hour', now())""",
					payment, id, this.m27Adult, "m46ref" + payment.toString().replace("-", ""), "m46-" + payment);
			this.jdbc.update("""
					update tutoring_bookings set status = 'CONFIRMED', payment_id = ?, commission_bps = 1500, confirmed_at = now() where id = ?""", payment, id);
			if (!"CONFIRMED".equals(status)) {
				this.jdbc.update("""
						update tutoring_bookings set status = 'COMPLETED', completed_at = now(), settlement = 'TUTOR_PRESENT' where id = ?""", id);
				if ("DISPUTED".equals(status)) {
					this.jdbc.update("update tutoring_bookings set status = 'DISPUTED' where id = ?", id);
					this.jdbc.update("insert into tutoring_disputes (booking_id, opened_by, reason_code, opened_at) values (?, ?, 'OTHER', now())", id, this.m27Adult);
				}
			}
		}
		return id;
	}

	/** A refund of a cancelled booking of the matrix's adult, in the given state (APPROVED by somebody who is no persona). */
	private UUID m46Refund(String status) {
		UUID booking = m46Booking(this.personas.createUser("m46-refund-tutor", "ACTIVE"), null, "CONFIRMED", java.time.Instant.now().plusSeconds(5 * 86_400L));
		this.jdbc.update("""
				update tutoring_bookings set status = 'CANCELLED', cancelled_at = now(), cancelled_by_role = 'FAMILY', cancel_reason = 'OTHER' where id = ?""", booking);
		UUID refund = Ids.newId();
		UUID approver = "APPROVED".equals(status) ? this.personas.createUser("m46-approver", "ACTIVE") : null;
		this.jdbc.update("""
				insert into tutoring_refunds (id, booking_id, payment_id, amount_minor, currency_code, reason_code, status, requested_at, approved_by, approved_at)
				select ?, b.id, b.payment_id, 10000, 'ETB', 'CANCELLED_BY_FAMILY', ?, now(), ?, case when ? then now() end
				  from tutoring_bookings b where b.id = ?""", refund, status, approver, approver != null, booking);
		return refund;
	}

	List<M13Case> lessonCases() {
		List<M13Case> cases = new ArrayList<>();
		String bookings = "/api/v1/tutoring/bookings";
		String platform = "/api/v1/platform/tutoring";
		java.util.function.Supplier<java.time.Instant> later = () -> java.time.Instant.now().plusSeconds(5 * 86_400L);
		Map<String, Integer> students = m13(404, "STUDENT_A1", "STUDENT_A2", "STUDENT_FORMER_A", "STUDENT_B1");
		// --- families: a hold is a verified adult's; the other verified adults meet 404 for a learner that is not theirs, a student 404
		cases.add(new M13Case("POST a tutoring booking (hold)", HttpMethod.POST, (f) -> {
			m46On();
			m46BookableTutor();
			return bookings;
		}, (f) -> {
			int n = this.m46Slot++;
			java.time.Instant start = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS).plusSeconds(86_400L * (2 + n / 20) + 3_600L * (n % 20));
			return Map.of("learnerId", m46SelfLearner(), "tutorId", this.m46Listed[0], "serviceId", this.m46Listed[1], "durationMinutes", 60, "startsAt",
					start.toString());
		}, m13(m13(201, "DIRECTORY_ADULT"), m13(m13(404, "GUARDIAN_A1", "GUARDIAN_OF_A2"), students)), 403));
		// reading one's own bookings needs no verification: every adult gets their own (empty) list, a student 404
		cases.add(new M13Case("GET tutoring bookings", HttpMethod.GET, (f) -> {
			m46On();
			return bookings;
		}, null, students, 200));
		cases.add(new M13Case("GET a tutoring booking", HttpMethod.GET, (f) -> {
			m46On();
			return bookings + "/" + m46Booking(this.m25Tutor, null, "CONFIRMED", later.get());
		}, null, m13(200, "DIRECTORY_ADULT"), 404));
		// M46b: the receipt of a paid lesson is the booking adult's only (the tutor and everybody else meet the same 404)
		cases.add(new M13Case("GET the receipt of a tutoring booking", HttpMethod.GET, (f) -> {
			m46On();
			return bookings + "/" + m46Booking(this.m25Tutor, null, "CONFIRMED", later.get()) + "/receipt";
		}, null, m13(200, "DIRECTORY_ADULT"), 404));
		// M46b: a paid lesson is reportable by its two parties (the booking adult and the tutor) and nobody else (the generic 404)
		cases.add(new M13Case("POST report a tutoring lesson", HttpMethod.POST, (f) -> {
			m46On();
			m25Reset("fresh");
			return "/api/v1/moderation/reports";
		}, (f) -> Map.of("targetType", "TUTORING_LESSON", "targetId", m46Booking(this.m25Tutor, null, "CONFIRMED", later.get()), "reasonCode", "SPAM"),
				m13(201, "DIRECTORY_ADULT", "TUTOR"), 404));
		// the family cancels its booking (inside the free window), the tutor cancels the lesson (always); nobody else sees either
		cases.add(new M13Case("POST cancel a tutoring booking", HttpMethod.POST, (f) -> {
			m46On();
			return bookings + "/" + m46Booking(this.m25Tutor, null, "CONFIRMED", later.get()) + "/cancel";
		}, (f) -> Map.of("reasonCode", "OTHER"), m13(200, "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("POST cancel a tutoring lesson (the tutor)", HttpMethod.POST, (f) -> {
			m46On();
			m25Reset("fresh");
			return "/api/v1/tutoring/lessons/" + m46Booking(this.m25Tutor, null, "CONFIRMED", later.get()) + "/cancel";
		}, (f) -> Map.of("reasonCode", "OTHER"), m13(200, "TUTOR"), 404));
		// the family notice of online lessons: verified adults read and accept it; a student 404, everybody else 403
		Map<String, Integer> adults200 = m13(m13(200, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT"), students);
		cases.add(new M13Case("GET the tutoring family notice", HttpMethod.GET, (f) -> {
			m46On();
			return "/api/v1/tutoring/family-notice";
		}, null, adults200, 403));
		cases.add(new M13Case("POST accept the tutoring family notice", HttpMethod.POST, (f) -> {
			m46On();
			return "/api/v1/tutoring/family-notice/accept";
		}, (f) -> Map.of("versionId", m46NoticeVersion()), adults200, 403));
		// joining: the booking adult takes the learner's seat; the matrix's tutor is not this lesson's (a tutor in good standing is)
		cases.add(new M13Case("POST join a tutoring booking", HttpMethod.POST, (f) -> {
			m46On();
			UUID tutor = m46BookableTutor()[0];
			return bookings + "/" + m46Booking(tutor, m46AdultLearner(), "CONFIRMED", java.time.Instant.now().plusSeconds(300)) + "/join";
		}, (f) -> Map.of("observe", false), m13(200, "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("POST dispute a tutoring booking", HttpMethod.POST, (f) -> {
			m46On();
			return bookings + "/" + m46Booking(this.m25Tutor, null, "COMPLETED", java.time.Instant.now().minusSeconds(7_200)) + "/dispute";
		}, (f) -> Map.of("reasonCode", "OTHER"), m13(200, "DIRECTORY_ADULT"), 404));
		// --- the tutor's lessons and wallet: the tutor only (no profile: 404)
		cases.add(new M13Case("GET my tutoring lessons", HttpMethod.GET, (f) -> {
			m46On();
			m25Reset("fresh");
			return "/api/v1/tutoring/lessons";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET one of my tutoring lessons", HttpMethod.GET, (f) -> {
			m46On();
			m25Reset("fresh");
			return "/api/v1/tutoring/lessons/" + m46Booking(this.m25Tutor, null, "CONFIRMED", later.get());
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutor wallet", HttpMethod.GET, (f) -> {
			m25Reset("fresh");
			return "/api/v1/tutoring/wallet";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutor wallet entries", HttpMethod.GET, (f) -> {
			m25Reset("fresh");
			return "/api/v1/tutoring/wallet/entries";
		}, null, m13(200, "TUTOR"), 404));
		// --- the platform: operations and finance are platform administrators only
		Map<String, Integer> readers = m13(200, "PLATFORM_ADMIN", "TUTORING_OPS", "TUTORING_FINANCE");
		Map<String, Integer> ops = m13(200, "PLATFORM_ADMIN", "TUTORING_OPS");
		Map<String, Integer> finance = m13(200, "PLATFORM_ADMIN", "TUTORING_FINANCE");
		cases.add(new M13Case("GET platform tutoring bookings", HttpMethod.GET, (f) -> platform + "/bookings", null, readers, 403));
		cases.add(new M13Case("GET a platform tutoring booking", HttpMethod.GET,
				(f) -> platform + "/bookings/" + m46Booking(this.personas.createUser("m46-get-tutor", "ACTIVE"), null, "CONFIRMED", later.get()), null, readers, 403));
		cases.add(new M13Case("POST cancel a platform tutoring booking", HttpMethod.POST,
				(f) -> platform + "/bookings/" + m46Booking(this.personas.createUser("m46-cancel-tutor", "ACTIVE"), null, "CONFIRMED", later.get()) + "/cancel",
				(f) -> Map.of("reasonCode", "SAFETY"), ops, 403));
		// the matrix's booking has no service, so the move is refused as a time that is not offered (422): who may try is operations only (403 for the rest)
		cases.add(new M13Case("POST reschedule a platform tutoring booking", HttpMethod.POST,
				(f) -> platform + "/bookings/" + m46Booking(this.personas.createUser("m46-move-tutor", "ACTIVE"), null, "CONFIRMED", later.get()) + "/reschedule",
				(f) -> Map.of("startsAt", later.get().plusSeconds(86_400L).toString(), "durationMinutes", 60, "reasonCode", "SCHEDULING_ERROR"), m13(422, "PLATFORM_ADMIN", "TUTORING_OPS"), 403));
		cases.add(new M13Case("POST refund a platform tutoring booking", HttpMethod.POST,
				(f) -> platform + "/bookings/" + m46Booking(this.personas.createUser("m46-refund-tutor", "ACTIVE"), null, "COMPLETED",
						java.time.Instant.now().minusSeconds(7_200)) + "/refund",
				(f) -> Map.of("reasonCode", "SAFETY"), ops, 403));
		cases.add(new M13Case("POST decide a tutoring dispute", HttpMethod.POST,
				(f) -> platform + "/bookings/" + m46Booking(this.personas.createUser("m46-dispute-tutor", "ACTIVE"), null, "DISPUTED",
						java.time.Instant.now().minusSeconds(7_200)) + "/dispute-decision",
				(f) -> Map.of("outcome", "COMPLETED", "reasonCode", "NO_FAULT_FOUND"), ops, 403));
		cases.add(new M13Case("GET platform tutoring refunds", HttpMethod.GET, (f) -> platform + "/refunds", null, finance, 403));
		cases.add(new M13Case("POST approve a tutoring refund", HttpMethod.POST, (f) -> platform + "/refunds/" + m46Refund("REQUESTED") + "/approve", null, finance, 403));
		cases.add(new M13Case("POST record a tutoring refund", HttpMethod.POST, (f) -> platform + "/refunds/" + m46Refund("APPROVED") + "/record",
				(f) -> Map.of("returnReference", "MATRIX-1"), finance, 403));
		return cases;
	}

	// ---- t4 tutor marketplace: group classes (M47) ------------------------------------------------------------------------

	/** Lessons' switches plus group classes. */
	private void m47On() {
		m46On();
		this.settingsService.set("tutoring.group_classes_enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(true),
				userOf(PLATFORM_ADMIN));
	}

	/** Distinct start days for the matrix's weekly times (a tutor's sessions never overlap). */
	private int m47Day;

	/** A group class of the tutor in the given status (written with SQL), for everybody, 60 minutes, 2 to 6 learners. */
	private UUID m47Class(UUID tutor, String status) {
		UUID subject = Ids.newId();
		this.jdbc.update("insert into tutor_subjects (id, tutor_id, subject_name) values (?, ?, ?)", subject, tutor, "Matrix group " + subject.toString().substring(24));
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into tutoring_group_classes (id, tutor_id, title, description, tutor_subject_id, age_groups, media_format, price_per_session_minor,
				                                    currency_code, country_code, session_minutes, min_learners, max_learners, status, published_at, approved_rev)
				values (?, ?, 'Matrix class', 'A matrix class', ?, array['ADULT'], 'VIDEO', 10000, 'ETB', 'ET', 60, 1, 6, ?, case when ? = 'PUBLISHED' then now() end,
				        case when ? = 'PUBLISHED' then 1 end)""", id,
				tutor, subject, status, status, status);
		return id;
	}

	/**
	 * A weekly time of the class: DRAFT (no sessions), or published in {@code status} with two sessions, the first at {@code first}, the tutor's
	 * time taken for each.
	 */
	private UUID m47Section(UUID classId, UUID tutor, String status, java.time.Instant first) {
		UUID id = Ids.newId();
		java.time.ZonedDateTime start = first.atZone(java.time.ZoneOffset.UTC);
		boolean published = !"DRAFT".equals(status);
		this.jdbc.update("""
				insert into tutoring_group_sections (id, class_id, tutor_id, day_of_week, start_time, time_zone, first_session_on, session_count, enrolment_deadline,
				                                     price_per_session_minor, currency_code, country_code, media_format, session_minutes, min_learners,
				                                     max_learners, age_groups, status, published_at)
				values (?, ?, ?, ?, ?, 'UTC', ?, 2, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as text[]), 'DRAFT', null)""", id, classId, tutor,
				start.getDayOfWeek().getValue(), start.toLocalTime(), start.toLocalDate(), java.sql.Timestamp.from(first.minusSeconds(60)),
				published ? 10000L : null, published ? "ETB" : null, published ? "ET" : null, published ? "VIDEO" : null, published ? 60 : null,
				published ? 1 : null, published ? 6 : null, published ? "{ADULT}" : null);
		if (published) {
			for (int seq = 1; seq <= 2; seq++) {
				UUID session = Ids.newId();
				java.time.Instant at = first.plusSeconds(7L * 86_400 * (seq - 1));
				this.jdbc.update("insert into tutoring_group_sessions (id, section_id, seq, starts_at, ends_at) values (?, ?, ?, ?, ?)", session, id, seq,
						java.sql.Timestamp.from(at), java.sql.Timestamp.from(at.plusSeconds(3600)));
				this.jdbc.update("""
						insert into tutor_time_blocks (tutor_id, period, source_type, source_id) values (?, tstzrange(?, ?, '[)'), 'GROUP_SESSION', ?)""", tutor,
						java.sql.Timestamp.from(at), java.sql.Timestamp.from(at.plusSeconds(3600)), session);
			}
			this.jdbc.update("update tutoring_group_sections set status = 'OPEN', published_at = now() where id = ?", id);
			if (!"OPEN".equals(status)) {
				this.jdbc.update("update tutoring_group_sections set status = ? where id = ?", status, id);
			}
		}
		return id;
	}

	/**
	 * A start a fresh number of days ahead at an hour that differs from the start a week later (weekly sessions of the matrix's tutor never
	 * overlap one another).
	 */
	private java.time.Instant m47Start() {
		int k = this.m47Day++;
		return java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS).plusSeconds(86_400L * (3 + k) + 3_600L * (6 + (k % 14)));
	}

	/** A CONFIRMED enrolment of the matrix's verified adult (a fresh adult learner, a succeeded payment) in the weekly time. */
	private UUID m47Enrolment(UUID section, UUID tutor) {
		UUID id = Ids.newId();
		UUID payment = Ids.newId();
		this.jdbc.update("""
				insert into tutoring_group_enrolments (id, section_id, learner_id, booked_by, tutor_id, amount_minor, currency_code, country_code, sessions_paid,
				                                       status, hold_expires_at)
				values (?, ?, ?, ?, ?, 20000, 'ETB', 'ET', 2, 'HELD', now() + interval '10 minutes')""", id, section, m46AdultLearner(), this.m27Adult, tutor);
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'GROUP_ENROLMENT', ?, 'ET', ?, 'SIMULATED', 20000, 'ETB', 'SUCCEEDED', 'VERIFIED', ?, ?, now(), now() + interval '1 hour', now())""",
				payment, id, this.m27Adult, "m47ref" + payment.toString().replace("-", ""), "m47-" + payment);
		this.jdbc.update("update tutoring_group_enrolments set status = 'CONFIRMED', payment_id = ?, commission_bps = 1500, confirmed_at = now() where id = ?",
				payment, id);
		return id;
	}

	/** A published weekly time (MIN_REACHED) of a bookable tutor in the directory with one confirmed enrolment of the matrix's adult. */
	private UUID[] m47Enrolled(java.time.Instant first) {
		UUID tutor = m44Listed()[0];
		UUID section = m47Section(m47Class(tutor, "PUBLISHED"), tutor, "MIN_REACHED", first);
		return new UUID[] { section, m47Enrolment(section, tutor) };
	}

	// ---- t4 tutor marketplace: reviews and ratings (M50) --------------------------------------------------------------------

	private void m50On() {
		m47On();
		this.settingsService.set("tutoring.reviews_enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
	}

	/** A COMPLETED lesson of the matrix's verified adult with the tutor: the booking. */
	private UUID m50Completed(UUID tutor) {
		return m46Booking(tutor, null, "COMPLETED", java.time.Instant.now().minusSeconds(7_200));
	}

	/** A PUBLISHED review of the matrix's adult about the tutor (a completed lesson behind it): the review. */
	private UUID m50Review(UUID tutor) {
		UUID booking = m50Completed(tutor);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into tutor_reviews (id, tutor_id, author_id, booking_id, country_code, rating, body, author_role, status, source_completed_at)
				values (?, ?, ?, ?, 'ET', 4, 'Matrix review', 'PARENT', 'PUBLISHED', now())""", id, tutor, this.m27Adult, booking);
		// the reviews are public (and so visible to the tutor) from three different adults: two more families wrote one
		for (int i = 0; i < 2; i++) {
			this.jdbc.update("""
					insert into tutor_reviews (id, tutor_id, author_id, booking_id, country_code, rating, body, author_role, status, source_completed_at)
					values (uuidv7(), ?, ?, ?, 'ET', 5, 'Another family', 'PARENT', 'PUBLISHED', now())""", tutor,
					this.personas.createUser("m50-family-" + i + "-" + id.toString().substring(24), "ACTIVE"), m50Completed(tutor));
		}
		return id;
	}

	List<M13Case> reviewCases() {
		List<M13Case> cases = new ArrayList<>();
		String teaching = "/api/v1/tutoring/teaching";
		Map<String, Integer> students = m13(404, "STUDENT_A1", "STUDENT_A2", "STUDENT_FORMER_A", "STUDENT_B1");
		// the author is the booking adult of the paid, completed lesson; the tutor and every other adult meet the lesson's 404, a student the 404 of the marketplace
		cases.add(new M13Case("POST review a tutoring booking", HttpMethod.POST, (f) -> {
			m50On();
			m25Reset("fresh");
			return "/api/v1/tutoring/bookings/" + m50Completed(this.m25Tutor) + "/review";
		}, (f) -> Map.of("rating", 5, "text", "Matrix"), m13(201, "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("POST review a tutoring group enrolment", HttpMethod.POST, (f) -> {
			m50On();
			UUID[] enrolled = m47Enrolled(java.time.Instant.now().plusSeconds(86_400));
			UUID session = this.jdbc.queryForObject("select id from tutoring_group_sessions where section_id = ? and seq = 1", UUID.class, enrolled[0]);
			this.jdbc.update("update tutoring_group_sessions set status = 'COMPLETED', settled_at = now() where id = ?", session);
			this.jdbc.update("update tutoring_group_enrolments set status = 'COMPLETED', completed_at = now() where id = ?", enrolled[1]);
			return "/api/v1/tutoring/group-enrolments/" + enrolled[1] + "/review";
		}, (f) -> Map.of("rating", 5), m13(201, "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("PATCH a tutoring review", HttpMethod.PATCH, (f) -> {
			m50On();
			m25Reset("fresh");
			return "/api/v1/tutoring/reviews/" + m50Review(this.m25Tutor);
		}, (f) -> Map.of("rating", 2), m13(200, "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("DELETE a tutoring review", HttpMethod.DELETE, (f) -> {
			m50On();
			m25Reset("fresh");
			return "/api/v1/tutoring/reviews/" + m50Review(this.m25Tutor);
		}, null, m13(204, "DIRECTORY_ADULT"), 404));
		// the tutor's own reviews and the one reply: the tutor only (everybody else, students included, meets "no profile")
		cases.add(new M13Case("GET my tutoring reviews", HttpMethod.GET, (f) -> {
			m50On();
			m25Reset("fresh");
			return teaching + "/reviews";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST reply to a tutoring review", HttpMethod.POST, (f) -> {
			m50On();
			m25Reset("fresh");
			return teaching + "/reviews/" + m50Review(this.m25Tutor) + "/reply";
		}, (f) -> Map.of("text", "Thank you"), m13(201, "TUTOR"), 404));
		// the public list is the directory's: verified adults, a student 404, everybody else 403
		cases.add(new M13Case("GET the reviews of a tutor in the directory", HttpMethod.GET, (f) -> {
			m50On();
			return TUTOR_DIRECTORY + "/tutors/" + m44Listed()[0] + "/reviews";
		}, null, m13(m13(200, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT"), students), 403));
		// TUTOR_REVIEW is reportable by the tutor it is about and by a verified adult who reads it (here: the tutor; the rest is in TutorReviewReportTest)
		cases.add(new M13Case("POST report a tutor review (the tutor)", HttpMethod.POST, (f) -> {
			m50On();
			m25Reset("fresh");
			return "/api/v1/moderation/reports";
		}, (f) -> Map.of("targetType", "TUTOR_REVIEW", "targetId", m50Review(this.m25Tutor), "reasonCode", "SPAM"), m13(201, "TUTOR"), 404));
		return cases;
	}

	List<M13Case> groupCases() {
		List<M13Case> cases = new ArrayList<>();
		String teaching = "/api/v1/tutoring/teaching";
		String platform = "/api/v1/platform/tutoring";
		Map<String, Integer> students = m13(404, "STUDENT_A1", "STUDENT_A2", "STUDENT_FORMER_A", "STUDENT_B1");
		// --- the tutor's own classes and weekly times: the tutor succeeds, everybody else (students included) meets 404 "no profile"
		cases.add(new M13Case("GET my tutoring group classes", HttpMethod.GET, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-classes";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST a tutoring group class", HttpMethod.POST, (f) -> {
			m47On();
			m25Reset("fresh");
			m44Service(this.m25Tutor);
			return teaching + "/group-classes";
		}, (f) -> Map.of("title", "Matrix circle", "description", "A matrix class", "subjectId", this.m44Subject, "ageGroups", List.of("ADULT"), "mediaFormat",
				"VIDEO", "pricePerSessionMinor", 10_000, "sessionMinutes", 60, "minLearners", 1, "maxLearners", 4), m13(201, "TUTOR"), 404));
		cases.add(new M13Case("GET one of my tutoring group classes", HttpMethod.GET, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-classes/" + m47Class(this.m25Tutor, "DRAFT");
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PATCH a tutoring group class", HttpMethod.PATCH, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-classes/" + m47Class(this.m25Tutor, "DRAFT");
		}, (f) -> Map.of("pricePerSessionMinor", 12_000), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST submit a tutoring group class", HttpMethod.POST, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-classes/" + m47Class(this.m25Tutor, "DRAFT") + "/submit";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST archive a tutoring group class", HttpMethod.POST, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-classes/" + m47Class(this.m25Tutor, "PUBLISHED") + "/archive";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST a tutoring group section", HttpMethod.POST, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-classes/" + m47Class(this.m25Tutor, "PUBLISHED") + "/sections";
		}, (f) -> {
			java.time.ZonedDateTime start = m47Start().atZone(java.time.ZoneOffset.UTC);
			return Map.of("dayOfWeek", start.getDayOfWeek().getValue(), "startTime", start.toLocalTime().toString(), "timeZone", "UTC", "firstSessionOn",
					start.toLocalDate().toString(), "sessionCount", 2);
		}, m13(201, "TUTOR"), 404));
		cases.add(new M13Case("GET one of my tutoring group sections", HttpMethod.GET, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-sections/" + m47Section(m47Class(this.m25Tutor, "PUBLISHED"), this.m25Tutor, "OPEN", m47Start());
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PATCH a tutoring group section", HttpMethod.PATCH, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-sections/" + m47Section(m47Class(this.m25Tutor, "PUBLISHED"), this.m25Tutor, "DRAFT", m47Start());
		}, (f) -> Map.of("sessionCount", 3), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST publish a tutoring group section", HttpMethod.POST, (f) -> {
			m47On();
			m25Reset("verified");
			return teaching + "/group-sections/" + m47Section(m47Class(this.m25Tutor, "PUBLISHED"), this.m25Tutor, "DRAFT", m47Start()) + "/publish";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST cancel a tutoring group section (the tutor)", HttpMethod.POST, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-sections/" + m47Section(m47Class(this.m25Tutor, "PUBLISHED"), this.m25Tutor, "OPEN", m47Start()) + "/cancel";
		}, (f) -> Map.of("reasonCode", "TUTOR_UNAVAILABLE"), m13(200, "TUTOR"), 404));
		// --- families: the search and a class are verified adults' (a student 404, everybody else 403)
		Map<String, Integer> browsers200 = m13(m13(200, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT"), students);
		cases.add(new M13Case("GET tutoring group classes (search)", HttpMethod.GET, (f) -> {
			m47On();
			return "/api/v1/tutoring/group-classes";
		}, null, browsers200, 403));
		cases.add(new M13Case("GET a tutoring group class", HttpMethod.GET, (f) -> {
			m47On();
			UUID tutor = m44Listed()[0];
			UUID classId = m47Class(tutor, "PUBLISHED");
			m47Section(classId, tutor, "OPEN", m47Start());
			return "/api/v1/tutoring/group-classes/" + classId;
		}, null, browsers200, 403));
		// a hold: the verified adult's own learner (201); the other verified adults meet 404 for a learner that is not theirs
		cases.add(new M13Case("POST a tutoring group enrolment (hold)", HttpMethod.POST, (f) -> {
			m47On();
			return "/api/v1/tutoring/group-enrolments";
		}, (f) -> {
			UUID tutor = m44Listed()[0];
			return Map.of("learnerId", m46AdultLearner(), "sectionId", m47Section(m47Class(tutor, "PUBLISHED"), tutor, "OPEN", m47Start()));
		}, m13(m13(201, "DIRECTORY_ADULT"), m13(m13(404, "GUARDIAN_A1", "GUARDIAN_OF_A2"), students)), 403));
		// one's own enrolments need no verification: every adult gets their own (empty) list, a student 404
		cases.add(new M13Case("GET tutoring group enrolments", HttpMethod.GET, (f) -> {
			m47On();
			return "/api/v1/tutoring/group-enrolments";
		}, null, students, 200));
		cases.add(new M13Case("GET a tutoring group enrolment", HttpMethod.GET, (f) -> {
			m47On();
			return "/api/v1/tutoring/group-enrolments/" + m47Enrolled(m47Start())[1];
		}, null, m13(200, "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("POST cancel a tutoring group enrolment", HttpMethod.POST, (f) -> {
			m47On();
			return "/api/v1/tutoring/group-enrolments/" + m47Enrolled(m47Start())[1] + "/cancel";
		}, (f) -> Map.of("reasonCode", "OTHER"), m13(200, "DIRECTORY_ADULT"), 404));
		// M47b: the receipt of a paid enrolment is the booking adult's only (the tutor and everybody else meet the same 404)
		cases.add(new M13Case("GET the receipt of a tutoring group enrolment", HttpMethod.GET, (f) -> {
			m47On();
			return "/api/v1/tutoring/group-enrolments/" + m47Enrolled(m47Start())[1] + "/receipt";
		}, null, m13(200, "DIRECTORY_ADULT"), 404));
		// M47b: the tutor's teaching limits and the price-floor preview are the tutor's own (everybody else meets "no profile")
		cases.add(new M13Case("GET my tutoring group teaching capabilities", HttpMethod.GET, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/group-capabilities";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutoring group price floor", HttpMethod.GET, (f) -> {
			m47On();
			m25Reset("fresh");
			return teaching + "/price-floor?minutes=60&minLearners=2&mediaFormat=VIDEO";
		}, null, m13(200, "TUTOR"), 404));
		// M47b: a session of a weekly time is reportable by its tutor and by a booking adult whose enrolment paid for it, and nobody else
		cases.add(new M13Case("POST report a tutoring group session (the family)", HttpMethod.POST, (f) -> {
			m47On();
			m25Reset("fresh");
			return "/api/v1/moderation/reports";
		}, (f) -> {
			UUID section = m47Enrolled(m47Start())[0];
			UUID session = this.jdbc.queryForObject("select id from tutoring_group_sessions where section_id = ? and seq = 1", UUID.class, section);
			return Map.of("targetType", "TUTORING_GROUP_SESSION", "targetId", session, "reasonCode", "SPAM");
		}, m13(201, "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("POST report a tutoring group session (the tutor)", HttpMethod.POST, (f) -> {
			m47On();
			m25Reset("fresh");
			return "/api/v1/moderation/reports";
		}, (f) -> {
			UUID section = m47Section(m47Class(this.m25Tutor, "PUBLISHED"), this.m25Tutor, "OPEN", m47Start());
			UUID session = this.jdbc.queryForObject("select id from tutoring_group_sessions where section_id = ? and seq = 1", UUID.class, section);
			return Map.of("targetType", "TUTORING_GROUP_SESSION", "targetId", session, "reasonCode", "SPAM");
		}, m13(201, "TUTOR"), 404));
		// joining: the booking adult of a paid enrolment takes the learner's seat; the matrix's tutor is not this time's
		cases.add(new M13Case("POST join a tutoring group session", HttpMethod.POST, (f) -> {
			m47On();
			UUID section = m47Enrolled(java.time.Instant.now().plusSeconds(300))[0];
			UUID session = this.jdbc.queryForObject("select id from tutoring_group_sessions where section_id = ? and seq = 1", UUID.class, section);
			return "/api/v1/tutoring/group-sessions/" + session + "/join";
		}, (f) -> Map.of("observe", false), m13(200, "DIRECTORY_ADULT"), 404));
		// --- the platform: operations (and finance for the reads) are platform administrators only
		Map<String, Integer> readers = m13(200, "PLATFORM_ADMIN", "TUTORING_OPS", "TUTORING_FINANCE");
		Map<String, Integer> ops = m13(200, "PLATFORM_ADMIN", "TUTORING_OPS");
		Map<String, Integer> finance = m13(200, "PLATFORM_ADMIN", "TUTORING_FINANCE");
		cases.add(new M13Case("GET platform tutoring group sections", HttpMethod.GET, (f) -> platform + "/group-sections", null, readers, 403));
		cases.add(new M13Case("GET a platform tutoring group section", HttpMethod.GET, (f) -> {
			m47On();
			UUID tutor = this.personas.createUser("m47-get-tutor", "ACTIVE");
			m25Profile(tutor, "VERIFIED", "LISTED");
			return platform + "/group-sections/" + m47Section(m47Class(tutor, "PUBLISHED"), tutor, "OPEN", m47Start());
		}, null, readers, 403));
		cases.add(new M13Case("GET a platform tutoring group enrolment", HttpMethod.GET, (f) -> {
			m47On();
			return platform + "/group-enrolments/" + m47Enrolled(m47Start())[1];
		}, null, readers, 403));
		cases.add(new M13Case("POST cancel a platform tutoring group section", HttpMethod.POST, (f) -> {
			m47On();
			return platform + "/group-sections/" + m47Enrolled(m47Start())[0] + "/cancel";
		}, (f) -> Map.of("reasonCode", "SAFETY"), ops, 403));
		cases.add(new M13Case("POST cancel a platform tutoring group enrolment", HttpMethod.POST, (f) -> {
			m47On();
			return platform + "/group-enrolments/" + m47Enrolled(m47Start())[1] + "/cancel";
		}, (f) -> Map.of("reasonCode", "SAFETY"), ops, 403));
		// --- M47c: a family disputes a held session it paid for (nobody else: the same 404); operations decide; finance refunds settled sessions
		cases.add(new M13Case("POST dispute a tutoring group session", HttpMethod.POST, (f) -> {
			m47On();
			UUID[] held = m47Held(false);
			return "/api/v1/tutoring/group-enrolments/" + held[1] + "/sessions/" + held[2] + "/dispute";
		}, (f) -> Map.of("reasonCode", "OTHER"), m13(200, "DIRECTORY_ADULT"), 404));
		cases.add(new M13Case("GET platform tutoring group disputes", HttpMethod.GET, (f) -> platform + "/group-disputes", null, ops, 403));
		cases.add(new M13Case("GET a platform tutoring group dispute", HttpMethod.GET, (f) -> {
			m47On();
			return platform + "/group-disputes/" + m47Held(true)[3];
		}, null, ops, 403));
		cases.add(new M13Case("POST decide a platform tutoring group dispute", HttpMethod.POST, (f) -> {
			m47On();
			return platform + "/group-disputes/" + m47Held(true)[3] + "/decision";
		}, (f) -> Map.of("outcome", "COMPLETED", "reasonCode", "NO_FAULT_FOUND"), ops, 403));
		cases.add(new M13Case("POST refund settled tutoring group sessions", HttpMethod.POST, (f) -> {
			m47On();
			this.m47cHeld = m47Held(false);
			return platform + "/group-enrolments/" + this.m47cHeld[1] + "/refund";
		}, (f) -> Map.of("sessionIds", List.of(this.m47cHeld[2]), "reasonCode", "GOODWILL"), finance, 403));
		// --- D67: a group class is reviewed on its own (platform.tutors.review: administrators and moderators; nobody else)
		Map<String, Integer> classReviewers = m13(200, "PLATFORM_ADMIN", "PLATFORM_MODERATOR");
		cases.add(new M13Case("GET platform tutoring group class reviews", HttpMethod.GET, (f) -> platform + "/group-class-reviews", null, classReviewers, 403));
		cases.add(new M13Case("POST a platform tutoring group class review", HttpMethod.POST, (f) -> {
			m47On();
			UUID tutor = this.personas.createUser("m67-review-tutor", "ACTIVE");
			m25Profile(tutor, "VERIFIED", "LISTED");
			return platform + "/group-classes/" + m47Class(tutor, "PENDING_REVIEW") + "/review";
		}, (f) -> Map.of("decision", "APPROVE", "contentRev", 1), m13(204, "PLATFORM_ADMIN", "PLATFORM_MODERATOR"), 403));
		return cases;
	}

	/** The last held session made for a case whose body names it (the url is built before the body). */
	private UUID[] m47cHeld;

	/**
	 * M47c: a weekly time of a fresh tutor whose first session took place two hours ago and was settled (the tutor taught it), with one
	 * confirmed enrolment of the matrix's verified adult whose share of it is pending in the tutor's wallet; with {@code disputed}, the family's
	 * OPEN dispute of it. Answers {section, enrolment, session, dispute (or null)}.
	 */
	private UUID[] m47Held(boolean disputed) {
		UUID tutor = this.personas.createUser("m47c-tutor", "ACTIVE");
		m25Profile(tutor, "VERIFIED", "LISTED");
		java.time.Instant first = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS).minusSeconds(3 * 3_600L);
		UUID section = m47Section(m47Class(tutor, "PUBLISHED"), tutor, "MIN_REACHED", first);
		UUID enrolment = m47Enrolment(section, tutor);
		UUID session = this.jdbc.queryForObject("select id from tutoring_group_sessions where section_id = ? and seq = 1", UUID.class, section);
		this.jdbc.update("update tutoring_group_sections set status = 'RUNNING' where id = ?", section);
		this.jdbc.update("update tutoring_group_sessions set status = 'COMPLETED', settled_at = now() - interval '1 hour' where id = ?", session);
		this.jdbc.update("""
				insert into tutor_wallet_entries (tutor_id, group_enrolment_id, group_session_id, entry_type, amount_minor, currency_code, created_at)
				values (?, ?, ?, 'EARNING_PENDING', 8500, 'ETB', now() - interval '1 hour'), (?, ?, ?, 'COMMISSION', 1500, 'ETB', now() - interval '1 hour')""", tutor,
				enrolment, session, tutor, enrolment, session);
		UUID dispute = null;
		if (disputed) {
			dispute = Ids.newId();
			this.jdbc.update("""
					insert into tutoring_disputes (id, group_enrolment_id, group_session_id, opened_by, reason_code, opened_at) values (?, ?, ?, ?, 'OTHER', now())""",
					dispute, enrolment, session, this.m27Adult);
		}
		return new UUID[] { section, enrolment, session, dispute };
	}

	List<M13Case> tutoringCases() {
		List<M13Case> cases = new ArrayList<>();
		String me = TUTORS + "/me";
		String services = me + "/services";
		String savedTutors = "/api/v1/tutoring/saved-tutors";
		String learners = "/api/v1/tutoring/learners";
		// --- the tutor's own services and days off: the tutor succeeds, everybody else (students included) meets 404 "no profile"
		cases.add(new M13Case("GET my tutor services", HttpMethod.GET, (f) -> {
			m44On();
			m25Reset("fresh");
			return services;
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST my tutor service", HttpMethod.POST, (f) -> {
			m44On();
			m25Reset("fresh");
			this.jdbc.update("delete from tutor_services where tutor_id = ?", this.m25Tutor);
			m44Service(this.m25Tutor);
			this.jdbc.update("delete from tutor_services where tutor_id = ?", this.m25Tutor);
			return services;
		}, (f) -> Map.of("deliveryMode", "ONLINE", "mediaFormat", "VIDEO", "subjectIds", List.of(this.m44Subject), "prices",
				List.of(Map.of("durationMinutes", 60, "priceMinor", 10_000))), m13(201, "TUTOR"), 404));
		cases.add(new M13Case("PATCH my tutor service", HttpMethod.PATCH, (f) -> {
			m44On();
			m25Reset("fresh");
			return services + "/" + m44Service(this.m25Tutor);
		}, (f) -> Map.of("bufferMinutes", 5), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST pause my tutor service", HttpMethod.POST, (f) -> {
			m44On();
			m25Reset("fresh");
			return services + "/" + m44Service(this.m25Tutor) + "/pause";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST resume my tutor service", HttpMethod.POST, (f) -> {
			m44On();
			m25Reset("fresh");
			UUID service = m44Service(this.m25Tutor);
			this.jdbc.update("update tutor_services set status = 'PAUSED' where id = ?", service);
			return services + "/" + service + "/resume";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("DELETE my tutor service", HttpMethod.DELETE, (f) -> {
			m44On();
			m25Reset("fresh");
			return services + "/" + m44Service(this.m25Tutor);
		}, null, m13(204, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutor days off", HttpMethod.GET, (f) -> {
			m44On();
			m25Reset("fresh");
			return me + "/availability/exceptions";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST my tutor day off", HttpMethod.POST, (f) -> {
			m44On();
			m25Reset("fresh");
			return me + "/availability/exceptions";
		}, (f) -> Map.of("startsOn", java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(5).toString(), "endsOn",
				java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(6).toString()), m13(201, "TUTOR"), 404));
		cases.add(new M13Case("DELETE my tutor day off", HttpMethod.DELETE, (f) -> {
			m44On();
			m25Reset("fresh");
			UUID off = Ids.newId();
			this.jdbc.update("""
					insert into tutor_availability_exceptions (id, tutor_id, starts_on, ends_on, time_zone)
					values (?, ?, current_date + 5, current_date + 6, 'UTC')""", off, this.m25Tutor);
			return me + "/availability/exceptions/" + off;
		}, null, m13(204, "TUTOR"), 404));
		// --- families: verified adults only; a student has no directory (404); everybody else is refused (403)
		Map<String, Integer> students = m13(404, "STUDENT_A1", "STUDENT_A2", "STUDENT_FORMER_A", "STUDENT_B1");
		Map<String, Integer> browsers200 = m13(m13(200, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT"), students);
		Map<String, Integer> browsers204 = m13(m13(204, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT"), students);
		cases.add(new M13Case("GET bookable slots of a tutor service", HttpMethod.GET, (f) -> {
			UUID[] listed = m44Listed();
			java.time.Instant from = java.time.Instant.now().plusSeconds(86_400);
			return TUTOR_DIRECTORY + "/tutors/" + listed[0] + "/services/" + listed[1] + "/slots?duration=60&from=" + from + "&to=" + from.plusSeconds(7 * 86_400L);
		}, null, browsers200, 403));
		cases.add(new M13Case("GET saved tutors", HttpMethod.GET, (f) -> {
			m44On();
			return savedTutors;
		}, null, students, 200));
		// saving is browsing (verified adults); reading and removing one's own saved rows needs no verification: every signed-in adult, nothing for a student
		cases.add(new M13Case("PUT save a tutor", HttpMethod.PUT, (f) -> savedTutors + "/" + m44Listed()[0], null, browsers204, 403));
		cases.add(new M13Case("DELETE unsave a tutor", HttpMethod.DELETE, (f) -> savedTutors + "/" + m44Listed()[0], null, students, 204));
		// --- learners: verified adults only (a student is 404, the marketplace off is 403); somebody else's learner is 404
		Map<String, Integer> created = m13(m13(201, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT"), students);
		cases.add(new M13Case("GET tutoring learners", HttpMethod.GET, (f) -> {
			m44On();
			return learners;
		}, null, browsers200, 403));
		cases.add(new M13Case("POST a tutoring learner", HttpMethod.POST, (f) -> {
			m44On();
			return learners;
		}, (f) -> Map.of("kind", "OWN", "firstName", "Matrix child", "birthYear", 2015, "birthMonth", 3), created, 403));
		// the learner belongs to DIRECTORY_ADULT: the other verified adults meet 404 as for anything that is not theirs
		Map<String, Integer> notOwners = m13(404, "GUARDIAN_A1", "GUARDIAN_OF_A2");
		cases.add(new M13Case("GET a tutoring learner", HttpMethod.GET, (f) -> {
			m44On();
			return learners + "/" + m44Learner();
		}, null, m13(m13(200, "DIRECTORY_ADULT"), m13(notOwners, students)), 403));
		cases.add(new M13Case("PATCH a tutoring learner", HttpMethod.PATCH, (f) -> {
			m44On();
			return learners + "/" + m44Learner();
		}, (f) -> Map.of("firstName", "Matrix renamed"), m13(m13(200, "DIRECTORY_ADULT"), m13(notOwners, students)), 403));
		cases.add(new M13Case("DELETE a tutoring learner", HttpMethod.DELETE, (f) -> {
			m44On();
			return learners + "/" + m44Learner();
		}, null, m13(m13(204, "DIRECTORY_ADULT"), m13(notOwners, students)), 403));
		// --- individual online lessons (M46)
		cases.addAll(lessonCases());
		// --- group classes (M47)
		cases.addAll(groupCases());
		cases.addAll(reviewCases());
		// --- payouts, listing administration and reports (M49)
		cases.addAll(payoutCases());
		return cases;
	}

	// ---- t4 tutor marketplace: payouts, the marketplace console and reports (M49) -------------------------------------------

	private static final String M49_METHOD = "M49_MATRIX_BANK";

	/** The matrix's payout method of the tutor country. */
	private void m49Method() {
		this.jdbc.update("insert into tutor_payout_methods (code, country_code, kind, name) values (?, 'ET', 'BANK', 'Matrix bank') on conflict do nothing",
				M49_METHOD);
	}

	/** A payout account of the tutor in the given status (the sealed column holds a placeholder: the matrix never reads it back). */
	private UUID m49Account(UUID tutor, String status) {
		m49Method();
		UUID id = Ids.newId();
		UUID verifier = "VERIFIED".equals(status) ? this.personas.createUser("m49-verifier", "ACTIVE") : null;
		this.jdbc.update("""
				insert into tutor_payout_accounts (id, tutor_id, method_code, country_code, holder_name, account_envelope, account_last4, status, verified_by, verified_at)
				values (?, ?, ?, 'ET', 'Matrix Tutor', 'v1.matrix.nonce.sealed-number-placeholder', ?, ?, ?, case when ? then now() end)""", id, tutor, M49_METHOD,
				id.toString().substring(0, 4).replaceAll("[^a-z0-9]", "0"), status, verifier, verifier != null);
		return id;
	}

	@org.springframework.beans.factory.annotation.Autowired
	com.nemaz.school.tutoring.application.PayoutAccounts m49Accounts;

	/** An UNVERIFIED account added through the service, so its number is really sealed (the number read opens it). */
	private UUID m49SealedAccount(UUID tutor) {
		m49Method();
		var me = new com.nemaz.school.common.security.CurrentUser(tutor, Ids.newId(), java.util.Locale.ENGLISH, List.of());
		return this.m49Accounts.add(me, new com.nemaz.school.tutoring.application.PayoutModels.PayoutAccountCreateRequest(M49_METHOD, "Matrix Tutor",
				String.valueOf(1_000_000_000L + (long) (Math.random() * 8_000_000_000L)))).id();
	}

	/** Released earnings of the tutor (an anchor booking with its pending and released ledger rows). */
	private void m49Earned(UUID tutor, long amount) {
		UUID booking = m46Booking(tutor, null, "HELD", java.time.Instant.now().plusSeconds(400 * 86_400L + (long) (Math.random() * 1_000_000)));
		this.jdbc.update("""
				insert into tutor_wallet_entries (tutor_id, booking_id, entry_type, amount_minor, currency_code, created_at)
				values (?, ?, 'EARNING_PENDING', ?, 'ETB', now()), (?, ?, 'EARNING_RELEASED', ?, 'ETB', now())""", tutor, booking, amount, tutor, booking, amount);
	}

	/** A tutor of the tutor country (not a matrix persona) with released earnings: the subject of finance's acts. */
	private UUID m49Tutor() {
		UUID tutor = this.personas.createUser("m49-tutor", "ACTIVE");
		this.jdbc.update("""
				insert into tutor_profiles (user_id, country_code, headline, bio, adult_confirmed_at, verification_status, verified_at, listing_status, listing_content_rev)
				values (?, 'ET', 'Maths', 'Maths lessons', now(), 'VERIFIED', now(), 'LISTED', 1)""", tutor);
		m49Earned(tutor, 50_000);
		return tutor;
	}

	/** A payout request of a fresh tutor in the given state (approved by somebody else; a second approval wanted for SECOND). */
	private UUID m49Payout(String state) {
		UUID tutor = m49Tutor();
		UUID account = m49Account(tutor, "VERIFIED");
		UUID id = Ids.newId();
		UUID approver = this.personas.createUser("m49-approver", "ACTIVE");
		boolean second = "SECOND".equals(state);
		boolean approved = second || "APPROVED".equals(state) || "PAID".equals(state);
		this.jdbc.update("""
				insert into tutor_payout_requests (id, tutor_id, account_id, country_code, amount_minor, currency_code, second_approval_required, status, requested_at,
				                                   approved_by, approved_at)
				values (?, ?, ?, 'ET', 10000, 'ETB', ?, 'REQUESTED', now(), ?, case when ? then now() end)""", id, tutor, account, second, approved ? approver : null,
				approved);
		if (second) {
			this.jdbc.update("update tutor_payout_requests set status = 'UNDER_REVIEW', reviewed_by = ?, reviewed_at = now() where id = ?", approver, id);
		}
		else if (approved) {
			this.jdbc.update("update tutor_payout_requests set status = 'APPROVED' where id = ?", id);
			if ("PAID".equals(state)) {
				this.jdbc.update("update tutor_payout_requests set status = 'PAID', paid_by = ?, paid_at = now(), transfer_reference = 'MATRIX-T' where id = ?", approver,
						id);
			}
		}
		return id;
	}

	/** The matrix's TUTOR without payout requests or accounts (so a create starts clean), with released earnings. */
	private void m49TutorClean() {
		m25Reset("fresh");
		this.jdbc.update("delete from tutor_payout_requests where tutor_id = ? and status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED', 'REJECTED')", this.m25Tutor);
		this.jdbc.update("""
				delete from tutor_payout_accounts a where a.tutor_id = ? and not exists (select 1 from tutor_payout_requests r where r.account_id = a.id)""", this.m25Tutor);
	}

	/** A live listing run of a fresh tutor (the subject of operations' acts); the subscription id. */
	private UUID m49Run(String status) {
		UUID tutor = m49Tutor();
		m27aSubscribe(tutor);
		UUID run = this.jdbc.queryForObject("select id from subscriptions where subscriber_type = 'TUTOR' and tutor_id = ? order by created_at desc limit 1", UUID.class,
				tutor);
		if (!"ACTIVE".equals(status)) {
			this.jdbc.update("update subscriptions set status = ? where id = ?", status, run);
		}
		return run;
	}

	List<M13Case> payoutCases() {
		List<M13Case> cases = new ArrayList<>();
		String wallet = "/api/v1/tutoring/wallet";
		String platform = "/api/v1/platform/tutoring";
		String tutors = "/api/v1/platform/tutors";
		// --- the tutor's own: the tutor succeeds, everybody else meets 404 "no profile"
		cases.add(new M13Case("GET my tutor payout methods", HttpMethod.GET, (f) -> {
			m49TutorClean();
			m49Method();
			return wallet + "/payout-methods";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutor payout terms", HttpMethod.GET, (f) -> {
			m49TutorClean();
			return wallet + "/payout-terms";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutor payout accounts", HttpMethod.GET, (f) -> {
			m49TutorClean();
			return wallet + "/payout-accounts";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST a tutor payout account", HttpMethod.POST, (f) -> {
			m49TutorClean();
			m49Method();
			return wallet + "/payout-accounts";
		}, (f) -> Map.of("methodCode", M49_METHOD, "holderName", "Matrix Tutor", "accountNumber",
				String.valueOf(1_000_000_000L + (long) (Math.random() * 8_000_000_000L))), m13(201, "TUTOR"), 404));
		cases.add(new M13Case("DELETE a tutor payout account", HttpMethod.DELETE, (f) -> {
			m49TutorClean();
			return wallet + "/payout-accounts/" + m49Account(this.m25Tutor, "UNVERIFIED");
		}, null, m13(204, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutor payouts", HttpMethod.GET, (f) -> {
			m49TutorClean();
			return wallet + "/payouts";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET one of my tutor payouts", HttpMethod.GET, (f) -> {
			m49TutorClean();
			UUID account = m49Account(this.m25Tutor, "VERIFIED");
			UUID id = Ids.newId();
			this.jdbc.update("""
					insert into tutor_payout_requests (id, tutor_id, account_id, country_code, amount_minor, currency_code, second_approval_required, requested_at)
					values (?, ?, ?, 'ET', 10000, 'ETB', false, now())""", id, this.m25Tutor, account);
			return wallet + "/payouts/" + id;
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST withdraw one of my tutor payouts", HttpMethod.POST, (f) -> {
			m49TutorClean();
			UUID account = m49Account(this.m25Tutor, "VERIFIED");
			UUID id = Ids.newId();
			this.jdbc.update("""
					insert into tutor_payout_requests (id, tutor_id, account_id, country_code, amount_minor, currency_code, second_approval_required, requested_at)
					values (?, ?, ?, 'ET', 10000, 'ETB', false, now())""", id, this.m25Tutor, account);
			return wallet + "/payouts/" + id + "/withdraw";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST a tutor payout request", HttpMethod.POST, (f) -> {
			m49TutorClean();
			m49Earned(this.m25Tutor, 10_000);
			return wallet + "/payouts";
		}, (f) -> Map.of("accountId", m49Account(this.m25Tutor, "VERIFIED"), "amountMinor", 10_000, "currencyCode", "ETB"), m13(201, "TUTOR"), 404));
		// --- finance: platform administrators only
		Map<String, Integer> readers = m13(200, "PLATFORM_ADMIN", "TUTORING_OPS", "TUTORING_FINANCE");
		Map<String, Integer> ops = m13(200, "PLATFORM_ADMIN", "TUTORING_OPS");
		Map<String, Integer> finance = m13(200, "PLATFORM_ADMIN", "TUTORING_FINANCE");
		cases.add(new M13Case("GET platform payout methods", HttpMethod.GET, (f) -> platform + "/payout-methods", null, finance, 403));
		cases.add(new M13Case("PUT a platform payout method", HttpMethod.PUT, (f) -> platform + "/payout-methods/M49_MATRIX_PUT",
				(f) -> Map.of("countryCode", "ET", "kind", "MOBILE_WALLET", "name", "Matrix wallet"), finance, 403));
		cases.add(new M13Case("GET platform payout accounts", HttpMethod.GET, (f) -> platform + "/payout-accounts?status=UNVERIFIED", null, finance, 403));
		cases.add(new M13Case("GET a platform payout account number", HttpMethod.GET,
				(f) -> platform + "/payout-accounts/" + m49SealedAccount(m49Tutor()) + "/number", null, finance, 403));
		cases.add(new M13Case("POST verify a platform payout account", HttpMethod.POST,
				(f) -> platform + "/payout-accounts/" + m49Account(m49Tutor(), "UNVERIFIED") + "/verify", null, finance, 403));
		cases.add(new M13Case("POST reject a platform payout account", HttpMethod.POST,
				(f) -> platform + "/payout-accounts/" + m49Account(m49Tutor(), "UNVERIFIED") + "/reject", (f) -> Map.of("reasonCode", "NAME_MISMATCH"), finance, 403));
		cases.add(new M13Case("GET platform payouts", HttpMethod.GET, (f) -> platform + "/payouts?status=REQUESTED", null, finance, 403));
		cases.add(new M13Case("GET a platform payout", HttpMethod.GET, (f) -> platform + "/payouts/" + m49Payout("REQUESTED"), null, finance, 403));
		cases.add(new M13Case("POST review a platform payout", HttpMethod.POST, (f) -> platform + "/payouts/" + m49Payout("REQUESTED") + "/review", null, finance, 403));
		cases.add(new M13Case("POST approve a platform payout", HttpMethod.POST, (f) -> platform + "/payouts/" + m49Payout("REQUESTED") + "/approve", null, finance, 403));
		cases.add(new M13Case("POST second-approve a platform payout", HttpMethod.POST, (f) -> platform + "/payouts/" + m49Payout("SECOND") + "/second-approve", null,
				finance, 403));
		cases.add(new M13Case("POST reject a platform payout", HttpMethod.POST, (f) -> platform + "/payouts/" + m49Payout("REQUESTED") + "/reject",
				(f) -> Map.of("reasonCode", "OTHER"), finance, 403));
		cases.add(new M13Case("POST mark a platform payout paid", HttpMethod.POST, (f) -> platform + "/payouts/" + m49Payout("APPROVED") + "/paid",
				(f) -> Map.of("transferReference", "MATRIX-1"), finance, 403));
		cases.add(new M13Case("POST mark a platform payout failed", HttpMethod.POST, (f) -> platform + "/payouts/" + m49Payout("PAID") + "/failed",
				(f) -> Map.of("reasonCode", "RETURNED_BY_BANK"), finance, 403));
		cases.add(new M13Case("GET the platform tutoring report", HttpMethod.GET, (f) -> platform + "/reports?from=2021-01-01&to=2021-01-31", null, finance, 403));
		cases.add(new M13Case("GET the platform tutoring report as CSV", HttpMethod.GET, (f) -> platform + "/reports.csv?from=2021-01-01&to=2021-01-31", null, finance,
				403));
		// --- operations: platform administrators only
		cases.add(new M13Case("GET platform tutoring home requests", HttpMethod.GET, (f) -> platform + "/home-requests", null, ops, 403));
		cases.add(new M13Case("GET platform tutor listing runs", HttpMethod.GET, (f) -> tutors + "/listing-runs", null, readers, 403));
		cases.add(new M13Case("GET a platform tutor listing history", HttpMethod.GET, (f) -> tutors + "/" + m49Tutor() + "/listing-history", null, readers, 403));
		cases.add(new M13Case("POST extend a platform tutor listing run", HttpMethod.POST, (f) -> tutors + "/listing-runs/" + m49Run("ACTIVE") + "/extend",
				(f) -> Map.of("days", 7, "reasonCode", "GOODWILL"), ops, 403));
		cases.add(new M13Case("POST suspend a platform tutor listing run", HttpMethod.POST, (f) -> tutors + "/listing-runs/" + m49Run("ACTIVE") + "/suspend",
				(f) -> Map.of("reasonCode", "POLICY_VIOLATION"), ops, 403));
		cases.add(new M13Case("POST reinstate a platform tutor listing run", HttpMethod.POST, (f) -> tutors + "/listing-runs/" + m49Run("SUSPENDED") + "/reinstate",
				(f) -> Map.of("reasonCode", "RESOLVED"), ops, 403));
		cases.add(new M13Case("GET the platform tutoring price floor", HttpMethod.GET, (f) -> tutors + "/price-floor?countryCode=ET&mediaFormat=VIDEO&minutes=60", null,
				readers, 403));
		return cases;
	}

	// ---- t4 tutor marketplace: home tutorials (M48) -------------------------------------------------------------------------

	/** The marketplace and home tutorials are open (and the platform takes no commission). */
	private void m48On() {
		m44On();
		this.settingsService.set("tutoring.home_enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
	}

	/** A seeded region of the tutor country (the matrix adds no row to the reference data: other tests count them). */
	private UUID m48Area() {
		return this.jdbc.queryForObject("select id from administrative_areas where country_code = 'ET' and level = 1 order by id limit 1", UUID.class);
	}

	/**
	 * The matrix's tutor in the directory (verified, listed, subscribed, the terms accepted) with an ACTIVE HOME service covering the matrix area:
	 * the answer is the service id.
	 */
	private UUID m48Tutor() {
		m48On();
		m25Reset("verified");
		UUID tutor = this.m25Tutor;
		this.jdbc.update("update tutor_profiles set listing_status = 'LISTED', listing_approved_rev = listing_content_rev where user_id = ?", tutor);
		m27aSubscribe(tutor);
		try {
			m27AcceptTerms(tutor);
		}
		catch (RuntimeException ex) {
			// accepted already
		}
		this.jdbc.update("delete from tutoring_home_requests where tutor_id = ?", tutor);
		this.jdbc.update("delete from tutor_services where tutor_id = ?", tutor);
		this.jdbc.update("delete from tutor_subjects where tutor_id = ?", tutor);
		this.jdbc.update("delete from tutor_locations where tutor_id = ?", tutor);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into tutor_subjects (id, tutor_id, subject_name) values (?, ?, 'Matrix maths')", subject, tutor);
		UUID location = Ids.newId();
		this.jdbc.update("insert into tutor_locations (id, tutor_id, administrative_area_id, is_primary) values (?, ?, ?, true)", location, tutor, m48Area());
		UUID service = Ids.newId();
		this.jdbc.update("insert into tutor_services (id, tutor_id, delivery_mode, status) values (?, ?, 'HOME', 'ACTIVE')", service, tutor);
		this.jdbc.update("insert into tutor_service_subjects (service_id, tutor_subject_id) values (?, ?)", service, subject);
		this.jdbc.update("insert into tutor_service_locations (service_id, tutor_location_id) values (?, ?)", service, location);
		this.jdbc.update("insert into tutor_service_prices (service_id, duration_minutes, price_minor, currency_code) values (?, 60, 2000, 'ETB')", service);
		return service;
	}

	/** The adult learner (SELF) of DIRECTORY_ADULT: an adult needs no safeguarding checks of the tutor. */
	private UUID m48SelfLearner() {
		this.jdbc.update("""
				insert into tutoring_learners (id, owner_user_id, kind) select ?, ?, 'SELF'
				 where not exists (select 1 from tutoring_learners where owner_user_id = ? and kind = 'SELF')""", Ids.newId(), this.m27Adult, this.m27Adult);
		return this.jdbc.queryForObject("select id from tutoring_learners where owner_user_id = ? and kind = 'SELF'", UUID.class, this.m27Adult);
	}

	private static java.sql.Timestamp m48At(java.time.Instant instant) {
		return java.sql.Timestamp.from(instant.truncatedTo(java.time.temporal.ChronoUnit.MINUTES));
	}

	private static java.time.Instant m48Day(int days) {
		return java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.DAYS).plus(days, java.time.temporal.ChronoUnit.DAYS).plus(10, java.time.temporal.ChronoUnit.HOURS);
	}

	/**
	 * A request of DIRECTORY_ADULT to the matrix's tutor in the given state (REQUESTED, PROPOSED or ACCEPTED; an ACCEPTED one with its first lesson
	 * already begun when {@code started}); the pair's earlier requests are removed first. An ACCEPTED request also gets an address through the API.
	 */
	private UUID m48Request(String status, boolean started, boolean address) {
		UUID service = m48Tutor();
		UUID tutor = this.m25Tutor;
		UUID family = this.m27Adult;
		UUID learner = m48SelfLearner();
		UUID id = Ids.newId();
		java.time.Instant now = java.time.Instant.now();
		boolean open = status.equals("REQUESTED") || status.equals("PROPOSED");
		boolean accepted = status.equals("ACCEPTED");
		java.time.Instant lesson = started ? now.minus(2, java.time.temporal.ChronoUnit.HOURS) : m48Day(3);
		this.jdbc.update("""
				insert into tutoring_home_requests (id, learner_id, requested_by, tutor_id, service_id, area_id, time_zone, buffer_minutes, status, expires_at, proposed_at,
				                                    accepted_at, last_lesson_end_at)
				values (?, ?, ?, ?, ?, ?, 'UTC', 0, ?, ?, ?, ?, ?)""", id, learner, family, tutor, service, m48Area(), status,
				open ? m48At(now.plus(3, java.time.temporal.ChronoUnit.DAYS)) : null, status.equals("PROPOSED") ? m48At(now) : null, accepted ? m48At(now) : null,
				accepted ? m48At(lesson.plus(60, java.time.temporal.ChronoUnit.MINUTES)) : null);
		if (open) {
			this.jdbc.update("insert into tutoring_home_request_times (request_id, kind, position, starts_at, duration_minutes) values (?, 'PREFERRED', 1, ?, 60)", id,
					m48At(m48Day(3)));
		}
		if (status.equals("PROPOSED")) {
			this.jdbc.update("insert into tutoring_home_request_times (request_id, kind, position, starts_at, duration_minutes) values (?, 'PROPOSED', 1, ?, 60)", id,
					m48At(m48Day(5)));
		}
		if (accepted) {
			this.jdbc.update("insert into tutoring_home_request_times (request_id, kind, position, starts_at, duration_minutes) values (?, 'AGREED', 1, ?, 60)", id, m48At(lesson));
			if (address) {
				// sealed with the module's own cipher (package-private, so by reflection): the address endpoint is limited per person and the cases are many
				try {
					Class<?> type = Class.forName("com.nemaz.school.tutoring.application.HomeAddressCipher");
					Object cipher = this.applicationContext.getBean(type);
					java.lang.reflect.Method context = type.getDeclaredMethod("contextOf", UUID.class);
					java.lang.reflect.Method encrypt = type.getDeclaredMethod("encrypt", String.class, String.class);
					context.setAccessible(true);
					encrypt.setAccessible(true);
					String envelope = (String) encrypt.invoke(cipher, "Matrix street 1, the blue gate", context.invoke(null, id));
					this.jdbc.update("update tutoring_home_requests set address_envelope = ?, address_set_at = now() where id = ?", envelope, id);
				}
				catch (ReflectiveOperationException ex) {
					throw new IllegalStateException(ex);
				}
			}
		}
		return id;
	}

	List<M13Case> homeTutorialCases() {
		List<M13Case> cases = new ArrayList<>();
		String family = "/api/v1/tutoring/home-requests";
		String tutor = "/api/v1/tutors/me/home-requests";
		// --- the family's side: verified adults only (a student is 404, any other account 403); somebody else's request is 404
		Map<String, Integer> students = m13(404, "STUDENT_A1", "STUDENT_A2", "STUDENT_FORMER_A", "STUDENT_B1");
		Map<String, Integer> notOwners = m13(m13(404, "GUARDIAN_A1", "GUARDIAN_OF_A2"), students);
		cases.add(new M13Case("GET my home tutorial requests", HttpMethod.GET, (f) -> {
			m48On();
			return family;
		}, null, m13(m13(200, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT"), students), 403));
		cases.add(new M13Case("POST a home tutorial request", HttpMethod.POST, (f) -> {
			UUID service = m48Tutor();
			this.m48Service = service;
			return family;
		}, (f) -> Map.of("tutorId", this.m25Tutor, "serviceId", this.m48Service, "learnerId", m48SelfLearner(), "areaId", m48Area(), "preferredTimes",
				List.of(Map.of("startsAt", m48At(m48Day(3)).toInstant().toString(), "durationMinutes", 60))),
				m13(m13(201, "DIRECTORY_ADULT"), m13(m13(404, "GUARDIAN_A1", "GUARDIAN_OF_A2"), students)), 403));
		cases.add(new M13Case("GET a home tutorial request", HttpMethod.GET, (f) -> family + "/" + m48Request("REQUESTED", false, false), null,
				m13(m13(200, "DIRECTORY_ADULT"), notOwners), 403));
		cases.add(new M13Case("POST accept a home tutorial proposal", HttpMethod.POST, (f) -> family + "/" + m48Request("PROPOSED", false, false) + "/accept-proposal", null,
				m13(m13(200, "DIRECTORY_ADULT"), notOwners), 403));
		cases.add(new M13Case("POST decline a home tutorial proposal", HttpMethod.POST, (f) -> family + "/" + m48Request("PROPOSED", false, false) + "/decline", null,
				m13(m13(200, "DIRECTORY_ADULT"), notOwners), 403));
		cases.add(new M13Case("POST cancel a home tutorial request", HttpMethod.POST, (f) -> family + "/" + m48Request("REQUESTED", false, false) + "/cancel", null,
				m13(m13(200, "DIRECTORY_ADULT"), notOwners), 403));
		cases.add(new M13Case("PUT the address of a home tutorial", HttpMethod.PUT, (f) -> family + "/" + m48Request("ACCEPTED", false, false) + "/address",
				(f) -> Map.of("address", "Matrix street 2, the red gate"), m13(m13(204, "DIRECTORY_ADULT"), notOwners), 403));
		cases.add(new M13Case("GET the address of a home tutorial", HttpMethod.GET, (f) -> family + "/" + m48Request("ACCEPTED", false, true) + "/address", null,
				m13(m13(200, "DIRECTORY_ADULT"), notOwners), 403));
		// --- the tutor's side: the tutor succeeds, everybody else (students included) meets 404 "no tutor profile"
		cases.add(new M13Case("GET home requests addressed to me", HttpMethod.GET, (f) -> {
			m48Tutor();
			return tutor;
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET a home request addressed to me", HttpMethod.GET, (f) -> tutor + "/" + m48Request("REQUESTED", false, false), null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST accept a home request", HttpMethod.POST, (f) -> tutor + "/" + m48Request("REQUESTED", false, false) + "/accept", null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST decline a home request", HttpMethod.POST, (f) -> tutor + "/" + m48Request("REQUESTED", false, false) + "/decline",
				(f) -> Map.of("reasonCode", "OTHER"), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST propose other times for a home request", HttpMethod.POST, (f) -> tutor + "/" + m48Request("REQUESTED", false, false) + "/propose",
				(f) -> Map.of("proposedTimes", List.of(Map.of("startsAt", m48At(m48Day(6)).toInstant().toString(), "durationMinutes", 60))), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST complete a home tutorial", HttpMethod.POST, (f) -> tutor + "/" + m48Request("ACCEPTED", true, false) + "/complete", null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST cancel a home tutorial as the tutor", HttpMethod.POST, (f) -> tutor + "/" + m48Request("ACCEPTED", false, false) + "/cancel", null,
				m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET the address of a home tutorial as the tutor", HttpMethod.GET, (f) -> tutor + "/" + m48Request("ACCEPTED", false, true) + "/address", null,
				m13(200, "TUTOR"), 404));
		return cases;
	}


	// ---- t4 tutor marketplace: HOME group classes, places and the venue (M47d) ------------------------------------------------

	/** The matrix's tutor in the directory with an ACTIVE HOME service, group classes and home tutorials on: the tutor's id. */
	private UUID m47dTutor() {
		m47On();
		m48Tutor();
		return this.m25Tutor;
	}

	/** A published HOME class (for adults) of the tutor in the matrix area, with no price. */
	private UUID m47dClass(UUID tutor) {
		UUID subject = this.jdbc.queryForObject("select id from tutor_subjects where tutor_id = ? order by id limit 1", UUID.class, tutor);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into tutoring_group_classes (id, tutor_id, title, description, tutor_subject_id, age_groups, media_format, price_per_session_minor,
				                                    currency_code, country_code, session_minutes, min_learners, max_learners, status, published_at, approved_rev, delivery_mode, area_id)
				values (?, ?, 'Matrix home class', 'A matrix class at a place', ?, array['ADULT'], null, null, 'ETB', 'ET', 60, 1, 6, 'PUBLISHED', now(), 1, 'HOME', ?)""", id,
				tutor, subject, m48Area());
		return id;
	}

	/** A published HOME weekly time (OPEN, two sessions), with a sealed venue when {@code venue}. */
	private UUID m47dSection(UUID classId, UUID tutor, boolean venue) {
		UUID id = Ids.newId();
		java.time.Instant first = m47Start();
		java.time.ZonedDateTime start = first.atZone(java.time.ZoneOffset.UTC);
		this.jdbc.update("""
				insert into tutoring_group_sections (id, class_id, tutor_id, day_of_week, start_time, time_zone, first_session_on, session_count, enrolment_deadline,
				                                     currency_code, country_code, session_minutes, min_learners, max_learners, age_groups, status, delivery_mode)
				values (?, ?, ?, ?, ?, 'UTC', ?, 2, ?, 'ETB', 'ET', 60, 1, 6, array['ADULT'], 'DRAFT', 'HOME')""", id, classId, tutor, start.getDayOfWeek().getValue(),
				start.toLocalTime(), start.toLocalDate(), java.sql.Timestamp.from(first.minusSeconds(60)));
		for (int seq = 1; seq <= 2; seq++) {
			UUID session = Ids.newId();
			java.time.Instant at = first.plusSeconds(7L * 86_400 * (seq - 1));
			this.jdbc.update("insert into tutoring_group_sessions (id, section_id, seq, starts_at, ends_at) values (?, ?, ?, ?, ?)", session, id, seq,
					java.sql.Timestamp.from(at), java.sql.Timestamp.from(at.plusSeconds(3600)));
			this.jdbc.update("insert into tutor_time_blocks (tutor_id, period, source_type, source_id) values (?, tstzrange(?, ?, '[)'), 'GROUP_SESSION', ?)", tutor,
					java.sql.Timestamp.from(at), java.sql.Timestamp.from(at.plusSeconds(3600)), session);
		}
		if (venue) {
			// sealed with the module's own cipher (package-private, so by reflection): the venue endpoints are limited per person and the cases are many
			try {
				Class<?> type = Class.forName("com.nemaz.school.tutoring.application.HomeAddressCipher");
				Object cipher = this.applicationContext.getBean(type);
				java.lang.reflect.Method context = type.getDeclaredMethod("venueContextOf", UUID.class);
				java.lang.reflect.Method encrypt = type.getDeclaredMethod("encrypt", String.class, String.class);
				context.setAccessible(true);
				encrypt.setAccessible(true);
				String envelope = (String) encrypt.invoke(cipher, "Matrix street 3, the green gate", context.invoke(null, id));
				this.jdbc.update("update tutoring_group_sections set venue_envelope = ?, venue_set_at = now() where id = ?", envelope, id);
			}
			catch (ReflectiveOperationException ex) {
				throw new IllegalStateException(ex);
			}
		}
		this.jdbc.update("update tutoring_group_sections set status = 'OPEN', published_at = now() where id = ?", id);
		return id;
	}

	/** A place of DIRECTORY_ADULT's adult learner in a fresh published HOME time of the matrix's tutor, in the given state. */
	private UUID m47dPlace(String status) {
		UUID tutor = m47dTutor();
		UUID section = m47dSection(m47dClass(tutor), tutor, true);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into tutoring_group_places (id, section_id, learner_id, requested_by, tutor_id, country_code, status, answer_by, accepted_at)
				values (?, ?, ?, ?, ?, 'ET', 'REQUESTED', now() + interval '1 day', null)""", id, section, m46AdultLearner(), this.m27Adult, tutor);
		if (!"REQUESTED".equals(status)) {
			this.jdbc.update("update tutoring_group_places set status = 'ACCEPTED', accepted_at = now() where id = ?", id);
		}
		return id;
	}

	List<M13Case> homeGroupCases() {
		List<M13Case> cases = new ArrayList<>();
		String family = "/api/v1/tutoring/group-places";
		String teaching = "/api/v1/tutoring/teaching";
		Map<String, Integer> students = m13(404, "STUDENT_A1", "STUDENT_A2", "STUDENT_FORMER_A", "STUDENT_B1");
		Map<String, Integer> notOwners = m13(m13(404, "GUARDIAN_A1", "GUARDIAN_OF_A2"), students);
		cases.add(new M13Case("GET my tutoring group places", HttpMethod.GET, (f) -> {
			m47dTutor();
			return family;
		}, null, students, 200));
		cases.add(new M13Case("POST a tutoring group place (a request)", HttpMethod.POST, (f) -> {
			m47dTutor();
			return family;
		}, (f) -> {
			UUID tutor = m47dTutor();
			return Map.of("learnerId", m46AdultLearner(), "sectionId", m47dSection(m47dClass(tutor), tutor, true));
		}, m13(m13(201, "DIRECTORY_ADULT"), notOwners), 403));
		cases.add(new M13Case("GET a tutoring group place", HttpMethod.GET, (f) -> family + "/" + m47dPlace("REQUESTED"), null, m13(m13(200, "DIRECTORY_ADULT"), notOwners), 404));
		cases.add(new M13Case("POST cancel a tutoring group place", HttpMethod.POST, (f) -> family + "/" + m47dPlace("ACCEPTED") + "/cancel", (f) -> Map.of("reasonCode", "OTHER"),
				m13(m13(200, "DIRECTORY_ADULT"), notOwners), 404));
		cases.add(new M13Case("GET the venue of a tutoring group place", HttpMethod.GET, (f) -> family + "/" + m47dPlace("ACCEPTED") + "/venue", null,
				m13(m13(200, "DIRECTORY_ADULT"), notOwners), 404));
		cases.add(new M13Case("POST accept a tutoring group place", HttpMethod.POST, (f) -> teaching + "/group-places/" + m47dPlace("REQUESTED") + "/accept", null,
				m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST decline a tutoring group place", HttpMethod.POST, (f) -> teaching + "/group-places/" + m47dPlace("REQUESTED") + "/decline",
				(f) -> Map.of("reasonCode", "NOT_A_FIT"), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST remove a tutoring group place", HttpMethod.POST, (f) -> teaching + "/group-places/" + m47dPlace("ACCEPTED") + "/remove",
				(f) -> Map.of("reasonCode", "NOT_AVAILABLE"), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PUT the venue of a tutoring group section", HttpMethod.PUT, (f) -> {
			UUID tutor = m47dTutor();
			return teaching + "/group-sections/" + m47dSection(m47dClass(tutor), tutor, false) + "/venue";
		}, (f) -> Map.of("venue", "Matrix street 4, the red gate"), m13(200, "TUTOR"), 404));
		// M47d: a session of a HOME time is reportable by the adult of an ACCEPTED place in it (the tutor's report is the online case's)
		cases.add(new M13Case("POST report a tutoring group session at a place (the adult of an accepted place)", HttpMethod.POST, (f) -> {
			m47dTutor();
			return "/api/v1/moderation/reports";
		}, (f) -> {
			UUID place = m47dPlace("ACCEPTED");
			UUID session = this.jdbc.queryForObject("""
					select x.id from tutoring_group_sessions x join tutoring_group_places p on p.section_id = x.section_id where p.id = ? and x.seq = 1""", UUID.class, place);
			return Map.of("targetType", "TUTORING_GROUP_SESSION", "targetId", session, "reasonCode", "SPAM");
		}, m13(201, "DIRECTORY_ADULT", "TUTOR"), 404));
		cases.add(new M13Case("GET the venue of my tutoring group section", HttpMethod.GET, (f) -> {
			UUID tutor = m47dTutor();
			return teaching + "/group-sections/" + m47dSection(m47dClass(tutor), tutor, true) + "/venue";
		}, null, m13(200, "TUTOR"), 404));
		return cases;
	}

	/** The HOME service of the matrix's tutor made by the last {@link #m48Tutor()} (read by the body of the create case). */
	private UUID m48Service;

	List<M13Case> tutorCases() {
		List<M13Case> cases = new ArrayList<>();
		String me = TUTORS + "/me";
		// --- the tutor's own side: the tutor succeeds, everybody else (students included) meets 404 "no profile"
		cases.add(new M13Case("GET tutor capabilities", HttpMethod.GET, (f) -> {
			tutorsOn();
			return TUTORS + "/capabilities";
		}, null, m13(200), 200));
		cases.add(new M13Case("GET my tutor profile", HttpMethod.GET, (f) -> {
			m25Reset("fresh");
			return me;
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PATCH my tutor profile", HttpMethod.PATCH, (f) -> {
			m25Reset("fresh");
			return me;
		}, (f) -> Map.of("yearsExperience", 5), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PUT my tutor subjects", HttpMethod.PUT, (f) -> {
			m25Reset("fresh");
			return me + "/subjects";
		}, (f) -> Map.of("subjects", List.of("Maths")), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PUT my tutor languages", HttpMethod.PUT, (f) -> {
			m25Reset("fresh");
			return me + "/languages";
		}, (f) -> Map.of("languages", List.of(Map.of("languageCode", "en", "proficiency", "FLUENT"))), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST my tutor qualification", HttpMethod.POST, (f) -> {
			m25Reset("fresh");
			return me + "/qualifications";
		}, (f) -> Map.of("type", "CERTIFICATE", "title", "Matrix certificate"), m13(201, "TUTOR"), 404));
		cases.add(new M13Case("PATCH my tutor qualification", HttpMethod.PATCH, (f) -> me + "/qualifications/" + m25Qualification(),
				(f) -> Map.of("title", "Renamed"), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("DELETE my tutor qualification", HttpMethod.DELETE, (f) -> me + "/qualifications/" + m25Qualification(), null,
				m13(204, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutor verification", HttpMethod.GET, (f) -> {
			m25Reset("fresh");
			return me + "/verification";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PUT my tutor verification document", HttpMethod.PUT, (f) -> {
			m25Reset("fresh");
			return me + "/verification/documents/NATIONAL_ID";
		}, (f) -> Map.of("mediaId", m25Media(this.m25Tutor)), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("DELETE my tutor verification document", HttpMethod.DELETE, (f) -> {
			m25Reset("draft");
			return me + "/verification/documents/NATIONAL_ID";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST submit my tutor verification", HttpMethod.POST, (f) -> {
			m25Reset("draft");
			return me + "/verification/submit";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST submit my tutor listing", HttpMethod.POST, (f) -> {
			m25Reset("verified");
			m27AcceptTerms(this.m25Tutor);
			return me + "/listing/submit";
		}, null, m13(200, "TUTOR"), 404));
		// --- the platform's review: platform administrators and moderators only; nobody else, whatever their role
		Map<String, Integer> reviewers = m13(200, "PLATFORM_ADMIN", "PLATFORM_MODERATOR");
		cases.add(new M13Case("GET tutor verification requests", HttpMethod.GET, (f) -> TUTOR_REVIEW + "/verification-requests", null, reviewers, 403));
		cases.add(new M13Case("GET a tutor verification request", HttpMethod.GET, (f) -> TUTOR_REVIEW + "/verification-requests/" + m25RequestId(), null,
				reviewers, 403));
		cases.add(new M13Case("PUT a tutor document decision", HttpMethod.PUT,
				(f) -> TUTOR_REVIEW + "/verification-requests/" + m25RequestId() + "/documents/NATIONAL_ID", (f) -> Map.of("decision", "ACCEPTED"), reviewers, 403));
		cases.add(new M13Case("PUT a tutor qualification decision", HttpMethod.PUT, (f) -> {
			UUID tutor = m25Submitted();
			UUID qualification = Ids.newId();
			this.jdbc.update("insert into tutor_qualifications (id, tutor_id, qualification_type, title) values (?, ?, 'DEGREE', 'Matrix')", qualification, tutor);
			return TUTOR_REVIEW + "/verification-requests/" + this.m25Request + "/qualifications/" + qualification;
		}, (f) -> Map.of("decision", "ACCEPTED"), reviewers, 403));
		cases.add(new M13Case("POST a tutor verification decision", HttpMethod.POST,
				(f) -> TUTOR_REVIEW + "/verification-requests/" + m25RequestId() + "/decision", (f) -> Map.of("decision", "REJECT", "reasonCode", "NOT_ELIGIBLE"), reviewers,
				403));
		cases.add(new M13Case("GET tutor listing reviews", HttpMethod.GET, (f) -> TUTOR_REVIEW + "/listing-reviews", null, reviewers, 403));
		cases.add(new M13Case("POST a tutor listing decision", HttpMethod.POST, (f) -> {
			UUID tutor = this.personas.createUser("m25-listing", "ACTIVE");
			m25Profile(tutor, "VERIFIED", "PENDING_REVIEW");
			return TUTOR_REVIEW + "/" + tutor + "/listing/decision";
		}, (f) -> Map.of("decision", "APPROVE", "contentRev", 1), m13(204, "PLATFORM_ADMIN", "PLATFORM_MODERATOR"), 403));
		cases.add(new M13Case("POST suspend a tutor", HttpMethod.POST, (f) -> {
			UUID tutor = this.personas.createUser("m25-suspend", "ACTIVE");
			m25Profile(tutor, "VERIFIED", "DRAFT");
			return TUTOR_REVIEW + "/" + tutor + "/suspend";
		}, (f) -> Map.of("reasonCode", "OTHER"), m13(204, "PLATFORM_ADMIN", "PLATFORM_MODERATOR"), 403));
		cases.add(new M13Case("POST reinstate a tutor", HttpMethod.POST, (f) -> {
			UUID tutor = this.personas.createUser("m25-reinstate", "ACTIVE");
			m25Profile(tutor, "SUSPENDED", "DRAFT");
			return TUTOR_REVIEW + "/" + tutor + "/reinstate";
		}, null, m13(204, "PLATFORM_ADMIN", "PLATFORM_MODERATOR"), 403));
		// --- what a country asks of a tutor (D51): platform administrators only, moderators (who review) included in the refusals
		cases.add(new M13Case("GET a country's tutor requirements", HttpMethod.GET, (f) -> TUTOR_REVIEW + "/requirements/ET", null,
				m13(200, "PLATFORM_ADMIN"), 403));
		// the same value the seed has, so that the case changes nothing for the other tests
		cases.add(new M13Case("PATCH a country's tutor requirement", HttpMethod.PATCH, (f) -> TUTOR_REVIEW + "/requirements/ET/POLICE_CLEARANCE",
				(f) -> Map.of("mandatory", false), m13(200, "PLATFORM_ADMIN"), 403));
		// --- the tutor directory (M26, t4 tutors): the tutor's own directory profile, then what families read
		cases.add(new M13Case("PATCH my tutor directory settings", HttpMethod.PATCH, (f) -> {
			m25Reset("fresh");
			return me + "/directory";
		}, (f) -> Map.of("acceptingLearners", true), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PUT my tutor locations", HttpMethod.PUT, (f) -> {
			m25Reset("fresh");
			return me + "/locations";
		}, (f) -> Map.of("locations", List.of()), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PUT my tutor availability", HttpMethod.PUT, (f) -> {
			m25Reset("fresh");
			return me + "/availability";
		}, (f) -> Map.of("slots", List.of()), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("PATCH my tutor subject details", HttpMethod.PATCH, (f) -> {
			m25Reset("fresh");
			UUID subject = Ids.newId();
			this.jdbc.update("delete from tutor_subjects where tutor_id = ?", this.m25Tutor);
			this.jdbc.update("insert into tutor_subjects (id, tutor_id, subject_name) values (?, ?, 'Matrix maths')", subject, this.m25Tutor);
			return me + "/subjects/" + subject;
		}, (f) -> Map.of("clearCurriculum", true), m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutor directory preview", HttpMethod.GET, (f) -> {
			m25Reset("fresh");
			return me + "/directory-preview";
		}, null, m13(200, "TUTOR"), 404));
		// families: verified adults only (a guardian with an ACTIVE link, an adult with a date of birth); a student has no directory at all (404);
		// everybody else, whatever their role (administrators included), is refused (403)
		Map<String, Integer> students = m13(404, "STUDENT_A1", "STUDENT_A2", "STUDENT_FORMER_A", "STUDENT_B1");
		Map<String, Integer> browsers = m13(m13(200, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT"), students);
		cases.add(new M13Case("GET tutor directory capabilities", HttpMethod.GET, (f) -> {
			tutorsOn();
			return TUTOR_DIRECTORY + "/capabilities";
		}, null, students, 200));
		cases.add(new M13Case("GET tutor directory search", HttpMethod.GET, (f) -> {
			tutorsOn();
			return TUTOR_DIRECTORY + "/search?q=matrix";
		}, null, browsers, 403));
		cases.add(new M13Case("GET a tutor directory profile", HttpMethod.GET, (f) -> {
			tutorsOn();
			UUID listed = this.personas.createUser("m26-listed", "ACTIVE");
			m25Profile(listed, "VERIFIED", "LISTED");
			this.jdbc.update("""
					insert into subscriptions (plan_id, subscriber_type, tutor_id, status, current_period_start, current_period_end, grace_ends_at)
					select id, 'TUTOR', ?, 'ACTIVE', now() - interval '1 day', now() + interval '10 years', now() + interval '10 years 7 days'
					  from subscription_plans where code = 'TUTOR_PRO'""", listed);
			return TUTOR_DIRECTORY + "/tutors/" + listed;
		}, null, browsers, 403));
		cases.add(new M13Case("GET tutor directory areas", HttpMethod.GET, (f) -> {
			tutorsOn();
			return TUTOR_DIRECTORY + "/areas";
		}, null, m13(m13(200, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT", "TUTOR"), students), 403));
		cases.add(new M13Case("GET tutor directory curriculum", HttpMethod.GET, (f) -> {
			tutorsOn();
			return TUTOR_DIRECTORY + "/curriculum";
		}, null, m13(m13(200, "GUARDIAN_A1", "GUARDIAN_OF_A2", "DIRECTORY_ADULT", "TUTOR"), students), 403));
		// --- t4 tutor inquiries (M27a)
		cases.addAll(tutorInquiryCases());
		// --- the listing subscription (M27 part B, t4 tutors): the tutor's own side (a fresh matrix tutor is not verified yet, so the gated calls are 409)
		String sub = me + "/listing-subscription";
		cases.add(new M13Case("GET my tutor listing subscription", HttpMethod.GET, (f) -> {
			m25Reset("fresh");
			return sub;
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("POST start my tutor listing trial", HttpMethod.POST, (f) -> {
			m25Reset("fresh");
			return sub + "/trial";
		}, null, m13(409, "TUTOR"), 404));
		cases.add(new M13Case("POST ask for my tutor listing invoice", HttpMethod.POST, (f) -> {
			m25Reset("fresh");
			return sub + "/invoices";
		}, null, m13(409, "TUTOR"), 404));
		cases.add(new M13Case("GET my tutor listing invoices", HttpMethod.GET, (f) -> {
			m25Reset("fresh");
			return sub + "/invoices";
		}, null, m13(200, "TUTOR"), 404));
		cases.add(new M13Case("GET one of my tutor listing invoices", HttpMethod.GET, (f) -> {
			m25Reset("fresh");
			return sub + "/invoices/" + m27Invoice(this.m25Tutor, "VOID");
		}, null, m13(200, "TUTOR"), 404));
		// the platform's side: platform administrators only (moderators, country and school administrators included in the refusals)
		cases.add(new M13Case("GET billing plans", HttpMethod.GET, (f) -> BILLING + "/plans", null, m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("PATCH a billing plan", HttpMethod.PATCH, (f) -> BILLING + "/plans/TUTOR_PRO", (f) -> Map.of("billingPeriod", "MONTHLY"),
				m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("GET the prices of a plan", HttpMethod.GET, (f) -> BILLING + "/plans/TUTOR_PRO/prices", null, m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("POST a price of a plan", HttpMethod.POST, (f) -> {
			this.jdbc.update("""
					insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values ('ET', 'SIMULATED', true, 0)
					on conflict (country_code, provider_code) do update set is_enabled = true""");
			return BILLING + "/plans/TUTOR_PRO/prices";
		},
				(f) -> Map.of("countryCode", "ET", "currencyCode", "ETB", "amountMinor", 100000, "kind", "STANDARD"), m13(201, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("POST retire a price of a plan", HttpMethod.POST, (f) -> BILLING + "/plans/TUTOR_PRO/prices/" + m27Price() + "/retire", null,
				m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("GET platform invoices", HttpMethod.GET, (f) -> BILLING + "/invoices", null, m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("GET a platform invoice", HttpMethod.GET, (f) -> BILLING + "/invoices/" + m27Invoice(this.personas.createUser("m27-get", "ACTIVE"), "VOID"), null,
				m13(200, "PLATFORM_ADMIN"), 403));
		cases.add(new M13Case("POST void a platform invoice", HttpMethod.POST, (f) -> BILLING + "/invoices/" + m27Invoice(this.personas.createUser("m27-void", "ACTIVE"), "ISSUED")
				+ "/void", (f) -> Map.of("reasonCode", "OTHER"), m13(200, "PLATFORM_ADMIN"), 403));
		// --- t4 tutor marketplace (M44): before the case below, which gives every adult who calls it a tutor profile
		cases.addAll(tutoringCases());
		cases.addAll(homeTutorialCases());
		cases.addAll(homeGroupCases());
		// --- last, because every adult who calls it gets a profile: students are refused, the matrix's tutor already has one
		Map<String, Integer> notAdults = m13(403, "STUDENT_A1", "STUDENT_A2", "STUDENT_FORMER_A", "STUDENT_B1");
		Map<String, Integer> adults = new HashMap<>();
		for (String name : MatrixPersonas.all()) {
			if (!name.equals("SUSPENDED_USER") && !notAdults.containsKey(name)) {
				adults.put(name, 201);
			}
		}
		adults.put("TUTOR", 409);
		cases.add(new M13Case("POST create my tutor profile", HttpMethod.POST, (f) -> {
			tutorsOn();
			return me;
		}, (f) -> Map.of("countryCode", "ET", "adultConfirmed", true), m13(adults, notAdults), 403));
		return cases;
	}

	@TestFactory
	@Order(1)
	Stream<DynamicTest> everyModerationAndSafeguardingEndpointAllowsExactlyTheExpectedPersonas() {
		Fixture fixture = this.personas.fixture();
		Map<String, Persona> everyone = m13Personas(fixture);
		MatrixRecorder.reset("moderation");
		return moderationCases().stream().filter((c) -> selected(c.name())).map((c) -> DynamicTest.dynamicTest(c.name(), () -> {
			List<String> mismatches = new ArrayList<>();
			Map<String, Integer> expectedByPersona = new LinkedHashMap<>();
			java.util.Set<String> patterns = new TreeSet<>();
			for (Map.Entry<String, Persona> entry : everyone.entrySet()) {
				int expected = (!c.open() && "SUSPENDED_USER".equals(entry.getKey())) ? 401 : c.allowed().getOrDefault(entry.getKey(), c.denied());
				expectedByPersona.put(entry.getKey(), expected);
				// a random address per call: the public reads are limited per address, and every test shares 127.0.0.1
				MockHttpServletRequestBuilder builder = request(c.method(), c.url().apply(fixture)).with(ClientAddress.fromRandom());
				if (c.body() != null) {
					builder = builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(c.body().apply(fixture)));
				}
				MvcResult result = this.mvc.perform(builder.with(entry.getValue().bearer())).andReturn();
				pattern(result, patterns);
				int status = result.getResponse().getStatus();
				if (status != expected) {
					mismatches.add(entry.getKey() + ": expected " + expected + " but was " + status);
				}
			}
			MockHttpServletRequestBuilder anonymous = request(c.method(), c.url().apply(fixture)).with(ClientAddress.fromRandom());
			if (c.body() != null) {
				anonymous = anonymous.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(c.body().apply(fixture)));
			}
			int status = this.mvc.perform(anonymous).andReturn().getResponse().getStatus();
			int anonymousExpected = c.open() ? c.denied() : 401;
			if (status != anonymousExpected) {
				mismatches.add("anonymous: expected " + anonymousExpected + " but was " + status);
			}
			MatrixRecorder.add(new MatrixRecorder.Entry("moderation", c.name(), c.method(), patterns, expectedByPersona, anonymousExpected));
			assertThat(mismatches).as(c.name()).isEmpty();
		}));
	}

	@TestFactory
	@Order(2)
	Stream<DynamicTest> everyEndpointAllowsExactlyTheExpectedPersonas() {
		Fixture fixture = this.personas.fixture();
		MatrixRecorder.reset("main");
		return cases().stream().filter((c) -> selected(c.name())).map((c) -> DynamicTest.dynamicTest(c.name(), () -> {
			List<String> mismatches = new ArrayList<>();
			Map<Name, Integer> actual = new HashMap<>();
			Map<String, Integer> expectedByPersona = new LinkedHashMap<>();
			java.util.Set<String> patterns = new TreeSet<>();
			for (Name name : Name.values()) {
				int expected = (name == SUSPENDED_USER) ? c.anonymous() : c.allowed().getOrDefault(name, c.denied());
				expectedByPersona.put(name.name(), expected);
				MvcResult result = call(c, fixture, this.personas.get(name));
				int status = result.getResponse().getStatus();
				pattern(result, patterns);
				actual.put(name, status);
				if (status != expected) {
					mismatches.add(name + ": expected " + expected + " but was " + status);
				}
			}
			int anonymous = call(c, fixture, null).getResponse().getStatus();
			if (anonymous != c.anonymous()) {
				mismatches.add("anonymous: expected " + c.anonymous() + " but was " + anonymous);
			}
			MatrixRecorder.add(new MatrixRecorder.Entry("main", c.name(), c.method(), patterns, expectedByPersona, c.anonymous()));
			assertThat(mismatches).as(c.name() + " " + actual).isEmpty();
		}));
	}

	/** The controller mapping a request was routed to (set by Spring MVC before the handler, so also for refused calls). */
	private static void pattern(MvcResult result, java.util.Set<String> patterns) {
		Object pattern = result.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
		if (pattern != null) {
			patterns.add(pattern.toString());
		}
	}

	private MvcResult call(Case c, Fixture fixture, Persona persona) throws Exception {
		MockHttpServletRequestBuilder builder = request(c.method(), c.url().apply(fixture));
		if (c.body() != null) {
			Object body = c.body().apply(fixture);
			if (body instanceof CsvBody csv) {
				// t1 curriculum (M16b): the import takes a CSV file, not JSON
				builder = builder.contentType("text/csv").content(csv.text().getBytes(java.nio.charset.StandardCharsets.UTF_8));
			}
			else {
				builder = builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body));
			}
		}
		if (persona != null) {
			builder = builder.with(persona.bearer());
		}
		return this.mvc.perform(builder).andReturn();
	}

	// ---- coverage guard and the generated document ------------------------------------------------------------------

	/** Every HTTP endpoint of the application under /api, from the Spring handler mappings (what is really routable). */
	List<MatrixDocument.Endpoint> endpoints() {
		Map<String, MatrixDocument.Endpoint> endpoints = new TreeMap<>();
		for (Map.Entry<RequestMappingInfo, HandlerMethod> mapping : this.handlerMappings.getHandlerMethods().entrySet()) {
			RequestMappingInfo info = mapping.getKey();
			if (info.getPathPatternsCondition() == null) {
				continue;
			}
			String[] parts = mapping.getValue().getBeanType().getPackageName().split("\\.");
			String module = parts.length > 3 ? parts[3] : "unknown";
			String handler = mapping.getValue().getBeanType().getSimpleName() + "#" + mapping.getValue().getMethod().getName();
			java.util.Set<String> methods = new TreeSet<>();
			info.getMethodsCondition().getMethods().forEach((m) -> methods.add(m.name()));
			if (methods.isEmpty()) {
				methods.add("ANY");
			}
			for (String path : info.getPathPatternsCondition().getPatternValues()) {
				if (!path.startsWith("/api/")) {
					continue;
				}
				for (String method : methods) {
					MatrixDocument.Endpoint endpoint = new MatrixDocument.Endpoint(method, path, module, handler);
					endpoints.put(endpoint.key(), endpoint);
				}
			}
		}
		return List.copyOf(endpoints.values());
	}

	/**
	 * {@code -Dmatrix.only=<text>[;<text>...]} runs only the cases whose name contains one of the texts (a quick loop while writing cases); the guard
	 * and the document need the whole matrix and are skipped then.
	 */
	private static boolean selected(String caseName) {
		String only = System.getProperty("matrix.only");
		return only == null || only.isBlank() || java.util.Arrays.stream(only.split(";")).anyMatch(caseName::contains);
	}

	private void assumeTheMatrixRan() {
		Assumptions.assumeTrue(System.getProperty("matrix.only") == null,
				"matrix.only is set: the guard and the document need the whole matrix");
		Assumptions.assumeTrue(!MatrixRecorder.entries().isEmpty(),
				"the guard needs the matrix cases of this run (run the whole AuthorizationMatrixTest class)");
	}

	/** POST /auth/logout-all is not a matrix case (it would revoke the shared personas' sessions); this is its authorization test. */
	@Test
	@Order(3)
	void logoutAllNeedsASignInAndEndsOnlyTheCallersSessions() throws Exception {
		Persona fresh = this.personas.newUser("matrix-logout-all");
		assertThat(status(request(HttpMethod.POST, "/api/v1/auth/logout-all"))).isEqualTo(401);
		assertThat(status(request(HttpMethod.GET, "/api/v1/me").with(fresh.bearer()))).isEqualTo(200);
		assertThat(status(request(HttpMethod.POST, "/api/v1/auth/logout-all").with(fresh.bearer()))).isEqualTo(204);
		// the caller's own token no longer works; nobody else is affected
		assertThat(status(request(HttpMethod.GET, "/api/v1/me").with(fresh.bearer()))).isEqualTo(401);
		assertThat(status(request(HttpMethod.GET, "/api/v1/me").with(this.personas.get(PLAIN_USER).bearer()))).isEqualTo(200);
	}

	private int status(MockHttpServletRequestBuilder builder) throws Exception {
		return this.mvc.perform(builder).andReturn().getResponse().getStatus();
	}

	/**
	 * A new endpoint without a matrix case fails the build: add a {@link Case} (preferred) or, for an endpoint that is public by
	 * design, a justified entry in {@link MatrixAllowList}; then regenerate docs/security/Authorization_Matrix.md.
	 */
	@Test
	@Order(10)
	void everyEndpointHasAMatrixCaseOrAJustifiedException() {
		assumeTheMatrixRan();
		java.util.Set<String> covered = new TreeSet<>();
		java.util.Set<String> unmapped = new TreeSet<>();
		List<MatrixDocument.Endpoint> endpoints = endpoints();
		java.util.Set<String> known = new TreeSet<>();
		endpoints.forEach((e) -> known.add(e.key()));
		for (MatrixRecorder.Entry entry : MatrixRecorder.entries()) {
			if (entry.patterns().isEmpty()) {
				unmapped.add(entry.suite() + ": " + entry.name());
			}
			for (String pattern : entry.patterns()) {
				covered.add(entry.method().name() + " " + pattern);
			}
		}
		List<String> uncovered = new ArrayList<>();
		for (MatrixDocument.Endpoint endpoint : endpoints) {
			if (!covered.contains(endpoint.key()) && !MatrixAllowList.ENTRIES.containsKey(endpoint.key())) {
				uncovered.add(endpoint.key() + "   (" + endpoint.module() + ": " + endpoint.handler() + ")");
			}
		}
		assertThat(uncovered)
			.as("endpoints without an AuthorizationMatrixTest case (add a case, or justify the exception in MatrixAllowList)")
			.isEmpty();
		assertThat(unmapped).as("matrix cases whose requests reached no controller (a wrong URL tests nothing)").isEmpty();
		List<String> staleAllowList = new ArrayList<>();
		MatrixAllowList.ENTRIES.forEach((key, reason) -> {
			if (!known.contains(key)) {
				staleAllowList.add(key + " no longer exists");
			}
			else if (covered.contains(key)) {
				staleAllowList.add(key + " has a matrix case now: remove it from the allow-list");
			}
			if (reason == null || reason.isBlank()) {
				staleAllowList.add(key + " has no justification");
			}
		});
		assertThat(staleAllowList).as("MatrixAllowList").isEmpty();
		List<String> undescribed = new ArrayList<>();
		for (Name name : Name.values()) {
			if (!MatrixPersonas.LEGEND.containsKey(name.name())) {
				undescribed.add(name.name());
			}
		}
		assertThat(undescribed).as("personas missing from MatrixPersonas.LEGEND").isEmpty();
	}

	/** The committed matrix document and grid are what the cases say today. */
	@Test
	@Order(11)
	void theCommittedMatrixDocumentIsCurrent() throws Exception {
		assumeTheMatrixRan();
		List<MatrixRecorder.Entry> entries = MatrixRecorder.entries();
		List<MatrixDocument.Endpoint> endpoints = endpoints();
		String markdown = MatrixDocument.markdown(entries, endpoints, MatrixAllowList.ENTRIES);
		String csv = MatrixDocument.csv(entries, endpoints);
		if (Boolean.getBoolean("matrix.write")) {
			Files.createDirectories(MATRIX_DOCUMENT.getParent());
			Files.writeString(MATRIX_DOCUMENT, markdown, StandardCharsets.UTF_8);
			Files.writeString(MATRIX_GRID, csv, StandardCharsets.UTF_8);
		}
		String stale = "the committed matrix is stale: run `" + MatrixDocument.REGENERATE + "` and commit docs/security";
		assertThat(Files.readString(MATRIX_DOCUMENT, StandardCharsets.UTF_8)).as(stale).isEqualTo(markdown);
		assertThat(Files.readString(MATRIX_GRID, StandardCharsets.UTF_8)).as(stale).isEqualTo(csv);
	}

	// ---- t2 timetable (M37a) ----------------------------------------------------------------------------------

	/** The timetable is part of SCHOOL_BASIC and up and ships off: school A gets that plan and the flag for the cases (removed after the run). */
	private void ensureTimetable(Fixture f) {
		boolean has = this.jdbc.queryForObject("select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class,
				f.schoolA());
		if (!has) {
			this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", f.schoolA());
			this.portfolioPlanAdded = true;
		}
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'timetable', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'timetable' and scope_type = 'SCHOOL' and school_id = ?)", f.schoolA(),
				f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	/** What one call needs: a bell schedule with two lesson periods, a draft (or published) version and one lesson of class 8A. */
	private record TtFixture(UUID schedule, UUID period1, UUID period2, UUID version, UUID entry) {
	}

	private TtFixture ttCurrent;

	private TtFixture tt(Fixture f, String status, boolean withLesson) {
		ensureTimetable(f);
		UUID schedule = Ids.newId();
		this.jdbc.update("insert into bell_schedules (id, school_id, name) values (?, ?, 'Matrix')", schedule, f.schoolA());
		UUID p1 = Ids.newId();
		UUID p2 = Ids.newId();
		this.jdbc.update("insert into bell_periods (id, bell_schedule_id, school_id, period_no, starts_at, ends_at) values (?, ?, ?, 1, '08:00', '08:45')", p1,
				schedule, f.schoolA());
		this.jdbc.update("insert into bell_periods (id, bell_schedule_id, school_id, period_no, starts_at, ends_at) values (?, ?, ?, 2, '08:50', '09:35')", p2,
				schedule, f.schoolA());
		this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?) on conflict do nothing", f.class8A(), f.subjectA(),
				f.schoolA());
		UUID version = Ids.newId();
		this.jdbc.update("""
				insert into timetable_versions (id, school_id, academic_year_id, bell_schedule_id, version_no, name)
				select ?, ?, ?, ?, coalesce(max(version_no), 0) + 1, 'Matrix' from timetable_versions where school_id = ? and academic_year_id = ?""", version,
				f.schoolA(), f.yearA(), schedule, f.schoolA(), f.yearA());
		UUID entry = null;
		if (withLesson) {
			entry = Ids.newId();
			this.jdbc.update("""
					insert into timetable_entries (id, timetable_version_id, school_id, class_id, subject_id, weekday, period_id)
					values (?, ?, ?, ?, ?, 1, ?)""", entry, version, f.schoolA(), f.class8A(), f.subjectA(), p1);
			this.jdbc.update("""
					insert into timetable_entry_teachers (entry_id, school_id, timetable_version_id, teacher_id, weekday, period_id, role)
					values (?, ?, ?, ?, 1, ?, 'LEAD')""", entry, f.schoolA(), version, userOf(TEACHER_LEAD_A), p1);
		}
		if (!"DRAFT".equals(status)) {
			// SUPERSEDED rather than PUBLISHED: only one version of a year may be PUBLISHED, the cases make many; it is read like one
			this.jdbc.update("""
					update timetable_versions set status = 'SUPERSEDED', effective_from = date '2020-01-01', effective_to = date '2099-12-31',
					       published_at = now() where id = ?""", version);
		}
		this.ttCurrent = new TtFixture(schedule, p1, p2, version, entry);
		return this.ttCurrent;
	}

	private static String nextMonday() {
		return java.time.LocalDate.now().plusDays(14).with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.MONDAY)).toString();
	}

	private UUID ttOverride(Fixture f) {
		TtFixture t = tt(f, "SUPERSEDED", true);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into timetable_overrides (id, school_id, entry_id, on_date, override_type, created_by)
				values (?, ?, ?, cast(? as date), 'CANCELLED', ?)""", id, f.schoolA(), t.entry(), nextMonday(), userOf(SCHOOL_ADMIN_A));
		return id;
	}

	List<Case> timetableCases() {
		List<Case> cases = new ArrayList<>();
		String base = "/timetable";
		// the setup is read by the members of the school and its administrators, written by the managers of the timetable
		Name[] readers = concat(SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		Name[] notManagers = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		Name[] guardians = { GUARDIAN_A1, GUARDIAN_OF_A2 };

		// --- bell schedules
		cases.add(school("GET bell schedules", HttpMethod.GET, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + base + "/bell-schedules";
		}, null, 200, readers));
		cases.add(school("POST bell schedule", HttpMethod.POST, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + base + "/bell-schedules";
		}, (f) -> Map.of("name", "Matrix", "periods", List.of(Map.of("periodNo", 1, "startsAt", "08:00", "endsAt", "08:45"))), 201, SCHOOL_A_MANAGERS,
				notManagers));
		cases.add(school("GET bell schedule", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + base + "/bell-schedules/" + tt(f, "DRAFT", false).schedule(), null,
				200, readers));
		cases.add(school("PATCH bell schedule", HttpMethod.PATCH, (f) -> SCHOOLS + f.schoolA() + base + "/bell-schedules/" + tt(f, "DRAFT", false).schedule(),
				(f) -> Map.of("name", "Renamed"), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST bell period", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + base + "/bell-schedules/" + tt(f, "DRAFT", false).schedule() + "/periods",
				(f) -> Map.of("periodNo", 3, "startsAt", "10:00", "endsAt", "10:45"), 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PATCH bell period", HttpMethod.PATCH, (f) -> {
			TtFixture t = tt(f, "DRAFT", false);
			return SCHOOLS + f.schoolA() + base + "/bell-schedules/" + t.schedule() + "/periods/" + t.period1();
		}, (f) -> Map.of("kind", "BREAK"), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("DELETE bell period", HttpMethod.DELETE, (f) -> {
			TtFixture t = tt(f, "DRAFT", false);
			return SCHOOLS + f.schoolA() + base + "/bell-schedules/" + t.schedule() + "/periods/" + t.period2();
		}, null, 204, SCHOOL_A_MANAGERS, notManagers));

		// --- rooms
		cases.add(school("GET timetable rooms", HttpMethod.GET, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + base + "/rooms";
		}, null, 200, readers));
		cases.add(school("POST timetable room", HttpMethod.POST, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + base + "/rooms";
		}, (f) -> Map.of("name", "Matrix room " + Ids.newId()), 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PATCH timetable room", HttpMethod.PATCH, (f) -> {
			ensureTimetable(f);
			UUID room = Ids.newId();
			this.jdbc.update("insert into rooms (id, school_id, name) values (?, ?, ?)", room, f.schoolA(), "Matrix room " + room);
			return SCHOOLS + f.schoolA() + base + "/rooms/" + room;
		}, (f) -> Map.of("capacity", 30), 200, SCHOOL_A_MANAGERS, notManagers));

		// --- requirements
		cases.add(school("GET period requirements", HttpMethod.GET, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + base + "/requirements";
		}, null, 200, readers));
		cases.add(school("PUT period requirement", HttpMethod.PUT, (f) -> {
			tt(f, "DRAFT", false);
			return SCHOOLS + f.schoolA() + base + "/requirements";
		}, (f) -> Map.of("classId", f.class8A(), "subjectId", f.subjectA(), "periodsPerWeek", 4), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("DELETE period requirement", HttpMethod.DELETE, (f) -> {
			ensureTimetable(f);
			UUID id = Ids.newId();
			this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?) on conflict do nothing", f.class8A(), f.subjectA(),
					f.schoolA());
			this.jdbc.update("delete from subject_period_requirements where class_id = ? and subject_id = ?", f.class8A(), f.subjectA());
			this.jdbc.update("insert into subject_period_requirements (id, school_id, class_id, subject_id, periods_per_week) values (?, ?, ?, ?, 3)", id,
					f.schoolA(), f.class8A(), f.subjectA());
			return SCHOOLS + f.schoolA() + base + "/requirements/" + id;
		}, null, 204, SCHOOL_A_MANAGERS, notManagers));

		// --- versions and lessons (the builder: managers only)
		String versions = "/versions";
		cases.add(school("GET timetable versions", HttpMethod.GET, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + base + versions;
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST timetable version", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + base + versions,
				(f) -> Map.of("name", "Matrix", "academicYearId", f.yearA(), "bellScheduleId", tt(f, "DRAFT", false).schedule()), 201, SCHOOL_A_MANAGERS,
				notManagers));
		cases.add(school("GET timetable version", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + base + versions + "/" + tt(f, "DRAFT", true).version(), null,
				200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PATCH timetable version", HttpMethod.PATCH, (f) -> SCHOOLS + f.schoolA() + base + versions + "/" + tt(f, "DRAFT", true).version(),
				(f) -> Map.of("name", "Renamed"), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("DELETE timetable version", HttpMethod.DELETE,
				(f) -> SCHOOLS + f.schoolA() + base + versions + "/" + tt(f, "DRAFT", true).version(), null, 204, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST copy timetable version", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + base + versions + "/" + tt(f, "SUPERSEDED", true).version() + "/copy", (f) -> Map.of("name", "Copy"), 201,
				SCHOOL_A_MANAGERS, notManagers));
		// an empty draft cannot be published: the managers are let in and refused for the lack of lessons (409), the others are not let in at all
		cases.add(school("POST publish timetable version (empty draft)", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + base + versions + "/" + tt(f, "DRAFT", false).version() + "/publish",
				(f) -> Map.of("effectiveFrom", nextMonday()), 409, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET timetable coverage", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + base + versions + "/" + tt(f, "DRAFT", true).version() + "/coverage", null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET timetable entries", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + base + versions + "/" + tt(f, "DRAFT", true).version() + "/entries", null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST timetable entry", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + base + versions + "/" + tt(f, "DRAFT", false).version() + "/entries",
				(f) -> Map.of("classId", f.class8A(), "subjectId", f.subjectA(), "weekday", 2, "periodId", this.ttCurrent.period1(), "teachers",
						List.of(Map.of("teacherId", userOf(TEACHER_LEAD_A)))),
				201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST check timetable entry", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + base + versions + "/" + tt(f, "DRAFT", true).version() + "/entries/check",
				(f) -> Map.of("classId", f.class8A(), "subjectId", f.subjectA(), "weekday", 1, "periodId", this.ttCurrent.period1()), 200, SCHOOL_A_MANAGERS,
				notManagers));
		cases.add(school("GET timetable entry", HttpMethod.GET, (f) -> {
			TtFixture t = tt(f, "DRAFT", true);
			return SCHOOLS + f.schoolA() + base + versions + "/" + t.version() + "/entries/" + t.entry();
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PUT timetable entry", HttpMethod.PUT, (f) -> {
			TtFixture t = tt(f, "DRAFT", true);
			return SCHOOLS + f.schoolA() + base + versions + "/" + t.version() + "/entries/" + t.entry();
		}, (f) -> Map.of("classId", f.class8A(), "subjectId", f.subjectA(), "weekday", 3, "periodId", this.ttCurrent.period2()), 200, SCHOOL_A_MANAGERS,
				notManagers));
		cases.add(school("DELETE timetable entry", HttpMethod.DELETE, (f) -> {
			TtFixture t = tt(f, "DRAFT", true);
			return SCHOOLS + f.schoolA() + base + versions + "/" + t.version() + "/entries/" + t.entry();
		}, null, 204, SCHOOL_A_MANAGERS, notManagers));

		// --- overrides (managers only)
		cases.add(school("POST timetable override", HttpMethod.POST, (f) -> {
			tt(f, "SUPERSEDED", true);
			return SCHOOLS + f.schoolA() + base + "/overrides";
		}, (f) -> Map.of("entryId", this.ttCurrent.entry(), "onDate", nextMonday(), "type", "CANCELLED"), 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET timetable overrides", HttpMethod.GET, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + base + "/overrides";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("DELETE timetable override", HttpMethod.DELETE, (f) -> SCHOOLS + f.schoolA() + base + "/overrides/" + ttOverride(f), null, 204,
				SCHOOL_A_MANAGERS, notManagers));

		// --- the published timetable: capabilities for menus, a class's week, my lessons, a teacher's and a room's
		cases.add(school("GET timetable capabilities", HttpMethod.GET, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + base + "/capabilities";
		}, null, 200, concat(readers, guardians)));
		Name[] class8AReaders = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 });
		cases.add(new Case("GET class timetable (class 8A)", HttpMethod.GET, (f) -> {
			tt(f, "SUPERSEDED", true);
			return SCHOOLS + f.schoolA() + "/classes/" + f.class8A() + "/timetable";
		}, null, allow(200, class8AReaders), 404));
		cases.add(school("GET my timetable", HttpMethod.GET, (f) -> {
			tt(f, "SUPERSEDED", true);
			return SCHOOLS + f.schoolA() + base + "/my";
		}, null, 200, readers));
		cases.add(new Case("GET my timetable of a child", HttpMethod.GET, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + base + "/my?studentId=" + userOf(STUDENT_A1);
		}, null, allow(200, GUARDIAN_A1), 404));
		cases.add(new Case("GET teacher timetable (the lead of 8A)", HttpMethod.GET, (f) -> {
			tt(f, "SUPERSEDED", true);
			return SCHOOLS + f.schoolA() + base + "/teachers/" + userOf(TEACHER_LEAD_A);
		}, null, merge(allow(200, concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A })),
				allow(403, CAMPUS_ADMIN_A, TEACHER_SUBJECT_A, TEACHER_OTHER_A, STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A)), 404));
		cases.add(school("GET room timetable", HttpMethod.GET, (f) -> {
			ensureTimetable(f);
			UUID room = Ids.newId();
			this.jdbc.update("insert into rooms (id, school_id, name) values (?, ?, ?)", room, f.schoolA(), "Matrix room " + room);
			return SCHOOLS + f.schoolA() + base + "/rooms/" + room + "/lessons";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.addAll(academicPlanCases(notManagers));
		return cases;
	}

	// ---- t2 academic plan (M37b) -------------------------------------------------------------------------------------

	/** A plan of school A in the given status (a published one has no events here), fresh per call; returns its id. */
	private UUID ttPlan(Fixture f, String status, boolean withItem) {
		ensureTimetable(f);
		UUID id = Ids.newId();
		boolean published = "PUBLISHED".equals(status);
		if (published) {
			// one PUBLISHED plan per school and year: the ones that earlier calls left published are archived (they keep their events)
			this.jdbc.update("update academic_plans set status = 'ARCHIVED' where school_id = ? and status = 'PUBLISHED'", f.schoolA());
		}
		this.jdbc.update("""
				insert into academic_plans (id, school_id, academic_year_id, name, status, created_by, published_by, published_at)
				values (?, ?, ?, 'Matrix plan', ?, ?, ?, case when ? then now() end)""", id, f.schoolA(), f.yearA(), status, userOf(SCHOOL_ADMIN_A),
				published ? userOf(SCHOOL_ADMIN_A) : null, published);
		if (withItem) {
			this.jdbc.update("""
					insert into academic_plan_items (plan_id, school_id, item_type, title, starts_on, ends_on)
					select ?, ?, 'ACTIVITY', 'Matrix item', starts_on, starts_on from academic_years where id = ?""", id, f.schoolA(), f.yearA());
		}
		return id;
	}

	private UUID ttPlanItem(Fixture f, UUID plan) {
		return this.jdbc.queryForObject("select id from academic_plan_items where plan_id = ? limit 1", UUID.class, plan);
	}

	private Map<String, Object> planItemBody(Fixture f) {
		String day = this.jdbc.queryForObject("select (starts_on + 1)::text from academic_years where id = ?", String.class, f.yearA());
		return Map.of("itemType", "ACTIVITY", "title", "Matrix item", "startsOn", day, "endsOn", day);
	}

	List<Case> academicPlanCases(Name[] notManagers) {
		List<Case> cases = new ArrayList<>();
		String plans = "/timetable/academic-plans";
		cases.add(school("GET academic plans", HttpMethod.GET, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + plans;
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST academic plan", HttpMethod.POST, (f) -> {
			ensureTimetable(f);
			return SCHOOLS + f.schoolA() + plans;
		}, (f) -> Map.of("name", "Matrix plan", "academicYearId", f.yearA()), 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET academic plan", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + plans + "/" + ttPlan(f, "DRAFT", true), null, 200,
				SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PATCH academic plan", HttpMethod.PATCH, (f) -> SCHOOLS + f.schoolA() + plans + "/" + ttPlan(f, "DRAFT", false),
				(f) -> Map.of("name", "Renamed"), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("DELETE academic plan", HttpMethod.DELETE, (f) -> SCHOOLS + f.schoolA() + plans + "/" + ttPlan(f, "DRAFT", true), null, 204,
				SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST academic plan item", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + plans + "/" + ttPlan(f, "DRAFT", false) + "/items",
				this::planItemBody, 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PUT academic plan item", HttpMethod.PUT, (f) -> {
			UUID plan = ttPlan(f, "DRAFT", true);
			return SCHOOLS + f.schoolA() + plans + "/" + plan + "/items/" + ttPlanItem(f, plan);
		}, this::planItemBody, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("DELETE academic plan item", HttpMethod.DELETE, (f) -> {
			UUID plan = ttPlan(f, "DRAFT", true);
			return SCHOOLS + f.schoolA() + plans + "/" + plan + "/items/" + ttPlanItem(f, plan);
		}, null, 204, SCHOOL_A_MANAGERS, notManagers));
		// publishing: one plan per school and year, so the plans that earlier calls published are archived first (they keep their events)
		cases.add(school("POST publish academic plan", HttpMethod.POST, (f) -> {
			UUID plan = ttPlan(f, "DRAFT", true);
			this.jdbc.update("update academic_plans set status = 'ARCHIVED' where school_id = ? and status = 'PUBLISHED'", f.schoolA());
			return SCHOOLS + f.schoolA() + plans + "/" + plan + "/publish";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST unpublish academic plan", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + plans + "/" + ttPlan(f, "PUBLISHED", true) + "/unpublish",
				null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST archive academic plan", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + plans + "/" + ttPlan(f, "DRAFT", true) + "/archive",
				null, 200, SCHOOL_A_MANAGERS, notManagers));
		return cases;
	}

	// ---- t1 curriculum: the objective picker and the platform catalogue (M16a) --------------------------------------

	private UUID curriculumVersionA;

	/**
	 * School A gets SCHOOL_BASIC (which entitles the curriculum), the feature switched on for it and one small ACTIVE version of an
	 * education system of its country (read from the school row). The plan and the override are removed after the run; the version
	 * stays (reference data, only offered to schools whose feature is on).
	 */
	private UUID ensureCurriculum(Fixture f) {
		boolean has = this.jdbc.queryForObject("select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class,
				f.schoolA());
		if (!has) {
			this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", f.schoolA());
			this.portfolioPlanAdded = true;
		}
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'curriculum', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'curriculum' and school_id = ?)", f.schoolA(), f.schoolA());
		this.caches.getCache("school-configuration").clear();
		if (this.curriculumVersionA == null) {
			UUID system = Ids.newId();
			this.jdbc.update("insert into education_systems (id, country_code, code, name) select ?, country_code, ?, 'Matrix system' from schools where id = ?",
					system, "MATRIX_" + System.nanoTime(), f.schoolA());
			UUID version = Ids.newId();
			this.jdbc.update("insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status) "
					+ "values (?, ?, 'Matrix curriculum', 'v1', current_date - 365, 'ACTIVE')", version, system);
			UUID level = Ids.newId();
			this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, 'L1', '{\"en\":\"Level 1\"}'::jsonb, 1)",
					level, version);
			UUID subject = Ids.newId();
			this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, 'S1', '{\"en\":\"Subject 1\"}'::jsonb)",
					subject, version);
			UUID topic = Ids.newId();
			this.jdbc.update("insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, title_i18n, sequence) "
					+ "values (?, ?, ?, ?, '{\"en\":\"Counting\"}'::jsonb, 1)", topic, version, subject, level);
			this.jdbc.update("insert into learning_objectives (curriculum_version_id, curriculum_topic_id, code, description_i18n, sequence) "
					+ "values (?, ?, 'O1', '{\"en\":\"Count to ten\"}'::jsonb, 1)", version, topic);
			this.curriculumVersionA = version;
		}
		return this.curriculumVersionA;
	}

	private String curriculumUrl(Fixture f, String suffix) {
		return SCHOOLS + f.schoolA() + "/curriculum" + suffix;
	}

	private UUID curriculumTopicA(UUID version) {
		return this.jdbc.queryForObject("select id from curriculum_topics where curriculum_version_id = ?", UUID.class, version);
	}

	List<Case> curriculumCases() {
		List<Case> cases = new ArrayList<>();
		// who may browse: school staff (the three teachers) and the holders of school.curriculum.manage over school A (platform,
		// country, organization and school administrators); a member who is not staff (students, the campus administrator, who only
		// sees the school) gets 403; everybody who cannot see the school gets 404
		Name[] browsers = { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A, TEACHER_LEAD_A, TEACHER_SUBJECT_A, TEACHER_OTHER_A };
		Name[] seeButCannotBrowse = { CAMPUS_ADMIN_A, STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A };
		Map<Name, Integer> browse = merge(allow(200, browsers), allow(403, seeButCannotBrowse));
		cases.add(new Case("GET curriculum capabilities", HttpMethod.GET, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/capabilities");
		}, null, allow(200, concat(browsers, seeButCannotBrowse)), 404));
		cases.add(new Case("GET curriculum versions of a school", HttpMethod.GET, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/versions");
		}, null, browse, 404));
		cases.add(new Case("GET curriculum levels", HttpMethod.GET, (f) -> curriculumUrl(f, "/versions/" + ensureCurriculum(f) + "/levels"), null,
				browse, 404));
		cases.add(new Case("GET curriculum subjects", HttpMethod.GET, (f) -> curriculumUrl(f, "/versions/" + ensureCurriculum(f) + "/subjects"),
				null, browse, 404));
		cases.add(new Case("GET curriculum topics", HttpMethod.GET, (f) -> curriculumUrl(f, "/versions/" + ensureCurriculum(f) + "/topics"), null,
				browse, 404));
		cases.add(new Case("GET curriculum objectives of a topic", HttpMethod.GET, (f) -> {
			UUID version = ensureCurriculum(f);
			return curriculumUrl(f, "/versions/" + version + "/objectives?topicId=" + curriculumTopicA(version));
		}, null, browse, 404));
		cases.add(new Case("GET curriculum objective search", HttpMethod.GET, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/objectives/search?q=count");
		}, null, browse, 404));
		// the catalogue as the platform sees it, with drafts and licences: platform administrators only
		cases.add(new Case("GET platform curriculum versions", HttpMethod.GET, (f) -> PLATFORM + "/curriculum/versions", null,
				allow(200, PLATFORM_ADMIN)));
		return cases;
	}

	// ---- t1 curriculum: the platform editor, adoption, mapping and mastery (M16b) ---------------------------------------

	/** A CSV file as a request body (the import takes text/csv, not JSON). */
	record CsvBody(String text) {
	}

	private record MxDraft(UUID version, UUID level, UUID subject, UUID topic, UUID objective) {
	}

	private static final String CURRICULUM = PLATFORM + "/curriculum";

	private UUID mxSystem(String country) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, ?, ?, 'Matrix system')", id, country,
				"MX_" + System.nanoTime() + "_" + id.toString().substring(0, 4).toUpperCase());
		return id;
	}

	/** A DRAFT (or the given status) version of a fresh international system with one level, subject, topic and objective. */
	private MxDraft mxVersion(String status, String country) {
		UUID system = mxSystem(country);
		UUID version = Ids.newId();
		this.jdbc.update("insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status) "
				+ "values (?, ?, 'Matrix editor', 'v1', current_date - 365, ?)", version, system, status);
		UUID level = Ids.newId();
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, 'L1', '{\"en\":\"Level 1\"}'::jsonb, 1)", level, version);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, 'S1', '{\"en\":\"Subject 1\"}'::jsonb)", subject, version);
		UUID topic = Ids.newId();
		this.jdbc.update("insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, title_i18n, sequence) "
				+ "values (?, ?, ?, ?, '{\"en\":\"Counting\"}'::jsonb, 1)", topic, version, subject, level);
		UUID objective = Ids.newId();
		this.jdbc.update("insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, sequence) "
				+ "values (?, ?, ?, 'O1', '{\"en\":\"Count to ten\"}'::jsonb, 1)", objective, version, topic);
		return new MxDraft(version, level, subject, topic, objective);
	}

	/** A version of the country of school A, ACTIVE and in force, that school A may adopt. */
	private UUID mxAdoptable(Fixture f) {
		String country = this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, f.schoolA());
		return mxVersion("ACTIVE", country).version();
	}

	private UUID mxAdoption(Fixture f, boolean open) {
		UUID adoption = Ids.newId();
		this.jdbc.update("insert into school_curriculum_adoptions (id, school_id, curriculum_version_id, adopted_from, adopted_to) values (?, ?, ?, current_date - 30, ?)",
				adoption, f.schoolA(), mxAdoptable(f), open ? null : java.sql.Date.valueOf(java.time.LocalDate.now().minusDays(5)));
		return adoption;
	}

	/** School A's maths is mapped to the subject of the shared matrix version and the 8A class teaches it: mastery can be written. */
	private UUID mxMastery(Fixture f) {
		UUID version = ensureCurriculum(f);
		UUID subject = this.jdbc.queryForObject("select id from curriculum_subjects where curriculum_version_id = ?", UUID.class, version);
		this.jdbc.update("update subjects set curriculum_subject_id = ? where id = ?", subject, f.subjectA());
		this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?) on conflict do nothing", f.class8A(), f.subjectA(), f.schoolA());
		return this.jdbc.queryForObject("select id from learning_objectives where curriculum_version_id = ?", UUID.class, version);
	}

	List<Case> curriculumEditorCases() {
		List<Case> cases = new ArrayList<>();
		Name[] platformOnly = { PLATFORM_ADMIN };
		// --- the platform editor: platform.curriculum.manage (platform administrators only; a country, organization or school
		// administrator and everybody else gets 403)
		cases.add(new Case("GET platform curriculum systems", HttpMethod.GET, (f) -> CURRICULUM + "/systems", null, allow(200, platformOnly)));
		cases.add(new Case("POST platform curriculum system", HttpMethod.POST, (f) -> CURRICULUM + "/systems",
				(f) -> Map.of("code", "MXSYS_" + System.nanoTime(), "name", "Matrix system"), allow(201, platformOnly)));
		cases.add(new Case("PATCH platform curriculum system", HttpMethod.PATCH, (f) -> CURRICULUM + "/systems/" + mxSystem(null),
				(f) -> Map.of("name", "Matrix renamed"), allow(200, platformOnly)));
		cases.add(new Case("GET platform curriculum version", HttpMethod.GET, (f) -> CURRICULUM + "/versions/" + ensureCurriculum(f), null,
				allow(200, platformOnly)));
		cases.add(new Case("POST platform curriculum version", HttpMethod.POST, (f) -> CURRICULUM + "/versions",
				(f) -> Map.of("educationSystemId", mxSystem(null), "name", "Matrix draft", "versionLabel", "m1", "effectiveFrom", "2026-01-01"),
				allow(201, platformOnly)));
		cases.add(new Case("POST platform curriculum version clone", HttpMethod.POST,
				(f) -> CURRICULUM + "/versions/" + mxVersion("DRAFT", null).version() + "/clone",
				(f) -> Map.of("versionLabel", "clone-" + System.nanoTime(), "effectiveFrom", "2027-01-01"), allow(201, platformOnly)));
		cases.add(new Case("PATCH platform curriculum version", HttpMethod.PATCH, (f) -> CURRICULUM + "/versions/" + mxVersion("DRAFT", null).version(),
				(f) -> Map.of("name", "Matrix renamed"), allow(200, platformOnly)));
		cases.add(new Case("POST platform curriculum version activate", HttpMethod.POST,
				(f) -> CURRICULUM + "/versions/" + mxVersion("DRAFT", null).version() + "/activate", (f) -> Map.of(), allow(200, platformOnly)));
		cases.add(new Case("POST platform curriculum version retire", HttpMethod.POST,
				(f) -> CURRICULUM + "/versions/" + mxVersion("ACTIVE", null).version() + "/retire", (f) -> Map.of(), allow(200, platformOnly)));
		cases.add(new Case("DELETE platform curriculum version", HttpMethod.DELETE, (f) -> CURRICULUM + "/versions/" + mxVersion("DRAFT", null).version(),
				null, allow(204, platformOnly)));
		cases.add(new Case("GET platform curriculum levels", HttpMethod.GET, (f) -> CURRICULUM + "/versions/" + ensureCurriculum(f) + "/levels", null,
				allow(200, platformOnly)));
		cases.add(new Case("GET platform curriculum subjects", HttpMethod.GET, (f) -> CURRICULUM + "/versions/" + ensureCurriculum(f) + "/subjects", null,
				allow(200, platformOnly)));
		cases.add(new Case("GET platform curriculum topics", HttpMethod.GET, (f) -> CURRICULUM + "/versions/" + ensureCurriculum(f) + "/topics", null,
				allow(200, platformOnly)));
		cases.add(new Case("GET platform curriculum objectives", HttpMethod.GET, (f) -> {
			UUID version = ensureCurriculum(f);
			return CURRICULUM + "/versions/" + version + "/objectives?topicId=" + curriculumTopicA(version);
		}, null, allow(200, platformOnly)));
		// the content of a draft
		cases.add(new Case("POST platform curriculum level", HttpMethod.POST, (f) -> CURRICULUM + "/versions/" + mxVersion("DRAFT", null).version() + "/levels",
				(f) -> Map.of("code", "L2", "name", Map.of("en", "Level 2"), "sequence", 2), allow(201, platformOnly)));
		cases.add(new Case("PATCH platform curriculum level", HttpMethod.PATCH, (f) -> CURRICULUM + "/levels/" + mxVersion("DRAFT", null).level(),
				(f) -> Map.of("sequence", 3), allow(204, platformOnly)));
		cases.add(new Case("DELETE platform curriculum level", HttpMethod.DELETE, (f) -> {
			MxDraft d = mxVersion("DRAFT", null);
			UUID spare = Ids.newId();
			this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, 'L9', '{\"en\":\"Spare\"}'::jsonb, 9)", spare, d.version());
			return CURRICULUM + "/levels/" + spare;
		}, null, allow(204, platformOnly)));
		cases.add(new Case("POST platform curriculum subject", HttpMethod.POST, (f) -> CURRICULUM + "/versions/" + mxVersion("DRAFT", null).version() + "/subjects",
				(f) -> Map.of("code", "S2", "name", Map.of("en", "Subject 2")), allow(201, platformOnly)));
		cases.add(new Case("PATCH platform curriculum subject", HttpMethod.PATCH, (f) -> CURRICULUM + "/subjects/" + mxVersion("DRAFT", null).subject(),
				(f) -> Map.of("name", Map.of("en", "Renamed")), allow(204, platformOnly)));
		cases.add(new Case("DELETE platform curriculum subject", HttpMethod.DELETE, (f) -> {
			MxDraft d = mxVersion("DRAFT", null);
			UUID spare = Ids.newId();
			this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, 'S9', '{\"en\":\"Spare\"}'::jsonb)", spare, d.version());
			return CURRICULUM + "/subjects/" + spare;
		}, null, allow(204, platformOnly)));
		cases.add(new Case("POST platform curriculum topic", HttpMethod.POST, (f) -> {
			MxDraft d = mxVersion("DRAFT", null);
			this.mxTopicDraft.set(d);
			return CURRICULUM + "/versions/" + d.version() + "/topics";
		}, (f) -> {
			MxDraft d = this.mxTopicDraft.get();
			return Map.of("subjectId", d.subject(), "levelId", d.level(), "title", Map.of("en", "Matrix topic"), "sequence", 5);
		}, allow(201, platformOnly)));
		cases.add(new Case("PATCH platform curriculum topic", HttpMethod.PATCH, (f) -> CURRICULUM + "/topics/" + mxVersion("DRAFT", null).topic(),
				(f) -> Map.of("sequence", 4), allow(204, platformOnly)));
		cases.add(new Case("DELETE platform curriculum topic", HttpMethod.DELETE, (f) -> {
			MxDraft d = mxVersion("DRAFT", null);
			this.jdbc.update("delete from learning_objectives where id = ?", d.objective());
			return CURRICULUM + "/topics/" + d.topic();
		}, null, allow(204, platformOnly)));
		cases.add(new Case("POST platform curriculum objective", HttpMethod.POST, (f) -> {
			MxDraft d = mxVersion("DRAFT", null);
			this.mxTopicDraft.set(d);
			return CURRICULUM + "/versions/" + d.version() + "/objectives";
		}, (f) -> Map.of("topicId", this.mxTopicDraft.get().topic(), "description", Map.of("en", "Matrix objective"), "sequence", 5),
				allow(201, platformOnly)));
		cases.add(new Case("PATCH platform curriculum objective", HttpMethod.PATCH, (f) -> CURRICULUM + "/objectives/" + mxVersion("DRAFT", null).objective(),
				(f) -> Map.of("sequence", 4), allow(204, platformOnly)));
		cases.add(new Case("DELETE platform curriculum objective", HttpMethod.DELETE, (f) -> CURRICULUM + "/objectives/" + mxVersion("DRAFT", null).objective(),
				null, allow(204, platformOnly)));
		cases.add(new Case("POST platform curriculum import (dry run)", HttpMethod.POST,
				(f) -> CURRICULUM + "/versions/" + mxVersion("DRAFT", null).version() + "/import?dryRun=true",
				(f) -> new CsvBody("type,code,label_en\nLEVEL,IMP1,Imported level\n"), allow(200, platformOnly)));
		cases.add(new Case("GET platform curriculum import runs", HttpMethod.GET, (f) -> CURRICULUM + "/versions/" + ensureCurriculum(f) + "/imports", null,
				allow(200, platformOnly)));

		// --- a school's adoption and mapping: school.curriculum.manage over school A (404 for somebody who cannot see the school,
		// 403 for a member without the permission, 403 while the feature is off)
		Name[] browsers = { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A, TEACHER_LEAD_A, TEACHER_SUBJECT_A, TEACHER_OTHER_A };
		Name[] seeButCannotBrowse = { CAMPUS_ADMIN_A, STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A };
		Map<Name, Integer> browse = merge(allow(200, browsers), allow(403, seeButCannotBrowse));
		Name[] managers = MANAGERS_OF_SCHOOL_A;
		Name[] seeButCannotManage = { CAMPUS_ADMIN_A, TEACHER_LEAD_A, TEACHER_SUBJECT_A, TEACHER_OTHER_A, STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A };
		cases.add(new Case("GET curriculum adoptions", HttpMethod.GET, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/adoptions");
		}, null, browse, 404));
		cases.add(new Case("POST curriculum adoption", HttpMethod.POST, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/adoptions");
		}, (f) -> Map.of("versionId", mxAdoptable(f)), merge(allow(201, managers), allow(403, seeButCannotManage)), 404));
		cases.add(new Case("POST end a curriculum adoption", HttpMethod.POST, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/adoptions/" + mxAdoption(f, true) + "/end");
		}, (f) -> Map.of(), merge(allow(200, managers), allow(403, seeButCannotManage)), 404));
		cases.add(new Case("GET curriculum education systems of a school", HttpMethod.GET, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/education-systems");
		}, null, browse, 404));
		cases.add(new Case("PUT curriculum education system of a school", HttpMethod.PUT, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/education-system");
		}, (f) -> Map.of(), merge(allow(200, managers), allow(403, seeButCannotManage)), 404));
		cases.add(new Case("GET curriculum mappings", HttpMethod.GET, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/mappings");
		}, null, browse, 404));
		cases.add(new Case("PUT curriculum grade level mapping", HttpMethod.PUT, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/mappings/grade-levels/" + f.gradeA());
		}, (f) -> Map.of(), merge(allow(204, managers), allow(403, seeButCannotManage)), 404));
		cases.add(new Case("PUT curriculum subject mapping", HttpMethod.PUT, (f) -> {
			ensureCurriculum(f);
			return curriculumUrl(f, "/mappings/subjects/" + f.subjectA());
		}, (f) -> Map.of(), merge(allow(204, managers), allow(403, seeButCannotManage)), 404));

		// --- mastery: only a teacher of the student for that subject writes (403 for every other member, administrators
		// included; 404 for somebody who cannot see the school); only the student, their teachers and their ACTIVE guardians read
		Name[] teachersOfA1 = { TEACHER_LEAD_A, TEACHER_SUBJECT_A };
		Name[] members = { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A, CAMPUS_ADMIN_A, TEACHER_OTHER_A, STUDENT_A1, STUDENT_A2,
				STUDENT_FORMER_A };
		cases.add(new Case("POST curriculum mastery", HttpMethod.POST, (f) -> {
			mxMastery(f);
			return curriculumUrl(f, "/mastery");
		}, (f) -> Map.of("studentId", this.personas.get(STUDENT_A1).userId(), "objectiveId", mxMastery(f), "level", "DEVELOPING"),
				merge(allow(201, teachersOfA1), allow(403, members)), 404));
		Name[] readers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 };
		cases.add(new Case("GET student curriculum mastery", HttpMethod.GET, (f) -> {
			mxMastery(f);
			return curriculumUrl(f, "/students/" + this.personas.get(STUDENT_A1).userId() + "/mastery");
		}, null, allow(200, readers), 404));
		// the on/off switch for a guardian (M16 follow-up): the child's ACTIVE, unrestricted, view_academics guardians only; 404 for
		// everybody else (the student, teachers, administrators, other guardians, other schools)
		cases.add(new Case("GET student curriculum progress availability", HttpMethod.GET,
				(f) -> curriculumUrl(f, "/students/" + this.personas.get(STUDENT_A1).userId() + "/progress-availability"), null,
				allow(200, new Name[] { GUARDIAN_A1 }), 404));
		cases.add(new Case("GET student curriculum evidence", HttpMethod.GET, (f) -> {
			mxMastery(f);
			return curriculumUrl(f, "/students/" + this.personas.get(STUDENT_A1).userId() + "/evidence");
		}, null, allow(200, readers), 404));
		return cases;
	}

	private final java.util.concurrent.atomic.AtomicReference<MxDraft> mxTopicDraft = new java.util.concurrent.atomic.AtomicReference<>();

	// ---- t6 governance: retention policies, legal holds, data-subject requests (M21a) ------------------------------------

	private static final String GOVERNANCE = PLATFORM + "/data-governance";

	/** Data-subject requests switched on (the setting is removed after the matrix) and the personas' own requests cleared. */
	private String governanceOn(String url) {
		this.jdbc.update("insert into settings (key, scope_type, value) values ('governance.requests.enabled', 'PLATFORM', 'true') "
				+ "on conflict do nothing");
		for (Name name : Name.values()) {
			this.jdbc.update("delete from data_subject_requests where requested_by = ?", userOf(name));
		}
		return url;
	}

	/** A fresh ERASURE request about a fresh person, waiting for the approval of {@code school} (null: the platform's). */
	private UUID governanceRequest(UUID school) {
		UUID subject = this.personas.createUser("matrix-dsr-subject", "ACTIVE");
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into data_subject_requests (id, subject_user_id, requested_by, acting_as, request_type, status, verification_method,
				                                   verified_at)
				values (?, ?, ?, 'SELF', 'ERASURE', 'AWAITING_APPROVAL', 'RECENT_SIGN_IN', now())""", id, subject, subject);
		this.jdbc.update("insert into data_subject_request_approvals (request_id, school_id) values (?, ?)", id, school);
		return id;
	}

	/** A fresh active hold on school A, placed by the school (or by the platform). */
	private UUID governanceHold(Fixture f, boolean bySchool) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into legal_holds (id, target_type, target_id, school_id, reason_code, placed_by, placed_at)
				values (?, 'SCHOOL', ?, ?, 'OTHER', ?, now())""", id, f.schoolA(), bySchool ? f.schoolA() : null, userOf(SCHOOL_ADMIN_A));
		return id;
	}

	private static final Name[] MANAGED_STUDENTS = { STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A, STUDENT_B1 };

	List<Case> governanceCases() {
		List<Case> cases = new ArrayList<>();
		String schoolBase = SCHOOLS + "%s/data-governance";
		// platform: platform.data_governance.manage (platform administrators)
		cases.add(new Case("GET retention policies", HttpMethod.GET, (f) -> GOVERNANCE + "/retention-policies", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("PUT a school's retention policy", HttpMethod.PUT, (f) -> GOVERNANCE + "/retention-policies",
				(f) -> Map.of("scopeType", "SCHOOL", "schoolId", f.schoolA(), "category", "NOTIFICATIONS", "retentionDays", 3650, "action",
						"DELETE"),
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("DELETE a country retention policy", HttpMethod.DELETE, (f) -> {
			this.jdbc.update("delete from retention_policies where scope_type = 'COUNTRY' and country_code = 'KE' and data_category = 'NOTIFICATIONS'");
			UUID id = this.jdbc.queryForObject("""
					insert into retention_policies (scope_type, country_code, data_category, retention_days, action)
					values ('COUNTRY', 'KE', 'NOTIFICATIONS', 3650, 'DELETE') returning id""", UUID.class);
			return GOVERNANCE + "/retention-policies/" + id;
		}, null, allow(204, PLATFORM_ADMIN)));
		cases.add(new Case("GET platform legal holds", HttpMethod.GET, (f) -> GOVERNANCE + "/legal-holds?active=true", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST platform legal hold", HttpMethod.POST, (f) -> GOVERNANCE + "/legal-holds",
				(f) -> Map.of("targetType", "USER", "targetId", this.personas.createUser("matrix-held", "ACTIVE"), "reasonCode", "LITIGATION"),
				allow(201, PLATFORM_ADMIN)));
		cases.add(new Case("POST release a legal hold (platform)", HttpMethod.POST,
				(f) -> GOVERNANCE + "/legal-holds/" + governanceHold(f, false) + "/release", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET platform data requests", HttpMethod.GET, (f) -> GOVERNANCE + "/requests", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET a platform data request", HttpMethod.GET, (f) -> GOVERNANCE + "/requests/" + governanceRequest(null),
				null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST platform decision on a data request", HttpMethod.POST,
				(f) -> GOVERNANCE + "/requests/" + governanceRequest(null) + "/decision", (f) -> Map.of("decision", "APPROVE"),
				allow(200, PLATFORM_ADMIN)));
		// school: school.data_governance.manage; members without it 403, everybody else (another school's admin too) 404
		cases.add(school("GET school retention policies", HttpMethod.GET, (f) -> schoolBase.formatted(f.schoolA()) + "/retention-policies",
				null, 200, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET school legal holds", HttpMethod.GET, (f) -> schoolBase.formatted(f.schoolA()) + "/legal-holds", null, 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST school legal hold", HttpMethod.POST, (f) -> schoolBase.formatted(f.schoolA()) + "/legal-holds",
				(f) -> Map.of("targetType", "SCHOOL", "targetId", f.schoolA(), "reasonCode", "INVESTIGATION"), 201, SCHOOL_A_MANAGERS,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST release a school legal hold", HttpMethod.POST,
				(f) -> schoolBase.formatted(f.schoolA()) + "/legal-holds/" + governanceHold(f, true) + "/release", null, 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET school data requests", HttpMethod.GET, (f) -> schoolBase.formatted(f.schoolA()) + "/requests?pending=true",
				null, 200, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST school decision on a data request", HttpMethod.POST,
				(f) -> schoolBase.formatted(f.schoolA()) + "/requests/" + governanceRequest(f.schoolA()) + "/decision",
				(f) -> Map.of("decision", "APPROVE"), 200, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		// the person's own requests: any signed-in person; a school-managed child account cannot file one itself
		Name[] adults = java.util.Arrays.stream(EVERY_ACTIVE_PERSONA)
			.filter((n) -> !java.util.Arrays.asList(MANAGED_STUDENTS).contains(n))
			.toArray(Name[]::new);
		cases.add(new Case("POST my data request (export of my own data)", HttpMethod.POST, (f) -> governanceOn("/api/v1/me/data-requests"),
				(f) -> Map.of("type", "EXPORT"), merge(allow(201, adults), allow(403, MANAGED_STUDENTS))));
		cases.add(new Case("GET my data requests", HttpMethod.GET, (f) -> "/api/v1/me/data-requests", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET a (somebody else's) data request", HttpMethod.GET,
				(f) -> "/api/v1/me/data-requests/" + governanceRequest(null), null, allow(404, EVERY_ACTIVE_PERSONA), 404));
		cases.add(new Case("POST cancel a (somebody else's) data request", HttpMethod.POST,
				(f) -> "/api/v1/me/data-requests/" + governanceRequest(null) + "/cancel", null, allow(404, EVERY_ACTIVE_PERSONA), 404));
		cases.add(new Case("GET the export of a (somebody else's) data request", HttpMethod.GET,
				(f) -> governanceOn("/api/v1/me/data-requests/" + governanceRequest(null) + "/export"), null,
				allow(404, EVERY_ACTIVE_PERSONA), 404));
		return cases;
	}

	// ---- t5 library: resources, access rules, categories, collections and the public list (M19) -------------------------------

	private String libraryUrl(Fixture f, String suffix) {
		return SCHOOLS + f.schoolA() + "/library" + suffix;
	}

	/** School A gets SCHOOL_BASIC (which entitles the library) and the feature switched on (removed with the other overrides). */
	private void ensureLibrary(Fixture f) {
		boolean has = this.jdbc.queryForObject("select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class,
				f.schoolA());
		if (!has) {
			this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", f.schoolA());
			this.portfolioPlanAdded = true;
		}
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'library', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'library' and scope_type = 'SCHOOL' and school_id = ?)",
				f.schoolA(), f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	/** A fresh link resource of school A made by the school administrator, shared with the whole school (roles all) when published. */
	private UUID libraryResource(Fixture f, String status) {
		ensureLibrary(f);
		UUID id = Ids.newId();
		UUID admin = userOf(SCHOOL_ADMIN_A);
		this.jdbc.update("""
				insert into library_resources (id, school_id, owner_type, title, resource_type, external_url, license_type, rights_confirmed_by,
				       rights_confirmed_at, status, published_at, taken_down_by, taken_down_at, takedown_reason, created_by)
				values (?, ?, 'SCHOOL', ?, 'LINK', 'https://example.org/matrix', 'OWNED', ?, now(), ?, case when ? = 'DRAFT' then null else now() end,
				        case when ? = 'TAKEN_DOWN' then ? end, case when ? = 'TAKEN_DOWN' then now() end,
				        case when ? = 'TAKEN_DOWN' then 'Matrix' end, ?)""", id, f.schoolA(), "Matrix resource " + id, admin, status, status, status,
				admin, status, status, admin);
		this.jdbc.update("insert into resource_access_rules (resource_id, school_id, rule_type) values (?, ?, 'SCHOOL')", id, f.schoolA());
		return id;
	}

	private UUID libraryCollection(Fixture f) {
		ensureLibrary(f);
		UUID id = Ids.newId();
		this.jdbc.update("insert into resource_collections (id, school_id, owner_id, title, visibility) values (?, ?, ?, 'Matrix collection', 'SCHOOL')", id,
				f.schoolA(), userOf(SCHOOL_ADMIN_A));
		return id;
	}

	List<Case> libraryCases() {
		List<Case> cases = new ArrayList<>();
		Name[] managers = SCHOOL_A_MANAGERS;
		// who can ask for the school's library at all: the administrators who see the school, its staff and students, and the
		// guardians of its children with an ACTIVE, unrestricted link; everybody else gets 404, whatever the flag says
		Name[] teachers = SCHOOL_A_TEACHERS;
		Name[] students = SCHOOL_A_STUDENTS;
		Name[] guardians = { GUARDIAN_A1, GUARDIAN_OF_A2 };
		Name[] members = concat(managers, new Name[] { CAMPUS_ADMIN_A }, teachers, students, guardians);
		// contribute: staff and library managers; the other members 403
		Name[] contributors = concat(managers, teachers);
		Map<Name, Integer> contribute = merge(allow(201, contributors), allow(403, concat(new Name[] { CAMPUS_ADMIN_A }, students, guardians)));
		// read one resource shared with the whole school: the managers, staff, students and guardians (the campus administrator is a
		// member who cannot read it: the resource is not found)
		Name[] readers = concat(managers, teachers, students, guardians);
		// change or manage a resource they can read: managers; the other readers 403
		Name[] notManagers = concat(teachers, students, guardians);
		// manager-only actions: the permission; staff, students and the campus administrator see the school (403), guardians do not (404)
		Map<Name, Integer> managerOnly = merge(allow(200, managers), allow(403, concat(new Name[] { CAMPUS_ADMIN_A }, teachers, students)));

		cases.add(new Case("GET library capabilities", HttpMethod.GET, (f) -> {
			ensureLibrary(f);
			return libraryUrl(f, "/capabilities");
		}, null, allow(200, members), 404));
		cases.add(new Case("GET library resources", HttpMethod.GET, (f) -> {
			ensureLibrary(f);
			return libraryUrl(f, "/resources");
		}, null, allow(200, members), 404));
		cases.add(new Case("POST library resource", HttpMethod.POST, (f) -> {
			ensureLibrary(f);
			return libraryUrl(f, "/resources");
		}, (f) -> Map.of("title", "Matrix link", "resourceType", "LINK", "externalUrl", "https://example.org/a"), contribute, 404));
		cases.add(new Case("GET library resource", HttpMethod.GET, (f) -> libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED")), null,
				allow(200, readers), 404));
		cases.add(new Case("PATCH library resource", HttpMethod.PATCH, (f) -> libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED")),
				(f) -> Map.of("title", "Renamed"), merge(allow(200, managers), allow(403, notManagers)), 404));
		cases.add(new Case("DELETE library resource", HttpMethod.DELETE, (f) -> libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED")), null,
				merge(allow(204, managers), allow(403, notManagers)), 404));
		cases.add(new Case("POST publish library resource", HttpMethod.POST, (f) -> libraryUrl(f, "/resources/" + libraryResource(f, "DRAFT") + "/publish"),
				null, allow(200, managers), 404));
		cases.add(new Case("POST unpublish library resource", HttpMethod.POST,
				(f) -> libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED") + "/unpublish"), null,
				merge(allow(200, managers), allow(403, notManagers)), 404));
		cases.add(new Case("POST archive library resource", HttpMethod.POST,
				(f) -> libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED") + "/archive"), null,
				merge(allow(200, managers), allow(403, notManagers)), 404));
		cases.add(new Case("POST take down library resource", HttpMethod.POST,
				(f) -> libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED") + "/takedown"), (f) -> Map.of("reason", "Matrix"), managerOnly, 404));
		cases.add(new Case("POST reinstate library resource", HttpMethod.POST,
				(f) -> libraryUrl(f, "/resources/" + libraryResource(f, "TAKEN_DOWN") + "/reinstate"), null, managerOnly, 404));
		cases.add(new Case("GET library resource access rules", HttpMethod.GET,
				(f) -> libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED") + "/access"), null,
				merge(allow(200, managers), allow(403, notManagers)), 404));
		cases.add(new Case("PUT library resource access rules", HttpMethod.PUT,
				(f) -> libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED") + "/access"), (f) -> Map.of("rules", List.of(Map.of("type", "SCHOOL"))),
				merge(allow(200, managers), allow(403, notManagers)), 404));
		cases.add(new Case("GET library resource objectives", HttpMethod.GET,
				(f) -> libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED") + "/objectives"), null, allow(200, readers), 404));
		cases.add(new Case("PUT library resource objectives", HttpMethod.PUT, (f) -> {
			ensureCurriculum(f);
			return libraryUrl(f, "/resources/" + libraryResource(f, "PUBLISHED") + "/objectives");
		}, (f) -> Map.of("objectiveIds", List.of()), merge(allow(200, managers), allow(403, notManagers)), 404));

		cases.add(new Case("GET library categories", HttpMethod.GET, (f) -> {
			ensureLibrary(f);
			return libraryUrl(f, "/categories");
		}, null, allow(200, members), 404));
		cases.add(new Case("POST library category", HttpMethod.POST, (f) -> {
			ensureLibrary(f);
			return libraryUrl(f, "/categories");
		}, (f) -> Map.of("name", Map.of("en", "Matrix")), merge(allow(201, managers), allow(403, concat(new Name[] { CAMPUS_ADMIN_A }, teachers, students))), 404));
		cases.add(new Case("PATCH library category", HttpMethod.PATCH, (f) -> libraryUrl(f, "/categories/" + libraryCategory(f)),
				(f) -> Map.of("sortOrder", 3), managerOnly, 404));
		cases.add(new Case("DELETE library category", HttpMethod.DELETE, (f) -> libraryUrl(f, "/categories/" + libraryCategory(f)), null,
				merge(allow(204, managers), allow(403, concat(new Name[] { CAMPUS_ADMIN_A }, teachers, students))), 404));

		cases.add(new Case("GET library collections", HttpMethod.GET, (f) -> {
			ensureLibrary(f);
			return libraryUrl(f, "/collections");
		}, null, allow(200, members), 404));
		cases.add(new Case("POST library collection", HttpMethod.POST, (f) -> {
			ensureLibrary(f);
			return libraryUrl(f, "/collections");
		}, (f) -> Map.of("title", "Matrix collection"), contribute, 404));
		cases.add(new Case("GET library collection", HttpMethod.GET, (f) -> libraryUrl(f, "/collections/" + libraryCollection(f)), null,
				allow(200, members), 404));
		// only the owner (the school administrator) changes a collection; the other members read it
		Name[] otherMembers = concat(new Name[] { PLATFORM_ADMIN, COUNTRY_ADMIN_ET, ORG_ADMIN, CAMPUS_ADMIN_A }, teachers, students, guardians);
		cases.add(new Case("PATCH library collection", HttpMethod.PATCH, (f) -> libraryUrl(f, "/collections/" + libraryCollection(f)),
				(f) -> Map.of("title", "Renamed"), merge(allow(200, SCHOOL_ADMIN_A), allow(403, otherMembers)), 404));
		cases.add(new Case("PUT library collection items", HttpMethod.PUT, (f) -> libraryUrl(f, "/collections/" + libraryCollection(f) + "/items"),
				(f) -> Map.of("resourceIds", List.of()), merge(allow(200, SCHOOL_ADMIN_A), allow(403, otherMembers)), 404));
		cases.add(new Case("DELETE library collection", HttpMethod.DELETE, (f) -> libraryUrl(f, "/collections/" + libraryCollection(f)), null,
				merge(allow(204, managers), allow(403, concat(new Name[] { CAMPUS_ADMIN_A }, teachers, students, guardians))), 404));

		// the public list: any signed-in person; a single resource that does not exist or is not public is 404 for everybody
		cases.add(new Case("GET public library resources", HttpMethod.GET, (f) -> "/api/v1/library/public/resources", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET a public library resource", HttpMethod.GET, (f) -> "/api/v1/library/public/resources/" + libraryResource(f, "PUBLISHED"),
				null, allow(404, EVERY_ACTIVE_PERSONA), 404));
		return cases;
	}

	private UUID libraryCategory(Fixture f) {
		ensureLibrary(f);
		UUID id = Ids.newId();
		this.jdbc.update("insert into resource_categories (id, school_id, name_i18n) values (?, ?, '{\"en\":\"Matrix\"}'::jsonb)", id, f.schoolA());
		return id;
	}


	// ---- t3 payments (M22a): the payer's endpoints and the reconciliation report ---------------------------------------------
	// The provider webhook is public by design (MatrixAllowList, tested by PaymentWebhookTest).

	@Autowired
	com.nemaz.school.support.FakePayableSource fakePayables;

	/** The simulated provider enabled for the fixture's country, as an operator would (nothing is enabled by default). */
	private void paymentsProviderOn() {
		this.jdbc.update("""
				insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values ('ET', 'SIMULATED', true, 0)
				on conflict (country_code, provider_code) do update set is_enabled = true""");
	}

	/** A fresh open payment of GUARDIAN_A1 (a platform charge of the test-only payable type). */
	private UUID paymentOfGuardianA1() {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code,
				                      status, merchant_reference, idempotency_key, initiated_at, expires_at, next_check_at)
				values (?, 'TEST_CHARGE', ?, 'ET', ?, 'SIMULATED', 1000, 'ETB', 'PENDING', ?, ?, now(), now() + interval '30 minutes',
				        now() + interval '1 day')""", id, UUID.randomUUID(), userOf(GUARDIAN_A1), "pMatrix" + id.toString().replace("-", ""),
				"matrix:" + id);
		return id;
	}

	List<Case> paymentCases() {
		List<Case> cases = new ArrayList<>();
		// the payable's owner decides who may pay it (here: only GUARDIAN_A1); everybody else is told it does not exist
		cases.add(new Case("POST start a payment", HttpMethod.POST, (f) -> {
			paymentsProviderOn();
			return "/api/v1/payments";
		}, (f) -> Map.of("payableType", "TEST_CHARGE", "payableId", this.fakePayables.payable(userOf(GUARDIAN_A1), null, "ET", 1000, "ETB")),
				allow(201, GUARDIAN_A1), 404));
		cases.add(new Case("GET a payment (payer only)", HttpMethod.GET, (f) -> "/api/v1/payments/" + paymentOfGuardianA1(), null,
				allow(200, GUARDIAN_A1), 404));
		cases.add(new Case("POST confirm a payment (payer only)", HttpMethod.POST,
				(f) -> "/api/v1/payments/" + paymentOfGuardianA1() + "/confirm", null, allow(200, GUARDIAN_A1), 404));
		cases.add(new Case("GET payment reconciliation report", HttpMethod.GET,
				(f) -> PLATFORM + "/payments/reconciliation.csv?from=2026-12-01&to=2026-12-01", null, allow(200, PLATFORM_ADMIN)));
		return cases;
	}

	// ---- t1 assignments (M17a) --------------------------------------------------------------------------------

	/** Assignments are part of SCHOOL_BASIC and up and ship off: school A gets that plan and the flag for the cases (removed after the run). */
	private void ensureAssignments(Fixture f) {
		boolean has = this.jdbc.queryForObject("select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class,
				f.schoolA());
		if (!has) {
			this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", f.schoolA());
			this.portfolioPlanAdded = true;
		}
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'assignments', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'assignments' and scope_type = 'SCHOOL' and school_id = ?)",
				f.schoolA(), f.schoolA());
		this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?) on conflict do nothing", f.class8A(), f.subjectA(),
				f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	/** A fresh assignment of class 8A (subject Mathematics, which the subject teacher reviews), due in ten days, in the given status. */
	private UUID asg(Fixture f, String status) {
		ensureAssignments(f);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into assignments (id, school_id, class_id, subject_id, created_by, assignment_type, title, instructions, status, due_at, publish_at,
				  published_at, max_attempts)
				values (?, ?, ?, ?, ?, 'HOMEWORK', 'Matrix assignment', 'x', ?, now() + interval '10 days',
				  case when ? = 'SCHEDULED' then now() + interval '1 day' end, case when ? in ('DRAFT', 'SCHEDULED') then null else now() end, 2)""", id,
				f.schoolA(), f.class8A(), f.subjectA(), userOf(TEACHER_LEAD_A), status, status, status);
		return id;
	}

	/** An attempt of student A1 at the assignment in the given status (SUBMITTED, DRAFT, MISSING). */
	private UUID asgSubmission(Fixture f, UUID assignment, String status) {
		UUID id = Ids.newId();
		boolean draft = "DRAFT".equals(status);
		this.jdbc.update("""
				insert into assignment_submissions (id, assignment_id, school_id, student_id, status, text_content, created_by, submitted_by, submitted_at,
				  marked_by)
				values (?, ?, ?, ?, ?, 'matrix work', ?, ?, ?, ?)""", id, assignment, f.schoolA(), userOf(STUDENT_A1), status, userOf(STUDENT_A1),
				draft ? null : userOf(STUDENT_A1), draft ? null : java.sql.Timestamp.from(java.time.Instant.now()),
				"MISSING".equals(status) ? userOf(TEACHER_LEAD_A) : null);
		return id;
	}

	// ---- translation (docs/as-built/translation.md): the capabilities, and the translate endpoints of the new areas ------------

	List<Case> translationCases() {
		List<Case> cases = new ArrayList<>();
		// who belongs to school A: administrators who see it, its members, guardians with an ACTIVE unrestricted link
		Name[] sees = concat(READERS_OF_SCHOOL_A, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 });
		cases.add(school("GET translation capabilities", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/translation/capabilities", null,
				200, sees));
		// every area ships off: whoever may read the item is told so (403), everybody else finds nothing (404)
		Name[] storyViewers = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1, GUARDIAN_A1 });
		cases.add(school("POST story translation (off by default)", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/stories/" + feedStory(f, freshClass(f)) + "/translation?language=am", null, 403,
				storyViewers));
		Name[] announcementReaders = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, GUARDIAN_A1 });
		cases.add(school("POST announcement translation (off by default)", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/announcements/" + announcementRow(f, "PUBLISHED", false) + "/translation?language=am", null,
				403, announcementReaders));
		Name[] eventSeers = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MANAGERS, SCHOOL_A_MEMBERS, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 });
		cases.add(school("POST school event translation (off by default)", HttpMethod.POST,
				(f) -> "/api/v1/events/" + calendarRow(f, "SCHOOL", null, userOf(SCHOOL_ADMIN_A), false, false, null) + "/translation?language=am",
				null, 403, eventSeers));
		// a parent meeting is never translated: its two people are told so, nobody else finds it
		cases.add(new Case("POST parent meeting translation (never)", HttpMethod.POST,
				(f) -> "/api/v1/events/" + calendarRow(f, "INVITEES", null, userOf(TEACHER_LEAD_A), false, true, null) + "/translation?language=am",
				null, allow(403, TEACHER_LEAD_A, GUARDIAN_A1), 404));
		Name[] assignmentSeers = concat(new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }, SCHOOL_A_MANAGERS, new Name[] { STUDENT_A1, GUARDIAN_A1 });
		cases.add(school("POST assignment translation (off by default)", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/translation?language=am", null, 403, assignmentSeers));
		return cases;
	}

	List<Case> assignmentCases() {
		List<Case> cases = new ArrayList<>();
		String api = SCHOOLS;
		Name[] teachers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A };
		// people who see a published assignment of class 8A without being able to change it: the managers, the student, the guardian
		Name[] seeOnly = concat(SCHOOL_A_MANAGERS, new Name[] { STUDENT_A1, GUARDIAN_A1 });
		Name[] seeAll = concat(teachers, seeOnly);

		// --- setting assignments: the lead (any subject), the subject teacher (their subject only)
		cases.add(school("POST create an assignment without a subject (the lead)", HttpMethod.POST, (f) -> {
			ensureAssignments(f);
			return api + f.schoolA() + "/assignments";
		}, (f) -> Map.of("classId", f.class8A(), "assignmentType", "HOMEWORK", "title", "Matrix"), 201, new Name[] { TEACHER_LEAD_A },
				new Name[] { TEACHER_SUBJECT_A }, seeOnly));
		cases.add(school("POST create an assignment of the class's subject (the lead, the subject teacher)", HttpMethod.POST, (f) -> {
			ensureAssignments(f);
			return api + f.schoolA() + "/assignments";
		}, (f) -> Map.of("classId", f.class8A(), "subjectId", f.subjectA(), "assignmentType", "HOMEWORK", "title", "Matrix", "mode", "PUBLISH"), 201,
				teachers, seeOnly));
		cases.add(school("PATCH an assignment (its reviewing teachers)", HttpMethod.PATCH,
				(f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED"), (f) -> Map.of("title", "Edited"), 200, teachers, seeOnly));
		cases.add(school("POST publish a draft (its reviewing teachers; a draft is invisible to everybody else)", HttpMethod.POST,
				(f) -> api + f.schoolA() + "/assignments/" + asg(f, "DRAFT") + "/publish", null, 200, teachers));
		cases.add(school("POST close an assignment", HttpMethod.POST, (f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/close", null, 200,
				teachers, seeOnly));
		cases.add(school("POST reopen an assignment", HttpMethod.POST, (f) -> api + f.schoolA() + "/assignments/" + asg(f, "CLOSED") + "/reopen", null, 200,
				teachers, seeOnly));
		cases.add(school("POST archive an assignment", HttpMethod.POST, (f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/archive", null,
				200, teachers, seeOnly));
		cases.add(school("DELETE a draft assignment", HttpMethod.DELETE, (f) -> api + f.schoolA() + "/assignments/" + asg(f, "DRAFT"), null, 204, teachers));

		// --- reading assignments: the teachers, the managers, the addressed students and their guardians; never classmates or other classes
		cases.add(school("GET an assignment", HttpMethod.GET, (f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED"), null, 200, seeAll));
		cases.add(school("GET a draft assignment (its reviewing teachers only)", HttpMethod.GET, (f) -> api + f.schoolA() + "/assignments/" + asg(f, "DRAFT"),
				null, 200, teachers));
		cases.add(school("GET the assignments of a class", HttpMethod.GET, (f) -> {
			ensureAssignments(f);
			return api + f.schoolA() + "/classes/" + f.class8A() + "/assignments";
		}, null, 200, seeAll));
		cases.add(school("GET the assignments of a student (the student and their guardians)", HttpMethod.GET, (f) -> {
			ensureAssignments(f);
			return api + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/assignments";
		}, null, 200, new Name[] { STUDENT_A1, GUARDIAN_A1 }));

		// --- handing in work: the student, or their guardian for them
		cases.add(school("POST hand in work for oneself (a student; a teacher or manager is told it is not theirs)", HttpMethod.POST, (f) -> {
			return api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/submissions";
		}, (f) -> Map.of("clientOpId", Ids.newId(), "textContent", "matrix work", "mode", "SUBMIT"), 201, new Name[] { STUDENT_A1 },
				new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, GUARDIAN_A1 }, SCHOOL_A_MANAGERS));
		cases.add(school("POST hand in work for a child (the child or their guardian)", HttpMethod.POST,
				(f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/submissions",
				(f) -> Map.of("clientOpId", Ids.newId(), "studentId", userOf(STUDENT_A1), "textContent", "matrix work", "mode", "SUBMIT"), 201,
				new Name[] { STUDENT_A1, GUARDIAN_A1 }, teachers, SCHOOL_A_MANAGERS));
		cases.add(school("GET the roster of an assignment (its reviewing teachers)", HttpMethod.GET,
				(f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/submissions", null, 200, teachers, seeOnly));
		cases.add(school("GET the attempts of a student (what the caller may read of them)", HttpMethod.GET,
				(f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/students/" + userOf(STUDENT_A1) + "/submissions", null, 200, seeAll));
		cases.add(school("GET a handed-in attempt (the student, their guardian, the reviewing teachers)", HttpMethod.GET, (f) -> {
			UUID a = asg(f, "PUBLISHED");
			return api + f.schoolA() + "/assignments/" + a + "/submissions/" + asgSubmission(f, a, "SUBMITTED");
		}, null, 200, new Name[] { STUDENT_A1, GUARDIAN_A1, TEACHER_LEAD_A, TEACHER_SUBJECT_A }));
		cases.add(school("GET a draft attempt (the student and their guardian only)", HttpMethod.GET, (f) -> {
			UUID a = asg(f, "PUBLISHED");
			return api + f.schoolA() + "/assignments/" + a + "/submissions/" + asgSubmission(f, a, "DRAFT");
		}, null, 200, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("PATCH a draft attempt (the student or their guardian)", HttpMethod.PATCH, (f) -> {
			UUID a = asg(f, "PUBLISHED");
			return api + f.schoolA() + "/assignments/" + a + "/submissions/" + asgSubmission(f, a, "DRAFT");
		}, (f) -> Map.of("textContent", "edited"), 200, new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		cases.add(school("POST submit a draft attempt (the student or their guardian)", HttpMethod.POST, (f) -> {
			UUID a = asg(f, "PUBLISHED");
			return api + f.schoolA() + "/assignments/" + a + "/submissions/" + asgSubmission(f, a, "DRAFT") + "/submit";
		}, null, 200, new Name[] { STUDENT_A1, GUARDIAN_A1 }));

		// --- reviewing: the assignment's reviewing teachers
		cases.add(school("POST review a handed-in attempt (its reviewing teachers)", HttpMethod.POST, (f) -> {
			UUID a = asg(f, "PUBLISHED");
			return api + f.schoolA() + "/assignments/" + a + "/submissions/" + asgSubmission(f, a, "SUBMITTED") + "/review";
		}, (f) -> Map.of("action", "RETURN", "feedback", "well done"), 200, teachers, new Name[] { STUDENT_A1, GUARDIAN_A1 }, SCHOOL_A_MANAGERS));
		cases.add(school("PUT mark a student as missing (the reviewing teachers)", HttpMethod.PUT,
				(f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/students/" + userOf(STUDENT_A1) + "/mark",
				(f) -> Map.of("status", "MISSING"), 200, teachers, seeOnly));
		cases.add(school("DELETE the mark of a student", HttpMethod.DELETE, (f) -> {
			UUID a = asg(f, "PUBLISHED");
			asgSubmission(f, a, "MISSING");
			return api + f.schoolA() + "/assignments/" + a + "/students/" + userOf(STUDENT_A1) + "/mark";
		}, null, 204, teachers, seeOnly));

		// --- learning objectives (the curriculum tagging port; the assignment decides who reads and who tags)
		cases.add(school("GET the objectives of an assignment (whoever reads the assignment)", HttpMethod.GET, (f) -> {
			ensureAssignments(f);
			return api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/objectives";
		}, null, 200, seeAll));
		cases.add(school("PUT the objectives of an assignment (its reviewing teachers)", HttpMethod.PUT, (f) -> {
			UUID a = asg(f, "PUBLISHED");
			this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'curriculum', 'SCHOOL', ?, true "
					+ "where not exists (select 1 from feature_overrides where feature_key = 'curriculum' and school_id = ?)", f.schoolA(), f.schoolA());
			this.caches.getCache("school-configuration").clear();
			return api + f.schoolA() + "/assignments/" + a + "/objectives";
		}, (f) -> Map.of("objectiveIds", List.of()), 200, teachers, seeOnly));

		// --- files: teachers who set work upload assignment files, students and guardians upload their work
		cases.add(new Case("POST upload for an assignment (the school's teachers who set work)", HttpMethod.POST, (f) -> {
			ensureAssignments(f);
			return "/api/v1/media/uploads";
		}, (f) -> Map.of("purpose", "ASSIGNMENT", "filename", "sheet.pdf", "mimeType", "application/pdf", "sizeBytes", 1000, "context",
				Map.of("type", "SCHOOL", "id", f.schoolA())), allow(201, TEACHER_LEAD_A, TEACHER_SUBJECT_A, TEACHER_OTHER_A)));
		cases.add(new Case("POST upload for a submission (the school's students and their guardians)", HttpMethod.POST, (f) -> {
			ensureAssignments(f);
			return "/api/v1/media/uploads";
		}, (f) -> Map.of("purpose", "SUBMISSION", "filename", "work.jpg", "mimeType", "image/jpeg", "sizeBytes", 1000, "context",
				Map.of("type", "SCHOOL", "id", f.schoolA())), allow(201, STUDENT_A1, STUDENT_A2, STUDENT_FORMER_A, GUARDIAN_A1, GUARDIAN_OF_A2)));
		return cases;
	}

	// ---- t1 grading (M18a) ------------------------------------------------------------------------------------

	/** Grading is part of SCHOOL_BASIC and up and ships off: school A gets that plan and the flag for the cases (removed after the run). */
	private void ensureGrading(Fixture f) {
		boolean has = this.jdbc.queryForObject("select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class,
				f.schoolA());
		if (!has) {
			this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", f.schoolA());
			this.portfolioPlanAdded = true;
		}
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'grading', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'grading' and scope_type = 'SCHOOL' and school_id = ?)", f.schoolA(),
				f.schoolA());
		this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?) on conflict do nothing", f.class8A(), f.subjectA(),
				f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	/** A school scheme of school A, fresh per call. */
	private UUID grScheme(Fixture f) {
		ensureGrading(f);
		UUID id = Ids.newId();
		this.jdbc.update("insert into grading_schemes (id, school_id, name, scheme_type) values (?, ?, ?, 'LETTER')", id, f.schoolA(), "Matrix scheme " + id);
		this.jdbc.update("insert into grading_scheme_bands (grading_scheme_id, label, min_value, max_value, sort_order) values (?, 'A', 50, 100, 1), (?, 'B', 0, 49.99, 2)", id, id);
		return id;
	}

	/** A rubric of the lead of 8A, shared with the school, fresh per call. */
	private UUID grRubric(Fixture f) {
		ensureGrading(f);
		UUID id = Ids.newId();
		this.jdbc.update("insert into assessment_rubrics (id, school_id, owner_id, title, visibility) values (?, ?, ?, 'Matrix rubric', 'SCHOOL')", id, f.schoolA(),
				userOf(TEACHER_LEAD_A));
		UUID criterion = Ids.newId();
		this.jdbc.update("insert into rubric_criteria (id, rubric_id, title, sort_order) values (?, ?, 'C', 1)", criterion, id);
		this.jdbc.update("insert into rubric_levels (criterion_id, label, points, sort_order) values (?, 'Low', 0, 1), (?, 'High', 5, 2)", criterion, criterion);
		return id;
	}

	/** An academic period of the fixture year (one, reused). */
	private UUID grPeriod(Fixture f) {
		ensureGrading(f);
		List<UUID> found = this.jdbc.queryForList("select id from academic_periods where academic_year_id = ? and name = 'Matrix period'", UUID.class, f.yearA());
		if (!found.isEmpty()) {
			return found.getFirst();
		}
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into academic_periods (id, academic_year_id, school_id, name, period_type, sequence, starts_on, ends_on)
				select ?, id, school_id, 'Matrix period', 'TERM', coalesce((select max(sequence) from academic_periods where academic_year_id = ?), 0) + 1,
				       starts_on, ends_on from academic_years where id = ?""", id, f.yearA(), f.yearA());
		return id;
	}

	/** An assessment of class 8A (subject Mathematics, max 10) by the lead; with a mark of A1 and a status when asked. */
	private UUID grAssessment(Fixture f, String status, boolean withMark, Integer weight) {
		ensureGrading(f);
		UUID id = Ids.newId();
		boolean published = "PUBLISHED".equals(status);
		this.jdbc.update("""
				insert into assessments (id, school_id, class_id, subject_id, academic_period_id, assessment_type, title, max_score, weight, status,
				                         results_published_at, created_by)
				values (?, ?, ?, ?, ?, 'EXAM', 'Matrix exam', 10, ?, ?, case when ? then now() end, ?)""", id, f.schoolA(), f.class8A(), f.subjectA(), grPeriod(f),
				weight, status, published, userOf(TEACHER_LEAD_A));
		if (withMark) {
			this.jdbc.update("""
					insert into assessment_results (assessment_id, student_id, school_id, score, status, graded_by, graded_at)
					values (?, ?, ?, 7, ?, ?, now())""", id, userOf(STUDENT_A1), f.schoolA(), published ? "PUBLISHED" : "DRAFT", userOf(TEACHER_LEAD_A));
		}
		return id;
	}

	/** One period line of A1 (Mathematics, 8A), the only one of the group; PUBLISHED, with an override or plain as asked. */
	private UUID grPeriodGrade(Fixture f, String status, boolean override) {
		UUID period = grPeriod(f);
		this.jdbc.update("delete from period_grades where class_id = ? and subject_id = ? and academic_period_id = ?", f.class8A(), f.subjectA(), period);
		this.jdbc.update("delete from assessments where class_id = ? and subject_id = ? and academic_period_id = ? and weight is not null", f.class8A(), f.subjectA(), period);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into period_grades (id, school_id, student_id, class_id, subject_id, academic_period_id, computed_score, final_score, override_reason_code,
				                           status, published_at)
				values (?, ?, ?, ?, ?, ?, 70, ?, ?, ?, case when ? = 'PUBLISHED' then now() end)""", id, f.schoolA(), userOf(STUDENT_A1), f.class8A(), f.subjectA(), period,
				override ? 75 : null, override ? "OTHER" : null, status, status);
		return id;
	}

	List<Case> gradingCases() {
		List<Case> cases = new ArrayList<>();
		String grading = "/grading";
		// the people who see the school (administrators, members): schemes and rubrics are read by all of them
		Name[] readers = concat(SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		// who grades class 8A (subject Mathematics): administrators with the grading permissions, its lead and its Maths teacher
		Name[] graders = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A });
		// a student of the class can see it but not its marks; the rest of the members and the campus administrator cannot even see the class
		Name[] student = { STUDENT_A1 };
		Name[] teachersOfSchool = { TEACHER_LEAD_A, TEACHER_SUBJECT_A, TEACHER_OTHER_A };
		Name[] notManagers = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		String cls = "/classes/";

		// --- schemes
		cases.add(school("GET grading schemes", HttpMethod.GET, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + grading + "/schemes";
		}, null, 200, readers));
		cases.add(school("GET grading scheme", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + grading + "/schemes/" + grScheme(f), null, 200, readers));
		cases.add(school("POST grading scheme", HttpMethod.POST, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + grading + "/schemes";
		}, (f) -> Map.of("name", "Matrix " + Ids.newId(), "schemeType", "LETTER", "bands", List.of(Map.of("label", "A", "minValue", 0, "maxValue", 100))), 201,
				SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST copy a grading scheme template", HttpMethod.POST, (f) -> {
			ensureGrading(f);
			UUID template = this.jdbc.queryForObject("select id from grading_schemes where school_id is null and is_default and country_code = "
					+ "(select country_code from schools where id = ?)", UUID.class, f.schoolA());
			return SCHOOLS + f.schoolA() + grading + "/schemes/from-template/" + template;
		}, (f) -> Map.of("name", "Matrix copy " + Ids.newId()), 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PUT grading scheme", HttpMethod.PUT, (f) -> SCHOOLS + f.schoolA() + grading + "/schemes/" + grScheme(f),
				(f) -> Map.of("name", "Renamed " + Ids.newId(), "schemeType", "LETTER", "bands", List.of(Map.of("label", "A", "minValue", 0, "maxValue", 100))), 200,
				SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST make a grading scheme the default", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + grading + "/schemes/" + grScheme(f) + "/default", null, 200,
				SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("DELETE grading scheme", HttpMethod.DELETE, (f) -> SCHOOLS + f.schoolA() + grading + "/schemes/" + grScheme(f), null, 204, SCHOOL_A_MANAGERS,
				notManagers));

		// --- rubrics: read by the people of the school; written by teachers and managers (the owner changes their own)
		cases.add(school("GET grading rubrics", HttpMethod.GET, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + grading + "/rubrics";
		}, null, 200, readers));
		cases.add(school("GET grading rubric", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + grading + "/rubrics/" + grRubric(f), null, 200, readers));
		Map<String, Object> rubricBody = Map.of("title", "Matrix", "criteria", List.of(Map.of("title", "C", "levels", List.of(Map.of("label", "Low", "points", 0),
				Map.of("label", "High", "points", 5)))));
		cases.add(school("POST grading rubric (teachers and managers)", HttpMethod.POST, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + grading + "/rubrics";
		}, (f) -> rubricBody, 201, concat(SCHOOL_A_MANAGERS, teachersOfSchool), concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS)));
		cases.add(school("PUT grading rubric (its owner and managers)", HttpMethod.PUT, (f) -> SCHOOLS + f.schoolA() + grading + "/rubrics/" + grRubric(f), (f) -> rubricBody,
				200, concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A }),
				concat(SCHOOL_A_VISITING_ADMINS, new Name[] { TEACHER_SUBJECT_A, TEACHER_OTHER_A }, SCHOOL_A_STUDENTS)));
		cases.add(school("DELETE grading rubric (its owner and managers)", HttpMethod.DELETE, (f) -> SCHOOLS + f.schoolA() + grading + "/rubrics/" + grRubric(f), null, 204,
				concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A }),
				concat(SCHOOL_A_VISITING_ADMINS, new Name[] { TEACHER_SUBJECT_A, TEACHER_OTHER_A }, SCHOOL_A_STUDENTS)));

		// --- assessments of class 8A (the gradebook): its graders; a student of the class 403, everybody else who is not a grader 404
		String assessments = "/assessments";
		cases.add(school("GET assessments of a class", HttpMethod.GET, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + assessments;
		}, null, 200, graders, student));
		cases.add(school("POST assessment in a class", HttpMethod.POST, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + assessments;
		}, (f) -> Map.of("assessmentType", "EXAM", "title", "Matrix", "maxScore", 10, "subjectId", f.subjectA()), 201, graders, student));
		cases.add(school("GET assessment", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + assessments + "/" + grAssessment(f, "DRAFT", false, null), null, 200,
				graders, student));
		cases.add(school("PATCH assessment", HttpMethod.PATCH, (f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + assessments + "/" + grAssessment(f, "DRAFT", false, null),
				(f) -> Map.of("title", "Renamed"), 200, graders, student));
		cases.add(school("DELETE assessment", HttpMethod.DELETE, (f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + assessments + "/" + grAssessment(f, "DRAFT", false, null),
				null, 204, graders, student));
		cases.add(school("GET assessment results", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + assessments + "/" + grAssessment(f, "GRADING", true, null) + "/results", null, 200, graders, student));
		cases.add(school("PUT assessment results", HttpMethod.PUT,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + assessments + "/" + grAssessment(f, "DRAFT", false, null) + "/results",
				(f) -> Map.of("entries", List.of(Map.of("studentId", userOf(STUDENT_A1), "score", 5))), 200, graders, student));
		cases.add(school("POST publish assessment results", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + assessments + "/" + grAssessment(f, "GRADING", true, null) + "/publish", null, 200, graders, student));
		cases.add(school("POST unpublish assessment results (managers only)", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + assessments + "/" + grAssessment(f, "PUBLISHED", true, null) + "/unpublish",
				(f) -> Map.of("reasonCode", "OTHER"), 200, SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1 }));
		cases.add(school("GET gradebook of a class", HttpMethod.GET, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + "/gradebook";
		}, null, 200, graders, student));

		// --- learning objectives of an assessment (the curriculum tagging port; the policy is the gradebook's own rule)
		cases.add(school("GET assessment objectives", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + assessments + "/" + grAssessment(f, "DRAFT", false, null) + "/objectives", null, 200, graders, student));
		cases.add(school("PUT assessment objectives", HttpMethod.PUT, (f) -> {
			ensureCurriculum(f);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + assessments + "/" + grAssessment(f, "DRAFT", false, null) + "/objectives";
		}, (f) -> Map.of("objectiveIds", List.of()), 200, graders, student));

		// --- period grades
		cases.add(school("GET period grades of a class", HttpMethod.GET, (f) -> {
			UUID period = grPeriod(f);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + "/period-grades?subjectId=" + f.subjectA() + "&academicPeriodId=" + period;
		}, null, 200, graders, student));
		cases.add(school("POST compute period grades", HttpMethod.POST, (f) -> {
			grPeriodGrade(f, "DRAFT", false);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + "/period-grades/compute";
		}, (f) -> Map.of("subjectId", f.subjectA(), "academicPeriodId", grPeriod(f)), 200, graders, student));
		cases.add(school("PUT override a period grade", HttpMethod.PUT,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + "/period-grades/" + grPeriodGrade(f, "DRAFT", false) + "/override",
				(f) -> Map.of("finalScore", 80, "reasonCode", "OTHER"), 200, graders, student));
		cases.add(school("DELETE the override of a period grade", HttpMethod.DELETE,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + "/period-grades/" + grPeriodGrade(f, "DRAFT", true) + "/override", null, 200, graders, student));
		cases.add(school("PUT comment on a period grade", HttpMethod.PUT,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + "/period-grades/" + grPeriodGrade(f, "DRAFT", false) + "/comment",
				(f) -> Map.of("teacherComment", "Steady"), 200, graders, student));
		cases.add(school("POST publish period grades", HttpMethod.POST, (f) -> {
			grPeriodGrade(f, "DRAFT", false);
			// the one weighted assessment of the group is published and holds A1's mark
			grAssessment(f, "PUBLISHED", true, 100);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + "/period-grades/publish";
		}, (f) -> Map.of("subjectId", f.subjectA(), "academicPeriodId", grPeriod(f)), 200, graders, student));
		cases.add(school("POST unpublish period grades (managers only)", HttpMethod.POST, (f) -> {
			grPeriodGrade(f, "PUBLISHED", false);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + "/period-grades/unpublish";
		}, (f) -> Map.of("subjectId", f.subjectA(), "academicPeriodId", grPeriod(f), "reasonCode", "OTHER"), 200, SCHOOL_A_MANAGERS,
				new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1 }));

		// --- what families read: the child and the child's guardians (ACTIVE, unrestricted, with academics); never staff, never another family
		cases.add(new Case("GET grading capabilities", HttpMethod.GET, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + grading + "/capabilities";
		}, null, allow(200, concat(readers, new Name[] { GUARDIAN_A1, GUARDIAN_OF_A2 })), 404));
		cases.add(new Case("GET published results of a child", HttpMethod.GET, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + grading + "/results?studentId=" + userOf(STUDENT_A1);
		}, null, allow(200, STUDENT_A1, GUARDIAN_A1), 404));
		cases.add(new Case("GET published period grades of a child", HttpMethod.GET, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + grading + "/period-grades?studentId=" + userOf(STUDENT_A1);
		}, null, allow(200, STUDENT_A1, GUARDIAN_A1), 404));
		return cases;
	}

	// ---- t2 idcards (M35): student numbers, ID cards and the transferred status -------------------------------------------------

	/** Student numbers and ID cards are part of SCHOOL_BASIC and up and ship off: school A gets that plan and the flag (removed after the case). */
	private void ensureIdcards(Fixture f) {
		boolean has = this.jdbc.queryForObject("select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class,
				f.schoolA());
		if (!has) {
			this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", f.schoolA());
			this.portfolioPlanAdded = true;
		}
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'idcards', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'idcards' and scope_type = 'SCHOOL' and school_id = ?)", f.schoolA(),
				f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	private UUID idcardTemplate(Fixture f, String subjectType) {
		ensureIdcards(f);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into id_card_templates (id, school_id, subject_type, name, layout) values (?, ?, ?, 'Matrix', cast('{"size":"CR80"}' as jsonb))""", id,
				f.schoolA(), subjectType);
		return id;
	}

	/** A fresh student of school A with a live card (no credential: the cases never scan it): [student id, card id]. */
	private UUID[] idcardOfStudent(Fixture f) {
		UUID template = idcardTemplate(f, "STUDENT");
		UUID student = this.personas.newStudent(f.schoolA(), "matrix-card");
		UUID card = Ids.newId();
		this.jdbc.update("""
				insert into id_cards (id, school_id, subject_type, student_id, template_id, card_no, status, issued_by, valid_until)
				values (?, ?, 'STUDENT', ?, ?, ?, 'ACTIVE', ?, current_date + 100)""", card, f.schoolA(), student, template,
				"M-" + card.toString().substring(24), userOf(SCHOOL_ADMIN_A));
		return new UUID[] { student, card };
	}

	private UUID staffOf(Fixture f, String label) {
		UUID user = this.personas.newStaff(f.schoolA(), label, "SUPPORT_STAFF");
		return this.jdbc.queryForObject("select id from school_staff where user_id = ? and school_id = ?", UUID.class, user, f.schoolA());
	}

	List<Case> idcardCases() {
		List<Case> cases = new ArrayList<>();
		Name[] notManagers = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		String school = SCHOOLS;
		// --- the transferred status (D39): school.students.manage; members 403, everybody else 404; always available (no feature)
		cases.add(school("POST mark a student transferred", HttpMethod.POST, (f) -> {
			UUID student = this.personas.newStudent(f.schoolA(), "matrix-transfer");
			return school + f.schoolA() + "/students/" + student + "/mark-transferred";
		}, (f) -> Map.of(), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST reinstate a transferred student", HttpMethod.POST, (f) -> {
			// a reinstated student counts against the plan's student limit and the cases before this one have enrolled hundreds of
			// students in school A: end every enrolment but the personas' own, so that the limit is not what this case measures
			this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = current_date where school_id = ? and status = 'ACTIVE' "
					+ "and student_id not in (?, ?, ?)", f.schoolA(), userOf(STUDENT_A1), userOf(STUDENT_A2), userOf(STUDENT_FORMER_A));
			UUID student = this.personas.newStudent(f.schoolA(), "matrix-reinstate");
			this.jdbc.update("update school_students set status = 'TRANSFERRED', left_on = current_date, left_reason = 'TRANSFERRED_SCHOOL' where student_id = ?",
					student);
			return school + f.schoolA() + "/students/" + student + "/reinstate";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		// --- student number formats and bulk numbering: school.idcards.manage and the feature
		cases.add(school("GET student number formats", HttpMethod.GET, (f) -> {
			ensureIdcards(f);
			return school + f.schoolA() + "/student-number-formats";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST student number format", HttpMethod.POST, (f) -> {
			ensureIdcards(f);
			return school + f.schoolA() + "/student-number-formats";
		}, (f) -> Map.of("prefix", "MX", "seqWidth", 5), 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST preview a student number format", HttpMethod.POST, (f) -> {
			ensureIdcards(f);
			return school + f.schoolA() + "/student-number-formats/preview";
		}, (f) -> Map.of("prefix", "MX"), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST deactivate a student number format", HttpMethod.POST, (f) -> {
			ensureIdcards(f);
			UUID id = Ids.newId();
			this.jdbc.update("update student_number_formats set is_active = false where school_id = ? and campus_id is null and is_active", f.schoolA());
			this.jdbc.update("insert into student_number_formats (id, school_id, prefix, created_by) values (?, ?, 'MX', ?)", id, f.schoolA(),
					userOf(SCHOOL_ADMIN_A));
			return school + f.schoolA() + "/student-number-formats/" + id + "/deactivate";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST generate student numbers (dry run)", HttpMethod.POST, (f) -> {
			ensureIdcards(f);
			return school + f.schoolA() + "/student-numbers/generation";
		}, (f) -> Map.of("dryRun", true), 200, SCHOOL_A_MANAGERS, notManagers));
		// --- templates
		cases.add(school("GET ID card templates", HttpMethod.GET, (f) -> {
			ensureIdcards(f);
			return school + f.schoolA() + "/id-card-templates";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST ID card template", HttpMethod.POST, (f) -> {
			ensureIdcards(f);
			return school + f.schoolA() + "/id-card-templates";
		}, (f) -> Map.of("name", "Matrix template"), 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PATCH ID card template", HttpMethod.PATCH,
				(f) -> school + f.schoolA() + "/id-card-templates/" + idcardTemplate(f, "STUDENT"), (f) -> Map.of("name", "Renamed"), 200,
				SCHOOL_A_MANAGERS, notManagers));
		// --- student cards
		cases.add(school("POST issue a student ID card", HttpMethod.POST, (f) -> {
			idcardTemplate(f, "STUDENT");
			UUID student = this.personas.newStudent(f.schoolA(), "matrix-issue");
			return school + f.schoolA() + "/students/" + student + "/id-cards";
		}, null, 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST reissue a student ID card", HttpMethod.POST,
				(f) -> school + f.schoolA() + "/students/" + idcardOfStudent(f)[0] + "/id-cards/reissue", (f) -> Map.of("reason", "LOST"), 201,
				SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST revoke a student ID card", HttpMethod.POST,
				(f) -> school + f.schoolA() + "/students/" + idcardOfStudent(f)[0] + "/id-cards/revoke", (f) -> Map.of("reason", "LOST"), 200,
				SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET a student's ID cards", HttpMethod.GET,
				(f) -> school + f.schoolA() + "/students/" + idcardOfStudent(f)[0] + "/id-cards", null, 200, SCHOOL_A_MANAGERS, notManagers));
		// --- staff cards
		cases.add(school("POST issue a staff ID card", HttpMethod.POST, (f) -> {
			idcardTemplate(f, "STAFF");
			return school + f.schoolA() + "/staff/" + staffOf(f, "matrix-staff-issue") + "/id-cards";
		}, null, 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST reissue a staff ID card", HttpMethod.POST, (f) -> {
			idcardTemplate(f, "STAFF");
			return school + f.schoolA() + "/staff/" + staffOf(f, "matrix-staff-reissue") + "/id-cards/reissue";
		}, (f) -> Map.of("reason", "DAMAGED"), 201, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST revoke a staff ID card (none live)", HttpMethod.POST,
				(f) -> {
					ensureIdcards(f);
					return school + f.schoolA() + "/staff/" + staffOf(f, "matrix-staff-revoke") + "/id-cards/revoke";
				}, (f) -> Map.of("reason", "LOST"), 404, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET a staff member's ID cards", HttpMethod.GET, (f) -> {
			ensureIdcards(f);
			return school + f.schoolA() + "/staff/" + staffOf(f, "matrix-staff-list") + "/id-cards";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		// --- the school's cards
		cases.add(school("POST issue a batch of ID cards", HttpMethod.POST, (f) -> {
			idcardTemplate(f, "STUDENT");
			return school + f.schoolA() + "/id-cards/sheet";
		}, (f) -> Map.of("studentIds", List.of(this.personas.newStudent(f.schoolA(), "matrix-sheet"))), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST mark ID cards printed", HttpMethod.POST, (f) -> {
			ensureIdcards(f);
			return school + f.schoolA() + "/id-cards/printed";
		}, (f) -> Map.of("cardIds", List.of(idcardOfStudent(f)[1])), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET ID cards of the school", HttpMethod.GET, (f) -> {
			ensureIdcards(f);
			return school + f.schoolA() + "/id-cards";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET one ID card", HttpMethod.GET, (f) -> school + f.schoolA() + "/id-cards/" + idcardOfStudent(f)[1], null, 200,
				SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PUT the photo of an ID card (remove)", HttpMethod.PUT, (f) -> school + f.schoolA() + "/id-cards/" + idcardOfStudent(f)[1] + "/photo",
				(f) -> java.util.Collections.singletonMap("mediaId", null), 200, SCHOOL_A_MANAGERS, notManagers));
		// --- one's own cards and a guardian's child's cards
		cases.add(new Case("GET my ID cards", HttpMethod.GET, (f) -> "/api/v1/me/id-cards", null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET the ID cards of a child (guardian only)", HttpMethod.GET,
				(f) -> "/api/v1/me/children/" + userOf(STUDENT_A1) + "/id-cards", null, allow(200, GUARDIAN_A1), 404));
		return cases;
	}

	// ---- d75 badge certificates: templates, the school's art, the certificate of an earned badge and the class sheet ---------------------

	/** Certificates ship off and every plan entitles them: school A gets the feature flag (it stays on for the cases that follow). */
	private void ensureCertificates(Fixture f) {
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'certificates', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'certificates' and scope_type = 'SCHOOL' and school_id = ?)", f.schoolA(),
				f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	private UUID certificateTemplate(Fixture f) {
		ensureCertificates(f);
		UUID id = Ids.newId();
		this.jdbc.update("insert into certificate_templates (id, school_id, name, design, palette) values (?, ?, 'Matrix', 'PLAIN', 'SKY')", id, f.schoolA());
		return id;
	}

	/** A registered art row of school A with its READY file (owned by the school administrator), fresh per call. */
	private UUID certificateArt(Fixture f) {
		ensureCertificates(f);
		UUID media = Ids.newId();
		String key = "schools/" + f.schoolA() + "/certificate-art/" + media + "/original";
		this.storage.put(key, new byte[] { 1, 2, 3 }, "image/jpeg");
		this.jdbc.update("""
				insert into media (id, owner_id, school_id, purpose, context_type, context_id, bucket, object_key, mime_type,
				                   media_kind, size_bytes, status, original_filename)
				values (?, ?, ?, 'CERTIFICATE_ART', 'SCHOOL', ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 3, 'READY', 'matrix.jpg')""", media,
				userOf(SCHOOL_ADMIN_A), f.schoolA(), f.schoolA(), key);
		UUID art = Ids.newId();
		this.jdbc.update("insert into certificate_art (id, school_id, kind, name, media_id) values (?, ?, 'EMBLEM', 'Matrix seal', ?)", art, f.schoolA(), media);
		return art;
	}

	/** A badge of school A that student A1 holds. */
	private UUID certificateBadge(Fixture f) {
		ensureCertificates(f);
		UUID badge = this.jdbc.query("select id from badges where school_id = ? and code = 'matrix_certificate'", (rs, i) -> rs.getObject(1, UUID.class), f.schoolA())
			.stream()
			.findFirst()
			.orElseGet(() -> {
				UUID id = Ids.newId();
				this.jdbc.update("insert into badges (id, school_id, code, name_i18n, criteria_type) values (?, ?, 'matrix_certificate', cast('{\"en\": \"Matrix\"}' as jsonb), 'MANUAL')", id,
						f.schoolA());
				return id;
			});
		this.jdbc.update("insert into student_badges (id, badge_id, student_id, school_id) values (?, ?, ?, ?) on conflict (badge_id, student_id) do nothing", Ids.newId(),
				badge, userOf(STUDENT_A1), f.schoolA());
		return badge;
	}

	private void certificateFamilies(Fixture f, boolean on) {
		this.settingsService.set("engagement.certificates.families_enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()), this.json.valueToTree(on),
				this.personas.platformAdmin().userId());
	}

	List<Case> certificateCases() {
		List<Case> cases = new ArrayList<>();
		String schools = SCHOOLS;
		Name[] managers = SCHOOL_A_MANAGERS;
		Name[] notManagers = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		// --- templates and art: school.points.manage and the feature; members and the campus administrator 403, everybody else 404
		cases.add(school("GET certificate templates", HttpMethod.GET, (f) -> {
			ensureCertificates(f);
			return schools + f.schoolA() + "/certificates/templates";
		}, null, 200, managers, notManagers));
		cases.add(school("POST certificate template", HttpMethod.POST, (f) -> {
			ensureCertificates(f);
			return schools + f.schoolA() + "/certificates/templates";
		}, (f) -> Map.of("name", "Matrix template"), 201, managers, notManagers));
		cases.add(school("PATCH certificate template", HttpMethod.PATCH, (f) -> schools + f.schoolA() + "/certificates/templates/" + certificateTemplate(f),
				(f) -> Map.of("name", "Renamed"), 200, managers, notManagers));
		cases.add(school("GET certificate art", HttpMethod.GET, (f) -> {
			ensureCertificates(f);
			return schools + f.schoolA() + "/certificates/art";
		}, null, 200, managers, notManagers));
		// registering takes the caller's own READY upload, which a case cannot make for four callers at once: an unknown file is the
		// managers' 404 (after the permission check passed) and the members' 403, which is what tells the two groups apart here;
		// the success is covered by CertificateArtApiTest
		cases.add(new Case("POST certificate art (the permission check, an unknown file)", HttpMethod.POST, (f) -> {
			ensureCertificates(f);
			return schools + f.schoolA() + "/certificates/art";
		}, (f) -> Map.of("kind", "EMBLEM", "name", "Matrix seal", "mediaId", UUID.randomUUID()),
				merge(allow(404, managers), allow(403, notManagers)), 404));
		cases.add(school("PATCH certificate art", HttpMethod.PATCH, (f) -> schools + f.schoolA() + "/certificates/art/" + certificateArt(f),
				(f) -> Map.of("name", "Renamed"), 200, managers, notManagers));
		cases.add(school("DELETE certificate art", HttpMethod.DELETE, (f) -> schools + f.schoolA() + "/certificates/art/" + certificateArt(f), null, 204,
				managers, notManagers));
		// --- the certificate of an earned badge: the school's points readers and the student's teachers; the student and a guardian only
		// when the school allows families (off by default); a classmate, another child's family and everybody else do not
		Name[] printers = concat(managers, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A });
		cases.add(new Case("GET badge certificate (families off: the default)", HttpMethod.GET, (f) -> {
			certificateFamilies(f, false);
			return schools + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/badges/" + certificateBadge(f) + "/certificate";
		}, null, merge(allow(200, printers), allow(403, STUDENT_A1, GUARDIAN_A1)), 404));
		cases.add(new Case("GET badge certificate (families allowed)", HttpMethod.GET, (f) -> {
			certificateFamilies(f, true);
			return schools + f.schoolA() + "/students/" + userOf(STUDENT_A1) + "/badges/" + certificateBadge(f) + "/certificate";
		}, null, allow(200, concat(printers, new Name[] { STUDENT_A1, GUARDIAN_A1 })), 404));
		// --- the class sheet: the class's teachers and the points managers; a student and a guardian who see the class get 403
		cases.add(school("GET class certificates of a badge", HttpMethod.GET, (f) -> {
			UUID badge = certificateBadge(f);
			return schools + f.schoolA() + "/classes/" + freshClass(f) + "/badges/" + badge + "/certificates";
		}, null, 200, concat(managers, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }), new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		return cases;
	}

	// ---- t0 rollover (U-13): the year-end rollover and bulk login codes ------------------------------------------------------

	private static final String NO_OPTIONS = "{\"heldBackStudentIds\": [], \"copyLeadTeacher\": false, \"classOverrides\": []}";

	private static final String NO_TOTALS = "{\"sourceClasses\": 0, \"classesToCreate\": 0, \"classesToReuse\": 0, \"promoted\": 0, "
			+ "\"heldBack\": 0, \"graduating\": 0, \"skippedStudents\": 0, \"conflicts\": 0}";

	/** A rollover job of school A between two fresh years (so it has nothing to move), in the given status. */
	private UUID freshRollover(Fixture f, String status) {
		UUID from = Ids.newId();
		UUID to = Ids.newId();
		this.jdbc.update("""
				insert into academic_years (id, school_id, name, starts_on, ends_on) values (?, ?, 'Matrix from', date '2031-01-01', date '2031-12-31')""",
				from, f.schoolA());
		this.jdbc.update("""
				insert into academic_years (id, school_id, name, starts_on, ends_on) values (?, ?, 'Matrix to', date '2032-01-01', date '2032-12-31')""",
				to, f.schoolA());
		UUID job = Ids.newId();
		this.jdbc.update("""
				insert into rollover_jobs (id, school_id, from_year_id, to_year_id, status, options, plan_fingerprint, plan_summary, created_by)
				values (?, ?, ?, ?, ?, cast(? as jsonb), ?, cast(? as jsonb), ?)""", job, f.schoolA(), from, to, status, NO_OPTIONS,
				"a".repeat(64), NO_TOTALS, userOf(SCHOOL_ADMIN_A));
		return job;
	}

	List<Case> rolloverCases() {
		List<Case> cases = new ArrayList<>();
		// school-wide academic administrators only: a campus administrator, a teacher or a student is a member and gets 403
		cases.add(school("POST preview a rollover", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/rollovers/preview",
				(f) -> Map.of("fromYearId", f.yearA(), "toYearId", freshYear(f)), 201, SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS,
				SCHOOL_A_MEMBERS));
		cases.add(school("POST commit a rollover", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/rollovers/" + freshRollover(f, "COMMITTING") + "/commit", null, 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET a rollover", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + "/rollovers/" + freshRollover(f, "PREVIEWED"), null, 200, SCHOOL_A_MANAGERS,
				SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("GET rollovers", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/rollovers", null, 200,
				SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		// the class sheets: the teachers of every class named and the administrators; a student or guardian who sees the class may not
		cases.add(school("POST login codes for several classes", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/login-codes/bulk", (f) -> Map.of("classIds", List.of(freshClass(f)), "type", "TEXT"),
				200, concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A }),
				new Name[] { STUDENT_A1, GUARDIAN_A1 }));
		return cases;
	}

	// ---- t3 fees (M31b): paying an invoice in the app, manual payments, receipts, credits ----------------------------------

	/** An ISSUED invoice of school A for the student (a fresh one when null). */
	private UUID feeInvoiceFor(Fixture f, UUID student, long total) {
		ensureFees(f);
		UUID owner = (student != null) ? student : this.personas.newStudent(f.schoolA(), "matrix-fee-payer-child");
		UUID id = Ids.newId();
		this.jdbc.update("insert into invoices (id, school_id, invoice_number, student_id, currency_code, issue_date, due_date, subtotal_minor, total_minor, status) "
				+ "select ?, s.id, ?, ?, c.default_currency_code, current_date, current_date + 14, ?, ?, 'ISSUED' from schools s "
				+ "join countries c on c.code = s.country_code where s.id = ?", id, "MP-" + id.toString().substring(24), owner, total, total, f.schoolA());
		return id;
	}

	/**
	 * A manual payment of a fresh student of school A, recorded by somebody who is none of the personas (so every persona is a
	 * second person), PENDING or VERIFIED; a VERIFIED one has its receipt (as the verification writes it).
	 */
	private UUID feeManualPayment(Fixture f, String status) {
		UUID invoice = feeInvoiceFor(f, null, 10000);
		UUID recorder = this.personas.newUser("matrix-fee-recorder").userId();
		UUID id = Ids.newId();
		this.jdbc.update("insert into manual_payments (id, school_id, student_id, invoice_id, method, amount_minor, currency_code, received_on, "
				+ "recorded_by, recorded_at) select ?, school_id, student_id, id, 'CASH', 1000, currency_code, current_date, ?, now() "
				+ "from invoices where id = ?", id, recorder, invoice);
		if (status.equals("VERIFIED")) {
			UUID verifier = this.personas.newUser("matrix-fee-verifier").userId();
			this.jdbc.update("update manual_payments set status = 'VERIFIED', verified_by = ?, verified_at = now(), verification_mode = 'SECOND_PERSON' "
					+ "where id = ?", verifier, id);
			feeReceiptOf(f, id, null, verifier);
		}
		return id;
	}

	/** A receipt of school A for a manual payment (or, with {@code student}, for a fresh verified payment of that student). */
	private UUID feeReceiptOf(Fixture f, UUID manualPayment, UUID student, UUID issuer) {
		UUID payment = manualPayment;
		if (payment == null) {
			UUID invoice = feeInvoiceFor(f, student, 10000);
			payment = Ids.newId();
			this.jdbc.update("insert into manual_payments (id, school_id, student_id, invoice_id, method, amount_minor, currency_code, received_on, "
					+ "recorded_by, recorded_at, status, verified_by, verified_at, verification_mode) select ?, school_id, student_id, id, 'CASH', "
					+ "1000, currency_code, current_date, ?, now(), 'VERIFIED', ?, now(), 'SECOND_PERSON' from invoices where id = ?", payment,
					this.personas.newUser("matrix-fee-recorder").userId(), issuer, invoice);
		}
		int year = java.time.LocalDate.now().getYear();
		long seq = this.jdbc.queryForObject("insert into receipt_sequences (school_id, receipt_year, last_no) values (?, ?, 1) "
				+ "on conflict (school_id, receipt_year) do update set last_no = receipt_sequences.last_no + 1 returning last_no", Long.class,
				f.schoolA(), year);
		UUID id = Ids.newId();
		this.jdbc.update("insert into receipts (id, school_id, receipt_year, receipt_seq, receipt_no, student_id, manual_payment_id, method, "
				+ "amount_minor, currency_code, allocated_minor, credit_minor, lines, content_sha256, issued_by, issued_at) "
				+ "select ?, school_id, ?, ?, ?, student_id, id, 'CASH', amount_minor, currency_code, 0, amount_minor, '[]'::jsonb, ?, ?, now() "
				+ "from manual_payments where id = ?", id, year, seq, "RCT-M-" + seq + "-" + id.toString().substring(28), "b".repeat(64), issuer,
				payment);
		return id;
	}

	List<Case> feePaymentCases() {
		List<Case> cases = new ArrayList<>();
		// school.fees.record, .verify and .void: among the personas only the platform administrator holds them (the bursar and the
		// finance manager are school roles none of them has); the other administrators of school A read fees but may not move money
		// (403), and so may not the campus administrator, teachers and students (403); everybody else finds no school (404)
		Name[] money = { PLATFORM_ADMIN };
		Name[] readers = SCHOOL_A_MANAGERS;
		Name[] noMoney = concat(new Name[] { COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A }, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		Name[] visible = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		java.util.function.Function<Fixture, String> base = (f) -> SCHOOLS + f.schoolA() + "/fees";
		String received = java.time.LocalDate.now().minusDays(1).toString();

		cases.add(school("GET manual fee payments", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/manual-payments";
		}, null, 200, readers, visible));
		cases.add(school("POST record a manual fee payment", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/manual-payments";
		}, (f) -> {
			UUID invoice = feeInvoiceFor(f, null, 10000);
			UUID student = this.jdbc.queryForObject("select student_id from invoices where id = ?", UUID.class, invoice);
			return Map.of("studentId", student, "invoiceId", invoice, "method", "CASH", "amountMinor", 1000, "receivedOn", received);
		}, 201, money, noMoney));
		cases.add(school("GET a manual fee payment", HttpMethod.GET, (f) -> base.apply(f) + "/manual-payments/" + feeManualPayment(f, "PENDING"),
				null, 200, readers, visible));
		cases.add(school("POST verify a manual fee payment (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/manual-payments/" + feeManualPayment(f, "PENDING") + "/verify", null, 200, money, noMoney));
		cases.add(school("POST reject a manual fee payment (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/manual-payments/" + feeManualPayment(f, "PENDING") + "/reject",
				(f) -> Map.of("reasonCode", "NOT_RECEIVED"), 200, money, noMoney));
		cases.add(school("POST void a manual fee payment (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/manual-payments/" + feeManualPayment(f, "VERIFIED") + "/void", (f) -> Map.of("reasonCode", "ERROR"), 200,
				money, noMoney));
		cases.add(school("GET fee receipts", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/receipts";
		}, null, 200, readers, visible));
		cases.add(school("GET a fee receipt", HttpMethod.GET,
				(f) -> base.apply(f) + "/receipts/" + feeReceiptOf(f, null, null, userOf(PLATFORM_ADMIN)), null, 200, readers, visible));
		// the PDF of a receipt is read by exactly those who read the receipt
		cases.add(school("GET the PDF of a fee receipt", HttpMethod.GET,
				(f) -> base.apply(f) + "/receipts/" + feeReceiptOf(f, null, null, userOf(PLATFORM_ADMIN)) + "/pdf", null, 200, readers, visible));
		cases.add(new Case("GET the PDF of one receipt of my child (the receipt's own readers)", HttpMethod.GET,
				(f) -> "/api/v1/me/fees/receipts/" + feeReceiptOf(f, null, userOf(STUDENT_A1), userOf(PLATFORM_ADMIN)) + "/pdf", null,
				allow(200, GUARDIAN_A1), 404));
		cases.add(school("GET the fee credit of a student", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/students/" + userOf(STUDENT_A1) + "/credit";
		}, null, 200, readers, visible));

		// guardians: everybody may ask and sees only what their own links give; one receipt of A1 is GUARDIAN_A1's alone
		cases.add(new Case("GET my children's receipts", HttpMethod.GET, (f) -> "/api/v1/me/fees/receipts", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET one receipt of my child (only an ACTIVE, unrestricted link with can_view_fees)", HttpMethod.GET,
				(f) -> "/api/v1/me/fees/receipts/" + feeReceiptOf(f, null, userOf(STUDENT_A1), userOf(PLATFORM_ADMIN)), null,
				allow(200, GUARDIAN_A1), 404));
		// paying a school invoice in the app goes through the payment core; the fees module decides that only GUARDIAN_A1 may pay
		// A1's invoice (a pending, restricted or revoked link, another family, staff and students: "nothing to pay here")
		cases.add(new Case("POST pay a school fee invoice of my child", HttpMethod.POST, (f) -> {
			ensureFees(f);
			paymentsProviderOn();
			this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'payments', 'SCHOOL', ?, true "
					+ "where not exists (select 1 from feature_overrides where feature_key = 'payments' and scope_type = 'SCHOOL' and school_id = ?)",
					f.schoolA(), f.schoolA());
			this.caches.getCache("school-configuration").clear();
			return "/api/v1/payments";
		}, (f) -> Map.of("payableType", "SCHOOL_INVOICE", "payableId", feeInvoiceFor(f, userOf(STUDENT_A1), 10000)), allow(201, GUARDIAN_A1),
				404));
		return cases;
	}

	/**
	 * A fresh student of school A with 5,000 of credit (cash above what was open, verified by somebody who is none of the personas),
	 * as the ledger writes it.
	 */
	private UUID feeCreditStudent(Fixture f) {
		UUID invoice = feeInvoiceFor(f, null, 1000);
		UUID student = this.jdbc.queryForObject("select student_id from invoices where id = ?", UUID.class, invoice);
		UUID manual = Ids.newId();
		this.jdbc.update("insert into manual_payments (id, school_id, student_id, method, amount_minor, currency_code, received_on, recorded_by, "
				+ "recorded_at, allow_credit, status, verified_by, verified_at, verification_mode) select ?, school_id, student_id, 'CASH', 5000, "
				+ "currency_code, current_date, ?, now(), true, 'VERIFIED', ?, now(), 'SECOND_PERSON' from invoices where id = ?", manual,
				this.personas.newUser("matrix-credit-recorder").userId(), this.personas.newUser("matrix-credit-verifier").userId(), invoice);
		this.jdbc.update("insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, manual_payment_id, "
				+ "created_at) select ?, school_id, student_id, currency_code, 5000, 'OVERPAYMENT', id, now() from manual_payments where id = ?",
				Ids.newId(), manual);
		return student;
	}

	/** A use of a fresh student's credit on a new invoice of school A, requested by somebody who is none of the personas. */
	private UUID feeCreditApplication(Fixture f, String status) {
		UUID student = feeCreditStudent(f);
		UUID invoice = feeInvoiceFor(f, student, 10000);
		UUID id = Ids.newId();
		this.jdbc.update("insert into fee_credit_applications (id, school_id, student_id, invoice_id, amount_minor, currency_code, requested_by, "
				+ "requested_at) select ?, school_id, student_id, id, 2000, currency_code, ?, now() from invoices where id = ?", id,
				this.personas.newUser("matrix-credit-requester").userId(), invoice);
		if (status.equals("APPLIED")) {
			this.jdbc.update("update fee_credit_applications set status = 'APPLIED', approved_by = ?, approved_at = now(), "
					+ "approval_mode = 'SECOND_PERSON' where id = ?", this.personas.newUser("matrix-credit-approver").userId(), id);
			this.jdbc.update("insert into payment_allocations (id, school_id, credit_application_id, invoice_id, amount_minor, allocated_at) "
					+ "select ?, school_id, id, invoice_id, amount_minor, now() from fee_credit_applications where id = ?", Ids.newId(), id);
			this.jdbc.update("insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_application_id, "
					+ "created_at) select ?, school_id, student_id, currency_code, -amount_minor, 'APPLIED', id, now() from fee_credit_applications "
					+ "where id = ?", Ids.newId(), id);
			this.jdbc.update("update invoices set amount_paid_minor = 2000, status = 'PARTIALLY_PAID' where id = ?", invoice);
		}
		return id;
	}

	/** A cash return of a fresh student's credit, recorded by somebody who is none of the personas. */
	private UUID feeCreditReturn(Fixture f, String status) {
		UUID student = feeCreditStudent(f);
		UUID id = Ids.newId();
		this.jdbc.update("insert into fee_credit_returns (id, school_id, student_id, method, amount_minor, currency_code, returned_on, recorded_by, "
				+ "recorded_at) select ?, school_id, student_id, 'CASH', 1000, currency_code, current_date, ?, now() from student_fee_credits "
				+ "where student_id = ? limit 1", id, this.personas.newUser("matrix-credit-return-recorder").userId(), student);
		if (status.equals("VERIFIED")) {
			this.jdbc.update("update fee_credit_returns set status = 'VERIFIED', verified_by = ?, verified_at = now(), "
					+ "verification_mode = 'SECOND_PERSON' where id = ?", this.personas.newUser("matrix-credit-return-verifier").userId(), id);
			this.jdbc.update("insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_return_id, "
					+ "created_at) select ?, school_id, student_id, currency_code, -amount_minor, 'RETURNED', id, now() from fee_credit_returns "
					+ "where id = ?", Ids.newId(), id);
		}
		return id;
	}

	List<Case> feeCreditCases() {
		List<Case> cases = new ArrayList<>();
		// the same split as the manual payments: among the personas only the platform administrator holds school.fees.record, .verify
		// and .void (and is never the maker of the fixtures, so always a second person); the other administrators of school A read
		// (school.fees.read) but move no money (403), and so may not the campus administrator, teachers and students (403); everybody
		// else finds no school (404)
		Name[] money = { PLATFORM_ADMIN };
		Name[] readers = SCHOOL_A_MANAGERS;
		Name[] noMoney = concat(new Name[] { COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A }, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		Name[] visible = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		java.util.function.Function<Fixture, String> base = (f) -> SCHOOLS + f.schoolA() + "/fees";
		String today = java.time.LocalDate.now().minusDays(1).toString();

		cases.add(school("GET fee credit applications", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/credit-applications";
		}, null, 200, readers, visible));
		cases.add(school("POST request a use of a student's fee credit", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/credit-applications";
		}, (f) -> {
			UUID student = feeCreditStudent(f);
			return Map.of("studentId", student, "invoiceId", feeInvoiceFor(f, student, 10000), "amountMinor", 1000);
		}, 201, money, noMoney));
		cases.add(school("GET a fee credit application", HttpMethod.GET,
				(f) -> base.apply(f) + "/credit-applications/" + feeCreditApplication(f, "PENDING"), null, 200, readers, visible));
		cases.add(school("POST approve a fee credit application (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/credit-applications/" + feeCreditApplication(f, "PENDING") + "/approve", null, 200, money, noMoney));
		cases.add(school("POST reject a fee credit application (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/credit-applications/" + feeCreditApplication(f, "PENDING") + "/reject",
				(f) -> Map.of("reasonCode", "WRONG_INVOICE"), 200, money, noMoney));
		cases.add(school("POST void a fee credit application (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/credit-applications/" + feeCreditApplication(f, "APPLIED") + "/void", (f) -> Map.of("reasonCode", "ERROR"),
				200, money, noMoney));

		cases.add(school("GET how many fee credit uses and returns wait", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/credit-pending-count";
		}, null, 200, readers, visible));

		cases.add(school("GET how many fee credit uses and returns wait", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/credit-pending-count";
		}, null, 200, readers, visible));

		cases.add(school("GET fee credit returns", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/credit-returns";
		}, null, 200, readers, visible));
		cases.add(school("POST record a return of a student's fee credit", HttpMethod.POST, (f) -> {
			ensureFees(f);
			return base.apply(f) + "/credit-returns";
		}, (f) -> Map.of("studentId", feeCreditStudent(f), "method", "BANK_TRANSFER", "amountMinor", 1000, "returnedOn", today, "reference",
				"MATRIX-1"), 201, money, noMoney));
		cases.add(school("GET a fee credit return", HttpMethod.GET, (f) -> base.apply(f) + "/credit-returns/" + feeCreditReturn(f, "PENDING"),
				null, 200, readers, visible));
		cases.add(school("POST verify a fee credit return (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/credit-returns/" + feeCreditReturn(f, "PENDING") + "/verify", null, 200, money, noMoney));
		cases.add(school("POST reject a fee credit return (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/credit-returns/" + feeCreditReturn(f, "PENDING") + "/reject",
				(f) -> Map.of("reasonCode", "NOT_RETURNED"), 200, money, noMoney));
		cases.add(school("POST void a fee credit return (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/credit-returns/" + feeCreditReturn(f, "VERIFIED") + "/void", (f) -> Map.of("reasonCode", "TRANSFER_FAILED"),
				200, money, noMoney));

		// guardians: everybody may ask and sees only what their own links give (GUARDIAN_A1 sees A1's credit if A1 has any)
		cases.add(new Case("GET my children's fee credit", HttpMethod.GET, (f) -> "/api/v1/me/fees/credits", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		return cases;
	}

	// ---- t3 fees: cash sessions (M31b) ------------------------------------------------------------------------

	/** The count the sign-off and reject cases decide (set by the url function of the case being run). */
	private volatile UUID cashCountLast;

	/** Closes whatever session the person still has open at school A, so that a case may open one (one open per cashier). */
	private void closeOpenCashSessions(Fixture f, UUID cashier) {
		for (UUID session : this.jdbc.queryForList("select id from cash_sessions where school_id = ? and cashier_id = ? and status = 'OPEN'",
				UUID.class, f.schoolA(), cashier)) {
			cashCount(session);
		}
	}

	/** A session of the cashier at school A with a float of 0, still open. */
	private UUID cashSession(Fixture f, UUID cashier) {
		ensureFees(f);
		closeOpenCashSessions(f, cashier);
		UUID id = Ids.newId();
		this.jdbc.update("insert into cash_sessions (id, school_id, cashier_id, currency_code, opening_float_minor, opened_at) "
				+ "select ?, s.id, ?, c.default_currency_code, 0, now() from schools s join countries c on c.code = s.country_code where s.id = ?",
				id, cashier, f.schoolA());
		return id;
	}

	/** Closes the session with a balanced count of its float and answers the count. */
	private UUID cashCount(UUID session) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into cash_session_counts (id, school_id, session_id, cashier_id, counted_by, attempt, expected_minor, "
				+ "counted_minor, counted_at) select ?, school_id, id, cashier_id, cashier_id, 1, opening_float_minor, opening_float_minor, now() from cash_sessions "
				+ "where id = ?", id, session);
		this.jdbc.update("update cash_sessions set status = 'CLOSED' where id = ?", session);
		return id;
	}

	/** A closed session of somebody who is none of the personas, waiting for its sign-off. */
	private UUID closedCashSession(Fixture f) {
		UUID session = cashSession(f, this.personas.newUser("matrix-cashier").userId());
		this.cashCountLast = cashCount(session);
		return session;
	}

	List<Case> feeCashSessionCases() {
		List<Case> cases = new ArrayList<>();
		// opening and counting need school.fees.record, signing off and rejecting school.fees.verify: the split of the manual payments
		Name[] money = { PLATFORM_ADMIN };
		Name[] readers = SCHOOL_A_MANAGERS;
		Name[] noMoney = concat(new Name[] { COUNTRY_ADMIN_ET, ORG_ADMIN, SCHOOL_ADMIN_A }, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		Name[] visible = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		java.util.function.Function<Fixture, String> base = (f) -> SCHOOLS + f.schoolA() + "/fees/cash-sessions";

		cases.add(school("GET fee cash sessions", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return base.apply(f);
		}, null, 200, readers, visible));
		cases.add(school("POST open a fee cash session", HttpMethod.POST, (f) -> {
			ensureFees(f);
			closeOpenCashSessions(f, userOf(PLATFORM_ADMIN));
			return base.apply(f);
		}, (f) -> Map.of("openingFloatMinor", 0), 201, money, noMoney));
		cases.add(school("GET a fee cash session", HttpMethod.GET, (f) -> base.apply(f) + "/" + closedCashSession(f), null, 200, readers,
				visible));
		cases.add(school("POST close a fee cash session (its cashier)", HttpMethod.POST,
				(f) -> base.apply(f) + "/" + cashSession(f, userOf(PLATFORM_ADMIN)) + "/close", (f) -> Map.of("countedMinor", 0), 200, money,
				noMoney));
		cases.add(school("POST close a fee cash session for its absent cashier", HttpMethod.POST,
				(f) -> base.apply(f) + "/" + cashSession(f, this.personas.newUser("matrix-absent-cashier").userId()) + "/close-for-cashier",
				(f) -> Map.of("countedMinor", 0, "absenceReasonCode", "CASHIER_UNAVAILABLE"), 200, money, noMoney));
		cases.add(school("POST sign off a fee cash session (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/" + closedCashSession(f) + "/sign-off", (f) -> Map.of("countId", this.cashCountLast), 200, money,
				noMoney));
		cases.add(school("POST reject a fee cash session (a second person)", HttpMethod.POST,
				(f) -> base.apply(f) + "/" + closedCashSession(f) + "/reject",
				(f) -> Map.of("countId", this.cashCountLast, "reasonCode", "RECOUNT_NEEDED"), 200, money, noMoney));
		return cases;
	}

	// ---- t1 quizzes (M18b) ------------------------------------------------------------------------------------

	private record QzState(UUID quiz, UUID assessment, UUID attempt, UUID trueFalse, UUID essay) {
	}

	/** The quiz made by the url function of the case being run (the body function of the same call reads it). */
	private volatile QzState qzLast;

	/**
	 * A quiz of class 8A (Mathematics) of school A with a true/false and an essay question, in the state asked: DRAFT, OPEN (given to
	 * the students, open another day) or CLOSED (closed, the column in GRADING); with no attempt of STUDENT_A1 or one IN_PROGRESS, SUBMITTED
	 * (the essay waits for a teacher) or GRADED. Fresh per call.
	 */
	private QzState qzQuiz(Fixture f, String quizState, String attemptState) {
		ensureGrading(f);
		UUID quiz = Ids.newId();
		UUID assessment = Ids.newId();
		UUID tf = Ids.newId();
		UUID essay = Ids.newId();
		boolean open = !quizState.equals("DRAFT");
		boolean closed = quizState.equals("CLOSED");
		this.jdbc.update("""
				insert into quizzes (id, owner_type, school_id, created_by, title, status, attempts_allowed, closes_at, published_at, closed_at)
				values (?, 'SCHOOL', ?, ?, 'Matrix quiz', ?, 3, case when ? then now() + interval '1 day' end, case when ? then now() end, case when ? then now() end)""",
				quiz, f.schoolA(), userOf(TEACHER_LEAD_A), open ? "PUBLISHED" : "DRAFT", open && !closed, open, closed);
		this.jdbc.update("""
				insert into assessments (id, school_id, class_id, subject_id, assessment_type, title, quiz_id, max_score, status, created_by)
				values (?, ?, ?, ?, 'QUIZ', 'Matrix quiz', ?, case when ? then 6 end, ?, ?)""", assessment, f.schoolA(), f.class8A(), f.subjectA(), quiz, open,
				closed ? "GRADING" : open ? "OPEN" : "DRAFT", userOf(TEACHER_LEAD_A));
		this.jdbc.update("""
				insert into quiz_questions (id, quiz_id, school_id, question_type, prompt, correct_answer, points, sort_order)
				values (?, ?, ?, 'TRUE_FALSE', 'Is it true?', '{"value":true}'::jsonb, 1, 0)""", tf, quiz, f.schoolA());
		this.jdbc.update("insert into quiz_questions (id, quiz_id, school_id, question_type, prompt, points, sort_order) values (?, ?, ?, 'ESSAY', 'Explain.', 5, 1)", essay,
				quiz, f.schoolA());
		UUID attempt = null;
		if (!attemptState.equals("NONE")) {
			attempt = Ids.newId();
			this.jdbc.update("""
					insert into quiz_attempts (id, school_id, quiz_id, student_id, assessment_id, attempt_number, status, shuffle_seed, started_at, submitted_at, score, max_score)
					values (?, ?, ?, ?, ?, 1, ?, 5, now(), case when ? then null else now() end, case when ? then 6 end, case when ? then 6 end)""", attempt, f.schoolA(), quiz,
					userOf(STUDENT_A1), assessment, attemptState, attemptState.equals("IN_PROGRESS"), attemptState.equals("GRADED"), !attemptState.equals("IN_PROGRESS"));
			if (!attemptState.equals("IN_PROGRESS")) {
				boolean graded = attemptState.equals("GRADED");
				this.jdbc.update("""
						insert into quiz_attempt_answers (attempt_id, question_id, school_id, answer, is_correct, points_awarded)
						values (?, ?, ?, '{"value":true}'::jsonb, true, 1)""", attempt, tf, f.schoolA());
				this.jdbc.update("""
						insert into quiz_attempt_answers (attempt_id, question_id, school_id, answer, points_awarded)
						values (?, ?, ?, '{"text":"An essay"}'::jsonb, case when ? then 5 end)""", attempt, essay, f.schoolA(), graded);
			}
		}
		QzState state = new QzState(quiz, assessment, attempt, tf, essay);
		this.qzLast = state;
		return state;
	}

	List<Case> quizCases() {
		List<Case> cases = new ArrayList<>();
		String cls = "/classes/";
		String quizzes = "/quizzes";
		Name[] graders = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A });
		Name[] student = { STUDENT_A1 };

		// --- staff (the gradebook's rules): the graders of class 8A; a student of the class 403; everybody else who is not a grader 404
		cases.add(school("GET quizzes of a class", HttpMethod.GET, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes;
		}, null, 200, graders, student));
		cases.add(school("POST quiz in a class", HttpMethod.POST, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes;
		}, (f) -> Map.of("title", "Matrix quiz", "subjectId", f.subjectA()), 201, graders, student));
		cases.add(school("GET quiz (with its keys)", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + qzQuiz(f, "OPEN", "NONE").quiz(), null,
				200, graders, student));
		cases.add(school("PATCH quiz", HttpMethod.PATCH, (f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + qzQuiz(f, "DRAFT", "NONE").quiz(),
				(f) -> Map.of("title", "Renamed"), 200, graders, student));
		cases.add(school("DELETE quiz", HttpMethod.DELETE, (f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + qzQuiz(f, "DRAFT", "NONE").quiz(), null, 204,
				graders, student));
		cases.add(school("PUT quiz questions", HttpMethod.PUT, (f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + qzQuiz(f, "DRAFT", "NONE").quiz() + "/questions",
				(f) -> Map.of("questions", List.of(Map.of("type", "TRUE_FALSE", "prompt", "Yes?", "points", 1, "key", Map.of("value", true)))), 200, graders, student));
		cases.add(school("POST open quiz", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + qzQuiz(f, "DRAFT", "NONE").quiz() + "/open", null,
				200, graders, student));
		cases.add(school("POST close quiz", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + qzQuiz(f, "OPEN", "NONE").quiz() + "/close", null,
				200, graders, student));
		cases.add(school("POST release quiz answers", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + qzQuiz(f, "CLOSED", "NONE").quiz() + "/release-answers", null, 200, graders, student));
		cases.add(school("GET attempts of a quiz", HttpMethod.GET,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + qzQuiz(f, "CLOSED", "SUBMITTED").quiz() + "/attempts", null, 200, graders, student));
		cases.add(school("GET attempt of a quiz (with the keys)", HttpMethod.GET, (f) -> {
			QzState s = qzQuiz(f, "CLOSED", "SUBMITTED");
			return SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + s.quiz() + "/attempts/" + s.attempt();
		}, null, 200, graders, student));
		cases.add(school("PUT grades of a quiz attempt", HttpMethod.PUT, (f) -> {
			QzState s = qzQuiz(f, "CLOSED", "SUBMITTED");
			return SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + s.quiz() + "/attempts/" + s.attempt() + "/grades";
		}, (f) -> Map.of("expectedVersion", 0, "grades", List.of(Map.of("questionId", this.qzLast.essay(), "pointsAwarded", 3))), 200, graders, student));
		cases.add(school("POST transfer quiz results to the gradebook", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + qzQuiz(f, "CLOSED", "GRADED").quiz() + "/results/transfer", null, 200, graders, student));
		cases.add(school("GET objectives of a quiz question", HttpMethod.GET, (f) -> {
			QzState s = qzQuiz(f, "DRAFT", "NONE");
			return SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + s.quiz() + "/questions/" + s.essay() + "/objectives";
		}, null, 200, graders, student));
		cases.add(school("PUT objectives of a quiz question", HttpMethod.PUT, (f) -> {
			ensureCurriculum(f);
			QzState s = qzQuiz(f, "DRAFT", "NONE");
			return SCHOOLS + f.schoolA() + cls + f.class8A() + quizzes + "/" + s.quiz() + "/questions/" + s.essay() + "/objectives";
		}, (f) -> Map.of("objectiveIds", List.of()), 200, graders, student));

		// --- the student and the guardians: the child (ACTIVE in the class) takes the quiz; a guardian reads, never answers; nobody else
		cases.add(new Case("GET quizzes of a child", HttpMethod.GET, (f) -> {
			qzQuiz(f, "OPEN", "NONE");
			return SCHOOLS + f.schoolA() + quizzes + "?studentId=" + userOf(STUDENT_A1);
		}, null, allow(200, STUDENT_A1, GUARDIAN_A1), 404));
		cases.add(new Case("POST start a quiz attempt", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + quizzes + "/" + qzQuiz(f, "OPEN", "NONE").quiz() + "/attempts",
				(f) -> Map.of("clientOpId", Ids.newId()), allow(201, STUDENT_A1), 404));
		cases.add(new Case("GET own quiz attempt (the paper)", HttpMethod.GET, (f) -> {
			QzState s = qzQuiz(f, "OPEN", "IN_PROGRESS");
			return SCHOOLS + f.schoolA() + quizzes + "/" + s.quiz() + "/attempts/" + s.attempt();
		}, null, allow(200, STUDENT_A1), 404));
		cases.add(new Case("PUT save answers of a quiz attempt", HttpMethod.PUT, (f) -> {
			QzState s = qzQuiz(f, "OPEN", "IN_PROGRESS");
			return SCHOOLS + f.schoolA() + quizzes + "/" + s.quiz() + "/attempts/" + s.attempt() + "/answers";
		}, (f) -> Map.of("clientOpId", Ids.newId(), "answers", List.of(Map.of("questionId", this.qzLast.trueFalse(), "answer", Map.of("value", true)))), allow(200, STUDENT_A1),
				404));
		cases.add(new Case("POST submit a quiz attempt", HttpMethod.POST, (f) -> {
			QzState s = qzQuiz(f, "OPEN", "IN_PROGRESS");
			return SCHOOLS + f.schoolA() + quizzes + "/" + s.quiz() + "/attempts/" + s.attempt() + "/submit";
		}, null, allow(200, STUDENT_A1), 404));
		// the review needs the quiz released and closed and its marks published: then the child and the child's guardian read it, nobody else
		cases.add(new Case("GET the released review of a child", HttpMethod.GET, (f) -> {
			QzState s = qzQuiz(f, "CLOSED", "GRADED");
			this.jdbc.update("update quizzes set answers_released_at = now() where id = ?", s.quiz());
			this.jdbc.update("update assessments set status = 'PUBLISHED', results_published_at = now() where id = ?", s.assessment());
			return SCHOOLS + f.schoolA() + quizzes + "/" + s.quiz() + "/review?studentId=" + userOf(STUDENT_A1);
		}, null, allow(200, STUDENT_A1, GUARDIAN_A1), 404));
		return cases;
	}

	// ---- t1 marklists (M40) ------------------------------------------------------------------------------------

	/** What a marklist case needs: a fresh class of school A with Mathematics, an ACTIVE plan, one marked assessment in it and a marklist. */
	private record GrMarklist(UUID cls, UUID plan, UUID component, UUID assessment, UUID marklist, UUID line) {
	}

	/** A fresh class (the lead, the Maths teacher, student A1) that has the fixture's subject. */
	private UUID grClass(Fixture f) {
		ensureGrading(f);
		UUID cls = freshClass(f);
		this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?) on conflict do nothing", cls, f.subjectA(), f.schoolA());
		return cls;
	}

	/** An ACTIVE plan with one component worth 100 in a fresh class. */
	private GrMarklist grPlan(Fixture f) {
		UUID cls = grClass(f);
		UUID plan = Ids.newId();
		UUID component = Ids.newId();
		this.jdbc.update("insert into assessment_plans (id, school_id, class_id, subject_id, academic_period_id, status, created_by) values (?, ?, ?, ?, ?, 'ACTIVE', ?)", plan,
				f.schoolA(), cls, f.subjectA(), grPeriod(f), userOf(TEACHER_LEAD_A));
		this.jdbc.update("""
				insert into assessment_plan_components (id, plan_id, school_id, name, component_type, weight_pct, max_score, sort_order)
				values (?, ?, ?, 'Exam', 'FINAL', 100, 100, 0)""", component, plan, f.schoolA());
		return new GrMarklist(cls, plan, component, null, null, null);
	}

	/**
	 * A marklist in the given status with its data in the state that status implies (DRAFT: a draft mark; SUBMITTED: final marks and
	 * lines; PUBLISHED: published assessment, mark and line). The school's approval setting is made as asked.
	 */
	private GrMarklist grMarklist(Fixture f, String status, boolean approvalRequired) {
		this.jdbc.update("delete from settings where key = 'grading.marklist_approval_required'");
		if (approvalRequired) {
			this.jdbc.update("insert into settings (key, scope_type, school_id, value) values ('grading.marklist_approval_required', 'SCHOOL', ?, 'true'::jsonb)", f.schoolA());
		}
		this.caches.getCache("school-configuration").clear();
		GrMarklist base = grPlan(f);
		boolean published = "PUBLISHED".equals(status);
		boolean submitted = "SUBMITTED".equals(status) || "APPROVED".equals(status);
		String kind = published ? "PUBLISHED" : submitted ? "FINAL" : "DRAFT";
		UUID assessment = Ids.newId();
		this.jdbc.update("""
				insert into assessments (id, school_id, class_id, subject_id, academic_period_id, assessment_type, title, max_score, status, results_published_at, created_by,
				                         assessment_plan_component_id)
				values (?, ?, ?, ?, ?, 'EXAM', 'Matrix exam', 100, ?, case when ? then now() end, ?, ?)""", assessment, f.schoolA(), base.cls(), f.subjectA(), grPeriod(f),
				published ? "PUBLISHED" : "GRADING", published, userOf(TEACHER_LEAD_A), base.component());
		this.jdbc.update("""
				insert into assessment_results (assessment_id, student_id, school_id, score, status, graded_by, graded_at)
				values (?, ?, ?, 70, ?, ?, now())""", assessment, userOf(STUDENT_A1), f.schoolA(), kind, userOf(TEACHER_LEAD_A));
		UUID marklist = Ids.newId();
		boolean stamped = submitted || published;
		this.jdbc.update("""
				insert into subject_marklists (id, school_id, class_id, subject_id, academic_period_id, assessment_plan_id, status, submitted_by, submitted_at, published_at)
				values (?, ?, ?, ?, ?, ?, ?, case when ? then cast(? as uuid) end, case when ? then now() end, case when ? then now() end)""", marklist, f.schoolA(), base.cls(),
				f.subjectA(), grPeriod(f), base.plan(), status, stamped, userOf(TEACHER_LEAD_A), stamped, published);
		UUID line = null;
		if (stamped) {
			line = Ids.newId();
			this.jdbc.update("""
					insert into period_grades (id, school_id, student_id, class_id, subject_id, academic_period_id, computed_score, status, published_at, marklist_id)
					values (?, ?, ?, ?, ?, ?, 70, ?, case when ? then now() end, ?)""", line, f.schoolA(), userOf(STUDENT_A1), base.cls(), f.subjectA(), grPeriod(f), kind, published,
					marklist);
		}
		return new GrMarklist(base.cls(), base.plan(), base.component(), assessment, marklist, line);
	}

	/** The URL of a pending amendment of the period score of A1 on a published marklist, requested by the lead. */
	private String grAmendment(Fixture f) {
		GrMarklist m = grMarklist(f, "PUBLISHED", false);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into result_amendment_requests (id, school_id, marklist_id, student_id, target_type, period_grade_id, new_score, reason_code, requested_by)
				values (?, ?, ?, ?, 'PERIOD_GRADE', ?, 60, 'OTHER', ?)""", id, f.schoolA(), m.marklist(), userOf(STUDENT_A1), m.line(), userOf(TEACHER_LEAD_A));
		return SCHOOLS + f.schoolA() + "/classes/" + m.cls() + "/marklists/" + m.marklist() + "/amendments/" + id;
	}

	/** A period result row of A1 in a fresh class whose marklist is published (so that publishing has something to release). */
	private GrMarklist grResults(Fixture f, String resultStatus) {
		GrMarklist m = grMarklist(f, "PUBLISHED", false);
		this.jdbc.update("""
				insert into period_results (school_id, student_id, class_id, academic_period_id, total_score, average_score, subjects_counted, status, published_at)
				values (?, ?, ?, ?, 70, 70, 1, ?, case when ? = 'PUBLISHED' then now() end)""", f.schoolA(), userOf(STUDENT_A1), m.cls(), grPeriod(f), resultStatus, resultStatus);
		return m;
	}

	List<Case> marklistCases() {
		List<Case> cases = new ArrayList<>();
		String cls = "/classes/";
		// who grades the subject of a fresh class: administrators with the grading permissions, its lead and its Maths teacher; a student of the class is 403
		Name[] graders = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A });
		Name[] student = { STUDENT_A1 };
		// who reads and runs the whole class (period results, ranks): the lead and the administrators, not a subject teacher
		Name[] runners = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A });
		Name[] notRunners = { TEACHER_SUBJECT_A, STUDENT_A1 };
		// who decides (school.grading.approve): the administrators; a teacher who passes the class check is 403
		Name[] approvers = SCHOOL_A_MANAGERS;
		Name[] notApprovers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1 };
		List<Map<String, Object>> oneComponent = List.of(Map.of("name", "Exam", "componentType", "FINAL", "weightPct", 100, "maxScore", 100));

		// --- plans
		cases.add(school("GET assessment plans of a class", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + cls + grClass(f) + "/assessment-plans", null, 200, graders, student));
		cases.add(school("POST assessment plan", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + cls + grClass(f) + "/assessment-plans",
				(f) -> Map.of("subjectId", f.subjectA(), "academicPeriodId", grPeriod(f), "components", oneComponent), 201, graders, student));
		cases.add(school("GET assessment plan", HttpMethod.GET, (f) -> {
			GrMarklist m = grPlan(f);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/assessment-plans/" + m.plan();
		}, null, 200, graders, student));
		cases.add(school("PUT assessment plan", HttpMethod.PUT, (f) -> {
			GrMarklist m = grPlan(f);
			this.jdbc.update("update assessment_plans set status = 'DRAFT' where id = ?", m.plan());
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/assessment-plans/" + m.plan();
		}, (f) -> Map.of("components", oneComponent), 200, graders, student));
		cases.add(school("POST activate an assessment plan", HttpMethod.POST, (f) -> {
			GrMarklist m = grPlan(f);
			this.jdbc.update("update assessment_plans set status = 'DRAFT' where id = ?", m.plan());
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/assessment-plans/" + m.plan() + "/activate";
		}, null, 200, graders, student));
		cases.add(school("DELETE assessment plan", HttpMethod.DELETE, (f) -> {
			GrMarklist m = grPlan(f);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/assessment-plans/" + m.plan();
		}, null, 204, graders, student));
		cases.add(school("PUT the component of an assessment", HttpMethod.PUT, (f) -> {
			GrMarklist m = grPlan(f);
			UUID assessment = Ids.newId();
			this.jdbc.update("""
					insert into assessments (id, school_id, class_id, subject_id, academic_period_id, assessment_type, title, max_score, status, created_by)
					values (?, ?, ?, ?, ?, 'EXAM', 'Matrix exam', 10, 'DRAFT', ?)""", assessment, f.schoolA(), m.cls(), f.subjectA(), grPeriod(f), userOf(TEACHER_LEAD_A));
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/assessments/" + assessment + "/component";
		}, (f) -> Map.of(), 200, graders, student));

		// --- marklists
		cases.add(school("GET marklists of a class", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + cls + grClass(f) + "/marklists", null, 200, graders, student));
		cases.add(school("POST open a marklist", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + cls + grPlan(f).cls() + "/marklists",
				(f) -> Map.of("subjectId", f.subjectA(), "academicPeriodId", grPeriod(f)), 201, graders, student));
		cases.add(school("GET marklist", HttpMethod.GET, (f) -> {
			GrMarklist m = grMarklist(f, "DRAFT", false);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist();
		}, null, 200, graders, student));
		cases.add(school("GET marklist statistics", HttpMethod.GET, (f) -> {
			GrMarklist m = grMarklist(f, "PUBLISHED", false);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist() + "/statistics";
		}, null, 200, graders, student));
		cases.add(school("GET marklist CSV", HttpMethod.GET, (f) -> {
			GrMarklist m = grMarklist(f, "PUBLISHED", false);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist() + "/report.csv";
		}, null, 200, graders, student));
		cases.add(school("POST submit a marklist", HttpMethod.POST, (f) -> {
			GrMarklist m = grMarklist(f, "DRAFT", false);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist() + "/submit";
		}, null, 200, graders, student));
		cases.add(school("POST approve a marklist (school.grading.approve)", HttpMethod.POST, (f) -> {
			GrMarklist m = grMarklist(f, "SUBMITTED", true);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist() + "/approve";
		}, null, 200, approvers, notApprovers));
		cases.add(school("POST reopen a marklist", HttpMethod.POST, (f) -> {
			GrMarklist m = grMarklist(f, "SUBMITTED", false);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist() + "/reopen";
		}, (f) -> Map.of("reasonCode", "CORRECTION"), 200, graders, student));
		cases.add(school("POST publish a marklist", HttpMethod.POST, (f) -> {
			GrMarklist m = grMarklist(f, "SUBMITTED", false);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist() + "/publish";
		}, null, 200, graders, student));
		cases.add(school("POST unpublish a marklist (managers only)", HttpMethod.POST, (f) -> {
			GrMarklist m = grMarklist(f, "PUBLISHED", false);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist() + "/unpublish";
		}, (f) -> Map.of("reasonCode", "OTHER"), 200, SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1 }));

		// --- amendments of a published marklist: the writers propose, the approvers decide
		cases.add(school("GET marklist amendments", HttpMethod.GET, (f) -> {
			GrMarklist m = grMarklist(f, "PUBLISHED", false);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist() + "/amendments";
		}, null, 200, graders, student));
		cases.add(school("POST propose an amendment", HttpMethod.POST, (f) -> {
			GrMarklist m = grMarklist(f, "PUBLISHED", false);
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/marklists/" + m.marklist() + "/amendments";
		}, (f) -> Map.of("studentId", userOf(STUDENT_A1), "target", "PERIOD_GRADE", "newScore", 60, "reasonCode", "OTHER"), 201, graders, student));
		cases.add(school("POST approve an amendment (school.grading.approve)", HttpMethod.POST, (f) -> grAmendment(f) + "/approve", null, 200, approvers, notApprovers));
		cases.add(school("POST reject an amendment (school.grading.approve)", HttpMethod.POST, (f) -> grAmendment(f) + "/reject", null, 200, approvers, notApprovers));

		// --- period results of a class and the rank: the staff who read the whole class; a subject teacher is 403
		cases.add(school("GET period results of a class", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + cls + grClass(f) + "/period-results?academicPeriodId=" + grPeriod(f), null, 200,
				runners, notRunners));
		cases.add(school("POST compute period results", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + cls + grClass(f) + "/period-results/compute",
				(f) -> Map.of("academicPeriodId", grPeriod(f)), 200, runners, notRunners));
		cases.add(school("PUT a period result (conduct, comment)", HttpMethod.PUT, (f) -> {
			GrMarklist m = grResults(f, "DRAFT");
			UUID result = this.jdbc.queryForObject("select id from period_results where class_id = ?", UUID.class, m.cls());
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/period-results/" + result;
		}, (f) -> Map.of("conductLabel", "Good"), 200, runners, notRunners));
		cases.add(school("POST publish period results", HttpMethod.POST, (f) -> {
			GrMarklist m = grResults(f, "DRAFT");
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/period-results/publish";
		}, (f) -> Map.of("academicPeriodId", grPeriod(f)), 200, runners, notRunners));
		cases.add(school("POST unpublish period results (managers only)", HttpMethod.POST, (f) -> {
			GrMarklist m = grResults(f, "PUBLISHED");
			return SCHOOLS + f.schoolA() + cls + m.cls() + "/period-results/unpublish";
		}, (f) -> Map.of("academicPeriodId", grPeriod(f), "reasonCode", "OTHER"), 200, SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A, STUDENT_A1 }));
		cases.add(school("GET period results CSV", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + cls + grClass(f) + "/period-results/report.csv?academicPeriodId=" + grPeriod(f), null,
				200, runners, notRunners));

		// --- what families read: the child and the child's guardians (ACTIVE, unrestricted, with academics); never staff, never another family
		cases.add(new Case("GET published period results of a child", HttpMethod.GET, (f) -> {
			ensureGrading(f);
			return SCHOOLS + f.schoolA() + "/grading/period-results?studentId=" + userOf(STUDENT_A1);
		}, null, allow(200, STUDENT_A1, GUARDIAN_A1), 404));
		return cases;
	}

	// ---- t2 lesson planning (M39) ------------------------------------------------------------------------------------

	private void ensureLessonPlans(Fixture f) {
		ensureTimetable(f);
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'lesson_planning', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'lesson_planning' and scope_type = 'SCHOOL' and school_id = ?)",
				f.schoolA(), f.schoolA());
		this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?) on conflict do nothing", f.class8A(), f.subjectA(),
				f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	private static String lessonPlanUrl(Fixture f, String rest) {
		return SCHOOLS + f.schoolA() + "/lesson-plans" + rest;
	}

	private String yearDay(Fixture f) {
		return this.jdbc.queryForObject("select (starts_on + 1)::text from academic_years where id = ?", String.class, f.yearA());
	}

	/** A daily plan of the lead teacher of 8A, fresh per call: DRAFT, or SUBMITTED with its revision. */
	private UUID lessonPlan(Fixture f, boolean submitted) {
		ensureLessonPlans(f);
		UUID id = Ids.newId();
		String content = "{\"objectives\":\"Matrix\",\"lesson_content\":\"Matrix\",\"assessment\":\"Matrix\",\"activities\":[{\"description\":\"Matrix\"}]}";
		this.jdbc.update("""
				insert into lesson_plans (id, school_id, plan_level, template_id, owner_id, class_id, subject_id, academic_year_id, plan_date, title,
				                          content, status, submitted_at, first_submitted_at)
				select ?, ?, 'DAILY', t.id, ?, ?, ?, ?, cast(? as date), 'Matrix plan', cast(? as jsonb), ?, case when ? then now() end,
				       case when ? then now() end
				from lesson_plan_templates t where t.code = 'SAMPLE_DAILY' and t.school_id is null""", id, f.schoolA(), userOf(TEACHER_LEAD_A), f.class8A(),
				f.subjectA(), f.yearA(), yearDay(f), content, submitted ? "SUBMITTED" : "DRAFT", submitted, submitted);
		if (submitted) {
			this.jdbc.update("""
					insert into lesson_plan_revisions (lesson_plan_id, school_id, revision, title, content, created_by)
					values (?, ?, 1, 'Matrix plan', cast(? as jsonb), ?)""", id, f.schoolA(), content, userOf(TEACHER_LEAD_A));
		}
		return id;
	}

	private UUID schoolLessonTemplate(Fixture f) {
		ensureLessonPlans(f);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into lesson_plan_templates (id, school_id, code, plan_level, name_i18n, source, fields, is_active)
				values (?, ?, ?, 'ANNUAL', '{"en":"Matrix"}', 'SCHOOL',
				        '[{"key":"a","type":"TEXT","required":false,"maxLength":10,"label":{"en":"A"}}]', false)""", id, f.schoolA(),
				"MATRIX_" + id.toString().replace("-", "").toUpperCase());
		return id;
	}

	/** An education system of its own, so that a platform template made here is never another test's default. */
	private UUID lessonPlanSystem(Fixture f) {
		UUID system = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) select ?, country_code, ?, 'Matrix system' from schools where id = ?",
				system, "MXLP_" + system.toString().replace("-", "").toUpperCase(), f.schoolA());
		return system;
	}

	private Map<String, Object> lessonTemplateBody() {
		return Map.of("code", "MATRIX_" + Ids.newId().toString().replace("-", "").toUpperCase(), "planLevel", "ANNUAL", "name", Map.of("en", "Matrix"),
				"fields", List.of(Map.of("key", "goal", "type", "TEXT", "label", Map.of("en", "Goal"))));
	}

	private UUID lessonReviewer(Fixture f) {
		ensureLessonPlans(f);
		UUID teacher = this.personas.newTeacher(f.schoolA(), "matrix-reviewer");
		UUID id = Ids.newId();
		this.jdbc.update("insert into lesson_plan_reviewers (id, school_id, user_id) values (?, ?, ?)", id, f.schoolA(), teacher);
		return id;
	}

	List<Case> lessonPlanCases() {
		List<Case> cases = new ArrayList<>();
		Name[] managers = SCHOOL_A_MANAGERS;
		// staff of the school and the holders of a lesson-plan permission; everybody else (students, guardians, the campus
		// administrator, other schools) gets 404
		Name[] staff = concat(managers, SCHOOL_A_TEACHERS);
		Name[] author = { TEACHER_LEAD_A };
		// who reads the lead's plan of class 8A: the author and the holders of the review permission
		Name[] readers = concat(managers, author);
		Map<Name, Integer> authorOnly = merge(allow(200, author), allow(403, managers));

		cases.add(new Case("GET lesson plan capabilities", HttpMethod.GET, (f) -> {
			ensureLessonPlans(f);
			return lessonPlanUrl(f, "/capabilities");
		}, null, allow(200, staff), 404));
		cases.add(new Case("GET lesson plans", HttpMethod.GET, (f) -> {
			ensureLessonPlans(f);
			return lessonPlanUrl(f, "");
		}, null, allow(200, staff), 404));
		cases.add(new Case("POST lesson plan", HttpMethod.POST, (f) -> {
			ensureLessonPlans(f);
			return lessonPlanUrl(f, "");
		}, (f) -> Map.of("planLevel", "DAILY", "classId", f.class8A(), "subjectId", f.subjectA(), "title", "Matrix", "planDate", yearDay(f)),
				merge(allow(201, TEACHER_LEAD_A, TEACHER_SUBJECT_A), allow(403, concat(managers, new Name[] { TEACHER_OTHER_A }))), 404));
		cases.add(new Case("POST lesson plan week", HttpMethod.POST, (f) -> {
			ensureLessonPlans(f);
			return lessonPlanUrl(f, "/week");
		}, (f) -> Map.of("weekStart", "2020-01-06"), merge(allow(200, SCHOOL_A_TEACHERS), allow(403, managers)), 404));
		cases.add(new Case("GET lesson plan", HttpMethod.GET, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, true)), null, allow(200, readers), 404));
		cases.add(new Case("PATCH lesson plan", HttpMethod.PATCH, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, false)),
				(f) -> Map.of("version", 0, "title", "Renamed"), authorOnly, 404));
		cases.add(new Case("DELETE lesson plan", HttpMethod.DELETE, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, false)), null,
				merge(allow(204, author), allow(403, managers)), 404));
		cases.add(new Case("POST submit lesson plan", HttpMethod.POST, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, false) + "/submit"), null,
				authorOnly, 404));
		cases.add(new Case("POST review lesson plan", HttpMethod.POST, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, true) + "/review"),
				(f) -> Map.of("revision", 1, "decision", "APPROVED"), merge(allow(200, managers), allow(403, author)), 404));
		cases.add(new Case("POST archive lesson plan", HttpMethod.POST, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, false) + "/archive"), null,
				authorOnly, 404));
		cases.add(new Case("GET lesson plan revision", HttpMethod.GET, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, true) + "/revisions/1"), null,
				allow(200, readers), 404));
		cases.add(new Case("GET lesson plan objectives", HttpMethod.GET, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, true) + "/objectives"), null,
				allow(200, readers), 404));
		cases.add(new Case("PUT lesson plan objectives", HttpMethod.PUT, (f) -> {
			ensureCurriculum(f);
			return lessonPlanUrl(f, "/" + lessonPlan(f, false) + "/objectives");
		}, (f) -> Map.of("objectiveIds", List.of()), authorOnly, 404));
		cases.add(new Case("PUT lesson plan resources", HttpMethod.PUT, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, false) + "/resources"),
				(f) -> Map.of("resourceIds", List.of()), authorOnly, 404));

		cases.add(new Case("GET lesson plan templates", HttpMethod.GET, (f) -> {
			ensureLessonPlans(f);
			return SCHOOLS + f.schoolA() + "/lesson-plan-templates";
		}, null, allow(200, staff), 404));
		cases.add(new Case("POST lesson plan template", HttpMethod.POST, (f) -> {
			ensureLessonPlans(f);
			return SCHOOLS + f.schoolA() + "/lesson-plan-templates";
		}, (f) -> lessonTemplateBody(), merge(allow(201, managers), allow(403, SCHOOL_A_TEACHERS)), 404));
		cases.add(new Case("PUT lesson plan template active", HttpMethod.PUT,
				(f) -> SCHOOLS + f.schoolA() + "/lesson-plan-templates/" + schoolLessonTemplate(f) + "/active", (f) -> Map.of("active", false),
				merge(allow(200, managers), allow(403, SCHOOL_A_TEACHERS)), 404));
		cases.add(new Case("GET lesson plan reviewers", HttpMethod.GET, (f) -> {
			ensureLessonPlans(f);
			return SCHOOLS + f.schoolA() + "/lesson-plan-reviewers";
		}, null, merge(allow(200, managers), allow(403, SCHOOL_A_TEACHERS)), 404));
		cases.add(new Case("POST lesson plan reviewer", HttpMethod.POST, (f) -> {
			ensureLessonPlans(f);
			return SCHOOLS + f.schoolA() + "/lesson-plan-reviewers";
		}, (f) -> Map.of("userId", this.personas.newTeacher(f.schoolA(), "matrix-head")),
				merge(allow(201, managers), allow(403, SCHOOL_A_TEACHERS)), 404));
		cases.add(new Case("DELETE lesson plan reviewer", HttpMethod.DELETE,
				(f) -> SCHOOLS + f.schoolA() + "/lesson-plan-reviewers/" + lessonReviewer(f), null,
				merge(allow(204, managers), allow(403, SCHOOL_A_TEACHERS)), 404));

		// the platform's formats
		cases.add(new Case("GET platform lesson plan templates", HttpMethod.GET, (f) -> PLATFORM + "/lesson-plan-templates", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST platform lesson plan template", HttpMethod.POST, (f) -> PLATFORM + "/lesson-plan-templates", (f) -> {
			Map<String, Object> body = new java.util.HashMap<>(lessonTemplateBody());
			body.put("source", "PLATFORM");
			body.put("educationSystemId", lessonPlanSystem(f));
			return body;
		}, allow(201, PLATFORM_ADMIN)));
		cases.add(new Case("PUT platform lesson plan template active", HttpMethod.PUT, (f) -> {
			UUID id = Ids.newId();
			this.jdbc.update("""
					insert into lesson_plan_templates (id, education_system_id, code, plan_level, name_i18n, source, fields)
					values (?, ?, ?, 'ANNUAL', '{"en":"Matrix"}', 'PLATFORM',
					        '[{"key":"a","type":"TEXT","required":false,"maxLength":10,"label":{"en":"A"}}]')""", id, lessonPlanSystem(f),
					"MATRIX_" + id.toString().replace("-", "").toUpperCase());
			return PLATFORM + "/lesson-plan-templates/" + id + "/active";
		}, (f) -> Map.of("active", false), allow(200, PLATFORM_ADMIN)));
		return cases;
	}

	// ---- t1 exams (M42) ------------------------------------------------------------------------------------

	private static final String EXAM_DEVICE = "matrix-device-key-0000001";

	/** Exams need grading and their own flag; both are removed with the other feature overrides after the run. */
	private void ensureExams(Fixture f) {
		ensureGrading(f);
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'exams', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'exams' and scope_type = 'SCHOOL' and school_id = ?)", f.schoolA(),
				f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	private record MxBank(UUID bank, UUID question) {
	}

	/** A bank of the lead shared with the school (or, school null, a platform bank) with one question in the asked status; fresh per call. */
	private MxBank mxBank(Fixture f, boolean platform, String status) {
		ensureExams(f);
		UUID bank = Ids.newId();
		UUID question = Ids.newId();
		UUID owner = userOf(platform ? PLATFORM_ADMIN : TEACHER_LEAD_A);
		UUID school = platform ? null : f.schoolA();
		this.jdbc.update("insert into question_banks (id, school_id, owner_id, name, visibility) values (?, ?, ?, 'Matrix bank', 'SCHOOL')", bank, school, owner);
		this.jdbc.update("""
				insert into bank_questions (id, bank_id, school_id, question_type, prompt, correct_answer, status, approved_by, approved_at, created_by, updated_by)
				values (?, ?, ?, 'TRUE_FALSE', 'Is it true?', '{"value":true}'::jsonb, ?, case when ? then cast(? as uuid) end, case when ? then now() end, ?, ?)""",
				question, bank, school, status, status.equals("APPROVED"), owner, status.equals("APPROVED"), owner, owner);
		return new MxBank(bank, question);
	}

	private record MxExam(UUID quiz, UUID sitting, UUID attempt, UUID trueFalse) {
	}

	private volatile MxExam mxLast;

	private static String examDigest(UUID sitting, String value) {
		try {
			return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
				.digest((sitting + "\n" + value).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		}
		catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * A quiz of class 8A written by the lead with a sitting: PENDING (opens tomorrow) or OPEN (opened an hour ago); with no attempt of
	 * STUDENT_A1 or one IN_PROGRESS or SUBMITTED (its essay waits). Fresh per call.
	 */
	private MxExam mxExam(Fixture f, String sittingState, String attemptState) {
		ensureExams(f);
		boolean pending = sittingState.equals("PENDING");
		QzState quiz = qzQuiz(f, "OPEN", "NONE");
		UUID sitting = Ids.newId();
		this.jdbc.update("""
				insert into exam_sittings (id, school_id, class_id, assessment_id, quiz_id, opens_at, closes_at, duration_s, created_by)
				values (?, ?, ?, ?, ?, now() + cast(? as interval), now() + interval '2 days', 3600, ?)""", sitting, f.schoolA(), f.class8A(), quiz.assessment(), quiz.quiz(),
				pending ? "1 day" : "-1 hour", userOf(TEACHER_LEAD_A));
		UUID attempt = null;
		if (!attemptState.equals("NONE")) {
			attempt = Ids.newId();
			boolean done = attemptState.equals("SUBMITTED");
			this.jdbc.update("""
					insert into quiz_attempts (id, school_id, quiz_id, student_id, assessment_id, attempt_number, status, shuffle_seed, started_at, deadline_at, submitted_at,
					                           exam_sitting_id, device_hash)
					values (?, ?, ?, ?, ?, 1, ?, 5, now(), now() + interval '1 hour', case when ? then now() end, ?, ?)""", attempt, f.schoolA(), quiz.quiz(), userOf(STUDENT_A1),
					quiz.assessment(), attemptState, done, sitting, examDigest(sitting, EXAM_DEVICE));
			if (done) {
				this.jdbc.update("insert into quiz_attempt_answers (attempt_id, question_id, school_id, answer) values (?, ?, ?, '{\"text\":\"An essay\"}'::jsonb)", attempt,
						quiz.essay(), f.schoolA());
			}
		}
		MxExam exam = new MxExam(quiz.quiz(), sitting, attempt, quiz.trueFalse());
		this.mxLast = exam;
		return exam;
	}

	private static Map<String, Object> examSchedule() {
		return Map.of("opensAt", java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString(), "closesAt",
				java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString(), "durationMinutes", 30);
	}

	List<Case> examCases() {
		List<Case> cases = new ArrayList<>();
		Map<String, Object> aQuestion = Map.of("type", "TRUE_FALSE", "prompt", "Yes?", "points", 1, "key", Map.of("value", true));
		// the school's banks: its teachers and exam managers; other members (the campus administrator, students) 403; everybody else 404
		Name[] staff = concat(SCHOOL_A_MANAGERS, SCHOOL_A_TEACHERS);
		Name[] members = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_STUDENTS);
		// a SCHOOL bank of the lead is changed by the lead and the exam managers only
		Name[] writers = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A });
		Name[] readOnly = concat(members, new Name[] { TEACHER_SUBJECT_A, TEACHER_OTHER_A });
		String root = "/question-banks";
		Function<Fixture, String> bankUrl = (f) -> SCHOOLS + f.schoolA() + root + "/" + mxBank(f, false, "DRAFT").bank();
		java.util.function.BiFunction<Fixture, String, String> questionUrl = (f, status) -> {
			MxBank b = mxBank(f, false, status);
			return SCHOOLS + f.schoolA() + root + "/" + b.bank() + "/questions/" + b.question();
		};
		cases.add(school("GET question banks", HttpMethod.GET, (f) -> {
			ensureExams(f);
			return SCHOOLS + f.schoolA() + root;
		}, null, 200, staff, members));
		cases.add(school("POST question bank", HttpMethod.POST, (f) -> {
			ensureExams(f);
			return SCHOOLS + f.schoolA() + root;
		}, (f) -> Map.of("name", "Matrix " + Ids.newId()), 201, staff, members));
		cases.add(school("GET question bank", HttpMethod.GET, bankUrl, null, 200, staff, members));
		cases.add(school("PATCH question bank", HttpMethod.PATCH, bankUrl, (f) -> Map.of("name", "Renamed"), 200, writers, readOnly));
		cases.add(school("POST copy a platform question bank", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + root + "/" + mxBank(f, true, "APPROVED").bank() + "/copy",
				(f) -> Map.of(), 201, staff, members));
		cases.add(school("GET bank questions", HttpMethod.GET, (f) -> bankUrl.apply(f) + "/questions", null, 200, staff, members));
		cases.add(school("POST bank question", HttpMethod.POST, (f) -> bankUrl.apply(f) + "/questions", (f) -> aQuestion, 201, writers, readOnly));
		cases.add(school("GET bank question (with its key)", HttpMethod.GET, (f) -> questionUrl.apply(f, "APPROVED"), null, 200, staff, members));
		cases.add(school("PUT bank question", HttpMethod.PUT, (f) -> questionUrl.apply(f, "DRAFT"), (f) -> Map.of("expectedVersion", 1, "question", aQuestion), 200, writers,
				readOnly));
		cases.add(school("POST approve bank questions", HttpMethod.POST, (f) -> {
			MxBank b = mxBank(f, false, "DRAFT");
			this.mxApprove = b.question();
			return SCHOOLS + f.schoolA() + root + "/" + b.bank() + "/questions/approve";
		}, (f) -> Map.of("questions", List.of(Map.of("questionId", this.mxApprove, "expectedVersion", 1))), 200, writers, readOnly));
		cases.add(school("POST retire a bank question", HttpMethod.POST, (f) -> questionUrl.apply(f, "DRAFT") + "/retire", null, 200, writers, readOnly));
		cases.add(school("POST import bank questions", HttpMethod.POST, (f) -> bankUrl.apply(f) + "/import",
				(f) -> Map.of("csv", "type,prompt,answer\nTRUE_FALSE,Yes?,true\n"), 200, writers, readOnly));
		cases.add(school("GET objectives of a bank question", HttpMethod.GET, (f) -> questionUrl.apply(f, "DRAFT") + "/objectives", null, 200, staff, members));
		cases.add(school("PUT objectives of a bank question", HttpMethod.PUT, (f) -> {
			ensureCurriculum(f);
			return questionUrl.apply(f, "DRAFT") + "/objectives";
		}, (f) -> Map.of("objectiveIds", List.of()), 200, writers, readOnly));

		// the platform banks: platform.questionbank.manage (platform administrators only)
		String platform = PLATFORM + "/question-banks";
		Name[] platformOnly = { PLATFORM_ADMIN };
		Function<Fixture, String> platformBank = (f) -> platform + "/" + mxBank(f, true, "DRAFT").bank();
		Function<Fixture, String> platformQuestion = (f) -> {
			MxBank b = mxBank(f, true, "DRAFT");
			return platform + "/" + b.bank() + "/questions/" + b.question();
		};
		cases.add(new Case("GET platform question banks", HttpMethod.GET, (f) -> platform, null, allow(200, platformOnly)));
		cases.add(new Case("POST platform question bank", HttpMethod.POST, (f) -> platform, (f) -> Map.of("name", "Matrix " + Ids.newId()), allow(201, platformOnly)));
		cases.add(new Case("PATCH platform question bank", HttpMethod.PATCH, platformBank, (f) -> Map.of("name", "Renamed"), allow(200, platformOnly)));
		cases.add(new Case("GET platform bank questions", HttpMethod.GET, (f) -> platformBank.apply(f) + "/questions", null, allow(200, platformOnly)));
		cases.add(new Case("POST platform bank question", HttpMethod.POST, (f) -> platformBank.apply(f) + "/questions", (f) -> aQuestion, allow(201, platformOnly)));
		cases.add(new Case("GET platform bank question", HttpMethod.GET, platformQuestion, null, allow(200, platformOnly)));
		cases.add(new Case("PUT platform bank question", HttpMethod.PUT, platformQuestion, (f) -> Map.of("expectedVersion", 1, "question", aQuestion),
				allow(200, platformOnly)));
		cases.add(new Case("POST approve platform bank questions", HttpMethod.POST, (f) -> {
			MxBank b = mxBank(f, true, "DRAFT");
			this.mxApprove = b.question();
			return platform + "/" + b.bank() + "/questions/approve";
		}, (f) -> Map.of("questions", List.of(Map.of("questionId", this.mxApprove, "expectedVersion", 1))), allow(200, platformOnly)));
		cases.add(new Case("POST retire a platform bank question", HttpMethod.POST, (f) -> platformQuestion.apply(f) + "/retire", null, allow(200, platformOnly)));
		cases.add(new Case("POST import platform bank questions", HttpMethod.POST, (f) -> platformBank.apply(f) + "/import",
				(f) -> Map.of("csv", "type,prompt,answer\nTRUE_FALSE,Yes?,true\n"), allow(200, platformOnly)));
		cases.add(new Case("GET objectives of a platform bank question", HttpMethod.GET, (f) -> platformQuestion.apply(f) + "/objectives", null, allow(200, platformOnly)));
		cases.add(new Case("PUT objectives of a platform bank question", HttpMethod.PUT, (f) -> {
			ensureCurriculum(f);
			return platformQuestion.apply(f) + "/objectives";
		}, (f) -> Map.of("objectiveIds", List.of()), allow(200, platformOnly)));

		// composing and sittings: the graders of class 8A, and for a change the quiz's creator or lead and the exam managers
		String quizzes = "/classes/";
		Function<Fixture, String> quizRoot = (f) -> SCHOOLS + f.schoolA() + quizzes + f.class8A() + "/quizzes/";
		Name[] graders = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A, TEACHER_SUBJECT_A });
		Name[] student = { STUDENT_A1 };
		Name[] managers = writers;
		cases.add(school("POST compose a quiz from banks", HttpMethod.POST, (f) -> {
			this.mxApprove = mxBank(f, false, "APPROVED").question();
			return quizRoot.apply(f) + qzQuiz(f, "DRAFT", "NONE").quiz() + "/questions/from-bank";
		}, (f) -> Map.of("questionIds", List.of(this.mxApprove)), 200, graders, student));
		cases.add(school("POST schedule an exam sitting", HttpMethod.POST, (f) -> {
			ensureExams(f);
			return quizRoot.apply(f) + qzQuiz(f, "DRAFT", "NONE").quiz() + "/sitting";
		}, (f) -> examSchedule(), 201, managers, new Name[] { TEACHER_SUBJECT_A, STUDENT_A1 }));
		cases.add(school("GET exam quiz capabilities", HttpMethod.GET, (f) -> quizRoot.apply(f) + mxExam(f, "OPEN", "NONE").quiz() + "/sitting/capabilities", null, 200, graders,
				student));
		cases.add(school("GET exam sitting", HttpMethod.GET, (f) -> quizRoot.apply(f) + mxExam(f, "OPEN", "NONE").quiz() + "/sitting", null, 200, graders, student));
		// before it opens the quiz does not exist for the subject teacher who did not write it (404, not 403)
		Function<Fixture, String> pending = (f) -> quizRoot.apply(f) + mxExam(f, "PENDING", "NONE").quiz() + "/sitting";
		cases.add(school("PUT exam sitting", HttpMethod.PUT, pending, (f) -> examSchedule(), 200, managers, student));
		cases.add(school("POST cancel exam sitting", HttpMethod.POST, (f) -> pending.apply(f) + "/cancel", null, 204, managers, student));
		cases.add(school("POST exam access code", HttpMethod.POST, (f) -> pending.apply(f) + "/access-code", null, 201, managers, student));
		cases.add(school("DELETE exam access code", HttpMethod.DELETE, (f) -> pending.apply(f) + "/access-code", null, 204, managers, student));
		cases.add(school("GET exam accommodations", HttpMethod.GET, (f) -> pending.apply(f) + "/accommodations", null, 200, managers, student));
		cases.add(school("PUT exam accommodation", HttpMethod.PUT, (f) -> pending.apply(f) + "/accommodations/" + userOf(STUDENT_A1),
				(f) -> Map.of("extraTimePct", 25, "reasonCode", "OTHER"), 200, managers, student));
		cases.add(school("DELETE exam accommodation", HttpMethod.DELETE, (f) -> pending.apply(f) + "/accommodations/" + userOf(STUDENT_A1), null, 204, managers, student));
		cases.add(school("GET exam live status", HttpMethod.GET, (f) -> quizRoot.apply(f) + mxExam(f, "OPEN", "IN_PROGRESS").quiz() + "/sitting/status", null, 200, graders,
				student));
		cases.add(school("GET exam signal timeline", HttpMethod.GET, (f) -> {
			MxExam x = mxExam(f, "OPEN", "IN_PROGRESS");
			return quizRoot.apply(f) + x.quiz() + "/sitting/attempts/" + x.attempt() + "/signals";
		}, null, 200, graders, student));
		cases.add(school("GET exam grading queue", HttpMethod.GET, (f) -> quizRoot.apply(f) + mxExam(f, "OPEN", "SUBMITTED").quiz() + "/sitting/grading-queue", null, 200,
				graders, student));

		// booleans about the caller only: the school's members and administrators (guardians have no exam door)
		cases.add(new Case("GET exam capabilities", HttpMethod.GET, (f) -> {
			ensureExams(f);
			return SCHOOLS + f.schoolA() + "/exams/capabilities";
		}, null, allow(200, concat(READERS_OF_SCHOOL_A, SCHOOL_A_MEMBERS)), 404));

		// sitting an exam: the student themself, ACTIVE in the class; never staff or a guardian
		cases.add(new Case("GET my exams", HttpMethod.GET, (f) -> {
			mxExam(f, "OPEN", "NONE");
			return SCHOOLS + f.schoolA() + "/exams";
		}, null, allow(200, SCHOOL_A_STUDENTS), 404));
		cases.add(new Case("POST start an exam", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/exams/" + mxExam(f, "OPEN", "NONE").sitting() + "/start",
				(f) -> Map.of("deviceKey", EXAM_DEVICE), allow(200, STUDENT_A1), 404));
		cases.add(new Case("POST a page of an exam paper", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/exams/" + mxExam(f, "OPEN", "IN_PROGRESS").sitting() + "/paper",
				(f) -> Map.of("deviceKey", EXAM_DEVICE, "page", 0), allow(200, STUDENT_A1), 404));
		cases.add(new Case("PUT save exam answers", HttpMethod.PUT, (f) -> SCHOOLS + f.schoolA() + "/exams/" + mxExam(f, "OPEN", "IN_PROGRESS").sitting() + "/answers",
				(f) -> Map.of("deviceKey", EXAM_DEVICE, "sequence", 1, "answers", List.of(Map.of("questionId", this.mxLast.trueFalse(), "answer", Map.of("value", true)))),
				allow(200, STUDENT_A1), 404));
		cases.add(new Case("POST submit an exam", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/exams/" + mxExam(f, "OPEN", "IN_PROGRESS").sitting() + "/submit",
				(f) -> Map.of("deviceKey", EXAM_DEVICE), allow(200, STUDENT_A1), 404));
		cases.add(new Case("POST report exam signals", HttpMethod.POST, (f) -> SCHOOLS + f.schoolA() + "/exams/" + mxExam(f, "OPEN", "IN_PROGRESS").sitting() + "/signals",
				(f) -> Map.of("deviceKey", EXAM_DEVICE, "signals", List.of(Map.of("type", "FOCUS_LOST"))), allow(204, STUDENT_A1), 404));
		return cases;
	}

	private volatile UUID mxApprove;

	// ---- t1 report cards (M41): issued documents -------------------------------------------------------------------------------

	/** Report cards are part of SCHOOL_BASIC and up and ship off: school A gets that plan and the flag (removed after the case). */
	private void ensureReportCards(Fixture f) {
		boolean has = this.jdbc.queryForObject("select exists (select 1 from subscriptions where school_id = ? and status = 'ACTIVE')", Boolean.class,
				f.schoolA());
		if (!has) {
			this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
					+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", f.schoolA());
			this.portfolioPlanAdded = true;
		}
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) select 'reportcards', 'SCHOOL', ?, true "
				+ "where not exists (select 1 from feature_overrides where feature_key = 'reportcards' and scope_type = 'SCHOOL' and school_id = ?)",
				f.schoolA(), f.schoolA());
		this.caches.getCache("school-configuration").clear();
	}

	private static String documentsUrl(Fixture f, String rest) {
		return SCHOOLS + f.schoolA() + "/documents" + rest;
	}

	/** A report card of a fresh student of 8A, waiting for its signature or issued (without a file), prepared by nobody a case calls. */
	private UUID schoolDocument(Fixture f, boolean issued) {
		UUID period = grPeriod(f);
		ensureReportCards(f);
		UUID preparer = this.personas.newTeacher(f.schoolA(), "matrix-preparer");
		UUID student = this.personas.newStudent(f.schoolA(), "matrix-document");
		UUID id = Ids.newId();
		String snapshot = """
				{"schema":1,"documentType":"REPORT_CARD","templateCode":"GENERIC_REPORT_CARD","templateVersion":1,"language":"en",
				 "calendar":"GREGORIAN","authority":[],"school":{"name":"Matrix","areas":[]},"student":{"name":"Matrix"},
				 "preparedOn":"01/01/2026","preparedByName":"Matrix","years":[{"academicYearId":"%s","yearLabel":"2026","className":"8A",
				 "periodNames":["T"],"averageColumn":false,"subjects":[],"periodSummaries":[{}]}],"decision":{"code":"NONE"},
				 "showRank":false,"markScale":100,"yearsPerPage":1,"minSubjectRows":0,"photoBox":false,
				 "showTeacherComments":false}""".formatted(f.yearA());
		this.jdbc.update("""
				insert into school_documents (id, school_id, student_id, document_type, class_id, academic_period_id, template_id, template_version,
				                              language_code, snapshot, content_sha256, status, prepared_by, prepared_at)
				select ?, ?, ?, 'REPORT_CARD', ?, ?, t.id, 1, 'en', ?, repeat('0', 64), 'PENDING_SIGNATURE', ?, now()
				from report_card_templates t where t.code = 'GENERIC_REPORT_CARD'""", id, f.schoolA(), student, f.class8A(), period, snapshot, preparer);
		if (issued) {
			this.jdbc.update("""
					update school_documents set status = 'ISSUED', verification_hash = encode(sha256(convert_to(id::text, 'UTF8')), 'hex'),
					       issued_at = now(), issued_on = current_date where id = ?""", id);
		}
		return id;
	}

	private UUID transcriptRequest(Fixture f) {
		ensureReportCards(f);
		UUID student = this.personas.newStudent(f.schoolA(), "matrix-asker");
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into transcript_requests (id, school_id, student_id, requested_by, purpose, requested_at)
				values (?, ?, ?, ?, 'OTHER', now())""", id, f.schoolA(), student, student);
		return id;
	}

	List<Case> reportCardCases() {
		List<Case> cases = new ArrayList<>();
		// issue, sign and read the registry: the school's administrators and those above; members 403, everybody else 404
		Name[] managers = SCHOOL_A_MANAGERS;
		Name[] notManagers = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		// the school's address and the contact lines printed on documents (school.settings.manage)
		cases.add(school("GET school address", HttpMethod.GET, (f) -> SCHOOLS + f.schoolA() + "/address", null, 200, managers, notManagers));
		cases.add(school("PUT school address", HttpMethod.PUT, (f) -> SCHOOLS + f.schoolA() + "/address", (f) -> Map.of(), 200, managers,
				notManagers));
		cases.add(school("GET report card capabilities", HttpMethod.GET, (f) -> {
			ensureReportCards(f);
			return documentsUrl(f, "/capabilities");
		}, null, 200, managers, notManagers));
		cases.add(school("GET document templates", HttpMethod.GET, (f) -> {
			ensureReportCards(f);
			return documentsUrl(f, "/templates");
		}, null, 200, managers, notManagers));
		cases.add(school("POST issue the report cards of a class", HttpMethod.POST, (f) -> {
			ensureReportCards(f);
			return SCHOOLS + f.schoolA() + "/classes/" + f.class8A() + "/report-cards";
		}, (f) -> Map.of("academicPeriodId", grPeriod(f), "studentIds", List.of(UUID.randomUUID())), 200, managers, notManagers));
		cases.add(school("POST prepare a transcript (nothing published)", HttpMethod.POST, (f) -> {
			ensureReportCards(f);
			return SCHOOLS + f.schoolA() + "/students/" + this.personas.newStudent(f.schoolA(), "matrix-transcript") + "/transcripts";
		}, (f) -> Map.of("purpose", "OTHER"), 409, managers, notManagers));
		cases.add(school("GET the registry of documents", HttpMethod.GET, (f) -> {
			ensureReportCards(f);
			return documentsUrl(f, "");
		}, null, 200, managers, notManagers));
		cases.add(school("GET one document", HttpMethod.GET, (f) -> documentsUrl(f, "/" + schoolDocument(f, false)), null, 200, managers, notManagers));
		// the stored snapshot is not what the (absent) published results give: an allowed signer is told so
		cases.add(school("POST sign a document (results changed)", HttpMethod.POST,
				(f) -> documentsUrl(f, "/" + schoolDocument(f, false) + "/sign"), null, 409, managers, notManagers));
		cases.add(school("POST cancel a waiting document", HttpMethod.POST, (f) -> documentsUrl(f, "/" + schoolDocument(f, false) + "/cancel"), null,
				200, managers, notManagers));
		cases.add(school("POST revoke a document", HttpMethod.POST, (f) -> documentsUrl(f, "/" + schoolDocument(f, true) + "/revoke"),
				(f) -> Map.of("reasonCode", "OTHER"), 200, managers, notManagers));
		cases.add(school("GET the preview of a document", HttpMethod.GET, (f) -> documentsUrl(f, "/" + schoolDocument(f, false) + "/preview"), null,
				200, managers, notManagers));
		cases.add(school("GET the data-only print of a document", HttpMethod.GET,
				(f) -> documentsUrl(f, "/" + schoolDocument(f, true) + "/print-data"), null, 200, managers, notManagers));
		cases.add(school("GET the transcript requests", HttpMethod.GET, (f) -> {
			ensureReportCards(f);
			return SCHOOLS + f.schoolA() + "/transcript-requests";
		}, null, 200, managers, notManagers));
		cases.add(school("POST decline a transcript request", HttpMethod.POST,
				(f) -> SCHOOLS + f.schoolA() + "/transcript-requests/" + transcriptRequest(f) + "/decline", (f) -> Map.of("reasonCode", "OTHER"), 200,
				managers, notManagers));
		// --- families: the child themself and a guardian with an active, unrestricted link; everybody else 404
		cases.add(new Case("GET the documents of a student (family)", HttpMethod.GET, (f) -> {
			ensureReportCards(f);
			return SCHOOLS + f.schoolA() + "/my-documents?studentId=" + userOf(STUDENT_A1);
		}, null, allow(200, STUDENT_A1, GUARDIAN_A1), 404));
		cases.add(new Case("GET the transcript requests of a student (family)", HttpMethod.GET, (f) -> {
			ensureReportCards(f);
			return SCHOOLS + f.schoolA() + "/my-transcript-requests?studentId=" + userOf(STUDENT_A1);
		}, null, allow(200, STUDENT_A1, GUARDIAN_A1), 404));
		cases.add(new Case("GET where I have documents (own links only)", HttpMethod.GET, (f) -> "/api/v1/me/documents/capabilities", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET where I have documents (own links only)", HttpMethod.GET, (f) -> "/api/v1/me/documents/capabilities", null,
				allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("POST ask for a transcript (family)", HttpMethod.POST, (f) -> {
			ensureReportCards(f);
			return SCHOOLS + f.schoolA() + "/transcript-requests";
		}, (f) -> {
			this.jdbc.update("delete from transcript_requests where school_id = ? and student_id = ?", f.schoolA(), userOf(STUDENT_A1));
			return Map.of("studentId", userOf(STUDENT_A1), "purpose", "OTHER");
		}, allow(201, STUDENT_A1, GUARDIAN_A1), 404));
		return cases;
	}

	// ---- t1 assignment groups and extensions (M17c) ---------------------------------------------------------------

	/** A published group assignment of class 8A (reviewed by the lead and the subject teacher), fresh per call. */
	private UUID asgGroupWork(Fixture f) {
		UUID id = asg(f, "PUBLISHED");
		this.jdbc.update("update assignments set group_work = true where id = ?", id);
		return id;
	}

	/** A group of student A1 in the assignment. */
	private UUID asgGroup(Fixture f, UUID assignment) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into assignment_groups (id, assignment_id, school_id, name, created_by) values (?, ?, ?, 'Matrix team', ?)", id, assignment,
				f.schoolA(), userOf(TEACHER_LEAD_A));
		this.jdbc.update("insert into assignment_group_members (group_id, assignment_id, school_id, student_id) values (?, ?, ?, ?)", id, assignment,
				f.schoolA(), userOf(STUDENT_A1));
		return id;
	}

	/** An extension of student A1 at a published assignment: the assignment's id and the extension's. */
	private UUID[] asgExtension(Fixture f) {
		UUID assignment = asg(f, "PUBLISHED");
		UUID id = Ids.newId();
		this.jdbc.update("insert into assignment_extensions (id, assignment_id, school_id, student_id, due_at, reason_code, set_by) "
				+ "values (?, ?, ?, ?, now() + interval '20 days', 'OTHER', ?)", id, assignment, f.schoolA(), userOf(STUDENT_A1), userOf(TEACHER_LEAD_A));
		return new UUID[] { assignment, id };
	}

	List<Case> assignmentGroupCases() {
		List<Case> cases = new ArrayList<>();
		String api = SCHOOLS;
		Name[] teachers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A };
		Name[] seeOnly = concat(SCHOOL_A_MANAGERS, new Name[] { STUDENT_A1, GUARDIAN_A1 });
		Name[] seeAll = concat(teachers, seeOnly);
		Function<Fixture, String> group = (f) -> {
			UUID a = asgGroupWork(f);
			return api + f.schoolA() + "/assignments/" + a + "/groups/" + asgGroup(f, a);
		};

		// --- groups: whoever reads the assignment reads (only their own part of) the groups; the reviewing teachers form them
		cases.add(school("GET the groups of an assignment (what the caller may read of them)", HttpMethod.GET, (f) -> {
			UUID a = asgGroupWork(f);
			asgGroup(f, a);
			return api + f.schoolA() + "/assignments/" + a + "/groups";
		}, null, 200, seeAll));
		cases.add(school("POST form a group (the reviewing teachers)", HttpMethod.POST,
				(f) -> api + f.schoolA() + "/assignments/" + asgGroupWork(f) + "/groups", (f) -> Map.of("name", "Matrix team", "memberIds", List.of()), 201,
				teachers, seeOnly));
		cases.add(school("PATCH a group", HttpMethod.PATCH, group, (f) -> Map.of("name", "Edited"), 200, teachers, seeOnly));
		cases.add(school("DELETE a group", HttpMethod.DELETE, group, null, 204, teachers, seeOnly));
		cases.add(school("GET the history of the groups", HttpMethod.GET,
				(f) -> api + f.schoolA() + "/assignments/" + asgGroupWork(f) + "/groups/history", null, 200, teachers, seeOnly));
		cases.add(school("PUT the mark of a group", HttpMethod.PUT, (f) -> group.apply(f) + "/mark", (f) -> Map.of("score", 7), 200, teachers, seeOnly));
		cases.add(school("DELETE the mark of a group", HttpMethod.DELETE, (f) -> {
			UUID a = asgGroupWork(f);
			UUID g = asgGroup(f, a);
			this.jdbc.update("insert into assignment_group_marks (group_id, assignment_id, school_id, score, marked_by) values (?, ?, ?, 7, ?)", g, a,
					f.schoolA(), userOf(TEACHER_LEAD_A));
			return api + f.schoolA() + "/assignments/" + a + "/groups/" + g + "/mark";
		}, null, 204, teachers, seeOnly));

		// --- extensions: the reviewing teachers only (classmates, students and guardians never read them)
		cases.add(school("GET the extensions of an assignment", HttpMethod.GET, (f) -> api + f.schoolA() + "/assignments/" + asgExtension(f)[0] + "/extensions",
				null, 200, teachers, seeOnly));
		cases.add(school("PUT the extension of a student", HttpMethod.PUT, (f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/extensions",
				(f) -> Map.of("studentId", userOf(STUDENT_A1), "dueAt", java.time.Instant.now().plus(java.time.Duration.ofDays(20)).toString(), "reasonCode",
						"OTHER"),
				200, teachers, seeOnly));
		cases.add(school("DELETE an extension", HttpMethod.DELETE, (f) -> {
			UUID[] e = asgExtension(f);
			return api + f.schoolA() + "/assignments/" + e[0] + "/extensions/" + e[1];
		}, null, 204, teachers, seeOnly));
		cases.add(school("GET the history of the extensions", HttpMethod.GET,
				(f) -> api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/extensions/history", null, 200, teachers, seeOnly));
		return cases;
	}

	// ---- t1 assignment gradebook link -------------------------------------------------------------------------

	List<Case> assignmentGradebookCases() {
		List<Case> cases = new ArrayList<>();
		String api = SCHOOLS;
		Name[] teachers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A };
		Name[] seeOnly = concat(SCHOOL_A_MANAGERS, new Name[] { STUDENT_A1, GUARDIAN_A1 });
		Function<Fixture, String> link = (f) -> {
			ensureGrading(f);
			return api + f.schoolA() + "/assignments/" + asg(f, "PUBLISHED") + "/gradebook";
		};
		cases.add(school("GET how an assignment counts in the gradebook (its reviewing teachers)", HttpMethod.GET, link, null, 200, teachers, seeOnly));
		cases.add(school("PUT make an assignment count in the gradebook (its reviewing teachers)", HttpMethod.PUT, link, (f) -> Map.of("maxScore", 10), 200,
				teachers, seeOnly));
		cases.add(school("DELETE stop an assignment counting in the gradebook", HttpMethod.DELETE, (f) -> {
			ensureGrading(f);
			UUID a = asg(f, "PUBLISHED");
			this.jdbc.update("""
					insert into assessments (id, school_id, class_id, subject_id, assessment_type, title, assignment_id, created_from_assignment,
					  max_score, created_by)
					values (?, ?, ?, ?, 'ASSIGNMENT', 'Matrix link', ?, true, 10, ?)""", Ids.newId(), f.schoolA(), f.class8A(), f.subjectA(), a,
					userOf(TEACHER_LEAD_A));
			return api + f.schoolA() + "/assignments/" + a + "/gradebook";
		}, null, 204, teachers, seeOnly));
		return cases;
	}

	// ---- t1 exams: a guardian's view of a child's exams (M42 follow-up) --------------------------------------

	List<Case> examFamilyCases() {
		List<Case> cases = new ArrayList<>();
		// only a guardian whose link is ACTIVE, not custody-restricted and allows academics (GUARDIAN_A1); the student reads their own exams at
		// GET /exams, so even the child is "no such child" here; every other persona, another school's administrator included, is 404
		cases.add(new Case("GET a child's exams (a guardian's view)", HttpMethod.GET, (f) -> {
			mxExam(f, "OPEN", "NONE");
			return SCHOOLS + f.schoolA() + "/exams/family?studentId=" + userOf(STUDENT_A1);
		}, null, allow(200, GUARDIAN_A1), 404));
		return cases;
	}

	// ---- d46 school payouts -----------------------------------------------------------------------------------

	/** School payouts are switched on for the platform (the matrix's settings are removed after the run). */
	private void d46On() {
		this.settingsService.set("settlements.enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
	}

	private String d46Currency(UUID school) {
		return this.jdbc.queryForObject("select c.default_currency_code from schools s join countries c on c.code = s.country_code where s.id = ?", String.class,
				school).trim();
	}

	/** A verified in-app payment of the school, credited and past the hold period; the entry id. */
	private UUID d46Credit(UUID school, long amount) {
		UUID payment = Ids.newId();
		String currency = d46Currency(school);
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, school_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'TEST_CHARGE', ?, ?, (select country_code from schools where id = ?), ?, 'SIMULATED', ?, ?, 'SUCCEEDED', 'VERIFIED', ?, ?,
				        now() - interval '40 days', now() - interval '39 days', now() - interval '30 days')""", payment, Ids.newId(), school, school,
				this.personas.createUser("d46-payer", "ACTIVE"), amount, currency, "d46_" + payment.toString().replace("-", ""), "d46-" + payment);
		UUID entry = Ids.newId();
		this.jdbc.update("""
				insert into school_settlement_entries (id, school_id, entry_type, amount_minor, currency_code, payment_id, occurred_at, available_at)
				values (?, ?, 'PAYMENT', ?, ?, ?, now() - interval '30 days', now() - interval '23 days')""", entry, school, amount, currency, payment);
		return entry;
	}

	/**
	 * An account of the school registered by a fresh user (never a matrix persona, so nobody of the matrix registered it): VERIFIED or
	 * UNVERIFIED and live, or replaced. The sealed column holds a placeholder: the matrix never reads it back.
	 */
	private UUID d46Account(UUID school, String status, boolean replaced) {
		UUID id = Ids.newId();
		UUID registrar = this.personas.createUser("d46-registrar", "ACTIVE");
		UUID verifier = "VERIFIED".equals(status) ? this.personas.createUser("d46-verifier", "ACTIVE") : null;
		this.jdbc.update("""
				insert into school_payout_accounts (id, school_id, bank_name, holder_name, account_envelope, account_last4, status, created_by, verified_by,
				                                    verified_at, replaced_at)
				values (?, ?, 'Matrix bank', ?, ?, '1234', ?, ?, ?, case when ? then now() end, case when ? then now() end)""", id, school,
				replaced ? null : "Matrix holder", replaced ? null : "v1.matrix.nonce.sealed-number-placeholder", status, registrar, verifier, verifier != null,
				replaced);
		return id;
	}

	/** A fresh school with a verified account and money available: what the platform payout cases act on. */
	private UUID d46School() {
		d46On();
		UUID school = this.personas.newSchool("Matrix payout school");
		d46Account(school, "VERIFIED", false);
		d46Credit(school, 10_000);
		return school;
	}

	/**
	 * A payout of {@code school} in the given state (SECOND: the first approval was given and the second is awaited; APPROVED and PAID carry
	 * both, by two people other than the creator), covering one credit.
	 */
	private UUID d46Payout(UUID school, UUID account, String state) {
		UUID entry = d46Credit(school, 10_000);
		UUID registrar = this.jdbc.queryForObject("select created_by from school_payout_accounts where id = ?", UUID.class, account);
		UUID creator = this.personas.createUser("d46-creator", "ACTIVE");
		UUID approver = this.personas.createUser("d46-approver", "ACTIVE");
		UUID secondApprover = this.personas.createUser("d46-second-approver", "ACTIVE");
		boolean second = "SECOND".equals(state);
		boolean bothApprovals = "APPROVED".equals(state) || "PAID".equals(state);
		boolean approved = second || bothApprovals;
		String status = second ? "UNDER_REVIEW" : bothApprovals ? "APPROVED" : "CREATED";
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into school_payouts (id, school_id, account_id, account_registered_by, country_code, currency_code, amount_minor, cutoff_at, line_count,
				                            status, created_by, created_at, approved_by, approved_at, second_approved_by, second_approved_at)
				values (?, ?, ?, ?, (select country_code from schools where id = ?), ?, 10000, now(), 1, ?, ?, now(), ?, case when ? then now() end, ?,
				        case when ? then now() end)""",
				id, school, account, registrar, school, d46Currency(school), status, creator, approved ? approver : null, approved,
				bothApprovals ? secondApprover : null, bothApprovals);
		this.jdbc.update("insert into school_payout_lines (payout_id, entry_id, school_id) values (?, ?, ?)", id, entry, school);
		if ("PAID".equals(state)) {
			this.jdbc.update("update school_payouts set status = 'PAID', paid_by = ?, paid_at = now(), transfer_reference = 'MATRIX-T' where id = ?", approver, id);
			this.jdbc.update("""
					insert into school_settlement_entries (school_id, entry_type, amount_minor, currency_code, payout_id, occurred_at, available_at)
					values (?, 'PAYOUT', -10000, ?, ?, now(), now())""", school, d46Currency(school), id);
		}
		return id;
	}

	private UUID d46PlatformPayout(String state) {
		UUID school = d46School();
		UUID account = this.jdbc.queryForObject("select id from school_payout_accounts where school_id = ? and replaced_at is null", UUID.class, school);
		return d46Payout(school, account, state);
	}

	/** A PAID payout of school A to a replaced account (so school A's own account registration is never blocked). */
	private UUID d46SchoolAPayout(Fixture f) {
		d46On();
		return d46Payout(f.schoolA(), d46Account(f.schoolA(), "VERIFIED", true), "PAID");
	}

	/** An UNVERIFIED account of a fresh school, registered through the API by its own administrator (so the number is really sealed). */
	private UUID d46SealedAccount() {
		d46On();
		UUID school = this.personas.newSchool("Matrix sealed account school");
		Persona admin = this.personas.schoolAdmin(school, "d46-school-admin");
		try {
			MvcResult result = this.mvc.perform(request(HttpMethod.POST, SCHOOLS + school + "/payouts/account").with(admin.bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content(this.json.writeValueAsString(Map.of("bankName", "Matrix bank", "holderName", "Matrix School",
						"accountNumber", String.valueOf(1_000_000_000L + (long) (Math.random() * 8_000_000_000L))))))
				.andReturn();
			return UUID.fromString(this.json.readTree(result.getResponse().getContentAsString()).get("id").asString());
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	List<Case> schoolPayoutCases() {
		List<Case> cases = new ArrayList<>();
		// the school's side: school.fees.manage at school A (its administrators and every administrator above it); the campus administrator,
		// teachers and students see the school (403); the administrator of school B and everybody else find no school (404)
		Name[] seeOnly = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		Function<Fixture, String> base = (f) -> {
			d46On();
			return SCHOOLS + f.schoolA() + "/payouts";
		};
		cases.add(school("GET a school's payout overview", HttpMethod.GET, (f) -> base.apply(f) + "/overview", null, 200, SCHOOL_A_MANAGERS, seeOnly));
		cases.add(school("POST register a school's payout account", HttpMethod.POST, (f) -> base.apply(f) + "/account",
				(f) -> Map.of("bankName", "Matrix bank", "holderName", "Matrix School A",
						"accountNumber", String.valueOf(1_000_000_000L + (long) (Math.random() * 8_000_000_000L))),
				201, SCHOOL_A_MANAGERS, seeOnly));
		cases.add(school("GET a school's settlement entries", HttpMethod.GET, (f) -> base.apply(f) + "/entries", null, 200, SCHOOL_A_MANAGERS, seeOnly));
		cases.add(school("GET a school's payouts", HttpMethod.GET, base, null, 200, SCHOOL_A_MANAGERS, seeOnly));
		cases.add(school("GET one of a school's payouts", HttpMethod.GET, (f) -> base.apply(f) + "/" + d46SchoolAPayout(f), null, 200, SCHOOL_A_MANAGERS,
				seeOnly));
		cases.add(school("GET the statement lines of a school's payout", HttpMethod.GET, (f) -> base.apply(f) + "/" + d46SchoolAPayout(f) + "/lines", null, 200,
				SCHOOL_A_MANAGERS, seeOnly));
		cases.add(school("GET the statement of a school's payout as CSV", HttpMethod.GET, (f) -> base.apply(f) + "/" + d46SchoolAPayout(f) + "/statement.csv",
				null, 200, SCHOOL_A_MANAGERS, seeOnly));
		// platform finance: platform.school_payouts.manage at platform scope (platform administrators); everybody else 403
		String platform = PLATFORM + "/school-payouts";
		cases.add(new Case("GET school settlement balances", HttpMethod.GET, (f) -> {
			d46On();
			return platform + "/balances?owing=true";
		}, null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET school settlement balances as CSV", HttpMethod.GET, (f) -> platform + "/balances.csv", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET school payout accounts", HttpMethod.GET, (f) -> platform + "/accounts?status=UNVERIFIED", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET a school payout account number", HttpMethod.GET, (f) -> platform + "/accounts/" + d46SealedAccount() + "/number", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST verify a school payout account", HttpMethod.POST,
				(f) -> platform + "/accounts/" + d46Account(this.personas.newSchool("Matrix verify school"), "UNVERIFIED", false) + "/verify", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST reject a school payout account", HttpMethod.POST,
				(f) -> platform + "/accounts/" + d46Account(this.personas.newSchool("Matrix reject school"), "UNVERIFIED", false) + "/reject",
				(f) -> Map.of("reasonCode", "NAME_MISMATCH"), allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET platform school payouts", HttpMethod.GET, (f) -> platform + "/payouts?status=CREATED", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST create a school payout", HttpMethod.POST, (f) -> platform + "/payouts", (f) -> Map.of("schoolId", d46School()),
				allow(201, PLATFORM_ADMIN)));
		cases.add(new Case("GET a platform school payout", HttpMethod.GET, (f) -> platform + "/payouts/" + d46PlatformPayout("CREATED"), null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET the lines of a platform school payout", HttpMethod.GET, (f) -> platform + "/payouts/" + d46PlatformPayout("CREATED") + "/lines",
				null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST approve a school payout", HttpMethod.POST, (f) -> platform + "/payouts/" + d46PlatformPayout("CREATED") + "/approve", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST second-approve a school payout", HttpMethod.POST,
				(f) -> platform + "/payouts/" + d46PlatformPayout("SECOND") + "/second-approve", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST reject a school payout", HttpMethod.POST, (f) -> platform + "/payouts/" + d46PlatformPayout("CREATED") + "/reject",
				(f) -> Map.of("reasonCode", "OTHER"), allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST mark a school payout paid", HttpMethod.POST, (f) -> platform + "/payouts/" + d46PlatformPayout("APPROVED") + "/paid",
				(f) -> Map.of("transferReference", "MATRIX-1"), allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST mark a school payout failed", HttpMethod.POST, (f) -> platform + "/payouts/" + d46PlatformPayout("PAID") + "/failed",
				(f) -> Map.of("reasonCode", "RETURNED_BY_BANK"), allow(200, PLATFORM_ADMIN)));
		return cases;
	}

	// ---- t2 lesson planning: the PDF of a plan (M39-pdf) -----------------------------------------------------------------

	List<Case> lessonPlanPrintCases() {
		List<Case> cases = new ArrayList<>();
		// exactly the readers of the plan (the same people as GET lesson plan): the author and the holders of the review permission;
		// everybody else, students, guardians and other schools included, meets the 404 of reading
		Name[] readers = concat(SCHOOL_A_MANAGERS, new Name[] { TEACHER_LEAD_A });
		cases.add(new Case("GET lesson plan PDF", HttpMethod.GET, (f) -> lessonPlanUrl(f, "/" + lessonPlan(f, true) + "/pdf?language=en"), null,
				allow(200, readers), 404));
		return cases;
	}


	// ---- t5 school billing (M31) -------------------------------------------------------------------------------------------

	/** School billing switched on for school A (the switch ships off), and no trial on offer, so the trial case answers the same to all. */
	private String m31On(Fixture f) {
		this.settingsService.set("school_billing.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()), this.json.valueToTree(true),
				userOf(PLATFORM_ADMIN));
		this.settingsService.set("school_billing.trial_days", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(0),
				userOf(PLATFORM_ADMIN));
		return SCHOOLS + f.schoolA() + "/billing";
	}

	/** A void plan invoice of school A (priced at the seeded placeholder version of SCHOOL_BASIC; the matrix removes it after the run). */
	private UUID m31Invoice(Fixture f) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into platform_invoices (id, invoice_no, subscriber_type, school_id, plan_id, price_id, country_code, billing_period, description,
				                               period_start, period_end, currency_code, amount_minor, standard_amount_minor, status, issued_at, due_date,
				                               void_reason_code, voided_at, student_count, pricing_mode)
				select ?, ?, 'SCHOOL', ?, p.id, x.id, x.country_code, 'YEARLY', 'SCHOOL_BASIC YEARLY', current_date, current_date + 365, x.currency_code,
				       100000, 100000, 'VOID', now(), current_date + 30, 'OTHER', now(), 10, 'FLAT'
				  from subscription_plans p join plan_prices x on x.plan_id = p.id and x.kind = 'STANDARD'
				 where p.code = 'SCHOOL_BASIC' order by x.effective_from limit 1""", id, "PI-9998-" + id.toString().substring(24), f.schoolA());
		return id;
	}

	List<Case> schoolBillingCases() {
		List<Case> cases = new ArrayList<>();
		// school.plan.manage: the administrators of school A (platform, country, organization, school); teachers, students and the campus
		// administrator see the school but not its plan (403); everybody else (guardians, another school's staff, another country) 404
		Name[] managers = SCHOOL_A_MANAGERS;
		Name[] visible = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		cases.add(school("GET the school's plan and billing", HttpMethod.GET, this::m31On, null, 200, managers, visible));
		cases.add(school("GET what each plan costs the school", HttpMethod.GET, (f) -> m31On(f) + "/quotes", null, 200, managers, visible));
		// no trial on offer in the matrix: 409 to every manager
		cases.add(school("POST start the school's plan trial", HttpMethod.POST, (f) -> m31On(f) + "/trial", (f) -> Map.of("planCode", "SCHOOL_BASIC"), 409,
				managers, visible));
		// no school plan has a sellable price in the matrix: 422 to every manager
		cases.add(school("POST ask for the school's plan invoice", HttpMethod.POST, (f) -> m31On(f) + "/invoices", (f) -> Map.of("planCode", "SCHOOL_BASIC"),
				422, managers, visible));
		cases.add(school("GET the school's plan invoices", HttpMethod.GET, (f) -> m31On(f) + "/invoices", null, 200, managers, visible));
		cases.add(school("GET one plan invoice of the school", HttpMethod.GET, (f) -> m31On(f) + "/invoices/" + m31Invoice(f), null, 200, managers, visible));
		// the platform's side: platform billing people only (country and school administrators included in the refusals)
		String platform = "/api/v1/platform/billing";
		cases.add(new Case("GET the school discounts in force", HttpMethod.GET, (f) -> platform + "/school-discounts", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET a school's discounts", HttpMethod.GET, (f) -> platform + "/schools/" + f.schoolA() + "/discounts", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST a school discount", HttpMethod.POST, (f) -> platform + "/schools/" + this.personas.newSchool("m31-discount") + "/discounts",
				(f) -> Map.of("percentBasisPoints", 1000, "reasonCode", "PILOT"), allow(201, PLATFORM_ADMIN)));
		cases.add(new Case("POST revoke a school discount", HttpMethod.POST, (f) -> {
			UUID school = this.personas.newSchool("m31-revoke");
			UUID id = Ids.newId();
			this.jdbc.update("insert into school_billing_discounts (id, school_id, percent_bp, reason_code, starts_on, created_by) values (?, ?, 1000, 'PILOT', current_date, ?)",
					id, school, userOf(PLATFORM_ADMIN));
			return platform + "/schools/" + school + "/discounts/" + id + "/revoke";
		}, null, allow(200, PLATFORM_ADMIN)));
		return cases;
	}

	// ---- t1 exams: platform question bank pickers (M42 follow-up 2) --------------------------------------

	List<Case> examFollowups2Cases() {
		List<Case> cases = new ArrayList<>();
		// platform.questionbank.manage (platform administrators only); every school persona is 403
		cases.add(new Case("GET platform question bank education systems", HttpMethod.GET, (f) -> PLATFORM + "/question-banks/education-systems", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET platform question bank", HttpMethod.GET, (f) -> PLATFORM + "/question-banks/" + mxBank(f, true, "DRAFT").bank(), null,
				allow(200, PLATFORM_ADMIN)));
		return cases;
	}

	// ---- t2 timetable generator (M38) -------------------------------------------------------------------------

	/** The generator is a setting of the school on top of the timetable (removed after the run with the other settings). */
	private void ensureGenerator(Fixture f) {
		ensureTimetable(f);
		this.settingsService.set("timetable.generator.enabled", com.nemaz.school.tenancy.SettingScope.school(f.schoolA()), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
	}

	/** A generation job row of school A on a fresh draft: the cases only read or cancel it, no worker owns it. */
	private UUID ttJob(Fixture f, String status) {
		TtFixture t = tt(f, "DRAFT", false);
		UUID id = Ids.newId();
		this.jdbc.update("delete from timetable_generation_jobs where school_id = ?", f.schoolA());
		this.jdbc.update("""
				insert into timetable_generation_jobs (id, school_id, timetable_version_id, status, options, requested_by)
				values (?, ?, ?, ?, cast('{"existing":"KEEP_LOCKED","timeLimitSeconds":5,"seed":1,"weekdays":[1,2,3,4,5]}' as jsonb), ?)""", id,
				f.schoolA(), t.version(), status, userOf(SCHOOL_ADMIN_A));
		return id;
	}

	List<Case> timetableGeneratorCases() {
		List<Case> cases = new ArrayList<>();
		String base = "/timetable";
		Name[] notManagers = concat(SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		cases.add(school("PUT lock a timetable lesson", HttpMethod.PUT, (f) -> {
			ensureGenerator(f);
			TtFixture t = tt(f, "DRAFT", true);
			return SCHOOLS + f.schoolA() + base + "/versions/" + t.version() + "/entries/" + t.entry() + "/locked";
		}, (f) -> Map.of("locked", true), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET timetable teacher availability", HttpMethod.GET, (f) -> {
			ensureGenerator(f);
			return SCHOOLS + f.schoolA() + base + "/teacher-availability";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("PUT timetable teacher availability", HttpMethod.PUT, (f) -> {
			ensureGenerator(f);
			return SCHOOLS + f.schoolA() + base + "/teacher-availability/" + userOf(TEACHER_LEAD_A);
		}, (f) -> Map.of("unavailable", List.of(Map.of("weekday", 1, "periodNo", 1))), 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST generate a timetable (the setting is on)", HttpMethod.POST, (f) -> {
			ensureGenerator(f);
			this.jdbc.update("delete from timetable_generation_jobs where school_id = ?", f.schoolA());
			return SCHOOLS + f.schoolA() + base + "/versions/" + tt(f, "DRAFT", false).version() + "/generate";
		}, (f) -> Map.of("timeLimitSeconds", 5), 202, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET the generation runs of a version", HttpMethod.GET, (f) -> {
			ensureGenerator(f);
			UUID job = ttJob(f, "COMPLETED");
			return SCHOOLS + f.schoolA() + base + "/versions/" + this.jdbc.queryForObject("select timetable_version_id from timetable_generation_jobs where id = ?",
					UUID.class, job) + "/generation-jobs";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("GET a generation run", HttpMethod.GET, (f) -> {
			ensureGenerator(f);
			return SCHOOLS + f.schoolA() + base + "/generation-jobs/" + ttJob(f, "FAILED");
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		cases.add(school("POST cancel a generation run", HttpMethod.POST, (f) -> {
			ensureGenerator(f);
			return SCHOOLS + f.schoolA() + base + "/generation-jobs/" + ttJob(f, "QUEUED") + "/cancel";
		}, null, 200, SCHOOL_A_MANAGERS, notManagers));
		return cases;
	}

	// --- m29 payment reconciliation ----------------------------------------------------------------------------------------------

	/** The reconciliation switched on, with no run waiting or running (a run requested by an earlier case is closed). */
	private void m29On() {
		this.settingsService.set("payments.reconciliation.enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(true),
				userOf(PLATFORM_ADMIN));
		this.jdbc.update("update payment_reconciliation_runs set status = 'FAILED', failure_code = 'TEST', started_at = coalesce(started_at, now()), "
				+ "finished_at = now() where status in ('REQUESTED', 'RUNNING')");
	}

	/** A verified successful payment of the test payable (its owner is the test's reversal bean, which allows it), in school A's currency. */
	private UUID m29Payment(Fixture f) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'TEST_CHARGE', ?, (select country_code from schools where id = ?), ?, 'SIMULATED', 2500, ?, 'SUCCEEDED', 'VERIFIED', ?, ?,
				        now() - interval '1 hour', now(), now() - interval '50 minutes')""",
				id, Ids.newId(), f.schoolA(), userOf(PLAIN_USER), d46Currency(f.schoolA()), "m29_" + id.toString().replace("-", ""), "m29-" + id);
		return id;
	}

	/** An OPEN discrepancy of a fresh payment. */
	private UUID m29Discrepancy(Fixture f) {
		UUID payment = m29Payment(f);
		return this.jdbc.queryForObject("""
				insert into payment_discrepancies (payment_id, provider_code, kind, source, our_status, our_verification, our_amount_minor, our_currency_code,
				                                   provider_status, detected_at, last_seen_at)
				select id, provider_code, 'UNKNOWN_AT_PROVIDER', 'STATUS_QUERY', status, verification_status, amount_minor, currency_code, 'NOT_FOUND', now(), now()
				  from payments where id = ? returning id""", UUID.class, payment);
	}

	private String m29Reference;

	private String m29LookupReference(Fixture f) {
		if (this.m29Reference == null) {
			this.m29Reference = this.jdbc.queryForObject("select merchant_reference from payments where id = ?", String.class, m29Payment(f));
		}
		return this.m29Reference;
	}

	List<Case> paymentReconciliationCases() {
		List<Case> cases = new ArrayList<>();
		// platform finance only: platform.payments.reconcile at platform scope (platform administrators); everybody else 403
		String api = PLATFORM + "/payments";
		cases.add(new Case("GET the payment reconciliation overview", HttpMethod.GET, (f) -> api + "/reconciliation", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET payment reconciliation runs", HttpMethod.GET, (f) -> api + "/reconciliation/runs", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST request a payment reconciliation run", HttpMethod.POST, (f) -> {
			m29On();
			return api + "/reconciliation/runs";
		}, null, allow(201, PLATFORM_ADMIN)));
		cases.add(new Case("GET payment discrepancies", HttpMethod.GET, (f) -> api + "/discrepancies?status=OPEN", null, allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET a payment discrepancy", HttpMethod.GET, (f) -> api + "/discrepancies/" + m29Discrepancy(f), null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST resolve a payment discrepancy", HttpMethod.POST, (f) -> api + "/discrepancies/" + m29Discrepancy(f) + "/resolve",
				(f) -> Map.of("resolutionCode", "PROVIDER_CORRECTED"), allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST ignore a payment discrepancy", HttpMethod.POST, (f) -> api + "/discrepancies/" + m29Discrepancy(f) + "/ignore",
				(f) -> Map.of("reasonCode", "OTHER"), allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST look a payment up by reference", HttpMethod.POST, (f) -> api + "/lookup",
				(f) -> Map.of("reference", m29LookupReference(f)), allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("GET the reversal preview of a payment", HttpMethod.GET, (f) -> api + "/" + m29Payment(f) + "/reversal", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST reverse a payment", HttpMethod.POST, (f) -> {
			m29On();
			return api + "/" + m29Payment(f) + "/reversal";
		}, (f) -> Map.of("reasonCode", "REFUND_OUTSIDE", "providerReference", "MATRIX-RF-1"), allow(201, PLATFORM_ADMIN)));
		return cases;
	}

	/** u62: a requirement of a country in the shape the cases need (a code of its own, optional, with a document). */
	private String u62Requirement(boolean active) {
		String code = "MX_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
		this.jdbc.update("""
				insert into verification_requirements (country_code, code, name_i18n, is_mandatory, requires_document, sort_order, active, retired_at)
				values ('ET', ?, '{"en": "Matrix requirement"}'::jsonb, false, true, 900, ?, case when ? then null else now() end)""", code, active, active);
		return code;
	}

	List<Case> tutorRequirementCases() {
		List<Case> cases = new ArrayList<>();
		String base = TUTOR_REVIEW + "/requirements/ET";
		cases.add(new Case("POST add a tutor requirement to a country", HttpMethod.POST, (f) -> base,
				(f) -> Map.of("code", "MX_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(),
						"names", Map.of("en", "Matrix requirement"), "validityMonths", 12),
				allow(201, PLATFORM_ADMIN)));
		cases.add(new Case("POST retire a tutor requirement", HttpMethod.POST, (f) -> base + "/" + u62Requirement(true) + "/retire", null,
				allow(200, PLATFORM_ADMIN)));
		cases.add(new Case("POST restore a tutor requirement", HttpMethod.POST, (f) -> base + "/" + u62Requirement(false) + "/restore", null,
				allow(200, PLATFORM_ADMIN)));
		return cases;
	}

	// ---- u34 background reports ----------------------------------------------------------------------------

	/** A job row of {@code owner} (SCHOOL_ADMIN_A) in school A, with a type of its own so that no two rows ever meet the one-active-job rule. */
	private UUID reportJobOf(Fixture f, String status) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into report_jobs (id, scope, school_id, requested_by, report_type, parameters, locale, status, finished_at, created_at, updated_at)
				values (?, 'SCHOOL', ?, ?, ?, '{}'::jsonb, 'en', ?, case when ? in ('FAILED', 'CANCELLED') then now() end, now(), now())""", id,
				f.schoolA(), userOf(SCHOOL_ADMIN_A), "MATRIX_" + id.toString().replace("-", "").substring(0, 12).toUpperCase(), status, status);
		return id;
	}

	/** A COMPLETED job of SCHOOL_ADMIN_A whose file is READY report media: the id of the media. */
	private UUID reportFileOf(Fixture f) {
		UUID media = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, school_id, purpose, context_type, context_id, bucket, object_key, mime_type,
				                   media_kind, size_bytes, status, original_filename)
				values (?, ?, ?, 'REPORT_EXPORT', 'SCHOOL', ?, 'school-media-test', ?, 'text/csv', 'OTHER', 10, 'READY', 'matrix.csv')""", media,
				userOf(SCHOOL_ADMIN_A), f.schoolA(), f.schoolA(), "schools/" + f.schoolA() + "/report-export/" + media + "/original");
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into report_jobs (id, scope, school_id, requested_by, report_type, parameters, locale, status, result_media_id, file_name,
				                         size_bytes, finished_at, expires_at, created_at, updated_at)
				values (?, 'SCHOOL', ?, ?, 'FEE_ARREARS', '{}'::jsonb, 'en', 'COMPLETED', ?, 'matrix.csv', 10, now(), now() + interval '7 days', now(), now())""",
				id, f.schoolA(), userOf(SCHOOL_ADMIN_A), media);
		return media;
	}

	/** Ends the jobs of this report type that are still active, so that the next start of it is not a conflict. */
	private void clearActiveReportJobs(String type) {
		this.jdbc.update("update report_jobs set status = 'FAILED', failure_code = 'report.failed', finished_at = now() where report_type = ? and status in ('QUEUED', 'RUNNING')",
				type);
	}

	List<Case> reportJobCases() {
		List<Case> cases = new ArrayList<>();
		Name[] managers = SCHOOL_A_MANAGERS;
		Name[] classTeachers = { TEACHER_LEAD_A, TEACHER_SUBJECT_A };
		// a guardian is no member of the school: the list and the start answer 404 (the synchronous class report says 403 to the guardian of a child of the class)
		Name[] classBystanders = { STUDENT_A1 };
		// what may be asked is what the synchronous exports allow: anybody who sees the school may ask for the list (it holds only what they may
		// run), a person who cannot see the school finds none (404)
		Name[] seeTheSchool = concat(managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS);
		String base = SCHOOLS;
		cases.add(new Case("GET report job types of school A", HttpMethod.GET, (f) -> base + f.schoolA() + "/report-jobs/types", null,
				allow(200, seeTheSchool), 404));
		cases.add(new Case("GET own report jobs of school A", HttpMethod.GET, (f) -> base + f.schoolA() + "/report-jobs", null, allow(200, seeTheSchool),
				404));
		// start: the report's own rights (the fee reports: school.fees.report at the school or a campus; attendance: the same people as the CSV)
		cases.add(school("POST start the fee arrears report in the background", HttpMethod.POST, (f) -> {
			ensureFees(f);
			clearActiveReportJobs("FEE_ARREARS");
			return base + f.schoolA() + "/report-jobs";
		}, (f) -> Map.of("type", "FEE_ARREARS"), 202, concat(SCHOOL_A_MANAGERS, SCHOOL_A_VISITING_ADMINS), SCHOOL_A_MEMBERS));
		cases.add(school("POST start the attendance report of the school in the background", HttpMethod.POST, (f) -> {
			clearActiveReportJobs("ATTENDANCE_SUMMARY");
			return base + f.schoolA() + "/report-jobs";
		}, (f) -> Map.of("type", "ATTENDANCE_SUMMARY"), 202, managers, SCHOOL_A_VISITING_ADMINS, SCHOOL_A_MEMBERS));
		cases.add(school("POST start the attendance report of a class in the background", HttpMethod.POST, (f) -> {
			clearActiveReportJobs("PERIOD_ATTENDANCE");
			return base + f.schoolA() + "/report-jobs";
		}, (f) -> Map.of("type", "PERIOD_ATTENDANCE", "parameters", Map.of("classId", freshClass(f).toString())), 202, concat(managers, classTeachers),
				classBystanders));
		cases.add(new Case("POST start an unknown report", HttpMethod.POST, (f) -> base + f.schoolA() + "/report-jobs",
				(f) -> Map.of("type", "NO_SUCH_REPORT"), allow(400, seeTheSchool), 404));
		// a job is its requester's alone: the administrator of the same school, the platform and everybody else find nothing (404)
		cases.add(new Case("GET a report job (its requester only)", HttpMethod.GET, (f) -> "/api/v1/report-jobs/" + reportJobOf(f, "FAILED"), null,
				allow(200, SCHOOL_ADMIN_A), 404));
		cases.add(new Case("POST cancel a report job (its requester only)", HttpMethod.POST,
				(f) -> "/api/v1/report-jobs/" + reportJobOf(f, "QUEUED") + "/cancel", null, allow(200, SCHOOL_ADMIN_A), 404));
		cases.add(new Case("DELETE a report job (its requester only)", HttpMethod.DELETE, (f) -> "/api/v1/report-jobs/" + reportJobOf(f, "FAILED"), null,
				allow(204, SCHOOL_ADMIN_A), 404));
		// the file: the requester only, and only while they hold the report's permission (the fee report permission here)
		cases.add(new Case("GET the signed link of a report file (its requester only)", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return "/api/v1/media/" + reportFileOf(f) + "/url";
		}, null, allow(200, SCHOOL_ADMIN_A), 404));
		cases.add(new Case("GET the metadata of a report file (its requester only)", HttpMethod.GET, (f) -> {
			ensureFees(f);
			return "/api/v1/media/" + reportFileOf(f);
		}, null, allow(200, SCHOOL_ADMIN_A), 404));
		cases.add(new Case("DELETE a report file through the media API (nobody)", HttpMethod.DELETE, (f) -> {
			ensureFees(f);
			return "/api/v1/media/" + reportFileOf(f);
		}, null, allow(403, SCHOOL_ADMIN_A), 404));
		// the platform's reports: the report's own platform permission (platform.payments.read); the lists show only the caller's own
		cases.add(new Case("GET platform report job types", HttpMethod.GET, (f) -> PLATFORM + "/report-jobs/types", null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("GET own platform report jobs", HttpMethod.GET, (f) -> PLATFORM + "/report-jobs", null, allow(200, EVERY_ACTIVE_PERSONA)));
		cases.add(new Case("POST start the payment reconciliation report in the background", HttpMethod.POST, (f) -> {
			clearActiveReportJobs("PAYMENT_RECONCILIATION");
			return PLATFORM + "/report-jobs";
		}, (f) -> Map.of("type", "PAYMENT_RECONCILIATION", "parameters", Map.of("from", "2026-12-01", "to", "2026-12-01")), allow(202, PLATFORM_ADMIN)));
		cases.add(new Case("POST start a school report as a platform report", HttpMethod.POST, (f) -> PLATFORM + "/report-jobs",
				(f) -> Map.of("type", "FEE_ARREARS"), allow(400, EVERY_ACTIVE_PERSONA)));
		return cases;
	}

}
