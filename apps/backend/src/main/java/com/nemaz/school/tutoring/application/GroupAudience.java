package com.nemaz.school.tutoring.application;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.identity.UserDirectory;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tutors.GroupClassOffering;
import com.nemaz.school.tutors.GroupClassOffering.TutorBasics;

import org.springframework.stereotype.Component;

/**
 * Who may use group classes, in one place (docs 3; the learners' and the lessons' rules).
 * <ul>
 * <li>A student's or managed account learns nothing about the marketplace: 404 {@code tutoring.not_found} first, whatever is switched on.</li>
 * <li><b>Families</b> (search, a class, enrolments): the marketplace on in their country (403 {@code tutoring.disabled}), group classes on
 * there (403 {@code tutoring.group_classes_disabled}) and a verified adult (403 {@code tutoring.not_available}).</li>
 * <li><b>Tutors</b>: an account with a tutor profile (404 {@code tutor.profile_not_found}); writing needs group classes on in the tutor's
 * country (403 {@code tutoring.group_classes_disabled}).</li>
 * <li>Every read and write is limited per person (fail closed): {@code tutoring-group-read} 600 an hour, {@code tutoring-group-write} 120 an
 * hour.</li>
 * </ul>
 */
@Component
class GroupAudience {

	static final String RATE_CODE = "tutoring.rate_limited";

	private static final int READS_PER_HOUR = 600;

	private static final int WRITES_PER_HOUR = 120;

	private final AdultConfirmation adults;

	private final UserDirectory users;

	private final CountryResolver countries;

	private final LessonSettings settings;

	private final GroupClassOffering offering;

	private final RateLimiter limiter;

	GroupAudience(AdultConfirmation adults, UserDirectory users, CountryResolver countries, LessonSettings settings, GroupClassOffering offering,
			RateLimiter limiter) {
		this.adults = adults;
		this.users = users;
		this.countries = countries;
		this.settings = settings;
		this.offering = offering;
		this.limiter = limiter;
	}

	void requireNotChild(CurrentUser user) {
		if (this.adults.isChildAccount(user.userId())) {
			throw ApiException.notFound("tutoring.not_found");
		}
	}

	boolean verifiedAdult(UUID userId) {
		return this.adults.isVerifiedAdult(userId);
	}

	String homeCountry(UUID userId) {
		String home = Optional.ofNullable(this.users.preferences(List.of(userId)).get(userId)).map(UserDirectory.UserPreferences::homeCountryCode).orElse(null);
		return this.countries.forUser(home).code();
	}

	/** A family: not a child (404), the marketplace and group classes on in their country (403), a verified adult (403). Their country. */
	String requireFamily(CurrentUser user) {
		requireNotChild(user);
		String country = homeCountry(user.userId());
		if (!this.settings.enabled(country)) {
			throw ApiException.forbidden("tutoring.disabled");
		}
		if (!this.settings.groupClassesEnabled(country)) {
			throw ApiException.forbidden("tutoring.group_classes_disabled");
		}
		if (!this.adults.isVerifiedAdult(user.userId())) {
			throw ApiException.forbidden("tutoring.not_available");
		}
		return country;
	}

	/** A tutor: not a child (404), a tutor profile (404); with {@code writing}, group classes on in the tutor's country (403). */
	TutorBasics requireTutor(CurrentUser user, boolean writing) {
		requireNotChild(user);
		TutorBasics tutor = this.offering.basics(user.userId()).orElseThrow(() -> ApiException.notFound("tutor.profile_not_found"));
		if (writing && !this.settings.groupClassesEnabled(tutor.countryCode())) {
			throw ApiException.forbidden("tutoring.group_classes_disabled");
		}
		return tutor;
	}

	void limitReads(CurrentUser user) {
		this.limiter.consume("tutoring-group-read", user.userId().toString(), READS_PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	void limitWrites(CurrentUser user) {
		this.limiter.consume("tutoring-group-write", user.userId().toString(), WRITES_PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

}
