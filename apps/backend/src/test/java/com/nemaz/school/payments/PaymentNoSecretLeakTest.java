package com.nemaz.school.payments;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.payments.application.PaymentModels.PaymentView;
import com.nemaz.school.payments.domain.PaymentProvider.CheckoutRequest;
import com.nemaz.school.payments.domain.PaymentProvider.CheckoutSession;
import com.nemaz.school.payments.domain.PaymentProvider.StatusQuery;
import com.nemaz.school.payments.domain.PaymentProvider.WebhookNotice;
import com.nemaz.school.payments.domain.PaymentProvider.WebhookRequest;
import com.nemaz.school.payments.infrastructure.ArifPayProperties;
import com.nemaz.school.payments.infrastructure.ChapaProperties;
import com.nemaz.school.payments.infrastructure.ProviderHttpClient;
import com.nemaz.school.payments.infrastructure.SimulatedPaymentProperties;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The canary of the payment core: the provider's webhook key, webhook bodies and signatures (valid, forged, malformed and
 * oversized) and checkout links are never in the application log, the audit log, the stored events or the payment tables beyond
 * what they must hold; and every record that carries one redacts itself.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PaymentNoSecretLeakTest extends PaymentTestSupport {

	private static final String CANARY = "CANARYbodyMARKERpayments7781";

	@Autowired
	SimulatedPaymentProperties simulated;

	@Test
	void bodiesSignaturesKeysAndLinksStayOutOfLogsAuditEventsAndTables(CapturedOutput output) throws Exception {
		Persona payer = payer("leak-payer");
		List<String> secrets = new ArrayList<>();
		secrets.add(this.simulated.webhookSecret());
		secrets.add(CANARY);

		JsonNode opened = initiate(payer, payable(payer, 51_000), 201);
		UUID id = UUID.fromString(opened.get("id").asString());
		String checkout = opened.get("checkoutUrl").asString();
		secrets.add(checkout);
		String ref = reference(id);
		this.provider.succeed(ref);

		// a valid webhook whose body carries the canary, a forged one, a malformed signed one and an oversized one
		String valid = "{\"eventId\":\"" + newEventId() + "\",\"reference\":\"" + ref + "\",\"note\":\"" + CANARY + "\"}";
		String validSignature = this.provider.signature(valid);
		secrets.add(validSignature.substring(validSignature.indexOf("v1=") + 3));
		String forgedSignature = "t=" + this.clock.instant().getEpochSecond() + ",v1=" + "f".repeat(60) + "0a1b";
		secrets.add(forgedSignature.substring(forgedSignature.indexOf("v1=") + 3));
		String malformed = "{\"" + CANARY + "\": [unclosed";
		String malformedSignature = this.provider.signature(malformed);
		secrets.add(malformedSignature.substring(malformedSignature.indexOf("v1=") + 3));
		String oversized = "{\"pad\":\"" + CANARY + "x".repeat(70_000) + "\"}";

		assertThat(webhook(valid.replace(CANARY, CANARY + "-forged"), forgedSignature)).isEqualTo(401);
		assertThat(webhook(malformed, malformedSignature)).isEqualTo(401);
		assertThat(webhook(oversized, this.provider.signature(oversized))).isEqualTo(413);
		assertThat(webhook(valid, validSignature)).isEqualTo(200);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		// and the other outcomes: a mismatch, a failure, an outage
		UUID mismatched = open(payer, 7_000);
		this.provider.succeed(reference(mismatched));
		this.provider.report(reference(mismatched), 1L, null);
		assertThat(signedWebhook(newEventId(), mismatched)).isEqualTo(200);
		UUID failed = open(payer, 7_100);
		this.provider.fail(reference(failed));
		confirm(payer, failed, 200);
		UUID unreachable = open(payer, 7_200);
		this.provider.outage(true);
		assertThat(signedWebhook(newEventId(), unreachable)).isEqualTo(503);
		this.provider.outage(false);

		Thread.sleep(500);
		for (String secret : secrets) {
			String like = "%" + secret + "%";
			assertThat(output.getAll()).as("log " + mask(secret)).doesNotContain(secret);
			assertThat(count("select count(*) from audit_logs where cast(metadata as text) like ? or cast(changes as text) like ?", like, like))
				.as("audit " + mask(secret)).isZero();
			assertThat(count("select count(*) from event_publication where serialized_event like ?", like)).as("events " + mask(secret)).isZero();
			assertThat(count("select count(*) from payment_webhook_events e where cast(e as text) like ?", like)).as("webhook events " + mask(secret))
				.isZero();
			assertThat(count("select count(*) from payment_transactions t where cast(t as text) like ?", like)).as("transactions " + mask(secret))
				.isZero();
		}
		// a checkout link lives on its open payment only, and is dropped once the payment ends
		assertThat(this.jdbc.queryForObject("select checkout_url from payments where id = ?", String.class, id)).isNull();
		// the body is not stored at all: the event holds the normalized notice
		JsonNode payload = this.json.readTree(this.jdbc.queryForObject(
				"select cast(payload as text) from payment_webhook_events where payment_id = ? and status = 'PROCESSED' limit 1", String.class, id));
		assertThat(payload.propertyNames()).containsExactlyInAnyOrder("merchantReference");
	}

	@Test
	void recordsThatHoldSecretsRedactThemselves() {
		String secret = "SECRETsecretSECRETsecret99";
		assertThat(new WebhookRequest(Map.of("x-simulated-signature", secret), secret.getBytes(StandardCharsets.UTF_8), Instant.now())
			.toString()).doesNotContain(secret);
		assertThat(new CheckoutSession(secret, "https://pay.example/" + secret).toString()).doesNotContain(secret);
		assertThat(new CheckoutRequest(secret, 1, "ETB", "ET", "https://r/" + secret, Instant.now()).toString()).doesNotContain(secret);
		assertThat(new StatusQuery(secret, secret).toString()).doesNotContain(secret);
		assertThat(new WebhookNotice(secret, secret, secret).toString()).doesNotContain(secret);
		assertThat(new SimulatedPaymentProperties(true, secret, java.time.Duration.ofMinutes(5)).toString()).doesNotContain(secret);
		assertThat(new PaymentView(UUID.randomUUID(), "T", UUID.randomUUID(), "P", "PENDING", false, 1, "ETB", "https://x/" + secret,
				Instant.now(), Instant.now(), null).toString()).doesNotContain(secret);
		assertThat(this.provider.toString()).doesNotContain(this.simulated.webhookSecret());
		// t3 payments (M22b): the real adapters' credentials (their adapters and HTTP answers are covered by
		// ChapaPaymentProviderTest and ArifPayPaymentProviderTest, which also check logs and exceptions)
		assertThat(new WebhookRequest(Map.of(), Map.of("sig", secret), secret.getBytes(StandardCharsets.UTF_8), Instant.now()).toString())
			.doesNotContain(secret);
		assertThat(new StatusQuery(secret, secret, "ETB").toString()).doesNotContain(secret);
		assertThat(new ChapaProperties(true, URI.create("https://api.chapa.co"), secret, secret, List.of("ETB"), "live", Duration.ofSeconds(1),
				Duration.ofSeconds(1), 1, 1, Duration.ofSeconds(1)).toString()).doesNotContain(secret);
		assertThat(new ArifPayProperties(true, URI.create("https://gw.example"), secret, secret, URI.create("https://n.example/" + secret),
				List.of("ETB"), false, "Payment", Duration.ofSeconds(1), Duration.ofSeconds(1), 1, 1, Duration.ofSeconds(1)).toString())
			.doesNotContain(secret);
		assertThat(new ProviderHttpClient.Answer(200, secret.getBytes(StandardCharsets.UTF_8)).toString()).doesNotContain(secret);
	}

	private static String mask(String secret) {
		return secret.substring(0, Math.min(6, secret.length())) + "...";
	}

}
