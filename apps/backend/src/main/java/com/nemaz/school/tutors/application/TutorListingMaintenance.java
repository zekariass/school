package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.subscriptions.SubscriptionStatus;
import com.nemaz.school.subscriptions.TutorSubscription;
import com.nemaz.school.subscriptions.TutorSubscriptions;
import com.nemaz.school.subscriptions.TutorSubscriptions.Lapse;
import com.nemaz.school.tutors.TutorListingChanged.Reason;
import com.nemaz.school.tutors.application.TutorAccess.Profile;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The scheduled lifecycle of the tutor listing: an hourly, idempotent pass that moves subscriptions on and reminds tutors. What shows
 * in the directory never depends on this job being on time (the directory compares {@code grace_ends_at} with the clock), so a late
 * or missed pass only delays the status and the notices.
 * <ol>
 * <li><b>Lapse:</b> a paid period that ended becomes {@code PAST_DUE} (the grace days start; the listing still shows), a trial that
 * ended or a grace that ended becomes {@code EXPIRED} (hidden, data kept). The tutor is told once, and
 * {@link com.nemaz.school.tutors.TutorListingChanged} is published.</li>
 * <li><b>Reminders:</b> before a trial or paid period ends, at the offsets of the setting {@code tutor_listing.renewal_reminder_days};
 * during the grace, at {@code tutor_listing.grace_reminder_days} before it ends. Per run, period end and offset, once.</li>
 * </ol>
 * Each tutor is handled in its own transaction with their profile locked first (the order the payment settlement uses), so a payment
 * and the job cannot interleave; one failing tutor never stops the others. The locked method returns {@code Integer}.
 */
@Component
public class TutorListingMaintenance {

	private static final Logger log = LoggerFactory.getLogger(TutorListingMaintenance.class);

	private static final int BATCH = 200;

	private final TutorSubscriptions subscriptions;

	private final TutorAccess access;

	private final ListingSettings settings;

	private final ListingEvents events;

	private final TutorListingNotices notices;

	private final AuditLog audit;

	private final TransactionTemplate tx;

	private final Clock clock;

	TutorListingMaintenance(TutorSubscriptions subscriptions, TutorAccess access, ListingSettings settings, ListingEvents events, TutorListingNotices notices,
			AuditLog audit, TransactionTemplate tx, Clock clock) {
		this.subscriptions = subscriptions;
		this.access = access;
		this.settings = settings;
		this.events = events;
		this.notices = notices;
		this.audit = audit;
		this.tx = tx;
		this.clock = clock;
	}

	@Scheduled(cron = "0 20 * * * *", zone = "UTC")
	@SchedulerLock(name = "tutors.listing-lifecycle", lockAtMostFor = "PT50M")
	public Integer lifecycleJob() {
		return run();
	}

	/** One pass (also what tests call): how many subscriptions moved on plus how many reminders were sent. */
	public Integer run() {
		return lapse() + remind();
	}

	// --- lapse -------------------------------------------------------------------------------------

	private int lapse() {
		int moved = 0;
		Instant now = this.clock.instant();
		for (TutorSubscription due : this.subscriptions.lapsing(now, BATCH)) {
			try {
				Boolean done = this.tx.execute((status) -> lapseOne(due, now));
				if (Boolean.TRUE.equals(done)) {
					moved++;
				}
			}
			catch (RuntimeException ex) {
				// one failing tutor must not stop the others; the next pass tries again (ids and the exception class only)
				log.error("Listing subscription {} could not be moved on ({})", due.id(), ex.getClass().getSimpleName());
			}
		}
		return moved;
	}

	private boolean lapseOne(TutorSubscription due, Instant now) {
		try {
			this.access.require(due.tutorId(), true);
		}
		catch (ApiException ex) {
			return false;
		}
		Lapse lapse = this.subscriptions.lapse(due.id(), now).orElse(null);
		if (lapse == null) {
			return false;
		}
		UUID tutor = due.tutorId();
		boolean expired = lapse.to() == SubscriptionStatus.EXPIRED;
		this.audit.record(AuditEntry.of("tutor.listing.lapse", AuditOutcome.SUCCESS)
			.target("subscription", due.id())
			.metadata("tutor", tutor.toString())
			.metadata("from", lapse.from().name())
			.metadata("to", lapse.to().name()));
		this.events.changed(tutor, expired ? Reason.SUBSCRIPTION_EXPIRED : Reason.GRACE_STARTED);
		// once per lapse (the same run lapses again after a renewal: a new period end, a new notice)
		this.notices.once(expired ? TutorListingNotices.EXPIRED : TutorListingNotices.GRACE, tutor, "TUTOR_LISTING_LAPSE",
				TutorListingNotices.sourceOf(due.id(), due.periodEnd(), "LAPSE", 0));
		return true;
	}

	// --- reminders ---------------------------------------------------------------------------------

	private int remind() {
		int sent = 0;
		UUID after = null;
		Instant now = this.clock.instant();
		while (true) {
			List<TutorSubscription> page = this.subscriptions.live(after, BATCH);
			for (TutorSubscription run : page) {
				try {
					Integer n = this.tx.execute((status) -> remindOne(run, now));
					sent += (n != null) ? n : 0;
				}
				catch (RuntimeException ex) {
					log.error("Listing reminder for {} failed ({})", run.id(), ex.getClass().getSimpleName());
				}
			}
			if (page.size() < BATCH) {
				return sent;
			}
			after = page.getLast().id();
		}
	}

	private int remindOne(TutorSubscription run, Instant now) {
		Profile p;
		try {
			p = this.access.require(run.tutorId(), false);
		}
		catch (ApiException ex) {
			return 0;
		}
		if (!this.access.enabled(p.countryCode())) {
			return 0;
		}
		boolean paying = now.isBefore(run.periodEnd());
		// before the end of a trial or a paid period; or during the grace, before it ends
		Instant end = paying ? run.periodEnd() : run.graceEndsAt();
		if (!now.isBefore(end)) {
			return 0;
		}
		List<Integer> offsets = paying ? this.settings.renewalReminderDays(p.countryCode()) : this.settings.graceReminderDays(p.countryCode());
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
		String type = paying ? TutorListingNotices.ENDING : TutorListingNotices.GRACE;
		String kind = paying ? "RENEWAL" : "GRACE";
		boolean sent = this.notices.once(type, run.tutorId(), "TUTOR_LISTING_REMINDER", TutorListingNotices.sourceOf(run.id(), end, kind, nearest));
		return sent ? 1 : 0;
	}

}
