package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.tenancy.CountryResolver;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Who may use the tutor directory, in one place (Messaging_Rules R14, Database_Design 4.27; the SQL of what a visitor may see is
 * {@link #VISIBLE}). Families <b>find</b> tutors here; tutors, students and children are never the audience of a people search.
 * <ul>
 * <li><b>A student has no directory (404).</b> Any account that is, or ever was, a student profile, and any managed (school-created)
 * account, meets the same 404 {@code tutor.directory_not_found} as an unknown tutor, whatever the setting says: a child learns
 * nothing about the directory, not even whether it is on. (Messaging_Rules R4.6; a minor never contacts a tutor.)</li>
 * <li><b>Only a verified adult may browse</b> (a plain, ACTIVE, not deleted account that never was a student, and either (a) a
 * verified phone and a date of birth showing 18 or over, or (b) an ACTIVE, not custody-restricted guardian link that a school
 * verified, with no date of birth under 18). Anything else is 403 {@code tutor.directory_not_available}. Since M27 this is the
 * column {@code users.adult_confirmed_at} (derived by the database, cleared at once when its basis goes, so a link that was revoked
 * stops counting at once) plus the live floor, through {@link AdultConfirmation}.</li>
 * <li><b>One country.</b> A visitor searches the tutors of their own country (their home country, else the platform default) and
 * only while the directory is on there ({@code tutor_directory.enabled}, the country's value wins): 403
 * {@code tutor.directory_disabled} otherwise. A tutor of another country is simply not found.</li>
 * <li><b>Anonymous callers</b> never reach it (every endpoint needs a sign-in).</li>
 * </ul>
 */
@Component
public class TutorDirectoryAccess {

	/**
	 * The directory of the tutor's country is FREE ({@code tutor_listing.mode}: the country's value, else the platform's, else the
	 * definition's default): then {@link #VISIBLE} does not ask for a run. The same precedence as the settings service, read in SQL so
	 * that the one definition stays one definition. Alias {@code p} for {@code tutor_profiles}.
	 */
	static final String LISTING_FREE = """
			coalesce((select s.value #>> '{}' from settings s where s.key = 'tutor_listing.mode' and s.scope_type = 'COUNTRY' and s.country_code = p.country_code),
			         (select s.value #>> '{}' from settings s where s.key = 'tutor_listing.mode' and s.scope_type = 'PLATFORM'),
			         (select d.default_value #>> '{}' from setting_definitions d where d.key = 'tutor_listing.mode')) = 'FREE'""";

	/**
	 * What a family may see of a tutor: verified, approved for listing and <b>subscribed</b> (M27: a trial, a paid period or the grace
	 * after one, read from the run's {@code grace_ends_at} against the clock, so a job that is late never leaves a lapsed tutor
	 * visible), with an ACTIVE, not deleted, plain account. A suspended tutor is not VERIFIED, a suspended listing is not LISTED, a lapsed
	 * subscription is not live. Paying buys this and nothing else: no order, no rank. Aliases: {@code p} for {@code tutor_profiles},
	 * {@code u} for {@code users}; the caller binds {@code :listingNow} (use {@link #now}).
	 */
	static final String VISIBLE = """
			p.verification_status = 'VERIFIED' and p.listing_status = 'LISTED'
			and u.status = 'ACTIVE' and u.deleted_at is null and u.account_type = 'STANDARD'
			and (""" + LISTING_FREE + """
			     or exists (select 1 from subscriptions ls where ls.subscriber_type = 'TUTOR' and ls.tutor_id = p.user_id
			                and ls.status in ('TRIALING', 'ACTIVE', 'PAST_DUE') and ls.grace_ends_at > :listingNow))""";

	/** What a signed-in caller is to the directory. */
	public record Audience(UUID userId, String countryCode) {
	}

	private final JdbcClient jdbc;

	private final TutorAccess tutors;

	private final CountryResolver countries;

	private final AdultConfirmation adults;

	private final Clock clock;

	TutorDirectoryAccess(JdbcClient jdbc, TutorAccess tutors, CountryResolver countries, AdultConfirmation adults, Clock clock) {
		this.jdbc = jdbc;
		this.tutors = tutors;
		this.countries = countries;
		this.adults = adults;
		this.clock = clock;
	}

	/** The instant {@link #VISIBLE} is evaluated at (the application clock, so tests that move it see the lifecycle). */
	java.sql.Timestamp now() {
		return java.sql.Timestamp.from(this.clock.instant());
	}

	/** The caller's directory country: their home country, else the platform default (never a literal). */
	String countryOf(UUID userId) {
		return this.countries.forUser(this.tutors.homeCountry(userId)).code();
	}

	/** Is the account a student, now or ever, or a managed (school-created) account? */
	boolean studentAccount(UUID userId) {
		return this.jdbc.sql("""
				select coalesce((select u.account_type <> 'STANDARD' from users u where u.id = :id), false)
				    or exists (select 1 from student_profiles s where s.user_id = :id)""")
			.param("id", userId)
			.query(Boolean.class)
			.single();
	}

	/** The student rule alone: 404 for a student's account, nothing otherwise. */
	void refuseStudents(UUID userId) {
		if (studentAccount(userId)) {
			throw ApiException.notFound("tutor.directory_not_found");
		}
	}

	/**
	 * The audience of the search and the profile reads: not a student (404), the directory on in their country (403), a verified
	 * adult (403).
	 */
	public Audience requireBrowser(CurrentUser user) {
		refuseStudents(user.userId());
		String country = countryOf(user.userId());
		this.tutors.requireEnabled(country);
		if (!verifiedAdult(user.userId())) {
			throw ApiException.forbidden("tutor.directory_not_available");
		}
		return new Audience(user.userId(), country);
	}

	/**
	 * The audience of rows a person owns (the saved tutors): not a student (404), and, when {@code directoryMustBeOn}, the directory on in their
	 * country (403); <b>no verified-adult check</b>, so a person who lost verification can still see and remove what they saved. What the
	 * list shows is still only what a visitor may see ({@link #VISIBLE}).
	 */
	Audience requireOwner(CurrentUser user, boolean directoryMustBeOn) {
		refuseStudents(user.userId());
		String country = countryOf(user.userId());
		if (directoryMustBeOn) {
			this.tutors.requireEnabled(country);
		}
		return new Audience(user.userId(), country);
	}

	/**
	 * The audience of the reference lists (areas, curriculum): the tutor's own country for a tutor, else the visitor's, and a
	 * tutor or a verified adult. A student is 404.
	 */
	Audience requireReference(CurrentUser user) {
		refuseStudents(user.userId());
		boolean tutor = this.tutors.hasProfile(user.userId());
		String country = tutor ? this.tutors.require(user.userId(), false).countryCode() : countryOf(user.userId());
		this.tutors.requireEnabled(country);
		if (!tutor && !verifiedAdult(user.userId())) {
			throw ApiException.forbidden("tutor.directory_not_available");
		}
		return new Audience(user.userId(), country);
	}

	/** Whether the account may browse right now; never throws (for the photo rule and the capabilities). */
	public boolean mayBrowse(UUID userId) {
		return !studentAccount(userId) && this.tutors.enabled(countryOf(userId)) && verifiedAdult(userId);
	}

	/**
	 * A verified adult in the sense of R14 (M27): {@code users.adult_confirmed_at} is set ((a) a verified phone and a date of birth
	 * showing 18 or over, or (b) an ACTIVE, not custody-restricted guardian link verified by a school, never a known minor; derived
	 * by the database and cleared at once when it stops holding) and the live floor holds (an ACTIVE, plain, not deleted account
	 * that is not and never was a student). See {@link AdultConfirmation}.
	 */
	boolean verifiedAdult(UUID userId) {
		return this.adults.isVerifiedAdult(userId);
	}

}
