package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.classroom.SeatAttendance;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;
import com.nemaz.school.tutoring.application.BookingStore.Booking;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The recurring work of individual lessons (ShedLock, every job returns {@code Integer}); each booking is handled in its own short
 * transaction under its row lock, re-read there, so a job that runs twice (or with a request) changes nothing twice.
 * <ul>
 * <li>{@code tutoring.hold-expiry} (every minute): holds that ran out become EXPIRED and free the tutor's time.</li>
 * <li>{@code tutoring.lesson-settlement} (every five minutes), docs 6.3 and 6.4. A CONFIRMED or IN_PROGRESS lesson is settled once its
 * end plus 15 minutes has passed <b>and</b> either the classroom's nightly reconciliation with the provider has covered its room, or
 * {@code tutoring.settlement_wait_hours} (26) have passed since the end, or it has no room at all (nobody ever joined: no notice can
 * come). The wait exists because a provider notice we refused (a 5xx) is retried by the provider but one we answered is not, so the
 * session report is the last word on presence. <b>The tutor's presence decides</b>: present (whatever the learner did) is COMPLETED and
 * the tutor is paid; absent (whatever the learner did, both absent included) is REFUNDED to the family. Present means verified presence
 * of at least {@code tutoring.min_tutor_presence_pct} (50) percent of the scheduled minutes; a tutor who could not join (the minors rule,
 * a suspension) is absent. Due lessons are paged by keyset, so lessons still waiting never hold back those that are ready. Then the
 * earnings of COMPLETED
 * lessons are released after {@code tutoring.earnings_hold_days} unless disputed (the ledger's unique key makes it once).</li>
 * <li>{@code tutoring.lesson-reminders} (every five minutes): a reminder 24 hours before (only when the lesson was booked earlier than
 * that) and 15 minutes before, to both sides, once each.</li>
 * </ul>
 */
@Component
public class LessonJobs {

	private static final Logger log = LoggerFactory.getLogger(LessonJobs.class);

	/** A lesson is over this long after its end (docs 6.4). */
	static final Duration END_GRACE = Duration.ofMinutes(15);

	private static final int BATCH = 200;

	private final BookingStore store;

	private final LessonLifecycle lifecycle;

	private final TutorWallet wallet;

	private final LessonNotices notices;

	private final LessonSettings settings;

	private final Classroom classroom;

	private final TransactionTemplate tx;

	private final Clock clock;

	LessonJobs(BookingStore store, LessonLifecycle lifecycle, TutorWallet wallet, LessonNotices notices, LessonSettings settings, Classroom classroom,
			TransactionTemplate tx, Clock clock) {
		this.store = store;
		this.lifecycle = lifecycle;
		this.wallet = wallet;
		this.notices = notices;
		this.settings = settings;
		this.classroom = classroom;
		this.tx = tx;
		this.clock = clock;
	}

	// --- holds ---------------------------------------------------------------------------------------

	@Scheduled(cron = "30 * * * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.hold-expiry", lockAtMostFor = "PT5M")
	public Integer holdExpiryJob() {
		return expireHolds();
	}

	/** One pass: how many holds ran out. */
	public Integer expireHolds() {
		int total = 0;
		while (true) {
			Integer n = this.tx.execute((s) -> this.store.expireHolds(this.clock.instant(), null, null, BATCH).size());
			int done = (n != null) ? n : 0;
			total += done;
			if (done < BATCH) {
				break;
			}
		}
		if (total > 0) {
			log.info("Tutoring: {} lesson hold(s) ran out", total);
		}
		return total;
	}

	// --- settlement ----------------------------------------------------------------------------------

	@Scheduled(cron = "0 */5 * * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.lesson-settlement", lockAtMostFor = "PT30M")
	public Integer settlementJob() {
		return settle();
	}

	/** One pass (also what tests call): how many lessons were settled or released. */
	public Integer settle() {
		Instant now = this.clock.instant();
		int settled = 0;
		int waitHours = this.settings.settlementWaitHours();
		int minPct = this.settings.minTutorPresencePct();
		// every due lesson, page by page (keyset on the end and the id): lessons still waiting for the reconciliation never hold back
		// those that are ready
		java.sql.Timestamp due = BookingStore.ts(now.minus(END_GRACE));
		java.sql.Timestamp afterEnd = null;
		UUID afterId = null;
		while (true) {
			java.util.Map<String, Object> params = new java.util.HashMap<>();
			params.put("due", due);
			params.put("n", BATCH);
			params.put("aEnd", afterEnd);
			params.put("aId", afterId);
			List<Booking> page = this.store.list("""
					where b.status in ('CONFIRMED', 'IN_PROGRESS') and b.ends_at <= :due
					  and (cast(:aEnd as timestamptz) is null or (b.ends_at, b.id) > (cast(:aEnd as timestamptz), cast(:aId as uuid)))
					order by b.ends_at, b.id limit :n""", params);
			for (Booking b : page) {
				if (settleOne(b.id(), waitHours, minPct)) {
					settled++;
				}
			}
			if (page.size() < BATCH) {
				break;
			}
			Booking last = page.get(page.size() - 1);
			afterEnd = BookingStore.ts(last.endsAt());
			afterId = last.id();
		}
		int released = 0;
		List<Booking> completed = this.store.list("""
				where b.status = 'COMPLETED' and b.completed_at <= :before
				  and not exists (select 1 from tutor_wallet_entries w where w.booking_id = b.id and w.entry_type in ('EARNING_RELEASED', 'REVERSAL'))
				order by b.completed_at, b.id limit :n""", Map.of("before", BookingStore.ts(now.minus(Duration.ofDays(this.settings.earningsHoldDays()))), "n", BATCH));
		for (Booking b : completed) {
			if (releaseOne(b.id())) {
				released++;
			}
		}
		if (settled + released > 0) {
			log.info("Tutoring: {} lesson(s) settled, {} earning(s) released", settled, released);
		}
		return settled + released;
	}

	/**
	 * Decides one lesson from the classroom's presence; false when it is not due yet or was decided meanwhile. The tutor counts as
	 * present only with verified presence of at least {@code minPct} percent of the scheduled minutes.
	 */
	boolean settleOne(UUID bookingId, int waitHours, int minPct) {
		// read the presence outside the money transaction (the classroom has its own reads)
		Booking peek = this.store.find(bookingId, false).orElse(null);
		if (peek == null || (peek.status() != BookingStatus.CONFIRMED && peek.status() != BookingStatus.IN_PROGRESS)) {
			return false;
		}
		Instant now = this.clock.instant();
		List<SeatAttendance> seats = this.classroom.attendance(LessonLifecycle.OWNER_TYPE, bookingId);
		boolean waited = !now.isBefore(peek.endsAt().plus(Duration.ofHours(waitHours)));
		if (!seats.isEmpty() && !waited && !this.classroom.reconciled(LessonLifecycle.OWNER_TYPE, bookingId)) {
			return false;
		}
		long hostSeconds = seats.stream().filter((s) -> s.role() == SeatRole.HOST && s.present()).mapToLong(SeatAttendance::seconds).sum();
		boolean tutorPresent = LessonMoney.tutorTaught(hostSeconds, peek.durationMinutes(), minPct);
		Boolean done = this.tx.execute((status) -> {
			Booking b = this.store.find(bookingId, true).orElse(null);
			if (b == null || (b.status() != BookingStatus.CONFIRMED && b.status() != BookingStatus.IN_PROGRESS)) {
				return false;
			}
			if (tutorPresent) {
				this.lifecycle.complete(b, now);
			}
			else {
				this.lifecycle.refund(b, "TUTOR_ABSENT", null, "TUTOR_ABSENT", now);
			}
			return true;
		});
		return Boolean.TRUE.equals(done);
	}

	private boolean releaseOne(UUID bookingId) {
		Boolean done = this.tx.execute((status) -> {
			Booking b = this.store.find(bookingId, true).orElse(null);
			if (b == null || b.status() != BookingStatus.COMPLETED) {
				return false;
			}
			if (this.wallet.released(b, this.clock.instant())) {
				this.notices.released(b);
				return true;
			}
			return false;
		});
		return Boolean.TRUE.equals(done);
	}

	// --- reminders -----------------------------------------------------------------------------------

	@Scheduled(cron = "15 */5 * * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.lesson-reminders", lockAtMostFor = "PT10M")
	public Integer reminderJob() {
		return remind();
	}

	/** One pass: how many reminders were sent. */
	public Integer remind() {
		Instant now = this.clock.instant();
		int sent = 0;
		// a day ahead: only lessons booked well before (a lesson booked for tomorrow afternoon was just confirmed: no reminder needed)
		List<Booking> day = this.store.list("""
				where b.status = 'CONFIRMED' and b.starts_at > :soon and b.starts_at <= :day and b.confirmed_at <= b.starts_at - interval '24 hours'
				order by b.starts_at, b.id limit :n""",
				Map.of("soon", BookingStore.ts(now.plus(Duration.ofHours(1))), "day", BookingStore.ts(now.plus(Duration.ofHours(24))), "n", BATCH));
		for (Booking b : day) {
			sent += remindOne(b.id(), "24H", java.util.EnumSet.of(BookingStatus.CONFIRMED));
		}
		List<Booking> soon = this.store.list("""
				where b.status in ('CONFIRMED', 'IN_PROGRESS') and b.starts_at > :now and b.starts_at <= :soon order by b.starts_at, b.id limit :n""",
				Map.of("now", BookingStore.ts(now), "soon", BookingStore.ts(now.plus(Duration.ofMinutes(15))), "n", BATCH));
		for (Booking b : soon) {
			sent += remindOne(b.id(), "15M", java.util.EnumSet.of(BookingStatus.CONFIRMED, BookingStatus.IN_PROGRESS));
		}
		return sent;
	}

	/** Whether the booking is, now, in the window the reminder of that kind is for (the listing's own conditions). */
	static boolean inWindow(Booking b, String kind, Instant now) {
		if ("24H".equals(kind)) {
			return b.startsAt().isAfter(now.plus(Duration.ofHours(1))) && !b.startsAt().isAfter(now.plus(Duration.ofHours(24)))
					&& b.confirmedAt() != null && !b.confirmedAt().isAfter(b.startsAt().minus(Duration.ofHours(24)));
		}
		return b.startsAt().isAfter(now) && !b.startsAt().isAfter(now.plus(Duration.ofMinutes(15)));
	}

	/** One reminder, the booking re-read under its row lock: a lesson cancelled since it was listed gets none. */
	private int remindOne(UUID bookingId, String kind, java.util.Set<BookingStatus> statuses) {
		Instant now = this.clock.instant();
		Integer n = this.tx.execute((s) -> this.store.find(bookingId, true)
			.filter((b) -> statuses.contains(b.status()))
			// the window is asked again under the lock: a lesson moved since it was listed is not reminded for its old time
			.filter((b) -> inWindow(b, kind, now))
			.map((b) -> this.notices.reminder(b, kind))
			.orElse(0));
		return (n != null) ? n : 0;
	}

}
