package com.nemaz.school.grading.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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
 * What an online exam tells the students who sit it (M42 follow-up): that it was scheduled, moved or cancelled (from
 * {@link ExamSittingChanged}), that it opened and that it closed (from a minute-by-minute ShedLock job: the status of a sitting is derived
 * from the clock, so no event exists for those two moments).
 *
 * <p>
 * <b>Text:</b> the exam's title and a time in the class's zone, nothing else: never a question, an access code, a place on the network,
 * a mark or a person's name. <b>Who:</b> the ACTIVE students of the class (ACTIVE in the school); guardians are not told, as for
 * {@code QUIZ_GIVEN} (M18b): they read the exam in the family's list. <b>When:</b> only while the school's {@code grading} and
 * {@code exams} features are on; what is true is re-read when the handler or the job runs (a sitting that was cancelled, moved again
 * or closed meanwhile is not announced). Every recipient is told once per source ({@code alreadyNotified}: delivery is at least
 * once and the job repeats).
 */
@Component
public class ExamNotifications {

	static final String SCHEDULED = "EXAM_SCHEDULED";

	static final String RESCHEDULED = "EXAM_RESCHEDULED";

	static final String CANCELLED = "EXAM_CANCELLED";

	static final String OPENED = "EXAM_OPENED";

	static final String CLOSED = "EXAM_CLOSED";

	private static final String CHANGE_SOURCE = "exam_sitting_change";

	private static final String SITTING_SOURCE = "exam_sitting";

	/** A moment older than this is not announced any more (the job was off for a long time): a notice of last week's opening helps nobody. */
	static final Duration STALE = Duration.ofHours(6);

	private static final int BATCH = 200;

	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

	private final NotificationService notifications;

	private final JdbcClient jdbc;

	private final ExamAccess exams;

	private final TransactionTemplate tx;

	private final Clock clock;

	ExamNotifications(NotificationService notifications, JdbcClient jdbc, ExamAccess exams, TransactionTemplate tx, Clock clock) {
		this.notifications = notifications;
		this.jdbc = jdbc;
		this.exams = exams;
		this.tx = tx;
		this.clock = clock;
	}

	/** What the notice needs of a sitting; read again at the time the notice is sent. */
	private record Notice(UUID schoolId, UUID classId, UUID sittingId, String title, Instant opensAt, Instant closesAt, Instant closedAt, ZoneId zone, String status) {

		/** When the exam ended: its closing time, or the earlier moment its quiz was closed. */
		Instant end() {
			return (this.closedAt != null && this.closedAt.isBefore(this.closesAt)) ? this.closedAt : this.closesAt;
		}

	}

	// --- scheduled, moved, cancelled ----------------------------------------------------------------------------------------------

	@ApplicationModuleListener
	void on(ExamSittingChanged event) {
		if (!this.exams.enabled(event.schoolId())) {
			return;
		}
		Notice n = notice(event.sittingId());
		if (n == null) {
			return;
		}
		String type;
		String time;
		switch (event.kind()) {
			case SCHEDULED, RESCHEDULED -> {
				if (!n.status().equals("SCHEDULED")) {
					return; // cancelled since
				}
				type = (event.kind() == ExamSittingChanged.Kind.SCHEDULED) ? SCHEDULED : RESCHEDULED;
				time = format(n.opensAt(), n.zone());
			}
			case CANCELLED -> {
				if (!n.status().equals("CANCELLED")) {
					return;
				}
				type = CANCELLED;
				time = format(n.opensAt(), n.zone());
			}
			default -> {
				return;
			}
		}
		send(type, n, time, CHANGE_SOURCE, event.eventId());
	}

	// --- opened and closed ------------------------------------------------------------------------------------------------------------

	@Scheduled(cron = "40 * * * * *", zone = "UTC")
	@SchedulerLock(name = "grading.exam-notices", lockAtMostFor = "PT10M")
	public Integer announceJob() {
		return announce();
	}

	/**
	 * One pass (also what tests call): tells the students of each sitting that opened, and of each that closed (at its closing time, or when
	 * its quiz was closed early), within the last {@link #STALE} hours and not told yet ({@code opened_notified_at},
	 * {@code closed_notified_at}). Returns how many sittings were announced.
	 */
	public Integer announce() {
		Instant now = this.clock.instant();
		int announced = 0;
		for (String type : List.of(OPENED, CLOSED)) {
			// a keyset walk, so that sittings that cannot be announced yet (their school switched exams off) never hide those behind them
			Timestamp afterAt = Timestamp.from(Instant.EPOCH);
			UUID afterId = new UUID(0, 0);
			while (true) {
				List<Due> due = due(type, now, afterAt, afterId);
				for (Due d : due) {
					announced += announceOne(d.id(), type);
				}
				if (due.size() < BATCH) {
					break;
				}
				Due last = due.getLast();
				afterAt = Timestamp.from(last.at());
				afterId = last.id();
			}
		}
		return announced;
	}

	private record Due(UUID id, Instant at) {
	}

	private List<Due> due(String type, Instant now, Timestamp afterAt, UUID afterId) {
		Timestamp from = Timestamp.from(now.minus(STALE));
		Timestamp at = Timestamp.from(now);
		boolean opening = type.equals(OPENED);
		// the end is the closing time or an earlier early close, and only a sitting that did open is announced as closed
		String moment = opening ? "es.opens_at" : "least(es.closes_at, coalesce(q.closed_at, es.closes_at))";
		String where = opening
				? "es.opened_notified_at is null and es.closes_at > :now and q.closed_at is null"
				: "es.closed_notified_at is null and es.closes_at > :from and " + moment + " > es.opens_at";
		return this.jdbc.sql("select es.id, " + moment + " as moment from exam_sittings es join quizzes q on q.id = es.quiz_id "
				+ "where es.status = 'SCHEDULED' and q.status = 'PUBLISHED' and " + where + " and " + moment + " <= :now and " + moment + " > :from "
				+ "and (" + moment + ", es.id) > (:afterAt, :afterId) order by " + moment + ", es.id limit :n")
			.param("now", at)
			.param("from", from)
			.param("afterAt", afterAt)
			.param("afterId", afterId)
			.param("n", BATCH)
			.query((rs, i) -> new Due(Rows.uuid(rs, "id"), Rows.instant(rs, "moment")))
			.list();
	}

	/** One sitting in its own transaction: tells its students and writes the time, so it is not looked at again. */
	private int announceOne(UUID sittingId, String type) {
		Integer done = this.tx.execute((status) -> {
			Notice n = notice(sittingId);
			if (n == null || !n.status().equals("SCHEDULED") || !this.exams.enabled(n.schoolId())) {
				return 0;
			}
			boolean opening = type.equals(OPENED);
			Instant when = opening ? n.opensAt() : n.end();
			send(type, n, format(when, n.zone()), SITTING_SOURCE, sittingId);
			return this.jdbc.sql("update exam_sittings set " + (opening ? "opened_notified_at" : "closed_notified_at") + " = :at where id = :id and "
					+ (opening ? "opened_notified_at" : "closed_notified_at") + " is null")
				.param("at", Timestamp.from(this.clock.instant()))
				.param("id", sittingId)
				.update();
		});
		return (done == null) ? 0 : done;
	}


	// --- shared ---------------------------------------------------------------------------------------------------------------------------

	private int send(String type, Notice n, String time, String sourceType, UUID sourceId) {
		Set<UUID> fresh = new LinkedHashSet<>();
		for (UUID student : students(n)) {
			if (!this.notifications.alreadyNotified(student, type, sourceType, sourceId)) {
				fresh.add(student);
			}
		}
		if (fresh.isEmpty()) {
			return 0;
		}
		return this.notifications.notify(NotificationRequest.to(type, fresh)
			.args(n.title(), time)
			.path("/exams")
			.school(n.schoolId())
			.source(sourceType, sourceId)
			.build())
			.size();
	}

	private List<UUID> students(Notice n) {
		return this.jdbc.sql("""
				select cs.student_id from class_students cs
				join school_students ss on ss.student_id = cs.student_id and ss.school_id = :school and ss.status = 'ACTIVE'
				where cs.class_id = :class and cs.status = 'ACTIVE'""")
			.param("school", n.schoolId())
			.param("class", n.classId())
			.query(UUID.class)
			.list();
	}

	private Notice notice(UUID sittingId) {
		return this.jdbc.sql("""
				select es.school_id, es.class_id, es.id, q.title, es.opens_at, es.closes_at, q.closed_at, es.status, coalesce(c.timezone, sc.timezone) as zone
				from exam_sittings es join quizzes q on q.id = es.quiz_id join schools sc on sc.id = es.school_id
				join classes cl on cl.id = es.class_id left join campuses c on c.id = cl.campus_id and c.school_id = es.school_id
				where es.id = :id""")
			.param("id", sittingId)
			.query((rs, i) -> new Notice(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "id"), rs.getString("title"),
					Rows.instant(rs, "opens_at"), Rows.instant(rs, "closes_at"), Rows.instant(rs, "closed_at"), ZoneId.of(rs.getString("zone")),
					rs.getString("status")))
			.optional()
			.orElse(null);
	}

	/** The time in the class's zone, language-neutral: {@code 2026-12-03 09:00}. */
	static String format(Instant when, ZoneId zone) {
		return DATE_TIME.format(when.atZone(zone));
	}

}
