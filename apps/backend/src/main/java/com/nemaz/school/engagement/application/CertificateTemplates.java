package com.nemaz.school.engagement.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.text.PlainText;

/**
 * The closed vocabulary of a certificate template (rule book C4) and its normalizers, pure functions like
 * {@code IdCardModels.normalizeLayout}: no unknown key, nothing outside the lists, no free colour, font or URL; texts are plain text
 * (never markup) of limited length and only in the school's content languages. Every problem is 400
 * {@code certificate.template_invalid}.
 */
final class CertificateTemplates {

	static final String INVALID = "certificate.template_invalid";

	static final int MAX_TEMPLATES = 50;

	static final int MAX_ART = 100;

	static final Set<String> DESIGNS = Set.of("CLASSIC", "RIBBON", "STARS", "MODERN", "PLAIN");

	static final Set<String> PALETTES = Set.of("GRAPE", "SKY", "MEADOW", "SUNSHINE", "CORAL", "SLATE");

	static final Set<String> PAGE_SIZES = Set.of("A4", "LETTER");

	static final Set<String> ORIENTATIONS = Set.of("LANDSCAPE", "PORTRAIT");

	static final String DEFAULT_DESIGN = "CLASSIC";

	static final String DEFAULT_PALETTE = "GRAPE";

	static final String DEFAULT_PAGE_SIZE = "A4";

	static final String DEFAULT_ORIENTATION = "LANDSCAPE";

	/** The text fields of one language with their maximum lengths (characters). */
	static final Map<String, Integer> TEXT_FIELDS = Map.of("headline", 80, "presented", 120, "closing", 240);

	static final int NAME_MAX = 80;

	static final int TITLE_MAX = 80;

	/** The options and their defaults when the template says nothing. */
	static final Map<String, Boolean> OPTION_DEFAULTS = optionDefaults();

	private static Map<String, Boolean> optionDefaults() {
		Map<String, Boolean> defaults = new LinkedHashMap<>();
		defaults.put("showLogo", true);
		defaults.put("showSchoolName", true);
		defaults.put("showBadgeIcon", true);
		defaults.put("showBadgeDescription", false);
		defaults.put("showDate", true);
		return java.util.Collections.unmodifiableMap(defaults);
	}

	private CertificateTemplates() {
	}

	/** A value of a closed list: the default when absent, 400 when not in the list. */
	static String choice(String given, Set<String> allowed, String fallback) {
		if (given == null) {
			return fallback;
		}
		if (!allowed.contains(given)) {
			throw ApiException.badRequest(INVALID);
		}
		return given;
	}

	/** The name shown in the administrator's list: plain text, 1 to 80 characters. */
	static String name(String raw) {
		String name = PlainText.clean(raw).replaceAll("\\s+", " ");
		if (name.isEmpty() || PlainText.length(name) > NAME_MAX) {
			throw ApiException.badRequest(INVALID);
		}
		return name;
	}

	/**
	 * {@code texts}: language code to {headline, presented, closing}. Languages must be among {@code languages} (the school's content
	 * languages), the fields among the three, each plain text within its limit; an empty text is left out, and so is a language with no
	 * text left. The result is what is stored.
	 */
	static Map<String, Map<String, String>> normalizeTexts(Map<String, Map<String, String>> texts, Set<String> languages) {
		Map<String, Map<String, String>> result = new LinkedHashMap<>();
		if (texts == null) {
			return result;
		}
		for (Map.Entry<String, Map<String, String>> language : texts.entrySet()) {
			String code = language.getKey();
			if (code == null || !languages.contains(code) || language.getValue() == null) {
				throw ApiException.badRequest(INVALID);
			}
			Map<String, String> fields = new LinkedHashMap<>();
			for (Map.Entry<String, String> field : language.getValue().entrySet()) {
				Integer max = TEXT_FIELDS.get(field.getKey());
				if (max == null) {
					throw ApiException.badRequest(INVALID);
				}
				String text = oneLine(field.getKey(), field.getValue());
				if (PlainText.length(text) > max) {
					throw ApiException.badRequest(INVALID);
				}
				if (!text.isEmpty()) {
					fields.put(field.getKey(), text);
				}
			}
			if (!fields.isEmpty()) {
				result.put(code, fields);
			}
		}
		return result;
	}

	/** The headline and the "presented" line are single lines (a line break becomes a space); the closing may have lines. */
	private static String oneLine(String field, String raw) {
		String text = PlainText.clean(raw);
		return "closing".equals(field) ? text : text.replaceAll("\\s+", " ");
	}

	/** The options with the defaults filled in; an unknown key or a value that is not a boolean is refused. */
	static Map<String, Boolean> normalizeOptions(Map<String, Boolean> options) {
		Map<String, Boolean> result = new LinkedHashMap<>(OPTION_DEFAULTS);
		if (options == null) {
			return result;
		}
		for (Map.Entry<String, Boolean> option : options.entrySet()) {
			if (!OPTION_DEFAULTS.containsKey(option.getKey()) || option.getValue() == null) {
				throw ApiException.badRequest(INVALID);
			}
			result.put(option.getKey(), option.getValue());
		}
		return result;
	}

	/** The titles of a signature block: language (among {@code languages}) to a plain title of at most 80 characters. */
	static Map<String, String> normalizeTitles(Map<String, String> titles, Set<String> languages) {
		Map<String, String> result = new LinkedHashMap<>();
		if (titles == null) {
			return result;
		}
		for (Map.Entry<String, String> title : titles.entrySet()) {
			if (title.getKey() == null || !languages.contains(title.getKey())) {
				throw ApiException.badRequest(INVALID);
			}
			String text = PlainText.clean(title.getValue()).replaceAll("\\s+", " ");
			if (PlainText.length(text) > TITLE_MAX) {
				throw ApiException.badRequest(INVALID);
			}
			if (!text.isEmpty()) {
				result.put(title.getKey(), text);
			}
		}
		return result;
	}

	/** At most two signature blocks. */
	static void checkSignatureCount(List<?> signatures) {
		if (signatures != null && signatures.size() > 2) {
			throw ApiException.badRequest(INVALID);
		}
	}

}
