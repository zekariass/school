package com.nemaz.school.tutors.application;

import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.consent.PlatformNotices;
import com.nemaz.school.consent.PlatformNotices.Notice;
import com.nemaz.school.consent.PlatformNotices.NoticeText;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tutor terms (M27a, Database_Design §4.27): a {@code TUTOR_TERMS} policy document of the tutor's country (DRAFT text until
 * counsel reviewed it), versioned. The tutor must accept the version in force before the listing can be submitted for review, and a
 * tutor is contactable only while an accepted version is in force (a new version that requires it takes every such tutor out of
 * contact until they accept again). A country without the document lists nobody.
 */
@Service
@Transactional
public class TutorTermsService {

	private final TutorAccess access;

	private final PlatformNotices notices;

	TutorTermsService(TutorAccess access, PlatformNotices notices) {
		this.access = access;
		this.notices = notices;
	}

	@Schema(name = "TutorTermsView", description = "The tutor terms of the tutor's country in force, and whether the tutor accepted them")
	public record TermsView(@NotNull UUID versionId, @NotNull String versionLabel, @NotNull String languageCode, @NotNull String title,
			@NotNull String content, @NotNull Instant effectiveFrom, @NotNull boolean accepted) {
	}

	public record AcceptRequest(@NotNull(message = "validation.required") UUID versionId) {
	}

	private static String language(CurrentUser user) {
		return (user.locale() != null) ? user.locale().getLanguage() : LocaleContextHolder.getLocale().getLanguage();
	}

	@Transactional(readOnly = true)
	public TermsView view(CurrentUser user) {
		Profile p = this.access.requireOwn(user.userId());
		return view(user, p);
	}

	private TermsView view(CurrentUser user, Profile p) {
		NoticeText text = this.notices.current(Notice.TUTOR_TERMS, p.countryCode(), language(user))
			.orElseThrow(() -> ApiException.conflict("tutor.terms_unavailable"));
		return new TermsView(text.versionId(), text.versionLabel(), text.languageCode(), text.title(), text.content(), text.effectiveFrom(),
				this.notices.acceptedInForce(p.userId(), Notice.TUTOR_TERMS, p.countryCode()));
	}

	/** Records the tutor's acceptance of the version in force (409 {@code consent.version_outdated} for any other). Idempotent. */
	public TermsView accept(CurrentUser user, UUID versionId) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		if (versionId == null) {
			throw ApiException.badRequest("validation.required");
		}
		this.notices.accept(p.userId(), Notice.TUTOR_TERMS, p.countryCode(), versionId);
		return view(user, p);
	}

	/** 409 {@code tutor.terms_not_accepted} unless the tutor accepted the terms in force (before the listing goes to review). */
	@Transactional(readOnly = true)
	public void requireAccepted(CurrentUser user) {
		Profile p = this.access.requireOwn(user.userId());
		if (this.notices.current(Notice.TUTOR_TERMS, p.countryCode(), language(user)).isEmpty()) {
			throw ApiException.conflict("tutor.terms_unavailable");
		}
		if (!this.notices.acceptedInForce(p.userId(), Notice.TUTOR_TERMS, p.countryCode())) {
			throw ApiException.conflict("tutor.terms_not_accepted");
		}
	}

}
