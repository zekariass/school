package com.nemaz.school.subscriptions.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.subscriptions.SchoolSubscriptions;
import com.nemaz.school.subscriptions.SubscriptionAssigned;
import com.nemaz.school.subscriptions.SubscriptionStatus;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The rows of a school's billing runs ({@link SchoolSubscriptions}). Plain SQL, like the tutor's; every change publishes
 * {@link SubscriptionAssigned} in the same transaction so that the tenancy module evicts the school's cached configuration (its
 * entitlements) after the commit.
 */
@Component
@Transactional
class DefaultSchoolSubscriptions implements SchoolSubscriptions {

	private static final String COLUMNS = """
			s.id, s.school_id, s.plan_id, p.code as plan_code, s.status, s.current_period_start, s.current_period_end, s.trial_ends_at,
			s.grace_ends_at, s.billing_managed""";

	private static final String FROM = " from subscriptions s join subscription_plans p on p.id = s.plan_id";

	private final JdbcClient jdbc;

	private final ApplicationEventPublisher events;

	DefaultSchoolSubscriptions(JdbcClient jdbc, ApplicationEventPublisher events) {
		this.jdbc = jdbc;
		this.events = events;
	}

	private static SchoolRun row(ResultSet rs, int i) throws SQLException {
		return new SchoolRun(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "plan_id"), rs.getString("plan_code"),
				SubscriptionStatus.valueOf(rs.getString("status")), Rows.instant(rs, "current_period_start"), Rows.instant(rs, "current_period_end"),
				Rows.instant(rs, "trial_ends_at"), Rows.instant(rs, "grace_ends_at"), rs.getBoolean("billing_managed"));
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<SchoolRun> current(UUID schoolId) {
		return this.jdbc.sql("select " + COLUMNS + FROM + " " + """
				 where s.subscriber_type = 'SCHOOL' and s.school_id = :school
				 order by (s.status in ('TRIALING', 'ACTIVE', 'PAST_DUE')) desc, s.created_at desc, s.id desc limit 1""")
			.param("school", schoolId)
			.query(DefaultSchoolSubscriptions::row)
			.optional();
	}

	@Override
	@Transactional(readOnly = true)
	public boolean everSubscribed(UUID schoolId) {
		return this.jdbc.sql("select exists (select 1 from subscriptions where subscriber_type = 'SCHOOL' and school_id = :school)")
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	@Override
	public SchoolRun startTrial(UUID schoolId, UUID planId, Instant start, Instant end) {
		return insert(schoolId, planId, SubscriptionStatus.TRIALING, start, end, end, end);
	}

	@Override
	public SchoolRun startPaid(UUID schoolId, UUID planId, Instant start, Instant end, Instant graceEnds) {
		return insert(schoolId, planId, SubscriptionStatus.ACTIVE, start, end, null, graceEnds);
	}

	private SchoolRun insert(UUID schoolId, UUID planId, SubscriptionStatus status, Instant start, Instant end, Instant trialEnds, Instant graceEnds) {
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into subscriptions (id, plan_id, subscriber_type, school_id, status, current_period_start, current_period_end, trial_ends_at,
				                           grace_ends_at, billing_managed)
				values (:id, :plan, 'SCHOOL', :school, :status, :start, :end, :trial, :grace, true)""")
			.param("id", id)
			.param("plan", planId)
			.param("school", schoolId)
			.param("status", status.name())
			.param("start", Timestamp.from(start))
			.param("end", Timestamp.from(end))
			.param("trial", (trialEnds != null) ? Timestamp.from(trialEnds) : null)
			.param("grace", Timestamp.from(graceEnds))
			.update();
		return changed(id);
	}

	@Override
	public SchoolRun renew(UUID runId, UUID planId, Instant newEnd, Instant graceEnds) {
		int n = this.jdbc.sql("""
				update subscriptions set status = 'ACTIVE', plan_id = :plan, current_period_end = :end, grace_ends_at = :grace, cancel_at = null,
				       updated_at = now(), version = version + 1
				 where id = :id and subscriber_type = 'SCHOOL' and billing_managed and status in ('TRIALING', 'ACTIVE', 'PAST_DUE')""")
			.param("id", runId)
			.param("plan", planId)
			.param("end", Timestamp.from(newEnd))
			.param("grace", Timestamp.from(graceEnds))
			.update();
		if (n != 1) {
			throw new IllegalStateException("Only a live billing run of a school is renewed");
		}
		return changed(runId);
	}

	@Override
	public SchoolRun restore(UUID runId, SubscriptionStatus status, Instant periodEnd, Instant graceEnds, Instant now) {
		this.jdbc.sql("""
				update subscriptions set status = :status, current_period_end = :end, grace_ends_at = :grace,
				       cancel_at = case when :status = 'CANCELLED' then :now else cancel_at end, updated_at = now(), version = version + 1
				 where id = :id and subscriber_type = 'SCHOOL' and billing_managed""")
			.param("id", runId)
			.param("status", status.name())
			.param("end", Timestamp.from(periodEnd))
			.param("grace", Timestamp.from(graceEnds))
			.param("now", Timestamp.from(now))
			.update();
		return changed(runId);
	}

	@Override
	public void cancel(UUID runId, Instant now) {
		int n = this.jdbc.sql("""
				update subscriptions set status = 'CANCELLED', cancel_at = :now, updated_at = now(), version = version + 1
				 where id = :id and subscriber_type = 'SCHOOL' and status in ('TRIALING', 'ACTIVE', 'PAST_DUE')""")
			.param("id", runId)
			.param("now", Timestamp.from(now))
			.update();
		if (n == 1) {
			changed(runId);
		}
	}

	@Override
	@Transactional(readOnly = true)
	public List<SchoolRun> lapsing(Instant now, int limit) {
		return this.jdbc.sql("select " + COLUMNS + FROM + " " + """
				 where s.subscriber_type = 'SCHOOL' and s.billing_managed
				   and ((s.status in ('ACTIVE', 'TRIALING') and s.current_period_end <= :now) or (s.status = 'PAST_DUE' and s.grace_ends_at <= :now))
				 order by s.current_period_end, s.id limit :limit""")
			.param("now", Timestamp.from(now))
			.param("limit", limit)
			.query(DefaultSchoolSubscriptions::row)
			.list();
	}

	@Override
	public Optional<Lapse> lapse(UUID runId, Instant now) {
		SchoolRun run = this.jdbc.sql("select " + COLUMNS + FROM + " where s.id = :id and s.subscriber_type = 'SCHOOL' and s.billing_managed for update of s")
			.param("id", runId)
			.query(DefaultSchoolSubscriptions::row)
			.optional()
			.orElse(null);
		if (run == null) {
			return Optional.empty();
		}
		SubscriptionStatus to = switch (run.status()) {
			// a paid year that ended: the grace starts, or it is over already (the job was late)
			case ACTIVE -> run.periodEnd().isAfter(now) ? null : run.graceEndsAt().isAfter(now) ? SubscriptionStatus.PAST_DUE : SubscriptionStatus.EXPIRED;
			// a trial has no grace
			case TRIALING -> run.periodEnd().isAfter(now) ? null : SubscriptionStatus.EXPIRED;
			case PAST_DUE -> run.graceEndsAt().isAfter(now) ? null : SubscriptionStatus.EXPIRED;
			default -> null;
		};
		if (to == null) {
			return Optional.empty();
		}
		this.jdbc.sql("update subscriptions set status = :to, updated_at = now(), version = version + 1 where id = :id")
			.param("to", to.name())
			.param("id", runId)
			.update();
		return Optional.of(new Lapse(changed(runId), run.status(), to));
	}

	@Override
	@Transactional(readOnly = true)
	public List<SchoolRun> live(UUID afterId, int limit) {
		return this.jdbc.sql("select " + COLUMNS + FROM + " " + """
				 where s.subscriber_type = 'SCHOOL' and s.billing_managed and s.status in ('TRIALING', 'ACTIVE', 'PAST_DUE')
				   and (cast(:after as uuid) is null or s.id > cast(:after as uuid)) order by s.id limit :limit""")
			.param("after", afterId)
			.param("limit", limit)
			.query(DefaultSchoolSubscriptions::row)
			.list();
	}

	/** The run as it is now, after telling the configuration cache that the school's plan changed. */
	private SchoolRun changed(UUID id) {
		SchoolRun run = this.jdbc.sql("select " + COLUMNS + FROM + " where s.id = :id")
			.param("id", id)
			.query(DefaultSchoolSubscriptions::row)
			.single();
		this.events.publishEvent(new SubscriptionAssigned(run.id(), run.schoolId(), run.planCode(), run.status()));
		return run;
	}

}
