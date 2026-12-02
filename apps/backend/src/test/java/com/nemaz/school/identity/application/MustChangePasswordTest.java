package com.nemaz.school.identity.application;

import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.SchoolApiTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * U-13: {@code must_change} is exposed on {@code GET /me} and, while the platform enforces it, a student who still has the password
 * an administrator chose can only read {@code /me}, change the password and sign out everywhere; the cached account state is
 * evicted when the password changes, so the very next request is free again.
 */
@IntegrationTest
class MustChangePasswordTest extends SchoolApiTestSupport {

	private static final String INITIAL = "kebab-fiddle-oyster";

	@Autowired
	MustChangePasswordInterceptor interceptor;

	@Autowired
	org.springframework.cache.CacheManager caches;

	@AfterEach
	void off() {
		this.interceptor.enforce(false);
	}

	private record Student(UUID id, String username, String token) {
	}

	private Student studentWithAdminPassword() throws Exception {
		UUID schoolId = this.personas.newSchool("Must change school");
		Persona admin = this.personas.schoolAdmin(schoolId, "must-change-admin");
		this.jdbc.update("insert into settings (key, scope_type, school_id, value) values (?, 'SCHOOL', ?, ?::jsonb)",
				"students.password_login.enabled", schoolId, "true");
		this.caches.getCache("school-configuration").clear();
		UUID student = this.personas.newStudent(schoolId, "Must Change Kid");
		String username = "mc" + Long.toString(System.nanoTime(), 36);
		this.jdbc.update("update users set username = ? where id = ?", username, student);
		post(school(schoolId) + "/students/" + student + "/password", admin, Map.of("password", INITIAL), 204);
		JsonNode tokens = read(postJson("/api/v1/auth/password", Map.of("identifier", username, "password", INITIAL)));
		return new Student(student, username, tokens.get("accessToken").asString());
	}

	@Test
	void theFlagIsOnMeAndTheRuleIsOffUntilTheOperatorSwitchesItOn() throws Exception {
		Student s = studentWithAdminPassword();
		getWithToken("/api/v1/me", s.token()).andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(true));
		// off (the default): nothing else is refused
		getWithToken("/api/v1/me/classes", s.token()).andExpect(status().isOk());
		// a person who has no password credential at all is not asked
		this.mvc.perform(MockMvcRequestBuilders.get("/api/v1/me").with(this.personas.get(com.nemaz.school.support.Personas.Name.SCHOOL_ADMIN_A).bearer()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.mustChangePassword").value(false));
		assertThat(this.jdbc.queryForObject("select must_change from password_credentials where user_id = ?", Boolean.class, s.id()))
			.isTrue();
	}

	@Test
	void whileEnforcedOnlyMePasswordAndSignOutAreAllowedUntilThePasswordChanges() throws Exception {
		Student s = studentWithAdminPassword();
		this.interceptor.enforce(true);
		getWithToken("/api/v1/me/classes", s.token()).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("auth.password_change_required"));
		this.mvc.perform(MockMvcRequestBuilders.get("/api/v1/me/notification-settings").header("Authorization", "Bearer " + s.token()))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("auth.password_change_required"));
		getWithToken("/api/v1/me", s.token()).andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(true));

		// a wrong current password does not free the account; the right one does, and at once (no stale cached state)
		this.mvc.perform(MockMvcRequestBuilders.put("/api/v1/me/password").header("Authorization", "Bearer " + s.token())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("currentPassword", "not it at all", "newPassword", "violet harbour keyring 77"))))
			.andExpect(status().isBadRequest());
		getWithToken("/api/v1/me/classes", s.token()).andExpect(status().isForbidden());
		this.mvc.perform(MockMvcRequestBuilders.put("/api/v1/me/password").header("Authorization", "Bearer " + s.token())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("currentPassword", INITIAL, "newPassword", "violet harbour keyring 77"))))
			.andExpect(status().isNoContent());
		getWithToken("/api/v1/me/classes", s.token()).andExpect(status().isOk());
		getWithToken("/api/v1/me", s.token()).andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(false));
	}

	@Test
	void signingOutEverywhereStaysPossibleAndPeopleWhoWereNeverAskedAreNeverRefused() throws Exception {
		Student s = studentWithAdminPassword();
		this.interceptor.enforce(true);
		this.mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/logout-all").header("Authorization", "Bearer " + s.token()))
			.andExpect(status().isNoContent());
		// somebody who was never asked is never refused
		Persona admin = this.personas.get(com.nemaz.school.support.Personas.Name.SCHOOL_ADMIN_A);
		this.mvc.perform(MockMvcRequestBuilders.get("/api/v1/me/classes").with(admin.bearer())).andExpect(status().isOk());
	}

}
