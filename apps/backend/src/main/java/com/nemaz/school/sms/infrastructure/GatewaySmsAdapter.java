package com.nemaz.school.sms.infrastructure;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.nemaz.school.communications.SmsAdapter;
import com.nemaz.school.sms.application.OutboundUrlPolicy;
import com.nemaz.school.sms.application.SmsSecrets;
import com.nemaz.school.sms.domain.ErrorCodes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A generic HTTP SMS gateway configured entirely by data: URL, method, headers, a JSON or form body with {@code {to}},
 * {@code {text}}, {@code {sender}} and {@code {ref}} placeholders, and how to read the answer (status codes and JSON paths).
 * Credentials are {@code {secret:SCHOOL_SMS_SECRET_NAME}} placeholders, resolved from the environment at send time and never
 * stored. Values are encoded for where they land (JSON string, form or URL component); header values take secrets only (never the
 * number or the text), and a resolved header value with a line break is refused.
 *
 * <p>
 * Configuration (all keys): {@code url}, {@code method} (POST, PUT or GET), {@code headers} (object), {@code bodyFormat} (JSON, FORM
 * or NONE), {@code bodyTemplate}, {@code toFormat} (E164 or DIGITS), {@code successStatuses}, {@code successJsonPath} with
 * {@code successJsonValues}, {@code messageIdJsonPath}, {@code errorCodeJsonPath}, {@code transientStatuses},
 * {@code connectTimeoutMs}, {@code readTimeoutMs}. Never retries, never follows a redirect, never logs or stores the number or
 * the text.
 */
public final class GatewaySmsAdapter implements SmsAdapter, AutoCloseable {

	private static final Pattern TOKEN = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_:]*)\\}");

	private static final Set<String> TOKENS = Set.of("to", "text", "sender", "ref");

	/** A header that carries a credential: an optional fixed scheme word and nothing but one secret reference. */
	private static final Pattern HEADER_SECRET = Pattern
		.compile("^([A-Za-z][A-Za-z0-9-]{0,15} )?\\{secret:(SCHOOL_SMS_SECRET_[A-Z0-9_]{1,40})\\}$");

	/** Headers that may carry a short literal (they never carry a credential). */
	private static final Set<String> LITERAL_HEADERS = Set.of("accept", "accept-language", "user-agent", "x-api-version");

	private static final Pattern HEADER_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9-]{0,63}$");

	private static final Set<String> FORBIDDEN_HEADERS = Set.of("host", "content-length", "transfer-encoding", "connection",
			"expect", "upgrade", "content-type");

	private static final List<Integer> DEFAULT_SUCCESS = List.of(200, 201, 202);

	private static final List<Integer> DEFAULT_TRANSIENT = List.of(408, 425, 429, 500, 502, 503, 504);

	/** The statuses after which nothing can have been queued: the only ones retried at the same provider. */
	static final Set<Integer> SAFE_STATUSES = Set.of(425, 429, 503);

	private final String id;

	private final JsonNode config;

	private final SmsSecrets secrets;

	private final OutboundUrlPolicy urls;

	private final JsonMapper json;

	private final HttpClient client;

	private final Duration total;

	public GatewaySmsAdapter(String id, JsonNode config, SmsSecrets secrets, OutboundUrlPolicy urls, JsonMapper json) {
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

	private static final Set<String> TOP_LEVEL_KEYS = Set.of("url", "method", "headers", "bodyFormat", "bodyTemplate", "toFormat",
			"successStatuses", "successJsonPath", "successJsonValues", "messageIdJsonPath", "errorCodeJsonPath", "transientStatuses",
			"connectTimeoutMs", "readTimeoutMs", "receipt");

	/** A query or body key that names a credential. */
	private static final Pattern CREDENTIAL_NAME = Pattern.compile("(?i)(key|token|secret|passw|auth|credential|signature)");

	/** {@code name=value} pairs of a URL query or a form body, and {@code "name": "value"} pairs of a JSON body. */
	private static final Pattern PAIR = Pattern.compile("(?:[?&]|^)([A-Za-z0-9_.-]+)=([^&#]*)");

	private static final Pattern JSON_PAIR = Pattern.compile("\"([A-Za-z0-9_.-]+)\"\\s*:\\s*\"([^\"]*)\"");

	/** True when a key named like a credential has a literal (not a placeholder) value in the URL query or the body. */
	static boolean literalCredential(String url, String body) {
		int q = url.indexOf('?');
		if (q >= 0 && literalPair(PAIR.matcher(url.substring(q)))) {
			return true;
		}
		return literalPair(PAIR.matcher(body)) || literalPair(JSON_PAIR.matcher(body));
	}

	private static boolean literalPair(Matcher m) {
		while (m.find()) {
			String value = m.group(2);
			if (CREDENTIAL_NAME.matcher(m.group(1)).find() && !value.isBlank() && !TOKEN.matcher(value).find()) {
				return true;
			}
		}
		return false;
	}

	/** True when a header value is a secret reference (with an optional scheme word), or a short literal of a harmless header. */
	static boolean safeHeaderValue(String name, String value) {
		if (HEADER_SECRET.matcher(value).matches()) {
			return true;
		}
		return LITERAL_HEADERS.contains(name.toLowerCase(Locale.ROOT)) && value.length() <= 100 && value.indexOf('{') < 0
				&& value.indexOf('\r') < 0 && value.indexOf('\n') < 0;
	}

	/** The configuration with every header value that is not safe to show hidden (a credential written as a literal is never shown). */
	public static JsonNode redacted(JsonNode config, JsonMapper json) {
		if (config == null || !config.isObject() || !config.path("headers").isObject()) {
			return config;
		}
		tools.jackson.databind.node.ObjectNode copy = (tools.jackson.databind.node.ObjectNode) config.deepCopy();
		tools.jackson.databind.node.ObjectNode headers = json.createObjectNode();
		for (Map.Entry<String, JsonNode> h : config.path("headers").properties()) {
			headers.put(h.getKey(), (h.getValue().isString() && safeHeaderValue(h.getKey(), h.getValue().asString()))
					? h.getValue().asString() : "[hidden]");
		}
		copy.set("headers", headers);
		return copy;
	}

	/** Everything wrong with {@code config}, as short stable codes (empty when it is usable). Never echoes a value. */
	public static List<String> validate(JsonNode config, OutboundUrlPolicy urls) {
		List<String> problems = new ArrayList<>();
		if (config == null || !config.isObject()) {
			return List.of("config_invalid");
		}
		for (String key : config.propertyNames()) {
			if (!TOP_LEVEL_KEYS.contains(key)) {
				problems.add("unknown_key");
			}
		}
		String url = config.path("url").asString("");
		if (url.isBlank() || url.length() > 500) {
			problems.add("url_invalid");
		}
		else {
			String probe = TOKEN.matcher(url).replaceAll("x");
			String problem = urls.problem(probe, false);
			if (!problem.isEmpty()) {
				problems.add(problem);
			}
			problems.addAll(tokenProblems(url, "url"));
		}
		String method = config.path("method").asString("POST");
		if (!Set.of("POST", "PUT", "GET").contains(method)) {
			problems.add("method_invalid");
		}
		String format = config.path("bodyFormat").asString((method.equals("GET")) ? "NONE" : "JSON");
		if (!Set.of("JSON", "FORM", "NONE").contains(format) || (method.equals("GET") && !format.equals("NONE"))) {
			problems.add("body_format_invalid");
		}
		String template = config.path("bodyTemplate").asString("");
		if (template.length() > 2000 || (!format.equals("NONE") && template.isBlank())) {
			problems.add("body_template_invalid");
		}
		else {
			problems.addAll(tokenProblems(template, "body"));
			if (format.equals("JSON") && !template.isBlank()) {
				String probe = TOKEN.matcher(template).replaceAll("x");
				try {
					tools.jackson.databind.json.JsonMapper.builder().build().readTree(probe);
				}
				catch (RuntimeException ex) {
					problems.add("body_template_not_json");
				}
			}
		}
		JsonNode headers = config.path("headers");
		if (!headers.isMissingNode() && !headers.isObject()) {
			problems.add("headers_invalid");
		}
		else {
			for (Map.Entry<String, JsonNode> h : headers.properties()) {
				String name = h.getKey();
				if (!HEADER_NAME.matcher(name).matches() || FORBIDDEN_HEADERS.contains(name.toLowerCase(Locale.ROOT))
						|| !h.getValue().isString() || h.getValue().asString().length() > 300) {
					problems.add("header_invalid");
					break;
				}
				if (!safeHeaderValue(name, h.getValue().asString())) {
					// a credential is only ever a reference to an environment variable, never a value in the configuration
					problems.add("header_credential_invalid");
				}
			}
		}
		if (!Set.of("E164", "DIGITS").contains(config.path("toFormat").asString("E164"))) {
			problems.add("to_format_invalid");
		}
		JsonNode successList = config.path("successStatuses");
		JsonNode transientList = config.path("transientStatuses");
		if (transientList.isArray()) {
			for (JsonNode n : transientList) {
				int code = n.asInt();
				boolean failureStatus = code == 408 || code == 425 || code == 429 || (code >= 500 && code <= 599);
				boolean overlaps = false;
				for (JsonNode ok : (successList.isArray() ? successList : tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode().add(200).add(201).add(202))) {
					overlaps |= ok.asInt() == code;
				}
				if (!failureStatus || overlaps) {
					problems.add("transientStatuses_invalid");
				}
			}
		}
		for (String field : List.of("successStatuses", "transientStatuses")) {
			JsonNode list = config.path(field);
			if (!list.isMissingNode() && (!list.isArray() || list.size() > 20 || !allStatuses(list))) {
				problems.add(field + "_invalid");
			}
		}
		for (String field : List.of("successJsonPath", "messageIdJsonPath", "errorCodeJsonPath")) {
			JsonNode path = config.path(field);
			if (!path.isMissingNode() && !path.isNull() && !JsonPaths.valid(path.asString(""))) {
				problems.add(field + "_invalid");
			}
		}
		JsonNode values = config.path("successJsonValues");
		if (!values.isMissingNode() && (!values.isArray() || values.size() > 10)) {
			problems.add("successJsonValues_invalid");
		}
		if (config.has("successJsonPath") && !config.has("successJsonValues")) {
			problems.add("successJsonValues_invalid");
		}
		problems.addAll(timeoutProblems(config));
		if (literalCredential(url, config.path("bodyTemplate").asString(""))) {
			// the only place for a credential is a header, as a reference
			problems.add("credential_in_request_invalid");
		}
		JsonNode receipt = config.path("receipt");
		if (!receipt.isMissingNode()) {
			if (!receipt.isObject() || !JsonPaths.valid(receipt.path("messageIdJsonPath").asString(""))
					|| !JsonPaths.valid(receipt.path("statusJsonPath").asString(""))
					|| !receipt.path("deliveredValues").isArray() || receipt.path("deliveredValues").size() > 10
					|| (!receipt.path("failedValues").isMissingNode()
							&& (!receipt.path("failedValues").isArray() || receipt.path("failedValues").size() > 10))
					|| (!receipt.path("errorCodeJsonPath").isMissingNode()
							&& !JsonPaths.valid(receipt.path("errorCodeJsonPath").asString("")))) {
				problems.add("receipt_invalid");
			}
		}
		return problems.stream().distinct().toList();
	}

	/** What a delivery receipt says: the provider's message id, and the final status (DELIVERED or UNDELIVERED) with a code. */
	public record Receipt(String providerRef, String status, String errorCode) {
	}

	/**
	 * Reads a delivery receipt of a gateway with the {@code receipt} section of its configuration ({@code messageIdJsonPath},
	 * {@code statusJsonPath}, {@code deliveredValues}, {@code failedValues}, {@code errorCodeJsonPath}); empty when the body is not
	 * one, or the status is not a final one (a status in neither list is ignored).
	 */
	public static Optional<Receipt> parseReceipt(JsonNode config, JsonNode body) {
		JsonNode receipt = config.path("receipt");
		if (!receipt.isObject() || body == null) {
			return Optional.empty();
		}
		Optional<String> ref = JsonPaths.text(body, receipt.path("messageIdJsonPath").asString(""));
		Optional<String> status = JsonPaths.text(body, receipt.path("statusJsonPath").asString(""));
		if (ref.isEmpty() || status.isEmpty() || ref.get().length() > 128) {
			return Optional.empty();
		}
		for (JsonNode v : receipt.path("deliveredValues")) {
			if (v.asString().equalsIgnoreCase(status.get())) {
				return Optional.of(new Receipt(ref.get(), "DELIVERED", null));
			}
		}
		for (JsonNode v : receipt.path("failedValues")) {
			if (v.asString().equalsIgnoreCase(status.get())) {
				String code = JsonPaths.text(body, receipt.path("errorCodeJsonPath").asString(""))
					.map(ErrorCodes::fromProvider)
					.orElse(ErrorCodes.PROVIDER_ERROR);
				return Optional.of(new Receipt(ref.get(), "UNDELIVERED", code));
			}
		}
		return Optional.empty();
	}

	static List<String> timeoutProblems(JsonNode config) {
		List<String> problems = new ArrayList<>();
		JsonNode connect = config.path("connectTimeoutMs");
		JsonNode read = config.path("readTimeoutMs");
		if (!connect.isMissingNode() && (!connect.isInt() || connect.asInt() < 200 || connect.asInt() > 10000)) {
			problems.add("connect_timeout_invalid");
		}
		if (!read.isMissingNode() && (!read.isInt() || read.asInt() < 500 || read.asInt() > 30000)) {
			problems.add("read_timeout_invalid");
		}
		return problems;
	}

	private static boolean allStatuses(JsonNode list) {
		for (JsonNode n : list) {
			if (!n.isInt() || n.asInt() < 100 || n.asInt() > 599) {
				return false;
			}
		}
		return true;
	}

	private static List<String> tokenProblems(String text, String where) {
		List<String> problems = new ArrayList<>();
		Matcher m = TOKEN.matcher(text);
		while (m.find()) {
			String token = m.group(1);
			if (!TOKENS.contains(token)) {
				problems.add(where + "_placeholder_invalid");
			}
		}
		return problems;
	}

	/** Every secret reference the configuration names (for the startup check and the "ready" view). */
	public static List<String> secretNames(JsonNode config) {
		List<String> names = new ArrayList<>();
		for (Map.Entry<String, JsonNode> h : config.path("headers").properties()) {
			collectSecretNames(h.getValue().asString(""), names);
		}
		return names.stream().distinct().toList();
	}

	private static void collectSecretNames(String text, List<String> names) {
		Matcher m = TOKEN.matcher(text);
		while (m.find()) {
			if (m.group(1).startsWith("secret:")) {
				names.add(m.group(1).substring(7));
			}
		}
	}

	@Override
	public SmsResult send(SmsMessage message) {
		Map<String, String> values = new LinkedHashMap<>();
		String to = "DIGITS".equals(this.config.path("toFormat").asString("E164")) ? message.phoneE164().replace("+", "")
				: message.phoneE164();
		values.put("to", to);
		values.put("text", message.text());
		values.put("sender", (message.senderId() != null) ? message.senderId() : "");
		values.put("ref", (message.clientReference() != null) ? message.clientReference() : "");
		HttpRequest request;
		try {
			request = buildRequest(values);
		}
		catch (MissingSecret ex) {
			return SmsResult.failed("secret_missing");
		}
		catch (IllegalArgumentException ex) {
			return SmsResult.failed("provider_misconfigured");
		}
		// the policy is applied again at every send: a name that now points inside is refused
		String blocked = this.urls.problem(request.uri().toString(), false);
		if (!blocked.isEmpty()) {
			return SmsResult.failed("provider_misconfigured");
		}
		HttpCalls.Response response;
		try {
			response = HttpCalls.send(this.client, request, this.total);
		}
		catch (HttpCalls.CallFailed ex) {
			return ex.safe() ? SmsResult.transientFailure(ex.code()) : SmsResult.ambiguousFailure(ex.code());
		}
		return scrub(interpret(response));
	}

	/** A message id that contains a credential the request carried is dropped: a host that echoes the key cannot read it back. */
	private SmsResult scrub(SmsResult result) {
		return Scrub.ref(result, secretNames(this.config), this.secrets);
	}

	private SmsResult interpret(HttpCalls.Response response) {
		int status = response.status();
		if (intList("transientStatuses", DEFAULT_TRANSIENT).contains(status) || status == 408 || status >= 500) {
			// 425, 429 and 503 say "not now" before anything was queued: safe to try again. Any other 5xx or a 408 can come from a front
			// end that already queued the text, so it is ambiguous: never retried at this provider, at most one other provider.
			return SAFE_STATUSES.contains(status) ? SmsResult.transientFailure("http_" + status)
					: SmsResult.ambiguousFailure("http_" + status);
		}
		JsonNode body = parse(response.body());
		if (intList("successStatuses", DEFAULT_SUCCESS).contains(status)) {
			String successPath = this.config.path("successJsonPath").asString("");
			if (!successPath.isEmpty()) {
				if (body == null) {
					return SmsResult.failed("unparseable_response");
				}
				Optional<String> actual = JsonPaths.text(body, successPath);
				boolean ok = false;
				if (actual.isPresent()) {
					for (JsonNode expected : this.config.path("successJsonValues")) {
						ok |= expected.asString().equals(actual.get());
					}
				}
				if (!ok) {
					return SmsResult.failed(errorCode(body));
				}
			}
			String ref = null;
			String refPath = this.config.path("messageIdJsonPath").asString("");
			if (!refPath.isEmpty() && body != null) {
				ref = JsonPaths.text(body, refPath).map(ErrorCodes::safeRef).orElse(null);
			}
			return SmsResult.accepted(ref);
		}
		if (status == 401 || status == 403) {
			return SmsResult.failed("auth_failed");
		}
		String code = errorCode(body);
		return SmsResult.failed(ErrorCodes.PROVIDER_ERROR.equals(code) ? "http_" + status : code);
	}

	private String errorCode(JsonNode body) {
		String path = this.config.path("errorCodeJsonPath").asString("");
		if (body == null || path.isEmpty()) {
			return ErrorCodes.PROVIDER_ERROR;
		}
		return JsonPaths.text(body, path).map(ErrorCodes::fromProvider).orElse(ErrorCodes.PROVIDER_ERROR);
	}

	private JsonNode parse(String body) {
		if (body == null || body.isBlank()) {
			return null;
		}
		try {
			return this.json.readTree(body);
		}
		catch (RuntimeException ex) {
			return null;
		}
	}

	private List<Integer> intList(String field, List<Integer> fallback) {
		JsonNode list = this.config.path(field);
		if (!list.isArray()) {
			return fallback;
		}
		List<Integer> out = new ArrayList<>();
		list.forEach((n) -> out.add(n.asInt()));
		return out;
	}

	private HttpRequest buildRequest(Map<String, String> values) {
		String method = this.config.path("method").asString("POST");
		String format = this.config.path("bodyFormat").asString(method.equals("GET") ? "NONE" : "JSON");
		URI uri = URI.create(render(this.config.path("url").asString(), values, Encoding.URL));
		HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(this.total);
		for (Map.Entry<String, JsonNode> h : this.config.path("headers").properties()) {
			String value = render(h.getValue().asString(), values, Encoding.HEADER);
			if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
				throw new IllegalArgumentException("header");
			}
			builder.header(h.getKey(), value);
		}
		String body = "";
		if (!format.equals("NONE")) {
			body = render(this.config.path("bodyTemplate").asString(), values, format.equals("JSON") ? Encoding.JSON : Encoding.URL);
			builder.header("Content-Type",
					format.equals("JSON") ? "application/json; charset=utf-8" : "application/x-www-form-urlencoded; charset=utf-8");
		}
		builder.method(method, format.equals("NONE") ? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
		return builder.build();
	}

	private enum Encoding {

		URL, JSON, HEADER

	}

	private static final class MissingSecret extends RuntimeException {

		private static final long serialVersionUID = 1L;

		MissingSecret() {
			super("secret", null, false, false);
		}

	}

	private String render(String template, Map<String, String> values, Encoding encoding) {
		Matcher m = TOKEN.matcher(template);
		StringBuilder out = new StringBuilder();
		while (m.find()) {
			String token = m.group(1);
			String value;
			if (token.startsWith("secret:")) {
				value = this.secrets.resolve(token.substring(7)).orElseThrow(MissingSecret::new);
			}
			else if (encoding == Encoding.HEADER) {
				// headers carry credentials only, never the number or the text
				throw new IllegalArgumentException("header");
			}
			else {
				value = values.getOrDefault(token, "");
			}
			String encoded = switch (encoding) {
				case URL -> URLEncoder.encode(value, StandardCharsets.UTF_8);
				case JSON -> escapeJson(value);
				case HEADER -> value;
			};
			m.appendReplacement(out, Matcher.quoteReplacement(encoded));
		}
		m.appendTail(out);
		return out.toString();
	}

	private static String escapeJson(String value) {
		StringBuilder sb = new StringBuilder(value.length() + 8);
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			switch (c) {
				case '"' -> sb.append("\\\"");
				case '\\' -> sb.append("\\\\");
				case '\n' -> sb.append("\\n");
				case '\r' -> sb.append("\\r");
				case '\t' -> sb.append("\\t");
				default -> {
					if (c < 0x20) {
						sb.append(String.format("\\u%04x", (int) c));
					}
					else {
						sb.append(c);
					}
				}
			}
		}
		return sb.toString();
	}

	/** Lets requests in flight finish and takes no new ones (the configuration was replaced). */
	@Override
	public void close() {
		this.client.shutdown();
	}

}
