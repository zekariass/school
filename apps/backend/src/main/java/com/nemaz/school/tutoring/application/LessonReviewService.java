package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutoring.application.BookingModels.AgeBand;
import com.nemaz.school.tutoring.application.BookingStore.Booking;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerKind;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutoring.application.ReviewModels.AuthorRole;
import com.nemaz.school.tutoring.application.ReviewModels.OwnReview;
import com.nemaz.school.tutoring.application.ReviewModels.ReplyView;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewCreateRequest;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewEditRequest;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewReplyRequest;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewState;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewStatus;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewSummary;
import com.nemaz.school.tutoring.application.ReviewModels.TutorReviewView;
import com.nemaz.school.tutoring.application.ReviewModels.TutorReviewsView;
import com.nemaz.school.tutoring.application.ReviewStore.Row;
import com.nemaz.school.tutors.TutorContacts;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reviews of tutors (M50, docs/Tutor_Marketplace.md section 1 row 10), the writing side.
 * <ul>
 * <li><b>Who may write.</b> Only the verified adult who <b>paid</b> for the lesson (the booking adult) and only about a <b>completed</b>
 * lesson ({@code COMPLETED}) or a <b>completed group enrolment</b> (the section completed and at least one session the enrolment paid for
 * was held: a class that never took place, a cancelled enrolment and a refunded lesson are not reviewable). Never the tutor, never a
 * student's or managed account (404 first, as everywhere in the marketplace). Once per booking or enrolment, whatever became of the
 * review; the switch {@code tutoring.reviews_enabled} of the booking's country must be on.</li>
 * <li><b>When.</b> From the completion for {@code tutoring.review_window_days} (default 30). The author edits <b>once</b> inside the
 * window (and not after the tutor replied) and may withdraw at any time (the words are removed, the place stays used) unless a moderation
 * case holds it as evidence.</li>
 * <li><b>The label of the author</b> is a role (PARENT or LEARNER) with a display snapshot of the learner's grade (or age band) and the
 * subject, taken when the review is written. Never a name, an age in years, a school or a contact.</li>
 * <li><b>The tutor</b> reads their reviews with the same labels, and gives one public reply (plain text, once).</li>
 * <li>The words go through {@link PlainText#clean}; they never reach an event, a log, an audit row or a notification.</li>
 * </ul>
 */
@Service
public class LessonReviewService {

	private static final String RATE_CODE = "tutoring.rate_limited";

	private static final int WRITES_PER_HOUR = 30;

	private static final int READS_PER_HOUR = 600;

	private final JdbcClient jdbc;

	private final ReviewStore store;

	private final LessonSettings settings;

	private final AdultConfirmation adults;

	private final LearnerService learners;

	private final TutorContacts tutors;

	private final ReviewNotices notices;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	LessonReviewService(JdbcClient jdbc, ReviewStore store, LessonSettings settings, AdultConfirmation adults, LearnerService learners, TutorContacts tutors,
			ReviewNotices notices, RateLimiter limiter, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.store = store;
		this.settings = settings;
		this.adults = adults;
		this.learners = learners;
		this.tutors = tutors;
		this.notices = notices;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	// --- the facts of the thing being reviewed ----------------------------------------------------------------

	/** What a review is about: a paid lesson or a paid group enrolment, as far as reviewing is concerned. */
	private record Source(UUID bookingId, UUID enrolmentId, UUID bookedBy, UUID tutorId, UUID learnerId, String country, boolean completed, Instant completedAt,
			String subject) {
	}

	private static final String BOOKING_SUBJECTS = """
			(select string_agg(n, ', ') from (select ts.subject_name as n from tutor_service_subjects ss join tutor_subjects ts on ts.id = ss.tutor_subject_id
			                                   where ss.service_id = b.service_id order by lower(ts.subject_name), ts.id limit 2) x)""";

	private Optional<Source> bookingSource(UUID id) {
		return this.jdbc.sql("""
				select b.id, b.booked_by, b.tutor_id, b.learner_id, b.country_code, b.status, b.completed_at, """ + BOOKING_SUBJECTS + """
				 as subject from tutoring_bookings b where b.id = :id""")
			.param("id", id)
			.query((rs, i) -> new Source(Rows.uuid(rs, "id"), null, Rows.uuid(rs, "booked_by"), Rows.uuid(rs, "tutor_id"), Rows.uuid(rs, "learner_id"),
					rs.getString("country_code").trim(), "COMPLETED".equals(rs.getString("status")) && rs.getTimestamp("completed_at") != null,
					Rows.instant(rs, "completed_at"), rs.getString("subject")))
			.optional();
	}

	private Optional<Source> enrolmentSource(UUID id) {
		return this.jdbc.sql("""
				select e.id, e.booked_by, e.tutor_id, e.learner_id, e.country_code, e.status, e.completed_at,
				       (select ts.subject_name from tutoring_group_sections s join tutoring_group_classes c on c.id = s.class_id
				          join tutor_subjects ts on ts.id = c.tutor_subject_id where s.id = e.section_id) as subject,
				       exists (select 1 from tutoring_group_sessions x where x.section_id = e.section_id and x.status = 'COMPLETED'
			                  and x.seq <= e.sessions_paid
			                  and not exists (select 1 from tutoring_refunds f where f.group_enrolment_id = e.id and f.group_session_id = x.id)) as held
				  from tutoring_group_enrolments e where e.id = :id""")
			.param("id", id)
			.query((rs, i) -> new Source(null, Rows.uuid(rs, "id"), Rows.uuid(rs, "booked_by"), Rows.uuid(rs, "tutor_id"), Rows.uuid(rs, "learner_id"),
					rs.getString("country_code").trim(),
					"COMPLETED".equals(rs.getString("status")) && rs.getTimestamp("completed_at") != null && rs.getBoolean("held"),
					Rows.instant(rs, "completed_at"), rs.getString("subject")))
			.optional();
	}

	private Instant until(Instant completedAt) {
		return completedAt.plus(Duration.ofDays(this.settings.reviewWindowDays()));
	}

	// --- who ---------------------------------------------------------------------------------------------------

	private void requireNotChild(CurrentUser user) {
		if (this.adults.isChildAccount(user.userId())) {
			throw ApiException.notFound("tutoring.not_found");
		}
	}

	private void limitWrites(CurrentUser user) {
		this.limiter.consume("tutoring-review-write", user.userId().toString(), WRITES_PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	private void limitReads(CurrentUser user) {
		this.limiter.consume("tutoring-review-read", user.userId().toString(), READS_PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	private static String clean(String text) {
		String cleaned = PlainText.clean(text);
		if (cleaned.isEmpty()) {
			return null;
		}
		if (PlainText.length(cleaned) > 1000) {
			throw ApiException.unprocessable("validation.tooLong");
		}
		return cleaned;
	}

	// --- writing -----------------------------------------------------------------------------------------------

	@Transactional
	public OwnReview createForBooking(CurrentUser user, UUID bookingId, ReviewCreateRequest request) {
		requireNotChild(user);
		Source source = bookingSource(bookingId).filter((s) -> user.userId().equals(s.bookedBy()))
			.orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
		return create(user, source, request);
	}

	@Transactional
	public OwnReview createForEnrolment(CurrentUser user, UUID enrolmentId, ReviewCreateRequest request) {
		requireNotChild(user);
		Source source = enrolmentSource(enrolmentId).filter((s) -> user.userId().equals(s.bookedBy()))
			.orElseThrow(() -> ApiException.notFound("tutoring.group_enrolment_not_found"));
		return create(user, source, request);
	}

	private OwnReview create(CurrentUser user, Source source, ReviewCreateRequest request) {
		limitWrites(user);
		if (!this.settings.reviewsEnabled(source.country())) {
			throw ApiException.forbidden("tutoring.review_disabled");
		}
		if (!this.adults.isVerifiedAdult(user.userId())) {
			throw ApiException.forbidden("tutoring.not_available");
		}
		if (source.tutorId().equals(user.userId()) || !source.completed()) {
			throw ApiException.conflict("tutoring.review_not_eligible");
		}
		Instant now = this.clock.instant();
		if (now.isAfter(until(source.completedAt()))) {
			throw ApiException.conflict("tutoring.review_window_closed");
		}
		boolean exists = (source.bookingId() != null) ? this.store.ofBooking(source.bookingId()).isPresent() : this.store.ofEnrolment(source.enrolmentId()).isPresent();
		if (exists) {
			throw ApiException.conflict("tutoring.review_exists");
		}
		String body = clean(request.text());
		// the display snapshot of the learner: a role label, the curriculum level of a child the adult added (never a school's own free-text grade
		// name: a linked child shows the age band only) or the age band, and the subject
		Optional<LearnerView> learner = this.learners.usable(user.userId(), source.learnerId());
		AuthorRole role = learner.map((l) -> l.kind() == LearnerKind.SELF).orElse(false) ? AuthorRole.LEARNER : AuthorRole.PARENT;
		String band = learner.map((l) -> AgeBand.of(l.ageYears(), l.minor()).name()).orElse(null);
		Map<String, String> grade = learner.filter((l) -> l.kind() != LearnerKind.LINKED).map(LearnerView::grade).map(LearnerModels.LevelRef::name).orElse(null);
		String subject = (source.subject() == null) ? null : trim(source.subject(), 80);
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into tutor_reviews (id, tutor_id, author_id, booking_id, enrolment_id, country_code, rating, body, author_role, age_band,
					                           grade, subject_label, status, source_completed_at, created_at, updated_at)
					values (:id, :tutor, :author, :booking, :enrolment, :country, :rating, :body, :role, :band, cast(:grade as jsonb), :subject,
					        'PUBLISHED', :completed, :now, :now)""")
				.param("id", id)
				.param("tutor", source.tutorId())
				.param("author", user.userId())
				.param("booking", source.bookingId())
				.param("enrolment", source.enrolmentId())
				.param("country", source.country())
				.param("rating", request.rating().shortValue())
				.param("body", body)
				.param("role", role.name())
				.param("band", band)
				.param("grade", this.store.gradeJson(grade))
				.param("subject", subject)
				.param("completed", Timestamp.from(source.completedAt()))
				.param("now", Timestamp.from(now))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.conflict("tutoring.review_exists");
		}
		this.audit.record(AuditEntry.of("tutoring.review.create", AuditOutcome.SUCCESS)
			.target("tutor_review", id)
			.metadata("tutor", source.tutorId().toString())
			.metadata("rating", request.rating())
			.metadata("withText", body != null));
		// the tutor sees a review, and is told, only while the reviews are public (the minimum number of different adults); the reviews written
		// before are shown together with the one that makes it so, with this one generic notice
		if (visibleToTutor(source.tutorId(), source.country())) {
			this.notices.received(source.tutorId(), id);
		}
		return own(this.store.find(id, false).orElseThrow(), now);
	}

	private static String trim(String text, int max) {
		return (text.length() <= max) ? text : text.substring(0, max).strip();
	}

	/** The author's one edit, inside the window, before a reply. */
	@Transactional
	public OwnReview edit(CurrentUser user, UUID reviewId, ReviewEditRequest request) {
		requireNotChild(user);
		limitWrites(user);
		Row r = mine(user, reviewId, true);
		if (request.rating() == null && request.text() == null && !Boolean.TRUE.equals(request.clearText())) {
			throw ApiException.badRequest("validation.required");
		}
		Instant now = this.clock.instant();
		if (r.status() != ReviewStatus.PUBLISHED || r.editedAt() != null || r.repliedAt() != null || r.moderationCaseId() != null) {
			throw ApiException.conflict("tutoring.review_locked");
		}
		if (now.isAfter(until(r.sourceCompletedAt()))) {
			throw ApiException.conflict("tutoring.review_window_closed");
		}
		String body = Boolean.TRUE.equals(request.clearText()) ? null : (request.text() != null) ? clean(request.text()) : r.body();
		int rating = (request.rating() != null) ? request.rating() : r.rating();
		this.jdbc.sql("""
				update tutor_reviews set rating = :rating, body = :body, edited_at = :now, updated_at = :now, version = version + 1 where id = :id""")
			.param("rating", (short) rating)
			.param("body", body)
			.param("now", Timestamp.from(now))
			.param("id", reviewId)
			.update();
		this.audit.record(AuditEntry.of("tutoring.review.edit", AuditOutcome.SUCCESS).target("tutor_review", reviewId).metadata("rating", rating));
		return own(this.store.find(reviewId, false).orElseThrow(), now);
	}

	/** The author takes the review back: the words and the reply go, the place stays used. A review a case holds cannot be withdrawn. */
	@Transactional
	public void withdraw(CurrentUser user, UUID reviewId) {
		requireNotChild(user);
		limitWrites(user);
		Row r = mine(user, reviewId, true);
		if (r.status() == ReviewStatus.WITHDRAWN) {
			return;
		}
		if (r.moderationCaseId() != null) {
			throw ApiException.conflict("tutoring.review_locked");
		}
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				update tutor_reviews set status = 'WITHDRAWN', body = null, reply_body = null, replied_at = null, withdrawn_at = :now, updated_at = :now,
				       version = version + 1 where id = :id""")
			.param("now", now)
			.param("id", reviewId)
			.update();
		this.audit.record(AuditEntry.of("tutoring.review.withdraw", AuditOutcome.SUCCESS).target("tutor_review", reviewId));
	}

	private Row mine(CurrentUser user, UUID reviewId, boolean lock) {
		return this.store.find(reviewId, lock).filter((r) -> user.userId().equals(r.authorId())).orElseThrow(() -> ApiException.notFound("tutoring.review_not_found"));
	}

	// --- the views of the author's own review ----------------------------------------------------------------

	private OwnReview own(Row r, Instant now) {
		Instant editableUntil = until(r.sourceCompletedAt());
		boolean canEdit = r.status() == ReviewStatus.PUBLISHED && r.editedAt() == null && r.repliedAt() == null && r.moderationCaseId() == null
				&& !now.isAfter(editableUntil);
		boolean canWithdraw = r.status() != ReviewStatus.WITHDRAWN && r.moderationCaseId() == null;
		ReplyView reply = (r.replyBody() == null || r.status() != ReviewStatus.PUBLISHED) ? null : new ReplyView(r.replyBody(), r.repliedAt());
		return new OwnReview(r.id(), r.rating(), r.body(), r.status(), r.createdAt(), r.editedAt(), canEdit, canEdit ? editableUntil : null, canWithdraw, reply);
	}

	/** The review state of a lesson on the booking adult's view (null while reviews are off in the country). */
	ReviewState stateOf(Booking b, Instant now) {
		if (!this.settings.reviewsEnabled(b.countryCode())) {
			return null;
		}
		Optional<Row> existing = this.store.ofBooking(b.id());
		boolean completed = b.status() == BookingModels.BookingStatus.COMPLETED && b.completedAt() != null;
		return state(existing, completed, b.completedAt(), b.bookedBy(), b.tutorId(), now);
	}

	/** The review state of a group enrolment on the booking adult's view (null while reviews are off in the country). */
	ReviewState stateOf(Enrolment e, Instant now) {
		if (!this.settings.reviewsEnabled(e.countryCode())) {
			return null;
		}
		Optional<Row> existing = this.store.ofEnrolment(e.id());
		boolean completed = false;
		if (existing.isEmpty() && e.status() == GroupModels.EnrolmentStatus.COMPLETED && e.completedAt() != null) {
			completed = enrolmentSource(e.id()).map(Source::completed).orElse(false);
		}
		return state(existing, completed, e.completedAt(), e.bookedBy(), e.tutorId(), now);
	}

	private ReviewState state(Optional<Row> existing, boolean completed, Instant completedAt, UUID bookedBy, UUID tutorId, Instant now) {
		Instant reviewUntil = (completedAt == null) ? null : until(completedAt);
		boolean canReview = existing.isEmpty() && completed && bookedBy != null && !bookedBy.equals(tutorId) && !now.isAfter(reviewUntil)
				&& this.adults.isVerifiedAdult(bookedBy);
		return new ReviewState(canReview, completed ? reviewUntil : null, existing.map((r) -> own(r, now)).orElse(null));
	}

	// --- the tutor's side --------------------------------------------------------------------------------------

	private String requireTutor(CurrentUser user) {
		requireNotChild(user);
		if (!this.tutors.isTutor(user.userId())) {
			throw ApiException.notFound("tutor.profile_not_found");
		}
		limitReads(user);
		return this.jdbc.sql("select country_code from tutor_profiles where user_id = :u").param("u", user.userId()).query(String.class).single().trim();
	}

	@Transactional(readOnly = true)
	public TutorReviewsView tutorList(CurrentUser user, String cursor, Integer limit) {
		String country = requireTutor(user);
		ReviewSummary summary = summary(user.userId(), country);
		if (!summary.shownPublicly()) {
			// not public yet: the tutor sees no review and no count (they would tell who wrote them); they all appear together once it is
			return new TutorReviewsView(summary, List.of(), null);
		}
		int n = Cursors.clampLimit(limit);
		StringBuilder where = new StringBuilder("r.tutor_id = :t and r.status = 'PUBLISHED'");
		var statement = new java.util.LinkedHashMap<String, Object>();
		statement.put("t", user.userId());
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				statement.put("cAt", Timestamp.from(Instant.parse(parts.get(0))));
				statement.put("cId", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			where.append(" and (r.created_at, r.id) < (:cAt, :cId)");
		}
		statement.put("n", n + 1);
		var query = this.jdbc.sql("select " + ReviewStore.COLUMNS + " from tutor_reviews r where " + where + " order by r.created_at desc, r.id desc limit :n");
		for (var e : statement.entrySet()) {
			query = query.param(e.getKey(), e.getValue());
		}
		List<Row> rows = query.query(this.store::row).list();
		String next = null;
		if (rows.size() > n) {
			rows = new ArrayList<>(rows.subList(0, n));
			Row last = rows.get(rows.size() - 1);
			next = Cursors.encode(last.createdAt().toString(), last.id().toString());
		}
		List<TutorReviewView> items = rows.stream()
			.map((r) -> new TutorReviewView(r.id(), r.rating(), r.body(), r.authorRole(), publicBand(r), r.grade(), r.subject(), r.createdAt(),
					r.editedAt() != null, (r.replyBody() == null) ? null : new ReplyView(r.replyBody(), r.repliedAt()), r.replyBody() == null))
			.toList();
		return new TutorReviewsView(summary, items, next);
	}

	/** The age band is shown only when there is no grade (one label of the learner is enough). */
	static String publicBand(Row r) {
		return (r.grade() != null && !r.grade().isEmpty()) ? null : r.ageBand();
	}

	/** The tutor's rating as families see it; nothing (count 0) until the reviews are public. */
	private ReviewSummary summary(UUID tutorId, String country) {
		ReviewStore.Figures f = this.store.figures(tutorId);
		boolean enabled = this.settings.reviewsEnabled(country);
		int min = this.settings.reviewsMinCount();
		boolean shown = enabled && f.authors() >= min;
		return new ReviewSummary(shown ? f.authors() : 0, shown ? f.average() : null, min, shown, enabled);
	}

	/** Whether the tutor's reviews are public now (reviews on in the country and at least the minimum of different adults): the tutor's own rule too. */
	private boolean visibleToTutor(UUID tutorId, String country) {
		return this.settings.reviewsEnabled(country) && this.store.figures(tutorId).authors() >= this.settings.reviewsMinCount();
	}

	/** The tutor's one public reply. */
	@Transactional
	public TutorReviewView reply(CurrentUser user, UUID reviewId, ReviewReplyRequest request) {
		String country = requireTutor(user);
		limitWrites(user);
		Row r = this.store.find(reviewId, true).filter((x) -> user.userId().equals(x.tutorId()) && x.status() == ReviewStatus.PUBLISHED)
			.orElseThrow(() -> ApiException.notFound("tutoring.review_not_found"));
		if (!this.settings.reviewsEnabled(country)) {
			throw ApiException.forbidden("tutoring.review_disabled");
		}
		if (!visibleToTutor(user.userId(), country)) {
			throw ApiException.notFound("tutoring.review_not_found");
		}
		if (r.replyBody() != null) {
			throw ApiException.conflict("tutoring.review_reply_exists");
		}
		String text = clean(request.text());
		if (text == null) {
			throw ApiException.badRequest("validation.required");
		}
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("update tutor_reviews set reply_body = :b, replied_at = :now, updated_at = :now, version = version + 1 where id = :id")
			.param("b", text)
			.param("now", now)
			.param("id", reviewId)
			.update();
		this.audit.record(AuditEntry.of("tutoring.review.reply", AuditOutcome.SUCCESS).target("tutor_review", reviewId));
		this.notices.replied(r.authorId(), reviewId, r.bookingId(), r.enrolmentId());
		Row updated = this.store.find(reviewId, false).orElseThrow();
		return new TutorReviewView(updated.id(), updated.rating(), updated.body(), updated.authorRole(), publicBand(updated), updated.grade(),
				updated.subject(), updated.createdAt(), updated.editedAt() != null, new ReplyView(updated.replyBody(), updated.repliedAt()), false);
	}

}
