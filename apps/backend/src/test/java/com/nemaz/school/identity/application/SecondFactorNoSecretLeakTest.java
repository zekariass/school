package com.nemaz.school.identity.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.identity.api.AuthController.SecondFactorChallengeResponse;
import com.nemaz.school.identity.api.AuthController.SecondFactorVerifyRequest;
import com.nemaz.school.identity.api.MfaController.RecoveryCodesResponse;
import com.nemaz.school.identity.api.MfaController.SecondFactorCodeRequest;
import com.nemaz.school.identity.api.MfaController.SecondFactorEnrolment;
import com.nemaz.school.identity.infrastructure.MfaStore;
import com.nemaz.school.support.RecordingPushSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * U-51 canary: the TOTP secret, the codes, the recovery codes and the challenge tokens exist where they must (the answer that shows
 * them once) and nowhere else: not in the audit log, the stored events, the notifications, the pushes, the factor and challenge rows
 * (sealed or hashed) or the application log; and the request and answer objects redact themselves.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class SecondFactorNoSecretLeakTest extends SecondFactorTestSupport {

	@Autowired
	RecordingPushSender pushes;

	@Test
	void secretsCodesAndChallengesAreNeverStoredInTheClearOrLogged(CapturedOutput output) throws Exception {
		List<String> secrets = new ArrayList<>();
		TestUser user = userWithPhone();
		setPassword(user.id());
		String token = token(user.id());
		JsonNode started = read(call(HttpMethod.POST, "/api/v1/me/mfa/totp", token, null).andExpect(status().isOk()));
		String base32 = started.get("secret").asString();
		secrets.add(base32);
		secrets.add(started.get("otpauthUri").asString());
		byte[] secret = Totp.fromBase32(base32);
		String first = code(secret);
		JsonNode confirmed = read(call(HttpMethod.POST, "/api/v1/me/mfa/totp/confirm", token, Map.of("code", first)).andExpect(status().isOk()));
		List<String> recovery = new ArrayList<>();
		confirmed.get("recoveryCodes").forEach((c) -> recovery.add(c.asString()));
		secrets.addAll(recovery);
		recovery.forEach((c) -> secrets.add(c.replace("-", "")));
		nextStep();

		// a sign-in with a TOTP code, one with a recovery code, a wrong answer and a step-up
		for (String answer : List.of(code(secret), recovery.get(0))) {
			JsonNode challenge = read(postJson("/api/v1/auth/password", Map.of("identifier", user.phone(), "password", PASSWORD))
				.andExpect(status().isAccepted()));
			String challengeToken = challenge.get("challengeToken").asString();
			secrets.add(challengeToken);
			postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", challengeToken, "code", "abcde-fghjk")).andExpect(status().isBadRequest());
			JsonNode tokens = read(postJson("/api/v1/auth/mfa/verify", Map.of("challengeToken", challengeToken, "code", answer))
				.andExpect(status().isOk()));
			secrets.add(tokens.get("refreshToken").asString());
			nextStep();
		}
		call(HttpMethod.POST, "/api/v1/me/mfa/verify", token, Map.of("code", code(secret))).andExpect(status().isNoContent());
		nextStep();
		JsonNode replaced = read(call(HttpMethod.POST, "/api/v1/me/mfa/recovery-codes", token, Map.of("code", code(secret)))
			.andExpect(status().isOk()));
		replaced.get("recoveryCodes").forEach((c) -> secrets.add(c.asString()));
		// the six-digit codes are too short to search for safely; the secret they come from is in the list
		assertThat(secrets).hasSizeGreaterThan(25);

		// let the asynchronous listeners (notifications, pushes) run
		Thread.sleep(2500);

		String envelope = this.jdbc.queryForObject("select secret_envelope from user_mfa_factors where user_id = ?", String.class, user.id());
		assertThat(envelope).doesNotContain(base32);
		for (String value : secrets) {
			String like = "%" + value + "%";
			String label = value.substring(0, 3) + "...";
			assertThat(count("select count(*) from audit_logs where cast(metadata as text) like ? or cast(changes as text) like ?", like, like))
				.as("audit " + label).isZero();
			assertThat(count("select count(*) from event_publication where serialized_event like ?", like)).as("events " + label).isZero();
			assertThat(count("select count(*) from notifications where title like ? or body like ? or cast(data as text) like ?", like, like, like))
				.as("notifications " + label).isZero();
			assertThat(count("select count(*) from user_mfa_factors f where cast(f as text) like ?", like)).as("factors " + label).isZero();
			assertThat(count("select count(*) from user_mfa_recovery_codes r where cast(r as text) like ?", like)).as("recovery " + label).isZero();
			assertThat(count("select count(*) from mfa_challenges c where cast(c as text) like ?", like)).as("challenges " + label).isZero();
			assertThat(output.getAll()).as("log " + label).doesNotContain(value);
		}
		for (Object push : this.pushes.sent()) {
			for (String value : secrets) {
				assertThat(push.toString()).doesNotContain(value);
			}
		}
		assertThat(output.getAll()).doesNotContain("QbnSk3gsxUxdjDcmaG0FY4QSbIDb6jEWRtParbk8DBE=");
	}

	@Test
	void requestsAndAnswersRedactThemselves() {
		String secret = "SECRETSECRETSECRETSECRE";
		assertThat(new SecondFactorEnrolment(secret, "otpauth://totp/x?secret=" + secret, 900).toString()).doesNotContain(secret);
		assertThat(new RecoveryCodesResponse(List.of(secret)).toString()).doesNotContain(secret);
		assertThat(new SecondFactorCodeRequest(secret).toString()).doesNotContain(secret);
		assertThat(new SecondFactorVerifyRequest(secret, secret).toString()).doesNotContain(secret);
		assertThat(new SecondFactorChallengeResponse(secret, 300, List.of("TOTP")).toString()).doesNotContain(secret);
		assertThat(new MfaService.Enrolment(secret, secret, 900).toString()).doesNotContain(secret);
		assertThat(new MfaService.IssuedChallenge(secret, 300).toString()).doesNotContain(secret);
		assertThat(new MfaStore.Factor(UUID.randomUUID(), "ACTIVE", "v1.k." + secret, 1L, Instant.now(), Instant.now()).toString())
			.doesNotContain(secret);
	}

}
