package com.nemaz.school.messaging.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closing a tutor inquiry (Messaging_Rules R14.7, R14.8), in one place: the inquiry becomes CLOSED (or BLOCKED) with a reason code,
 * its conversation ARCHIVED (read-only for both sides; nothing is deleted until the retention period), the people named are told
 * with the generic {@code TUTOR_INQUIRY_CLOSED} (never who, why or a name; at most once per inquiry and person) and the open apps
 * get a doorbell. Idempotent: an inquiry that is no longer live is left alone.
 */
@Component
class TutorInquiryClosing {

	static final String CLOSED_NOTIFICATION = "TUTOR_INQUIRY_CLOSED";

	private final JdbcClient jdbc;

	private final NotificationService notifications;

	private final Doorbell doorbell;

	private final AuditLog audit;

	private final Clock clock;

	TutorInquiryClosing(JdbcClient jdbc, NotificationService notifications, Doorbell doorbell, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.notifications = notifications;
		this.doorbell = doorbell;
		this.audit = audit;
		this.clock = clock;
	}

	/**
	 * Closes the inquiry when it is live. {@code reason}: INQUIRER, TUTOR, INACTIVE, LISTING_SUSPENDED or BLOCKED (status BLOCKED).
	 * Returns false when it was already closed.
	 */
	@Transactional
	boolean close(UUID inquiryId, String reason, UUID closedBy, Collection<UUID> tell) {
		Timestamp now = Timestamp.from(this.clock.instant().truncatedTo(ChronoUnit.MICROS));
		record Closed(UUID conversationId) {
		}
		Closed closed = this.jdbc.sql("""
				update tutor_inquiries set status = :status, closed_reason = :reason, closed_by = :by, closed_at = :now, updated_at = :now
				 where id = :id and status in ('OPEN', 'REPLIED') returning conversation_id""")
			.param("status", "BLOCKED".equals(reason) ? "BLOCKED" : "CLOSED")
			.param("reason", reason)
			.param("by", closedBy)
			.param("now", now)
			.param("id", inquiryId)
			.query((rs, i) -> new Closed(rs.getObject("conversation_id", UUID.class)))
			.optional()
			.orElse(null);
		if (closed == null) {
			return false;
		}
		this.jdbc.sql("update conversations set status = 'ARCHIVED', updated_at = :now where id = :c and status = 'ACTIVE'")
			.param("now", now)
			.param("c", closed.conversationId())
			.update();
		this.audit.record(AuditEntry.of("tutor_inquiry.close", AuditOutcome.SUCCESS)
			.actor(closedBy)
			.target("tutor_inquiry", inquiryId)
			.metadata("reason", reason));
		List<UUID> recipients = tell.stream()
			.filter((u) -> u != null && !u.equals(closedBy))
			.filter((u) -> !this.notifications.alreadyNotified(u, CLOSED_NOTIFICATION, "tutor_inquiry", inquiryId))
			.distinct()
			.toList();
		if (!recipients.isEmpty()) {
			this.notifications.notify(NotificationRequest.to(CLOSED_NOTIFICATION, recipients)
				.source("tutor_inquiry", inquiryId)
				.path("/tutor-inquiries/" + inquiryId)
				.data("inquiryId", inquiryId.toString())
				.build());
		}
		this.doorbell.ringAfterCommit(null, closed.conversationId(), null, "message.updated");
		return true;
	}

}
