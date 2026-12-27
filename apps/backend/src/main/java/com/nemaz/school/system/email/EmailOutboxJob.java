package com.nemaz.school.system.email;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The recurring jobs of the e-mail queue. They return an {@code Integer}: a primitive would make ShedLock throw on every run. */
@Component
public class EmailOutboxJob {

	private static final Logger log = LoggerFactory.getLogger(EmailOutboxJob.class);

	private final EmailOutboxService outbox;

	EmailOutboxJob(EmailOutboxService outbox) {
		this.outbox = outbox;
	}

	/** Sends what is due: first attempts that were interrupted and retries whose back-off has passed. */
	@Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT30S")
	@SchedulerLock(name = "system.email-outbox", lockAtMostFor = "PT10M")
	public Integer sendDue() {
		int attempted = this.outbox.dispatchDue();
		if (attempted > 0) {
			log.info("E-mail outbox: {} message(s) attempted", attempted);
		}
		return attempted;
	}

	/** Deletes finished rows (they hold no address) and forgets old undeliverable addresses. */
	@Scheduled(cron = "0 40 3 * * *")
	@SchedulerLock(name = "system.email-outbox-purge", lockAtMostFor = "PT30M")
	public Integer purge() {
		return this.outbox.purge();
	}

}
