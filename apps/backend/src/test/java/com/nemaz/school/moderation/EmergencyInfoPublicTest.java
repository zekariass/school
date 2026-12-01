package com.nemaz.school.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/**
 * Safeguarding_Rules decision 10 and U-35/U-40 follow-up: the country's emergency text is <b>public</b> (a child on the sign-in
 * screen must see it), limited per client address, and says nothing about the caller.
 */
@IntegrationTest
class EmergencyInfoPublicTest extends AuthTestSupport {

	private static final String URL = "/api/v1/safety/emergency-info";

	@Autowired
	SettingsService settings;

	private MockHttpServletResponse call(String query, String language, String bearer, String ip) throws Exception {
		MockHttpServletRequestBuilder builder = get(URL + query).with(ClientAddress.from(ip));
		if (language != null) {
			builder = builder.header("Accept-Language", language);
		}
		if (bearer != null) {
			builder = builder.header("Authorization", "Bearer " + bearer);
		}
		return this.mvc.perform(builder).andReturn().getResponse();
	}

	private JsonNode body(MockHttpServletResponse response) throws Exception {
		return this.json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
	}

	@Test
	void anAnonymousCallerGetsTheTextInTheirLanguageWithOnlyTheTextTheCountryAndTheReviewedFlag() throws Exception {
		String ip = ClientAddress.random();
		MockHttpServletResponse english = call("?country=ET", null, null, ip);
		assertThat(english.getStatus()).isEqualTo(200);
		JsonNode text = body(english);
		assertThat(text.propertyNames()).containsExactlyInAnyOrder("country", "text", "reviewed");
		assertThat(text.get("country").asString()).isEqualTo("ET");
		assertThat(text.get("text").asString()).containsIgnoringCase("child is in danger");
		assertThat(text.get("reviewed").asBoolean()).isFalse();
		MockHttpServletResponse amharic = call("?country=et", "am", null, ip);
		assertThat(amharic.getStatus()).isEqualTo(200);
		assertThat(body(amharic).get("text").asString()).contains("ሕፃን").doesNotContain("child is in danger");
	}

	@Test
	void theAnswerIsCacheableForAFewMinutesVariesByLanguageAndSetsNoCookiesOrIdentity() throws Exception {
		MockHttpServletResponse response = call("?country=ET", null, null, ClientAddress.random());
		assertThat(response.getHeader("Cache-Control")).contains("public").contains("max-age=300").doesNotContain("no-store");
		assertThat(response.getHeaders("Vary")).anyMatch((v) -> v.contains("Accept-Language"));
		assertThat(response.getHeader("Set-Cookie")).isNull();
		assertThat(response.getCookies()).isEmpty();
		assertThat(response.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("userId");
		// an error answer is not cached for minutes
		MockHttpServletResponse missing = call("?country=KE", null, null, ClientAddress.random());
		assertThat(missing.getHeader("Cache-Control")).doesNotContain("max-age=300");
	}

	@Test
	void whoCallsDoesNotMatterAValidTokenAnExpiredOneAndNoneGiveTheSameAnswer() throws Exception {
		Persona user = this.personas.plainUser();
		String ip = ClientAddress.random();
		String anonymous = call("?country=ET", null, null, ip).getContentAsString(StandardCharsets.UTF_8);
		MockHttpServletResponse signedIn = call("?country=ET", null, user.accessToken(), ip);
		assertThat(signedIn.getStatus()).isEqualTo(200);
		assertThat(signedIn.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(anonymous);
		// a stale or bogus token never blocks the read (the credential is ignored on this public path)
		assertThat(call("?country=ET", null, "not-a-token", ip).getStatus()).isEqualTo(200);
		this.jdbc.update("update users set status = 'SUSPENDED' where id = ?", user.userId());
		try {
			assertThat(call("?country=ET", null, user.accessToken(), ip).getStatus()).isEqualTo(200);
		}
		finally {
			this.jdbc.update("update users set status = 'ACTIVE' where id = ?", user.userId());
		}
	}

	@Test
	void anUnknownCountryAnswersTheLocalizedProblemAndAMissingOrBadOneAnswers400() throws Exception {
		String ip = ClientAddress.random();
		MockHttpServletResponse missing = call("?country=KE", null, null, ip);
		assertThat(missing.getStatus()).isEqualTo(404);
		assertThat(body(missing).get("code").asString()).isEqualTo("safety.emergency_info_not_found");
		assertThat(body(missing).get("detail").asString()).isEqualTo("There is no safety text for this country yet.");
		MockHttpServletResponse amharic = call("?country=KE", "am", null, ip);
		assertThat(amharic.getStatus()).isEqualTo(404);
		assertThat(body(amharic).get("detail").asString()).isEqualTo("ለዚህ አገር ገና የደህንነት ጽሑፍ የለም።");
		assertThat(call("", null, null, ip).getStatus()).isEqualTo(400);
		assertThat(call("?country=XYZ", null, null, ip).getStatus()).isEqualTo(400);
	}

	@Test
	void aClientAddressIsLimitedPerMinuteByASettingAndOthersAreNot() throws Exception {
		String busy = ClientAddress.random();
		String quiet = ClientAddress.random();
		this.settings.set("safeguarding.emergency_info.per_minute", SettingScope.platform(), this.json.valueToTree(3),
				this.personas.platformAdmin().userId());
		try {
			for (int i = 0; i < 3; i++) {
				assertThat(call("?country=ET", null, null, busy).getStatus()).as("call %d", i + 1).isEqualTo(200);
			}
			MockHttpServletResponse limited = call("?country=ET", null, null, busy);
			assertThat(limited.getStatus()).isEqualTo(429);
			assertThat(body(limited).get("code").asString()).isEqualTo("safety.emergency_info_rate_limited");
			assertThat(limited.getHeader("Retry-After")).isNotBlank();
			assertThat(limited.getHeader("Cache-Control")).doesNotContain("max-age=300");
			// another address is unaffected, and bad requests count too
			assertThat(call("?country=ET", null, null, quiet).getStatus()).isEqualTo(200);
			assertThat(call("?country=KE", null, null, quiet).getStatus()).isEqualTo(404);
			assertThat(call("?country=ET", null, null, quiet).getStatus()).isEqualTo(200);
			assertThat(call("?country=ET", null, null, quiet).getStatus()).isEqualTo(429);
		}
		finally {
			this.settings.clear("safeguarding.emergency_info.per_minute", SettingScope.platform(),
					this.personas.platformAdmin().userId());
		}
	}

	@Test
	void theDefaultLimitIsSixtyAMinute() {
		assertThat(this.settings.getInt("safeguarding.emergency_info.per_minute", SettingScope.platform())).contains(60);
	}

}
