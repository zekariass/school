package com.nemaz.school.grading.application;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.ExamSittingChanged;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The reminder to the guardians of the students who sit an online exam (M42 follow-up 2, owner decision of 16 December 2026): from
 * {@link #LEAD} (a day) before the exam opens, each guardian is told once that it is coming up.
 *
 * <p>
 * <b>Text:</b> the exam's title and its opening time in the class's zone, nothing else (never a child's name, a question, an access code, a
 * network or a mark). <b>Who:</b> the guardians of the class's students who are ACTIVE in the class and the school, through an ACTIVE link
 * that is not custody-restricted, allows academics and allows notifications, read when the job runs (a link restricted or revoked since is
 * never told). The guardian's own preferences and quiet hours are the notification type's ({@code EXAM_GUARDIAN_REMINDER} may be switched
 * off by the person and is deferred in quiet hours). <b>Once:</b> per guardian, exam <i>and opening time</i>: the notification's source is a
 * name-based id of the sitting and the opening time, checked with {@code alreadyNotified}, and {@code exam_sittings.guardian_reminded_for}
 * holds the time the sitting was last handled for. A reschedule therefore re-arms the reminder (the old one is taken out of the inbox);
 * a cancellation sends none and takes back one that was sent or is still held back for quiet hours. Only a sitting whose exam is given
 * (published, not closed early) and that has not opened yet is reminded, and only while {@code grading} and {@code exams} are on.
 */
@Component
public class ExamReminders {

	static final String TYPE = "EXAM_GUARDIAN_REMINDER";

	static final String SOURCE = "exam_reminder";

	/** How long before the opening the reminder starts: the day before. */
	static final Duration LEAD = Duration.ofHours(24);

	private static final int BATCH = 200;

	private final NotificationService notifications;

	private final JdbcClient jdbc;

	private final ExamAccess exams;

	private final TransactionTemplate tx;

	private final Clock clock;

	ExamReminders(NotificationService notifications, JdbcClient jdbc, ExamAccess exams, TransactionTemplate tx, Clock clock) {
		this.notifications = notifications;
		this.jdbc = jdbc;
		this.exams = exams;
		this.tx = tx;
		this.clock = clock;
	}

	@Scheduled(cron = "20 * * * * *", zone = "UTC")
	@SchedulerLock(name = "grading.exam-reminders", lockAtMostFor = "PT10M")
	public Integer remindJob() {
		return remind();
	}

	/**
	 * One pass (also what tests call): reminds the guardians of every sitting that opens within the next day and has not been handled for
	 * its current opening time. Returns how many sittings were handled (a sitting nobody can be told about is handled too, so it is not
	 * read again until it moves).
	 */
	public Integer remind() {
		Instant now = this.clock.instant();
		int handled = 0;
		Timestamp afterAt = Timestamp.from(Instant.EPOCH);
		UUID afterId = new UUID(0, 0);
		while (true) {
			List<Due> due = due(now, afterAt, afterId);
			for (Due d : due) {
				handled += remindOne(d.id());
			}
			if (due.size() < BATCH) {
				break;
			}
			Due last = due.getLast();
			afterAt = Timestamp.from(last.opensAt());
			afterId = last.id();
		}
		return handled;
	}

	private record Due(UUID id, Instant opensAt) {
	}

	private List<Due> due(Instant now, Timestamp afterAt, UUID afterId) {
		// a keyset walk, so that a sitting that cannot be handled yet (its school switched exams off) never hides the ones behind it
		return this.jdbc.sql("""
				select es.id, es.opens_at from exam_sittings es join quizzes q on q.id = es.quiz_id
				where es.status = 'SCHEDULED' and q.status = 'PUBLISHED' and q.closed_at is null and es.opened_notified_at is null
				  and es.opens_at > :now and es.opens_at <= :horizon
				  and (es.guardian_reminded_for is null or es.guardian_reminded_for <> es.opens_at)
				  and (es.opens_at, es.id) > (:afterAt, :afterId)
				order by es.opens_at, es.id limit :n""")
			.param("now", Timestamp.from(now))
			.param("horizon", Timestamp.from(now.plus(LEAD)))
			.param("afterAt", afterAt)
			.param("afterId", afterId)
			.param("n", BATCH)
			.query((rs, i) -> new Due(Rows.uuid(rs, "id"), Rows.instant(rs, "opens_at")))
			.list();
	}

	private record Held(UUID schoolId, UUID classId, String title, Instant opensAt, Instant remindedFor, String status, ZoneId zone) {
	}

	/** One sitting in its own transaction: tells the guardians and writes the opening time it was told for. */
	private int remindOne(UUID sittingId) {
		Integer done = this.tx.execute((status) -> {
			Held h = held(sittingId);
			if (h == null || !h.status().equals("SCHEDULED") || !this.exams.enabled(h.schoolId())) {
				return 0;
			}
			Instant now = this.clock.instant();
			if (!h.opensAt().isAfter(now) || h.opensAt().isAfter(now.plus(LEAD)) || (h.remindedFor() != null && ExamSittingService.sameMoment(h.remindedFor(), h.opensAt()))) {
				return 0;
			}
			if (h.remindedFor() != null) {
				// the exam moved after the guardians were told: the old reminder says a time that is no longer true
				takeBack(sittingId, h.remindedFor());
			}
			UUID source = sourceId(sittingId, h.opensAt());
			Set<UUID> fresh = new LinkedHashSet<>();
			for (UUID guardian : guardians(h)) {
				if (!this.notifications.alreadyNotified(guardian, TYPE, SOURCE, source)) {
					fresh.add(guardian);
				}
			}
			if (!fresh.isEmpty()) {
				this.notifications.notify(NotificationRequest.to(TYPE, fresh)
					.args(h.title(), ExamNotifications.format(h.opensAt(), h.zone()))
					.path("/family/exams")
					.school(h.schoolId())
					.source(SOURCE, source)
					.build());
			}
			return this.jdbc.sql("update exam_sittings set guardian_reminded_for = :for where id = :id").param("for", Timestamp.from(h.opensAt())).param("id", sittingId).update();
		});
		return (done == null) ? 0 : done;
	}

	/**
	 * A sitting that moved or was cancelled takes back the reminder it sent: it leaves the inbox and a push still held back for quiet hours is
	 * dropped. A reschedule is also handled by the job itself (it takes the old one back before it sends the new one); this is for the
	 * moment between the change and the next pass, and for a move that puts the exam out of the day's reach.
	 */
	@ApplicationModuleListener
	void on(ExamSittingChanged event) {
		if (event.kind() == ExamSittingChanged.Kind.SCHEDULED) {
			return;
		}
		Held h = held(event.sittingId());
		if (h == null || h.remindedFor() == null) {
			return;
		}
		boolean cancelled = !h.status().equals("SCHEDULED");
		if (cancelled || !ExamSittingService.sameMoment(h.remindedFor(), h.opensAt())) {
			takeBack(event.sittingId(), h.remindedFor());
		}
	}

	private void takeBack(UUID sittingId, Instant remindedFor) {
		UUID source = sourceId(sittingId, remindedFor);
		this.notifications.cancelHeldBackPushes(SOURCE, source);
		this.notifications.archiveForSource(SOURCE, source);
	}

	/** The guardians who may be told: ACTIVE, unrestricted links that allow academics and notifications, of the class's ACTIVE students. */
	private List<UUID> guardians(Held h) {
		return this.jdbc.sql("""
				select distinct sg.guardian_id from class_students cs
				join school_students ss on ss.student_id = cs.student_id and ss.school_id = :school and ss.status = 'ACTIVE'
				join student_guardians sg on sg.student_id = cs.student_id
				where cs.class_id = :class and cs.status = 'ACTIVE'
				  and sg.status = 'ACTIVE' and not sg.custody_restricted and sg.can_view_academics and sg.can_receive_notifications""")
			.param("school", h.schoolId())
			.param("class", h.classId())
			.query(UUID.class)
			.list();
	}

	private Held held(UUID sittingId) {
		return this.jdbc.sql("""
				select es.school_id, es.class_id, q.title, es.opens_at, es.guardian_reminded_for, es.status, coalesce(c.timezone, sc.timezone) as zone
				from exam_sittings es join quizzes q on q.id = es.quiz_id join schools sc on sc.id = es.school_id
				join classes cl on cl.id = es.class_id left join campuses c on c.id = cl.campus_id and c.school_id = es.school_id
				where es.id = :id""")
			.param("id", sittingId)
			.query((rs, i) -> new Held(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "class_id"), rs.getString("title"), Rows.instant(rs, "opens_at"),
					Rows.instant(rs, "guardian_reminded_for"), rs.getString("status"), ZoneId.of(rs.getString("zone"))))
			.optional()
			.orElse(null);
	}

	/** One source per sitting and opening time (to the microsecond, the database's precision), so a new opening time is a new reminder. */
	static UUID sourceId(UUID sittingId, Instant opensAt) {
		long micros = Math.addExact(Math.multiplyExact(opensAt.getEpochSecond(), 1_000_000L), opensAt.getNano() / 1_000);
		return UUID.nameUUIDFromBytes((sittingId + "|" + micros).getBytes(StandardCharsets.UTF_8));
	}

}
