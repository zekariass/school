package com.nemaz.school.messaging.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.messaging.infrastructure.Eligibility;
import com.nemaz.school.messaging.infrastructure.TutorInquiryRows;
import com.nemaz.school.messaging.infrastructure.TutorInquiryRows.InquiryRow;
import com.nemaz.school.messaging.infrastructure.TutorInquirySettings;
import com.nemaz.school.moderation.AutomatedFlags;
import com.nemaz.school.moderation.ReasonCodes;
import com.nemaz.school.moderation.TargetTypes;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.realtime.RealtimePublisher;
import com.nemaz.school.tutors.TutorContacts;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Delivers a message of a tutor inquiry after the sending transaction committed (Messaging_Rules R14.10, R9), and keeps the safety
 * counts of R14.7. Idempotent: the first run claims the message ({@code notified_at}); a redelivery does nothing.
 * <ul>
 * <li><b>Doorbell</b> (ids only) to both live members.</li>
 * <li><b>Notification</b> to the other side only while they may take part (a live member; a tutor in good standing), have not blocked
 * the sender, are not reading it and have no unread notification of this inquiry: {@code TUTOR_INQUIRY_RECEIVED} for a new inquiry,
 * {@code TUTOR_INQUIRY_REPLY} for any other message. Generic text: never the message, a name, the subject or the age band.</li>
 * <li><b>Flags to the platform moderation queue</b> (through {@link AutomatedFlags}, at most once per tutor, kind and week): a tutor
 * whose first replies reached {@code tutor_inquiry.flag.minor_first_replies_per_week} parents of children within 7 days, or whose
 * messages to parents of children carried a contact-details notice in {@code tutor_inquiry.flag.contact_notices_per_week} inquiries.</li>
 * </ul>
 */
@Component
class TutorInquiryDelivery {

	private static final Logger log = LoggerFactory.getLogger(TutorInquiryDelivery.class);

	static final String RECEIVED = "TUTOR_INQUIRY_RECEIVED";

	static final String REPLY = "TUTOR_INQUIRY_REPLY";

	private final JdbcClient jdbc;

	private final Eligibility eligibility;

	private final TutorContacts tutors;

	private final NotificationService notifications;

	private final RealtimePublisher publisher;

	private final TutorInquirySettings settings;

	private final AutomatedFlags flags;

	private final Clock clock;

	TutorInquiryDelivery(JdbcClient jdbc, Eligibility eligibility, TutorContacts tutors, NotificationService notifications,
			RealtimePublisher publisher, TutorInquirySettings settings, AutomatedFlags flags, Clock clock) {
		this.jdbc = jdbc;
		this.eligibility = eligibility;
		this.tutors = tutors;
		this.notifications = notifications;
		this.publisher = publisher;
		this.settings = settings;
		this.flags = flags;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(TutorInquiryPosted event) {
		deliver(event);
		if ("FIRST_REPLY".equals(event.kind()) || event.contactNotice()) {
			safety(event);
		}
	}

	/** One delivery; returns the number of notifications created (0 for a redelivery). */
	int deliver(TutorInquiryPosted event) {
		Instant now = this.clock.instant();
		int claimed = this.jdbc.sql("""
				update messages set notified_at = :now where id = :m and notified_at is null and seq is not null and status in ('SENT', 'EDITED')""")
			.param("m", event.messageId())
			.param("now", Timestamp.from(now))
			.update();
		if (claimed == 0) {
			return 0;
		}
		AdvisoryLocks.acquire(this.jdbc, "messaging-delivery:" + event.conversationId());
		InquiryRow inquiry = this.jdbc.sql("select " + TutorInquiryRows.COLUMNS + " from tutor_inquiries ti where ti.id = :id")
			.param("id", event.inquiryId())
			.query((rs, i) -> TutorInquiryRows.inquiry(rs))
			.optional()
			.orElse(null);
		if (inquiry == null) {
			return 0;
		}
		for (UUID member : this.eligibility.tutorInquiryMembers(event.conversationId())) {
			try {
				this.publisher.toUser(member, RealtimePublisher.MESSAGES_QUEUE,
						new Doorbell.Ring("message.created", event.conversationId(), event.messageId(), now));
			}
			catch (RuntimeException ex) {
				log.warn("Doorbell of message {} failed: {}", event.messageId(), ex.getClass().getSimpleName());
			}
		}
		UUID recipient = inquiry.otherOf(event.senderId());
		if (!this.tutors.directoryOpenFor(inquiry.tutorId()) || !this.eligibility.isTutorInquiryMember(event.conversationId(), recipient)
				|| (recipient.equals(inquiry.tutorId()) && !this.tutors.inGoodStanding(recipient))) {
			return 0;
		}
		record Member(Instant mutedUntil, Instant lastReadAt) {
		}
		Member member = this.jdbc.sql("""
				select muted_until, last_read_at from conversation_members where conversation_id = :c and user_id = :u and left_at is null""")
			.param("c", event.conversationId())
			.param("u", recipient)
			.query((rs, i) -> new Member(Rows.instant(rs, "muted_until"), Rows.instant(rs, "last_read_at")))
			.optional()
			.orElse(null);
		boolean blocked = this.jdbc.sql("select exists (select 1 from tutor_inquiry_blocks where blocker_id = :r and blocked_id = :s)")
			.param("r", recipient)
			.param("s", event.senderId())
			.query(Boolean.class)
			.single();
		if (member == null || blocked || (member.mutedUntil() != null && member.mutedUntil().isAfter(now))
				|| (member.lastReadAt() != null && member.lastReadAt().isAfter(now.minus(MessageDelivery.READING_WINDOW)))) {
			return 0;
		}
		String type = "FIRST_MESSAGE".equals(event.kind()) ? RECEIVED : REPLY;
		if (this.notifications.hasUnread(recipient, type, "tutor_inquiry", inquiry.id())) {
			return 0;
		}
		return this.notifications.notify(NotificationRequest.to(type, recipient)
			.source("tutor_inquiry", inquiry.id())
			.path("/tutor-inquiries/" + inquiry.id())
			.data("inquiryId", inquiry.id().toString())
			.build()).size();
	}

	/** The automated flags of R14.7: counts only, at most once per tutor, kind and ISO week. */
	void safety(TutorInquiryPosted event) {
		InquiryRow inquiry = this.jdbc.sql("select " + TutorInquiryRows.COLUMNS + " from tutor_inquiries ti where ti.id = :id")
			.param("id", event.inquiryId())
			.query((rs, i) -> TutorInquiryRows.inquiry(rs))
			.optional()
			.orElse(null);
		if (inquiry == null || !event.senderId().equals(inquiry.tutorId()) || !inquiry.aboutAChild()) {
			return;
		}
		Timestamp since = Timestamp.from(this.clock.instant().minus(Duration.ofDays(7)));
		if ("FIRST_REPLY".equals(event.kind())) {
			int replies = this.jdbc.sql("""
					select count(*) from tutor_inquiries where tutor_id = :t and inquirer_role = 'PARENT' and learner_age_band <> 'ADULT'
					   and first_replied_at > :since""")
				.param("t", inquiry.tutorId())
				.param("since", since)
				.query(Integer.class)
				.single();
			if (replies >= this.settings.flagMinorFirstReplies()) {
				flag(inquiry.tutorId(), "MINOR_FIRST_REPLIES");
			}
		}
		if (event.contactNotice()) {
			int inquiries = this.jdbc.sql("""
					select count(distinct n.inquiry_id) from tutor_inquiry_notices n join tutor_inquiries ti on ti.id = n.inquiry_id
					 where ti.tutor_id = :t and n.sender_role = 'TUTOR' and ti.inquirer_role = 'PARENT' and ti.learner_age_band <> 'ADULT'
					   and n.created_at > :since""")
				.param("t", inquiry.tutorId())
				.param("since", since)
				.query(Integer.class)
				.single();
			if (inquiries >= this.settings.flagContactNotices()) {
				flag(inquiry.tutorId(), "CONTACT_DETAILS");
			}
		}
	}

	private void flag(UUID tutorId, String kind) {
		LocalDate week = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC).with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
		int inserted = this.jdbc.sql("""
				insert into tutor_inquiry_flags (tutor_id, kind, window_start, created_at) values (:t, :k, :w, :now) on conflict do nothing""")
			.param("t", tutorId)
			.param("k", kind)
			.param("w", week)
			.param("now", Timestamp.from(this.clock.instant().truncatedTo(ChronoUnit.MICROS)))
			.update();
		if (inserted > 0) {
			this.flags.flag(TargetTypes.TUTOR_PROFILE, tutorId, ReasonCodes.SAFETY_CONCERN);
		}
	}

}
