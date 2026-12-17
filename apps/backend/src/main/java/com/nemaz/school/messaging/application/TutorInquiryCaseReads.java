package com.nemaz.school.messaging.application;

import java.sql.Array;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.messaging.application.TutorInquiryModels.AgeBand;
import com.nemaz.school.messaging.application.TutorInquiryModels.CaseReadMessage;
import com.nemaz.school.messaging.application.TutorInquiryModels.CaseReadPage;
import com.nemaz.school.messaging.application.TutorInquiryModels.CaseReadRequest;
import com.nemaz.school.messaging.application.TutorInquiryModels.InquirerRole;
import com.nemaz.school.messaging.domain.MessageText;
import com.nemaz.school.messaging.infrastructure.TutorInquiryRows.InquiryRow;
import com.nemaz.school.moderation.CaseBoundReads;
import com.nemaz.school.moderation.CaseBoundReads.OpenCase;
import com.nemaz.school.moderation.TargetTypes;
import com.nemaz.school.system.RateLimiter;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>The only way anybody outside a tutor conversation reads it</b> (Messaging_Rules R14.9): a platform moderator
 * ({@code platform.moderation.manage}, checked by the controller) through an OPEN moderation case they may work (their queue, not
 * conflicted) whose target is a message of this very conversation or the profile of its tutor, with a reason of 10 to 300 characters,
 * at most 30 reads an hour (fails closed), every read audited ({@code tutor_inquiry.case_read}: reviewer, case, conversation,
 * reason, count; never text). There is no general review: no school role, no school reviewer and no safeguarding lead of a school can
 * reach it, and anything else is the same 404 as an unknown conversation.
 */
@Service
public class TutorInquiryCaseReads {

	static final int READS_PER_HOUR = 30;

	private final JdbcClient jdbc;

	private final MessagingPolicy policy;

	private final CaseBoundReads cases;

	private final RateLimiter limiter;

	private final AuditLog audit;

	TutorInquiryCaseReads(JdbcClient jdbc, MessagingPolicy policy, CaseBoundReads cases, RateLimiter limiter, AuditLog audit) {
		this.jdbc = jdbc;
		this.policy = policy;
		this.cases = cases;
		this.limiter = limiter;
		this.audit = audit;
	}

	@Transactional
	public CaseReadPage read(CurrentUser user, UUID conversationId, CaseReadRequest r) {
		String reason = (r.reason() == null) ? "" : MessageText.clean(r.reason());
		if (reason.length() < 10) {
			throw ApiException.badRequest("messaging.review_reason_required");
		}
		if (reason.length() > 300) {
			throw ApiException.badRequest("messaging.reason_too_long");
		}
		InquiryRow inquiry = this.policy.inquiryOfConversation(conversationId).orElseThrow(MessagingPolicy::tutorInquiryNotFound);
		OpenCase open = this.cases.workableOpenCase(user, r.caseId()).orElseThrow(MessagingPolicy::tutorInquiryNotFound);
		if (!boundTo(open, inquiry)) {
			throw MessagingPolicy.tutorInquiryNotFound();
		}
		this.limiter.consume("tutor-inquiry-case-read", user.userId().toString(), READS_PER_HOUR, Duration.ofHours(1),
				"messaging.review_rate_limited", RateLimiter.FailureMode.CLOSED);
		int size = Cursors.clampLimit(r.limit());
		Long before = null;
		if (r.cursor() != null) {
			try {
				before = Long.parseLong(Cursors.decode(r.cursor(), 1).getFirst());
			}
			catch (NumberFormatException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		record Row(long seq, CaseReadMessage message) {
		}
		List<Row> rows = this.jdbc.sql("""
				select m.id, m.seq, m.sender_id, cm.acting_as, m.status, m.body, m.sent_at, n.kinds,
				       (select e.body from message_edits e where e.message_id = m.id and e.kind = 'DELETE' order by e.edited_at limit 1) as deleted_body
				  from messages m join conversation_members cm on cm.id = m.sender_member_id
				  left join tutor_inquiry_notices n on n.message_id = m.id
				 where m.conversation_id = :c and m.seq is not null and (cast(:before as bigint) is null or m.seq < :before)
				 order by m.seq desc limit :n""")
			.param("c", conversationId)
			.param("before", before)
			.param("n", size + 1)
			.query((rs, i) -> {
				Array array = rs.getArray("kinds");
				List<String> kinds = new ArrayList<>();
				if (array != null) {
					for (Object o : (Object[]) array.getArray()) {
						kinds.add((String) o);
					}
				}
				String body = rs.getString("body");
				if (body == null) {
					body = rs.getString("deleted_body");
				}
				return new Row(rs.getLong("seq"), new CaseReadMessage(Rows.uuid(rs, "id"), Rows.uuid(rs, "sender_id"), rs.getString("acting_as"),
						rs.getString("status"), body, Rows.instant(rs, "sent_at"), kinds));
			})
			.list();
		boolean more = rows.size() > size;
		List<Row> page = more ? rows.subList(0, size) : rows;
		this.audit.record(AuditEntry.of("tutor_inquiry.case_read", AuditOutcome.SUCCESS)
			.target("conversation", conversationId)
			.metadata("reviewerId", user.userId().toString())
			.metadata("caseId", open.caseId().toString())
			.metadata("reason", reason)
			.metadata("messages", page.size())
			.metadata("firstPage", r.cursor() == null));
		return new CaseReadPage(inquiry.id(), inquiry.tutorId(), inquiry.inquirerId(), InquirerRole.valueOf(inquiry.inquirerRole()),
				AgeBand.valueOf(inquiry.ageBand()), inquiry.status(), page.stream().map(Row::message).toList(),
				more ? Cursors.encode(String.valueOf(page.getLast().seq())) : null);
	}

	/** The case is about a message of this conversation, or about the profile of its tutor. */
	private boolean boundTo(OpenCase open, InquiryRow inquiry) {
		if (open.schoolId() != null || !"PLATFORM".equals(open.queue())) {
			return false;
		}
		if (TargetTypes.TUTOR_PROFILE.equals(open.targetType())) {
			return open.targetId().equals(inquiry.tutorId());
		}
		if (TargetTypes.MESSAGE.equals(open.targetType())) {
			return this.jdbc.sql("select exists (select 1 from messages where id = :m and conversation_id = :c)")
				.param("m", open.targetId())
				.param("c", inquiry.conversationId())
				.query(Boolean.class)
				.single();
		}
		return false;
	}

}
