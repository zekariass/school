package com.nemaz.school.messaging.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.consent.PlatformNotices;
import com.nemaz.school.consent.PlatformNotices.Notice;
import com.nemaz.school.messaging.application.MessagingPolicy.TutorAccess;
import com.nemaz.school.messaging.application.MessagingPolicy.TutorPlan;
import com.nemaz.school.messaging.application.TutorInquiryModels.AgeBand;
import com.nemaz.school.messaging.application.TutorInquiryModels.BlockView;
import com.nemaz.school.messaging.application.TutorInquiryModels.InquirerRole;
import com.nemaz.school.messaging.application.TutorInquiryModels.InquiryView;
import com.nemaz.school.messaging.application.TutorInquiryModels.SendRequest;
import com.nemaz.school.messaging.application.TutorInquiryModels.SendResult;
import com.nemaz.school.messaging.application.TutorInquiryModels.StartRequest;
import com.nemaz.school.messaging.domain.ContactDetection;
import com.nemaz.school.messaging.domain.ContactDetection.Kind;
import com.nemaz.school.messaging.domain.MessageText;
import com.nemaz.school.messaging.infrastructure.TutorInquirySettings;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The writes of the tutor inquiry (Messaging_Rules R14). Every method starts with the tutor branch of {@link MessagingPolicy}: who may
 * start ({@code planTutorInquiry}), who may use a conversation now ({@code tutorAccess}) and who may write
 * ({@code tutorPostRefusal}); nothing is trusted from a stored membership.
 * <ul>
 * <li><b>Start</b> (verified adults only, never a child, never a tutor): one conversation of exactly two people, no school; the first
 * message is plain text, at most {@code tutor_inquiry.first_message_max_chars} (1,000), without links or attachments; the family
 * notice version the adult was shown must be the one in force (it is recorded). Limits read from the platform settings on every call,
 * counted in the database over rolling windows under per-person and per-tutor locks: new inquiries a day per person, live inquiries
 * per tutor and person, new people a week per tutor. Idempotent by {@code clientRequestId}.</li>
 * <li><b>Send</b>: text only (R8 length and rate limits); a message that looks like a phone number, an e-mail address, a link or a
 * payment request is delivered with a safety notice to both sides and counted ({@code tutor_inquiry_notices}, kinds only).</li>
 * <li><b>Close, block</b>: either side; the conversation becomes read-only, the other side gets a generic notice.</li>
 * </ul>
 * No text ever reaches an audit row, an event, a notification or a log.
 */
@Service
public class TutorInquiryService {

	private final JdbcClient jdbc;

	private final MessagingPolicy policy;

	private final TutorInquirySettings settings;

	private final PlatformNotices notices;

	private final TutorInquiryQueries queries;

	private final TutorInquiryClosing closing;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	TutorInquiryService(JdbcClient jdbc, MessagingPolicy policy, TutorInquirySettings settings, PlatformNotices notices,
			TutorInquiryQueries queries, TutorInquiryClosing closing, RateLimiter limiter, AuditLog audit, ApplicationEventPublisher events,
			Clock clock) {
		this.jdbc = jdbc;
		this.policy = policy;
		this.settings = settings;
		this.notices = notices;
		this.queries = queries;
		this.closing = closing;
		this.limiter = limiter;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
	}

	private Instant now() {
		return this.clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	public record Started(InquiryView view, boolean created) {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// start

	@Transactional
	public Started start(CurrentUser user, StartRequest r) {
		UUID me = user.userId();
		TutorPlan plan = this.policy.planTutorInquiry(user, r.tutorId());
		if ((r.inquirerRole() == InquirerRole.LEARNER) != (r.ageBand() == AgeBand.ADULT)) {
			throw ApiException.badRequest("tutor_inquiry.age_band_invalid");
		}
		String subject = subject(r.subjectName(), plan.subjects());
		String body = MessageText.clean(r.body());
		if (body.isEmpty()) {
			throw ApiException.badRequest("messaging.message_empty");
		}
		int max = this.settings.firstMessageMaxChars();
		if (MessageText.length(body) > max) {
			throw ApiException.badRequest("tutor_inquiry.first_message_too_long", max);
		}
		Set<Kind> kinds = ContactDetection.detect(body);
		if (kinds.contains(Kind.LINK) && !this.settings.firstMessageLinksAllowed()) {
			throw ApiException.badRequest("tutor_inquiry.links_not_allowed");
		}
		Started earlier = repeat(user, r);
		if (earlier != null) {
			return earlier;
		}
		if (!this.notices.isCurrent(Notice.TUTOR_FAMILY_NOTICE, plan.countryCode(), r.familyNoticeVersionId())) {
			throw ApiException.conflict("tutor_inquiry.notice_required");
		}
		// serialize the counts: one person's inquiries, and one tutor's new people (a tutor never starts, so no lock cycle)
		AdvisoryLocks.acquire(this.jdbc, "tutor-inquiry:inquirer:" + me);
		AdvisoryLocks.acquire(this.jdbc, "tutor-inquiry:tutor:" + plan.tutorId());
		earlier = repeat(user, r);
		if (earlier != null) {
			return earlier;
		}
		Instant now = now();
		requireLimits(me, plan.tutorId(), now);

		UUID conversationId = Ids.newId();
		this.jdbc.sql("""
				insert into conversations (id, conversation_type, school_id, created_by, status, last_message_at, activity_at, created_at, updated_at)
				values (:id, 'TUTOR_INQUIRY', null, :me, 'ACTIVE', :now, :now, :now, :now)""")
			.param("id", conversationId)
			.param("me", me)
			.param("now", Timestamp.from(now))
			.update();
		UUID inquirerMember = Ids.newId();
		insertMember(inquirerMember, conversationId, me, "INQUIRER", now);
		insertMember(Ids.newId(), conversationId, plan.tutorId(), "TUTOR", now);
		UUID inquiryId = Ids.newId();
		this.jdbc.sql("""
				insert into tutor_inquiries (id, tutor_id, inquirer_id, inquirer_role, learner_age_band, subject_name, conversation_id,
				                             family_notice_version_id, client_request_id, created_at, updated_at)
				values (:id, :tutor, :me, :role, :band, :subject, :conv, :notice, :client, :now, :now)""")
			.param("id", inquiryId)
			.param("tutor", plan.tutorId())
			.param("me", me)
			.param("role", r.inquirerRole().name())
			.param("band", r.ageBand().name())
			.param("subject", subject)
			.param("conv", conversationId)
			.param("notice", r.familyNoticeVersionId())
			.param("client", r.clientRequestId())
			.param("now", Timestamp.from(now))
			.update();
		this.notices.accept(me, Notice.TUTOR_FAMILY_NOTICE, plan.countryCode(), r.familyNoticeVersionId());
		UUID messageId = insertMessage(conversationId, me, inquirerMember, body, r.clientRequestId(), now);
		if (messageId == null) {
			// the client id was already used for a message elsewhere: nothing of this request stays
			throw ApiException.conflict("messaging.client_message_id_reused");
		}
		recordNotice(inquiryId, messageId, "INQUIRER", kinds);
		this.audit.record(AuditEntry.of("tutor_inquiry.create", AuditOutcome.SUCCESS)
			.target("tutor_inquiry", inquiryId)
			.metadata("tutorId", plan.tutorId().toString())
			.metadata("inquirerRole", r.inquirerRole().name())
			.metadata("ageBand", r.ageBand().name())
			.metadata("noticeKinds", kinds.isEmpty() ? null : kinds.stream().map(Enum::name).sorted().toList()));
		this.events.publishEvent(new TutorInquiryPosted(messageId, inquiryId, conversationId, me, "FIRST_MESSAGE", !kinds.isEmpty()));
		return new Started(this.queries.view(user, this.policy.tutorAccess(user, inquiryId)), true);
	}

	/** The same start request again (same {@code clientRequestId}): the inquiry it made, while the caller may still use it. */
	private Started repeat(CurrentUser user, StartRequest r) {
		record Earlier(UUID id, UUID tutorId) {
		}
		Earlier earlier = this.jdbc.sql("select id, tutor_id from tutor_inquiries where inquirer_id = :me and client_request_id = :c")
			.param("me", user.userId())
			.param("c", r.clientRequestId())
			.query((rs, i) -> new Earlier(rs.getObject("id", UUID.class), rs.getObject("tutor_id", UUID.class)))
			.optional()
			.orElse(null);
		if (earlier == null) {
			return null;
		}
		if (!earlier.tutorId().equals(r.tutorId())) {
			throw ApiException.conflict("messaging.client_message_id_reused");
		}
		return new Started(this.queries.view(user, this.policy.tutorAccess(user, earlier.id())), false);
	}

	private static String subject(String raw, List<String> offered) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String wanted = MessageText.clean(raw).toLowerCase(Locale.ROOT);
		return offered.stream()
			.filter((s) -> s.toLowerCase(Locale.ROOT).equals(wanted))
			.findFirst()
			.orElseThrow(() -> ApiException.badRequest("tutor_inquiry.subject_invalid"));
	}

	/** The limits of R14.5, read from the platform settings now, counted in the database over rolling windows. */
	private void requireLimits(UUID me, UUID tutorId, Instant now) {
		int live = this.jdbc.sql("select count(*) from tutor_inquiries where tutor_id = :t and inquirer_id = :me and status in ('OPEN', 'REPLIED')")
			.param("t", tutorId)
			.param("me", me)
			.query(Integer.class)
			.single();
		if (live >= this.settings.livePerTutorAndUser()) {
			throw ApiException.conflict("tutor_inquiry.already_open");
		}
		Instant dayStart = now.minus(Duration.ofDays(1));
		List<Instant> today = this.jdbc.sql("""
				select created_at from tutor_inquiries where inquirer_id = :me and created_at > :since order by created_at""")
			.param("me", me)
			.param("since", Timestamp.from(dayStart))
			.query((rs, i) -> rs.getTimestamp("created_at").toInstant())
			.list();
		int daily = this.settings.dailyNewPerUser();
		if (today.size() >= daily) {
			Instant frees = today.get(today.size() - daily).plus(Duration.ofDays(1));
			throw ApiException.tooManyRequests("tutor_inquiry.daily_limit", Math.max(1, Duration.between(now, frees).toSeconds()));
		}
		boolean known = this.jdbc.sql("""
				select exists (select 1 from tutor_inquiries where tutor_id = :t and inquirer_id = :me and created_at > :since)""")
			.param("t", tutorId)
			.param("me", me)
			.param("since", Timestamp.from(now.minus(Duration.ofDays(7))))
			.query(Boolean.class)
			.single();
		if (!known) {
			int people = this.jdbc.sql("select count(distinct inquirer_id) from tutor_inquiries where tutor_id = :t and created_at > :since")
				.param("t", tutorId)
				.param("since", Timestamp.from(now.minus(Duration.ofDays(7))))
				.query(Integer.class)
				.single();
			if (people >= this.settings.weeklyNewPeoplePerTutor()) {
				// the tutor's weekly cap is not the family's business: the generic refusal of R14.3
				throw MessagingPolicy.notAllowed();
			}
		}
	}

	private void insertMember(UUID id, UUID conversationId, UUID userId, String actingAs, Instant now) {
		this.jdbc.sql("""
				insert into conversation_members (id, conversation_id, school_id, user_id, member_role, acting_as, joined_at)
				values (:id, :c, null, :u, 'MEMBER', :acting, :now)""")
			.param("id", id)
			.param("c", conversationId)
			.param("u", userId)
			.param("acting", actingAs)
			.param("now", Timestamp.from(now))
			.update();
	}

	private UUID insertMessage(UUID conversationId, UUID senderId, UUID senderMemberId, String body, UUID clientMessageId, Instant now) {
		UUID id = Ids.newId();
		int inserted = this.jdbc.sql("""
				insert into messages (id, conversation_id, school_id, sender_id, sender_member_id, message_type, body, client_message_id,
				                      status, seq, sent_at, created_at)
				values (:id, :c, null, :u, :m, 'TEXT', :body, :client, 'SENT', nextval('message_seq'), :now, :now)
				on conflict (sender_id, client_message_id) do nothing""")
			.param("id", id)
			.param("c", conversationId)
			.param("u", senderId)
			.param("m", senderMemberId)
			.param("body", body)
			.param("client", clientMessageId)
			.param("now", Timestamp.from(now))
			.update();
		return (inserted == 0) ? null : id;
	}

	private void recordNotice(UUID inquiryId, UUID messageId, String senderRole, Set<Kind> kinds) {
		if (kinds.isEmpty() || messageId == null) {
			return;
		}
		this.jdbc.sql("""
				insert into tutor_inquiry_notices (message_id, inquiry_id, sender_role, kinds, created_at)
				values (:m, :i, :role, cast(:kinds as text[]), :now) on conflict do nothing""")
			.param("m", messageId)
			.param("i", inquiryId)
			.param("role", senderRole)
			.param("kinds", "{" + String.join(",", kinds.stream().map(Enum::name).sorted().toList()) + "}")
			.param("now", Timestamp.from(now()))
			.update();
		this.jdbc.sql("update tutor_inquiries set contact_notice_count = contact_notice_count + 1 where id = :i")
			.param("i", inquiryId)
			.update();
	}

	// ---------------------------------------------------------------------------------------------------------------
	// send

	@Transactional
	public SendResult send(CurrentUser user, UUID inquiryId, SendRequest r) {
		TutorAccess access = this.policy.tutorAccess(user, inquiryId);
		ApiException refusal = this.policy.tutorPostRefusal(access);
		if (refusal != null) {
			throw refusal;
		}
		UUID me = user.userId();
		UUID conversationId = access.conversation().id();
		UUID existing = existing(me, r.clientMessageId(), conversationId);
		if (existing != null) {
			return new SendResult(this.queries.message(user, access, existing), false);
		}
		String body = MessageText.clean(r.body());
		if (body.isEmpty()) {
			throw ApiException.badRequest("messaging.message_empty");
		}
		if (MessageText.length(body) > MessageText.MAX_LENGTH) {
			throw ApiException.badRequest("messaging.message_too_long", MessageText.MAX_LENGTH);
		}
		// R8.3 for adults (both sides of a tutor conversation are adults)
		this.limiter.consume("messaging-send-minute", me.toString(), MessageService.ADULT_PER_MINUTE, Duration.ofMinutes(1),
				"messaging.rate_limited", RateLimiter.FailureMode.OPEN);
		this.limiter.consume("messaging-send-hour", me.toString(), MessageService.ADULT_PER_HOUR, Duration.ofHours(1),
				"messaging.rate_limited", RateLimiter.FailureMode.OPEN);
		Instant now = now();
		UUID messageId = insertMessage(conversationId, me, access.member().id(), body, r.clientMessageId(), now);
		if (messageId == null) {
			UUID winner = existing(me, r.clientMessageId(), conversationId);
			if (winner == null) {
				throw ApiException.conflict("messaging.client_message_id_reused");
			}
			return new SendResult(this.queries.message(user, access, winner), false);
		}
		Set<Kind> kinds = ContactDetection.detect(body);
		recordNotice(inquiryId, messageId, access.tutorSide() ? "TUTOR" : "INQUIRER", kinds);
		boolean firstReply = false;
		if (access.tutorSide()) {
			firstReply = this.jdbc.sql("""
					update tutor_inquiries set status = 'REPLIED', first_replied_at = :now, updated_at = :now
					 where id = :i and status = 'OPEN'""")
				.param("now", Timestamp.from(now))
				.param("i", inquiryId)
				.update() > 0;
		}
		this.jdbc.sql("update conversations set last_message_at = :now, activity_at = :now where id = :c")
			.param("now", Timestamp.from(now))
			.param("c", conversationId)
			.update();
		this.events.publishEvent(new TutorInquiryPosted(messageId, inquiryId, conversationId, me, firstReply ? "FIRST_REPLY" : "MESSAGE",
				!kinds.isEmpty()));
		return new SendResult(this.queries.message(user, access, messageId), true);
	}

	private UUID existing(UUID senderId, UUID clientMessageId, UUID conversationId) {
		if (clientMessageId == null) {
			throw ApiException.badRequest("messaging.client_message_id_required");
		}
		record Row(UUID id, UUID conversationId) {
		}
		Row row = this.jdbc.sql("select id, conversation_id from messages where sender_id = :u and client_message_id = :c")
			.param("u", senderId)
			.param("c", clientMessageId)
			.query((rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getObject("conversation_id", UUID.class)))
			.optional()
			.orElse(null);
		if (row == null) {
			return null;
		}
		if (!row.conversationId().equals(conversationId)) {
			throw ApiException.conflict("messaging.client_message_id_reused");
		}
		return row.id();
	}

	// ---------------------------------------------------------------------------------------------------------------
	// read state, close, block

	@Transactional
	public void markRead(CurrentUser user, UUID inquiryId) {
		TutorAccess access = this.policy.tutorAccess(user, inquiryId);
		this.jdbc.sql("""
				update conversation_members set last_read_seq = greatest(last_read_seq,
				       coalesce((select max(seq) from messages where conversation_id = :c and seq is not null), 0)), last_read_at = :now
				 where id = :m""")
			.param("c", access.conversation().id())
			.param("now", Timestamp.from(now()))
			.param("m", access.member().id())
			.update();
	}

	/** Either side closes the inquiry (R14.8): read-only for both from now on. Closing a closed inquiry changes nothing. */
	@Transactional
	public InquiryView close(CurrentUser user, UUID inquiryId) {
		TutorAccess access = this.policy.tutorAccess(user, inquiryId);
		this.closing.close(inquiryId, access.tutorSide() ? "TUTOR" : "INQUIRER", user.userId(), List.of(access.otherUserId()));
		return this.queries.view(user, this.policy.tutorAccess(user, inquiryId));
	}

	/**
	 * Either side blocks the other (R14.7, R7): the inquiry closes (BLOCKED), the blocked person can never contact this tutor again
	 * (or be answered), and is told only that the inquiry was closed. Blocking again changes nothing.
	 */
	@Transactional
	public BlockView block(CurrentUser user, UUID inquiryId) {
		TutorAccess access = this.policy.tutorAccess(user, inquiryId);
		UUID me = user.userId();
		UUID other = access.otherUserId();
		this.jdbc.sql("""
				insert into tutor_inquiry_blocks (id, blocker_id, blocked_id, via_inquiry_id, created_at)
				values (:id, :me, :other, :inq, :now) on conflict (blocker_id, blocked_id) do nothing""")
			.param("id", Ids.newId())
			.param("me", me)
			.param("other", other)
			.param("inq", inquiryId)
			.param("now", Timestamp.from(now()))
			.update();
		this.audit.record(AuditEntry.of("tutor_inquiry.block", AuditOutcome.SUCCESS)
			.target("tutor_inquiry", inquiryId)
			.metadata("side", access.tutorSide() ? "TUTOR" : "INQUIRER"));
		this.closing.close(inquiryId, "BLOCKED", me, List.of(other));
		return this.queries.blockOf(me, other).orElseThrow(MessagingPolicy::tutorInquiryNotFound);
	}

	@Transactional
	public void unblock(CurrentUser user, UUID blockId) {
		int removed = this.jdbc.sql("delete from tutor_inquiry_blocks where id = :id and blocker_id = :me")
			.param("id", blockId)
			.param("me", user.userId())
			.update();
		if (removed == 0) {
			throw ApiException.notFound("tutor_inquiry.block_not_found");
		}
		this.audit.record(AuditEntry.of("tutor_inquiry.unblock", AuditOutcome.SUCCESS).target("tutor_inquiry_block", blockId));
	}

}
