package com.nemaz.school.payments.application;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The webhook intake hands adapters the query parameters of the URL (M22b: the per-payment token of a provider that signs
 * nothing), read from the raw query string only: a form-encoded body is never parsed before the adapter verified the notice.
 */
class PaymentWebhooksQueryTest {

	private static MockHttpServletRequest request(String query) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/payments/webhooks/ARIFPAY");
		request.setQueryString(query);
		return request;
	}

	@Test
	void firstValueOfEachParameterDecoded() {
		assertThat(PaymentWebhooks.query(request("ref=pAbc_-1&sig=AbC-_d&ref=second&x=a%2Bb&empty")))
			.containsEntry("ref", "pAbc_-1")
			.containsEntry("sig", "AbC-_d")
			.containsEntry("x", "a+b")
			.containsEntry("empty", "")
			.hasSize(4);
	}

	@Test
	void noQueryMalformedEscapesAndOversizedQueriesGiveNothingUsable() {
		assertThat(PaymentWebhooks.query(request(null))).isEmpty();
		assertThat(PaymentWebhooks.query(request(""))).isEmpty();
		assertThat(PaymentWebhooks.query(request("ref=%zz&sig=ok"))).doesNotContainKey("ref").containsEntry("sig", "ok");
		assertThat(PaymentWebhooks.query(request("ref=" + "a".repeat(3000)))).isEmpty();
		StringBuilder many = new StringBuilder();
		for (int i = 0; i < 40; i++) {
			many.append("p").append(i).append("=v&");
		}
		assertThat(PaymentWebhooks.query(request(many.toString()))).hasSize(16);
	}

	@Test
	void aFormEncodedBodyIsNotReadByTheQueryParser() throws Exception {
		MockHttpServletRequest request = request("ref=r1");
		request.setContentType("application/x-www-form-urlencoded");
		request.setContent("ref=fromBody&sig=fromBody".getBytes(StandardCharsets.UTF_8));
		assertThat(PaymentWebhooks.query(request)).containsEntry("ref", "r1").doesNotContainKey("sig");
		assertThat(new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("ref=fromBody&sig=fromBody");
	}

}
