package com.nemaz.school.analytics.application;

import java.util.List;

/**
 * Every figure of the release gates as aggregate SQL over the platform's own tables, in one reviewable place. Each query
 * returns rows of {@code day} (school-local date), {@code metric}, {@code dimension} (a code or null), {@code n} (count) and
 * {@code total} (sum or null) and <b>never an id, a name or text</b>: people are counted with {@code count(distinct ...)}
 * inside the database. Named parameters (all set by {@link AnalyticsComputation}):
 * <ul>
 * <li>{@code :school}, {@code :zone} (IANA name of the school's zone);</li>
 * <li>{@code :first}, {@code :last} (the school-local dates computed, inclusive);</li>
 * <li>{@code :a} and {@code :b}: the instants the window starts and ends ({@code [a, b)}), {@code :a7} six days earlier than
 * {@code :a} (for the rolling seven-day counts).</li>
 * </ul>
 * Tables of other modules are only read, with explicit column lists; a new query must keep that and the "no id leaves SQL" rule
 * ({@code AnalyticsMetricsTest} scans the stored output for anything id-shaped).
 */
final class AnalyticsQueries {

	/** Queries whose rows exist per day of the window. */
	static final List<String> WINDOWED = List.of(
			// classes created
			"""
			select (created_at at time zone :zone)::date as day, 'classes.created' as metric, null::text as dimension,
			       count(*) as n, null::bigint as total
			from classes
			where school_id = :school and created_at >= :a and created_at < :b
			group by 1""",

			// roster imports: success rate = completed / (completed + failed)
			"""
			select (completed_at at time zone :zone)::date as day,
			       case status when 'COMPLETED' then 'import.completed' else 'import.failed' end as metric,
			       import_type as dimension, count(*) as n, null::bigint as total
			from import_jobs
			where school_id = :school and status in ('COMPLETED', 'FAILED') and completed_at >= :a and completed_at < :b
			group by 1, 2, 3""",

			// guardian links of the school's students (a link is global: it belongs to the school through the enrollment)
			"""
			select (sg.created_at at time zone :zone)::date as day, 'guardian.link.requested' as metric,
			       sg.requested_via as dimension, count(*) as n, null::bigint as total
			from school_students ss
			join student_guardians sg on sg.student_id = ss.student_id
			where ss.school_id = :school and ss.status in ('PENDING', 'ACTIVE') and sg.created_at >= :a and sg.created_at < :b
			group by 1, 3
			union all
			select (sg.verified_at at time zone :zone)::date, 'guardian.link.completed', sg.requested_via, count(*), null::bigint
			from school_students ss
			join student_guardians sg on sg.student_id = ss.student_id
			where ss.school_id = :school and ss.status in ('PENDING', 'ACTIVE') and sg.verified_at >= :a and sg.verified_at < :b
			group by 1, 3""",

			// announcements, by the day they were published: delivered and read are as of this run
			"""
			with r as (
			  select (a.published_at at time zone :zone)::date as day, rr.recipient_role as role,
			         (rr.notified_at is not null) as delivered,
			         exists (select 1 from announcement_acknowledgements k
			                 where k.announcement_id = rr.announcement_id and k.user_id = rr.user_id and k.first_read_at is not null) as read
			  from announcements a
			  join announcement_recipients rr on rr.announcement_id = a.id and rr.school_id = a.school_id
			  where a.school_id = :school and a.status in ('PUBLISHED', 'WITHDRAWN')
			    and a.published_at >= :a and a.published_at < :b)
			select day, 'announcement.recipients' as metric, role as dimension, count(*) as n, null::bigint as total from r group by 1, 3
			union all
			select day, 'announcement.delivered', role, count(*), null::bigint from r where delivered group by 1, 3
			union all
			select day, 'announcement.read', role, count(*), null::bigint from r where read group by 1, 3
			union all
			select (a.published_at at time zone :zone)::date, 'announcement.published', a.announcement_type, count(*), null::bigint
			from announcements a
			where a.school_id = :school and a.status in ('PUBLISHED', 'WITHDRAWN') and a.published_at >= :a and a.published_at < :b
			group by 1, 3""",

			// attendance rolls by their school-local attendance date; time = first mark to last mark within the first hour
			"""
			with t as (
			  select s.attendance_date as day, s.id,
			         least(3600, greatest(0, extract(epoch from (
			           coalesce(max(r.recorded_at) filter (where r.recorded_at <= s.taken_at + interval '1 hour'), s.taken_at) - s.taken_at))))::bigint as secs
			  from attendance_sessions s
			  join attendance_records r on r.attendance_session_id = s.id
			  where s.school_id = :school and s.attendance_date between cast(:first as date) and cast(:last as date)
			    and s.status in ('SUBMITTED', 'LOCKED') and r.source <> 'IMPORT'
			  group by s.id, s.attendance_date, s.taken_at)
			select day, 'attendance.rolls.completed' as metric, null::text as dimension, count(*) as n, null::bigint as total from t group by 1
			union all
			select day, 'attendance.completion_seconds', null::text, count(*), sum(secs)::bigint from t group by 1""",

			// offline sync, by the day the server received the operation
			"""
			select (received_at at time zone :zone)::date as day, 'sync.operations.' || lower(status) as metric,
			       case when operation_type ~ '^[A-Z][A-Z0-9_]{0,39}$' then operation_type else 'OTHER' end as dimension,
			       count(*) as n, null::bigint as total
			from sync_operations
			where school_id = :school and received_at >= :a and received_at < :b
			group by 1, 2, 3""",

			// reports received, and the first human response of cases (attributed to the day of the response)
			"""
			select (created_at at time zone :zone)::date as day, 'report.received' as metric, null::text as dimension,
			       count(*) as n, null::bigint as total
			from content_reports
			where school_id = :school and created_at >= :a and created_at < :b
			group by 1
			union all
			select (f.first_at at time zone :zone)::date, 'report.first_response_seconds', null::text, count(*), sum(f.secs)::bigint
			from (select min(m.created_at) as first_at, greatest(0, extract(epoch from (min(m.created_at) - c.created_at)))::bigint as secs
			      from moderation_cases c
			      join moderation_actions m on m.case_id = c.id
			      where c.school_id = :school and c.source = 'USER_REPORT'
			        and m.action in ('ASSIGN', 'REASSIGN', 'NO_ACTION', 'HIDE', 'REMOVE', 'WARN_USER', 'SUSPEND_USER', 'ESCALATE', 'REFER_UP')
			      group by c.id, c.created_at
			      having min(m.created_at) >= :a and min(m.created_at) < :b) f
			group by 1""",

			// portfolio: transitions of the day
			"""
			select (pa.created_at at time zone :zone)::date as day,
			       case pa.action when 'APPROVED' then 'portfolio.items.approved' else 'portfolio.items.submitted' end as metric,
			       null::text as dimension, count(*) as n, null::bigint as total
			from portfolio_items i
			join portfolio_approvals pa on pa.item_id = i.id
			where i.school_id = :school and pa.action in ('APPROVED', 'SUBMITTED') and pa.created_at >= :a and pa.created_at < :b
			group by 1, 2""",

			// portfolio participation: distinct students with an item in the seven days ending each day (count only)
			"""
			with w as (
			  select distinct (created_at at time zone :zone)::date as day, student_id
			  from portfolio_items
			  where school_id = :school and deleted_at is null and created_at >= :a7 and created_at < :b),
			d as (select generate_series(cast(:first as date), cast(:last as date), interval '1 day')::date as day)
			select d.day, 'portfolio.participating_students' as metric, null::text as dimension,
			       count(distinct w.student_id) as n, null::bigint as total
			from d left join w on w.day between d.day - 6 and d.day
			group by d.day""",

			// weekly active teachers: distinct ACTIVE teachers with a write of any kind in the seven days ending each day
			"""
			with w as (
			  select distinct u.user_id, u.day
			  from (
			    select s.taken_by as user_id, (s.taken_at at time zone :zone)::date as day
			    from attendance_sessions s where s.school_id = :school and s.taken_at >= :a7 and s.taken_at < :b
			    union all
			    select r.recorded_by, r.attendance_date
			    from attendance_records r
			    where r.school_id = :school and r.attendance_date between cast(:first as date) - 6 and cast(:last as date)
			    union all
			    select p.awarded_by, (p.created_at at time zone :zone)::date
			    from point_transactions p
			    where p.school_id = :school and p.awarded_by is not null and p.created_at >= :a7 and p.created_at < :b
			    union all
			    select po.author_id, (po.created_at at time zone :zone)::date
			    from posts po where po.school_id = :school and po.created_at >= :a7 and po.created_at < :b
			    union all
			    select an.author_id, (an.created_at at time zone :zone)::date
			    from announcements an where an.school_id = :school and an.created_at >= :a7 and an.created_at < :b
			    union all
			    select m.sender_id, (m.created_at at time zone :zone)::date
			    from messages m
			    where m.school_id = :school and m.message_type <> 'SYSTEM' and m.created_at >= :a7 and m.created_at < :b
			    union all
			    select pa.actor_id, (pa.created_at at time zone :zone)::date
			    from portfolio_items pi join portfolio_approvals pa on pa.item_id = pi.id
			    where pi.school_id = :school and pa.created_at >= :a7 and pa.created_at < :b
			  ) u
			  where u.user_id in (select st.user_id from school_staff st
			                      where st.school_id = :school and st.staff_type = 'TEACHER' and st.status = 'ACTIVE')),
			d as (select generate_series(cast(:first as date), cast(:last as date), interval '1 day')::date as day)
			select d.day, 'teachers.active' as metric, null::text as dimension, count(distinct w.user_id) as n, null::bigint as total
			from d left join w on w.day between d.day - 6 and d.day
			group by d.day""");

	/** Snapshots of the state at run time: stored for the newest day only. */
	static final String SNAPSHOT = """
			select cast(:last as date) as day, 'teachers.enrolled' as metric, null::text as dimension, count(*) as n, null::bigint as total
			from school_staff where school_id = :school and staff_type = 'TEACHER' and status = 'ACTIVE'
			union all
			select cast(:last as date), 'students.enrolled', null::text, count(*), null::bigint
			from school_students where school_id = :school and status = 'ACTIVE'
			union all
			select cast(:last as date), 'report.backlog', null::text, count(*), null::bigint
			from moderation_cases where school_id = :school and status in ('OPEN', 'ASSIGNED')""";

	private AnalyticsQueries() {
	}

}
