package com.nemaz.school.timetable.application;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.calendar.ManagedCalendarEvents;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.timetable.AcademicPlanPublished;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The one notification of an academic plan, {@code ACADEMIC_PLAN_PUBLISHED}, sent only when the plan asked for it
 * ({@code notify_on_publish}) and only the first time it is published: to the guardians of the school's (campus's) ACTIVE students
 * who allow notifications and to its ACTIVE staff (the calendar's own audience, resolved when the handler runs, so a link revoked a
 * minute ago is out), never the publisher, never students. The text carries the school's name only: no title, date or item of the
 * plan. Delivery is at least once, so the handler is idempotent ({@code alreadyNotified}), and it re-reads that the plan is still
 * published.
 */
@Component
class PlanNotifications {

	static final String PUBLISHED = "ACADEMIC_PLAN_PUBLISHED";

	private final NotificationService notifications;

	private final ManagedCalendarEvents calendar;

	private final JdbcClient jdbc;

	PlanNotifications(NotificationService notifications, ManagedCalendarEvents calendar, JdbcClient jdbc) {
		this.notifications = notifications;
		this.calendar = calendar;
		this.jdbc = jdbc;
	}

	private record PlanState(UUID campusId, boolean live) {
	}

	@ApplicationModuleListener
	void on(AcademicPlanPublished event) {
		PlanState plan = this.jdbc.sql("""
				select campus_id, (status in ('PUBLISHED', 'ARCHIVED') and notify_on_publish) as live from academic_plans
				where id = :id and school_id = :school""")
			.param("id", event.planId())
			.param("school", event.schoolId())
			.query((rs, i) -> new PlanState(rs.getObject("campus_id", UUID.class), rs.getBoolean("live")))
			.optional()
			.orElse(null);
		if (plan == null || !plan.live()) {
			return;
		}
		Set<UUID> fresh = new LinkedHashSet<>();
		for (UUID person : this.calendar.audience(event.schoolId(), plan.campusId())) {
			if (!person.equals(event.publishedBy()) && !this.notifications.alreadyNotified(person, PUBLISHED, "academic_plan", event.planId())) {
				fresh.add(person);
			}
		}
		if (fresh.isEmpty()) {
			return;
		}
		String school = this.jdbc.sql("select name from schools where id = :id").param("id", event.schoolId()).query(String.class).single();
		this.notifications.notify(NotificationRequest.to(PUBLISHED, fresh)
			.args(school)
			.path("/calendar")
			.school(event.schoolId())
			.source("academic_plan", event.planId())
			.build());
	}

}
