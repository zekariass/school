package com.nemaz.school.curriculum.application;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

import com.nemaz.school.common.error.ApiException;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The shape of a curriculum label ({@code name_i18n}, {@code title_i18n}, {@code description_i18n}): a non-empty map from a
 * language code to a non-blank text. The languages are the platform's enabled languages (the {@code languages} table: data, never
 * a list in code, D42).
 */
@Component
class LabelRules {

	static final int NAME_MAX = 200;

	static final int TEXT_MAX = 2000;

	private static final Pattern LANGUAGE = Pattern.compile("^[a-z]{2,3}$");

	private final JdbcClient jdbc;

	private final JsonMapper json;

	LabelRules(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** The cleaned labels (trimmed, NFC), or 422 {@code curriculum.labels_invalid} / {@code curriculum.language_unknown}. */
	Map<String, String> clean(Map<String, String> labels, int maxLength) {
		if (labels == null || labels.isEmpty()) {
			throw ApiException.unprocessable("curriculum.labels_invalid", maxLength);
		}
		Map<String, String> cleaned = new LinkedHashMap<>();
		for (Map.Entry<String, String> e : labels.entrySet()) {
			String language = e.getKey();
			String text = (e.getValue() == null) ? "" : Normalizer.normalize(e.getValue().strip(), Normalizer.Form.NFC);
			if (language == null || !LANGUAGE.matcher(language).matches()) {
				throw ApiException.unprocessable("curriculum.language_unknown", String.valueOf(language));
			}
			if (text.isEmpty() || text.codePointCount(0, text.length()) > maxLength) {
				throw ApiException.unprocessable("curriculum.labels_invalid", maxLength);
			}
			cleaned.put(language, text);
		}
		for (String code : cleaned.keySet()) {
			if (!knownLanguage(code)) {
				throw ApiException.unprocessable("curriculum.language_unknown", code);
			}
		}
		return cleaned;
	}

	String toJson(Map<String, String> cleaned) {
		return this.json.writeValueAsString(cleaned);
	}

	boolean knownLanguage(String code) {
		return this.jdbc.sql("select exists (select 1 from languages where is_enabled and code = :c)")
			.param("c", code)
			.query(Boolean.class)
			.single();
	}

}
