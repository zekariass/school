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
import com.nemaz.school.subscriptions.SubscriptionStatus;
import com.nemaz.school.subscriptions.TutorSubscription;
import com.nemaz.school.subscriptions.TutorSubscriptions;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rows of {@code subscriptions} for tutors ({@link TutorSubscriptions}). Plain SQL: the writes must be exact about timestamps and the
 * live-run index, and every method joins the caller's transaction (the tutors module holds the tutor's profile lock around them).
 */
@Component
@Transactional
class DefaultTutorSubscriptions implements TutorSubscriptions {

	private static final String COLUMNS = """
			id, tutor_id, plan_id, status, current_period_start, current_period_end, trial_ends_at, grace_ends_at, cancel_at, created_at""";

	private final JdbcClient jdbc;

	DefaultTutorSubscriptions(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	private static TutorSubscription row(ResultSet rs, int i) throws SQLException {
		return new TutorSubscription(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), Rows.uuid(rs, "plan_id"),
				SubscriptionStatus.valueOf(rs.getString("status")), Rows.instant(rs, "current_period_start"), Rows.instant(rs, "current_period_end"),
				Rows.instant(rs, "trial_ends_at"), Rows.instant(rs, "grace_ends_at"), Rows.instant(rs, "cancel_at"), Rows.instant(rs, "created_at"));
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TutorSubscription> current(UUID tutorId) {
		return this.jdbc.sql("select " + COLUMNS + " " + """
				 from subscriptions where subscriber_type = 'TUTOR' and tutor_id = :tutor
				 order by (status in ('TRIALING', 'ACTIVE', 'PAST_DUE', 'SUSPENDED')) desc, created_at desc, id desc limit 1""")
			.param("tutor", tutorId)
			.query(DefaultTutorSubscriptions::row)
			.optional();
	}

	@Override
	@Transactional(readOnly = true)
	public boolean trialUsed(UUID tutorId) {
		return this.jdbc.sql("select exists (select 1 from subscriptions where subscriber_type = 'TUTOR' and tutor_id = :tutor and trial_ends_at is not null)")
			.param("tutor", tutorId)
			.query(Boolean.class)
			.single();
	}

	@Override
	public TutorSubscription startTrial(UUID tutorId, UUID planId, Instant start, Instant end) {
		return insert(tutorId, planId, SubscriptionStatus.TRIALING, start, end, end, end);
	}

	@Override
	public TutorSubscription startPaid(UUID tutorId, UUID planId, Instant start, Instant end, Instant graceEnds) {
		return insert(tutorId, planId, SubscriptionStatus.ACTIVE, start, end, null, graceEnds);
	}

	private TutorSubscription insert(UUID tutorId, UUID planId, SubscriptionStatus status, Instant start, Instant end, Instant trialEnds,
			Instant graceEnds) {
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into subscriptions (id, plan_id, subscriber_type, tutor_id, status, current_period_start, current_period_end, trial_ends_at,
				                           grace_ends_at)
				values (:id, :plan, 'TUTOR', :tutor, :status, :start, :end, :trial, :grace)""")
			.param("id", id)
			.param("plan", planId)
			.param("tutor", tutorId)
			.param("status", status.name())
			.param("start", Timestamp.from(start))
			.param("end", Timestamp.from(end))
			.param("trial", (trialEnds != null) ? Timestamp.from(trialEnds) : null)
			.param("grace", Timestamp.from(graceEnds))
			.update();
		return get(id);
	}

	@Override
	public TutorSubscription renew(UUID subscriptionId, Instant newEnd, Instant graceEnds) {
		int n = this.jdbc.sql("""
				update subscriptions set status = 'ACTIVE', current_period_end = :end, grace_ends_at = :grace,
				       cancel_at = null, updated_at = now(), version = version + 1
				 where id = :id and subscriber_type = 'TUTOR' and status in ('TRIALING', 'ACTIVE', 'PAST_DUE')""")
			.param("id", subscriptionId)
			.param("end", Timestamp.from(newEnd))
			.param("grace", Timestamp.from(graceEnds))
			.update();
		if (n != 1) {
			throw new IllegalStateException("Only a live tutor subscription is renewed");
		}
		return get(subscriptionId);
	}

	@Override
	public TutorSubscription restore(UUID subscriptionId, SubscriptionStatus status, Instant periodStart, Instant periodEnd, Instant graceEnds,
			Instant now) {
		this.jdbc.sql("""
				update subscriptions set status = :status, current_period_start = :start, current_period_end = :end, grace_ends_at = :grace,
				       cancel_at = case when :status = 'CANCELLED' then :now else cancel_at end, updated_at = now(), version = version + 1
				 where id = :id and subscriber_type = 'TUTOR'""")
			.param("id", subscriptionId)
			.param("status", status.name())
			.param("start", Timestamp.from(periodStart))
			.param("end", Timestamp.from(periodEnd))
			.param("grace", Timestamp.from(graceEnds))
			.param("now", Timestamp.from(now))
			.update();
		return get(subscriptionId);
	}

	@Override
	public int cancelLive(UUID tutorId, Instant now) {
		return this.jdbc.sql("""
				update subscriptions set status = 'CANCELLED', cancel_at = :now, updated_at = now(), version = version + 1
				 where subscriber_type = 'TUTOR' and tutor_id = :tutor and status in ('TRIALING', 'ACTIVE', 'PAST_DUE', 'SUSPENDED')""")
			.param("tutor", tutorId)
			.param("now", Timestamp.from(now))
			.update();
	}

	@Override
	@Transactional(readOnly = true)
	public List<TutorSubscription> lapsing(Instant now, int limit) {
		return this.jdbc.sql("select " + COLUMNS + " " + """
				 from subscriptions
				 where subscriber_type = 'TUTOR' and tutor_id is not null
				   and ((status in ('ACTIVE', 'TRIALING') and current_period_end <= :now) or (status = 'PAST_DUE' and grace_ends_at <= :now))
				 order by current_period_end, id limit :limit""")
			.param("now", Timestamp.from(now))
			.param("limit", limit)
			.query(DefaultTutorSubscriptions::row)
			.list();
	}

	@Override
	public Optional<Lapse> lapse(UUID subscriptionId, Instant now) {
		TutorSubscription run = this.jdbc.sql("select " + COLUMNS + " from subscriptions where id = :id and subscriber_type = 'TUTOR' for update")
			.param("id", subscriptionId)
			.query(DefaultTutorSubscriptions::row)
			.optional()
			.orElse(null);
		if (run == null || run.periodEnd() == null) {
			return Optional.empty();
		}
		SubscriptionStatus to = switch (run.status()) {
			// a paid period that ended: the grace starts, or it is over already (the job was late)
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
			.param("id", subscriptionId)
			.update();
		return Optional.of(new Lapse(get(subscriptionId), run.status(), to));
	}

	@Override
	@Transactional(readOnly = true)
	public List<TutorSubscription> live(UUID afterId, int limit) {
		return this.jdbc.sql("select " + COLUMNS + " " + """
				 from subscriptions where subscriber_type = 'TUTOR' and tutor_id is not null and status in ('TRIALING', 'ACTIVE', 'PAST_DUE')
				   and (cast(:after as uuid) is null or id > cast(:after as uuid)) order by id limit :limit""")
			.param("after", afterId)
			.param("limit", limit)
			.query(DefaultTutorSubscriptions::row)
			.list();
	}

	private TutorSubscription get(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from subscriptions where id = :id")
			.param("id", id)
			.query(DefaultTutorSubscriptions::row)
			.single();
	}

}
