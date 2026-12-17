package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.BookingModels.DisputeReason;
import com.nemaz.school.tutoring.application.BookingModels.PlatformBookingView;
import com.nemaz.school.tutoring.application.BookingModels.PlatformDisputeView;
import com.nemaz.school.tutoring.application.BookingModels.PlatformRefundView;
import com.nemaz.school.tutoring.application.BookingModels.RescheduleReason;
import com.nemaz.school.tutoring.application.BookingModels.RefundStatus;
import com.nemaz.school.tutoring.application.BookingStore.Booking;
import com.nemaz.school.tutors.LessonOffers;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The platform's side of individual lessons (docs 3, 6.3; D60): operations ({@code platform.tutoring.manage}) list and read bookings,
 * cancel one with a reason code (a full refund), refund a completed one and decide disputes; finance ({@code platform.tutoring.finance})
 * lists refunds, approves them and records the return made outside the system with its reference. The permission is checked at platform
 * scope by the controller; here are the rules of the money.
 * <ul>
 * <li><b>A refund is a record</b>: REQUESTED (the rules or a person decided money is owed), APPROVED (a finance person), RECORDED (the
 * return was made, with its reference). Above {@code tutoring.refund_second_approval_minor} the person who records it must not be the one
 * who approved it (409 {@code tutoring.refund_second_person}). Nobody approves or records a refund of a lesson they booked or taught (409
 * {@code tutoring.refund_own}). Recording a refund of a CANCELLED booking makes it REFUNDED; the family is told.</li>
 * <li>Every write is audited with ids, codes and amounts; the dispute note is read only in the single read of a booking, which is
 * audited and rate limited (fails closed), and never written anywhere else.</li>
 * </ul>
 */
@Service
@Transactional
public class PlatformLessons {

	private static final String RATE_CODE = "tutoring.rate_limited";

	private final JdbcClient jdbc;

	private final BookingStore store;

	private final LessonLifecycle lifecycle;

	private final LessonSettings settings;

	private final LessonNotices notices;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	private final GroupNotices groupNotices;

	private final LessonOffers offers;

	private final Classroom classroom;

	PlatformLessons(JdbcClient jdbc, BookingStore store, LessonLifecycle lifecycle, LessonSettings settings, LessonNotices notices, RateLimiter limiter,
			AuditLog audit, Clock clock, GroupNotices groupNotices, LessonOffers offers, Classroom classroom) {
		this.groupNotices = groupNotices;
		this.offers = offers;
		this.classroom = classroom;
		this.jdbc = jdbc;
		this.store = store;
		this.lifecycle = lifecycle;
		this.settings = settings;
		this.notices = notices;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	// --- bookings ------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<PlatformBookingView> list(BookingStatus status, UUID tutorId, UUID bookedBy, String cancelledBy, Instant from, Instant to,
			String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("st", (status == null) ? null : status.name());
		params.put("t", tutorId);
		params.put("by", bookedBy);
		params.put("cb", cancelledBy);
		params.put("from", BookingStore.ts(from));
		params.put("to", BookingStore.ts(to));
		params.put("n", n + 1);
		StringBuilder where = new StringBuilder("""
				where (cast(:st as text) is null or b.status = :st) and (cast(:t as uuid) is null or b.tutor_id = :t)
				  and (cast(:by as uuid) is null or b.booked_by = :by) and (cast(:cb as text) is null or b.cancelled_by_role = :cb)
				  and (cast(:from as timestamptz) is null or b.starts_at >= :from) and (cast(:to as timestamptz) is null or b.starts_at < :to)""");
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				params.put("cAt", BookingStore.ts(Instant.parse(parts.get(0))));
				params.put("cId", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			where.append(" and (b.starts_at, b.id) < (:cAt, :cId)");
		}
		where.append(" order by b.starts_at desc, b.id desc limit :n");
		List<PlatformBookingView> rows = this.store.list(where.toString(), params).stream().map((b) -> view(b, false)).toList();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.startsAt().toString(), v.id().toString()));
	}

	/** One booking with its dispute note (audited and rate limited: the note is the family's words). */
	public PlatformBookingView get(CurrentUser user, UUID bookingId) {
		this.limiter.consume("tutoring-ops-read", user.userId().toString(), 300, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Booking b = this.store.find(bookingId, false).orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
		this.audit.record(AuditEntry.of("tutoring.booking.read", AuditOutcome.SUCCESS).target("tutoring_booking", b.id()));
		return view(b, true);
	}

	private PlatformBookingView view(Booking b, boolean withNote) {
		PlatformDisputeView dispute = this.jdbc.sql("""
				select reason_code, note, status, outcome, decision_reason, opened_at, decided_at from tutoring_disputes where booking_id = :b""")
			.param("b", b.id())
			.query((rs, i) -> new PlatformDisputeView(DisputeReason.valueOf(rs.getString("reason_code")), withNote ? rs.getString("note") : null,
					rs.getString("status"), rs.getString("outcome"), rs.getString("decision_reason"), Rows.instant(rs, "opened_at"), Rows.instant(rs, "decided_at")))
			.optional()
			.orElse(null);
		Long tutorCancellations = withNote ? this.jdbc.sql("select count(*) from tutoring_bookings where tutor_id = :t and cancelled_by_role = 'TUTOR'")
			.param("t", b.tutorId())
			.query(Long.class)
			.single() : null;
		var refund = this.jdbc.sql("""
				select id, amount_minor, currency_code, status, reason_code, requested_at, recorded_at from tutoring_refunds where booking_id = :b
				 order by (payment_id = :p) desc nulls last, requested_at desc, id desc limit 1""")
			.param("b", b.id())
			.param("p", b.paymentId())
			.query((rs, i) -> new BookingModels.RefundView(Rows.uuid(rs, "id"), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
					RefundStatus.valueOf(rs.getString("status")), rs.getString("reason_code"), Rows.instant(rs, "requested_at"), Rows.instant(rs, "recorded_at")))
			.optional()
			.orElse(null);
		return new PlatformBookingView(b.id(), b.status(), b.tutorId(), b.bookedBy(), b.learnerId(), b.mediaFormat(), b.startsAt(), b.endsAt(), b.timeZone(),
				b.priceMinor(), b.currencyCode(), b.countryCode(), b.commissionBps(), b.paymentId(), b.settlement(), BookingService.cancellation(b), refund, dispute,
				tutorCancellations, b.createdAt(), LessonReferences.booking(b.id()), b.rescheduleCount());
	}

	/** Platform operations cancel a CONFIRMED or running lesson (a suspension, a safety reason, an error): a full refund. */
	public PlatformBookingView cancel(CurrentUser user, UUID bookingId, CancelReason reason) {
		if (!reason.allowedFor("PLATFORM")) {
			throw ApiException.badRequest("tutoring.cancel_reason_invalid");
		}
		Booking b = this.store.find(bookingId, true).orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
		requireNotOwnLesson(user, b);
		if (b.status() != BookingStatus.CONFIRMED && b.status() != BookingStatus.IN_PROGRESS) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		this.lifecycle.cancel(b, "PLATFORM", user.userId(), reason, this.clock.instant());
		return view(this.store.find(bookingId, false).orElseThrow(), false);
	}

	/** How many times operations may move one lesson (a loop of corrections ends; the column's check says the same). */
	static final int MAX_RESCHEDULES = 5;

	/**
	 * Platform operations move a CONFIRMED lesson that has not started to another start of <b>the same length</b> (no money changes: a
	 * different length is 422 {@code tutoring.reschedule_length_differs}). The new start must be one the tutor's availability offers for
	 * the lesson's own service and length now (422 {@code tutoring.slot_not_offered}: weekly windows, days off, notice, horizon); whether
	 * the time is free is the database's answer, never a check that could race: the booking, the tutor's block (widened by the lesson's own
	 * buffer) and the learner's block are written under the booking's row lock and a clash is 409 {@code tutoring.slot_taken} /
	 * {@code tutoring.learner_busy}, nothing changed. Own-lesson rule as everywhere (409 {@code tutoring.own_lesson}). A lesson somebody
	 * already entered (a classroom with a seat) is not moved (409 {@code tutoring.reschedule_started}): a room is created at the first
	 * join and is never reopened once it was revoked, so there is nothing to revoke for a lesson that was not entered, and the join window
	 * follows the booking's start on every join. Both sides get the generic notice; the audit row carries ids, both instants and the code.
	 */
	public PlatformBookingView reschedule(CurrentUser user, UUID bookingId, Instant newStart, int durationMinutes, RescheduleReason reason) {
		Booking b = this.store.find(bookingId, true).orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
		requireNotOwnLesson(user, b);
		if (b.status() != BookingStatus.CONFIRMED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		if (durationMinutes != b.durationMinutes()) {
			throw ApiException.unprocessable("tutoring.reschedule_length_differs");
		}
		Instant now = this.clock.instant();
		// from the moment joining opens the lesson is not moved (a join in flight could otherwise start it at a time that no longer holds)
		Instant joinOpens = b.startsAt().minus(Duration.ofMinutes(this.settings.joinOpensMinutes()));
		if (!now.isBefore(joinOpens) || !this.classroom.attendance(LessonLifecycle.OWNER_TYPE, b.id()).isEmpty()) {
			throw ApiException.conflict("tutoring.reschedule_started");
		}
		if (b.rescheduleCount() >= MAX_RESCHEDULES) {
			throw ApiException.conflict("tutoring.reschedule_limit");
		}
		if (newStart.equals(b.startsAt())) {
			throw ApiException.unprocessable("tutoring.reschedule_same_time");
		}
		if (b.serviceId() == null || this.offers.offer(b.tutorId(), b.serviceId(), b.durationMinutes()).isEmpty()
				|| !this.offers.offersStart(b.tutorId(), b.serviceId(), b.durationMinutes(), newStart)) {
			throw ApiException.unprocessable("tutoring.slot_not_offered");
		}
		// holds of this tutor and learner that ran out stop counting now, not at the job's next run (as for a new hold)
		this.store.expireHolds(now, b.tutorId(), null, 100);
		if (b.learnerId() != null) {
			this.store.expireHolds(now, null, b.learnerId(), 100);
		}
		try {
			this.store.reschedule(b, newStart, now, this.settings.cancelFreeHours(b.countryCode()));
		}
		catch (org.springframework.dao.DataAccessException ex) {
			String constraint = BookingStore.exclusionViolated(ex);
			if (BookingStore.TUTOR_OVERLAP.equals(constraint)) {
				throw ApiException.conflict("tutoring.slot_taken");
			}
			if (BookingStore.LEARNER_OVERLAP.equals(constraint)) {
				throw ApiException.conflict("tutoring.learner_busy");
			}
			if (BookingStore.deadlock(ex)) {
				// two writers took each other's time at the same instant: the database aborted this one, exactly as if the constraint had refused it
				throw ApiException.conflict("tutoring.slot_taken");
			}
			throw ex;
		}
		Booking moved = this.store.find(bookingId, false).orElseThrow();
		this.audit.record(AuditEntry.of("tutoring.booking.reschedule", AuditOutcome.SUCCESS)
			.target("tutoring_booking", b.id())
			.metadata("from", b.startsAt().toString())
			.metadata("to", moved.startsAt().toString())
			.metadata("durationMinutes", b.durationMinutes())
			.metadata("reason", reason.name())
			.metadata("count", moved.rescheduleCount()));
		this.notices.rescheduled(moved);
		return view(moved, false);
	}

	/** Platform operations refund a COMPLETED lesson (after a case, for example): the earning is reversed, from what was released if it was. */
	public PlatformBookingView refundCompleted(CurrentUser user, UUID bookingId, String reasonCode) {
		Booking b = this.store.find(bookingId, true).orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
		requireNotOwnLesson(user, b);
		if (b.status() != BookingStatus.COMPLETED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		this.lifecycle.refund(b, reasonCode, user.userId(), null, this.clock.instant());
		return view(this.store.find(bookingId, false).orElseThrow(), false);
	}

	/** Platform operations decide a dispute: COMPLETED (the tutor is paid after the hold) or REFUNDED (the earning is reversed). */
	public PlatformBookingView decideDispute(CurrentUser user, UUID bookingId, BookingStatus outcome, String reasonCode) {
		if (outcome != BookingStatus.COMPLETED && outcome != BookingStatus.REFUNDED) {
			throw ApiException.badRequest("tutoring.dispute_outcome_invalid");
		}
		// M47c: the reason is from the closed list of the outcome (a decision for the tutor is never explained by a tutor's fault)
		boolean fits;
		try {
			fits = BookingModels.DisputeDecisionReason.valueOf(reasonCode).fits(outcome == BookingStatus.REFUNDED);
		}
		catch (IllegalArgumentException | NullPointerException ex) {
			fits = false;
		}
		if (!fits) {
			throw ApiException.badRequest("tutoring.dispute_reason_invalid");
		}
		Booking b = this.store.find(bookingId, true).orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
		requireNotOwnLesson(user, b);
		if (b.status() != BookingStatus.DISPUTED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update tutoring_disputes set status = 'DECIDED', outcome = :o, decision_reason = :r, decided_by = :by, decided_at = :now
				 where booking_id = :b and status = 'OPEN'""")
			.param("o", outcome.name())
			.param("r", reasonCode)
			.param("by", user.userId())
			.param("now", BookingStore.ts(now))
			.param("b", b.id())
			.update();
		if (outcome == BookingStatus.COMPLETED) {
			this.store.move(b, BookingStatus.COMPLETED, now, null);
		}
		else {
			this.lifecycle.refund(b, "DISPUTE_UPHELD", user.userId(), null, now);
		}
		this.audit.record(AuditEntry.of("tutoring.dispute.decide", AuditOutcome.SUCCESS)
			.target("tutoring_booking", b.id())
			.metadata("outcome", outcome.name())
			.metadata("reason", reasonCode));
		return view(this.store.find(bookingId, false).orElseThrow(), false);
	}

	/**
	 * Nobody decides about a lesson of their own: the tutor, the booking adult and the payer of the booking's payment are refused (409
	 * {@code tutoring.own_lesson}), whatever their permissions.
	 */
	private void requireNotOwnLesson(CurrentUser user, Booking b) {
		UUID me = user.userId();
		UUID payer = (b.paymentId() == null) ? null
				: this.jdbc.sql("select payer_id from payments where id = :p").param("p", b.paymentId()).query(UUID.class).optional().orElse(null);
		if (me.equals(b.tutorId()) || me.equals(b.bookedBy()) || me.equals(payer)) {
			throw ApiException.conflict("tutoring.own_lesson");
		}
	}

	// --- refunds (finance) ---------------------------------------------------------------------------

	private record RefundRow(UUID id, UUID bookingId, UUID enrolmentId, UUID sessionId, UUID paymentId, UUID payerId, String providerCode, long amount,
			String currency, String reason, RefundStatus status, UUID requestedBy, Instant requestedAt, UUID approvedBy, Instant approvedAt, UUID recordedBy,
			Instant recordedAt, String reference, String country, UUID tutorId, UUID bookedBy, UUID batchId, long decisionAmount) {
	}

	/**
	 * A refund of an individual lesson (booking) or of a group enrolment (M47): the same finance steps for both. decision_amount is what the
	 * second-person rule compares with the threshold: the refund's own amount, or (M47c) for a finance refund of settled sessions (a row with
	 * a batch) the total of <b>every</b> finance refund of settled sessions of the same payment, all batches together. It only grows, so
	 * splitting a refund into several calls under the threshold still needs the second person once their total crosses it.
	 */
	private static final String REFUND_COLUMNS = """
			r.id, r.booking_id, r.group_enrolment_id, r.group_session_id, r.payment_id, p.payer_id, p.provider_code, r.amount_minor, r.currency_code,
			r.reason_code, r.status, r.requested_by, r.requested_at, r.approved_by, r.approved_at, r.recorded_by, r.recorded_at, r.return_reference,
			coalesce(b.country_code, e.country_code) as country_code, coalesce(b.tutor_id, e.tutor_id) as tutor_id,
			coalesce(b.booked_by, e.booked_by) as booked_by, r.batch_id,
			case when r.batch_id is null then r.amount_minor
			     else (select sum(x.amount_minor) from tutoring_refunds x where x.payment_id = r.payment_id and x.batch_id is not null) end as decision_amount
			  from tutoring_refunds r left join tutoring_bookings b on b.id = r.booking_id
			  left join tutoring_group_enrolments e on e.id = r.group_enrolment_id join payments p on p.id = r.payment_id""";

	private static RefundRow refundRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new RefundRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "booking_id"), Rows.uuid(rs, "group_enrolment_id"), Rows.uuid(rs, "group_session_id"),
				Rows.uuid(rs, "payment_id"), Rows.uuid(rs, "payer_id"), rs.getString("provider_code"), rs.getLong("amount_minor"),
				rs.getString("currency_code").trim(), rs.getString("reason_code"), RefundStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "requested_by"),
				Rows.instant(rs, "requested_at"), Rows.uuid(rs, "approved_by"), Rows.instant(rs, "approved_at"), Rows.uuid(rs, "recorded_by"),
				Rows.instant(rs, "recorded_at"), rs.getString("return_reference"), rs.getString("country_code").trim(), Rows.uuid(rs, "tutor_id"),
				Rows.uuid(rs, "booked_by"), Rows.uuid(rs, "batch_id"), rs.getLong("decision_amount"));
	}

	private PlatformRefundView refundView(RefundRow r) {
		boolean second = r.decisionAmount() > this.settings.refundSecondApprovalMinor(r.country());
		return new PlatformRefundView(r.id(), r.bookingId(), r.enrolmentId(), r.sessionId(), r.paymentId(), r.payerId(), r.providerCode(), r.amount(),
				r.currency(), r.reason(), r.status(), r.requestedBy(), r.requestedAt(), r.approvedBy(), r.approvedAt(), r.recordedBy(), r.recordedAt(),
				r.reference(), second, (r.enrolmentId() != null) ? GroupReferences.enrolment(r.enrolmentId()) : LessonReferences.booking(r.bookingId()),
				r.batchId());
	}

	@Transactional(readOnly = true)
	public CursorPage<PlatformRefundView> refunds(RefundStatus status, String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		Instant at = null;
		UUID after = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				at = Instant.parse(parts.get(0));
				after = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<PlatformRefundView> rows = this.jdbc.sql("select " + REFUND_COLUMNS + " " + """
				 where (cast(:st as text) is null or r.status = :st) and (cast(:at as timestamptz) is null or (r.requested_at, r.id) > (:at, :after))
				 order by r.requested_at, r.id limit :n""")
			.param("st", (status == null) ? null : status.name())
			.param("at", BookingStore.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query(PlatformLessons::refundRow)
			.list()
			.stream()
			.map(this::refundView)
			.toList();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.requestedAt().toString(), v.id().toString()));
	}

	private RefundRow lockRefund(UUID refundId) {
		this.jdbc.sql("select id from tutoring_refunds where id = :id for update").param("id", refundId).query(UUID.class).optional()
			.orElseThrow(() -> ApiException.notFound("tutoring.refund_not_found"));
		return this.jdbc.sql("select " + REFUND_COLUMNS + " where r.id = :id").param("id", refundId).query(PlatformLessons::refundRow).single();
	}

	private static void requireNotOwn(CurrentUser user, RefundRow r) {
		if (user.userId().equals(r.tutorId()) || user.userId().equals(r.bookedBy()) || user.userId().equals(r.payerId())) {
			throw ApiException.conflict("tutoring.refund_own");
		}
	}

	public PlatformRefundView approve(CurrentUser user, UUID refundId) {
		RefundRow r = lockRefund(refundId);
		requireNotOwn(user, r);
		if (r.status() != RefundStatus.REQUESTED) {
			throw ApiException.conflict("tutoring.refund_invalid_state");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("update tutoring_refunds set status = 'APPROVED', approved_by = :by, approved_at = :now, version = version + 1 where id = :id")
			.param("by", user.userId())
			.param("now", BookingStore.ts(now))
			.param("id", refundId)
			.update();
		this.audit.record(AuditEntry.of("tutoring.refund.approve", AuditOutcome.SUCCESS)
			.target("tutoring_refund", refundId)
			.metadata("booking", (r.bookingId() == null) ? null : r.bookingId().toString())
			.metadata("groupEnrolment", (r.enrolmentId() == null) ? null : r.enrolmentId().toString())
			.metadata("amountMinor", r.amount())
			.metadata("currency", r.currency()));
		return refundView(lockRefund(refundId));
	}

	public PlatformRefundView record(CurrentUser user, UUID refundId, String reference) {
		String cleaned = (reference == null) ? "" : reference.strip();
		if (cleaned.isEmpty() || !cleaned.matches("^[A-Za-z0-9 ._/#:-]{1,100}$")) {
			throw ApiException.badRequest("tutoring.refund_reference_invalid");
		}
		RefundRow r = lockRefund(refundId);
		requireNotOwn(user, r);
		if (r.status() != RefundStatus.APPROVED) {
			throw ApiException.conflict("tutoring.refund_invalid_state");
		}
		if (r.decisionAmount() > this.settings.refundSecondApprovalMinor(r.country()) && Objects.equals(user.userId(), r.approvedBy())) {
			throw ApiException.conflict("tutoring.refund_second_person");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update tutoring_refunds set status = 'RECORDED', recorded_by = :by, recorded_at = :now, return_reference = :ref, version = version + 1
				 where id = :id""")
			.param("by", user.userId())
			.param("now", BookingStore.ts(now))
			.param("ref", cleaned)
			.param("id", refundId)
			.update();
		if (r.bookingId() != null) {
			Booking b = this.store.find(r.bookingId(), true).orElseThrow();
			if (b.status() == BookingStatus.CANCELLED && Objects.equals(b.paymentId(), r.paymentId())) {
				this.store.move(b, BookingStatus.REFUNDED, now, null);
			}
		}
		this.audit.record(AuditEntry.of("tutoring.refund.record", AuditOutcome.SUCCESS)
			.target("tutoring_refund", refundId)
			.metadata("booking", (r.bookingId() == null) ? null : r.bookingId().toString())
			.metadata("groupEnrolment", (r.enrolmentId() == null) ? null : r.enrolmentId().toString())
			.metadata("amountMinor", r.amount())
			.metadata("currency", r.currency()));
		if (r.bookingId() != null) {
			this.notices.refundRecorded(r.payerId(), r.bookingId(), refundId);
		}
		else {
			this.groupNotices.refundRecorded(r.payerId(), r.enrolmentId(), refundId);
		}
		return refundView(lockRefund(refundId));
	}

}
