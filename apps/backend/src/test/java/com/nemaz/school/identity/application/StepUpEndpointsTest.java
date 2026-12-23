package com.nemaz.school.identity.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.authorization.RoleCodes;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.RequiresStepUp;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * U-51 step-up: the sensitive actions (role grants and revocations, account locks, consent changes by staff, data exports, support
 * views, second-factor resets) are exactly the endpoints marked {@link RequiresStepUp}, and every one of them refuses an account with a
 * second factor whose last proof is older than the window, before anything else happens; a fresh proof passes the check.
 */
@IntegrationTest
class StepUpEndpointsTest extends SecondFactorTestSupport {

	/** The protected actions (METHOD path). A change here is a security decision: say why in docs/as-built/U-51.md. */
	static final List<String> EXPECTED = List.of(
			// role grants and revocations
			"POST /api/v1/platform/role-assignments", "DELETE /api/v1/platform/role-assignments/{id}",
			"POST /api/v1/schools/{schoolId}/safeguarding/leads", "DELETE /api/v1/schools/{schoolId}/safeguarding/leads/{userId}",
			"POST /api/v1/schools/{schoolId}/fees/roles", "DELETE /api/v1/schools/{schoolId}/fees/roles/{userId}/{role}",
			// account locks and the second factor of others
			"POST /api/v1/platform/users/{userId}/lock", "POST /api/v1/platform/users/{userId}/unlock",
			"POST /api/v1/platform/users/{userId}/mfa/reset",
			// consent changes made by staff
			"POST /api/v1/schools/{schoolId}/students/{studentId}/consents",
			// opening a support view
			"POST /api/v1/platform/support/sessions",
			// data exports: reports and CSV files, background report jobs, data-subject decisions and a person's own export
			"GET /api/v1/schools/{schoolId}/attendance/report.csv", "GET /api/v1/schools/{schoolId}/attendance/period-report.csv",
			"GET /api/v1/schools/{schoolId}/staff-attendance/reports/daily.csv",
			"GET /api/v1/schools/{schoolId}/staff-attendance/reports/monthly.csv", "GET /api/v1/platform/tutoring/reports.csv",
			"GET /api/v1/schools/{schoolId}/classes/{classId}/period-results/report.csv",
			"GET /api/v1/schools/{schoolId}/classes/{classId}/marklists/{marklistId}/report.csv",
			"GET /api/v1/platform/payments/reconciliation.csv", "GET /api/v1/schools/{schoolId}/payouts/{payoutId}/statement.csv",
			"GET /api/v1/platform/school-payouts/balances.csv", "GET /api/v1/schools/{schoolId}/fees/reports/arrears.csv",
			"GET /api/v1/schools/{schoolId}/fees/reports/collections.csv", "GET /api/v1/schools/{schoolId}/fees/reports/cash-book.csv",
			"GET /api/v1/schools/{schoolId}/fees/reports/receipt-register.csv",
			"GET /api/v1/schools/{schoolId}/fees/reports/students/{studentId}/statement.csv",
			"GET /api/v1/schools/{schoolId}/points/report.csv", "GET /api/v1/schools/{schoolId}/announcements/{announcementId}/report.csv",
			"POST /api/v1/schools/{schoolId}/report-jobs", "POST /api/v1/platform/report-jobs",
			"POST /api/v1/schools/{schoolId}/data-governance/requests/{requestId}/decision",
			"POST /api/v1/platform/data-governance/requests/{requestId}/decision", "GET /api/v1/me/data-requests/{requestId}/export");

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping handlerMappings;

	@Test
	void theProtectedActionsAreExactlyTheMarkedEndpoints() {
		assertThat(marked()).containsExactlyInAnyOrderElementsOf(EXPECTED);
	}

	@Test
	void everyProtectedActionRefusesAStaleProofAndAcceptsAFreshOne() throws Exception {
		UUID admin = this.personas.withRole("step-up-admin", RoleCodes.PLATFORM_ADMIN, AccessScope.platform()).userId();
		Enrolled enrolled = enrol(admin);
		// fresh: the check passes (whatever the endpoint then answers for these made-up ids)
		List<String> refusedWhileFresh = new ArrayList<>();
		for (String endpoint : marked()) {
			MvcResult result = send(endpoint, enrolled.token()).andReturn();
			if (result.getResponse().getContentAsString().contains(RequiresStepUp.CODE)) {
				refusedWhileFresh.add(endpoint);
			}
		}
		assertThat(refusedWhileFresh).isEmpty();
		// stale: every one is refused with the step-up problem before anything else runs
		this.clock.advance(Duration.ofMinutes(10).plusSeconds(30));
		for (String endpoint : marked()) {
			send(endpoint, enrolled.token()).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(RequiresStepUp.CODE));
		}
		// one code later the same request passes the check again
		call(HttpMethod.POST, "/api/v1/me/mfa/verify", enrolled.token(), Map.of("code", code(enrolled.secret()))).andExpect(status().isNoContent());
		assertThat(send("GET /api/v1/platform/school-payouts/balances.csv", enrolled.token()).andReturn().getResponse().getContentAsString())
			.doesNotContain(RequiresStepUp.CODE);
	}

	@Test
	void anAccountWithoutASecondFactorIsNotAskedForOne() throws Exception {
		UUID admin = this.personas.withRole("step-up-plain-admin", RoleCodes.PLATFORM_ADMIN, AccessScope.platform()).userId();
		assertThat(send("GET /api/v1/platform/school-payouts/balances.csv", token(admin)).andReturn().getResponse().getContentAsString())
			.doesNotContain(RequiresStepUp.CODE);
	}

	private org.springframework.test.web.servlet.ResultActions send(String endpoint, String token) throws Exception {
		String[] parts = endpoint.split(" ", 2);
		String path = parts[1].replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
		HttpMethod method = HttpMethod.valueOf(parts[0]);
		Object body = (method == HttpMethod.GET || method == HttpMethod.DELETE) ? null : Map.of();
		return call(method, path, token, body);
	}

	private List<String> marked() {
		TreeSet<String> endpoints = new TreeSet<>();
		for (Map.Entry<RequestMappingInfo, HandlerMethod> mapping : this.handlerMappings.getHandlerMethods().entrySet()) {
			if (!mapping.getValue().hasMethodAnnotation(RequiresStepUp.class) || mapping.getKey().getPathPatternsCondition() == null) {
				continue;
			}
			for (String path : mapping.getKey().getPathPatternsCondition().getPatternValues()) {
				mapping.getKey().getMethodsCondition().getMethods().forEach((m) -> endpoints.add(m.name() + " " + path));
			}
		}
		return List.copyOf(endpoints);
	}

}
