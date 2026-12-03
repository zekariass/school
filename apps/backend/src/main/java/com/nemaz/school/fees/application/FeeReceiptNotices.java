package com.nemaz.school.fees.application;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The notices of a receipt (M31b). The texts are generic: <b>the school's name and nothing else</b>: never an amount, a balance, a
 * receipt number or a child's name. They reach only adults with an ACTIVE, not custody-restricted link to the receipt's student who
 * hold {@code can_view_fees} and {@code can_receive_notifications} (read now, so a link changed since the payment counts as it is
 * now): the in-app payer gets {@code FEE_PAYMENT_RECEIVED}, the student's other guardians {@code FEE_RECEIPT_ISSUED}. Never a
 * student's account, never staff. Nothing is sent while the school lacks the {@code fees} feature. Idempotent per person and
 * receipt ({@code alreadyNotified}); joins the caller's transaction.
 */
@Component
class FeeReceiptNotices {

	static final String PAYMENT_RECEIVED = "FEE_PAYMENT_RECEIVED";

	static final String RECEIPT_ISSUED = "FEE_RECEIPT_ISSUED";

	private final NotificationService notifications;

	private final GuardianAccess guardians;

	private final FeeSettings settings;

	private final TenantDirectory directory;

	private final JdbcClient jdbc;

	FeeReceiptNotices(NotificationService notifications, GuardianAccess guardians, FeeSettings settings, TenantDirectory directory,
			JdbcClient jdbc) {
		this.notifications = notifications;
		this.guardians = guardians;
		this.settings = settings;
		this.directory = directory;
		this.jdbc = jdbc;
	}

	/** Tells the guardians of the receipt's student; returns how many people were notified. */
	int issued(UUID receiptId) {
		record Facts(UUID schoolId, UUID studentId, UUID payerId) {
		}
		Facts receipt = this.jdbc.sql("select school_id, student_id, payer_user_id from receipts where id = :id and status = 'ISSUED'")
			.param("id", receiptId)
			.query((rs, i) -> new Facts(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "payer_user_id")))
			.optional()
			.orElse(null);
		if (receipt == null || !this.settings.featureEnabled(receipt.schoolId())) {
			return 0;
		}
		Set<UUID> payer = new LinkedHashSet<>();
		Set<UUID> others = new LinkedHashSet<>();
		for (GuardianGrant grant : this.guardians.guardiansOf(receipt.studentId())) {
			if (!grant.allows(GuardianPermission.VIEW_FEES) || !grant.allows(GuardianPermission.RECEIVE_NOTIFICATIONS)) {
				continue;
			}
			boolean isPayer = grant.guardianId().equals(receipt.payerId());
			String type = isPayer ? PAYMENT_RECEIVED : RECEIPT_ISSUED;
			if (!this.notifications.alreadyNotified(grant.guardianId(), type, "receipt", receiptId)) {
				(isPayer ? payer : others).add(grant.guardianId());
			}
		}
		if (payer.isEmpty() && others.isEmpty()) {
			return 0;
		}
		String school = this.directory.school(receipt.schoolId()).map(TenantDirectory.SchoolRef::name).orElse("");
		send(PAYMENT_RECEIVED, payer, school, receipt.schoolId(), receiptId);
		send(RECEIPT_ISSUED, others, school, receipt.schoolId(), receiptId);
		return payer.size() + others.size();
	}

	private void send(String type, Set<UUID> recipients, String school, UUID schoolId, UUID receiptId) {
		if (recipients.isEmpty()) {
			return;
		}
		this.notifications.notify(NotificationRequest.to(type, recipients)
			.args(school)
			.school(schoolId)
			.source("receipt", receiptId)
			.path("/fees/receipts/" + receiptId)
			.data("receiptId", receiptId.toString())
			.build());
	}

}
