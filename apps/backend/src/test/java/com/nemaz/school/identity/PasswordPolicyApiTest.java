package com.nemaz.school.identity;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.identity.application.TokenService.TokenPair;
import com.nemaz.school.support.Personas;
import com.nemaz.school.support.SchoolApiTestSupport;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The password rules through the API (a user's own change and an administrator's initial password), the argon2id
 * parameters and the re-hash of older hashes on sign-in, the limit on password changes and the generic notice to the owner.
 */
@IntegrationTest
class PasswordPolicyApiTest extends SchoolApiTestSupport {

	@Autowired
	PasswordEncoder encoder;

	@Autowired
	org.springframework.cache.CacheManager caches;

	private ResultActions change(TokenPair tokens, String current, String next) throws Exception {
		Map<String, String> body = (current != null) ? Map.of("currentPassword", current, "newPassword", next)
				: Map.of("newPassword", next);
		return this.mvc.perform(put("/api/v1/me/password").header("Authorization", "Bearer " + tokens.accessToken())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(body)));
	}

	private TestUser named(String given, String email) {
		TestUser user = user(Personas.newPhone(), email, "ACTIVE", true);
		this.jdbc.update("update users set given_name = ?, display_name = ? where id = ?", given, given + " Example", user.id());
		return user;
	}

	private int notices(UUID userId) {
		Integer n = this.jdbc.queryForObject("select count(*) from notifications where type_code = 'SIGN_IN_CHANGED' and user_id = ?",
				Integer.class, userId);
		return (n != null) ? n : 0;
	}

	@Test
	void aNewPasswordFollowsEveryRuleAndTheOwnerIsToldAfterwards() throws Exception {
		TestUser user = named("Leonora", "leonora" + System.nanoTime() + "@example.org");
		TokenPair tokens = session(user.id());
		change(tokens, null, "elevenchars").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("password.too_weak"))
			.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("12")));
		// over 128 characters: refused by the request's own validation before the policy runs
		change(tokens, null, "x".repeat(129)).andExpect(status().isBadRequest());
		change(tokens, null, "Password2024!").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("password.too_common"));
		change(tokens, null, "qwertyuiopqw").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("password.too_common"));
		change(tokens, null, "dear leonora 2026").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("password.contains_personal_info"));
		change(tokens, null, "x " + user.email().substring(0, user.email().indexOf('@')) + " x").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("password.contains_personal_info"));
		String phoneTail = user.phone().substring(user.phone().length() - 7);
		change(tokens, null, "my number " + phoneTail).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("password.contains_personal_info"));
		// a refused password never comes back in the answer
		String answer = change(tokens, null, "Password2024!").andReturn().getResponse().getContentAsString();
		assertThat(answer).doesNotContain("Password2024!");
		assertThat(notices(user.id())).isZero();

		change(tokens, null, "plum orbit lantern 51").andExpect(status().isNoContent());
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(notices(user.id())).isEqualTo(1));
		change(tokens, "plum orbit lantern 51", "violet harbour keyring 77").andExpect(status().isNoContent());
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(notices(user.id())).isEqualTo(2));
		// the notice is generic: no password, no kind of change, no name of who changed it
		String texts = this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(cast(data as text), '') from notifications where type_code = 'SIGN_IN_CHANGED' and user_id = ?",
				String.class, user.id()).toString();
		assertThat(texts).doesNotContain("plum").doesNotContain("violet").doesNotContain("Leonora");
		// and the type cannot be switched off
		assertThat(this.jdbc.queryForObject("select user_can_disable from notification_types where code = 'SIGN_IN_CHANGED'",
				Boolean.class)).isFalse();
	}

	@Test
	void anAdministratorsInitialPasswordFollowsTheRulesAndTheStudentIsTold() throws Exception {
		UUID schoolId = this.personas.newSchool("Password rules school");
		var admin = this.personas.schoolAdmin(schoolId, "password-rules-admin");
		this.jdbc.update("insert into settings (key, scope_type, school_id, value) values (?, 'SCHOOL', ?, ?::jsonb)",
				"students.password_login.enabled", schoolId, "true");
		this.caches.getCache("school-configuration").clear();
		UUID student = this.personas.newStudent(schoolId, "Older Kid");
		String username = "ok" + Long.toString(System.nanoTime(), 36);
		this.jdbc.update("update users set username = ? where id = ?", username, student);
		String url = school(schoolId) + "/students/" + student + "/password";
		assertThat(errorCode(post(url, admin, Map.of("password", "short"), 400))).isEqualTo("password.too_weak");
		assertThat(errorCode(post(url, admin, Map.of("password", "football2024"), 400))).isEqualTo("password.too_common");
		assertThat(errorCode(post(url, admin, Map.of("password", "hi " + username + " today"), 400)))
			.isEqualTo("password.contains_personal_info");
		post(url, admin, Map.of("password", "kebab-fiddle-oyster"), 204);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(notices(student)).isEqualTo(1));
	}

	@Test
	void newHashesUseTheOwaspParametersAndOlderHashesAreUpgradedAtSignIn() throws Exception {
		assertThat(this.encoder.encode("plum orbit lantern 51")).startsWith("$argon2id$v=19$m=19456,t=2,p=1$");

		TestUser user = user(Personas.newPhone(), "old-hash" + System.nanoTime() + "@example.org", "ACTIVE", true);
		String old = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode("plum orbit lantern 51");
		assertThat(old).startsWith("$argon2id$v=19$m=16384,t=2,p=1$");
		this.jdbc.update("insert into password_credentials (user_id, password_hash) values (?, ?)", user.id(), old);

		// a wrong password changes nothing
		postJson("/api/v1/auth/password", Map.of("identifier", user.email(), "password", "not the password"))
			.andExpect(status().isBadRequest());
		assertThat(hash(user.id())).isEqualTo(old);

		postJson("/api/v1/auth/password", Map.of("identifier", user.email(), "password", "plum orbit lantern 51"))
			.andExpect(status().isOk());
		String upgraded = hash(user.id());
		assertThat(upgraded).startsWith("$argon2id$v=19$m=19456,t=2,p=1$").isNotEqualTo(old);
		assertThat(this.jdbc.queryForObject("select must_change from password_credentials where user_id = ?", Boolean.class,
				user.id())).isFalse();
		postJson("/api/v1/auth/password", Map.of("identifier", user.email(), "password", "plum orbit lantern 51"))
			.andExpect(status().isOk());
		assertThat(hash(user.id())).isEqualTo(upgraded);
	}

	@Test
	void passwordChangesAreLimitedPerAccount() throws Exception {
		TestUser user = userWithPhone();
		this.jdbc.update("insert into password_credentials (user_id, password_hash) values (?, ?)", user.id(),
				this.encoder.encode("plum orbit lantern 51"));
		TokenPair tokens = session(user.id());
		for (int i = 0; i < 10; i++) {
			change(tokens, "wrong current " + i, "violet harbour keyring 77").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("password.current_invalid"));
		}
		change(tokens, "plum orbit lantern 51", "violet harbour keyring 77").andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("auth.rate_limited"));
	}

	private String hash(UUID userId) {
		return this.jdbc.queryForObject("select password_hash from password_credentials where user_id = ?", String.class, userId);
	}

}
