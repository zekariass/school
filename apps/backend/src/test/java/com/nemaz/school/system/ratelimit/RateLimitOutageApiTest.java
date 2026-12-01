package com.nemaz.school.system.ratelimit;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.identity.application.TokenService.TokenPair;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas;
import com.nemaz.school.support.SchoolApiTestSupport;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The limiter's backend (Redis) fails: every sign-in, guessing and privileged-read endpoint answers 503
 * {@code rate_limit.unavailable} with {@code Retry-After} and processes nothing (no code sent, no session, no counter, no
 * password change), while the low-risk endpoints and the sessions that already exist keep working.
 */
@IntegrationTest
class RateLimitOutageApiTest extends SchoolApiTestSupport {

	@Autowired
	ControllableRateLimitStore store;

	@Autowired
	PasswordEncoder encoder;

	@AfterEach
	void redisBack() {
		this.store.restore();
	}

	private static void assertUnavailable(ResultActions result) throws Exception {
		MockHttpServletResponse response = result.andReturn().getResponse();
		assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(503);
		assertThat(response.getHeader("Retry-After")).isEqualTo("30");
		assertThat(response.getContentAsString()).contains("rate_limit.unavailable");
	}

	private int count(String sql, Object... args) {
		Integer n = this.jdbc.queryForObject(sql, Integer.class, args);
		return (n != null) ? n : 0;
	}

	@Test
	void classCodeSignInFailsClosedAndTheCodeIsNotLookedUp() throws Exception {
		UUID schoolId = this.personas.newSchool("Outage code school");
		UUID teacherId = this.personas.newTeacher(schoolId, "Outage teacher");
		Persona teacher = this.personas.personaFor("outage-teacher", teacherId);
		UUID classId = this.personas.newClass(schoolId, "Outage 1A");
		this.personas.addTeacherToClass(schoolId, classId, teacherId, "LEAD", null);
		UUID student = this.personas.newStudent(schoolId, "Outage Kid");
		this.personas.addStudentToClass(schoolId, classId, student);
		JsonNode issued = post(school(schoolId) + "/classes/" + classId + "/login-codes", teacher,
				Map.of("type", "TEXT", "studentIds", List.of(student)), 200);
		String code = issued.get(0).get("textCode").asString();
		int failuresBefore = count("select count(*) from audit_logs where action = 'auth.login_code.sign_in'");

		for (State failure : new State[] { State.DOWN, State.TIMEOUT }) {
			this.store.set(failure);
			assertUnavailable(postJson("/api/v1/auth/login-code", Map.of("code", code)));
			assertUnavailable(postJson("/api/v1/auth/login-code", Map.of("code", "ZZZZZ-ZZZZZ")));
		}
		// nothing was processed: no session, no use of the code, no audit row, no failure counted in the database
		assertThat(count("select count(*) from auth_sessions where user_id = ?", student)).isZero();
		assertThat(count("select count(*) from student_login_codes where student_id = ? and last_used_at is not null", student))
			.isZero();
		assertThat(count("select count(*) from audit_logs where action = 'auth.login_code.sign_in'")).isEqualTo(failuresBefore);

		this.store.restore();
		postJson("/api/v1/auth/login-code", Map.of("code", code)).andExpect(
				org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
	}

	@Test
	void otpRequestAndVerifyFailClosedAndNoCodeIsSent() throws Exception {
		String phone = Personas.newPhone();
		user(phone, null, "ACTIVE", true);
		this.store.set(State.DOWN);
		assertUnavailable(requestOtp(phone));
		assertUnavailable(verifyOtp(phone, "123456"));
		assertThat(this.messages.nothingDelivered(phone, java.time.Duration.ofMillis(300))).isTrue();
		assertThat(count("select count(*) from otp_challenges where destination = ?", phone)).isZero();
	}

	@Test
	void passwordSignInFailsClosedAndCountsNoFailure() throws Exception {
		TestUser user = user(Personas.newPhone(), "outage" + System.nanoTime() + "@example.org", "ACTIVE", true);
		this.jdbc.update("insert into password_credentials (user_id, password_hash) values (?, ?)", user.id(),
				this.encoder.encode("plum orbit lantern 51"));
		this.store.set(State.DOWN);
		assertUnavailable(postJson("/api/v1/auth/password", Map.of("identifier", user.email(), "password", "wrong guess")));
		assertUnavailable(postJson("/api/v1/auth/password", Map.of("identifier", user.email(), "password", "plum orbit lantern 51")));
		assertThat(count("select failed_attempts from password_credentials where user_id = ?", user.id())).isZero();
		assertThat(count("select count(*) from auth_sessions where user_id = ?", user.id())).isZero();
	}

	@Test
	void passwordChangeFailsClosedAndThePasswordStays() throws Exception {
		TestUser user = userWithPhone();
		String hash = this.encoder.encode("plum orbit lantern 51");
		this.jdbc.update("insert into password_credentials (user_id, password_hash) values (?, ?)", user.id(), hash);
		TokenPair tokens = session(user.id());
		this.store.set(State.DOWN);
		assertUnavailable(this.mvc.perform(put("/api/v1/me/password").header("Authorization", "Bearer " + tokens.accessToken())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"currentPassword\":\"plum orbit lantern 51\",\"newPassword\":\"violet harbour keyring 77\"}")));
		assertThat(this.jdbc.queryForObject("select password_hash from password_credentials where user_id = ?", String.class,
				user.id())).isEqualTo(hash);
	}

	@Test
	void invitationKeysFailClosed() throws Exception {
		this.store.set(State.DOWN);
		assertUnavailable(postJson("/api/v1/invitations/preview", Map.of("token", "A".repeat(43))));
		assertUnavailable(postJson("/api/v1/invitations/preview", Map.of("code", "ABCDE-FGHJK")));
		assertUnavailable(postJson("/api/v1/invitations/otp", Map.of("token", "A".repeat(43), "phone", Personas.newPhone())));
	}

	@Test
	void privilegedReadsFailClosed() throws Exception {
		Persona agent = this.personas.supportAgent("outage-agent");
		this.store.set(State.DOWN);
		assertUnavailable(this.mvc.perform(MockMvcRequestBuilders.post("/api/v1/platform/users/search")
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("email", "nobody@example.org")))
			.with(agent.bearer())));
	}

	@Test
	void lowRiskEndpointsAndExistingSessionsKeepWorking() throws Exception {
		TestUser user = userWithPhone();
		TokenPair tokens = session(user.id());
		this.store.set(State.DOWN);
		// the public emergency information (OPEN): answered as usual
		MockHttpServletResponse info = this.mvc
			.perform(MockMvcRequestBuilders.get("/api/v1/safety/emergency-info").param("country", "ZZ").with(ClientAddress.fromRandom()))
			.andReturn()
			.getResponse();
		assertThat(info.getStatus()).isNotEqualTo(503);
		// an upload ticket (OPEN)
		MockHttpServletResponse upload = this.mvc
			.perform(MockMvcRequestBuilders.post("/api/v1/media/uploads").header("Authorization", "Bearer " + tokens.accessToken())
				.contentType(MediaType.APPLICATION_JSON)
				.content(this.json.writeValueAsString(Map.of("purpose", "AVATAR", "filename", "a.jpg", "mimeType", "image/jpeg",
						"sizeBytes", 2048))))
			.andReturn()
			.getResponse();
		assertThat(upload.getStatus()).as(upload.getContentAsString()).isEqualTo(201);
		// signed-in people stay signed in: /me and the refresh have no limiter
		getWithToken("/api/v1/me", tokens.accessToken()).andExpect(
				org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
		MockHttpServletResponse refreshed = postJson("/api/v1/auth/refresh", Map.of("refreshToken", tokens.refreshToken()))
			.andReturn()
			.getResponse();
		assertThat(refreshed.getStatus()).as(refreshed.getContentAsString()).isEqualTo(200);
	}

}
