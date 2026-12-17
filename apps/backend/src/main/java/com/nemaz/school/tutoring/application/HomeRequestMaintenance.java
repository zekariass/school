package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The two scheduled jobs of the home tutorials (M48). Both are idempotent and every request is handled in its own transaction, so one
 * failure never stops the others; the locked methods return {@code Integer}.
 * <ul>
 * <li><b>Expiry</b> ({@code tutoring.home-request-expiry}): a REQUESTED or PROPOSED request whose {@code expires_at} has passed is
 * CANCELLED by the system (reason EXPIRED) and both sides get one generic notice. Nothing waits for this job to be on time: every
 * answer is refused once the time has passed (409 {@code tutoring.home_request_expired}).</li>
 * <li><b>Retention</b> ({@code tutoring.home-address-retention}): the family's address is erased {@code tutoring.home_address_retention_days}
 * after the last agreed lesson even if nobody closed the request (the request is then COMPLETED by the system), and the requirements
 * text of a request that ended is erased after the same period. An address is already gone the moment a request ends for any other
 * reason ({@link HomeRequestService}); this job is the backstop for what nobody ended.</li>
 * </ul>
 */
@Component
public class HomeRequestMaintenance {

	private static final Logger log = LoggerFactory.getLogger(HomeRequestMaintenance.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final SettingsService settings;

	private final NotificationService notifications;

	private final HomeLessonBlocks blocks;

	private final AuditLog audit;

	private final TransactionTemplate tx;

	private final Clock clock;

	HomeRequestMaintenance(JdbcClient jdbc, SettingsService settings, NotificationService notifications, HomeLessonBlocks blocks, AuditLog audit, TransactionTemplate tx,
			Clock clock) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.notifications = notifications;
		this.blocks = blocks;
		this.audit = audit;
		this.tx = tx;
		this.clock = clock;
	}

	@Scheduled(cron = "0 */10 * * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.home-request-expiry", lockAtMostFor = "PT9M")
	public Integer expiryJob() {
		return expire();
	}

	@Scheduled(cron = "0 50 * * * *", zone = "UTC")
	@SchedulerLock(name = "tutoring.home-address-retention", lockAtMostFor = "PT50M")
	public Integer retentionJob() {
		return retain();
	}

	/** One expiry pass (also what tests call): how many requests were cancelled. */
	public Integer expire() {
		Timestamp now = Timestamp.from(this.clock.instant());
		List<UUID> due = this.jdbc.sql("""
				select id from tutoring_home_requests where status in ('REQUESTED', 'PROPOSED') and expires_at <= :now order by expires_at, id limit :n""")
			.param("now", now)
			.param("n", BATCH)
			.query(UUID.class)
			.list();
		int done = 0;
		for (UUID id : due) {
			try {
				Boolean expired = this.tx.execute((status) -> expireOne(id, now));
				if (Boolean.TRUE.equals(expired)) {
					done++;
				}
			}
			catch (RuntimeException ex) {
				log.warn("Home request expiry failed for one request: {}", ex.getClass().getSimpleName());
			}
		}
		return done;
	}

	/**
	 * The requests of one adult for one tutor whose time has run out, ended now (the same move as {@link #expire}), so that a new request is not refused
	 * because of one that was waiting for the job. Joins the caller's transaction.
	 */
	void expireDue(UUID requestedBy, UUID tutorId) {
		Timestamp now = Timestamp.from(this.clock.instant());
		List<UUID> due = this.jdbc.sql("""
				select id from tutoring_home_requests where requested_by = :u and tutor_id = :t and status in ('REQUESTED', 'PROPOSED') and expires_at <= :now""")
			.param("u", requestedBy)
			.param("t", tutorId)
			.param("now", now)
			.query(UUID.class)
			.list();
		for (UUID id : due) {
			expireOne(id, now);
		}
	}

	private boolean expireOne(UUID id, Timestamp now) {
		record Pair(UUID family, UUID tutor) {
		}
		Pair pair = this.jdbc.sql("""
				select requested_by, tutor_id from tutoring_home_requests
				 where id = :id and status in ('REQUESTED', 'PROPOSED') and expires_at <= :now for update skip locked""")
			.param("id", id)
			.param("now", now)
			.query((rs, i) -> new Pair(rs.getObject("requested_by", UUID.class), rs.getObject("tutor_id", UUID.class)))
			.optional()
			.orElse(null);
		if (pair == null) {
			return false;
		}
		this.jdbc.sql("""
				update tutoring_home_requests set status = 'CANCELLED', closed_by = 'SYSTEM', reason_code = 'EXPIRED', closed_at = :now, expires_at = null,
				       updated_at = :now, version = version + 1 where id = :id""")
			.param("now", now)
			.param("id", id)
			.update();
		this.audit.record(AuditEntry.of("tutoring.home_request.expire", AuditOutcome.SUCCESS).target(HomeRequestService.SOURCE, id));
		this.notifications.notify(NotificationRequest.to("TUTORING_HOME_REQUEST_EXPIRED", pair.family()).path("/tutoring/home-requests/" + id).source(HomeRequestService.SOURCE, id).build());
		this.notifications.notify(NotificationRequest.to("TUTORING_HOME_REQUEST_EXPIRED", pair.tutor()).path("/tutors/me/home-requests/" + id).source(HomeRequestService.SOURCE, id).build());
		return true;
	}

	/** One retention pass (also what tests call): addresses erased plus requirements texts erased. */
	public Integer retain() {
		int days = this.settings.getInt(HomeRequestService.RETENTION_DAYS, SettingScope.platform()).orElse(30);
		Instant now = this.clock.instant();
		Timestamp cutoff = Timestamp.from(now.minus(Duration.ofDays(days)));
		List<UUID> over = this.jdbc.sql("""
				select id from tutoring_home_requests where status = 'ACCEPTED' and last_lesson_end_at < :cutoff order by last_lesson_end_at, id limit :n""")
			.param("cutoff", cutoff)
			.param("n", BATCH)
			.query(UUID.class)
			.list();
		int done = 0;
		for (UUID id : over) {
			try {
				Boolean ended = this.tx.execute((status) -> endOne(id, cutoff, Timestamp.from(now)));
				if (Boolean.TRUE.equals(ended)) {
					done++;
				}
			}
			catch (RuntimeException ex) {
				log.warn("Home address retention failed for one request: {}", ex.getClass().getSimpleName());
			}
		}
		Integer texts = this.tx.execute((status) -> this.jdbc.sql("""
				update tutoring_home_requests set requirements = null, updated_at = :now
				 where requirements is not null and closed_at is not null and closed_at < :cutoff""")
			.param("now", Timestamp.from(now))
			.param("cutoff", cutoff)
			.update());
		return done + ((texts == null) ? 0 : texts);
	}

	private boolean endOne(UUID id, Timestamp cutoff, Timestamp now) {
		int changed = this.jdbc.sql("""
				update tutoring_home_requests set status = 'COMPLETED', closed_by = 'SYSTEM', closed_at = :now, expires_at = null,
				       address_envelope = null, address_set_at = null, updated_at = :now, version = version + 1
				 where id = :id and status = 'ACCEPTED' and last_lesson_end_at < :cutoff""")
			.param("now", now)
			.param("id", id)
			.param("cutoff", cutoff)
			.update();
		if (changed == 0) {
			return false;
		}
		this.blocks.releaseAll(id);
		this.audit.record(AuditEntry.of("tutoring.home_address.erase", AuditOutcome.SUCCESS).target(HomeRequestService.SOURCE, id).metadata("reason", "RETENTION"));
		return true;
	}

}
