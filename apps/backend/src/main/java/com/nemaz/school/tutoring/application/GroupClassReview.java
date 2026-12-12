package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutoring.application.GroupModels.AgeGroup;
import com.nemaz.school.tutoring.application.GroupModels.ClassReviewDecision;
import com.nemaz.school.tutoring.application.GroupModels.ClassReviewItem;
import com.nemaz.school.tutoring.application.GroupModels.ClassReviewRequest;
import com.nemaz.school.tutoring.application.GroupModels.ClassStatus;
import com.nemaz.school.tutoring.application.GroupModels.DeliveryMode;
import com.nemaz.school.tutoring.application.GroupStore.GroupClass;
import com.nemaz.school.tutors.TutorContacts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The review of a group class on its own (D67): the reviewers' queue lists every class that waits (PENDING_REVIEW: new, changed or sent
 * again) with its title, description and image, and a reviewer approves it (PUBLISHED: families find it) or returns it to its draft with a
 * reason code. The tutor's listing is never touched by any of this. The controller checks {@code platform.tutors.review}; this service
 * decides the rest:
 * <ul>
 * <li>The decision names the {@code content_rev} the reviewer read (409 {@code tutoring.group_class_changed} when the tutor changed the
 * words or the image meanwhile) and needs the class to wait (409 {@code tutoring.group_class_not_pending}); the row is locked, so two
 * reviewers cannot both decide.</li>
 * <li><b>Nobody reviews their own class</b> (403 {@code tutor.review_own}). An approval needs the tutor in good standing (verified, not
 * suspended; 409 {@code tutor.not_verified}).</li>
 * <li>The tutor learns a status and a <b>reason code</b> through one generic notification; the words, the reviewer and any note are
 * never in it, in the audit row, in an event or in a log. Weekly times already published keep running whatever the decision.</li>
 * </ul>
 */
@Service
@Transactional
public class GroupClassReview {

	private final JdbcClient jdbc;

	private final GroupStore store;

	private final TutorContacts tutors;

	private final AuditLog audit;

	private final Clock clock;

	private final GroupNotices notices;

	GroupClassReview(JdbcClient jdbc, GroupStore store, TutorContacts tutors, AuditLog audit, Clock clock, GroupNotices notices) {
		this.jdbc = jdbc;
		this.store = store;
		this.tutors = tutors;
		this.audit = audit;
		this.clock = clock;
		this.notices = notices;
	}

	/** Classes waiting for a decision, oldest first, with the words and the image to approve. */
	@Transactional(readOnly = true)
	public CursorPage<ClassReviewItem> queue(String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		List<String> position = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		var sql = this.jdbc.sql("""
				select c.id, c.tutor_id, u.display_name, c.country_code, c.delivery_mode, c.title, c.description, ts.subject_name, c.age_groups,
				       c.image_media_id, c.approved_image_media_id, c.submitted_at, c.content_rev, c.approved_rev
				  from tutoring_group_classes c join users u on u.id = c.tutor_id left join tutor_subjects ts on ts.id = c.tutor_subject_id
				 where c.status = 'PENDING_REVIEW' and c.erased_at is null""" + ((position != null)
						? " and (c.submitted_at, c.id) > (cast(:at as timestamptz), cast(:id as uuid))" : "")
				+ " order by c.submitted_at, c.id limit :limit")
			.param("limit", size + 1);
		if (position != null) {
			sql = sql.param("at", Timestamp.from(parseInstant(position.get(0)))).param("id", parseId(position.get(1)));
		}
		List<ClassReviewItem> rows = sql.query((rs, i) -> {
			java.sql.Array groups = rs.getArray("age_groups");
			List<AgeGroup> ages = (groups == null) ? List.of() : Arrays.stream((String[]) groups.getArray()).map(AgeGroup::valueOf).toList();
			return new ClassReviewItem(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), rs.getString("display_name"), rs.getString("country_code").trim(),
					DeliveryMode.valueOf(rs.getString("delivery_mode")), rs.getString("title"), rs.getString("description"), rs.getString("subject_name"), ages,
					Rows.uuid(rs, "image_media_id"), Rows.uuid(rs, "approved_image_media_id"), Rows.instant(rs, "submitted_at"), rs.getInt("content_rev"),
					rs.getObject("approved_rev") != null);
		}).list();
		return CursorPage.fromOverfetch(rows, size, (i) -> Cursors.encode(i.submittedAt().toString(), i.classId().toString()));
	}

	/** Approves (PUBLISHED) or rejects (back to DRAFT, with a reason code) the words and the image of one revision of one class. */
	public void decide(CurrentUser reviewer, UUID classId, ClassReviewRequest r) {
		GroupClass c = this.store.findClass(classId, true)
			.filter((x) -> x.erasedAt() == null)
			.orElseThrow(() -> ApiException.notFound("tutoring.group_class_not_found"));
		if (reviewer.userId().equals(c.tutorId())) {
			throw ApiException.forbidden("tutor.review_own");
		}
		boolean approve = r.decision() == ClassReviewDecision.APPROVE;
		if (!approve && r.reasonCode() == null) {
			throw ApiException.badRequest("tutor.reason_required");
		}
		if (c.status() != ClassStatus.PENDING_REVIEW) {
			throw ApiException.conflict("tutoring.group_class_not_pending");
		}
		if (c.contentRev() != r.contentRev()) {
			throw ApiException.conflict("tutoring.group_class_changed");
		}
		if (approve && !this.tutors.inGoodStanding(c.tutorId())) {
			throw ApiException.conflict("tutor.not_verified");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update tutoring_group_classes set status = :status, reason_code = :reason, reviewed_by = :by, reviewed_at = :now,
				       published_at = case when :approve then coalesce(published_at, :now) else published_at end,
				       approved_rev = case when :approve then content_rev else approved_rev end,
				       approved_image_media_id = case when :approve then image_media_id else approved_image_media_id end,
				       updated_at = :now, version = version + 1
				 where id = :id and status = 'PENDING_REVIEW'""")
			.param("status", approve ? "PUBLISHED" : "DRAFT")
			.param("reason", approve ? null : r.reasonCode().name())
			.param("by", reviewer.userId())
			.param("now", BookingStore.ts(now))
			.param("approve", approve)
			.param("id", c.id())
			.update();
		this.notices.classReviewed(c.tutorId(), c.id(), now);
		this.audit.record(AuditEntry.of("tutoring.group_class.review", AuditOutcome.SUCCESS)
			.target("tutoring_group_class", c.id())
			.metadata("decision", r.decision().name())
			.metadata("reason", approve ? null : r.reasonCode().name())
			.metadata("contentRev", r.contentRev()));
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
