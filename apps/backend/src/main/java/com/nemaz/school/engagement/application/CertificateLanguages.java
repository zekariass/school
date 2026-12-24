package com.nemaz.school.engagement.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.i18n.SupportedLocales;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A school's content languages for certificates (D42: from the school's country, never a list in code), with the school's own default
 * language first. The language of a printed certificate is the one asked for (400 {@code certificate.language_unsupported} when the
 * school does not offer it), else the viewer's when the school offers it, else the school's default.
 */
@Component
@Transactional(readOnly = true)
class CertificateLanguages {

	private final CountryResolver countries;

	private final TenantDirectory tenants;

	CertificateLanguages(CountryResolver countries, TenantDirectory tenants) {
		this.countries = countries;
		this.tenants = tenants;
	}

	/** The school's default language first, then the country's other languages alphabetically. */
	List<String> ordered(UUID schoolId) {
		LinkedHashSet<String> languages = new LinkedHashSet<>();
		this.tenants.school(schoolId).map(TenantDirectory.SchoolRef::defaultLanguageCode).ifPresent(languages::add);
		languages.addAll(new TreeSet<>(this.countries.forSchool(schoolId).languageCodes()));
		return new ArrayList<>(languages);
	}

	Set<String> contentLanguages(UUID schoolId) {
		return new LinkedHashSet<>(ordered(schoolId));
	}

	/** The language to print in. */
	String choose(UUID schoolId, String requested) {
		List<String> languages = ordered(schoolId);
		if (requested != null && !requested.isBlank()) {
			String code = requested.toLowerCase(Locale.ROOT);
			if (!languages.contains(code)) {
				throw ApiException.badRequest("certificate.language_unsupported");
			}
			return code;
		}
		String viewer = LocaleContextHolder.getLocale().getLanguage();
		if (languages.contains(viewer)) {
			return viewer;
		}
		return languages.isEmpty() ? SupportedLocales.FALLBACK : languages.getFirst();
	}

}
