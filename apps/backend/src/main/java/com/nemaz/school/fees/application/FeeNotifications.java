package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.fees.InvoiceIssued;
import com.nemaz.school.fees.InvoiceRunFinished;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The notifications of fees. The texts are generic on purpose: the school's name and the due date, <b>never the amount, a child's
 * name or a balance</b>, and invoice notices go only to adults with an ACTIVE, not custody-restricted link who hold
 * {@code can_view_fees} and {@code can_receive_notifications}: never to a student's account, never to a teacher. The run summary goes
 * to the school's finance users with counts only. Delivery is at least once, so every handler is idempotent
 * ({@code alreadyNotified}), and what is true is re-read when it runs (a cancelled or paid invoice notifies nobody).
 */
@Component
class FeeNotifications {

	static final String ISSUED = "INVOICE_ISSUED";

	static final String DUE = "INVOICE_DUE";

	static final String OVERDUE = "INVOICE_OVERDUE";

	static final String RUN_COMPLETED = "FEE_RUN_COMPLETED";

	private final NotificationService notifications;

	private final GuardianAccess guardians;

	private final FeeSettings settings;

	private final TenantDirectory directory;

	private final JdbcClient jdbc;

	FeeNotifications(NotificationService notifications, GuardianAccess guardians, FeeSettings settings, TenantDirectory directory,
			JdbcClient jdbc) {
		this.notifications = notifications;
		this.guardians = guardians;
		this.settings = settings;
		this.directory = directory;
		this.jdbc = jdbc;
	}

	@ApplicationModuleListener
	void on(InvoiceIssued event) {
		guardians(event.invoiceId(), ISSUED);
	}

	@ApplicationModuleListener
	void on(InvoiceRunFinished event) {
		if (!this.settings.featureEnabled(event.schoolId())) {
			return;
		}
		Set<UUID> finance = new LinkedHashSet<>(this.jdbc.sql("""
				select distinct ra.user_id from role_assignments ra
				join role_permissions rp on rp.role_code = ra.role_code and rp.permission_code in ('school.fees.manage', 'school.fees.read')
				join users u on u.id = ra.user_id
				where ra.status = 'ACTIVE' and ra.scope_type = 'SCHOOL' and ra.school_id = :s and u.status = 'ACTIVE'
				  and u.deleted_at is null""")
			.param("s", event.schoolId())
			.query(UUID.class)
			.list());
		finance.removeIf((u) -> this.notifications.alreadyNotified(u, RUN_COMPLETED, "invoice_run", event.runId()));
		if (finance.isEmpty()) {
			return;
		}
		String slug = this.directory.school(event.schoolId()).map(TenantDirectory.SchoolRef::slug).orElse(null);
		NotificationRequest.Builder request = NotificationRequest.to(RUN_COMPLETED, finance)
			.args(event.invoicesCreated(), event.invoicesSkipped(), event.exceptions())
			.school(event.schoolId())
			.source("invoice_run", event.runId());
		if (slug != null) {
			request.path("/s/" + slug + "/fees/runs/" + event.runId());
		}
		this.notifications.notify(request.build());
	}

	/**
	 * Tells the guardians of the invoice's student about it ({@link #ISSUED}, {@link #DUE} or {@link #OVERDUE}), once each. The
	 * invoice is re-read: nothing is sent for a cancelled, void, draft or paid invoice or while the school lacks the feature.
	 * Joins the caller's transaction. Returns how many people were notified.
	 */
	int guardians(UUID invoiceId, String type) {
		Facts invoice = this.jdbc.sql("select school_id, student_id, due_date, status from invoices where id = :id")
			.param("id", invoiceId)
			.query((rs, i) -> new Facts(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "student_id"), Rows.date(rs, "due_date"),
					rs.getString("status")))
			.optional()
			.orElse(null);
		if (invoice == null || !this.settings.featureEnabled(invoice.schoolId())
				|| !Set.of("ISSUED", "PARTIALLY_PAID", "OVERDUE").contains(invoice.status())) {
			return 0;
		}
		Set<UUID> recipients = new LinkedHashSet<>();
		for (GuardianGrant grant : this.guardians.guardiansOf(invoice.studentId())) {
			if (grant.allows(GuardianPermission.VIEW_FEES) && grant.allows(GuardianPermission.RECEIVE_NOTIFICATIONS)
					&& !this.notifications.alreadyNotified(grant.guardianId(), type, "invoice", invoiceId)) {
				recipients.add(grant.guardianId());
			}
		}
		if (recipients.isEmpty()) {
			return 0;
		}
		String school = this.directory.school(invoice.schoolId()).map(TenantDirectory.SchoolRef::name).orElse("");
		this.notifications.notify(NotificationRequest.to(type, recipients)
			.args(school, invoice.dueDate().toString())
			.school(invoice.schoolId())
			.source("invoice", invoiceId)
			.path("/fees/invoices/" + invoiceId)
			.data("invoiceId", invoiceId.toString())
			.build());
		return recipients.size();
	}

	private record Facts(UUID schoolId, UUID studentId, LocalDate dueDate, String status) {
	}

}
