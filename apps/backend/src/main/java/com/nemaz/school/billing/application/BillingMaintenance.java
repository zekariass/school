package com.nemaz.school.billing.application;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The scheduled job of billing: invoices nobody paid in time become void. Hourly and idempotent; safe on several instances
 * (ShedLock). The locked method returns {@code Integer}, never a primitive (ShedLock refuses primitives).
 */
@Component
public class BillingMaintenance {

	private final PlatformInvoiceAdmin admin;

	BillingMaintenance(PlatformInvoiceAdmin admin) {
		this.admin = admin;
	}

	@Scheduled(cron = "0 15 * * * *", zone = "UTC")
	@SchedulerLock(name = "billing.invoice-expiry", lockAtMostFor = "PT30M")
	public Integer expireInvoicesJob() {
		return this.admin.expireStale();
	}

}
