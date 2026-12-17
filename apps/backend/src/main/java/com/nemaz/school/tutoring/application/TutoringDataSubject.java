package com.nemaz.school.tutoring.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The tutoring module's part of data governance (M21a rules; M44 learners, M46 lessons and money).
 * <ul>
 * <li><b>Export</b>: the learners the person holds (the kind, and for a child they added the first name, the month and year of birth and
 * the grade level id; for a linked child only the child's id); the lessons they booked (ids, times, status, price, cancellation and refund
 * states) and their own dispute notes; as a tutor, their lessons (ids, times, status, price: never the learner, who is the family's) and
 * their wallet ledger. Never another person's learner, name or note.</li>
 * <li><b>Erasure</b>: lessons that have not happened are cancelled first (a full refund: the person, the tutor or the learner is gone,
 * so the lesson cannot take place); the person's dispute notes are erased; the person's links to the accounting rows are set to null
 * (booking adult, canceller, refund requester) and their learners and the learners that point at them as a linked child are deleted
 * (the bookings keep their rows, the learner set to null). <b>Kept, as {@link RetainedReason#LEGAL_RECORD}</b>: the accounting rows
 * themselves (bookings with money, refunds, the append-only wallet ledger of a tutor, who approved or recorded a refund). Idempotent.</li>
 * <li><b>Home tutorials (M48):</b> see {@link HomeRequestData}: the requesting adult's own requests and address, a tutor's received requests as
 * ids and times only; erasure deletes both sides' requests.</li>
 * </ul>
 */
@Component
class TutoringDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final HomeRequestData homeRequests;

	private final LessonCancellations cancellations;

	private final Clock clock;

	private final ApplicationEventPublisher events;

	private final GroupCancellations groups;

	private final ReviewStore reviews;

	private final LessonSettings settings;

	TutoringDataSubject(JdbcClient jdbc, HomeRequestData homeRequests, LessonCancellations cancellations, Clock clock, ApplicationEventPublisher events,
			GroupCancellations groups, ReviewStore reviews, LessonSettings settings) {
		this.groups = groups;
		this.reviews = reviews;
		this.settings = settings;
		this.jdbc = jdbc;
		this.homeRequests = homeRequests;
		this.cancellations = cancellations;
		this.clock = clock;
		this.events = events;
	}

	@Override
	public String module() {
		return "tutoring";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		Map<String, Object> sections = new LinkedHashMap<>();
		List<Map<String, Object>> learners = this.jdbc.sql("""
				select id, kind, student_id, first_name, birth_year, birth_month, grade_level_id, created_at from tutoring_learners
				 where owner_user_id = :id order by created_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("kind", rs.getString("kind"));
				put(row, "studentId", rs.getObject("student_id"));
				put(row, "firstName", rs.getString("first_name"));
				put(row, "birthYear", rs.getObject("birth_year"));
				put(row, "birthMonth", rs.getObject("birth_month"));
				put(row, "gradeLevelId", rs.getObject("grade_level_id"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		if (!learners.isEmpty()) {
			sections.put("learners", learners);
		}
		List<Map<String, Object>> booked = this.jdbc.sql("""
				select b.id, b.status, b.tutor_id, b.learner_id, b.starts_at, b.ends_at, b.time_zone, b.duration_minutes, b.price_minor, b.currency_code,
				       b.cancelled_by_role, b.cancel_reason, b.cancelled_at, b.created_at,
				       (select r.status from tutoring_refunds r where r.booking_id = b.id order by r.requested_at desc limit 1) as refund_status,
				       d.reason_code as dispute_reason, d.note as dispute_note, d.status as dispute_status, d.outcome as dispute_outcome
				  from tutoring_bookings b left join tutoring_disputes d on d.booking_id = b.id and d.opened_by = :id
				 where b.booked_by = :id order by b.starts_at, b.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = lesson(rs);
				put(row, "tutorId", rs.getObject("tutor_id"));
				put(row, "learnerId", rs.getObject("learner_id"));
				put(row, "cancelledBy", rs.getString("cancelled_by_role"));
				put(row, "cancelReason", rs.getString("cancel_reason"));
				put(row, "refundStatus", rs.getString("refund_status"));
				put(row, "disputeReason", rs.getString("dispute_reason"));
				put(row, "disputeNote", rs.getString("dispute_note"));
				put(row, "disputeStatus", rs.getString("dispute_status"));
				put(row, "disputeOutcome", rs.getString("dispute_outcome"));
				return row;
			})
			.list();
		if (!booked.isEmpty()) {
			sections.put("bookings", booked);
		}
		List<Map<String, Object>> taught = this.jdbc.sql("""
				select b.id, b.status, b.starts_at, b.ends_at, b.time_zone, b.duration_minutes, b.price_minor, b.currency_code, b.cancelled_by_role,
				       b.cancel_reason, b.cancelled_at, b.created_at
				  from tutoring_bookings b where b.tutor_id = :id and b.confirmed_at is not null order by b.starts_at, b.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = lesson(rs);
				put(row, "cancelledBy", rs.getString("cancelled_by_role"));
				put(row, "cancelReason", rs.getString("cancel_reason"));
				return row;
			})
			.list();
		if (!taught.isEmpty()) {
			sections.put("lessonsTaught", taught);
		}
		List<Map<String, Object>> wallet = this.jdbc.sql("""
				select id, booking_id, group_enrolment_id, group_session_id, entry_type, amount_minor, currency_code, from_released, created_at
				  from tutor_wallet_entries where tutor_id = :id order by created_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				put(row, "bookingId", rs.getObject("booking_id"));
				put(row, "groupEnrolmentId", rs.getObject("group_enrolment_id"));
				put(row, "groupSessionId", rs.getObject("group_session_id"));
				row.put("entryType", rs.getString("entry_type"));
				row.put("amountMinor", rs.getLong("amount_minor"));
				row.put("currencyCode", rs.getString("currency_code").trim());
				put(row, "fromReleased", rs.getObject("from_released"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		if (!wallet.isEmpty()) {
			sections.put("walletEntries", wallet);
		}
		// M49: the tutor's payout accounts (the bank and the last four only: the sealed number is never exported) and payout requests
		List<Map<String, Object>> accounts = this.jdbc.sql("""
				select id, method_code, holder_name, account_last4, status, created_at, removed_at from tutor_payout_accounts where tutor_id = :id
				 order by created_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("methodCode", rs.getString("method_code"));
				put(row, "holderName", rs.getString("holder_name"));
				row.put("accountMasked", PayoutAccounts.masked(rs.getString("account_last4")));
				row.put("status", rs.getString("status"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				put(row, "removedAt", (rs.getTimestamp("removed_at") == null) ? null : rs.getTimestamp("removed_at").toInstant().toString());
				return row;
			})
			.list();
		if (!accounts.isEmpty()) {
			sections.put("payoutAccounts", accounts);
		}
		List<Map<String, Object>> payouts = this.jdbc.sql("""
				select id, account_id, amount_minor, currency_code, status, requested_at, paid_at, transfer_reference, reject_reason_code, fail_reason_code,
				       withdrawn_at
				  from tutor_payout_requests where tutor_id = :id order by requested_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("accountId", rs.getObject("account_id").toString());
				row.put("amountMinor", rs.getLong("amount_minor"));
				row.put("currencyCode", rs.getString("currency_code").trim());
				row.put("status", rs.getString("status"));
				row.put("requestedAt", rs.getTimestamp("requested_at").toInstant().toString());
				put(row, "paidAt", (rs.getTimestamp("paid_at") == null) ? null : rs.getTimestamp("paid_at").toInstant().toString());
				put(row, "transferReference", rs.getString("transfer_reference"));
				put(row, "rejectReasonCode", rs.getString("reject_reason_code"));
				put(row, "failReasonCode", rs.getString("fail_reason_code"));
				put(row, "withdrawnAt", (rs.getTimestamp("withdrawn_at") == null) ? null : rs.getTimestamp("withdrawn_at").toInstant().toString());
				return row;
			})
			.list();
		if (!payouts.isEmpty()) {
			sections.put("payoutRequests", payouts);
		}
		// M47: the person's group enrolments (their own money and refunds; never another family) and, as a tutor, their classes and weekly times
		List<Map<String, Object>> enrolments = this.jdbc.sql("""
				select e.id, e.section_id, s.class_id, e.status, e.learner_id, e.amount_minor, e.currency_code, e.sessions_paid, e.kept_sessions,
				       e.cancelled_by_role, e.cancel_reason, e.created_at,
				       (select coalesce(sum(r.amount_minor), 0) from tutoring_refunds r where r.group_enrolment_id = e.id) as refunded_minor
				  from tutoring_group_enrolments e join tutoring_group_sections s on s.id = e.section_id where e.booked_by = :id order by e.created_at, e.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("sectionId", rs.getObject("section_id").toString());
				row.put("classId", rs.getObject("class_id").toString());
				row.put("status", rs.getString("status"));
				put(row, "learnerId", rs.getObject("learner_id"));
				row.put("amountMinor", rs.getLong("amount_minor"));
				row.put("currencyCode", rs.getString("currency_code").trim());
				row.put("sessionsPaid", rs.getInt("sessions_paid"));
				put(row, "keptSessions", rs.getObject("kept_sessions"));
				put(row, "cancelledBy", rs.getString("cancelled_by_role"));
				put(row, "cancelReason", rs.getString("cancel_reason"));
				row.put("refundedMinor", rs.getLong("refunded_minor"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		if (!enrolments.isEmpty()) {
			sections.put("groupEnrolments", enrolments);
		}
		// M47d: the person's own requests and places in HOME group classes (ids, state and who ended them; never the venue, which is read on demand only)
		List<Map<String, Object>> groupPlaces = this.jdbc.sql("""
				select p.id, p.section_id, s.class_id, p.status, p.learner_id, p.closed_by_role, p.reason_code, p.created_at
				  from tutoring_group_places p join tutoring_group_sections s on s.id = p.section_id where p.requested_by = :id order by p.created_at, p.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("sectionId", rs.getObject("section_id").toString());
				row.put("classId", rs.getObject("class_id").toString());
				row.put("status", rs.getString("status"));
				put(row, "learnerId", rs.getObject("learner_id"));
				put(row, "closedBy", rs.getString("closed_by_role"));
				put(row, "reasonCode", rs.getString("reason_code"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		if (!groupPlaces.isEmpty()) {
			sections.put("groupPlaces", groupPlaces);
		}
		// M47c: the person's own disputes of group sessions, with their own words (never another family's)
		List<Map<String, Object>> groupDisputes = this.jdbc.sql("""
				select d.id, d.group_enrolment_id, d.group_session_id, d.reason_code, d.note, d.status, d.outcome, d.opened_at, d.decided_at
				  from tutoring_disputes d where d.opened_by = :id and d.group_enrolment_id is not null order by d.opened_at, d.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("enrolmentId", rs.getObject("group_enrolment_id").toString());
				row.put("sessionId", rs.getObject("group_session_id").toString());
				row.put("reasonCode", rs.getString("reason_code"));
				put(row, "note", rs.getString("note"));
				row.put("status", rs.getString("status"));
				put(row, "outcome", rs.getString("outcome"));
				row.put("openedAt", rs.getTimestamp("opened_at").toInstant().toString());
				put(row, "decidedAt", (rs.getTimestamp("decided_at") == null) ? null : rs.getTimestamp("decided_at").toInstant().toString());
				return row;
			})
			.list();
		if (!groupDisputes.isEmpty()) {
			sections.put("groupDisputes", groupDisputes);
		}
		List<Map<String, Object>> classes = this.jdbc.sql("""
				select c.id, c.status, c.title, c.description, c.media_format, c.price_per_session_minor, c.currency_code, c.session_minutes, c.min_learners,
				       c.max_learners, c.created_at from tutoring_group_classes c where c.tutor_id = :id order by c.created_at, c.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("status", rs.getString("status"));
				put(row, "title", rs.getString("title"));
				put(row, "description", rs.getString("description"));
				row.put("mediaFormat", rs.getString("media_format"));
				row.put("pricePerSessionMinor", rs.getLong("price_per_session_minor"));
				row.put("currencyCode", rs.getString("currency_code").trim());
				row.put("sessionMinutes", rs.getInt("session_minutes"));
				row.put("minLearners", rs.getInt("min_learners"));
				row.put("maxLearners", rs.getInt("max_learners"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		if (!classes.isEmpty()) {
			sections.put("groupClasses", classes);
		}
		List<Map<String, Object>> taughtSections = this.jdbc.sql("""
				select s.id, s.class_id, s.status, s.day_of_week, s.start_time, s.time_zone, s.first_session_on, s.session_count, s.created_at
				  from tutoring_group_sections s where s.tutor_id = :id order by s.created_at, s.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("classId", rs.getObject("class_id").toString());
				row.put("status", rs.getString("status"));
				row.put("dayOfWeek", rs.getInt("day_of_week"));
				row.put("startTime", rs.getString("start_time"));
				row.put("timeZone", rs.getString("time_zone"));
				row.put("firstSessionOn", rs.getString("first_session_on"));
				row.put("sessionCount", rs.getInt("session_count"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		if (!taughtSections.isEmpty()) {
			sections.put("groupSectionsTaught", taughtSections);
		}
		// home tutorials (M48): as the family, the whole request and (while it can still be read) the address they gave; as a tutor, ids, state and times only
		List<Map<String, Object>> asFamily = this.homeRequests.exportAsFamily(id);
		if (!asFamily.isEmpty()) {
			sections.put("homeRequests", asFamily);
		}
		List<Map<String, Object>> asTutor = this.homeRequests.exportAsTutor(id);
		if (!asTutor.isEmpty()) {
			sections.put("homeRequestsReceived", asTutor);
		}
		// M50: the reviews the person wrote (their own words and the tutor's reply) and, as a tutor, the reviews about them (the words, the
		// role label and the reply: never who wrote them)
		List<Map<String, Object>> written = this.jdbc.sql("""
				select id, tutor_id, rating, body, status, author_role, subject_label, reply_body, created_at, edited_at
				  from tutor_reviews where author_id = :id order by created_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				put(row, "tutorId", rs.getObject("tutor_id"));
				row.put("rating", rs.getInt("rating"));
				put(row, "text", rs.getString("body"));
				row.put("status", rs.getString("status"));
				row.put("authorRole", rs.getString("author_role"));
				put(row, "subject", rs.getString("subject_label"));
				put(row, "tutorReply", rs.getString("reply_body"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				put(row, "editedAt", (rs.getTimestamp("edited_at") == null) ? null : rs.getTimestamp("edited_at").toInstant().toString());
				return row;
			})
			.list();
		if (!written.isEmpty()) {
			sections.put("reviewsWritten", written);
		}
		// only while the reviews are public (the tutor sees none before), and a hidden review is its id and status only: never its words
		List<Map<String, Object>> received = reviewsPublicTo(id) ? this.jdbc.sql("""
				select id, rating, body, status, author_role, subject_label, reply_body, created_at
				  from tutor_reviews where tutor_id = :id and status <> 'WITHDRAWN' order by created_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("status", rs.getString("status"));
				if ("PUBLISHED".equals(rs.getString("status"))) {
					row.put("rating", rs.getInt("rating"));
					put(row, "text", rs.getString("body"));
					row.put("authorRole", rs.getString("author_role"));
					put(row, "subject", rs.getString("subject_label"));
					put(row, "myReply", rs.getString("reply_body"));
					row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				}
				return row;
			})
			.list() : List.of();
		if (!received.isEmpty()) {
			sections.put("reviewsReceived", received);
		}
		return sections.isEmpty() ? ExportSection.empty(module()) : new ExportSection(module(), sections);
	}

	/** Whether the person is a tutor whose reviews are public now: the export shows the tutor what the tutor may see. */
	private boolean reviewsPublicTo(UUID tutorId) {
		String country = this.jdbc.sql("select country_code from tutor_profiles where user_id = :u").param("u", tutorId).query(String.class).optional().map(String::trim).orElse(null);
		return country != null && this.settings.reviewsEnabled(country) && this.reviews.figures(tutorId).authors() >= this.settings.reviewsMinCount();
	}

	private static Map<String, Object> lesson(ResultSet rs) throws SQLException {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("id", rs.getObject("id").toString());
		row.put("status", rs.getString("status"));
		row.put("startsAt", rs.getTimestamp("starts_at").toInstant().toString());
		row.put("endsAt", rs.getTimestamp("ends_at").toInstant().toString());
		row.put("timeZone", rs.getString("time_zone"));
		row.put("durationMinutes", rs.getInt("duration_minutes"));
		row.put("priceMinor", rs.getLong("price_minor"));
		row.put("currencyCode", rs.getString("currency_code").trim());
		Timestamp cancelled = rs.getTimestamp("cancelled_at");
		if (cancelled != null) {
			row.put("cancelledAt", cancelled.toInstant().toString());
		}
		row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
		return row;
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		// 1. lessons that cannot happen any more: the person booked them, teaches them, or their learner (or the person as a linked child) goes
		List<UUID> learners = this.jdbc.sql("select id from tutoring_learners where owner_user_id = :id or student_id = :id").param("id", id).query(UUID.class).list();
		// quietly: a hook sends no notification; the event (ids only) lets this module's listener tell the remaining person after the commit
		// M47 first, so its ids are known: group enrolments of the person, of their learners and of the tutor's weekly times
		java.util.Set<UUID> groupIds = new java.util.LinkedHashSet<>();
		groupIds.addAll(this.groups.forBookingAdult(id, CancelReason.ACCOUNT_ERASED, false));
		groupIds.addAll(this.groups.forTutor(id, CancelReason.ACCOUNT_ERASED, false));
		groupIds.addAll(this.groups.forLearners(learners, CancelReason.ACCOUNT_ERASED, false));
		if (!groupIds.isEmpty()) {
			this.events.publishEvent(new GroupCancellations.GroupEnrolmentsErased(List.copyOf(groupIds), id));
		}
		java.util.Set<UUID> cancelledIds = new java.util.LinkedHashSet<>();
		cancelledIds.addAll(this.cancellations.forBookingAdult(id, CancelReason.ACCOUNT_ERASED, false));
		cancelledIds.addAll(this.cancellations.forTutor(id, CancelReason.ACCOUNT_ERASED, false));
		cancelledIds.addAll(this.cancellations.forLearners(learners, CancelReason.ACCOUNT_ERASED, false));
		int cancelled = cancelledIds.size();
		if (!cancelledIds.isEmpty()) {
			this.events.publishEvent(new LessonCancellations.TutoringLessonsErased(List.copyOf(cancelledIds), id));
		}
		// 2. the person's own words and links
		int notes = this.jdbc.sql("""
				update tutoring_disputes set note = null, note_erased_at = coalesce(note_erased_at, :now), opened_by = null where opened_by = :id""")
			.param("id", id)
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
		int booked = this.jdbc.sql("update tutoring_bookings set booked_by = null where booked_by = :id").param("id", id).update();
		this.jdbc.sql("update tutoring_bookings set cancelled_by = null where cancelled_by = :id").param("id", id).update();
		this.jdbc.sql("update tutoring_refunds set requested_by = null where requested_by = :id").param("id", id).update();
		// M47: the person's links on enrolments and weekly times; a tutor's own words and images of their group classes, and their drafts
		int enrolled = this.jdbc.sql("update tutoring_group_enrolments set booked_by = null where booked_by = :id").param("id", id).update();
		this.jdbc.sql("update tutoring_group_enrolments set cancelled_by = null where cancelled_by = :id").param("id", id).update();
		this.jdbc.sql("update tutoring_group_sections set cancelled_by = null where cancelled_by = :id").param("id", id).update();
		this.jdbc.sql("""
				delete from tutoring_group_sections s where s.tutor_id = :id and s.status = 'DRAFT'
				   and not exists (select 1 from tutoring_group_sessions x where x.section_id = s.id)""").param("id", id).update();
		Timestamp now = Timestamp.from(this.clock.instant());
		int classes = this.jdbc.sql("""
				update tutoring_group_classes set title = null, description = null, image_media_id = null, approved_image_media_id = null, erased_at = coalesce(erased_at, :now),
				       status = 'ARCHIVED', archived_at = coalesce(archived_at, :now), updated_at = :now, version = version + 1
				 where tutor_id = :id and erased_at is null""")
			.param("id", id)
			.param("now", now)
			.update();
		// M49: the tutor's payout accounts lose the name and the sealed number (the bank and the last four stay for the payouts made); an open
		// payout request that was not approved is rejected; an APPROVED one may have been transferred already, so it is left for finance to
		// record as PAID or reject as NOT_TRANSFERRED (M49 review); the paid ones stay as accounting records
		int accounts = this.jdbc.sql("""
				update tutor_payout_accounts set holder_name = null, account_envelope = null, removed_at = :now, updated_at = now(), version = version + 1
				 where tutor_id = :id and removed_at is null""")
			.param("id", id)
			.param("now", now)
			.update();
		this.jdbc.sql("""
				update tutor_payout_requests set status = 'REJECTED', rejected_by = null, rejected_at = :now, reject_reason_code = 'ACCOUNT_ERASED',
				       version = version + 1
				 where tutor_id = :id and status in ('REQUESTED', 'UNDER_REVIEW')""")
			.param("id", id)
			.param("now", now)
			.update();
		// the home requests of the person (with their sealed addresses and calendar blocks) first (M48); then the places they asked for in HOME group classes
		// (M47d: ended above; nothing of money exists in them, so the rows go) and the tutor's weekly times lose their sealed venue when they end
		int removed = this.homeRequests.erase(id);
		removed += this.jdbc.sql("delete from tutoring_group_places where requested_by = :id").param("id", id).update();
		// M50: the reviews the person wrote go with them (the words are theirs; an open case about one blocks the erasure before this runs),
		// and a tutor's erasure takes the reviews about them (and the replies) with the listing, except one a case holds as evidence (kept with the tutor link removed)
		removed += this.jdbc.sql("delete from tutor_reviews where author_id = :id or (tutor_id = :id and moderation_case_id is null)").param("id", id).update();
		// a review a moderation case holds is evidence: it stays with the tutor link removed (the case still reads it)
		this.jdbc.sql("update tutor_reviews set tutor_id = null where tutor_id = :id").param("id", id).update();
		removed += this.jdbc.sql("delete from tutoring_learners where owner_user_id = :id or student_id = :id").param("id", id).update();
		// 3. what is kept: the accounting rows (money taken, refunds decided, the tutor's ledger)
		boolean records = this.jdbc.sql("""
				select exists (select 1 from tutor_wallet_entries where tutor_id = :id)
				    or exists (select 1 from tutoring_bookings where tutor_id = :id and payment_id is not null)
				    or exists (select 1 from tutoring_group_enrolments where tutor_id = :id and payment_id is not null)
				    or exists (select 1 from tutoring_refunds where approved_by = :id or recorded_by = :id)
				    or exists (select 1 from tutor_payout_requests where tutor_id = :id)
				    or exists (select 1 from tutor_payout_requests where approved_by = :id or second_approved_by = :id or paid_by = :id)""")
			.param("id", id)
			.query(Boolean.class)
			.single();
		Set<RetainedReason> kept = records ? EnumSet.of(RetainedReason.LEGAL_RECORD) : Set.of();
		return ErasureResult.of(cancelled + groupIds.size() + notes + booked + enrolled + classes + removed + accounts > 0, kept);
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, (value instanceof UUID) ? value.toString() : value);
		}
	}

}
