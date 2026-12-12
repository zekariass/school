package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.classroom.SeatAttendance;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupModels.SessionStatus;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The recurring work of group classes (ShedLock, every job returns {@code Integer}); each section is handled in its own short transaction
 * under its row lock, re-read there, so a job that runs twice (or with a request) changes nothing twice.
 * <ul>
 * <li>{@code tutoring.group-sections} (every minute): holds that ran out become EXPIRED; a published section still below its minimum when
 * its enrolment deadline passes is CANCELLED with full refunds and notices to the families and the tutor (the tutor may move the deadline
 * once, before it passes); a day before the deadline the tutor of a section still below the minimum is told once; a section whose first
 * session started is RUNNING.</li>
 * <li>{@code tutoring.group-settlement} (every five minutes): a session is settled once its end plus 15 minutes has passed <b>and</b> the
 * classroom's nightly reconciliation covered its room, or {@code tutoring.settlement_wait_hours} passed, or it has no room (the individual
 * lessons' rule, M46). The tutor counts as present only with verified presence of at least {@code tutoring.min_tutor_presence_pct} of the
 * session's minutes. Then pending group earnings older than {@code tutoring.earnings_hold_days} are released, each under its enrolment's row
 * lock, <b>except while a dispute of that enrolment and session is open</b> (M47c: the hold lasts until operations decide).</li>
 * <li>{@code tutoring.group-reminders} (every five minutes): 24 hours before a weekly time's first session (when it was paid earlier) and 15
 * minutes before every session, to the tutor and the paying families, once each.</li>
 * </ul>
 */
@Component
public class GroupJobs {

	private static final Logger log = LoggerFactory.getLogger(GroupJobs.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final GroupStore store;

	private final GroupLifecycle lifecycle;

	private final GroupNotices notices;

	private final GroupPlaces places;

	private final GroupPlaceStore placeStore;

	private final TutorWallet wallet;

	private final LessonSettings settings;

	private final Classroom classroom;

	private final TransactionTemplate tx;

	private final Clock clock;

	GroupJobs(JdbcClient jdbc, GroupStore store, GroupLifecycle lifecycle, GroupNotices notices, GroupPlaces places, GroupPlaceStore placeStore,
			TutorWallet wallet, LessonSettings settings, Classroom classroom, TransactionTemplate tx, Clock clock) {
		this.places = places;
		this.placeStore = placeStore;
		this.jdbc = jdbc;
		this.store = store;
		this.lifecycle = lifecycle;
		this.notices = notices;
		this.wallet = wallet;
		this.settings = settings;
		this.classroom = classroom;
		this.tx = tx;
		this.clock = clock;
	}

	// --- sections --------------------------------------------------------------------------------------

	@Scheduled(cron = "45 * * * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.group-sections", lockAtMostFor = "PT5M")
	public Integer sectionsJob() {
		return sections();
	}

	/** One pass (also what tests call): holds, deadlines, warnings and starts; how many things changed. */
	public Integer sections() {
		int changed = 0;
		while (true) {
			List<UUID> touched = this.tx.execute((status) -> this.store.expireHolds(this.clock.instant(), null, BATCH));
			int n = (touched != null) ? touched.size() : 0;
			changed += n;
			if (n < BATCH) {
				break;
			}
		}
		Instant now = this.clock.instant();
		// M47d: requests for places that the tutor did not answer by their time end (both sides told once)
		while (true) {
			Integer ended = this.tx.execute((status) -> this.places.expireDue(this.clock.instant(), BATCH));
			int n = (ended != null) ? ended : 0;
			changed += n;
			if (n < BATCH) {
				break;
			}
		}
		// below the minimum when the deadline passed: cancelled with full refunds (a section whose minimum was reached is never OPEN then)
		for (Section listed : this.store.sections("where s.status = 'OPEN' and s.enrolment_deadline <= :now order by s.enrolment_deadline, s.id limit :n",
				Map.of("now", BookingStore.ts(now), "n", BATCH))) {
			Boolean done = this.tx.execute((status) -> this.store.findSection(listed.id(), true)
				.filter((s) -> s.status() == SectionStatus.OPEN && !this.clock.instant().isBefore(s.enrolmentDeadline()))
				.map((s) -> {
					this.lifecycle.cancelSection(s, "PLATFORM", null, CancelReason.MIN_NOT_REACHED, this.clock.instant(), true);
					return true;
				})
				.orElse(false));
			changed += Boolean.TRUE.equals(done) ? 1 : 0;
		}
		// a day before the deadline, still below the minimum: the tutor is told once (and again after moving the deadline)
		for (Section listed : this.store.sections("""
				where s.status = 'OPEN' and s.below_minimum_noticed_at is null and s.enrolment_deadline > :now and s.enrolment_deadline <= :day
				order by s.enrolment_deadline, s.id limit :n""", Map.of("now", BookingStore.ts(now), "day", BookingStore.ts(now.plus(Duration.ofHours(24))), "n", BATCH))) {
			this.tx.executeWithoutResult((status) -> this.store.findSection(listed.id(), true).filter((s) -> s.status() == SectionStatus.OPEN).ifPresent((s) -> {
				this.notices.belowMinimum(s);
				this.jdbc.sql("update tutoring_group_sections set below_minimum_noticed_at = :now where id = :id")
					.param("now", BookingStore.ts(this.clock.instant()))
					.param("id", s.id())
					.update();
			}));
		}
		// the first session started: RUNNING
		for (Section listed : this.store.sections("""
				where s.status in ('MIN_REACHED', 'FULL')
				  and exists (select 1 from tutoring_group_sessions x where x.section_id = s.id and x.seq = 1 and x.starts_at <= :now)
				order by s.id limit :n""", Map.of("now", BookingStore.ts(now), "n", BATCH))) {
			Boolean done = this.tx.execute((status) -> this.store.findSection(listed.id(), true).filter((s) -> s.status().beforeStart()).map((s) -> {
				this.store.move(s, SectionStatus.RUNNING, this.clock.instant(), null);
				return true;
			}).orElse(false));
			changed += Boolean.TRUE.equals(done) ? 1 : 0;
		}
		if (changed > 0) {
			log.info("Tutoring: {} group section change(s)", changed);
		}
		return changed;
	}

	// --- settlement ----------------------------------------------------------------------------------

	@Scheduled(cron = "30 */5 * * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.group-settlement", lockAtMostFor = "PT30M")
	public Integer settlementJob() {
		return settle();
	}

	/** One pass (also what tests call): how many sessions were settled and session earnings released. */
	public Integer settle() {
		Instant now = this.clock.instant();
		int waitHours = this.settings.settlementWaitHours();
		int minPct = this.settings.minTutorPresencePct();
		int settled = 0;
		java.sql.Timestamp due = BookingStore.ts(now.minus(LessonJobs.END_GRACE));
		java.sql.Timestamp afterEnd = null;
		UUID afterId = null;
		while (true) {
			Map<String, Object> params = new HashMap<>();
			params.put("due", due);
			params.put("n", BATCH);
			params.put("aEnd", afterEnd);
			params.put("aId", afterId);
			record Due(UUID id, java.sql.Timestamp endsAt) {
			}
			var statement = this.jdbc.sql("""
					select x.id, x.ends_at from tutoring_group_sessions x join tutoring_group_sections s on s.id = x.section_id
					 where x.status = 'SCHEDULED' and x.ends_at <= :due and s.status in ('RUNNING', 'CANCELLED', 'MIN_REACHED', 'FULL')
					   and (cast(:aEnd as timestamptz) is null or (x.ends_at, x.id) > (cast(:aEnd as timestamptz), cast(:aId as uuid)))
					 order by x.ends_at, x.id limit :n""");
			for (var e : params.entrySet()) {
				statement = statement.param(e.getKey(), e.getValue());
			}
			List<Due> page = statement.query((rs, i) -> new Due(Rows.uuid(rs, "id"), rs.getTimestamp("ends_at"))).list();
			for (Due d : page) {
				if (settleOne(d.id(), waitHours, minPct)) {
					settled++;
				}
			}
			if (page.size() < BATCH) {
				break;
			}
			afterEnd = page.get(page.size() - 1).endsAt();
			afterId = page.get(page.size() - 1).id();
		}
		int released = 0;
		Instant before = this.clock.instant().minus(Duration.ofDays(this.settings.earningsHoldDays()));
		Instant afterAt = null;
		UUID afterEntry = null;
		while (true) {
			List<TutorWallet.GroupPending> page = this.wallet.dueGroupEarnings(before, afterAt, afterEntry, BATCH);
			for (TutorWallet.GroupPending p : page) {
				if (releaseOne(p.enrolmentId(), p.sessionId())) {
					released++;
				}
			}
			if (page.size() < BATCH) {
				break;
			}
			afterAt = page.get(page.size() - 1).createdAt();
			afterEntry = page.get(page.size() - 1).entryId();
		}
		if (settled + released > 0) {
			log.info("Tutoring: {} group session(s) settled, {} session earning(s) released", settled, released);
		}
		return settled + released;
	}

	/**
	 * Releases one enrolment's earning of one session in its own short transaction <b>under the enrolment's row lock</b> (M47c), the lock a
	 * dispute, its decision and a platform refund of the session also take (after the section's): so a release and a dispute (or a refund)
	 * never interleave, and whichever comes second sees what the first wrote. Asked again under the lock: no open dispute, not released or
	 * reversed meanwhile. This transaction holds no other row lock, so it cannot take part in a lock cycle. One notice per session.
	 */
	boolean releaseOne(UUID enrolmentId, UUID sessionId) {
		Boolean done = this.tx.execute((status) -> {
			Enrolment e = this.store.findEnrolment(enrolmentId, true).orElse(null);
			if (e == null || this.store.openDispute(enrolmentId, sessionId)) {
				return false;
			}
			if (this.wallet.releaseSession(e, sessionId, this.clock.instant())) {
				this.notices.released(e.tutorId(), sessionId);
				return true;
			}
			return false;
		});
		return Boolean.TRUE.equals(done);
	}

	/**
	 * Decides one session from the classroom's presence; false when it is not due yet or was decided meanwhile. The tutor counts as present
	 * only with verified presence of at least {@code minPct} percent of the session's minutes.
	 */
	boolean settleOne(UUID sessionId, int waitHours, int minPct) {
		Session peek = this.store.findSession(sessionId, false).orElse(null);
		if (peek == null || peek.status() != SessionStatus.SCHEDULED) {
			return false;
		}
		Instant now = this.clock.instant();
		Section sectionPeek = this.store.findSection(peek.sectionId(), false).orElse(null);
		if (sectionPeek != null && sectionPeek.home()) {
			return settleHome(sessionId, now);
		}
		List<SeatAttendance> seats = this.classroom.attendance(GroupLifecycle.OWNER_TYPE, sessionId);
		boolean waited = !now.isBefore(peek.endsAt().plus(Duration.ofHours(waitHours)));
		if (!seats.isEmpty() && !waited && !this.classroom.reconciled(GroupLifecycle.OWNER_TYPE, sessionId)) {
			return false;
		}
		long hostSeconds = seats.stream().filter((s) -> s.role() == SeatRole.HOST && s.present()).mapToLong(SeatAttendance::seconds).sum();
		int minutes = (int) Duration.between(peek.startsAt(), peek.endsAt()).toMinutes();
		boolean tutorPresent = LessonMoney.tutorTaught(hostSeconds, minutes, minPct);
		Boolean done = this.tx.execute((status) -> {
			Section s = this.store.findSection(peek.sectionId(), true).orElse(null);
			Session session = this.store.findSession(sessionId, true).orElse(null);
			if (s == null || session == null || session.status() != SessionStatus.SCHEDULED) {
				return false;
			}
			// a session whose weekly time never left the seats (the job runs late) starts the section first
			if (s.status().beforeStart()) {
				this.store.move(s, SectionStatus.RUNNING, now, null);
				s = this.store.findSection(s.id(), true).orElseThrow();
			}
			this.lifecycle.settleSession(s, session, tutorPresent, now);
			return true;
		});
		return Boolean.TRUE.equals(done);
	}

	/** A session of a HOME time (M47d) has no classroom to read: it took place; no money moves. */
	private boolean settleHome(UUID sessionId, Instant now) {
		Boolean done = this.tx.execute((status) -> {
			Session peek = this.store.findSession(sessionId, false).orElse(null);
			if (peek == null) {
				return false;
			}
			Section s = this.store.findSection(peek.sectionId(), true).orElse(null);
			Session session = this.store.findSession(sessionId, true).orElse(null);
			if (s == null || session == null || session.status() != SessionStatus.SCHEDULED) {
				return false;
			}
			if (s.status().beforeStart()) {
				this.store.move(s, SectionStatus.RUNNING, now, null);
				s = this.store.findSection(s.id(), true).orElseThrow();
			}
			this.lifecycle.settleHomeSession(s, session, now);
			return true;
		});
		return Boolean.TRUE.equals(done);
	}

	// --- the venue's retention backstop (M47d) ---------------------------------------------------------------

	@Scheduled(cron = "10 25 * * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.group-venue-retention", lockAtMostFor = "PT30M")
	public Integer venueRetentionJob() {
		return eraseStaleVenues();
	}

	/**
	 * One pass (also what tests call): a venue still sealed on a HOME weekly time that nobody ended and whose last session is more than the
	 * retention period past (or on a draft whose first session is long past) is erased. Normally the venue goes with the weekly time's end
	 * in the same transaction; this is the backstop. How many were erased.
	 */
	public Integer eraseStaleVenues() {
		Integer erased = this.tx.execute((status) -> this.places.eraseStaleVenues(this.clock.instant()));
		int n = (erased != null) ? erased : 0;
		if (n > 0) {
			log.info("Tutoring: {} stale group venue(s) erased", n);
		}
		return n;
	}

	// --- reminders -----------------------------------------------------------------------------------

	@Scheduled(cron = "20 */5 * * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.group-reminders", lockAtMostFor = "PT10M")
	public Integer reminderJob() {
		return remind();
	}

	/** One pass: how many reminders were sent. */
	public Integer remind() {
		Instant now = this.clock.instant();
		int sent = 0;
		record Upcoming(UUID id, String kind) {
		}
		List<Upcoming> due = this.jdbc.sql("""
				select x.id, '24H' as kind from tutoring_group_sessions x join tutoring_group_sections s on s.id = x.section_id
				 where x.status = 'SCHEDULED' and x.seq = 1 and s.status in ('MIN_REACHED', 'FULL', 'RUNNING') and x.starts_at > :soon and x.starts_at <= :day
				union all
				select x.id, '15M' from tutoring_group_sessions x join tutoring_group_sections s on s.id = x.section_id
				 where x.status = 'SCHEDULED' and s.status in ('MIN_REACHED', 'FULL', 'RUNNING') and x.starts_at > :now and x.starts_at <= :quarter
				 limit :n""")
			.param("soon", BookingStore.ts(now.plus(Duration.ofHours(1))))
			.param("day", BookingStore.ts(now.plus(Duration.ofHours(24))))
			.param("now", BookingStore.ts(now))
			.param("quarter", BookingStore.ts(now.plus(Duration.ofMinutes(15))))
			.param("n", BATCH)
			.query((rs, i) -> new Upcoming(Rows.uuid(rs, "id"), rs.getString("kind")))
			.list();
		for (Upcoming u : due) {
			Integer n = this.tx.execute((status) -> remindOne(u.id(), u.kind()));
			sent += (n != null) ? n : 0;
		}
		return sent;
	}

	/** One session's reminder to its tutor and paying families, re-read under the section's lock; 24 hours ahead only for families who paid earlier. */
	private int remindOne(UUID sessionId, String kind) {
		Session peek = this.store.findSession(sessionId, false).orElse(null);
		if (peek == null) {
			return 0;
		}
		Section s = this.store.findSection(peek.sectionId(), true).orElse(null);
		Session session = this.store.findSession(sessionId, false).orElse(null);
		if (s == null || session == null || session.status() != SessionStatus.SCHEDULED
				|| !(s.status() == SectionStatus.MIN_REACHED || s.status() == SectionStatus.FULL || s.status() == SectionStatus.RUNNING)) {
			return 0;
		}
		int sent = this.notices.reminder(s.tutorId(), GroupNotices.tutorPath(s.id()), session.id(), kind) ? 1 : 0;
		for (Enrolment e : this.store.enrolmentsOf(s.id(), EnrolmentStatus.CONFIRMED, EnrolmentStatus.CANCELLED)) {
			if (!e.pays(session.seq())) {
				continue;
			}
			if ("24H".equals(kind) && e.confirmedAt() != null && e.confirmedAt().isAfter(session.startsAt().minus(Duration.ofHours(24)))) {
				continue;
			}
			if (this.notices.reminder(e.bookedBy(), GroupNotices.familyPath(e.id()), session.id(), kind)) {
				sent++;
			}
		}
		// M47d: the adults of the accepted places of a HOME time (the same generic reminder)
		for (GroupPlaceStore.Place p : this.placeStore.of(s.id(), GroupModels.PlaceStatus.ACCEPTED)) {
			if (this.notices.reminder(p.requestedBy(), GroupNotices.placePath(p.id()), session.id(), kind)) {
				sent++;
			}
		}
		return sent;
	}

}
