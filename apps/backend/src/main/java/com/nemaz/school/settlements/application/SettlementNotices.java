package com.nemaz.school.settlements.application;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The school payout notices (D46; types in {@code R__50_notification_types.sql}, texts in both bundles). They go to the school's finance
 * people: every ACTIVE holder of {@code school.fees.manage} granted <b>at the school</b> (administrators of an organization or a country are
 * not the school's finance people). <b>Generic</b>: the school's name only, never an amount, an account number, a bank, a reference or a
 * reason; the path is the school's payout page. Each once per person and source ({@code alreadyNotified}).
 */
@Component
class SettlementNotices {

	static final String PAID = "SCHOOL_PAYOUT_PAID";

	static final String FAILED = "SCHOOL_PAYOUT_FAILED";

	static final String ACCOUNT_VERIFIED = "SCHOOL_PAYOUT_ACCOUNT_VERIFIED";

	static final String ACCOUNT_REJECTED = "SCHOOL_PAYOUT_ACCOUNT_REJECTED";

	static final String ACCOUNT_CHANGED = "SCHOOL_PAYOUT_ACCOUNT_CHANGED";

	private final NotificationService notifications;

	private final TenantDirectory directory;

	private final JdbcClient jdbc;

	SettlementNotices(NotificationService notifications, TenantDirectory directory, JdbcClient jdbc) {
		this.notifications = notifications;
		this.directory = directory;
		this.jdbc = jdbc;
	}

	/** The school's finance people: ACTIVE users with an ACTIVE school-scope role that holds {@code school.fees.manage}. */
	Set<UUID> financePeople(UUID schoolId) {
		return new LinkedHashSet<>(this.jdbc.sql("""
				select distinct ra.user_id from role_assignments ra
				join role_permissions rp on rp.role_code = ra.role_code and rp.permission_code = 'school.fees.manage'
				join users u on u.id = ra.user_id
				where ra.status = 'ACTIVE' and ra.scope_type = 'SCHOOL' and ra.school_id = :s and u.status = 'ACTIVE' and u.deleted_at is null""")
			.param("s", schoolId)
			.query(UUID.class)
			.list());
	}

	private void send(String type, UUID schoolId, String sourceType, UUID sourceId, UUID except) {
		Set<UUID> recipients = financePeople(schoolId);
		if (except != null) {
			recipients.remove(except);
		}
		recipients.removeIf((u) -> this.notifications.alreadyNotified(u, type, sourceType, sourceId));
		if (recipients.isEmpty()) {
			return;
		}
		TenantDirectory.SchoolRef school = this.directory.school(schoolId).orElse(null);
		NotificationRequest.Builder request = NotificationRequest.to(type, recipients)
			.args((school == null) ? "" : school.name())
			.school(schoolId)
			.source(sourceType, sourceId);
		if (school != null && school.slug() != null) {
			request.path("/s/" + school.slug() + "/fees/payouts");
		}
		this.notifications.notify(request.build());
	}

	void payout(UUID schoolId, UUID payoutId, String type) {
		send(type, schoolId, "school_payout", payoutId, null);
	}

	void accountDecided(UUID schoolId, UUID accountId, boolean verified) {
		send(verified ? ACCOUNT_VERIFIED : ACCOUNT_REJECTED, schoolId, "school_payout_account", accountId, null);
	}

	/** Every finance person of the school but the one who made the change. */
	void accountChanged(UUID schoolId, UUID accountId, UUID changedBy) {
		send(ACCOUNT_CHANGED, schoolId, "school_payout_account", accountId, changedBy);
	}

}
