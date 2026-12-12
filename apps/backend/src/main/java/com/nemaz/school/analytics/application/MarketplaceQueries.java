package com.nemaz.school.analytics.application;

import java.util.List;

/**
 * The tutor marketplace's daily counts (M49, {@link com.nemaz.school.analytics.domain.MarketplaceMetrics}) as aggregate SQL over the
 * marketplace's own tables, read only, in one reviewable place. The same rules as {@link AnalyticsQueries}: rows of {@code day},
 * {@code metric}, {@code dimension} (a closed code or null), {@code n} and {@code total}; never an id, a name or text (a learner, a family,
 * an address, a class title never leave the database). Parameters: {@code :country}, {@code :zone} (the country's default zone),
 * {@code :first}, {@code :last} (country-local dates, inclusive), {@code :a}, {@code :b} (the instants of {@code [first, last + 1)}).
 */
final class MarketplaceQueries {

	static final List<String> WINDOWED = List.of(
			// registered tutors (profiles created), by the tutor's country
			"""
			select (created_at at time zone :zone)::date as day, 'marketplace.tutors.registered' as metric, null::text as dimension,
			       count(*) as n, null::bigint as total
			from tutor_profiles
			where country_code = :country and created_at >= :a and created_at < :b
			group by 1""",

			// listing trials started and listing invoices paid
			"""
			select (s.created_at at time zone :zone)::date as day, 'marketplace.trials.started' as metric, null::text as dimension,
			       count(*) as n, null::bigint as total
			from subscriptions s join tutor_profiles p on p.user_id = s.tutor_id
			where s.subscriber_type = 'TUTOR' and s.trial_ends_at is not null and p.country_code = :country
			  and s.created_at >= :a and s.created_at < :b
			group by 1
			union all
			select (paid_at at time zone :zone)::date, 'marketplace.runs.paid', null::text, count(*), null::bigint
			from platform_invoices
			where subscriber_type = 'TUTOR' and status = 'PAID' and country_code = :country and paid_at >= :a and paid_at < :b
			group by 1""",

			// lessons and enrolments paid (a booking or enrolment once, whatever happened to it later), weekly times published
			"""
			select (completed_at at time zone :zone)::date as day,
			       case payable_type when 'TUTORING_BOOKING' then 'marketplace.bookings.paid' else 'marketplace.group_enrolments.paid' end as metric,
			       case payable_type when 'TUTORING_BOOKING' then 'INDIVIDUAL_ONLINE' else 'GROUP_ONLINE' end as dimension,
			       count(distinct payable_id) as n, null::bigint as total
			from payments
			where payable_type in ('TUTORING_BOOKING', 'GROUP_ENROLMENT') and status in ('SUCCEEDED', 'REVERSED') and country_code = :country
			  and completed_at >= :a and completed_at < :b
			group by 1, 2, 3
			union all
			select (published_at at time zone :zone)::date, 'marketplace.group_sections.published', 'GROUP_ONLINE', count(*), null::bigint
			from tutoring_group_sections
			where country_code = :country and published_at >= :a and published_at < :b
			group by 1""",

			// disputes opened and decided for the family (M47c), by teaching type; group refunds of held sessions decided by finance
			"""
			with d as (
			  select x.opened_at, x.decided_at, x.outcome,
			         case when x.booking_id is not null then 'INDIVIDUAL_ONLINE' else 'GROUP_ONLINE' end as teaching
			  from tutoring_disputes x
			  left join tutoring_bookings b on b.id = x.booking_id
			  left join tutoring_group_enrolments e on e.id = x.group_enrolment_id
			  where coalesce(b.country_code, e.country_code) = :country
			    and ((x.opened_at >= :a and x.opened_at < :b) or (x.decided_at >= :a and x.decided_at < :b)))
			select (opened_at at time zone :zone)::date as day, 'marketplace.disputes.opened' as metric, teaching as dimension, count(*) as n,
			       null::bigint as total
			from d where opened_at >= :a and opened_at < :b group by 1, 3
			union all
			select (decided_at at time zone :zone)::date, 'marketplace.disputes.refunded', teaching, count(*), null::bigint
			from d where outcome = 'REFUNDED' and decided_at >= :a and decided_at < :b group by 1, 3
			union all
			select (r.requested_at at time zone :zone)::date, 'marketplace.session_refunds.platform', 'GROUP_ONLINE', count(*), null::bigint
			from tutoring_refunds r join tutoring_group_enrolments e on e.id = r.group_enrolment_id
			where r.batch_id is not null and e.country_code = :country and r.requested_at >= :a and r.requested_at < :b
			group by 1""",

			// home tutorial requests (no money: a count only), by the tutor's country
			"""
			select (r.created_at at time zone :zone)::date as day, 'marketplace.home_requests.created' as metric, 'INDIVIDUAL_HOME' as dimension,
			       count(*) as n, null::bigint as total
			from tutoring_home_requests r join tutor_profiles p on p.user_id = r.tutor_id
			where p.country_code = :country and r.created_at >= :a and r.created_at < :b
			group by 1""",

			// classroom seats measured and their seconds, by the day the room opened, teaching type and media
			"""
			with u as (
			  select (r.created_at at time zone :zone)::date as day,
			         case r.owner_type when 'TUTORING_BOOKING' then 'INDIVIDUAL' else 'GROUP' end as teaching,
			         cu.audio_seconds, cu.video_seconds
			  from classroom_usage cu
			  join classroom_rooms r on r.id = cu.room_id
			  left join tutoring_bookings b on r.owner_type = 'TUTORING_BOOKING' and b.id = r.owner_id
			  left join tutoring_group_sessions gs on r.owner_type = 'GROUP_SESSION' and gs.id = r.owner_id
			  left join tutoring_group_sections sc on sc.id = gs.section_id
			  where r.owner_type in ('TUTORING_BOOKING', 'GROUP_SESSION') and coalesce(b.country_code, sc.country_code) = :country
			    and r.created_at >= :a and r.created_at < :b)
			select day, 'marketplace.classroom.seconds' as metric, teaching || '_VIDEO' as dimension, count(*) as n, sum(video_seconds)::bigint as total
			from u where video_seconds > 0 group by 1, 3
			union all
			select day, 'marketplace.classroom.seconds', teaching || '_AUDIO', count(*), sum(audio_seconds)::bigint
			from u where audio_seconds > 0 group by 1, 3""");

	/** Tutors by the status of their latest run, for the newest day only. */
	static final String SNAPSHOT = """
			select cast(:last as date) as day, 'marketplace.runs.status' as metric, s.status as dimension, count(*) as n, null::bigint as total
			from tutor_profiles p
			join lateral (select s3.status from subscriptions s3 where s3.subscriber_type = 'TUTOR' and s3.tutor_id = p.user_id
			              order by (s3.status in ('TRIALING', 'ACTIVE', 'PAST_DUE', 'SUSPENDED')) desc, s3.created_at desc, s3.id desc limit 1) s on true
			where p.country_code = :country
			group by 3""";

	private MarketplaceQueries() {
	}

}
