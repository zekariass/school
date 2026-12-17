package com.nemaz.school.tutors.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.governance.LegalHolds;
import com.nemaz.school.governance.RetentionAction;
import com.nemaz.school.governance.RetentionPolicies;
import com.nemaz.school.governance.RetentionPolicies.RetentionRule;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.media.MediaService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The retention of rejected verification requests (category {@code TUTOR_REJECTED_REQUESTS}, action DELETE, M21a rules): a request
 * that a reviewer REJECTED, with its documents, is removed once the platform policy's period has passed since the decision, and
 * the identity files that belonged only to it are discarded. A tutor's current (VERIFIED, pending or draft) requests and the
 * documents of a verified tutor are never touched here: they go with the profile (erasure, {@link TutorDataSubject}). Skips
 * tutors under a legal hold; does nothing while {@code governance.retention.enabled} is off for the platform. The data has no
 * school, so the platform policy applies. Idempotent; logs counts only.
 */
@Component
public class TutorRetention implements RetentionPurge {

	static final String CATEGORY = "TUTOR_REJECTED_REQUESTS";

	private static final Logger log = LoggerFactory.getLogger(TutorRetention.class);

	private static final int BATCH = 100;

	private final JdbcClient jdbc;

	private final RetentionPolicies policies;

	private final LegalHolds holds;

	private final MediaService media;

	private final TransactionTemplate tx;

	private final Clock clock;

	/** M27a: how long the ban markers of tutors removed by a confirmed moderation case are kept (a platform setting). */
	static final String BAN_RETENTION_SETTING = "tutor_listing.ban_marker_retention_days";

	private final TutorBanMarkers bans;

	private final com.nemaz.school.tenancy.SettingsService settings;

	TutorRetention(JdbcClient jdbc, RetentionPolicies policies, LegalHolds holds, MediaService media, TransactionTemplate tx, Clock clock,
			TutorBanMarkers bans, com.nemaz.school.tenancy.SettingsService settings) {
		this.bans = bans;
		this.settings = settings;
		this.jdbc = jdbc;
		this.policies = policies;
		this.holds = holds;
		this.media = media;
		this.tx = tx;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "tutors";
	}

	@Override
	public Map<String, RetentionAction> categories() {
		return Map.of(CATEGORY, RetentionAction.DELETE);
	}

	@Scheduled(cron = "0 15 5 * * *", zone = "UTC")
	@SchedulerLock(name = "tutors.retention", lockAtMostFor = "PT30M")
	public Integer retentionJob() {
		return purgeExpired();
	}

	@Override
	public Integer purgeExpired() {
		if (!this.policies.enabled(null)) {
			return 0;
		}
		Instant now = this.clock.instant();
		int days = this.settings.getInt(BAN_RETENTION_SETTING, com.nemaz.school.tenancy.SettingScope.platform()).orElse(3650);
		Integer purged = this.tx.execute((status) -> this.bans.purgeBefore(now.minus(java.time.Duration.ofDays(Math.max(365, days)))));
		int markers = (purged != null) ? purged : 0;
		if (markers > 0) {
			log.info("Retention: {} tutor ban marker(s) removed", markers);
		}
		RetentionRule rule = this.policies.rule(CATEGORY, null).orElse(null);
		if (rule == null) {
			return markers;
		}
		Timestamp cutoff = Timestamp.from(rule.cutoff(now));
		int total = 0;
		while (true) {
			Integer n = this.tx.execute((status) -> {
				LegalHolds.Snapshot held = this.holds.inForce();
				List<UUID> requests = this.jdbc.sql("""
						select id from tutor_verification_requests
						 where status = 'REJECTED' and reviewed_at < :cutoff and not (tutor_id = any(:users)) order by id limit :n""")
					.param("cutoff", cutoff)
					.param("users", held.userArray())
					.param("n", BATCH)
					.query(UUID.class)
					.list();
				if (requests.isEmpty()) {
					return 0;
				}
				List<UUID> files = this.jdbc.sql("select distinct media_id from tutor_verification_documents where request_id = any(:ids)")
					.param("ids", requests.toArray(UUID[]::new))
					.query(UUID.class)
					.list();
				this.jdbc.sql("delete from tutor_verification_requests where id = any(:ids)").param("ids", requests.toArray(UUID[]::new)).update();
				for (UUID file : files) {
					boolean referenced = this.jdbc.sql("""
							select exists (select 1 from tutor_verification_documents where media_id = :m)
							    or exists (select 1 from tutor_qualifications where document_media_id = :m)""")
						.param("m", file)
						.query(Boolean.class)
						.single();
					if (!referenced) {
						this.media.discard(file);
					}
				}
				return requests.size();
			});
			int done = (n != null) ? n : 0;
			total += done;
			if (done < BATCH) {
				break;
			}
		}
		if (total > 0) {
			log.info("Retention: {} rejected tutor verification request(s) removed", total);
		}
		return total + markers;
	}

}
