package com.nemaz.school.messaging.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.LegalHolds;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.governance.RetentionAction;
import com.nemaz.school.governance.RetentionPolicies;
import com.nemaz.school.governance.RetentionPolicies.RetentionRule;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.moderation.EvidenceCases;
import com.nemaz.school.tutors.TutorContacts;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Data governance of the tutor inquiries (M21a rules; Messaging_Rules R14.8): the inquiry part of the messaging module's hook
 * ({@code MessagingDataSubject}, which adds the school conversations, M21b) and the inquiries' retention purge.
 * <ul>
 * <li><b>Export</b>: the person's inquiries, as the adult who asked or as the tutor (role, age band, subject, status, dates) and
 * the text of the messages THEY sent; never the other side's messages, a name or a notice count.</li>
 * <li><b>Erase</b>: every inquiry the person is a party of goes with its conversation (both sides' messages: a conversation with an
 * erased person means nothing), and their tutor blocks and flags; an inquiry a moderation case still holds as evidence is kept
 * (MODERATION_EVIDENCE) until the case's retention ends. Idempotent.</li>
 * <li><b>Retention</b> (category {@code TUTOR_INQUIRIES_CLOSED}, DELETE, platform default 365 days, a placeholder until counsel
 * confirms it): a closed inquiry is deleted with its conversation after the period, except under a legal hold of either person or
 * a moderation evidence hold; nothing runs while {@code governance.retention.enabled} is off. Counts only in the log.</li>
 * </ul>
 */
@Component
class TutorInquiryDataSubject implements RetentionPurge {

	static final String CATEGORY = "TUTOR_INQUIRIES_CLOSED";

	private static final Logger log = LoggerFactory.getLogger(TutorInquiryDataSubject.class);

	private static final int BATCH = 100;

	private final JdbcClient jdbc;

	private final EvidenceCases evidence;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final TransactionTemplate tx;

	private final Clock clock;

	private final TutorContacts tutors;

	TutorInquiryDataSubject(JdbcClient jdbc, EvidenceCases evidence, RetentionPolicies policies, LegalHolds holds, TransactionTemplate tx,
			Clock clock, TutorContacts tutors) {
		this.tutors = tutors;
		this.jdbc = jdbc;
		this.evidence = evidence;
		this.policies = policies;
		this.holds = holds;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "messaging";
	}

	/** Before the tutors and identity hooks: the inquiries refer to both accounts ({@code MessagingDataSubject} runs at this order). */
	static final int ORDER = -10;

	// ---------------------------------------------------------------------------------------------------------------
	// export

	/** The inquiry part of the messaging module's export (called by {@code MessagingDataSubject}, the module's one hook). */
	ExportSection export(DataSubject subject) {
		UUID me = subject.userId();
		List<Map<String, Object>> inquiries = new ArrayList<>();
		this.jdbc.sql("""
				select ti.id, ti.conversation_id, (ti.tutor_id = :me) as as_tutor, ti.inquirer_role, ti.learner_age_band, ti.subject_name,
				       ti.status, ti.created_at, ti.closed_at
				  from tutor_inquiries ti where ti.inquirer_id = :me or ti.tutor_id = :me order by ti.created_at, ti.id""")
			.param("me", me)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id", UUID.class).toString());
				row.put("myRole", rs.getBoolean("as_tutor") ? "TUTOR" : "INQUIRER");
				row.put("inquirerRole", rs.getString("inquirer_role"));
				row.put("ageBand", rs.getString("learner_age_band"));
				if (rs.getString("subject_name") != null) {
					row.put("subject", rs.getString("subject_name"));
				}
				row.put("status", rs.getString("status"));
				row.put("createdAt", Rows.instant(rs, "created_at").toString());
				Instant closed = Rows.instant(rs, "closed_at");
				if (closed != null) {
					row.put("closedAt", closed.toString());
				}
				row.put("myMessages", this.jdbc.sql("""
						select sent_at, body from messages where conversation_id = :c and sender_id = :me and seq is not null and body is not null
						 order by seq""")
					.param("c", rs.getObject("conversation_id", UUID.class))
					.param("me", me)
					.query((m, j) -> Map.of("sentAt", Rows.instant(m, "sent_at").toString(), "text", m.getString("body")))
					.list());
				inquiries.add(row);
				return 0;
			})
			.list();
		List<String> blocks = this.jdbc.sql("select created_at from tutor_inquiry_blocks where blocker_id = :me order by created_at")
			.param("me", me)
			.query((rs, i) -> Rows.instant(rs, "created_at").toString())
			.list();
		if (inquiries.isEmpty() && blocks.isEmpty()) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("tutorInquiries", inquiries);
		data.put("tutorInquiryBlocksMade", blocks);
		return new ExportSection(module(), data);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// erase

	/** The inquiry part of the messaging module's erasure (called by {@code MessagingDataSubject}, the module's one hook). */
	ErasureResult erase(ErasureContext context) {
		UUID me = context.subjectUserId();
		List<UUID> inquiries = this.jdbc.sql("select id from tutor_inquiries where inquirer_id = :me or tutor_id = :me order by id for update")
			.param("me", me)
			.query(UUID.class)
			.list();
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		List<UUID> removable = new ArrayList<>();
		boolean meHeld = this.tutors.evidenceHeld(me);
		for (UUID inquiry : inquiries) {
			// a family keeps only the conversations bound to a case; a tutor under a case keeps all of theirs
			boolean asTutor = me.equals(this.jdbc.sql("select tutor_id from tutor_inquiries where id = :i").param("i", inquiry).query(UUID.class).single());
			if (heldAsEvidence(inquiry) || (asTutor && meHeld)) {
				kept.add(RetainedReason.MODERATION_EVIDENCE);
			}
			else {
				removable.add(inquiry);
			}
		}
		delete(removable);
		int blocks = this.jdbc.sql("delete from tutor_inquiry_blocks where blocker_id = :me or blocked_id = :me").param("me", me).update();
		int flags = 0;
		if (meHeld) {
			// the automated flags of a tutor under a case are part of its evidence
			kept.add(RetainedReason.MODERATION_EVIDENCE);
		}
		else {
			flags = this.jdbc.sql("delete from tutor_inquiry_flags where tutor_id = :me").param("me", me).update();
		}
		return ErasureResult.of(!inquiries.isEmpty() || blocks > 0 || flags > 0, kept);
	}

	/**
	 * The inquiry itself is evidence: a case about one of its messages is standing, a message of it is hidden by a case that still
	 * exists (a takedown that was not restored), or a case about its tutor's profile is standing. A case resolved without action holds
	 * nothing.
	 */
	private boolean heldAsEvidence(UUID inquiryId) {
		record Facts(UUID tutorId, UUID conversationId) {
		}
		Facts facts = this.jdbc.sql("select tutor_id, conversation_id from tutor_inquiries where id = :i")
			.param("i", inquiryId)
			.query((rs, i) -> new Facts(rs.getObject("tutor_id", UUID.class), rs.getObject("conversation_id", UUID.class)))
			.optional()
			.orElse(null);
		if (facts == null) {
			return false;
		}
		if (this.tutors.profileCaseStanding(facts.tutorId())) {
			return true;
		}
		List<UUID> cases = this.jdbc.sql("select distinct moderation_case_id from messages where conversation_id = :c and moderation_case_id is not null")
			.param("c", facts.conversationId())
			.query(UUID.class)
			.list();
		if (cases.isEmpty()) {
			return false;
		}
		if (!this.evidence.standing(cases).isEmpty()) {
			return true;
		}
		List<UUID> hiddenBy = this.jdbc.sql("""
				select distinct moderation_case_id from messages where conversation_id = :c and moderation_case_id is not null
				   and status = 'HIDDEN' and moderation_hidden_at is not null""")
			.param("c", facts.conversationId())
			.query(UUID.class)
			.list();
		return !hiddenBy.isEmpty() && !this.evidence.stillHeld(hiddenBy).isEmpty();
	}

	/** The tutor of the inquiry is under a case (the tutor's own erasure and the retention wait for it). */
	private boolean tutorHeld(UUID inquiryId) {
		UUID tutor = this.jdbc.sql("select tutor_id from tutor_inquiries where id = :i").param("i", inquiryId).query(UUID.class).optional().orElse(null);
		return tutor != null && this.tutors.evidenceHeld(tutor);
	}

	/** Deletes the inquiries with their conversations, members, messages (with their edits and reads) and notices. */
	private void delete(List<UUID> inquiryIds) {
		if (inquiryIds.isEmpty()) {
			return;
		}
		UUID[] ids = inquiryIds.toArray(UUID[]::new);
		List<UUID> conversations = this.jdbc.sql("select conversation_id from tutor_inquiries where id = any(:ids)")
			.param("ids", ids)
			.query(UUID.class)
			.list();
		UUID[] convs = conversations.toArray(UUID[]::new);
		this.jdbc.sql("update conversation_members set last_read_message_id = null where conversation_id = any(:c)").param("c", convs).update();
		this.jdbc.sql("delete from tutor_inquiries where id = any(:ids)").param("ids", ids).update();
		this.jdbc.sql("delete from messages where conversation_id = any(:c)").param("c", convs).update();
		this.jdbc.sql("delete from conversation_members where conversation_id = any(:c)").param("c", convs).update();
		this.jdbc.sql("delete from conversations where id = any(:c) and conversation_type = 'TUTOR_INQUIRY'").param("c", convs).update();
	}

	// ---------------------------------------------------------------------------------------------------------------
	// retention

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 35 5 * * *", zone = "UTC")
	@SchedulerLock(name = "messaging.retention", lockAtMostFor = "PT30M")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		if (!this.policies.enabled(null)) {
			return 0;
		}
		RetentionRule rule = this.policies.rule(CATEGORY, null).orElse(null);
		if (rule == null) {
			return 0;
		}
		Timestamp cutoff = Timestamp.from(rule.cutoff(this.clock.instant()));
		int total = 0;
		while (true) {
			record Pass(int scanned, int removed) {
			}
			Pass pass = this.tx.execute((status) -> {
				LegalHolds.Snapshot held = this.holds.inForce();
				List<UUID> due = this.jdbc.sql("""
						select id from tutor_inquiries
						 where status in ('CLOSED', 'BLOCKED') and closed_at < :cutoff
						   and not (tutor_id = any(:users)) and not (inquirer_id = any(:users))
						 order by id limit :n for update skip locked""")
					.param("cutoff", cutoff)
					.param("users", held.userArray())
					.param("n", BATCH)
					.query(UUID.class)
					.list();
				List<UUID> removable = due.stream().filter((id) -> !heldAsEvidence(id) && !tutorHeld(id)).toList();
				delete(removable);
				return new Pass(due.size(), removable.size());
			});
			if (pass == null) {
				break;
			}
			total += pass.removed();
			// held inquiries stay in the window: stop when a pass removed nothing or the window is exhausted
			if (pass.scanned() < BATCH || pass.removed() == 0) {
				break;
			}
		}
		if (total > 0) {
			log.info("Retention: {} closed tutor inquiry(ies) removed", total);
		}
		return total;
	}

}
