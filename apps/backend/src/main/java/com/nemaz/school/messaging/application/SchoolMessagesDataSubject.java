package com.nemaz.school.messaging.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.media.MediaService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The school-conversation part of the messaging module's hook (M21b; docs/Messaging_Rules.md). The tutor inquiries (conversations
 * without a school) are {@link TutorInquiryDataSubject}'s. A conversation belongs to its members, so the person's data in it is
 * what <i>they</i> wrote and did, never what others wrote.
 * <ul>
 * <li><b>Export</b>: the messages they sent (text, kind, time; not edits' older versions, not other people's messages, not "who
 * read"), the conversations they are or were a member of (type, title, their role and how they took part, dates; never the
 * other members), the reactions they gave, the message reports they filed (reason and their words), and how many people
 * they blocked (a count: members are never named by user id).</li>
 * <li><b>Erasure:</b> their messages become the same tombstone as when a person deletes a message (no text, status DELETED), their
 * earlier versions and attachments are removed (files discarded), their reactions, read marks and block list are deleted, they
 * leave every conversation (the rows stay, with a leaving date), and cached translations of their text go. <b>A message a
 * moderation case holds</b> is tombstoned but its original text stays in its edit history as evidence
 * ({@link RetainedReason#MODERATION_EVIDENCE}, as when a person deletes a reported message); <b>an adult's words in a safeguarded
 * conversation</b> (an adult and a student) stay exactly as sent ({@link RetainedReason#SAFEGUARDING_RECORD}: what a student's
 * guardians saw and what a reviewer may read is never rewritten, R8); the reports they filed stay with their case
 * ({@code MODERATION_EVIDENCE}). The other people's messages about a child in a guardian-teacher conversation stay (free text of
 * other adults: Not done, as-built M21b). Conversations of a school under a legal hold keep every row. Idempotent.</li>
 * </ul>
 */
@Component
class SchoolMessagesDataSubject {

	private static final int EXPORT_LIMIT = 5000;

	private final JdbcClient jdbc;

	private final MediaService media;

	private final Clock clock;

	SchoolMessagesDataSubject(JdbcClient jdbc, MediaService media, Clock clock) {
		this.jdbc = jdbc;
		this.media = media;
		this.clock = clock;
	}

	Map<String, Object> export(DataSubject subject) {
		UUID u = subject.userId();
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "messagesSent", ExportRows.list(this.jdbc, """
				select m.conversation_id, m.school_id, m.message_type, m.body, m.sent_at, m.status from messages m
				where m.sender_id = :u and m.school_id is not null and m.status in ('SENT', 'EDITED') and m.body is not null
				order by m.sent_at, m.id limit\s""" + EXPORT_LIMIT, "u", u));
		ExportRows.putIfAny(data, "conversations", ExportRows.list(this.jdbc, """
				select c.id as conversation_id, c.school_id, c.conversation_type, c.title, m.member_role, m.acting_as, m.joined_at,
				       m.left_at, m.left_reason
				from conversation_members m join conversations c on c.id = m.conversation_id and c.school_id = m.school_id
				where m.user_id = :u and c.school_id is not null order by m.joined_at, m.id""", "u", u));
		ExportRows.putIfAny(data, "reactionsGiven", ExportRows.list(this.jdbc, """
				select r.message_id, r.emoji, r.created_at from message_reactions r join messages m on m.id = r.message_id
				where r.user_id = :u and m.school_id is not null order by r.created_at limit\s""" + EXPORT_LIMIT, "u", u));
		ExportRows.putIfAny(data, "reportsFiled", ExportRows.list(this.jdbc, """
				select message_id, reason, note, status, created_at from message_reports where reporter_id = :u order by created_at, id""",
				"u", u));
		Long blocks = this.jdbc.sql("select count(*) from user_blocks where blocker_id = :u").param("u", u).query(Long.class).single();
		if (blocks > 0) {
			data.put("peopleBlocked", blocks);
		}
		return data;
	}

	ErasureResult erase(ErasureContext context) {
		UUID u = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = false;
		Timestamp now = Timestamp.from(this.clock.instant());

		// the messages: the ones that may be tombstoned (not an adult's words in a safeguarded conversation)
		List<UUID> mine = this.jdbc.sql("""
				select m.id from messages m join conversations c on c.id = m.conversation_id and c.school_id = m.school_id
				join conversation_members cm on cm.id = m.sender_member_id
				where m.sender_id = :u and m.school_id is not null and not (m.school_id = any(:held)) and m.status <> 'DELETED'
				  and not (c.safeguarded and cm.acting_as <> 'STUDENT')
				order by m.id""")
			.param("u", u)
			.param("held", held)
			.query(UUID.class)
			.list();
		for (UUID message : mine) {
			boolean heldByCase = this.jdbc.sql("select moderation_case_id is not null from messages where id = :m")
				.param("m", message)
				.query(Boolean.class)
				.single();
			if (heldByCase) {
				// the original text is kept in the edit history (evidence), the message reads as deleted
				this.jdbc.sql("""
						insert into message_edits (id, message_id, kind, body, edited_by, edited_at)
						select :id, id, 'DELETE', body, :u, :now from messages where id = :m and body is not null""")
					.param("id", Ids.newId())
					.param("m", message)
					.param("u", u)
					.param("now", now)
					.update();
			}
			else {
				this.jdbc.sql("delete from message_edits where message_id = :m").param("m", message).update();
				this.jdbc.sql("delete from content_translations where source_type = 'MESSAGE' and source_id = :m").param("m", message).update();
			}
			this.jdbc.sql("""
					update messages set body = null, body_language_code = null, status = 'DELETED', deleted_at = coalesce(deleted_at, :now)
					where id = :m""")
				.param("m", message)
				.param("now", now)
				.update();
			if (!heldByCase) {
				List<UUID> files = this.jdbc.sql("delete from message_attachments where message_id = :m returning media_id")
					.param("m", message)
					.query(UUID.class)
					.list();
				files.forEach(this.media::discard);
			}
			any = true;
		}
		// reactions, read marks, blocks; the membership ends
		any |= this.jdbc.sql("delete from message_reactions r using messages m where m.id = r.message_id and r.user_id = :u and not (m.school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from message_reads r using messages m where m.id = r.message_id and r.user_id = :u and not (m.school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from user_blocks where blocker_id = :u and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				update conversation_members set left_at = :now, left_reason = 'LEFT'
				where user_id = :u and left_at is null and school_id is not null and not (school_id = any(:held))""")
			.param("u", u)
			.param("now", now)
			.param("held", held)
			.update() > 0;

		if (this.jdbc.sql("""
				select exists (select 1 from messages m join conversations c on c.id = m.conversation_id and c.school_id = m.school_id
				               join conversation_members cm on cm.id = m.sender_member_id
				               where m.sender_id = :u and m.status <> 'DELETED' and c.safeguarded and cm.acting_as <> 'STUDENT')""")
			.param("u", u)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.SAFEGUARDING_RECORD);
		}
		if (this.jdbc.sql("""
				select exists (select 1 from messages where sender_id = :u and moderation_case_id is not null)
				    or exists (select 1 from message_reports where reporter_id = :u)""")
			.param("u", u)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.MODERATION_EVIDENCE);
		}
		if (held.length > 0 && this.jdbc.sql("""
				select exists (select 1 from messages where sender_id = :u and school_id = any(:held) and status <> 'DELETED')
				    or exists (select 1 from conversation_members where user_id = :u and school_id = any(:held) and left_at is null)""")
			.param("u", u)
			.param("held", held)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		if (!any && !kept.isEmpty()) {
			return ErasureResult.retained(kept);
		}
		return ErasureResult.of(any, kept);
	}

}
