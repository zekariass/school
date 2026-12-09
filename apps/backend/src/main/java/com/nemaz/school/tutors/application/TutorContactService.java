package com.nemaz.school.tutors.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.consent.PlatformNotices;
import com.nemaz.school.consent.PlatformNotices.Notice;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorListingStatus;
import com.nemaz.school.tutors.TutorListingChanged.Reason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link TutorContacts}: the tutors module's answers to the tutor inquiry (M27a, Messaging_Rules R14). Every answer is read live and
 * denies by default. The listing is live only through {@link TutorListingStatus} (verified, listed, subscribed: the directory's own
 * definition), and only for an adult of the tutor's own country while the directory is on there.
 */
@Service
@Transactional
class TutorContactService implements TutorContacts {

	private final JdbcClient jdbc;

	private final TutorAccess tutors;

	private final TutorDirectoryAccess directory;

	private final TutorListingStatus listings;

	private final AdultConfirmation adults;

	private final PlatformNotices notices;

	private final ListingEvents listingEvents;

	private final AuditLog audit;

	private final Clock clock;

	TutorContactService(JdbcClient jdbc, TutorAccess tutors, TutorDirectoryAccess directory, TutorListingStatus listings,
			AdultConfirmation adults, PlatformNotices notices, ListingEvents listingEvents, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.tutors = tutors;
		this.directory = directory;
		this.listings = listings;
		this.adults = adults;
		this.notices = notices;
		this.listingEvents = listingEvents;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<String> inquirerCountry(UUID userId) {
		if (userId == null || this.adults.isChildAccount(userId)) {
			return Optional.empty();
		}
		String country = this.directory.countryOf(userId);
		if (!this.tutors.enabled(country) || !this.adults.isVerifiedAdult(userId)) {
			return Optional.empty();
		}
		return Optional.of(country);
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isChildAccount(UUID userId) {
		return this.adults.isChildAccount(userId);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<Contactable> contactable(UUID tutorId, String inquirerCountry) {
		if (tutorId == null || inquirerCountry == null || !this.listings.isContactable(tutorId)) {
			return Optional.empty();
		}
		record Facts(String country, boolean accepting) {
		}
		Facts facts = this.jdbc.sql("select country_code, accepting_learners from tutor_profiles where user_id = :t")
			.param("t", tutorId)
			.query((rs, i) -> new Facts(rs.getString("country_code").trim(), rs.getBoolean("accepting_learners")))
			.optional()
			.orElse(null);
		if (facts == null || !facts.accepting() || !facts.country().equals(inquirerCountry) || !this.tutors.enabled(facts.country())
				|| !this.notices.acceptedInForce(tutorId, Notice.TUTOR_TERMS, facts.country())) {
			return Optional.empty();
		}
		List<String> subjects = this.jdbc.sql("select subject_name from tutor_subjects where tutor_id = :t order by lower(subject_name)")
			.param("t", tutorId)
			.query(String.class)
			.list();
		return Optional.of(new Contactable(tutorId, facts.country(), subjects));
	}

	@Override
	@Transactional(readOnly = true)
	public boolean inGoodStanding(UUID tutorId) {
		if (tutorId == null) {
			return false;
		}
		return this.jdbc.sql("""
				select exists (select 1 from tutor_profiles p join users u on u.id = p.user_id
				               where p.user_id = :t and p.verification_status = 'VERIFIED' and p.listing_status <> 'SUSPENDED'
				                 and p.moderation_suspended_at is null
				                 and u.status = 'ACTIVE' and u.deleted_at is null and u.account_type = 'STANDARD')""")
			.param("t", tutorId)
			.query(Boolean.class)
			.single();
	}

	@Override
	@Transactional(readOnly = true)
	public boolean listingLive(UUID tutorId) {
		return tutorId != null && this.listings.isContactable(tutorId);
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isTutor(UUID userId) {
		return userId != null && this.tutors.hasProfile(userId);
	}

	@Override
	@Transactional(readOnly = true)
	public String displayName(UUID tutorId) {
		return this.jdbc.sql("select display_name from users where id = :t and exists (select 1 from tutor_profiles where user_id = :t)")
			.param("t", tutorId)
			.query(String.class)
			.optional()
			.orElse(null);
	}

	@Override
	public void suspendForCase(UUID tutorId, UUID caseId) {
		if (!this.tutors.hasProfile(tutorId)) {
			return;
		}
		Timestamp now = Timestamp.from(this.clock.instant());
		int changed = this.jdbc.sql("""
				update tutor_profiles
				   set listing_status_before_moderation = case when listing_status = 'SUSPENDED' then listing_status_before_moderation
				                                               else listing_status end,
				       listing_status = 'SUSPENDED', moderation_case_id = :c, moderation_suspended_at = :now, updated_at = :now,
				       version = version + 1
				 where user_id = :t and moderation_suspended_at is null""")
			.param("c", caseId)
			.param("now", now)
			.param("t", tutorId)
			.update();
		if (changed > 0) {
			this.audit.record(AuditEntry.of("tutor.listing.suspend", AuditOutcome.SUCCESS)
				.target("tutor", tutorId)
				.metadata("caseId", (caseId != null) ? caseId.toString() : null));
		}
		this.listingEvents.changed(tutorId, Reason.SUSPENDED);
	}

	@Override
	public void liftCaseSuspension(UUID tutorId, UUID caseId) {
		int changed = this.jdbc.sql("""
				update tutor_profiles
				   set listing_status = case
				         when coalesce(listing_status_before_moderation, 'DRAFT') = 'LISTED'
				              and listing_approved_rev is distinct from listing_content_rev then 'PENDING_REVIEW'
				         else coalesce(listing_status_before_moderation, 'DRAFT') end,
				       listing_submitted_at = case
				         when coalesce(listing_status_before_moderation, 'DRAFT') = 'LISTED'
				              and listing_approved_rev is distinct from listing_content_rev then :now
				         else listing_submitted_at end,
				       listing_status_before_moderation = null, moderation_case_id = null, moderation_suspended_at = null,
				       updated_at = :now, version = version + 1
				 where user_id = :t and moderation_case_id = :c and moderation_suspended_at is not null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("t", tutorId)
			.param("c", caseId)
			.update();
		if (changed > 0) {
			this.audit.record(AuditEntry.of("tutor.listing.reinstate", AuditOutcome.SUCCESS)
				.target("tutor", tutorId)
				.metadata("caseId", caseId.toString()));
			this.listingEvents.changed(tutorId, Reason.REINSTATED);
		}
	}

}
