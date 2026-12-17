package com.nemaz.school.identity.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.support.AuthTestSupport;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** U-51 test helpers: enrol an account through the API, compute its codes on the test clock, call endpoints with a token. */
abstract class SecondFactorTestSupport extends AuthTestSupport {

	static final String PASSWORD = "Violet kettle drums 2026!";

	/** An account with an ACTIVE second factor, the token of the session that enrolled (verified) and its recovery codes. */
	record Enrolled(UUID userId, String token, byte[] secret, List<String> recoveryCodes) {
	}

	ResultActions call(HttpMethod method, String url, String token, Object body, String... headers) throws Exception {
		MockHttpServletRequestBuilder builder = request(method, url).with(from(randomIp()));
		if (token != null) {
			builder = builder.header("Authorization", "Bearer " + token);
		}
		for (int i = 0; i + 1 < headers.length; i += 2) {
			builder = builder.header(headers[i], headers[i + 1]);
		}
		if (body != null) {
			builder = builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body));
		}
		return this.mvc.perform(builder);
	}

	/** A new session of the account, which has not proved the second factor. */
	String token(UUID userId) {
		return session(userId).accessToken();
	}

	/** The code of the current step on the test clock. */
	String code(byte[] secret) {
		return Totp.codeAt(secret, Totp.stepAt(this.clock.instant()));
	}

	/** Moves the test clock to the next 30-second step, so that the next code is a new one. */
	void nextStep() {
		this.clock.advance(Duration.ofSeconds(Totp.PERIOD));
	}

	/** Switches the second factor on for the account through the API. */
	Enrolled enrol(UUID userId) throws Exception {
		String token = token(userId);
		JsonNode started = read(call(HttpMethod.POST, "/api/v1/me/mfa/totp", token, null).andExpect(status().isOk()));
		byte[] secret = Totp.fromBase32(started.get("secret").asString());
		JsonNode confirmed = read(call(HttpMethod.POST, "/api/v1/me/mfa/totp/confirm", token, Map.of("code", code(secret)))
			.andExpect(status().isOk()));
		List<String> recovery = new ArrayList<>();
		confirmed.get("recoveryCodes").forEach((c) -> recovery.add(c.asString()));
		nextStep();
		return new Enrolled(userId, token, secret, List.copyOf(recovery));
	}

	/** Sets a first password on the account through the API (a fresh session may). */
	void setPassword(UUID userId) throws Exception {
		call(HttpMethod.PUT, "/api/v1/me/password", token(userId), Map.of("newPassword", PASSWORD)).andExpect(status().isNoContent());
	}

	int count(String sql, Object... args) {
		Integer n = this.jdbc.queryForObject(sql, Integer.class, args);
		return (n != null) ? n : 0;
	}

}
