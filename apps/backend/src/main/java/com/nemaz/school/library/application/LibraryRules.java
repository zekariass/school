package com.nemaz.school.library.application;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.text.PlainText;

/**
 * The pure validation rules of the library: texts are plain text, a link is a plain http or https address, and the vocabularies are
 * closed. Every refusal is a 422 with its own code ({@code error.library.*}).
 */
final class LibraryRules {

	static final int TITLE_MAX = 200;

	static final int DESCRIPTION_MAX = 4000;

	static final int URL_MAX = 2048;

	private LibraryRules() {
	}

	static String title(String raw) {
		String text = (raw == null) ? "" : PlainText.clean(raw).replace('\n', ' ');
		if (text.isEmpty() || PlainText.length(text) > TITLE_MAX) {
			throw ApiException.unprocessable("library.title_invalid", TITLE_MAX);
		}
		return text;
	}

	/** Plain text of at most {@code max} characters; blank becomes null. */
	static String text(String raw, int max, String code) {
		if (raw == null) {
			return null;
		}
		String text = PlainText.clean(raw);
		if (text.isEmpty()) {
			return null;
		}
		if (PlainText.length(text) > max) {
			throw ApiException.unprocessable(code, max);
		}
		return text;
	}

	static String description(String raw) {
		return text(raw, DESCRIPTION_MAX, "library.text_too_long");
	}

	static String shortText(String raw) {
		return text(raw, 200, "library.text_too_long");
	}

	static String licenseDetails(String raw) {
		return text(raw, 1000, "library.text_too_long");
	}

	static String isbn(String raw) {
		String text = text(raw, 20, "library.isbn_invalid");
		if (text != null && !text.matches("[0-9Xx][0-9Xx -]{4,19}")) {
			throw ApiException.unprocessable("library.isbn_invalid", 20);
		}
		return text;
	}

	static String resourceType(String raw) {
		String type = (raw == null) ? "" : raw.trim().toUpperCase(Locale.ROOT);
		if (!LibraryModels.RESOURCE_TYPES.contains(type)) {
			throw ApiException.unprocessable("library.resource_type_invalid");
		}
		return type;
	}

	static String licenseType(String raw) {
		String type = (raw == null) ? "UNKNOWN" : raw.trim().toUpperCase(Locale.ROOT);
		if (!LibraryModels.LICENSE_TYPES.contains(type)) {
			throw ApiException.unprocessable("library.license_invalid");
		}
		return type;
	}

	/**
	 * A link a person may open: an absolute http or https address with a host, no user name or password, no spaces or control
	 * characters, at most 2,048 characters. Nothing else ({@code javascript:}, {@code data:}, {@code file:}, relative paths) is
	 * accepted; the server never fetches it.
	 */
	static String externalUrl(String raw) {
		String url = (raw == null) ? "" : raw.trim();
		if (url.isEmpty() || url.length() > URL_MAX || url.chars().anyMatch((c) -> Character.isWhitespace(c) || Character.isISOControl(c))) {
			throw ApiException.unprocessable("library.url_invalid");
		}
		try {
			URI uri = new URI(url);
			String scheme = uri.getScheme();
			if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
					|| uri.getHost() == null || uri.getHost().isBlank() || uri.getUserInfo() != null) {
				throw ApiException.unprocessable("library.url_invalid");
			}
			return url;
		}
		catch (URISyntaxException ex) {
			throw ApiException.unprocessable("library.url_invalid");
		}
	}

	/** Whether a licence lets the school hand out copies and share beyond its own walls. */
	static boolean openLicense(String licenseType) {
		return LibraryModels.OPEN_LICENSES.contains(licenseType);
	}

	/** Names of a category in several languages: at least one, at most eight, short plain texts. */
	static Map<String, String> categoryName(Map<String, String> raw) {
		if (raw == null || raw.isEmpty() || raw.size() > 8) {
			throw ApiException.unprocessable("library.category_name_invalid");
		}
		Map<String, String> clean = new LinkedHashMap<>();
		for (Map.Entry<String, String> entry : raw.entrySet()) {
			String language = (entry.getKey() == null) ? "" : entry.getKey().trim();
			String name = (entry.getValue() == null) ? "" : PlainText.clean(entry.getValue()).replace('\n', ' ');
			if (!language.matches("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})?") || name.isEmpty() || PlainText.length(name) > 120) {
				throw ApiException.unprocessable("library.category_name_invalid");
			}
			clean.put(language, name);
		}
		return clean;
	}

	/** The audience roles of a rule: any of STUDENT, TEACHER, GUARDIAN; all three when none are given. */
	static List<String> audienceRoles(List<String> raw) {
		if (raw == null || raw.isEmpty()) {
			return List.of("STUDENT", "TEACHER", "GUARDIAN");
		}
		Set<String> roles = new LinkedHashSet<>();
		for (String role : raw) {
			String value = (role == null) ? "" : role.trim().toUpperCase(Locale.ROOT);
			if (!LibraryModels.AUDIENCE_ROLES.contains(value)) {
				throw ApiException.unprocessable("library.audience_role_invalid");
			}
			roles.add(value);
		}
		return new ArrayList<>(roles);
	}

	/** Fields that {@code clear} may name. */
	static final Set<String> CLEARABLE = Set.of("gradeLevelId", "subjectId", "categoryId", "languageCode", "description", "authorName",
			"publisher", "isbn", "licenseDetails");

	static Set<String> clearSet(List<String> raw) {
		Set<String> clear = new LinkedHashSet<>();
		if (raw != null) {
			for (String field : raw) {
				if (!CLEARABLE.contains(field)) {
					throw ApiException.unprocessable("library.clear_invalid");
				}
				clear.add(field);
			}
		}
		return clear;
	}

	/** A search text: at least two and at most 100 characters; LIKE wildcards are matched literally. */
	static String searchText(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String text = PlainText.clean(raw).replace('\n', ' ');
		int length = PlainText.length(text);
		if (length < 2 || length > 100) {
			throw ApiException.unprocessable("library.search_invalid", 2, 100);
		}
		return text;
	}

	static String likePattern(String text) {
		return "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
	}

}
