package com.nemaz.school.fees.application;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.stereotype.Component;

/**
 * The notices of a student's credit in use (D47): {@code FEE_CREDIT_APPLIED} when a second person approved a use of the credit on
 * an invoice, {@code FEE_CREDIT_RETURNED} when a second person verified that money of the credit was returned to the family.
 * <b>The school's name and nothing else</b>: never an amount, a balance, an invoice number, a reference or a child's name. Only
 * adults with an ACTIVE, not custody-restricted link to the student who hold {@code can_view_fees} and
 * {@code can_receive_notifications} (read now); never a student's account, never staff; nothing while the school lacks the
 * {@code fees} feature. Nobody is told of a request, a rejection or a void. Idempotent per person and source
 * ({@code alreadyNotified}); joins the caller's transaction.
 */
@Component
class FeeCreditNotices {

	static final String CREDIT_APPLIED = "FEE_CREDIT_APPLIED";

	static final String CREDIT_RETURNED = "FEE_CREDIT_RETURNED";

	private final NotificationService notifications;

	private final GuardianAccess guardians;

	private final FeeSettings settings;

	private final TenantDirectory directory;

	FeeCreditNotices(NotificationService notifications, GuardianAccess guardians, FeeSettings settings, TenantDirectory directory) {
		this.notifications = notifications;
		this.guardians = guardians;
		this.settings = settings;
		this.directory = directory;
	}

	int applied(UUID schoolId, UUID studentId, UUID applicationId) {
		return send(CREDIT_APPLIED, "fee_credit_application", schoolId, studentId, applicationId);
	}

	int returned(UUID schoolId, UUID studentId, UUID returnId) {
		return send(CREDIT_RETURNED, "fee_credit_return", schoolId, studentId, returnId);
	}

	private int send(String type, String sourceType, UUID schoolId, UUID studentId, UUID sourceId) {
		if (!this.settings.featureEnabled(schoolId)) {
			return 0;
		}
		Set<UUID> recipients = new LinkedHashSet<>();
		for (GuardianGrant grant : this.guardians.guardiansOf(studentId)) {
			if (grant.allows(GuardianPermission.VIEW_FEES) && grant.allows(GuardianPermission.RECEIVE_NOTIFICATIONS)
					&& !this.notifications.alreadyNotified(grant.guardianId(), type, sourceType, sourceId)) {
				recipients.add(grant.guardianId());
			}
		}
		if (recipients.isEmpty()) {
			return 0;
		}
		String school = this.directory.school(schoolId).map(TenantDirectory.SchoolRef::name).orElse("");
		this.notifications.notify(NotificationRequest.to(type, recipients)
			.args(school)
			.school(schoolId)
			.source(sourceType, sourceId)
			.path("/fees/credits/" + studentId)
			.build());
		return recipients.size();
	}

}
