package com.nemaz.school.tutors.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import com.nemaz.school.tutors.application.TutorModels.DocumentStatus;
import com.nemaz.school.tutors.application.TutorModels.DocumentView;
import com.nemaz.school.tutors.application.TutorModels.RequestOrigin;
import com.nemaz.school.tutors.application.TutorModels.RequestStatus;
import com.nemaz.school.tutors.application.TutorModels.RequirementView;
import com.nemaz.school.tutors.application.TutorModels.VerificationStatus;
import com.nemaz.school.tutors.application.TutorModels.VerificationView;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tutor's side of verification (M25): the documents the country asks for, the submission, and the way a verified tutor goes
 * back to review.
 *
 * <p>
 * A request is {@code DRAFT} while the tutor collects documents, {@code PENDING_REVIEW} once submitted (locked: the tutor waits),
 * {@code NEEDS_INFO} when a reviewer asked for something (the tutor replaces what was rejected and submits again) and finally
 * {@code VERIFIED} or {@code REJECTED}. A tutor has one open request at a time (partial unique index). The profile's own
 * verification status follows: UNVERIFIED until the first submission, PENDING_REVIEW while a submitted request is open, then
 * VERIFIED or REJECTED (SUSPENDED is the platform's act, never the tutor's).
 *
 * <p>
 * <b>A change of identity or qualification returns the tutor to review</b> (plan M25 step 2): when a VERIFIED tutor adds, changes
 * or removes a qualification or replaces a document, a new request with origin CHANGE is opened at once in PENDING_REVIEW, carrying
 * the earlier accepted documents, and the profile leaves VERIFIED (a tutor who is not VERIFIED is not found, whatever the listing
 * says). The reviewer decides it like any other.
 *
 * <p>
 * Documents are identity documents: media of purpose VERIFICATION_DOC attached through {@link MediaService#requireAttachable}
 * (READY only: a file still being scanned or quarantined never attaches), readable only through {@link TutorMediaPolicy}. Nothing
 * of them, and no reason or note, goes into an audit row, an event, a log or a notification.
 */
@Service
@Transactional
public class TutorVerificationService {

	static final String RATE_CODE = "tutor.rate_limited";

	private static final String OPEN = "('DRAFT', 'PENDING_REVIEW', 'NEEDS_INFO')";

	private static final int SUBMITS_PER_DAY = 5;

	private static final int ATTACHES_PER_DAY = 60;

	private final JdbcClient jdbc;

	private final TutorAccess access;

	private final MediaService media;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	private final ListingEvents listingEvents;

	private final TutorBanMarkers bans;

	private final DocumentDates dates;

	TutorVerificationService(JdbcClient jdbc, TutorAccess access, MediaService media, RateLimiter limiter, AuditLog audit, Clock clock,
			ListingEvents listingEvents, TutorBanMarkers bans, DocumentDates dates) {
		this.dates = dates;
		this.listingEvents = listingEvents;
		this.bans = bans;
		this.jdbc = jdbc;
		this.access = access;
		this.media = media;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	/** The open request of a tutor, or the latest decided one when none is open. */
	record Request(UUID id, RequestStatus status, RequestOrigin origin, Instant submittedAt, Instant reviewedAt, String reasonCode, String countryCode) {
	}

	private static Request request(ResultSet rs, int row) throws SQLException {
		return new Request(Rows.uuid(rs, "id"), RequestStatus.valueOf(rs.getString("status")), RequestOrigin.valueOf(rs.getString("origin")),
				Rows.instant(rs, "submitted_at"), Rows.instant(rs, "reviewed_at"), rs.getString("reason_code"), rs.getString("country_code").trim());
	}

	private static final String REQUEST_COLUMNS = "id, status, origin, submitted_at, reviewed_at, reason_code, country_code";

	Optional<Request> openRequest(UUID tutorId) {
		return this.jdbc.sql("select " + REQUEST_COLUMNS + " from tutor_verification_requests where tutor_id = :t and status in " + OPEN)
			.param("t", tutorId)
			.query(TutorVerificationService::request)
			.optional();
	}

	private Optional<Request> latestRequest(UUID tutorId) {
		return this.jdbc.sql("select " + REQUEST_COLUMNS + " from tutor_verification_requests where tutor_id = :t order by created_at desc, id desc limit 1")
			.param("t", tutorId)
			.query(TutorVerificationService::request)
			.optional();
	}

	// --- reading -----------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public VerificationView view(CurrentUser user) {
		Profile p = this.access.requireOwn(user.userId());
		return view(user, p);
	}

	private VerificationView view(CurrentUser user, Profile p) {
		Optional<Request> shown = openRequest(p.userId());
		if (shown.isEmpty()) {
			shown = latestRequest(p.userId());
		}
		List<RequirementView> requirements = requirements(p.countryCode(), language(), shown.map(Request::id).orElse(null));
		boolean editable = p.verification() != VerificationStatus.SUSPENDED
				&& !(shown.isPresent() && shown.get().status() == RequestStatus.PENDING_REVIEW);
		boolean submittable = shown.isPresent() && (shown.get().status() == RequestStatus.DRAFT || shown.get().status() == RequestStatus.NEEDS_INFO)
				&& missing(requirements).isEmpty() && requirements.stream().noneMatch((r) -> r.document() != null && r.document().status() == DocumentStatus.REJECTED);
		return new VerificationView(p.verification(), shown.map(Request::id).orElse(null), shown.map(Request::status).orElse(null),
				shown.map(Request::origin).orElse(null), shown.map(Request::submittedAt).orElse(null), shown.map(Request::reviewedAt).orElse(null),
				shown.map(Request::reasonCode).orElse(null), requirements, editable, submittable);
	}

	/** The active requirements of the country with the tutor's document in the given request (a retired requirement is asked of nobody). */
	private List<RequirementView> requirements(String country, String language, UUID requestId) {
		LocalDate today = this.dates.today(country);
		return this.jdbc.sql("""
				select r.code, coalesce(r.name_i18n ->> :lang, r.name_i18n ->> 'en', r.code) as name, r.is_mandatory, r.requires_document,
				       r.validity_months, r.required_for_minors, d.media_id, d.status, d.reason_code, d.issued_on, d.expires_on
				  from verification_requirements r
				  left join tutor_verification_documents d on d.requirement_id = r.id and d.request_id = :request
				 where r.country_code = :country and r.active
				 order by r.sort_order, r.code""")
			.param("lang", language)
			.param("request", requestId)
			.param("country", country)
			.query((rs, row) -> {
				UUID mediaId = Rows.uuid(rs, "media_id");
				LocalDate expiresOn = Rows.date(rs, "expires_on");
				DocumentView document = (mediaId == null) ? null
						: new DocumentView(mediaId, DocumentStatus.valueOf(rs.getString("status")), rs.getString("reason_code"), Rows.date(rs, "issued_on"),
								expiresOn, DocumentDates.expired(today, expiresOn));
				return new RequirementView(rs.getString("code"), rs.getString("name"), rs.getBoolean("is_mandatory"), rs.getBoolean("requires_document"), document,
						Rows.integer(rs, "validity_months"), rs.getBoolean("required_for_minors"));
			})
			.list();
	}

	/** The mandatory requirements that still need a document. */
	private static List<String> missing(List<RequirementView> requirements) {
		List<String> missing = new ArrayList<>();
		for (RequirementView r : requirements) {
			if (r.mandatory() && r.requiresDocument() && r.document() == null) {
				missing.add(r.code());
			}
		}
		return missing;
	}

	/** The language of the request (the app's), like every other text of the server. */
	private static String language() {
		return LocaleContextHolder.getLocale().getLanguage().toLowerCase(Locale.ROOT);
	}

	// --- documents ---------------------------------------------------------------------------------

	/** Puts the tutor's document for one requirement into the open request (a new draft when none is open). */
	public VerificationView attach(CurrentUser user, String requirementCode, UUID mediaId) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		requireNotSuspended(p);
		UUID requirement = requirement(p.countryCode(), requirementCode);
		this.limiter.consume("tutor-document-attach", user.userId().toString(), ATTACHES_PER_DAY, Duration.ofDays(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		// READY only (a file still being checked or quarantined answers 409), uploaded by this tutor for this tutor
		this.media.requireAttachable(mediaId, MediaPurpose.VERIFICATION_DOC, MediaContext.user(p.userId()), user);
		requireFree(p.userId(), mediaId, requirement);
		Instant now = this.clock.instant();
		Request request = openRequest(p.userId()).orElse(null);
		if (request == null) {
			// a verified tutor's change goes straight to review; anybody else collects documents in a draft first
			request = (p.verification() == VerificationStatus.VERIFIED) ? openChangeRequest(p, now) : newDraft(p, now);
		}
		else if (request.status() == RequestStatus.PENDING_REVIEW) {
			throw ApiException.conflict("tutor.request_locked");
		}
		UUID replaced = this.jdbc.sql("select media_id from tutor_verification_documents where request_id = :r and requirement_id = :q")
			.param("r", request.id())
			.param("q", requirement)
			.query(UUID.class)
			.optional()
			.orElse(null);
		this.jdbc.sql("""
				insert into tutor_verification_documents (request_id, requirement_id, media_id) values (:r, :q, :m)
				on conflict (request_id, requirement_id) do update
				  set media_id = excluded.media_id, status = 'PENDING', reason_code = null, issued_on = null, expires_on = null, updated_at = :now""")
			.param("r", request.id())
			.param("q", requirement)
			.param("m", mediaId)
			.param("now", java.sql.Timestamp.from(now))
			.update();
		discardIfUnreferenced(replaced);
		this.audit.record(AuditEntry.of("tutor.verification.document.attach", AuditOutcome.SUCCESS)
			.target("tutor_verification_request", request.id())
			.metadata("requirement", requirementCode));
		return view(user, this.access.requireOwn(p.userId()));
	}

	/** Takes the document of one requirement out of the open request (draft or asked-for-more only). */
	public VerificationView detach(CurrentUser user, String requirementCode) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		requireNotSuspended(p);
		UUID requirement = requirement(p.countryCode(), requirementCode);
		Request request = openRequest(p.userId()).orElseThrow(() -> ApiException.notFound("tutor.document_not_found"));
		if (request.status() == RequestStatus.PENDING_REVIEW) {
			throw ApiException.conflict("tutor.request_locked");
		}
		UUID removed = this.jdbc.sql("delete from tutor_verification_documents where request_id = :r and requirement_id = :q returning media_id")
			.param("r", request.id())
			.param("q", requirement)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.document_not_found"));
		discardIfUnreferenced(removed);
		this.audit.record(AuditEntry.of("tutor.verification.document.detach", AuditOutcome.SUCCESS)
			.target("tutor_verification_request", request.id())
			.metadata("requirement", requirementCode));
		return view(user, this.access.requireOwn(p.userId()));
	}

	/** Sends the open request to the reviewers. */
	public VerificationView submit(CurrentUser user) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		requireNotSuspended(p);
		this.limiter.consume("tutor-verification-submit", user.userId().toString(), SUBMITS_PER_DAY, Duration.ofDays(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Request request = openRequest(p.userId()).orElseThrow(() -> ApiException.conflict("tutor.nothing_to_submit"));
		if (request.status() != RequestStatus.DRAFT && request.status() != RequestStatus.NEEDS_INFO) {
			throw ApiException.conflict("tutor.nothing_to_submit");
		}
		List<RequirementView> requirements = requirements(p.countryCode(), "en", request.id());
		if (!missing(requirements).isEmpty()) {
			throw ApiException.conflict("tutor.documents_missing");
		}
		// M27a: a document of a tutor removed by a confirmed moderation case cannot be verified again
		if (this.bans.documentsBanned(p.userId())) {
			throw ApiException.forbidden("tutor.not_eligible");
		}
		if (requirements.stream().anyMatch((r) -> r.document() != null && r.document().status() == DocumentStatus.REJECTED)) {
			throw ApiException.conflict("tutor.documents_rejected");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update tutor_verification_requests set status = 'PENDING_REVIEW', submitted_at = :now, reason_code = null, reviewer_notes = null,
				       updated_at = :now, version = version + 1 where id = :id""")
			.param("now", java.sql.Timestamp.from(now))
			.param("id", request.id())
			.update();
		setProfileStatus(p.userId(), VerificationStatus.PENDING_REVIEW, now);
		this.audit.record(AuditEntry.of("tutor.verification.submit", AuditOutcome.SUCCESS)
			.target("tutor_verification_request", request.id())
			.metadata("origin", request.origin().name())
			.metadata("resubmission", request.status() == RequestStatus.NEEDS_INFO));
		return view(user, this.access.requireOwn(p.userId()));
	}

	// --- a change of identity or qualification -----------------------------------------------------

	/**
	 * Called, with the profile locked, after a qualification changed: a VERIFIED tutor goes back to review through a CHANGE
	 * request. Returns whether the tutor was sent back.
	 */
	boolean returnToReviewIfVerified(Profile locked) {
		if (locked.verification() != VerificationStatus.VERIFIED || openRequest(locked.userId()).isPresent()) {
			return false;
		}
		openChangeRequest(locked, this.clock.instant());
		return true;
	}

	/**
	 * U-62: called, with the profile locked, when an accepted <b>mandatory</b> document of a VERIFIED tutor has expired. The system opens a
	 * request with origin EXPIRY in NEEDS_INFO (reason code EXPIRED) that carries the documents of the last verified request, every expired
	 * one marked REJECTED with reason EXPIRED, and the profile leaves VERIFIED: the tutor is not found and teaches nobody until they upload a
	 * new document, submit and a reviewer accepts it (the ordinary NEEDS_INFO way). Returns whether the tutor was sent back (not when they
	 * are not VERIFIED any more or already have an open request: that review decides).
	 */
	boolean askForRenewal(Profile locked, LocalDate today) {
		if (locked.verification() != VerificationStatus.VERIFIED || openRequest(locked.userId()).isPresent()) {
			return false;
		}
		Instant now = this.clock.instant();
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into tutor_verification_requests (id, tutor_id, country_code, status, origin, submitted_at, reason_code)
				values (:id, :tutor, :country, 'NEEDS_INFO', 'EXPIRY', :now, 'EXPIRED')""")
			.param("id", id)
			.param("tutor", locked.userId())
			.param("country", locked.countryCode())
			.param("now", java.sql.Timestamp.from(now))
			.update();
		int expired = this.jdbc.sql("""
				insert into tutor_verification_documents (request_id, requirement_id, media_id, status, reason_code, issued_on, expires_on)
				select :id, d.requirement_id, d.media_id,
				       case when d.status = 'ACCEPTED' and q.active and d.expires_on is not null and d.expires_on <= :today then 'REJECTED' else d.status end,
				       case when d.status = 'ACCEPTED' and q.active and d.expires_on is not null and d.expires_on <= :today then 'EXPIRED' else d.reason_code end,
				       d.issued_on, d.expires_on
				  from tutor_verification_documents d join verification_requirements q on q.id = d.requirement_id
				 where d.request_id = (select r.id from tutor_verification_requests r where r.tutor_id = :tutor and r.status = 'VERIFIED'
				                        order by r.reviewed_at desc, r.id desc limit 1)""")
			.param("id", id)
			.param("tutor", locked.userId())
			.param("today", today)
			.update();
		setProfileStatus(locked.userId(), VerificationStatus.PENDING_REVIEW, now);
		this.audit.record(AuditEntry.of("tutor.verification.expired", AuditOutcome.SUCCESS)
			.target("tutor_verification_request", id)
			.metadata("documents", expired));
		return true;
	}

	/** A new request in PENDING_REVIEW with the documents of the last verified one; the profile leaves VERIFIED. */
	private Request openChangeRequest(Profile p, Instant now) {
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into tutor_verification_requests (id, tutor_id, country_code, status, origin, submitted_at)
				values (:id, :tutor, :country, 'PENDING_REVIEW', 'CHANGE', :now)""")
			.param("id", id)
			.param("tutor", p.userId())
			.param("country", p.countryCode())
			.param("now", java.sql.Timestamp.from(now))
			.update();
		this.jdbc.sql("""
				insert into tutor_verification_documents (request_id, requirement_id, media_id, status, reason_code, issued_on, expires_on)
				select :id, d.requirement_id, d.media_id, d.status, d.reason_code, d.issued_on, d.expires_on
				  from tutor_verification_documents d
				 where d.request_id = (select r.id from tutor_verification_requests r where r.tutor_id = :tutor and r.status = 'VERIFIED'
				                        order by r.reviewed_at desc, r.id desc limit 1)""")
			.param("id", id)
			.param("tutor", p.userId())
			.update();
		setProfileStatus(p.userId(), VerificationStatus.PENDING_REVIEW, now);
		this.audit.record(AuditEntry.of("tutor.verification.returned_to_review", AuditOutcome.SUCCESS).target("tutor_verification_request", id));
		return new Request(id, RequestStatus.PENDING_REVIEW, RequestOrigin.CHANGE, now, null, null, p.countryCode());
	}

	private Request newDraft(Profile p, Instant now) {
		UUID id = Ids.newId();
		this.jdbc.sql("insert into tutor_verification_requests (id, tutor_id, country_code) values (:id, :tutor, :country)")
			.param("id", id)
			.param("tutor", p.userId())
			.param("country", p.countryCode())
			.update();
		return new Request(id, RequestStatus.DRAFT, RequestOrigin.NEW, null, null, null, p.countryCode());
	}

	private void setProfileStatus(UUID tutorId, VerificationStatus status, Instant now) {
		this.jdbc.sql("""
				update tutor_profiles set verification_status = :status, verified_at = case when :status = 'VERIFIED' then cast(:now as timestamptz) else null end,
				       updated_at = :now, version = version + 1 where user_id = :id""")
			.param("status", status.name())
			.param("now", java.sql.Timestamp.from(now))
			.param("id", tutorId)
			.update();
		this.listingEvents.changed(tutorId, com.nemaz.school.tutors.TutorListingChanged.Reason.VERIFICATION_CHANGED);
	}

	// --- helpers -----------------------------------------------------------------------------------

	private static void requireNotSuspended(Profile p) {
		if (p.verification() == VerificationStatus.SUSPENDED) {
			throw ApiException.forbidden("tutor.suspended");
		}
	}

	private UUID requirement(String country, String code) {
		record Found(UUID id, boolean requiresDocument) {
		}
		Found found = this.jdbc.sql("select id, requires_document from verification_requirements where country_code = :c and code = :code and active")
			.param("c", country)
			.param("code", code)
			.query((rs, row) -> new Found(Rows.uuid(rs, "id"), rs.getBoolean("requires_document")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.requirement_not_found"));
		if (!found.requiresDocument()) {
			throw ApiException.badRequest("tutor.requirement_without_document");
		}
		return found.id();
	}

	/** A file serves one slot: the same upload cannot be the document of two requirements or of a qualification. */
	private void requireFree(UUID tutorId, UUID mediaId, UUID requirement) {
		boolean elsewhere = this.jdbc.sql("""
				select exists (select 1 from tutor_verification_documents d join tutor_verification_requests r on r.id = d.request_id
				                where r.tutor_id = :t and d.media_id = :m and d.requirement_id <> :q)
				    or exists (select 1 from tutor_qualifications q where q.tutor_id = :t and q.document_media_id = :m)""")
			.param("t", tutorId)
			.param("m", mediaId)
			.param("q", requirement)
			.query(Boolean.class)
			.single();
		if (elsewhere) {
			throw ApiException.conflict("tutor.document_in_use");
		}
	}

	/** Releases an upload that nothing refers to any more (a replaced or removed document). */
	void discardIfUnreferenced(UUID mediaId) {
		if (mediaId == null) {
			return;
		}
		boolean referenced = this.jdbc.sql("""
				select exists (select 1 from tutor_verification_documents where media_id = :m)
				    or exists (select 1 from tutor_qualifications where document_media_id = :m)""")
			.param("m", mediaId)
			.query(Boolean.class)
			.single();
		if (!referenced) {
			this.media.discard(mediaId);
		}
	}

}
