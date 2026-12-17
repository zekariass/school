package com.nemaz.school.schoolbilling.application;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The generic notices about a school's plan, to its plan managers (ACTIVE holders of {@code school.plan.manage} at the school). The
 * texts are fixed sentences with the school's name only: never an amount, a price, a plan, a student count, a date or a discount.
 * Each is sent once per source (a job that runs twice, or a payment delivered twice, tells each person once).
 */
@Component
class SchoolPlanNotices {

	static final String ENDING = "SCHOOL_PLAN_ENDING";

	static final String GRACE = "SCHOOL_PLAN_GRACE";

	static final String EXPIRED = "SCHOOL_PLAN_EXPIRED";

	static final String PAID = "SCHOOL_PLAN_PAID";

	private final NotificationService notifications;

	private final TenantDirectory tenants;

	private final JdbcClient jdbc;

	SchoolPlanNotices(NotificationService notifications, TenantDirectory tenants, JdbcClient jdbc) {
		this.notifications = notifications;
		this.tenants = tenants;
		this.jdbc = jdbc;
	}

	/** Sends the notice once for this source to the school's plan managers; how many were told. */
	int once(String type, UUID schoolId, String sourceType, UUID sourceId) {
		var school = this.tenants.school(schoolId).orElse(null);
		if (school == null) {
			return 0;
		}
		Set<UUID> managers = new LinkedHashSet<>(this.jdbc.sql("""
				select distinct ra.user_id from role_assignments ra
				join role_permissions rp on rp.role_code = ra.role_code and rp.permission_code = 'school.plan.manage'
				join users u on u.id = ra.user_id
				where ra.status = 'ACTIVE' and ra.scope_type = 'SCHOOL' and ra.school_id = :s and u.status = 'ACTIVE' and u.deleted_at is null""")
			.param("s", schoolId)
			.query(UUID.class)
			.list());
		managers.removeIf((u) -> this.notifications.alreadyNotified(u, type, sourceType, sourceId));
		if (managers.isEmpty()) {
			return 0;
		}
		this.notifications.notify(NotificationRequest.to(type, managers)
			.args(school.name())
			.school(schoolId)
			.path("/s/" + school.slug() + "/billing")
			.source(sourceType, sourceId)
			.build());
		return managers.size();
	}

	/** A source id that is the same for the same run, period end, kind and offset (so a reminder is sent once per offset). */
	static UUID sourceOf(UUID runId, Object periodEnd, String kind, int days) {
		return UUID.nameUUIDFromBytes((runId + "|" + periodEnd + "|" + kind + "|" + days).getBytes(StandardCharsets.UTF_8));
	}

}
