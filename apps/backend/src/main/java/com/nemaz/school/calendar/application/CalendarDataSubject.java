package com.nemaz.school.calendar.application;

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
 * The calendar module's data-subject hook (M21b). The module holds school, class and personal events, the invitations and answers
 * of people to them, the changes of single occurrences and the reminders sent. A parent meeting (type PARENT_MEETING) is about one
 * child ({@code regarding_student_id}) and its title and text may name that child (the calendar rules), so it is handled as the
 * child's data.
 * <ul>
 * <li><b>Export</b>, the person's own data only: the personal events they own (title, text, place, times); the events they created
 * for others (kind, scope, times, <b>and the title only when it is not a parent meeting</b>); their invitations and answers (event,
 * role, answer, times); the parent meetings about them as a child (time and kind only: never a title or text, never the other
 * participants).</li>
 * <li><b>Erasure:</b> the person's personal events are deleted (with their invitations and changes); their invitations, answers
 * and reminders to events of others are deleted; the parent meetings about a child are deleted with their invitations (the
 * child's data; the teacher and the guardians keep their own records elsewhere). Events they created for a class or the school
 * stay: they are the school's calendar and name no person but the creator's id, whose account is anonymized
 * ({@link RetainedReason#LEGAL_RECORD}). Events of a school under a legal hold stay ({@code LEGAL_HOLD}). Idempotent.</li>
 * </ul>
 */
@Component
class CalendarDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	CalendarDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "calendar";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID u = subject.userId();
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "personalEvents", ExportRows.list(this.jdbc, """
				select id, event_type, title, description, location, start_at, end_at, timezone, all_day, start_date, end_date,
				       recurrence_rule, status, created_at
				from events where owner_id = :u and scope_type = 'PERSONAL' and deleted_at is null order by start_at, id""", "u", u));
		ExportRows.putIfAny(data, "eventsCreated", ExportRows.list(this.jdbc, """
				select id, school_id, scope_type, event_type, case when event_type = 'PARENT_MEETING' then null else title end as title,
				       start_at, end_at, timezone, status, created_at
				from events where created_by = :u and scope_type <> 'PERSONAL' and deleted_at is null order by start_at, id""", "u", u));
		ExportRows.putIfAny(data, "invitations", ExportRows.list(this.jdbc, """
				select p.event_id, e.event_type, p.role, p.rsvp_status, p.responded_at, p.invited_at
				from event_participants p join events e on e.id = p.event_id
				where p.user_id = :u and e.deleted_at is null order by p.invited_at, p.event_id""", "u", u));
		ExportRows.putIfAny(data, "parentMeetingsAboutYou", ExportRows.list(this.jdbc, """
				select id, school_id, start_at, end_at, timezone, status from events
				where regarding_student_id = :u and deleted_at is null order by start_at, id""", "u", u));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID u = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		// events the person owns or that are about them: deleted with their participants, overrides and reminders (cascade)
		boolean any = this.jdbc.sql("""
				delete from events where (owner_id = :u and scope_type = 'PERSONAL')
				   or (regarding_student_id = :u and (school_id is null or not (school_id = any(:held))))""")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from event_participants p using events e where e.id = p.event_id and p.user_id = :u "
				+ "and (e.school_id is null or not (e.school_id = any(:held)))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from event_reminders where user_id = :u").param("u", u).update() > 0;
		if (this.jdbc.sql("select exists (select 1 from events where created_by = :u) or exists (select 1 from event_overrides where updated_by = :u)")
			.param("u", u)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_RECORD);
		}
		if (held.length > 0 && this.jdbc.sql("""
				select exists (select 1 from events where regarding_student_id = :u and school_id = any(:held))
				    or exists (select 1 from event_participants p join events e on e.id = p.event_id
				                where p.user_id = :u and e.school_id = any(:held))""")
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
