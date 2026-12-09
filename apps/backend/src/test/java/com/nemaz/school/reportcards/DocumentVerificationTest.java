package com.nemaz.school.reportcards;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.reportcards.application.DocumentModels.Verification;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;

/** The public check: the minimum, uniform for what it does not know, throttled, with the token stored only as a keyed hash. */
@IntegrationTest
class DocumentVerificationTest extends ReportCardTestSupport {

	private static String randomToken() {
		byte[] bytes = new byte[16];
		new SecureRandom().nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private MockHttpServletResponse post(String body, String address, String bearer) throws Exception {
		var request = MockMvcRequestBuilders.post("/api/v1/documents/verify")
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)
			.with(ClientAddress.from(address));
		if (bearer != null) {
			request = request.header("Authorization", bearer);
		}
		return this.mvc.perform(request).andReturn().getResponse();
	}

	private static String body(String token) {
		return "{\"token\":\"" + token + "\"}";
	}

	@Test
	void theAnswerHoldsTheKindTheSchoolTheDateAndTheStatusAndNothingElse() throws Exception {
		// the shape itself: nothing about a student can be added without changing this test
		assertThat(java.util.Arrays.stream(Verification.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName))
			.containsExactly("status", "documentType", "schoolName", "issuedOn", "receiptNumber", "amountMinor", "currencyCode");

		Rc rc = schoolWithTerm1("vf-valid");
		G g = rc.g();
		UUID card = cardOf(issueCards(g, g.admin(), false), g.a1());
		String token = tokenOf(pdf(card));
		MockHttpServletResponse response = post(body(token), ClientAddress.random(), "Bearer not-a-token");
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
		assertThat(response.getHeader("X-Robots-Tag")).contains("noindex");
		JsonNode answer = this.json.readTree(response.getContentAsString());
		assertThat(fields(answer)).containsExactlyInAnyOrder("status", "documentType", "schoolName", "issuedOn");
		assertThat(answer.get("status").asString()).isEqualTo("VALID");
		assertThat(answer.get("documentType").asString()).isEqualTo("REPORT_CARD");
		assertThat(answer.get("schoolName").asString()).isEqualTo(this.jdbc.queryForObject("select name from schools where id = ?", String.class, g.schoolId()));
		assertThat(response.getContentAsString()).doesNotContain("Abel").doesNotContain(g.a1().toString()).doesNotContain(card.toString());

		// the token is nowhere in the database: only its keyed hash
		Map<String, Object> row = this.jdbc.queryForMap("select d::text as everything, verification_hash from school_documents d where id = ?", card);
		assertThat((String) row.get("everything")).doesNotContain(token);
		assertThat((String) row.get("verification_hash")).hasSize(64);
		assertThat(this.jdbc.queryForList("select coalesce(metadata::text, '') from audit_logs where school_id = ?", String.class, g.schoolId()))
			.allSatisfy((metadata) -> assertThat(metadata).doesNotContain(token).doesNotContain((String) row.get("verification_hash")));

		// a printed document stays checkable when the school stops using report cards
		this.configuration.setFeatureOverride("reportcards", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(verify(token).get("status").asString()).isEqualTo("VALID");
	}

	@Test
	void unknownAndMalformedTokensGetTheSameAnswer() throws Exception {
		String address = ClientAddress.random();
		String unknown = post(body(randomToken()), address, null).getContentAsString();
		assertThat(unknown).isEqualTo("{\"status\":\"UNKNOWN\"}");
		for (String bad : List.of("", "short", "x".repeat(22) + "!", "../../etc/passwd/aaaaa", "z".repeat(5000), "----------------------")) {
			MockHttpServletResponse response = post(body(bad), ClientAddress.random(), null);
			assertThat(response.getStatus()).as(bad).isEqualTo(200);
			assertThat(response.getContentAsString()).as(bad).isEqualTo(unknown);
		}
		assertThat(post("{}", ClientAddress.random(), null).getContentAsString()).isEqualTo(unknown);
	}

	@Test
	void guessingIsThrottledPerAddress() throws Exception {
		String address = ClientAddress.random();
		int throttledAfter = 0;
		for (int i = 0; i < 40; i++) {
			MockHttpServletResponse response = post(body(randomToken()), address, null);
			if (response.getStatus() == 429) {
				assertThat(response.getHeader("Retry-After")).isNotBlank();
				assertThat(this.json.readTree(response.getContentAsString()).get("code").asString()).isEqualTo("reportcards.verify_rate_limited");
				break;
			}
			assertThat(response.getStatus()).isEqualTo(200);
			throttledAfter++;
		}
		// ten answers that found nothing per minute and address
		assertThat(throttledAfter).isEqualTo(10);
		// another address is not affected
		assertThat(post(body(randomToken()), ClientAddress.random(), null).getStatus()).isEqualTo(200);
	}

	@Test
	void manyAddressesTryingTheSameStartAreThrottledToo() throws Exception {
		String prefix = randomToken().substring(0, 6);
		int status = 200;
		int answered = 0;
		for (int i = 0; i < 40 && status == 200; i++) {
			status = post(body(prefix + randomToken().substring(6)), ClientAddress.random(), null).getStatus();
			if (status == 200) {
				answered++;
			}
		}
		assertThat(status).isEqualTo(429);
		assertThat(answered).isEqualTo(30);
	}

}
