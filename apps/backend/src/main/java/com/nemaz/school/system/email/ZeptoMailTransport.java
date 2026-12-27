package com.nemaz.school.system.email;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.security.Masking;
import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Sends through the ZeptoMail Send Mail API: {@code POST <base>/v1.1/email}, {@code Authorization: Zoho-enczapikey <send mail
 * token>}, JSON ({@code from}, {@code to[].email_address}, {@code subject}, {@code textbody}, {@code htmlbody},
 * {@code track_clicks=false}, {@code track_opens=false}, {@code client_reference}, optional {@code bounce_address}).
 *
 * <p>
 * Answers: 2xx is accepted (the {@code request_id} is kept); 400/422 whose detail points at the recipient is an address the provider
 * refuses ({@code REJECTED_ADDRESS}: never retried, recorded as undeliverable), any other 4xx a message it refuses for good;
 * 401/403 (a bad or revoked token), 408, 429, 5xx, timeouts and network errors are transient. Redirects are never followed (the
 * token must not travel to another host), an answer is read up to 64 KiB, and neither the token, an address in full, a subject nor
 * a text is ever logged: only the status and the provider's error code.
 */
final class ZeptoMailTransport implements EmailTransport {

	private static final Logger log = LoggerFactory.getLogger(ZeptoMailTransport.class);

	private static final int MAX_ANSWER_BYTES = 64 * 1024;

	private final RestClient client;

	private final JsonMapper json;

	private final EmailAddresses.Sender from;

	private final String bounceAddress;

	ZeptoMailTransport(EmailProperties props, JsonMapper json) {
		EmailProperties.ZeptoMail zepto = props.zeptomail();
		// the JDK client never repeats a POST (HttpURLConnection may, which would send an e-mail twice) and never follows a redirect
		HttpClient http = HttpClient.newBuilder()
			.connectTimeout(zepto.timeout())
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
		factory.setReadTimeout(zepto.timeout());
		String base = zepto.baseUrl().toString().replaceAll("/+$", "");
		this.client = RestClient.builder()
			.requestFactory(factory)
			.baseUrl(base)
			.defaultHeader(HttpHeaders.AUTHORIZATION, "Zoho-enczapikey " + zepto.token())
			.defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
			.build();
		this.json = json;
		this.from = EmailAddresses.parseSender(props.from())
			.orElseThrow(() -> new IllegalStateException("school.mail.from is not a valid sender address"));
		this.bounceAddress = props.bounceAddress().isBlank() ? null : props.bounceAddress().trim();
	}

	@Override
	public boolean configured() {
		return true;
	}

	@Override
	public EmailResult deliver(EmailMessage message) {
		if (EmailAddresses.normalize(message.to()).isEmpty()) {
			return EmailResult.rejectedAddress("invalid_address");
		}
		String body = this.json.writeValueAsString(payload(message));
		try {
			return this.client.post()
				.uri("/v1.1/email")
				.contentType(MediaType.APPLICATION_JSON)
				.body(body)
				.exchange((request, response) -> classify(response.getStatusCode().value(), read(response.getBody()),
						message.to()));
		}
		catch (ResourceAccessException ex) {
			log.warn("ZeptoMail is unreachable ({}) for a message to {}", ex.getCause() != null ? ex.getCause().getClass().getSimpleName()
					: ex.getClass().getSimpleName(), Masking.email(message.to()));
			return EmailResult.transientFailure("zeptomail_unreachable");
		}
		catch (RestClientException | IllegalStateException ex) {
			log.warn("ZeptoMail call failed ({}) for a message to {}", ex.getClass().getSimpleName(), Masking.email(message.to()));
			return EmailResult.transientFailure("zeptomail_error");
		}
	}

	Map<String, Object> payload(EmailMessage message) {
		Map<String, Object> payload = new LinkedHashMap<>();
		Map<String, Object> sender = new LinkedHashMap<>();
		sender.put("address", this.from.address());
		if (!this.from.name().isBlank()) {
			sender.put("name", this.from.name());
		}
		payload.put("from", sender);
		payload.put("to", List.of(Map.of("email_address", Map.of("address", message.to().trim()))));
		payload.put("subject", message.subject());
		payload.put("textbody", message.text());
		if (message.html() != null) {
			payload.put("htmlbody", message.html());
		}
		payload.put("track_clicks", false);
		payload.put("track_opens", false);
		payload.put("client_reference", (message.reference() != null) ? message.reference() : UUID.randomUUID().toString());
		if (this.bounceAddress != null) {
			payload.put("bounce_address", this.bounceAddress);
		}
		return payload;
	}

	EmailResult classify(int status, String answer, String to) {
		if (status >= 200 && status < 300) {
			return EmailResult.sent(text(parse(answer), "request_id"));
		}
		JsonNode root = parse(answer);
		String code = errorCode(root);
		log.warn("ZeptoMail answered {} ({}) for a message to {}", status, (code != null) ? code : "no code", Masking.email(to));
		if (status == 401 || status == 403) {
			// the token is wrong, revoked or not allowed for this domain: the operator must act, the message is kept meanwhile
			return EmailResult.transientFailure("zeptomail_auth_" + status);
		}
		if (status == 408 || status == 425 || status == 429 || status >= 500) {
			return EmailResult.transientFailure("zeptomail_http_" + status);
		}
		if (pointsAtRecipient(root)) {
			return EmailResult.rejectedAddress("zeptomail_invalid_address");
		}
		return EmailResult.rejectedMessage("zeptomail_http_" + status + ((code != null) ? "_" + code : ""));
	}

	private static String read(InputStream in) {
		try (in) {
			return new String(in.readNBytes(MAX_ANSWER_BYTES), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			return "";
		}
	}

	private JsonNode parse(String answer) {
		try {
			return (answer == null || answer.isBlank()) ? this.json.createObjectNode() : this.json.readTree(answer);
		}
		catch (RuntimeException ex) {
			return this.json.createObjectNode();
		}
	}

	/** {@code error.code} (documented shape) or {@code data.error_code}. Provider codes such as TM_3201; never user data. */
	private static String errorCode(JsonNode root) {
		String code = text(root.path("error"), "code");
		if (code == null) {
			code = text(root.path("data"), "error_code");
		}
		return (code != null && code.matches("^[A-Za-z0-9_.-]{1,40}$")) ? code : null;
	}

	/** True when a detail of the error names the recipient ({@code target: "to..."} or an invalid e-mail address message). */
	private static boolean pointsAtRecipient(JsonNode root) {
		JsonNode details = root.path("error").path("details");
		if (!details.isArray()) {
			return false;
		}
		for (JsonNode detail : details) {
			String target = text(detail, "target");
			String message = text(detail, "message");
			if (target != null && (target.toLowerCase(Locale.ROOT).startsWith("to") || target.toLowerCase(Locale.ROOT).contains("email_address"))) {
				return true;
			}
			if (message != null && message.toLowerCase(Locale.ROOT).contains("email address")) {
				return true;
			}
		}
		return false;
	}

	private static String text(JsonNode node, String field) {
		JsonNode value = node.get(field);
		return (value == null || value.isNull() || !value.isString()) ? null : value.asString();
	}

}
