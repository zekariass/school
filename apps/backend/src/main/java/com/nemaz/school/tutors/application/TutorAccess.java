package com.nemaz.school.tutors.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tutors.application.TutorModels.ListingStatus;
import com.nemaz.school.tutors.application.TutorModels.VerificationStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The access rules of the tutor module, in one place.
 * <ul>
 * <li><b>The switch:</b> the setting {@code tutor_directory.enabled} (default off), resolved for the tutor's country (a country's
 * value wins over the platform's). While it is off every tutor endpoint answers 403 {@code tutor.directory_disabled} (the
 * capabilities answer {@code enabled=false}) and the identity-document upload is refused. Reviewers keep their endpoints: they
 * only ever see what was submitted while it was on.</li>
 * <li><b>Who may be a tutor:</b> an adult with a plain, active, phone-verified account that is not, and never was, a student
 * (managed students and any account with a student profile are refused), and whose date of birth, when the platform knows it,
 * shows 18 or over. Tutors are adults who list themselves; nothing here lets a tutor see or contact a student or a guardian.</li>
 * <li><b>Whose profile:</b> a tutor reads and changes only their own ({@code user_id} is the caller's); anybody else's is simply
 * not there (404 {@code tutor.profile_not_found}), and so is everything for an account without a profile, a student's included.</li>
 * </ul>
 */
@Component
public class TutorAccess {

	/** The platform or country setting that switches the tutor directory on. */
	public static final String SETTING = "tutor_directory.enabled";

	private static final int ADULT_YEARS = 18;

	private final SettingsService settings;

	private final JdbcClient jdbc;

	private final Clock clock;

	private final TutorBanMarkers bans;

	TutorAccess(SettingsService settings, JdbcClient jdbc, Clock clock, TutorBanMarkers bans) {
		this.settings = settings;
		this.jdbc = jdbc;
		this.clock = clock;
		this.bans = bans;
	}

	/** One row of {@code tutor_profiles} as the services need it. */
	record Profile(UUID userId, String countryCode, String headline, String bio, Integer yearsExperience, UUID photoMediaId,
			VerificationStatus verification, Instant verifiedAt, ListingStatus listing, String listingReasonCode, Instant listedAt,
			int contentRev, Integer approvedRev) {
	}

	private static final String PROFILE_COLUMNS = """
			user_id, country_code, headline, bio, years_experience, photo_media_id, verification_status, verified_at, listing_status,
			listing_reason_code, listed_at, listing_content_rev, listing_approved_rev""";

	static Profile profile(ResultSet rs, int row) throws SQLException {
		return new Profile(Rows.uuid(rs, "user_id"), rs.getString("country_code").trim(), rs.getString("headline"), rs.getString("bio"),
				Rows.integer(rs, "years_experience"), Rows.uuid(rs, "photo_media_id"), VerificationStatus.valueOf(rs.getString("verification_status")),
				Rows.instant(rs, "verified_at"), ListingStatus.valueOf(rs.getString("listing_status")), rs.getString("listing_reason_code"),
				Rows.instant(rs, "listed_at"), rs.getInt("listing_content_rev"), Rows.integer(rs, "listing_approved_rev"));
	}

	/** Is the directory switched on for this country? */
	public boolean enabled(String countryCode) {
		return this.settings.getBoolean(SETTING, SettingScope.country(countryCode));
	}

	void requireEnabled(String countryCode) {
		if (!enabled(countryCode)) {
			throw ApiException.forbidden("tutor.directory_disabled");
		}
	}

	/** The profile of {@code userId} for reading, or 404; the directory must be on for its country (403 otherwise). */
	Profile requireOwn(UUID userId) {
		Profile p = find(userId, false);
		requireEnabled(p.countryCode());
		return p;
	}

	/** The profile locked for update (one change at a time per tutor), same rules as {@link #requireOwn}. */
	Profile requireOwnForUpdate(UUID userId) {
		Profile p = find(userId, true);
		requireEnabled(p.countryCode());
		return p;
	}

	/** A profile by tutor id for the reviewers' paths: no switch (reviewers see what exists), 404 when there is none. */
	Profile require(UUID tutorId, boolean lock) {
		return find(tutorId, lock);
	}

	private Profile find(UUID userId, boolean lock) {
		return this.jdbc.sql("select " + PROFILE_COLUMNS + " from tutor_profiles where user_id = :id" + (lock ? " for update" : ""))
			.param("id", userId)
			.query(TutorAccess::profile)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.profile_not_found"));
	}

	boolean hasProfile(UUID userId) {
		return this.jdbc.sql("select exists (select 1 from tutor_profiles where user_id = :id)").param("id", userId).query(Boolean.class).single();
	}

	/**
	 * Whether the account may become a tutor. Account type, status, a verified phone and the absence of any student profile are
	 * facts of the account; the date of birth is checked when the platform has one.
	 */
	boolean eligible(UUID userId) {
		return this.jdbc.sql("""
				select u.account_type, u.status, u.phone_verified_at is not null as phone_ok, u.date_of_birth, u.deleted_at is not null as deleted,
				       exists (select 1 from student_profiles s where s.user_id = u.id) as student
				  from users u where u.id = :id""")
			.param("id", userId)
			.query((rs, row) -> {
				LocalDate born = Rows.date(rs, "date_of_birth");
				LocalDate today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC);
				boolean adult = born == null || !born.isAfter(today.minusYears(ADULT_YEARS));
				return "STANDARD".equals(rs.getString("account_type")) && "ACTIVE".equals(rs.getString("status")) && rs.getBoolean("phone_ok")
						&& !rs.getBoolean("deleted") && !rs.getBoolean("student") && adult;
			})
			.optional()
			.orElse(false);
	}

	void requireEligible(UUID userId) {
		// M27a: a phone of a tutor removed by a confirmed moderation case cannot start a fresh profile (the same generic refusal)
		if (!eligible(userId) || this.bans.phoneBanned(userId)) {
			throw ApiException.forbidden("tutor.not_eligible");
		}
	}

	/** The home country of an account (null when it has none). */
	String homeCountry(UUID userId) {
		return this.jdbc.sql("select home_country_code from users where id = :id").param("id", userId).query(String.class).optional().map(String::trim)
			.orElse(null);
	}

}
