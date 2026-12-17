package com.nemaz.school.messaging.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.messaging.infrastructure.TutorInquirySettings;
import com.nemaz.school.moderation.CaseDecided;
import com.nemaz.school.moderation.CaseSuspensionLifted;
import com.nemaz.school.moderation.TargetTypes;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorListingChanged;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What closes tutor inquiries without anybody pressing a button (Messaging_Rules R14.7, R14.8), all idempotent:
 * <ul>
 * <li>{@link #closeInactive}: an inquiry without a message for {@code tutor_inquiry.auto_close_days} (30) closes by itself; both
 * sides are told generically.</li>
 * <li>A tutor who can no longer be contacted for safety reasons ({@link TutorListingChanged} SUSPENDED: a moderation case suspended
 * the listing, or a reviewer suspended the tutor; or ERASED): every open inquiry of theirs closes at once and the families are told
 * generically. A lapsed subscription only makes them read-only.</li>
 * <li>A moderation case about a tutor's message of a tutor conversation that suspended the tutor's account
 * ({@link CaseDecided} SUSPEND_USER) also suspends the listing (a hidden or removed message already did, through the moderation
 * target).</li>
 * </ul>
 */
@Component
public class TutorInquiryMaintenance {

	private final JdbcClient jdbc;

	private final TutorInquiryClosing closing;

	private final TutorInquirySettings settings;

	private final TutorContacts tutors;

	private final Clock clock;

	TutorInquiryMaintenance(JdbcClient jdbc, TutorInquiryClosing closing,
			TutorInquirySettings settings, TutorContacts tutors, Clock clock) {
		this.jdbc = jdbc;
		this.closing = closing;
		this.settings = settings;
		this.tutors = tutors;
		this.clock = clock;
	}

	@Scheduled(cron = "0 */15 * * * *", zone = "UTC")
	@SchedulerLock(name = "messaging.tutor-inquiry-close", lockAtMostFor = "PT10M")
	public Integer closeInactiveJob() {
		return closeInactive();
	}

	/** Closes the live inquiries whose last message is older than the setting; returns how many. */
	@Transactional
	public Integer closeInactive() {
		Timestamp cutoff = Timestamp.from(this.clock.instant().minus(Duration.ofDays(this.settings.autoCloseDays())));
		record Due(UUID id, UUID tutorId, UUID inquirerId) {
		}
		List<Due> due = this.jdbc.sql("""
				select ti.id, ti.tutor_id, ti.inquirer_id from tutor_inquiries ti join conversations c on c.id = ti.conversation_id
				 where ti.status in ('OPEN', 'REPLIED') and coalesce(c.last_message_at, ti.created_at) < :cutoff
				 order by ti.id limit 500""")
			.param("cutoff", cutoff)
			.query((rs, i) -> new Due(rs.getObject("id", UUID.class), rs.getObject("tutor_id", UUID.class),
					rs.getObject("inquirer_id", UUID.class)))
			.list();
		int closed = 0;
		for (Due d : due) {
			if (this.closing.close(d.id(), "INACTIVE", null, List.of(d.tutorId(), d.inquirerId()))) {
				closed++;
			}
		}
		return closed;
	}

	/**
	 * A tutor suspended (by a reviewer or a moderation case) or erased closes every open inquiry of theirs at once; a lapsed or reversed
	 * subscription only makes them read-only (every write re-reads {@code TutorListingStatus}), so paying again lets the families continue.
	 */
	@ApplicationModuleListener
	void on(TutorListingChanged event) {
		if (event.reason() != TutorListingChanged.Reason.SUSPENDED && event.reason() != TutorListingChanged.Reason.ERASED) {
			return;
		}
		record Live(UUID id, UUID inquirerId) {
		}
		List<Live> live = this.jdbc.sql("select id, inquirer_id from tutor_inquiries where tutor_id = :t and status in ('OPEN', 'REPLIED')")
			.param("t", event.tutorId())
			.query((rs, i) -> new Live(rs.getObject("id", UUID.class), rs.getObject("inquirer_id", UUID.class)))
			.list();
		for (Live l : live) {
			this.closing.close(l.id(), "LISTING_SUSPENDED", null, List.of(l.inquirerId()));
		}
	}

	/** The account suspension a case about a tutor's message decided was lifted: the listing suspension of that case is lifted too. */
	@ApplicationModuleListener
	void on(CaseSuspensionLifted event) {
		if (!TargetTypes.MESSAGE.equals(event.targetType())) {
			return;
		}
		this.jdbc.sql("""
				select m.sender_id from messages m join conversation_members cm on cm.id = m.sender_member_id
				 where m.id = :m and m.school_id is null and cm.acting_as = 'TUTOR'""")
			.param("m", event.targetId())
			.query(UUID.class)
			.optional()
			.ifPresent((tutor) -> this.tutors.liftCaseSuspension(tutor, event.caseId()));
	}

	@ApplicationModuleListener
	void on(CaseDecided event) {
		if (!TargetTypes.MESSAGE.equals(event.targetType()) || !"SUSPEND_USER".equals(event.decision())) {
			return;
		}
		this.jdbc.sql("""
				select m.sender_id from messages m join conversation_members cm on cm.id = m.sender_member_id
				 where m.id = :m and m.school_id is null and cm.acting_as = 'TUTOR'""")
			.param("m", event.targetId())
			.query(UUID.class)
			.optional()
			.ifPresent((tutor) -> this.tutors.suspendForCase(tutor, event.caseId()));
	}

}
