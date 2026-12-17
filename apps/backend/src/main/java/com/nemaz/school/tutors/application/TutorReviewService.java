package com.nemaz.school.tutors.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Masking;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.media.MediaSummary;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tutors.TutorListingChanged.Reason;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import com.nemaz.school.tutors.application.TutorModels.DocumentStatus;
import com.nemaz.school.tutors.application.TutorModels.ItemDecision;
import com.nemaz.school.tutors.application.TutorModels.ItemDecisionRequest;
import com.nemaz.school.tutors.application.TutorModels.ListingDecision;
import com.nemaz.school.tutors.application.TutorModels.ListingDecisionRequest;
import com.nemaz.school.tutors.application.TutorModels.ListingReviewItem;
import com.nemaz.school.tutors.application.TutorModels.ListingStatus;
import com.nemaz.school.tutors.application.TutorModels.QualificationStatus;
import com.nemaz.school.tutors.application.TutorModels.QualificationType;
import com.nemaz.school.tutors.application.TutorModels.QueueItem;
import com.nemaz.school.tutors.application.TutorModels.ReasonCode;
import com.nemaz.school.tutors.application.TutorModels.RequestDecision;
import com.nemaz.school.tutors.application.TutorModels.RequestDecisionRequest;
import com.nemaz.school.tutors.application.TutorModels.RequestOrigin;
import com.nemaz.school.tutors.application.TutorModels.RequestStatus;
import com.nemaz.school.tutors.application.TutorModels.ReviewDetail;
import com.nemaz.school.tutors.application.TutorModels.ReviewDocument;
import com.nemaz.school.tutors.application.TutorModels.ReviewQualification;
import com.nemaz.school.tutors.application.TutorModels.SuspendRequest;
import com.nemaz.school.tutors.application.TutorModels.VerificationStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The platform's side of tutor review (M25): the queue of submitted verification requests, the reviewer's reading of one
 * (identity documents: every read is audited and rate limited), the decision on each document and qualification, the decision on
 * the request, the review of listing text and photo, and suspension. The controller checks {@code platform.tutors.review}; this
 * service decides the rest.
 *
 * <ul>
 * <li>Reviewers see only <b>submitted</b> requests (a draft is the tutor's own, 404 for everybody else), and never their own
 * ({@code tutor.review_own}).</li>
 * <li>A decision is made on a request in PENDING_REVIEW only (409 {@code tutor.request_not_pending}); the row is locked, so two
 * reviewers cannot both decide. VERIFY needs every mandatory document ACCEPTED.</li>
 * <li>What the tutor learns is a status and a <b>reason code</b>; the reviewer's note (at most 500 characters) is internal and is
 * never shown to the tutor, audited, put in an event or in a notification. The notifications say only that something changed.</li>
 * <li>A listing decision names the content revision the reviewer read; a tutor who changed the text meanwhile makes it 409
 * {@code tutor.listing_changed}.</li>
 * </ul>
 */
@Service
@Transactional
public class TutorReviewService {

	private static final int READS_PER_HOUR = 300;

	private static final String VERIFICATION_NOTIFICATION = "TUTOR_VERIFICATION_UPDATED";

	private static final String LISTING_NOTIFICATION = "TUTOR_LISTING_REVIEWED";

	private final JdbcClient jdbc;

	private final TutorAccess access;

	private final MediaService media;

	private final NotificationService notifications;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	private final ListingEvents listingEvents;

	private final DocumentDates dates;

	TutorReviewService(JdbcClient jdbc, TutorAccess access, MediaService media, NotificationService notifications, RateLimiter limiter, AuditLog audit,
			Clock clock, ListingEvents listingEvents, DocumentDates dates) {
		this.dates = dates;
		this.listingEvents = listingEvents;
		this.jdbc = jdbc;
		this.access = access;
		this.media = media;
		this.notifications = notifications;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	// --- the verification queue --------------------------------------------------------------------

	/** Submitted requests of one status, oldest first (a draft is never listed). */
	@Transactional(readOnly = true)
	public CursorPage<QueueItem> queue(RequestStatus status, String cursor, Integer limit) {
		RequestStatus shown = (status != null) ? status : RequestStatus.PENDING_REVIEW;
		if (shown == RequestStatus.DRAFT) {
			throw ApiException.badRequest("tutor.status_invalid");
		}
		int size = Cursors.clampLimit(limit);
		List<String> position = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		var sql = this.jdbc.sql("""
				select r.id, r.tutor_id, u.display_name, r.country_code, r.status, r.origin, r.submitted_at,
				       (select count(*) from tutor_verification_documents d where d.request_id = r.id) as documents
				  from tutor_verification_requests r join users u on u.id = r.tutor_id
				 where r.status = :status""" + ((position != null) ? " and (r.submitted_at, r.id) > (cast(:at as timestamptz), cast(:id as uuid))" : "")
				+ " order by r.submitted_at, r.id limit :limit")
			.param("status", shown.name())
			.param("limit", size + 1);
		if (position != null) {
			sql = sql.param("at", Timestamp.from(parseInstant(position.get(0)))).param("id", parseId(position.get(1)));
		}
		List<QueueItem> rows = sql.query((rs, row) -> new QueueItem(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), rs.getString("display_name"),
				rs.getString("country_code").trim(), RequestStatus.valueOf(rs.getString("status")), RequestOrigin.valueOf(rs.getString("origin")),
				Rows.instant(rs, "submitted_at"), rs.getInt("documents"))).list();
		return CursorPage.fromOverfetch(rows, size, (i) -> Cursors.encode(i.submittedAt().toString(), i.requestId().toString()));
	}

	/** One submitted request with its documents and qualifications. Rate limited and audited like every read of identity documents. */
	public ReviewDetail detail(CurrentUser reviewer, UUID requestId) {
		this.limiter.consume("tutor-review-read", reviewer.userId().toString(), READS_PER_HOUR, Duration.ofHours(1), TutorVerificationService.RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		ReviewDetail detail = load(reviewer, requestId);
		this.audit.record(AuditEntry.of("tutor.review.read", AuditOutcome.SUCCESS)
			.target("tutor_verification_request", requestId)
			.metadata("documents", detail.documents().size())
			.metadata("qualifications", detail.qualifications().size()));
		return detail;
	}

	/** The detail without the read's limit and audit row: the answer of a decision (which is audited itself). */
	private ReviewDetail load(CurrentUser reviewer, UUID requestId) {
		record Head(UUID tutorId, String displayName, String phone, String country, RequestStatus status, RequestOrigin origin, Instant submittedAt,
				Instant reviewedAt, String reasonCode, String notes, VerificationStatus profile, ListingStatus listing, String headline) {
		}
		Head h = this.jdbc.sql("""
				select r.tutor_id, u.display_name, u.phone_e164, r.country_code, r.status, r.origin, r.submitted_at, r.reviewed_at, r.reason_code,
				       r.reviewer_notes, p.verification_status, p.listing_status, p.headline
				  from tutor_verification_requests r join users u on u.id = r.tutor_id join tutor_profiles p on p.user_id = r.tutor_id
				 where r.id = :id and r.status <> 'DRAFT'""")
			.param("id", requestId)
			.query((rs, row) -> new Head(Rows.uuid(rs, "tutor_id"), rs.getString("display_name"), rs.getString("phone_e164"), rs.getString("country_code").trim(),
					RequestStatus.valueOf(rs.getString("status")), RequestOrigin.valueOf(rs.getString("origin")), Rows.instant(rs, "submitted_at"),
					Rows.instant(rs, "reviewed_at"), rs.getString("reason_code"), rs.getString("reviewer_notes"),
					VerificationStatus.valueOf(rs.getString("verification_status")), ListingStatus.valueOf(rs.getString("listing_status")), rs.getString("headline")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.request_not_found"));
		requireNotSelf(reviewer, h.tutorId());
		record DocRow(String code, String name, boolean mandatory, UUID mediaId, DocumentStatus status, String reason, Integer validityMonths, LocalDate issuedOn,
				LocalDate expiresOn, boolean retired) {
		}
		List<DocRow> docs = this.jdbc.sql("""
				select r.code, coalesce(r.name_i18n ->> 'en', r.code) as name, r.is_mandatory, d.media_id, d.status, d.reason_code, r.validity_months,
				       d.issued_on, d.expires_on, not r.active as retired
				  from tutor_verification_documents d join verification_requirements r on r.id = d.requirement_id
				 where d.request_id = :id order by r.sort_order, r.code""")
			.param("id", requestId)
			.query((rs, row) -> new DocRow(rs.getString("code"), rs.getString("name"), rs.getBoolean("is_mandatory"), Rows.uuid(rs, "media_id"),
					DocumentStatus.valueOf(rs.getString("status")), rs.getString("reason_code"), Rows.integer(rs, "validity_months"), Rows.date(rs, "issued_on"),
					Rows.date(rs, "expires_on"), rs.getBoolean("retired")))
			.list();
		record QualRow(UUID id, QualificationType type, String title, String institution, Integer year, UUID media, QualificationStatus status, String reason) {
		}
		List<QualRow> quals = this.jdbc.sql("""
				select id, qualification_type, title, institution, year_awarded, document_media_id, verification_status, reason_code
				  from tutor_qualifications where tutor_id = :t order by created_at, id""")
			.param("t", h.tutorId())
			.query((rs, row) -> new QualRow(Rows.uuid(rs, "id"), QualificationType.valueOf(rs.getString("qualification_type")), rs.getString("title"),
					rs.getString("institution"), Rows.integer(rs, "year_awarded"), Rows.uuid(rs, "document_media_id"),
					QualificationStatus.valueOf(rs.getString("verification_status")), rs.getString("reason_code")))
			.list();
		List<UUID> mediaIds = new ArrayList<>();
		docs.forEach((d) -> mediaIds.add(d.mediaId()));
		quals.stream().filter((q) -> q.media() != null).forEach((q) -> mediaIds.add(q.media()));
		Map<UUID, MediaSummary> summaries = this.media.summaries(mediaIds);
		return new ReviewDetail(requestId, h.tutorId(), h.displayName(), Masking.phone(h.phone()), h.country(), h.status(), h.origin(), h.submittedAt(),
				h.reviewedAt(), h.reasonCode(), h.notes(), h.profile(), h.listing(), h.headline(),
				docs.stream().map((d) -> new ReviewDocument(d.code(), d.name(), d.mandatory(), d.mediaId(), mime(summaries, d.mediaId()), d.status(), d.reason(), d.validityMonths(),
						d.issuedOn(), d.expiresOn(), d.retired())).toList(),
				quals.stream().map((q) -> new ReviewQualification(q.id(), q.type(), q.title(), q.institution(), q.year(), q.media(), mime(summaries, q.media()),
						q.status(), q.reason())).toList());
	}

	private static String mime(Map<UUID, MediaSummary> summaries, UUID mediaId) {
		MediaSummary s = (mediaId != null) ? summaries.get(mediaId) : null;
		return (s != null) ? s.mimeType() : null;
	}

	// --- decisions ---------------------------------------------------------------------------------

	/**
	 * Accepts or rejects one document of a pending request. Accepting a document of a requirement with a validity period needs the issue date
	 * the reviewer read on it (U-62): the document then counts until the issue date plus the period (calendar months), and not at all when
	 * that day has already come (409 {@code tutor.document_expired}: reject it with the reason EXPIRED). The dates are those of the tutor's
	 * country; a rejection clears them.
	 */
	public ReviewDetail decideDocument(CurrentUser reviewer, UUID requestId, String requirementCode, ItemDecisionRequest r) {
		Locked l = lockPending(reviewer, requestId);
		requireReason(r.decision() == ItemDecision.REJECTED, r.reasonCode());
		Integer months = this.jdbc.sql("""
				select q.validity_months from tutor_verification_documents d join verification_requirements q on q.id = d.requirement_id
				 where d.request_id = :request and q.code = :code""")
			.param("request", requestId)
			.param("code", requirementCode)
			.query((rs, row) -> Optional.ofNullable(Rows.integer(rs, "validity_months")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.document_not_found"))
			.orElse(null);
		boolean accepted = r.decision() == ItemDecision.ACCEPTED;
		LocalDate issuedOn = null;
		LocalDate expiresOn = null;
		if (accepted && months != null) {
			LocalDate today = this.dates.today(l.country());
			if (r.issuedOn() == null) {
				throw ApiException.badRequest("tutor.issue_date_required");
			}
			if (r.issuedOn().isAfter(today)) {
				throw ApiException.badRequest("tutor.issue_date_invalid");
			}
			issuedOn = r.issuedOn();
			expiresOn = DocumentDates.expiry(issuedOn, months);
			if (DocumentDates.expired(today, expiresOn)) {
				throw ApiException.conflict("tutor.document_expired");
			}
		}
		this.jdbc.sql("""
				update tutor_verification_documents d set status = :status, reason_code = :reason, issued_on = :issued, expires_on = :expires, updated_at = :now
				  from verification_requirements q
				 where d.request_id = :request and q.id = d.requirement_id and q.code = :code""")
			.param("status", accepted ? DocumentStatus.ACCEPTED.name() : DocumentStatus.REJECTED.name())
			.param("reason", (r.decision() == ItemDecision.REJECTED) ? r.reasonCode().name() : null)
			.param("issued", issuedOn)
			.param("expires", expiresOn)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("request", requestId)
			.param("code", requirementCode)
			.update();
		this.audit.record(AuditEntry.of("tutor.verification.document.review", AuditOutcome.SUCCESS)
			.target("tutor_verification_request", requestId)
			.metadata("requirement", requirementCode)
			.metadata("decision", r.decision().name())
			.metadata("reason", (r.reasonCode() != null && r.decision() == ItemDecision.REJECTED) ? r.reasonCode().name() : null)
			.metadata("expiresOn", (expiresOn != null) ? expiresOn.toString() : null));
		return load(reviewer, l.requestId());
	}

	/** Accepts or rejects one qualification of the tutor of a pending request. */
	public ReviewDetail decideQualification(CurrentUser reviewer, UUID requestId, UUID qualificationId, ItemDecisionRequest r) {
		Locked l = lockPending(reviewer, requestId);
		requireReason(r.decision() == ItemDecision.REJECTED, r.reasonCode());
		boolean accepted = r.decision() == ItemDecision.ACCEPTED;
		Instant now = this.clock.instant();
		int changed = this.jdbc.sql("""
				update tutor_qualifications set verification_status = :status, reason_code = :reason, verified_by = :by, verified_at = :now, updated_at = :now
				 where id = :id and tutor_id = :tutor""")
			.param("status", accepted ? QualificationStatus.VERIFIED.name() : QualificationStatus.REJECTED.name())
			.param("reason", accepted ? null : r.reasonCode().name())
			.param("by", reviewer.userId())
			.param("now", Timestamp.from(now))
			.param("id", qualificationId)
			.param("tutor", l.tutorId())
			.update();
		if (changed == 0) {
			throw ApiException.notFound("tutor.qualification_not_found");
		}
		this.audit.record(AuditEntry.of("tutor.qualification.review", AuditOutcome.SUCCESS)
			.target("tutor_qualification", qualificationId)
			.metadata("decision", r.decision().name())
			.metadata("reason", accepted ? null : r.reasonCode().name()));
		return load(reviewer, l.requestId());
	}

	/** Decides a pending request: verify, ask for more, or reject. */
	public ReviewDetail decideRequest(CurrentUser reviewer, UUID requestId, RequestDecisionRequest r) {
		Locked l = lockPending(reviewer, requestId);
		requireReason(r.decision() != RequestDecision.VERIFY, r.reasonCode());
		Instant now = this.clock.instant();
		if (r.decision() == RequestDecision.VERIFY) {
			// retired requirements are asked of nobody; a document whose expiry day has come no longer counts (U-62)
			LocalDate today = this.dates.today(l.country());
			long notAccepted = this.jdbc.sql("""
					select count(*) from verification_requirements q
					 where q.country_code = :country and q.active and q.is_mandatory and q.requires_document
					   and not exists (select 1 from tutor_verification_documents d
					                    where d.request_id = :request and d.requirement_id = q.id and d.status = 'ACCEPTED'
					                      and (d.expires_on is null or d.expires_on > :today))""")
				.param("country", l.country())
				.param("request", requestId)
				.param("today", today)
				.query(Long.class)
				.single();
			long accepted = this.jdbc.sql("""
					select count(*) from tutor_verification_documents where request_id = :request and status = 'ACCEPTED'
					   and (expires_on is null or expires_on > :today)""")
				.param("request", requestId)
				.param("today", today)
				.query(Long.class)
				.single();
			if (notAccepted > 0 || accepted == 0) {
				throw ApiException.conflict("tutor.documents_not_accepted");
			}
		}
		RequestStatus next = switch (r.decision()) {
			case VERIFY -> RequestStatus.VERIFIED;
			case NEEDS_INFO -> RequestStatus.NEEDS_INFO;
			case REJECT -> RequestStatus.REJECTED;
		};
		String note = (r.note() == null) ? null : PlainText.clean(r.note());
		this.jdbc.sql("""
				update tutor_verification_requests set status = :status, reviewed_by = :by, reviewed_at = :now, reason_code = :reason, reviewer_notes = :note,
				       updated_at = :now, version = version + 1 where id = :id""")
			.param("status", next.name())
			.param("by", reviewer.userId())
			.param("now", Timestamp.from(now))
			.param("reason", (r.reasonCode() != null && r.decision() != RequestDecision.VERIFY) ? r.reasonCode().name() : null)
			.param("note", (note == null || note.isEmpty()) ? null : note)
			.param("id", requestId)
			.update();
		VerificationStatus profile = switch (r.decision()) {
			case VERIFY -> VerificationStatus.VERIFIED;
			case NEEDS_INFO -> VerificationStatus.PENDING_REVIEW;
			case REJECT -> VerificationStatus.REJECTED;
		};
		setVerification(l.tutorId(), profile, now);
		this.listingEvents.changed(l.tutorId(), Reason.VERIFICATION_CHANGED);
		notify(VERIFICATION_NOTIFICATION, l.tutorId(), "TUTOR_VERIFICATION", requestId);
		this.audit.record(AuditEntry.of("tutor.verification.decision", AuditOutcome.SUCCESS)
			.target("tutor_verification_request", requestId)
			.metadata("decision", r.decision().name())
			.metadata("reason", (r.reasonCode() != null && r.decision() != RequestDecision.VERIFY) ? r.reasonCode().name() : null)
			.metadata("origin", l.origin().name()));
		return load(reviewer, requestId);
	}

	// --- listing review ----------------------------------------------------------------------------

	/** Listings waiting for review, oldest first, with the text and photo to approve. */
	@Transactional(readOnly = true)
	public CursorPage<ListingReviewItem> listingQueue(String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		List<String> position = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		var sql = this.jdbc.sql("""
				select p.user_id, u.display_name, p.country_code, p.headline, p.bio, p.years_experience, p.photo_media_id, p.listing_submitted_at,
				       p.listing_content_rev, p.verification_status,
				       coalesce((select string_agg(s.subject_name, chr(31) order by lower(s.subject_name)) from tutor_subjects s where s.tutor_id = p.user_id), '') as subjects,
				       coalesce((select string_agg(l.neighbourhood, chr(31) order by lower(l.neighbourhood)) from tutor_locations l
				                  where l.tutor_id = p.user_id and l.neighbourhood is not null), '') as neighbourhoods,
				       coalesce((select string_agg(t.text, chr(31) order by t.delivery_mode, t.kind)
				                   from (select sv.delivery_mode, 1 as kind, sv.description as text from tutor_services sv
				                          where sv.tutor_id = p.user_id and sv.description is not null
				                         union all
				                         select sv.delivery_mode, 2, sv.travel_note from tutor_services sv
				                          where sv.tutor_id = p.user_id and sv.travel_note is not null) t), '') as service_texts
				  from tutor_profiles p join users u on u.id = p.user_id
				 where p.listing_status = 'PENDING_REVIEW'""" + ((position != null)
						? " and (p.listing_submitted_at, p.user_id) > (cast(:at as timestamptz), cast(:id as uuid))" : "")
				+ " order by p.listing_submitted_at, p.user_id limit :limit")
			.param("limit", size + 1);
		if (position != null) {
			sql = sql.param("at", Timestamp.from(parseInstant(position.get(0)))).param("id", parseId(position.get(1)));
		}
		List<ListingReviewItem> rows = sql.query((rs, row) -> {
			String subjects = rs.getString("subjects");
			String neighbourhoods = rs.getString("neighbourhoods");
			String serviceTexts = rs.getString("service_texts");
			UUID tutorId = Rows.uuid(rs, "user_id");
			return new ListingReviewItem(tutorId, rs.getString("display_name"), rs.getString("country_code").trim(), rs.getString("headline"),
					rs.getString("bio"), Rows.integer(rs, "years_experience"), Rows.uuid(rs, "photo_media_id"),
					subjects.isEmpty() ? List.of() : List.of(subjects.split("\u001F")),
					neighbourhoods.isEmpty() ? List.of() : List.of(neighbourhoods.split("\u001F")),
					serviceTexts.isEmpty() ? List.of() : List.of(serviceTexts.split("\u001F")), Rows.instant(rs, "listing_submitted_at"), rs.getInt("listing_content_rev"),
					VerificationStatus.valueOf(rs.getString("verification_status")));
		}).list();
		return CursorPage.fromOverfetch(rows, size, (i) -> Cursors.encode(i.submittedAt().toString(), i.tutorId().toString()));
	}

	/** Approves (LISTED) or rejects (back to DRAFT, with a reason code) the text and photo of one revision. */
	public void decideListing(CurrentUser reviewer, UUID tutorId, ListingDecisionRequest r) {
		requireNotSelf(reviewer, tutorId);
		Profile p = this.access.require(tutorId, true);
		requireReason(r.decision() == ListingDecision.REJECT, r.reasonCode());
		if (p.listing() != ListingStatus.PENDING_REVIEW) {
			throw ApiException.conflict("tutor.listing_not_pending");
		}
		if (p.verification() != VerificationStatus.VERIFIED) {
			throw ApiException.conflict("tutor.not_verified");
		}
		if (p.contentRev() != r.contentRev()) {
			throw ApiException.conflict("tutor.listing_changed");
		}
		Instant now = this.clock.instant();
		boolean approve = r.decision() == ListingDecision.APPROVE;
		this.jdbc.sql("""
				update tutor_profiles set listing_status = :status, listing_reason_code = :reason, listing_reviewed_by = :by, listing_reviewed_at = :now,
				       listed_at = case when :approve then coalesce(listed_at, :now) else listed_at end,
				       listing_approved_rev = case when :approve then listing_content_rev else listing_approved_rev end,
				       updated_at = :now, version = version + 1 where user_id = :id""")
			.param("status", approve ? ListingStatus.LISTED.name() : ListingStatus.DRAFT.name())
			.param("reason", approve ? null : r.reasonCode().name())
			.param("by", reviewer.userId())
			.param("now", Timestamp.from(now))
			.param("approve", approve)
			.param("id", tutorId)
			.update();
		if (approve) {
			// the reviewer has read the words of every service (the queue shows them whatever the status): none is unreviewed now
			this.jdbc.sql("update tutor_services set unreviewed_text = false where tutor_id = :id and unreviewed_text").param("id", tutorId).update();
		}
		this.listingEvents.changed(tutorId, approve ? Reason.LISTING_APPROVED : Reason.LISTING_REJECTED);
		notify(LISTING_NOTIFICATION, tutorId, "TUTOR_LISTING", tutorId);
		this.audit.record(AuditEntry.of("tutor.listing.decision", AuditOutcome.SUCCESS)
			.target("tutor", tutorId)
			.metadata("decision", r.decision().name())
			.metadata("reason", approve ? null : r.reasonCode().name())
			.metadata("contentRev", r.contentRev()));
	}

	// --- suspension --------------------------------------------------------------------------------

	/** Takes a tutor out of the directory at once: a SUSPENDED tutor is not found and cannot change documents. */
	public void suspend(CurrentUser reviewer, UUID tutorId, SuspendRequest r) {
		requireNotSelf(reviewer, tutorId);
		Profile p = this.access.require(tutorId, true);
		if (p.verification() == VerificationStatus.SUSPENDED) {
			throw ApiException.conflict("tutor.already_suspended");
		}
		setVerification(tutorId, VerificationStatus.SUSPENDED, this.clock.instant());
		this.listingEvents.changed(tutorId, Reason.SUSPENDED);
		notify(VERIFICATION_NOTIFICATION, tutorId, "TUTOR_SUSPENSION", tutorId);
		this.audit.record(AuditEntry.of("tutor.suspend", AuditOutcome.SUCCESS).target("tutor", tutorId).metadata("reason", r.reasonCode().name()));
	}

	/** Ends a suspension: back to what the last review said (an open submitted request counts as PENDING_REVIEW). */
	public void reinstate(CurrentUser reviewer, UUID tutorId) {
		requireNotSelf(reviewer, tutorId);
		Profile p = this.access.require(tutorId, true);
		if (p.verification() != VerificationStatus.SUSPENDED) {
			throw ApiException.conflict("tutor.not_suspended");
		}
		boolean open = this.jdbc.sql("select exists (select 1 from tutor_verification_requests where tutor_id = :t and status in ('PENDING_REVIEW', 'NEEDS_INFO'))")
			.param("t", tutorId)
			.query(Boolean.class)
			.single();
		VerificationStatus restored = VerificationStatus.UNVERIFIED;
		if (open) {
			restored = VerificationStatus.PENDING_REVIEW;
		}
		else {
			String last = this.jdbc.sql("""
					select status from tutor_verification_requests where tutor_id = :t and status in ('VERIFIED', 'REJECTED')
					 order by reviewed_at desc, id desc limit 1""").param("t", tutorId).query(String.class).optional().orElse(null);
			if ("VERIFIED".equals(last)) {
				restored = VerificationStatus.VERIFIED;
			}
			else if ("REJECTED".equals(last)) {
				restored = VerificationStatus.REJECTED;
			}
		}
		setVerification(tutorId, restored, this.clock.instant());
		this.listingEvents.changed(tutorId, Reason.REINSTATED);
		notify(VERIFICATION_NOTIFICATION, tutorId, "TUTOR_SUSPENSION", tutorId);
		this.audit.record(AuditEntry.of("tutor.reinstate", AuditOutcome.SUCCESS).target("tutor", tutorId).metadata("restored", restored.name()));
	}

	// --- helpers -----------------------------------------------------------------------------------

	private record Locked(UUID requestId, UUID tutorId, String country, RequestOrigin origin) {
	}

	/** The pending request, locked after its tutor's profile (the tutor's own paths lock in the same order). */
	private Locked lockPending(CurrentUser reviewer, UUID requestId) {
		UUID tutorId = this.jdbc.sql("select tutor_id from tutor_verification_requests where id = :id and status <> 'DRAFT'")
			.param("id", requestId)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.request_not_found"));
		requireNotSelf(reviewer, tutorId);
		this.access.require(tutorId, true);
		return this.jdbc.sql("select tutor_id, country_code, origin, status from tutor_verification_requests where id = :id for update")
			.param("id", requestId)
			.query((rs, row) -> {
				if (!"PENDING_REVIEW".equals(rs.getString("status"))) {
					throw ApiException.conflict("tutor.request_not_pending");
				}
				return new Locked(requestId, Rows.uuid(rs, "tutor_id"), rs.getString("country_code").trim(), RequestOrigin.valueOf(rs.getString("origin")));
			})
			.single();
	}

	private static void requireNotSelf(CurrentUser reviewer, UUID tutorId) {
		if (reviewer.userId().equals(tutorId)) {
			throw ApiException.forbidden("tutor.review_own");
		}
	}

	private static void requireReason(boolean needed, ReasonCode code) {
		if (needed && code == null) {
			throw ApiException.badRequest("tutor.reason_required");
		}
	}

	private void setVerification(UUID tutorId, VerificationStatus status, Instant now) {
		this.jdbc.sql("""
				update tutor_profiles set verification_status = :status,
				       verified_at = case when :status = 'VERIFIED' then cast(:now as timestamptz) else null end, updated_at = :now, version = version + 1
				 where user_id = :id""")
			.param("status", status.name())
			.param("now", Timestamp.from(now))
			.param("id", tutorId)
			.update();
	}

	/** One generic notification to the tutor: that something changed, never what, why or by whom. */
	private void notify(String type, UUID tutorId, String sourceType, UUID sourceId) {
		this.notifications.notify(NotificationRequest.to(type, tutorId).path("/tutors/me").source(sourceType, sourceId).build());
	}

	private static Instant parseInstant(String raw) {
		try {
			return Instant.parse(raw);
		}
		catch (java.time.format.DateTimeParseException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	private static UUID parseId(String raw) {
		try {
			return UUID.fromString(raw);
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

}
