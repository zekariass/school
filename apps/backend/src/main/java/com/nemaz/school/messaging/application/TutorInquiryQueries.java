package com.nemaz.school.messaging.application;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.consent.PlatformNotices;
import com.nemaz.school.consent.PlatformNotices.Notice;
import com.nemaz.school.messaging.application.MessagingPolicy.TutorAccess;
import com.nemaz.school.messaging.application.TutorInquiryModels.AgeBand;
import com.nemaz.school.messaging.application.TutorInquiryModels.BlockView;
import com.nemaz.school.messaging.application.TutorInquiryModels.Capabilities;
import com.nemaz.school.messaging.application.TutorInquiryModels.Counterpart;
import com.nemaz.school.messaging.application.TutorInquiryModels.InquirerRole;
import com.nemaz.school.messaging.application.TutorInquiryModels.InquirySummary;
import com.nemaz.school.messaging.application.TutorInquiryModels.InquiryView;
import com.nemaz.school.messaging.application.TutorInquiryModels.MessagePage;
import com.nemaz.school.messaging.application.TutorInquiryModels.MessageView;
import com.nemaz.school.messaging.application.TutorInquiryModels.NoticeView;
import com.nemaz.school.messaging.infrastructure.Eligibility;
import com.nemaz.school.messaging.infrastructure.TutorInquiryRows;
import com.nemaz.school.messaging.infrastructure.TutorInquiryRows.InquiryRow;
import com.nemaz.school.messaging.infrastructure.TutorInquirySettings;
import com.nemaz.school.tutors.TutorContacts;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The reads of the tutor inquiry (Messaging_Rules R14.4, R12): the person's own inquiries (as the adult who asked, or as the tutor who
 * was asked), one inquiry, its messages. Everything is filtered by SQL and the live rules of the tutor branch; a tutor sees the role
 * label, the age band and the subject, never a name or contact details of the family; hidden messages have no body.
 */
@Component
@Transactional(readOnly = true)
public class TutorInquiryQueries {

	static final String CONTACT_NOTICE_KEY = "tutor_inquiry.notice.contact_details";

	private final JdbcClient jdbc;

	private final TutorContacts tutors;

	private final PlatformNotices notices;

	private final TutorInquirySettings settings;

	private final MessageSource messages;

	private final MessagingPolicy policy;

	private final Eligibility eligibility;

	private final Clock clock;

	TutorInquiryQueries(JdbcClient jdbc, TutorContacts tutors, PlatformNotices notices, TutorInquirySettings settings, MessageSource messages,
			MessagingPolicy policy, Eligibility eligibility, Clock clock) {
		this.eligibility = eligibility;
		this.jdbc = jdbc;
		this.tutors = tutors;
		this.notices = notices;
		this.settings = settings;
		this.messages = messages;
		this.policy = policy;
		this.clock = clock;
	}

	private static Locale locale(CurrentUser user) {
		return (user.locale() != null) ? user.locale() : LocaleContextHolder.getLocale();
	}

	private NoticeView familyNotice(CurrentUser user, String country) {
		if (country == null) {
			return null;
		}
		return this.notices.current(Notice.TUTOR_FAMILY_NOTICE, country, locale(user).getLanguage())
			.map((n) -> new NoticeView(n.versionId(), n.versionLabel(), n.languageCode(), n.title(), n.content()))
			.orElse(null);
	}

	/** What the caller may do; a child account has no tutor inquiry at all (the directory's 404). */
	public Capabilities capabilities(CurrentUser user) {
		UUID me = user.userId();
		if (this.tutors.isChildAccount(me)) {
			throw MessagingPolicy.childNotFound();
		}
		boolean tutor = this.tutors.isTutor(me);
		String country = this.tutors.inquirerCountry(me).orElse(null);
		boolean may = !tutor && country != null;
		return new Capabilities(may, tutor, may ? familyNotice(user, country) : null, this.settings.dailyNewPerUser(),
				this.settings.firstMessageMaxChars(), Arrays.asList(AgeBand.values()));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// lists

	private static final String SUMMARY_SELECT = """
			select %s, c.activity_at as c_activity, c.last_message_at as c_last, m.acting_as as m_acting, tu.display_name as tutor_name,
			       (select count(*) from messages mm where mm.conversation_id = c.id and mm.seq > m.last_read_seq and mm.sender_id <> m.user_id
			          and mm.status in ('SENT', 'EDITED')) as unread
			  from tutor_inquiries ti
			  join conversations c on c.id = ti.conversation_id and c.conversation_type = 'TUTOR_INQUIRY'
			  join conversation_members m on m.conversation_id = c.id and m.user_id = :me
			  join users tu on tu.id = ti.tutor_id""".formatted(TutorInquiryRows.COLUMNS);

	private record SummaryRow(InquiryRow inquiry, String acting, String tutorName, int unread, Instant lastMessageAt, Instant activityAt) {
	}

	private static SummaryRow summaryRow(java.sql.ResultSet rs) throws SQLException {
		return new SummaryRow(TutorInquiryRows.inquiry(rs), rs.getString("m_acting"), rs.getString("tutor_name"), rs.getInt("unread"),
				Rows.instant(rs, "c_last"), Rows.instant(rs, "c_activity"));
	}

	/**
	 * The summary as {@code viewer} may see it. The person who was blocked never learns it (R7.1): for them a BLOCKED inquiry is CLOSED
	 * with the side that closed it as the reason (INQUIRER or TUTOR), exactly like a manual close by that side.
	 */
	private static InquirySummary summary(SummaryRow row, UUID viewer) {
		InquiryRow inq = row.inquiry();
		boolean tutorSide = "TUTOR".equals(row.acting());
		boolean blockedByOther = "BLOCKED".equals(inq.status()) && !viewer.equals(inq.closedBy());
		String status = blockedByOther ? "CLOSED" : inq.status();
		String closedReason = blockedByOther ? (inq.tutorId().equals(inq.closedBy()) ? "TUTOR" : "INQUIRER") : inq.closedReason();
		Counterpart counterpart = tutorSide ? new Counterpart(inq.inquirerRole(), null, null)
				: new Counterpart("TUTOR", inq.tutorId(), row.tutorName());
		return new InquirySummary(inq.id(), inq.conversationId(), tutorSide ? "TUTOR" : "INQUIRER", status, closedReason,
				InquirerRole.valueOf(inq.inquirerRole()), AgeBand.valueOf(inq.ageBand()), inq.subjectName(), counterpart, row.unread(),
				row.lastMessageAt(), inq.createdAt());
	}

	/**
	 * The caller's inquiries, most recent activity first, keyset paged: as the adult who asked ({@code role=INQUIRER}), as the tutor
	 * ({@code role=TUTOR}) or both. A tutor who is no longer in good standing sees none of their tutor side; an adult who is no longer
	 * a verified adult none of theirs.
	 */
	public CursorPage<InquirySummary> list(CurrentUser user, String role, String cursor, Integer limit) {
		UUID me = user.userId();
		if (this.tutors.isChildAccount(me)) {
			throw MessagingPolicy.childNotFound();
		}
		if (role != null && !"TUTOR".equals(role) && !"INQUIRER".equals(role)) {
			throw ApiException.badRequest("tutor_inquiry.role_invalid");
		}
		int size = Cursors.clampLimit(limit);
		Instant cursorAt = null;
		UUID cursorId = null;
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				cursorAt = Instant.EPOCH.plus(Long.parseLong(parts.get(0)), ChronoUnit.MICROS);
				cursorId = UUID.fromString(parts.get(1));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		boolean tutorOk = this.tutors.isTutor(me) && this.tutors.inGoodStanding(me);
		// the directory kill switch: an inquiry of a tutor whose country has the directory off is not listed (nor opened)
		List<String> countries = this.jdbc.sql("""
				select distinct tp.country_code from tutor_inquiries ti join tutor_profiles tp on tp.user_id = ti.tutor_id
				 where ti.inquirer_id = :me or ti.tutor_id = :me""")
			.param("me", me)
			.query(String.class)
			.list();
		String[] open = this.tutors.directoryOpenIn(countries).toArray(String[]::new);
		List<SummaryRow> rows = this.jdbc.sql(SUMMARY_SELECT + """

				 where (ti.inquirer_id = :me or ti.tutor_id = :me) and %s
				   and (m.acting_as <> 'TUTOR' or :tutor_ok)
				   and exists (select 1 from tutor_profiles op where op.user_id = ti.tutor_id and trim(op.country_code) = any(cast(:open as text[])))
				   and (cast(:role as text) is null or m.acting_as = :role)
				   and (cast(:cursor_at as timestamptz) is null
				        or (c.activity_at, ti.id) < (cast(:cursor_at as timestamptz), cast(:cursor_id as uuid)))
				 order by c.activity_at desc, ti.id desc limit :n""".formatted(Eligibility.tutorInquiryMember("m")))
			.param("me", me)
			.param("tutor_ok", tutorOk)
			.param("open", open)
			.param("role", role)
			.param("cursor_at", (cursorAt != null) ? Timestamp.from(cursorAt) : null)
			.param("cursor_id", cursorId)
			.param("n", size + 1)
			.param("el_today", LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC))
			.param("el_relationships", this.eligibility.adultRelationships())
			.query((rs, i) -> summaryRow(rs))
			.list();
		boolean more = rows.size() > size;
		List<SummaryRow> page = more ? rows.subList(0, size) : rows;
		String next = more ? Cursors.encode(String.valueOf(ChronoUnit.MICROS.between(Instant.EPOCH, page.getLast().activityAt())),
				page.getLast().inquiry().id().toString()) : null;
		return new CursorPage<>(page.stream().map((r) -> summary(r, me)).toList(), next);
	}

	/** One inquiry as the caller may see it now (the access was checked by the caller). */
	public InquiryView view(CurrentUser user, TutorAccess access) {
		SummaryRow row = this.jdbc.sql(SUMMARY_SELECT + " where ti.id = :id")
			.param("me", user.userId())
			.param("id", access.inquiry().id())
			.query((rs, i) -> summaryRow(rs))
			.single();
		boolean live = access.inquiry().live() && access.conversation().active();
		boolean canPost = live && this.policy.tutorPostRefusal(access) == null;
		String country = this.jdbc.sql("""
				select d.country_code from policy_versions v join policy_documents d on d.id = v.policy_document_id where v.id = :v""")
			.param("v", access.inquiry().noticeVersionId())
			.query((rs, i) -> rs.getString("country_code"))
			.optional()
			.map(String::trim)
			.orElse(null);
		return new InquiryView(summary(row, user.userId()), canPost, live, true, familyNotice(user, country), access.inquiry().contactNoticeCount());
	}

	// ---------------------------------------------------------------------------------------------------------------
	// messages

	private static final String MESSAGE_SELECT = """
			select m.id, m.seq, m.sender_id, m.status, m.body, m.sent_at, cm.acting_as, n.kinds
			  from messages m
			  join conversation_members cm on cm.id = m.sender_member_id
			  left join tutor_inquiry_notices n on n.message_id = m.id
			 where m.conversation_id = :c and m.seq is not null and m.status in ('SENT', 'EDITED', 'HIDDEN')""";

	private record MsgRow(UUID id, long seq, UUID senderId, String status, String body, Instant sentAt, String acting, List<String> kinds) {
	}

	private static MsgRow msgRow(java.sql.ResultSet rs) throws SQLException {
		Array array = rs.getArray("kinds");
		List<String> kinds = new ArrayList<>();
		if (array != null) {
			for (Object o : (Object[]) array.getArray()) {
				kinds.add((String) o);
			}
		}
		return new MsgRow(Rows.uuid(rs, "id"), rs.getLong("seq"), Rows.uuid(rs, "sender_id"), rs.getString("status"), rs.getString("body"),
				Rows.instant(rs, "sent_at"), rs.getString("acting_as"), kinds);
	}

	private MessageView messageView(CurrentUser user, MsgRow row) {
		boolean hidden = "HIDDEN".equals(row.status());
		boolean notice = !row.kinds().isEmpty();
		String text = notice ? this.messages.getMessage(CONTACT_NOTICE_KEY, null, CONTACT_NOTICE_KEY, locale(user)) : null;
		return new MessageView(row.id(), row.senderId().equals(user.userId()), row.acting(), hidden ? null : row.body(),
				hidden ? "HIDDEN" : "SENT", row.sentAt(), notice, row.kinds(), text);
	}

	/** The messages of the inquiry, newest first, keyset paged by sequence. */
	public MessagePage messages(CurrentUser user, TutorAccess access, String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		Long before = null;
		if (cursor != null) {
			try {
				before = Long.parseLong(Cursors.decode(cursor, 1).getFirst());
			}
			catch (NumberFormatException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<MsgRow> rows = this.jdbc.sql(MESSAGE_SELECT + " and (cast(:before as bigint) is null or m.seq < :before) order by m.seq desc limit :n")
			.param("c", access.conversation().id())
			.param("before", before)
			.param("n", size + 1)
			.query((rs, i) -> msgRow(rs))
			.list();
		boolean more = rows.size() > size;
		List<MsgRow> page = more ? rows.subList(0, size) : rows;
		return new MessagePage(page.stream().map((r) -> messageView(user, r)).toList(),
				more ? Cursors.encode(String.valueOf(page.getLast().seq())) : null);
	}

	public MessageView message(CurrentUser user, TutorAccess access, UUID messageId) {
		return this.jdbc.sql(MESSAGE_SELECT + " and m.id = :id")
			.param("c", access.conversation().id())
			.param("id", messageId)
			.query((rs, i) -> msgRow(rs))
			.optional()
			.map((r) -> messageView(user, r))
			.orElseThrow(() -> ApiException.notFound("messaging.message_not_found"));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// blocks

	private static final String BLOCK_SELECT = """
			select b.id, b.via_inquiry_id, b.created_at, b.blocked_id, ti.tutor_id, ti.inquirer_role
			  from tutor_inquiry_blocks b left join tutor_inquiries ti on ti.id = b.via_inquiry_id""";

	private static BlockView blockView(java.sql.ResultSet rs) throws SQLException {
		UUID blocked = Rows.uuid(rs, "blocked_id");
		UUID tutor = Rows.uuid(rs, "tutor_id");
		String role = (tutor == null) ? "PERSON" : (blocked.equals(tutor) ? "TUTOR" : rs.getString("inquirer_role"));
		return new BlockView(Rows.uuid(rs, "id"), Rows.uuid(rs, "via_inquiry_id"), role, Rows.instant(rs, "created_at"));
	}

	/** The caller's own blocks (the other person by role label only), newest first. */
	public List<BlockView> blocks(CurrentUser user) {
		if (this.tutors.isChildAccount(user.userId())) {
			throw MessagingPolicy.childNotFound();
		}
		return this.jdbc.sql(BLOCK_SELECT + " where b.blocker_id = :me order by b.created_at desc, b.id desc limit 200")
			.param("me", user.userId())
			.query((rs, i) -> blockView(rs))
			.list();
	}

	Optional<BlockView> blockOf(UUID blocker, UUID blocked) {
		return this.jdbc.sql(BLOCK_SELECT + " where b.blocker_id = :me and b.blocked_id = :other")
			.param("me", blocker)
			.param("other", blocked)
			.query((rs, i) -> blockView(rs))
			.optional();
	}

}
