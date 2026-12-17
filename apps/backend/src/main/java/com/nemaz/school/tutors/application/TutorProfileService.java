package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import com.nemaz.school.tutors.application.TutorModels.Capabilities;
import com.nemaz.school.tutors.application.TutorModels.CreateProfileRequest;
import com.nemaz.school.tutors.application.TutorModels.LanguageEntry;
import com.nemaz.school.tutors.application.TutorModels.LanguageView;
import com.nemaz.school.tutors.application.TutorModels.LanguagesRequest;
import com.nemaz.school.tutors.application.TutorModels.ListingStatus;
import com.nemaz.school.tutors.application.TutorModels.ProfileView;
import com.nemaz.school.tutors.application.TutorModels.Proficiency;
import com.nemaz.school.tutors.application.TutorModels.QualificationRequest;
import com.nemaz.school.tutors.application.TutorModels.QualificationStatus;
import com.nemaz.school.tutors.application.TutorModels.QualificationType;
import com.nemaz.school.tutors.application.TutorModels.QualificationUpdateRequest;
import com.nemaz.school.tutors.application.TutorModels.QualificationView;
import com.nemaz.school.tutors.application.TutorModels.SubjectView;
import com.nemaz.school.tutors.application.TutorModels.SubjectsRequest;
import com.nemaz.school.tutors.application.TutorModels.UpdateProfileRequest;
import com.nemaz.school.tutors.application.TutorModels.VerificationStatus;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A tutor's own profile (M25): the identity of the listing, subjects, languages, qualifications and the submission of the
 * listing text and photo for review. Everything is the caller's own profile (the id is never taken from the request), and every
 * change is one transaction under the profile's row lock.
 *
 * <p>
 * Text is plain text ({@link PlainText}); nothing the tutor wrote goes into an audit row (only the names of the fields that
 * changed and ids). A change of headline, bio or photo raises the listing's content revision: a LISTED listing goes back to
 * PENDING_REVIEW, and a reviewer's decision must name the revision it read ({@code tutor.listing_changed} otherwise). A change of a
 * qualification sends a VERIFIED tutor back to review ({@link TutorVerificationService#returnToReviewIfVerified}).
 */
@Service
@Transactional
public class TutorProfileService {

	private static final int PROFILES_PER_DAY = 3;

	private static final int SUBJECTS_MAX = 20;

	private static final int QUALIFICATIONS_MAX = 20;

	private final JdbcClient jdbc;

	private final TutorAccess access;

	private final TutorVerificationService verification;

	private final MediaService media;

	private final RateLimiter limiter;

	private final CountryResolver countries;

	private final AuditLog audit;

	private final Clock clock;

	private final TutorDirectoryData directory;

	private final ListingRevision revisions;

	private final TutorTermsService terms;

	private final TutorServices services;

	TutorProfileService(JdbcClient jdbc, TutorAccess access, TutorVerificationService verification, MediaService media, RateLimiter limiter,
			CountryResolver countries, AuditLog audit, Clock clock, TutorDirectoryData directory, ListingRevision revisions,
			TutorTermsService terms, TutorServices services) {
		this.services = services;
		this.directory = directory;
		this.revisions = revisions;
		this.terms = terms;
		this.jdbc = jdbc;
		this.access = access;
		this.verification = verification;
		this.media = media;
		this.limiter = limiter;
		this.countries = countries;
		this.audit = audit;
		this.clock = clock;
	}

	// --- capabilities and reading ------------------------------------------------------------------

	/** What clients may offer: always answers, so that a client learns "off" without an error. */
	@Transactional(readOnly = true)
	public Capabilities capabilities(CurrentUser user) {
		boolean hasProfile = this.access.hasProfile(user.userId());
		String country = hasProfile ? this.access.require(user.userId(), false).countryCode()
				: this.countries.forUser(this.access.homeCountry(user.userId())).code();
		boolean enabled = this.access.enabled(country);
		return new Capabilities(enabled, country, enabled && hasProfile, enabled && !hasProfile && this.access.eligible(user.userId()));
	}

	@Transactional(readOnly = true)
	public ProfileView get(CurrentUser user) {
		return view(this.access.requireOwn(user.userId()), false);
	}

	// --- profile -----------------------------------------------------------------------------------

	public ProfileView create(CurrentUser user, CreateProfileRequest r) {
		String country = r.countryCode().toUpperCase(Locale.ROOT);
		requireKnownCountry(country);
		this.access.requireEnabled(country);
		this.access.requireEligible(user.userId());
		if (!Boolean.TRUE.equals(r.adultConfirmed())) {
			throw ApiException.badRequest("tutor.adult_confirmation_required");
		}
		requireCountry(country);
		if (this.access.hasProfile(user.userId())) {
			throw ApiException.conflict("tutor.profile_exists");
		}
		this.limiter.consume("tutor-profile-create", user.userId().toString(), PROFILES_PER_DAY, Duration.ofDays(1), TutorVerificationService.RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		Instant now = this.clock.instant();
		try {
			this.jdbc.sql("""
					insert into tutor_profiles (user_id, country_code, headline, bio, years_experience, adult_confirmed_at, listing_content_rev)
					values (:id, :country, :headline, :bio, :years, :now, 1)""")
				.param("id", user.userId())
				.param("country", country)
				.param("headline", text(r.headline(), 120))
				.param("bio", text(r.bio(), 2000))
				.param("years", r.yearsExperience())
				.param("now", java.sql.Timestamp.from(now))
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw ApiException.conflict("tutor.profile_exists");
		}
		this.audit.record(AuditEntry.of("tutor.profile.create", AuditOutcome.SUCCESS).target("tutor", user.userId()).metadata("country", country));
		return view(this.access.requireOwn(user.userId()), false);
	}

	public ProfileView update(CurrentUser user, UpdateProfileRequest r) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		Instant now = this.clock.instant();
		List<String> changed = new ArrayList<>();
		boolean listingText = false;
		String country = p.countryCode();
		if (r.countryCode() != null && !r.countryCode().toUpperCase(Locale.ROOT).equals(p.countryCode())) {
			String next = r.countryCode().toUpperCase(Locale.ROOT);
			boolean everSubmitted = this.jdbc.sql("select exists (select 1 from tutor_verification_requests where tutor_id = :t and status <> 'DRAFT')")
				.param("t", p.userId())
				.query(Boolean.class)
				.single();
			if (everSubmitted) {
				throw ApiException.conflict("tutor.country_locked");
			}
			requireKnownCountry(next);
			this.access.requireEnabled(next);
			requireCountry(next);
			// the draft was collected for the old country's requirements
			List<UUID> orphans = this.jdbc.sql("""
					delete from tutor_verification_documents where request_id in (select id from tutor_verification_requests where tutor_id = :t and status = 'DRAFT')
					returning media_id""").param("t", p.userId()).query(UUID.class).list();
			this.jdbc.sql("delete from tutor_verification_requests where tutor_id = :t and status = 'DRAFT'").param("t", p.userId()).update();
			orphans.forEach(this.verification::discardIfUnreferenced);
			country = next;
			changed.add("country");
		}
		String headline = (r.headline() != null) ? text(r.headline(), 120) : p.headline();
		String bio = (r.bio() != null) ? text(r.bio(), 2000) : p.bio();
		Integer years = (r.yearsExperience() != null) ? r.yearsExperience() : p.yearsExperience();
		UUID photo = p.photoMediaId();
		if (!java.util.Objects.equals(headline, p.headline())) {
			changed.add("headline");
			listingText = true;
		}
		if (!java.util.Objects.equals(bio, p.bio())) {
			changed.add("bio");
			listingText = true;
		}
		if (!java.util.Objects.equals(years, p.yearsExperience())) {
			changed.add("yearsExperience");
		}
		if (r.photoMediaId() != null && !r.photoMediaId().equals(photo)) {
			this.media.requireAttachable(r.photoMediaId(), MediaPurpose.AVATAR, MediaContext.user(p.userId()), user);
			photo = r.photoMediaId();
			changed.add("photo");
			listingText = true;
		}
		else if (Boolean.TRUE.equals(r.clearPhoto()) && photo != null) {
			photo = null;
			changed.add("photo");
			listingText = true;
		}
		if (changed.isEmpty()) {
			return view(p, false);
		}
		ListingStatus listing = (listingText && p.listing() == ListingStatus.LISTED) ? ListingStatus.PENDING_REVIEW : p.listing();
		this.jdbc.sql("""
				update tutor_profiles set country_code = :country, headline = :headline, bio = :bio, years_experience = :years, photo_media_id = :photo,
				       listing_content_rev = listing_content_rev + :bump, listing_status = :listing, last_active_at = :now,
				       listing_submitted_at = case when :listing = 'PENDING_REVIEW' and listing_status <> 'PENDING_REVIEW' then :now else listing_submitted_at end,
				       updated_at = :now, version = version + 1
				 where user_id = :id""")
			.param("country", country)
			.param("headline", headline)
			.param("bio", bio)
			.param("years", years)
			.param("photo", photo)
			.param("bump", listingText ? 1 : 0)
			.param("listing", listing.name())
			.param("now", java.sql.Timestamp.from(now))
			.param("id", p.userId())
			.update();
		this.audit.record(AuditEntry.of("tutor.profile.update", AuditOutcome.SUCCESS).target("tutor", p.userId()).metadata("fields", changed));
		return view(this.access.require(p.userId(), false), false);
	}

	// --- subjects and languages --------------------------------------------------------------------

	public ProfileView replaceSubjects(CurrentUser user, SubjectsRequest r) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		Map<String, String> names = new LinkedHashMap<>();
		for (String raw : r.subjects()) {
			String name = PlainText.clean(raw);
			if (name.isEmpty() || PlainText.length(name) > 80) {
				throw ApiException.badRequest("tutor.subject_invalid");
			}
			names.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
		}
		if (names.size() > SUBJECTS_MAX) {
			throw ApiException.badRequest("tutor.subject_invalid");
		}
		// rows with the same name (ignoring case) stay, with their curriculum link; only a change of the words reaches the reviewers
		Map<String, DirectoryRow> existing = new LinkedHashMap<>();
		for (TutorDirectoryData.SubjectRow row : this.directory.subjectRows(p.userId())) {
			existing.put(row.name().toLowerCase(Locale.ROOT), new DirectoryRow(row.id(), row.name()));
		}
		boolean wordsChanged = false;
		for (Map.Entry<String, String> e : names.entrySet()) {
			DirectoryRow row = existing.remove(e.getKey());
			if (row == null) {
				this.jdbc.sql("insert into tutor_subjects (id, tutor_id, subject_name) values (:id, :t, :n)")
					.param("id", Ids.newId())
					.param("t", p.userId())
					.param("n", e.getValue())
					.update();
				wordsChanged = true;
			}
			else if (!row.name().equals(e.getValue())) {
				this.jdbc.sql("update tutor_subjects set subject_name = :n where id = :id").param("n", e.getValue()).param("id", row.id()).update();
				wordsChanged = true;
			}
		}
		for (DirectoryRow gone : existing.values()) {
			this.jdbc.sql("delete from tutor_subjects where id = :id").param("id", gone.id()).update();
			wordsChanged = true;
		}
		if (wordsChanged) {
			this.revisions.textChanged(p.userId(), this.clock.instant());
		}
		// a service that lost every subject is paused (the subject rows it pointed at are gone)
		this.services.reconcile(p.userId());
		this.audit.record(AuditEntry.of("tutor.subjects.update", AuditOutcome.SUCCESS).target("tutor", p.userId()).metadata("count", names.size()));
		return view(this.access.require(p.userId(), false), false);
	}

	public ProfileView replaceLanguages(CurrentUser user, LanguagesRequest r) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		Map<String, Proficiency> entries = new LinkedHashMap<>();
		for (LanguageEntry e : r.languages()) {
			String code = e.languageCode().trim();
			if (entries.put(code, e.proficiency()) != null) {
				throw ApiException.badRequest("tutor.language_invalid");
			}
		}
		if (!entries.isEmpty()) {
			long known = this.jdbc.sql("select count(*) from languages where is_enabled and code in (:codes)").param("codes", entries.keySet()).query(Long.class).single();
			if (known != entries.size()) {
				throw ApiException.badRequest("tutor.language_invalid");
			}
		}
		this.jdbc.sql("delete from tutor_languages where tutor_id = :t").param("t", p.userId()).update();
		entries.forEach((code, proficiency) -> this.jdbc.sql("insert into tutor_languages (tutor_id, language_code, proficiency) values (:t, :c, :p)")
			.param("t", p.userId())
			.param("c", code)
			.param("p", proficiency.name())
			.update());
		this.audit.record(AuditEntry.of("tutor.languages.update", AuditOutcome.SUCCESS).target("tutor", p.userId()).metadata("count", entries.size()));
		return view(p, false);
	}

	// --- qualifications ----------------------------------------------------------------------------

	public ProfileView addQualification(CurrentUser user, QualificationRequest r) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		long count = this.jdbc.sql("select count(*) from tutor_qualifications where tutor_id = :t").param("t", p.userId()).query(Long.class).single();
		if (count >= QUALIFICATIONS_MAX) {
			throw ApiException.conflict("tutor.qualification_limit");
		}
		attachDocument(user, p, r.documentMediaId(), null);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into tutor_qualifications (id, tutor_id, qualification_type, title, institution, year_awarded, document_media_id)
				values (:id, :t, :type, :title, :institution, :year, :doc)""")
			.param("id", id)
			.param("t", p.userId())
			.param("type", r.type().name())
			.param("title", required(r.title(), 160))
			.param("institution", text(r.institution(), 160))
			.param("year", r.yearAwarded())
			.param("doc", r.documentMediaId())
			.update();
		boolean returned = changed(user, p, id, "create");
		return view(this.access.require(p.userId(), false), returned);
	}

	public ProfileView updateQualification(CurrentUser user, UUID qualificationId, QualificationUpdateRequest r) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		QualificationRow q = qualification(p.userId(), qualificationId);
		QualificationType type = (r.type() != null) ? r.type() : q.type();
		String title = (r.title() != null) ? required(r.title(), 160) : q.title();
		String institution = (r.institution() != null) ? text(r.institution(), 160) : q.institution();
		Integer year = (r.yearAwarded() != null) ? r.yearAwarded() : q.year();
		UUID document = q.documentMediaId();
		if (r.documentMediaId() != null && !r.documentMediaId().equals(document)) {
			attachDocument(user, p, r.documentMediaId(), qualificationId);
			document = r.documentMediaId();
		}
		else if (Boolean.TRUE.equals(r.clearDocument())) {
			document = null;
		}
		this.jdbc.sql("""
				update tutor_qualifications set qualification_type = :type, title = :title, institution = :institution, year_awarded = :year,
				       document_media_id = :doc, verification_status = 'PENDING', reason_code = null, verified_by = null, verified_at = null,
				       updated_at = :now where id = :id""")
			.param("type", type.name())
			.param("title", title)
			.param("institution", institution)
			.param("year", year)
			.param("doc", document)
			.param("now", java.sql.Timestamp.from(this.clock.instant()))
			.param("id", qualificationId)
			.update();
		if (q.documentMediaId() != null && !q.documentMediaId().equals(document)) {
			this.verification.discardIfUnreferenced(q.documentMediaId());
		}
		boolean returned = changed(user, p, qualificationId, "update");
		return view(this.access.require(p.userId(), false), returned);
	}

	public void deleteQualification(CurrentUser user, UUID qualificationId) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		QualificationRow q = qualification(p.userId(), qualificationId);
		this.jdbc.sql("delete from tutor_qualifications where id = :id").param("id", qualificationId).update();
		this.verification.discardIfUnreferenced(q.documentMediaId());
		changed(user, p, qualificationId, "delete");
	}

	private boolean changed(CurrentUser user, Profile p, UUID qualificationId, String verb) {
		this.audit.record(AuditEntry.of("tutor.qualification." + verb, AuditOutcome.SUCCESS).target("tutor_qualification", qualificationId));
		return this.verification.returnToReviewIfVerified(p);
	}

	/** The document of a qualification: an upload of this tutor, READY, and not the document of anything else. */
	private void attachDocument(CurrentUser user, Profile p, UUID mediaId, UUID qualificationId) {
		if (mediaId == null) {
			return;
		}
		this.media.requireAttachable(mediaId, MediaPurpose.VERIFICATION_DOC, MediaContext.user(p.userId()), user);
		boolean elsewhere = this.jdbc.sql("""
				select exists (select 1 from tutor_verification_documents d join tutor_verification_requests r on r.id = d.request_id
				                where r.tutor_id = :t and d.media_id = :m)
				    or exists (select 1 from tutor_qualifications q where q.tutor_id = :t and q.document_media_id = :m
				                and (cast(:own as uuid) is null or q.id <> :own))""")
			.param("t", p.userId())
			.param("m", mediaId)
			.param("own", qualificationId)
			.query(Boolean.class)
			.single();
		if (elsewhere) {
			throw ApiException.conflict("tutor.document_in_use");
		}
	}

	private record DirectoryRow(UUID id, String name) {
	}

	private record QualificationRow(UUID id, QualificationType type, String title, String institution, Integer year, UUID documentMediaId) {
	}

	private QualificationRow qualification(UUID tutorId, UUID id) {
		return this.jdbc.sql("""
				select id, qualification_type, title, institution, year_awarded, document_media_id from tutor_qualifications
				 where id = :id and tutor_id = :t""")
			.param("id", id)
			.param("t", tutorId)
			.query((rs, row) -> new QualificationRow(Rows.uuid(rs, "id"), QualificationType.valueOf(rs.getString("qualification_type")), rs.getString("title"),
					rs.getString("institution"), Rows.integer(rs, "year_awarded"), Rows.uuid(rs, "document_media_id")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.qualification_not_found"));
	}

	// --- the listing -------------------------------------------------------------------------------

	/** Sends the listing text and photo to the reviewers (verified tutors only; the first listing needs a review). */
	public ProfileView submitListing(CurrentUser user) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		if (p.verification() != VerificationStatus.VERIFIED) {
			throw ApiException.conflict("tutor.not_verified");
		}
		if (p.listing() == ListingStatus.PENDING_REVIEW) {
			throw ApiException.conflict("tutor.listing_already_submitted");
		}
		if (p.listing() != ListingStatus.DRAFT) {
			throw ApiException.conflict("tutor.listing_not_draft");
		}
		if (p.headline() == null || p.headline().isBlank() || p.bio() == null || p.bio().isBlank()) {
			throw ApiException.conflict("tutor.listing_incomplete");
		}
		// M27a: the tutor terms in force are accepted before anything is listed
		this.terms.requireAccepted(user);
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update tutor_profiles set listing_status = 'PENDING_REVIEW', listing_submitted_at = :now, listing_reason_code = null,
				       updated_at = :now, version = version + 1 where user_id = :id""")
			.param("now", java.sql.Timestamp.from(now))
			.param("id", p.userId())
			.update();
		this.audit.record(AuditEntry.of("tutor.listing.submit", AuditOutcome.SUCCESS).target("tutor", p.userId()).metadata("contentRev", p.contentRev()));
		return view(this.access.require(p.userId(), false), false);
	}

	// --- views -------------------------------------------------------------------------------------

	/** The caller's own view of a profile (also used by the directory settings of {@link TutorListingService}). */
	ProfileView viewOf(Profile p) {
		return view(p, false);
	}

	private ProfileView view(Profile p, boolean returnedToReview) {
		List<SubjectView> subjects = this.directory.subjectRows(p.userId())
			.stream()
			.map((r) -> new SubjectView(r.id(), r.name(), r.curriculumSubjectId(), r.levelFromId(), r.levelToId()))
			.toList();
		List<LanguageView> languages = this.jdbc.sql("select language_code, proficiency from tutor_languages where tutor_id = :t order by language_code")
			.param("t", p.userId())
			.query((rs, row) -> new LanguageView(rs.getString("language_code"), Proficiency.valueOf(rs.getString("proficiency"))))
			.list();
		List<QualificationView> qualifications = this.jdbc.sql("""
				select id, qualification_type, title, institution, year_awarded, document_media_id, verification_status, reason_code
				  from tutor_qualifications where tutor_id = :t order by created_at, id""")
			.param("t", p.userId())
			.query((rs, row) -> new QualificationView(Rows.uuid(rs, "id"), QualificationType.valueOf(rs.getString("qualification_type")), rs.getString("title"),
					rs.getString("institution"), Rows.integer(rs, "year_awarded"), Rows.uuid(rs, "document_media_id"),
					QualificationStatus.valueOf(rs.getString("verification_status")), rs.getString("reason_code")))
			.list();
		return new ProfileView(p.userId(), p.countryCode(), p.headline(), p.bio(), p.yearsExperience(), p.photoMediaId(), p.verification(), p.verifiedAt(),
				p.listing(), p.listingReasonCode(), p.listedAt(), p.contentRev(), subjects, languages, qualifications, returnedToReview,
				this.directory.settings(p.userId()), this.directory.locations(p.userId()), this.directory.availability(p.userId(), false));
	}

	// --- helpers -----------------------------------------------------------------------------------

	/** A country code that names no country at all is 400 (before anything is resolved for it). */
	private void requireKnownCountry(String country) {
		boolean known = this.jdbc.sql("select exists (select 1 from countries where code = :c)").param("c", country).query(Boolean.class).single();
		if (!known) {
			throw ApiException.badRequest("tutor.country_not_available");
		}
	}

	/** The country must be ENABLED and have verification requirements, else a tutor could never be verified there. */
	private void requireCountry(String country) {
		boolean usable = this.jdbc.sql("""
				select exists (select 1 from countries c where c.code = :c and c.status = 'ENABLED')
				   and exists (select 1 from verification_requirements r where r.country_code = :c and r.active)""")
			.param("c", country)
			.query(Boolean.class)
			.single();
		if (!usable) {
			throw ApiException.badRequest("tutor.country_not_available");
		}
	}

	private static String text(String raw, int max) {
		if (raw == null) {
			return null;
		}
		String text = PlainText.clean(raw);
		if (PlainText.length(text) > max) {
			throw ApiException.badRequest("tutor.text_too_long");
		}
		return text.isEmpty() ? null : text;
	}

	private static String required(String raw, int max) {
		String text = text(raw, max);
		if (text == null) {
			throw ApiException.badRequest("tutor.text_required");
		}
		return text;
	}

}
