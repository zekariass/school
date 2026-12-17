package com.nemaz.school.identity.application;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.authorization.RoleCodes;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * U-51 second factor end to end: enrolment, the sign-in challenge (code and password), replay, recovery codes, limits, the session
 * rule for enrolled accounts, the enforcement for privileged accounts, switching off and the notifications.
 */
@IntegrationTest
class SecondFactorTest extends SecondFactorTestSupport {

	@Autowired
	MfaEnforcement enforcement;

	@Autowired
	org.springframework.data.redis.core.StringRedisTemplate redis;

	@AfterEach
	void enforcementBackOff() {
		this.enforcement.enforce(false);
	}

	// ---- enrolment

	@Test
	void enrolmentShowsTheSecretOnceAndNeedsAFirstCode() throws Exception {
		TestUser user = userWithPhone();
		String other = token(user.id());
		String token = token(user.id());
		JsonNode started = read(call(HttpMethod.POST, "/api/v1/me/mfa/totp", token, null).andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store")));
		String secret = started.get("secret").asString();
		assertThat(secret).matches("^[A-Z2-7]{32}$");
		assertThat(started.get("otpauthUri").asString()).startsWith("otpauth://totp/School:")
			.contains("secret=" + secret, "issuer=School", "digits=6", "period=30")
			.doesNotContain(user.phone().substring(1));
		assertThat(started.get("expiresIn").asLong()).isEqualTo(900);
		// only sealed: the envelope names the test key and holds no readable secret
		String envelope = this.jdbc.queryForObject("select secret_envelope from user_mfa_factors where user_id = ?", String.class, user.id());
		assertThat(envelope).startsWith("v1.t1.").doesNotContain(secret);
		call(HttpMethod.GET, "/api/v1/me/mfa", token, null).andExpect(status().isOk())
			.andExpect(jsonPath("$.pending").value(true))
			.andExpect(jsonPath("$.enrolled").value(false));

		byte[] raw = Totp.fromBase32(secret);
		String wrong = code(raw).equals("000000") ? "111111" : "000000";
		call(HttpMethod.POST, "/api/v1/me/mfa/totp/confirm", token, Map.of("code", wrong)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.invalid_code"));
		JsonNode confirmed = read(call(HttpMethod.POST, "/api/v1/me/mfa/totp/confirm", token, Map.of("code", code(raw)))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store")));
		assertThat(confirmed.get("recoveryCodes")).hasSize(10);
		confirmed.get("recoveryCodes").forEach((c) -> assertThat(c.asString()).matches("^[a-z2-9]{5}-[a-z2-9]{5}$"));

		call(HttpMethod.GET, "/api/v1/me/mfa", token, null).andExpect(status().isOk())
			.andExpect(jsonPath("$.enrolled").value(true))
			.andExpect(jsonPath("$.pending").value(false))
			.andExpect(jsonPath("$.sessionVerified").value(true))
			.andExpect(jsonPath("$.recoveryCodesLeft").value(10))
			.andExpect(jsonPath("$.stepUpValidUntil").isString());
		call(HttpMethod.GET, "/api/v1/me", token, null).andExpect(status().isOk())
			.andExpect(jsonPath("$.secondFactor.enrolled").value(true))
			.andExpect(jsonPath("$.secondFactor.sessionVerified").value(true));
		// the other session never proved the factor: it ended
		call(HttpMethod.GET, "/api/v1/me", other, null).andExpect(status().isUnauthorized());
		call(HttpMethod.POST, "/api/v1/me/mfa/totp", token, null).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("mfa.already_enrolled"));
		// the recovery codes are stored as keyed hashes only
		for (JsonNode c : confirmed.get("recoveryCodes")) {
			String plain = c.asString().replace("-", "");
			assertThat(count("select count(*) from user_mfa_recovery_codes where user_id = ? and (code_hash like ? or code_hash like ?)", user.id(),
					"%" + plain + "%", "%" + c.asString() + "%")).isZero();
		}
		assertThat(count("select count(*) from audit_logs where target_id = ? and action = 'identity.mfa.enrol' and outcome = 'SUCCESS'", user.id()))
			.isEqualTo(1);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
				count("select count(*) from notifications where type_code = 'SIGN_IN_CHANGED' and user_id = ?", user.id())).isEqualTo(1));
	}

	@Test
	void aShownSecretWaitsFifteenMinutesForItsFirstCode() throws Exception {
		TestUser user = userWithPhone();
		JsonNode started = read(call(HttpMethod.POST, "/api/v1/me/mfa/totp", token(user.id()), null).andExpect(status().isOk()));
		byte[] secret = Totp.fromBase32(started.get("secret").asString());
		this.clock.advance(Duration.ofMinutes(16));
		call(HttpMethod.POST, "/api/v1/me/mfa/totp/confirm", token(user.id()), Map.of("code", code(secret)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("mfa.enrolment_expired"));
		call(HttpMethod.POST, "/api/v1/me/mfa/totp/confirm", token(userWithPhone().id()), Map.of("code", "123456"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("mfa.not_pending"));
	}

	@Test
	void anAccountManagedByASchoolCannotEnrol() throws Exception {
		UUID student = this.personas.newStudent(this.personas.newSchool("Managed account school"), "mfa-managed-student");
		call(HttpMethod.POST, "/api/v1/me/mfa/totp", token(student), null).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("mfa.not_available"));
	}

	// ---- the sign-in challenge

	@Test
	void aCodeSignInOfAnEnrolledAccountNeedsTheSecondFactorBeforeAnyToken() throws Exception {
		TestUser user = userWithPhone();
		Enrolled enrolled = enrol(user.id());
		requestOtp(user.phone()).andExpect(status().isAccepted());
		String otp = this.messages.awaitCode(user.phone());
		JsonNode challenge = read(verifyOtp(user.phone(), otp).andExpect(status().isAccepted())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(jsonPath("$.accessToken").doesNotExist())
			.andExpect(jsonPath("$.refreshToken").doesNotExist())
			.andExpect(jsonPath("$.expiresIn").value(300))
			.andExpect(jsonPath("$.methods[0]").value("TOTP")));
		String challengeToken = challenge.get("challengeToken").asString();
		assertThat(challengeToken).hasSize(43);
		assertThat(count("select count(*) from mfa_challenges where token_hash = ?", challengeToken)).as("only a hash is stored").isZero();

		String code = code(enrolled.secret());
		String wrong = code.equals("000000") ? "111111" : "000000";
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", challengeToken, "code", wrong)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.invalid_code"));
		JsonNode tokens = read(postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", challengeToken, "code", code))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(jsonPath("$.tokenType").value("Bearer")));
		call(HttpMethod.GET, "/api/v1/me/mfa", tokens.get("accessToken").asString(), null).andExpect(status().isOk())
			.andExpect(jsonPath("$.sessionVerified").value(true));
		call(HttpMethod.GET, "/api/v1/reference/languages", tokens.get("accessToken").asString(), null).andExpect(status().isOk());
		// single use
		nextStep();
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", challengeToken, "code", code(enrolled.secret())))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.challenge_invalid"));
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", "not-a-token", "code", "123456")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.challenge_invalid"));
		assertThat(this.jdbc.queryForObject("select last_login_at is not null from users where id = ?", Boolean.class, user.id())).isTrue();
		assertThat(count("select count(*) from audit_logs where target_id = ? and action = 'auth.mfa.verify' and outcome = 'FAILURE'", user.id()))
			.isEqualTo(1);
	}

	@Test
	void aPasswordSignInOfAnEnrolledAccountNeedsTheSecondFactorToo() throws Exception {
		TestUser user = userWithPhone();
		setPassword(user.id());
		Enrolled enrolled = enrol(user.id());
		JsonNode challenge = read(postJson("/api/v1/auth/password", Map.of("identifier", user.phone(), "password", PASSWORD))
			.andExpect(status().isAccepted()));
		postJson("/api/v1/auth/mfa/verify",
				Map.of("challengeToken", challenge.get("challengeToken").asString(), "code", code(enrolled.secret())))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accessToken").isString());
		assertThat(this.jdbc.queryForObject("""
				select auth_method from auth_sessions s join auth_session_mfa m on m.token_family_id = s.token_family_id
				where s.user_id = ? order by s.created_at desc limit 1""", String.class, user.id())).isEqualTo("PASSWORD");
	}

	@Test
	void aCodeIsNeverAcceptedTwice() throws Exception {
		TestUser user = userWithPhone();
		Enrolled enrolled = enrol(user.id());
		String code = code(enrolled.secret());
		call(HttpMethod.POST, "/api/v1/me/mfa/verify", enrolled.token(), Map.of("code", code)).andExpect(status().isNoContent());
		call(HttpMethod.POST, "/api/v1/me/mfa/verify", enrolled.token(), Map.of("code", code)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.invalid_code"));
		assertThat(count("""
				select count(*) from audit_logs where target_id = ? and action = 'identity.mfa.verify' and outcome = 'FAILURE'
				  and metadata ->> 'reason' = 'replayed_code'""", user.id())).isEqualTo(1);
		// and not at sign-in either
		requestOtp(user.phone()).andExpect(status().isAccepted());
		JsonNode challenge = read(verifyOtp(user.phone(), this.messages.awaitCode(user.phone())).andExpect(status().isAccepted()));
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", challenge.get("challengeToken").asString(), "code", code))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.invalid_code"));
	}

	@Test
	void aChallengeAllowsFiveAnswersAndLivesFiveMinutes() throws Exception {
		TestUser user = userWithPhone();
		setPassword(user.id());
		Enrolled enrolled = enrol(user.id());
		String challenge = passwordChallenge(user);
		String wrong = code(enrolled.secret()).equals("000000") ? "111111" : "000000";
		for (int i = 0; i < 5; i++) {
			postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", challenge, "code", wrong)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("mfa.invalid_code"));
		}
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", challenge, "code", code(enrolled.secret())))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.challenge_invalid"));

		// a new challenge ends the older one; a challenge expires after five minutes
		TestUser second = userWithPhone();
		setPassword(second.id());
		Enrolled other = enrol(second.id());
		String older = passwordChallenge(second);
		String newer = passwordChallenge(second);
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", older, "code", code(other.secret()))).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.challenge_invalid"));
		this.clock.advance(Duration.ofMinutes(5).plusSeconds(1));
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", newer, "code", code(other.secret()))).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.challenge_invalid"));
	}

	@Test
	void recoveryCodesWorkOnceAndCanBeReplaced() throws Exception {
		TestUser user = userWithPhone();
		setPassword(user.id());
		Enrolled enrolled = enrol(user.id());
		String first = enrolled.recoveryCodes().get(0);
		// typed loosely: upper case, a space instead of the hyphen
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", passwordChallenge(user), "code", first.toUpperCase().replace("-", " ")))
			.andExpect(status().isOk());
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", passwordChallenge(user), "code", first)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("mfa.invalid_code"));
		call(HttpMethod.GET, "/api/v1/me/mfa", enrolled.token(), null).andExpect(jsonPath("$.recoveryCodesLeft").value(9));

		JsonNode replaced = read(call(HttpMethod.POST, "/api/v1/me/mfa/recovery-codes", enrolled.token(), Map.of("code", code(enrolled.secret())))
			.andExpect(status().isOk()));
		assertThat(replaced.get("recoveryCodes")).hasSize(10);
		postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", passwordChallenge(user), "code", enrolled.recoveryCodes().get(1)))
			.andExpect(status().isBadRequest());
		postJson("/api/v1/auth/mfa/verify",
				Map.of("challengeToken", passwordChallenge(user), "code", replaced.get("recoveryCodes").get(0).asString()))
			.andExpect(status().isOk());
		// the password, the enrolment, each recovery code used and the new set are told to the owner: five notices
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
				count("select count(*) from notifications where type_code = 'SIGN_IN_CHANGED' and user_id = ?", user.id())).isEqualTo(5));
	}

	@Test
	void codeChecksAreLimitedPerAccount() throws Exception {
		TestUser user = userWithPhone();
		Enrolled enrolled = enrol(user.id());
		String wrong = "000000".equals(code(enrolled.secret())) ? "111111" : "000000";
		// the enrolment's own confirmation was the first check of the window
		for (int i = 0; i < 9; i++) {
			call(HttpMethod.POST, "/api/v1/me/mfa/verify", enrolled.token(), Map.of("code", wrong)).andExpect(status().isBadRequest());
		}
		call(HttpMethod.POST, "/api/v1/me/mfa/verify", enrolled.token(), Map.of("code", code(enrolled.secret())))
			.andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("auth.rate_limited"))
			.andExpect(header().exists("Retry-After"));
	}

	// ---- sessions of enrolled accounts, privileged accounts

	@Test
	void everySessionOfAnEnrolledAccountMustProveTheFactor() throws Exception {
		TestUser user = userWithPhone();
		Enrolled enrolled = enrol(user.id());
		String unproved = token(user.id());
		call(HttpMethod.GET, "/api/v1/reference/languages", unproved, null).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("mfa.verification_required"));
		call(HttpMethod.GET, "/api/v1/me", unproved, null).andExpect(status().isOk())
			.andExpect(jsonPath("$.secondFactor.enrolled").value(true))
			.andExpect(jsonPath("$.secondFactor.sessionVerified").value(false));
		call(HttpMethod.POST, "/api/v1/me/mfa/verify", unproved, Map.of("code", code(enrolled.secret()))).andExpect(status().isNoContent());
		call(HttpMethod.GET, "/api/v1/reference/languages", unproved, null).andExpect(status().isOk());
	}

	@Test
	void withEnforcementOnPrivilegedAccountsMustEnrolBeforeAnythingElse() throws Exception {
		this.enforcement.enforce(true);
		UUID school = this.personas.newSchool("Second factor school");
		Persona admin = this.personas.schoolAdmin(school, "mfa-school-admin");
		call(HttpMethod.GET, "/api/v1/me", admin.accessToken(), null).andExpect(status().isOk())
			.andExpect(jsonPath("$.secondFactor.required").value(true))
			.andExpect(jsonPath("$.secondFactor.enrolled").value(false));
		call(HttpMethod.GET, "/api/v1/platform/schools/" + school, admin.accessToken(), null).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("mfa.enrolment_required"));
		call(HttpMethod.GET, "/api/v1/meta", admin.accessToken(), null).andExpect(status().isOk());
		call(HttpMethod.GET, "/api/v1/me/mfa", admin.accessToken(), null).andExpect(status().isOk())
			.andExpect(jsonPath("$.required").value(true));
		// the restricted session may enrol, and then it is a normal session
		JsonNode started = read(call(HttpMethod.POST, "/api/v1/me/mfa/totp", admin.accessToken(), null).andExpect(status().isOk()));
		byte[] secret = Totp.fromBase32(started.get("secret").asString());
		call(HttpMethod.POST, "/api/v1/me/mfa/totp/confirm", admin.accessToken(), Map.of("code", code(secret))).andExpect(status().isOk());
		call(HttpMethod.GET, "/api/v1/platform/schools/" + school, admin.accessToken(), null).andExpect(status().isOk());

		// platform staff are privileged; teachers, guardians and people without roles are not
		Persona staff = this.personas.withRole("mfa-platform-staff", "SUPPORT_AGENT", AccessScope.platform());
		call(HttpMethod.GET, "/api/v1/reference/languages", staff.accessToken(), null).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("mfa.enrolment_required"));
		for (Persona person : List.of(this.personas.get(com.nemaz.school.support.Personas.Name.TEACHER_LEAD_A),
				this.personas.get(com.nemaz.school.support.Personas.Name.GUARDIAN_A1), this.personas.newUser("mfa-plain"))) {
			call(HttpMethod.GET, "/api/v1/reference/languages", person.accessToken(), null).andExpect(status().isOk());
		}
		// switched off: the same staff member passes
		this.enforcement.enforce(false);
		call(HttpMethod.GET, "/api/v1/reference/languages", staff.accessToken(), null).andExpect(status().isOk());
	}

	// ---- switching off, reset by a platform administrator

	@Test
	void switchingOffNeedsAFreshCodeAndEndsTheOtherSessions() throws Exception {
		TestUser user = userWithPhone();
		Enrolled enrolled = enrol(user.id());
		call(HttpMethod.POST, "/api/v1/me/mfa/verify", token(user.id()), Map.of("code", code(enrolled.secret())))
			.andExpect(status().isNoContent());
		nextStep();
		String other = this.tx.execute((s) -> this.tokenService.startSession(user.id(), com.nemaz.school.identity.domain.AuthMethod.OTP, true))
			.accessToken();
		call(HttpMethod.POST, "/api/v1/me/mfa/disable", enrolled.token(), Map.of("code", "999999")).andExpect(status().isBadRequest());
		call(HttpMethod.POST, "/api/v1/me/mfa/disable", enrolled.token(), Map.of("code", code(enrolled.secret())))
			.andExpect(status().isNoContent());
		assertThat(count("select count(*) from user_mfa_factors where user_id = ?", user.id())).isZero();
		assertThat(count("select count(*) from user_mfa_recovery_codes where user_id = ?", user.id())).isZero();
		call(HttpMethod.GET, "/api/v1/me", other, null).andExpect(status().isUnauthorized());
		call(HttpMethod.GET, "/api/v1/me/mfa", enrolled.token(), null).andExpect(jsonPath("$.enrolled").value(false));
		call(HttpMethod.POST, "/api/v1/me/mfa/disable", enrolled.token(), Map.of("code", "123456")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("mfa.not_enrolled"));
		// a code sign-in gives tokens directly again
		requestOtp(user.phone()).andExpect(status().isAccepted());
		verifyOtp(user.phone(), this.messages.awaitCode(user.phone())).andExpect(status().isOk());
	}

	@Test
	void aPlatformAdministratorResetsAnotherAccountsFactorWithAFreshFactorOfTheirOwn() throws Exception {
		Persona adminPersona = this.personas.withRole("mfa-reset-admin", RoleCodes.PLATFORM_ADMIN, AccessScope.platform());
		Enrolled admin = enrol(adminPersona.userId());
		TestUser target = userWithPhone();
		Enrolled targetFactor = enrol(target.id());
		String url = "/api/v1/platform/users/" + target.id() + "/mfa/reset";

		// a stale proof: step-up first
		this.clock.advance(Duration.ofMinutes(11));
		call(HttpMethod.POST, url, admin.token(), Map.of("reasonCode", "LOST_DEVICE")).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("mfa.step_up_required"));
		call(HttpMethod.POST, "/api/v1/me/mfa/verify", admin.token(), Map.of("code", code(admin.secret()))).andExpect(status().isNoContent());
		call(HttpMethod.POST, url, admin.token(), Map.of("reasonCode", "LOST_DEVICE")).andExpect(status().isNoContent());

		assertThat(count("select count(*) from user_mfa_factors where user_id = ?", target.id())).isZero();
		call(HttpMethod.GET, "/api/v1/me", targetFactor.token(), null).andExpect(status().isUnauthorized());
		assertThat(count("""
				select count(*) from audit_logs where target_id = ? and action = 'identity.mfa.reset' and actor_user_id = ?
				  and metadata ->> 'reasonCode' = 'LOST_DEVICE'""", target.id(), admin.userId())).isEqualTo(1);
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
				count("select count(*) from notifications where type_code = 'SIGN_IN_CHANGED' and user_id = ?", target.id())).isEqualTo(2));
		call(HttpMethod.POST, url, admin.token(), Map.of("reasonCode", "OTHER")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("mfa.not_enrolled"));
		call(HttpMethod.POST, "/api/v1/platform/users/" + admin.userId() + "/mfa/reset", admin.token(), Map.of("reasonCode", "OTHER"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("mfa.cannot_reset_self"));
		call(HttpMethod.POST, "/api/v1/platform/users/" + UUID.randomUUID() + "/mfa/reset", admin.token(), Map.of("reasonCode", "OTHER"))
			.andExpect(status().isNotFound());
		// moderators and support agents may not
		Persona moderator = this.personas.withRole("mfa-reset-moderator", "PLATFORM_MODERATOR", AccessScope.platform());
		call(HttpMethod.POST, url, moderator.accessToken(), Map.of("reasonCode", "OTHER")).andExpect(status().isForbidden());
		// the account signs in with its first factor only again
		requestOtp(target.phone()).andExpect(status().isAccepted());
		verifyOtp(target.phone(), this.messages.awaitCode(target.phone())).andExpect(status().isOk());
	}

	@Test
	void theSearchSaysWhetherAnAccountHasASecondFactor() throws Exception {
		Persona admin = this.personas.withRole("mfa-search-admin", RoleCodes.PLATFORM_ADMIN, AccessScope.platform());
		TestUser user = userWithPhone();
		call(HttpMethod.POST, "/api/v1/platform/users/search", admin.accessToken(), Map.of("id", user.id().toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.secondFactor").value(false));
		enrol(user.id());
		call(HttpMethod.POST, "/api/v1/platform/users/search", admin.accessToken(), Map.of("id", user.id().toString()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.secondFactor").value(true));
	}

	// ---- a sign-in on a new device

	@Test
	void aSignInOnANewDeviceIsToldToTheOwner() throws Exception {
		TestUser user = userWithPhone();
		setPassword(user.id());
		String deviceA = "AAAAAAAAAAAAAAAAAAAAAA-device-one";
		String deviceB = "BBBBBBBBBBBBBBBBBBBBBB-device-two";
		Map<String, String> body = Map.of("identifier", user.phone(), "password", PASSWORD);
		// the first sign-in of an account is never "a new device"; the same device again neither
		call(HttpMethod.POST, "/api/v1/auth/password", null, body, SignInDevices.HEADER, deviceA).andExpect(status().isOk());
		call(HttpMethod.POST, "/api/v1/auth/password", null, body, SignInDevices.HEADER, deviceA).andExpect(status().isOk());
		// another device, and a client that does not say which device it is
		call(HttpMethod.POST, "/api/v1/auth/password", null, body, SignInDevices.HEADER, deviceB).andExpect(status().isOk());
		call(HttpMethod.POST, "/api/v1/auth/password", null, body).andExpect(status().isOk());
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(
				count("select count(*) from notifications where type_code = 'SIGN_IN_NEW_DEVICE' and user_id = ?", user.id())).isEqualTo(2));
		assertThat(count("select count(*) from user_devices where user_id = ?", user.id())).isEqualTo(2);
		assertThat(count("select count(*) from user_devices where device_hash like ? or device_hash like ?", "%device-one%", "%device-two%"))
			.isZero();
		assertThat(this.jdbc.queryForObject("select user_can_disable from notification_types where code = 'SIGN_IN_NEW_DEVICE'", Boolean.class))
			.isFalse();
	}

	private String passwordChallenge(TestUser user) throws Exception {
		return read(postJson("/api/v1/auth/password", Map.of("identifier", user.phone(), "password", PASSWORD)).andExpect(status().isAccepted()))
			.get("challengeToken")
			.asString();
	}

}
