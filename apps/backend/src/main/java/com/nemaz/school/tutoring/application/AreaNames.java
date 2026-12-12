package com.nemaz.school.tutoring.application;

import java.util.Locale;
import java.util.Map;

import com.nemaz.school.common.i18n.SupportedLocales;

/**
 * Picks the name of an administrative area for a reader: the reader's own language, else English (the fallback language of the
 * platform), else the first name the area has (by language code, so the choice is stable), else nothing. The names are public reference
 * data ({@code administrative_areas.name_i18n}); nothing here is a person's.
 */
final class AreaNames {

	private AreaNames() {
	}

	static String pick(Map<String, String> names, Locale locale) {
		if (names == null || names.isEmpty()) {
			return null;
		}
		String own = (locale == null) ? null : usable(names.get(locale.getLanguage()));
		if (own != null) {
			return own;
		}
		String fallback = usable(names.get(SupportedLocales.FALLBACK));
		if (fallback != null) {
			return fallback;
		}
		return names.entrySet().stream().sorted(Map.Entry.comparingByKey()).map((e) -> usable(e.getValue())).filter(java.util.Objects::nonNull).findFirst().orElse(null);
	}

	private static String usable(String name) {
		return (name == null || name.isBlank()) ? null : name.strip();
	}

}
