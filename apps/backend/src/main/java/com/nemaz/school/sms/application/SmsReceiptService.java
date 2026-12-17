package com.nemaz.school.sms.application;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.sms.domain.ErrorCodes;
import com.nemaz.school.sms.domain.SmsProviderConfig;
import com.nemaz.school.sms.domain.SmsProviderConfig.Kind;
import com.nemaz.school.sms.domain.SmsProviderConfig.WebhookMode;
import com.nemaz.school.sms.infrastructure.AfricasTalkingSmsAdapter;
import com.nemaz.school.sms.infrastructure.GatewaySmsAdapter;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.system.RateLimiter.FailureMode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import org.springframework.stereotype.Service;

/**
 * Signed delivery receipts from a provider. The signature (or the shared token) is verified over the raw body BEFORE anything is
 * parsed, in constant time, against a secret that is the value of an environment variable named in the provider's row; an unknown
 * provider, a provider without a webhook and a missing secret are all the same 404, a wrong signature is 401. A valid receipt is
 * applied once (a replay is a no-op) as an append-only RECEIPT row next to the SEND row it reports on; a receipt for a message the
 * platform does not know is ignored (the answer is the same). Nothing of the body is stored but the final status and a clean error
 * code.
 */
@Service
public class SmsReceiptService {

	static final String LIMIT_CODE = "sms.receipt_rate_limited";

	public static final int MAX_BODY_BYTES = 16 * 1024;

	private final ProviderRegistry providers;

	private final SmsSecrets secrets;

	private final DeliveryLedger ledger;

	private final RateLimiter limiter;

	private final JsonMapper json;

	SmsReceiptService(ProviderRegistry providers, SmsSecrets secrets, DeliveryLedger ledger, RateLimiter limiter, JsonMapper json) {
		this.providers = providers;
		this.secrets = secrets;
		this.ledger = ledger;
		this.limiter = limiter;
		this.json = json;
	}

	/** {@code headers}: lower-cased names. Returns normally for every authenticated receipt. */
	public void handle(String providerId, Map<String, String> headers, byte[] body, String contentType) {
		String address = ClientRequests.addressBucket(ClientRequests.ip());
		this.limiter.consume("sms-receipt-address", (address != null) ? address : "unknown", 600, Duration.ofMinutes(1), LIMIT_CODE,
				FailureMode.CLOSED);
		SmsProviderConfig provider = this.providers.config(providerId).orElse(null);
		String secret = (provider != null && provider.webhookMode() != WebhookMode.NONE && provider.webhookSecretRef() != null)
				? this.secrets.resolve(provider.webhookSecretRef()).orElse(null) : null;
		if (provider == null || secret == null || !provider.enabled()) {
			throw ApiException.notFound("sms.receipt_unknown");
		}
		if (body == null || body.length > MAX_BODY_BYTES || !authentic(provider, secret, headers, body)) {
			throw new ApiException(org.springframework.http.HttpStatus.UNAUTHORIZED, "sms.receipt_invalid");
		}
		Optional<Parsed> parsed = parse(provider, body, contentType);
		if (parsed.isEmpty()) {
			return;
		}
		this.ledger.findAcceptedByRef(providerId, parsed.get().ref())
			.ifPresent((attempt) -> this.ledger.recordReceipt(attempt, parsed.get().status(), parsed.get().errorCode()));
	}

	private record Parsed(String ref, String status, String errorCode) {
	}

	private static boolean authentic(SmsProviderConfig provider, String secret, Map<String, String> headers, byte[] body) {
		String presented = headers.get(provider.webhookHeader().toLowerCase(Locale.ROOT));
		if (presented == null || presented.isBlank() || presented.length() > 200) {
			return false;
		}
		if (provider.webhookMode() == WebhookMode.TOKEN_HEADER) {
			return MessageDigest.isEqual(presented.trim().getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8));
		}
		byte[] expected;
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			expected = mac.doFinal(body);
		}
		catch (NoSuchAlgorithmException | InvalidKeyException ex) {
			return false;
		}
		String value = presented.trim();
		if (value.regionMatches(true, 0, "sha256=", 0, 7)) {
			value = value.substring(7);
		}
		byte[] given = decode(value);
		return given != null && MessageDigest.isEqual(given, expected);
	}

	private static byte[] decode(String value) {
		try {
			if (value.length() == 64 && value.chars().allMatch((c) -> Character.digit(c, 16) >= 0)) {
				return HexFormat.of().parseHex(value);
			}
			return Base64.getDecoder().decode(value);
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	private Optional<Parsed> parse(SmsProviderConfig provider, byte[] body, String contentType) {
		String text = new String(body, StandardCharsets.UTF_8);
		JsonNode node;
		try {
			node = (contentType != null && contentType.toLowerCase(Locale.ROOT).contains("json")) ? this.json.readTree(text)
					: form(text);
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("sms.receipt_malformed");
		}
		if (provider.kind() == Kind.AFRICASTALKING) {
			String ref = node.path("id").asString("");
			String status = AfricasTalkingSmsAdapter.receiptStatus(node.path("status").asString(null));
			if (ref.isEmpty() || ref.length() > 128 || status == null) {
				return Optional.empty();
			}
			String code = "UNDELIVERED".equals(status) ? ErrorCodes.fromProvider(node.path("failureReason").asString(null)) : null;
			return Optional.of(new Parsed(ref, status, code));
		}
		return GatewaySmsAdapter.parseReceipt(provider.config(), node)
			.map((r) -> new Parsed(r.providerRef(), r.status(), r.errorCode()));
	}

	private ObjectNode form(String text) {
		ObjectNode node = this.json.createObjectNode();
		Map<String, String> fields = new TreeMap<>();
		for (String pair : text.split("&")) {
			int eq = pair.indexOf('=');
			if (eq > 0) {
				fields.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
						URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
			}
		}
		fields.forEach(node::put);
		return node;
	}

}
