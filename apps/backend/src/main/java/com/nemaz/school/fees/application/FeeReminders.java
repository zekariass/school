package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Due dates, the school's own date: an invoice past its due date becomes OVERDUE, and the guardians hear once that an invoice is due
 * soon ({@code INVOICE_DUE}, {@code fees.reminders.due_days_before} days ahead) and once that it is overdue. The notices carry the
 * school name and the due date only (no amount, no child's name), respect quiet hours (the notification types defer pushes), and
 * never go to a student's account. Idempotent: a status that already moved and a notice already sent are skipped, so the job can
 * run as often as it likes. One transaction per school, so a failing school does not stop the others.
 */
@Component
class FeeReminders {

	private static final Logger log = LoggerFactory.getLogger(FeeReminders.class);

	private final FeeAccess access;

	private final FeeSettings settings;

	private final FeeNotifications notifications;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final AuditLog audit;

	FeeReminders(FeeAccess access, FeeSettings settings, FeeNotifications notifications, JdbcClient jdbc, TransactionTemplate tx,
			AuditLog audit) {
		this.access = access;
		this.settings = settings;
		this.notifications = notifications;
		this.jdbc = jdbc;
		this.tx = tx;
		this.audit = audit;
	}

	/** One pass over every school with open invoices that has the feature; returns how many notices were written. */
	int run() {
		List<UUID> schools = this.jdbc.sql("""
				select distinct school_id from invoices where status in ('ISSUED', 'PARTIALLY_PAID') order by school_id""")
			.query(UUID.class)
			.list();
		int sent = 0;
		for (UUID school : schools) {
			try {
				if (this.settings.featureEnabled(school)) {
					Integer count = this.tx.execute((status) -> remind(school));
					sent += (count != null) ? count : 0;
				}
			}
			catch (RuntimeException ex) {
				log.error("Fee reminders for school {} failed: {}", school, ex.getClass().getSimpleName());
			}
		}
		return sent;
	}

	private int remind(UUID schoolId) {
		LocalDate today = this.access.today(schoolId);
		int sent = 0;
		List<UUID> overdue = this.jdbc.sql("""
				update invoices set status = 'OVERDUE', updated_at = now(), version = version + 1
				where school_id = :s and status in ('ISSUED', 'PARTIALLY_PAID') and due_date < :today returning id""")
			.param("s", schoolId)
			.param("today", today)
			.query(UUID.class)
			.list();
		for (UUID id : overdue) {
			sent += this.notifications.guardians(id, FeeNotifications.OVERDUE);
		}
		if (!overdue.isEmpty()) {
			this.audit.record(AuditEntry.of("fees.invoice.overdue", AuditOutcome.SUCCESS)
				.actor(null)
				.school(schoolId)
				.metadata("invoices", overdue.size()));
		}
		int days = this.settings.dueDaysBefore(schoolId);
		if (days > 0) {
			List<UUID> soon = this.jdbc.sql("""
					select id from invoices where school_id = :s and status in ('ISSUED', 'PARTIALLY_PAID')
					  and due_date between :today and :until order by id""")
				.param("s", schoolId)
				.param("today", today)
				.param("until", today.plusDays(days))
				.query(UUID.class)
				.list();
			for (UUID id : soon) {
				sent += this.notifications.guardians(id, FeeNotifications.DUE);
			}
		}
		return sent;
	}

}
