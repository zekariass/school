package com.nemaz.school.translation.infrastructure;

import java.util.LinkedHashMap;
import java.util.Map;

import com.nemaz.school.translation.TranslationProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Google Cloud Translation - Basic (v2): {@code POST <base>/language/translate/v2} with the key in the {@code X-goog-api-key}
 * header (never in the URL, where it would end up in access logs), a JSON body {@code {q, target, format: "text", source?}} and
 * the answer {@code data.translations[0].translatedText} (with {@code detectedSourceLanguage} when no source was sent). Plain
 * text in, plain text out: the clients render it as text, never as HTML. Failures are a {@link TranslationException} whose
 * message is a fixed code ({@code google_http_403}, {@code google_unreachable}, {@code google_answer_invalid}); no body is
 * logged or kept.
 */
public class GoogleTranslationProvider implements TranslationProvider {

	static final String PATH = "/language/translate/v2";

	private static final Logger log = LoggerFactory.getLogger(GoogleTranslationProvider.class);

	private final RestClient client;

	private final JsonMapper json;

	public GoogleTranslationProvider(TranslationProperties props, JsonMapper json) {
		TranslationProperties.Google google = props.google();
		if (TranslationProperties.isBlank(google.apiKey())) {
			throw new IllegalStateException("school.translation.provider=google needs SCHOOL_TRANSLATION_GOOGLE_API_KEY");
		}
		this.client = ProviderClients.builder(google.baseUrl(), props.connectTimeout(), props.timeout())
			.defaultHeader("X-goog-api-key", google.apiKey().strip())
			.build();
		this.json = json;
	}

	@Override
	public String name() {
		return "google";
	}

	@Override
	public String translate(TranslationRequest request) throws TranslationException {
		return translateDetecting(request).text();
	}

	@Override
	public Translated translateDetecting(TranslationRequest request) throws TranslationException {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("q", request.text());
		body.put("target", request.targetLanguage());
		body.put("format", "text");
		if (request.sourceLanguage() != null) {
			body.put("source", request.sourceLanguage());
		}
		String answer;
		try {
			answer = this.client.post()
				.uri(PATH)
				.contentType(MediaType.APPLICATION_JSON)
				.body(this.json.writeValueAsString(body))
				.retrieve()
				.body(String.class);
		}
		catch (RestClientResponseException ex) {
			log.warn("Google translation answered HTTP {}", ex.getStatusCode().value());
			throw new TranslationException("google_http_" + ex.getStatusCode().value(), null);
		}
		catch (RestClientException ex) {
			log.warn("Google translation unreachable: {}", ex.getClass().getSimpleName());
			throw new TranslationException("google_unreachable", null);
		}
		try {
			JsonNode first = this.json.readTree(answer).path("data").path("translations").path(0);
			JsonNode text = first.path("translatedText");
			if (!text.isString()) {
				throw new TranslationException("google_answer_invalid", null);
			}
			JsonNode detected = first.path("detectedSourceLanguage");
			return new Translated(text.asString(), detected.isString() ? detected.asString() : null);
		}
		catch (RuntimeException ex) {
			throw new TranslationException("google_answer_invalid", null);
		}
	}

	@Override
	public String toString() {
		return "GoogleTranslationProvider[redacted]";
	}

}
