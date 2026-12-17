package com.nemaz.school.communications.application;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The communications module's data-subject hook (M21b). The module holds the announcements a staff member wrote (plain text), the
 * snapshot of who received each (one row per recipient with the delivery state of the optional channels), who read or acknowledged
 * it, the opt-outs of the optional channels, and the numbers that must not receive an SMS.
 * <ul>
 * <li><b>Export</b>, the person's own data only: the announcements they wrote (title, text, type, status, times); the
 * announcements they received (which one, as what role, when it was resolved, notified, and the e-mail and SMS state; never the
 * provider's reference, never the child they were reached through); when they read and acknowledged each; their channel opt-outs
 * and whether their phone number is on the SMS stop list. Never another recipient or the audience list.</li>
 * <li><b>Erasure:</b> their recipient rows, read and acknowledgement rows and personal audience entries are deleted, their channel
 * opt-outs deleted. <b>The stop list keeps the number</b> ({@link RetainedReason#LEGAL_RECORD}): a number that asked not to receive
 * SMS must keep not receiving it, whoever owns it next; the list holds the number and its source, no name. The announcements a
 * staff member wrote stay as the school's communications ({@link RetainedReason#LEGAL_RECORD}): they are text addressed to an
 * audience, with an author id whose account is anonymized; an announcement under a moderation case also stays as evidence
 * ({@link RetainedReason#MODERATION_EVIDENCE}; releasing the hold when the case ends is not built yet, as-built M21b). A school under a legal hold keeps
 * its rows. Idempotent.</li>
 * </ul>
 */
@Component
class CommunicationsDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	CommunicationsDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "communications";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID u = subject.userId();
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "announcementsWritten", ExportRows.list(this.jdbc, """
				select id, school_id, title, body, announcement_type, status, published_at, scheduled_for, created_at
				from announcements where author_id = :u and deleted_at is null order by created_at, id""", "u", u));
		ExportRows.putIfAny(data, "announcementsReceived", ExportRows.list(this.jdbc, """
				select r.announcement_id, r.recipient_role, r.resolved_at, r.notified_at, r.email_status, r.email_sent_at, r.sms_status,
				       r.sms_at
				from announcement_recipients r where r.user_id = :u order by r.resolved_at, r.id""", "u", u));
		ExportRows.putIfAny(data, "readAndAcknowledged", ExportRows.list(this.jdbc, """
				select announcement_id, first_read_at, acknowledged_at, acknowledged_revision from announcement_acknowledgements
				where user_id = :u order by first_read_at, announcement_id""", "u", u));
		ExportRows.putIfAny(data, "channelPreferences", ExportRows.list(this.jdbc, """
				select email_opt_out, sms_opt_out, updated_at from communication_preferences where user_id = :u""", "u", u));
		ExportRows.putIfAny(data, "smsStopList", ExportRows.list(this.jdbc, """
				select o.source, o.created_at from sms_opt_outs o join users x on x.phone_e164 = o.phone_e164 where x.id = :u""", "u", u));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID u = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = this.jdbc.sql("delete from announcement_recipients where user_id = :u and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from announcement_acknowledgements where user_id = :u and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				delete from announcement_audiences a using announcements n
				where n.id = a.announcement_id and a.user_id = :u and not (n.school_id = any(:held))""")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from communication_preferences where user_id = :u").param("u", u).update() > 0;
		boolean stopList = this.jdbc.sql("select exists (select 1 from sms_opt_outs o join users x on x.phone_e164 = o.phone_e164 where x.id = :u)")
			.param("u", u)
			.query(Boolean.class)
			.single();
		boolean written = this.jdbc.sql("""
				select exists (select 1 from announcements where author_id = :u)
				    or exists (select 1 from announcement_revisions where edited_by = :u)
				    or exists (select 1 from announcement_notices where requested_by = :u)""")
			.param("u", u)
			.query(Boolean.class)
			.single();
		if (stopList || written) {
			kept.add(RetainedReason.LEGAL_RECORD);
		}
		if (this.jdbc.sql("select exists (select 1 from announcements where author_id = :u and moderation_case_id is not null)")
			.param("u", u)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.MODERATION_EVIDENCE);
		}
		if (held.length > 0 && this.jdbc.sql("""
				select exists (select 1 from announcement_recipients where user_id = :u and school_id = any(:held))
				    or exists (select 1 from announcement_acknowledgements where user_id = :u and school_id = any(:held))""")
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
