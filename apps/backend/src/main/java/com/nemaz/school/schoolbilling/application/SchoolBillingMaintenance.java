package com.nemaz.school.schoolbilling.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.subscriptions.SchoolSubscriptions;
import com.nemaz.school.subscriptions.SchoolSubscriptions.Lapse;
import com.nemaz.school.subscriptions.SchoolSubscriptions.SchoolRun;
import com.nemaz.school.subscriptions.SubscriptionStatus;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The scheduled lifecycle of school plans (M31): an hourly, idempotent pass. What a school is entitled to never depends on this job
 * being on time (the entitlements compare the run's {@code grace_ends_at} with the clock), so a late or missed pass only delays the
 * status and the notices.
 * <ol>
 * <li><b>Lapse:</b> a paid year that ended becomes {@code PAST_DUE} (the grace starts: the school keeps its plan), a trial that ended
 * or a grace that ended becomes {@code EXPIRED} (the school is on the free plan again; nothing is deleted). The plan managers are told
 * once.</li>
 * <li><b>Reminders:</b> before a trial or paid year ends, at the offsets of {@code school_billing.renewal_reminder_days}; during the
 * grace, at {@code school_billing.grace_reminder_days} before it ends. Per run, end and offset, once; only while billing is on for the
 * school.</li>
 * </ol>
 * Each school is handled in its own transaction with its billing lock taken first (the order of the settlement), so a payment and the
 * job cannot interleave; one failing school never stops the others. The locked method returns {@code Integer}.
 */
@Component
public class SchoolBillingMaintenance {

	private static final Logger log = LoggerFactory.getLogger(SchoolBillingMaintenance.class);

	private static final int BATCH = 200;

	private final SchoolSubscriptions subscriptions;

	private final SchoolBillingLock lock;

	private final SchoolBillingSettings settings;

	private final SchoolPlanNotices notices;

	private final AuditLog audit;

	private final TransactionTemplate tx;

	private final Clock clock;

	SchoolBillingMaintenance(SchoolSubscriptions subscriptions, SchoolBillingLock lock, SchoolBillingSettings settings, SchoolPlanNotices notices,
			AuditLog audit, TransactionTemplate tx, Clock clock) {
		this.subscriptions = subscriptions;
		this.lock = lock;
		this.settings = settings;
		this.notices = notices;
		this.audit = audit;
		this.tx = tx;
		this.clock = clock;
	}

	@Scheduled(cron = "0 25 * * * *", zone = "UTC")
	@SchedulerLock(name = "schoolbilling.lifecycle", lockAtMostFor = "PT50M")
	public Integer lifecycleJob() {
		return run();
	}

	/** One pass (also what tests call): how many runs moved on plus how many reminders were sent. */
	public Integer run() {
		return lapse() + remind();
	}

	private int lapse() {
		int moved = 0;
		Instant now = this.clock.instant();
		for (SchoolRun due : this.subscriptions.lapsing(now, BATCH)) {
			try {
				Boolean done = this.tx.execute((status) -> lapseOne(due, now));
				if (Boolean.TRUE.equals(done)) {
					moved++;
				}
			}
			catch (RuntimeException ex) {
				log.error("School plan run {} could not be moved on ({})", due.id(), ex.getClass().getSimpleName());
			}
		}
		return moved;
	}

	private boolean lapseOne(SchoolRun due, Instant now) {
		this.lock.lock(due.schoolId());
		Lapse lapse = this.subscriptions.lapse(due.id(), now).orElse(null);
		if (lapse == null) {
			return false;
		}
		boolean expired = lapse.to() == SubscriptionStatus.EXPIRED;
		this.audit.record(AuditEntry.of("school_billing.lapse", AuditOutcome.SUCCESS)
			.target("subscription", due.id())
			.school(due.schoolId())
			.metadata("from", lapse.from().name())
			.metadata("to", lapse.to().name()));
		this.notices.once(expired ? SchoolPlanNotices.EXPIRED : SchoolPlanNotices.GRACE, due.schoolId(), "SCHOOL_PLAN_LAPSE",
				SchoolPlanNotices.sourceOf(due.id(), due.periodEnd(), expired ? "EXPIRED" : "GRACE", 0));
		return true;
	}

	private int remind() {
		int sent = 0;
		UUID after = null;
		Instant now = this.clock.instant();
		while (true) {
			List<SchoolRun> page = this.subscriptions.live(after, BATCH);
			for (SchoolRun run : page) {
				try {
					Integer n = this.tx.execute((status) -> remindOne(run, now));
					sent += (n != null) ? n : 0;
				}
				catch (RuntimeException ex) {
					log.error("School plan reminder for {} failed ({})", run.id(), ex.getClass().getSimpleName());
				}
			}
			if (page.size() < BATCH) {
				return sent;
			}
			after = page.getLast().id();
		}
	}

	private int remindOne(SchoolRun run, Instant now) {
		if (!this.settings.enabled(run.schoolId())) {
			return 0;
		}
		boolean paying = now.isBefore(run.periodEnd());
		Instant end = paying ? run.periodEnd() : run.graceEndsAt();
		if (!now.isBefore(end)) {
			return 0;
		}
		List<Integer> offsets = paying ? this.settings.renewalReminderDays(run.schoolId()) : this.settings.graceReminderDays(run.schoolId());
		Integer nearest = null;
		for (int days : offsets) {
			if (!now.isBefore(end.minus(Duration.ofDays(days)))) {
				nearest = days;
				break;
			}
		}
		if (nearest == null) {
			return 0;
		}
		String type = paying ? SchoolPlanNotices.ENDING : SchoolPlanNotices.GRACE;
		String kind = paying ? "RENEWAL" : "GRACE";
		return this.notices.once(type, run.schoolId(), "SCHOOL_PLAN_REMINDER", SchoolPlanNotices.sourceOf(run.id(), end, kind, nearest));
	}

}
