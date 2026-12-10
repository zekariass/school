package com.nemaz.school.tutoring.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.consent.PlatformNotices;
import com.nemaz.school.consent.PlatformNotices.Notice;
import com.nemaz.school.consent.PlatformNotices.NoticeText;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.identity.UserDirectory;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tutoring.application.BookingModels.FamilyNoticeView;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The family notice of online lessons ({@code TUTORING_FAMILY_NOTICE}, docs/Tutor_Marketplace.md 7.2 rule 8): the booking adult accepts
 * the country's current version (DRAFT until counsel approves it) before a lesson is held, and again after a version that requires it.
 * A hold without it is 409 {@code tutoring.family_notice_required} carrying {@code familyNoticeVersionId}; a country without the
 * document cannot hold lessons (the same 409 without a version: nothing is borrowed from another country). Read and accepted through
 * {@code GET /tutoring/family-notice} and {@code POST /tutoring/family-notice/accept}.
 */
@Service
@Transactional
public class FamilyNotice {

	private final PlatformNotices notices;

	private final AdultConfirmation adults;

	private final UserDirectory users;

	private final CountryResolver countries;

	private final LessonSettings settings;

	FamilyNotice(PlatformNotices notices, AdultConfirmation adults, UserDirectory users, CountryResolver countries, LessonSettings settings) {
		this.notices = notices;
		this.adults = adults;
		this.users = users;
		this.countries = countries;
		this.settings = settings;
	}

	/** 409 {@code tutoring.family_notice_required} (with the current version id when there is one) until accepted. */
	void requireAccepted(UUID userId, String countryCode) {
		if (this.notices.acceptedInForce(userId, Notice.TUTORING_FAMILY_NOTICE, countryCode)) {
			return;
		}
		ApiException refusal = ApiException.conflict("tutoring.family_notice_required");
		current(userId, countryCode).ifPresent((text) -> refusal.with("familyNoticeVersionId", text.versionId()));
		throw refusal;
	}

	private Optional<NoticeText> current(UUID userId, String countryCode) {
		UserDirectory.UserPreferences prefs = this.users.preferences(List.of(userId)).get(userId);
		String language = (prefs == null) ? null : prefs.languageCode();
		return this.notices.current(Notice.TUTORING_FAMILY_NOTICE, countryCode, language);
	}

	/** The adult's country after the booking checks: not a child (404), the marketplace on (403), a verified adult (403). */
	private String requireAdult(CurrentUser user) {
		UUID id = user.userId();
		if (this.adults.isChildAccount(id)) {
			throw ApiException.notFound("tutoring.not_found");
		}
		String home = Optional.ofNullable(this.users.preferences(List.of(id)).get(id)).map(UserDirectory.UserPreferences::homeCountryCode).orElse(null);
		String country = this.countries.forUser(home).code();
		if (!this.settings.enabled(country)) {
			throw ApiException.forbidden("tutoring.disabled");
		}
		if (!this.adults.isVerifiedAdult(id)) {
			throw ApiException.forbidden("tutoring.not_available");
		}
		return country;
	}

	@Transactional(readOnly = true)
	public FamilyNoticeView get(CurrentUser user) {
		String country = requireAdult(user);
		NoticeText text = current(user.userId(), country).orElseThrow(() -> ApiException.notFound("tutoring.family_notice_missing"));
		return new FamilyNoticeView(text.versionId(), text.versionLabel(), text.languageCode(), text.title(), text.content(),
				this.notices.acceptedInForce(user.userId(), Notice.TUTORING_FAMILY_NOTICE, country));
	}

	/** Records the acceptance of the current version (409 {@code consent.version_outdated} for any other); idempotent per version. */
	public FamilyNoticeView accept(CurrentUser user, UUID versionId) {
		String country = requireAdult(user);
		this.notices.accept(user.userId(), Notice.TUTORING_FAMILY_NOTICE, country, versionId);
		return get(user);
	}

}
