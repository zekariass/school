package com.nemaz.school.sms.infrastructure;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.communications.SmsAdapter;
import com.nemaz.school.sms.application.OutboundUrlPolicy;
import com.nemaz.school.sms.application.SmsSecrets;
import com.nemaz.school.sms.domain.ErrorCodes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Africa's Talking (https://africastalking.com), the bulk SMS API: {@code POST /version1/messaging} with the account username and
 * the API key in the {@code apiKey} header, a form body {@code username, to, message[, from]}, answered with JSON
 * {@code SMSMessageData.Recipients[]} ({@code statusCode}, {@code messageId}, {@code cost}). Status codes 100 Processed, 101 Sent
 * and 102 Queued are accepted; 401 RiskHold, 403 InvalidPhoneNumber, 404 UnsupportedNumberType, 406 UserInBlacklist and 502
 * RejectedByGateway are clear rejections; 402 InvalidSenderId and 405 InsufficientBalance are failures of the account (the next
 * provider may be tried); 407 CouldNotRoute, 500 and 501 are transient. HTTP 401 is an authentication failure, 5xx and 429 are
 * transient.
 *
 * <p>
 * Configuration: {@code username}, {@code apiKeySecretRef} (the NAME of the environment variable that holds the API key),
 * {@code sandbox} (the sandbox host), {@code baseUrl} (optional, to reach a proxy or a test server; checked like every provider URL),
 * {@code connectTimeoutMs}, {@code readTimeoutMs}.
 */
public final class AfricasTalkingSmsAdapter implements SmsAdapter, AutoCloseable {

	static final String PRODUCTION_URL = "https://api.africastalking.com/version1/messaging";

	static final String SANDBOX_URL = "https://api.sandbox.africastalking.com/version1/messaging";

	private final String id;

	private final JsonNode config;

	private final SmsSecrets secrets;

	private final OutboundUrlPolicy urls;

	private final JsonMapper json;

	private final HttpClient client;

	private final Duration total;

	public AfricasTalkingSmsAdapter(String id, JsonNode config, SmsSecrets secrets, OutboundUrlPolicy urls, JsonMapper json) {
		this.id = id;
		this.config = config;
		this.secrets = secrets;
		this.urls = urls;
		this.json = json;
		Duration connect = Duration.ofMillis(config.path("connectTimeoutMs").asInt(3000));
		Duration read = Duration.ofMillis(config.path("readTimeoutMs").asInt(8000));
		this.total = connect.plus(read);
		this.client = HttpClient.newBuilder()
			.connectTimeout(connect)
			.followRedirects(HttpClient.Redirect.NEVER)
			.version(HttpClient.Version.HTTP_1_1)
			.build();
	}

	@Override
	public String id() {
		return this.id;
	}

	@Override
	public Set<String> countries() {
		return Set.of("*");
	}

	/** Everything wrong with {@code config}, as short stable codes (empty when it is usable). */
	public static List<String> validate(JsonNode config, OutboundUrlPolicy urls) {
		List<String> problems = new ArrayList<>();
		if (config == null || !config.isObject()) {
			return List.of("config_invalid");
		}
		for (String key : config.propertyNames()) {
			if (!Set.of("username", "apiKeySecretRef", "sandbox", "baseUrl", "connectTimeoutMs", "readTimeoutMs").contains(key)) {
				problems.add("unknown_key");
			}
		}
		String username = config.path("username").asString("");
		if (!username.matches("^[A-Za-z0-9_.-]{1,64}$")) {
			problems.add("username_invalid");
		}
		if (!SmsSecrets.validName(config.path("apiKeySecretRef").asString(""))) {
			problems.add("api_key_secret_ref_invalid");
		}
		String base = config.path("baseUrl").asString("");
		if (!base.isEmpty()) {
			String problem = urls.problem(base, true);
			if (!problem.isEmpty()) {
				problems.add(problem);
			}
		}
		// the sandbox sends nothing to a phone: in a deployed profile it would look ready and drop every code
		if (!urls.insecureAllowed() && (config.path("sandbox").asBoolean(false) || base.contains("sandbox"))) {
			problems.add("sandbox_not_allowed");
		}
		problems.addAll(GatewaySmsAdapter.timeoutProblems(config));
		return problems;
	}

	/** The secret references the configuration names. */
	public static List<String> secretNames(JsonNode config) {
		String name = config.path("apiKeySecretRef").asString("");
		return name.isEmpty() ? List.of() : List.of(name);
	}

	@Override
	public SmsResult send(SmsMessage message) {
		String apiKey = this.secrets.resolve(this.config.path("apiKeySecretRef").asString("")).orElse(null);
		if (apiKey == null || apiKey.indexOf('\r') >= 0 || apiKey.indexOf('\n') >= 0) {
			return SmsResult.failed("secret_missing");
		}
		String base = this.config.path("baseUrl").asString("");
		String url = base.isEmpty() ? (this.config.path("sandbox").asBoolean(false) ? SANDBOX_URL : PRODUCTION_URL) : base;
		if (!this.urls.problem(url, true).isEmpty()) {
			return SmsResult.failed("provider_misconfigured");
		}
		StringBuilder form = new StringBuilder();
		form.append("username=").append(enc(this.config.path("username").asString("")));
		form.append("&to=").append(enc(message.phoneE164()));
		form.append("&message=").append(enc(message.text()));
		if (message.senderId() != null && !message.senderId().isBlank()) {
			form.append("&from=").append(enc(message.senderId()));
		}
		HttpRequest request;
		try {
			request = HttpRequest.newBuilder(URI.create(url))
				.timeout(this.total)
				.header("apiKey", apiKey)
				.header("Accept", "application/json")
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8))
				.build();
		}
		catch (IllegalArgumentException ex) {
			return SmsResult.failed("provider_misconfigured");
		}
		HttpCalls.Response response;
		try {
			response = HttpCalls.send(this.client, request, this.total);
		}
		catch (HttpCalls.CallFailed ex) {
			return ex.safe() ? SmsResult.transientFailure(ex.code()) : SmsResult.ambiguousFailure(ex.code());
		}
		return Scrub.ref(interpret(response), secretNames(this.config), this.secrets);
	}

	private SmsResult interpret(HttpCalls.Response response) {
		int status = response.status();
		if (status == 401 || status == 403) {
			return SmsResult.failed("auth_failed");
		}
		if (status == 408 || status == 425 || status == 429 || status >= 500) {
			// 425, 429 and 503 are "not now": safe to try again. Any other 5xx or a 408 may come from a front end that already queued the
			// text: ambiguous, never retried at this provider.
			return GatewaySmsAdapter.SAFE_STATUSES.contains(status) ? SmsResult.transientFailure("http_" + status)
					: SmsResult.ambiguousFailure("http_" + status);
		}
		JsonNode body;
		try {
			body = this.json.readTree(response.body());
		}
		catch (RuntimeException ex) {
			body = null;
		}
		JsonNode recipients = (body == null) ? null : body.path("SMSMessageData").path("Recipients");
		if (recipients == null || !recipients.isArray() || recipients.isEmpty()) {
			// an answer that is not the documented one: never resent blindly (it may have been sent)
			return SmsResult.failed(status >= 400 ? "http_" + status : "unparseable_response");
		}
		JsonNode first = recipients.get(0);
		int code = first.path("statusCode").asInt(-1);
		return switch (code) {
			case 100, 101, 102 -> SmsResult.accepted(ErrorCodes.safeRef(first.path("messageId").asString("")),
					ErrorCodes.safeCost(first.path("cost").asString("")));
			case 401 -> SmsResult.failed("risk_hold");
			case 402 -> SmsResult.failed("invalid_sender_id");
			case 403 -> SmsResult.failed("invalid_number");
			case 404 -> SmsResult.failed("unsupported_number");
			case 405 -> SmsResult.failed("insufficient_balance");
			case 406 -> SmsResult.failed("blacklisted");
			case 502 -> SmsResult.failed("rejected_by_gateway");
			case 407, 500, 501 -> SmsResult.transientFailure("provider_unavailable");
			default -> SmsResult.failed(ErrorCodes.PROVIDER_ERROR);
		};
	}

	/** Maps an Africa's Talking delivery-report {@code status} to a ledger status: DELIVERED, UNDELIVERED or null (not final). */
	public static String receiptStatus(String status) {
		if (status == null) {
			return null;
		}
		return switch (status.trim().toLowerCase(java.util.Locale.ROOT)) {
			case "success", "delivered" -> "DELIVERED";
			case "failed", "rejected", "expired", "undelivered" -> "UNDELIVERED";
			default -> null;
		};
	}

	private static String enc(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	/** Lets requests in flight finish and takes no new ones (the configuration was replaced). */
	@Override
	public void close() {
		this.client.shutdown();
	}

	/** The parts of a delivery report the platform keeps (a form or JSON body): the message id and the final status. */
	public static Map<String, String> receiptFields(Map<String, String> fields) {
		return Map.of("ref", fields.getOrDefault("id", ""), "status", fields.getOrDefault("status", ""), "reason",
				fields.getOrDefault("failureReason", ""));
	}

}
