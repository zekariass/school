package com.nemaz.school.payments.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.payments.application.PaymentStore.PaymentRow;
import com.nemaz.school.payments.application.PaymentVerifier.Result;
import com.nemaz.school.payments.application.PaymentVerifier.Trigger;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyKind;
import com.nemaz.school.payments.application.ReconciliationModels.RunStatus;
import com.nemaz.school.payments.application.ReconciliationModels.RunTrigger;
import com.nemaz.school.payments.application.ReconciliationModels.RunView;
import com.nemaz.school.payments.application.ReconciliationStore.Counts;
import com.nemaz.school.payments.application.ReconciliationStore.Observation;
import com.nemaz.school.payments.domain.PaymentMatch;
import com.nemaz.school.payments.domain.PaymentMatch.Decision;
import com.nemaz.school.payments.domain.PaymentProvider;
import com.nemaz.school.payments.domain.PaymentProvider.StatusQuery;
import com.nemaz.school.payments.domain.PaymentStatus;
import com.nemaz.school.payments.domain.ProviderStatus;
import com.nemaz.school.payments.domain.ProviderStatus.ProviderPaymentStatus;
import com.nemaz.school.system.RateLimiter;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The reconciliation of payments with the providers (M29), without the providers' settlement files (owner decision, 16 December 2026): for
 * the payments of the window it asks each provider's own status API again, through the existing adapters, and compares status, amount,
 * currency and reference with our row. It <b>never creates anything at a provider</b> (only {@link PaymentProvider#queryStatus}).
 * <ul>
 * <li><b>Which payments:</b> open ones older than {@code stale-after} (the poller should have ended them), FAILED and CANCELLED ones and
 * SUCCEEDED ones of the window ({@code payments.reconciliation.window_days}), and every payment the core holds as MISMATCH that a person has
 * not closed, whatever its age. A payment is asked again only after {@code recheck-after}; a REVERSED payment is never asked (a refund made
 * outside the system leaves the provider saying SUCCEEDED).</li>
 * <li><b>What follows:</b> an open, FAILED or CANCELLED payment goes through {@link PaymentVerifier} with the provider's answer, the one
 * path to an outcome (D30): a confirmed matching success is applied there exactly once (row lock, {@code PaymentSucceeded} once, owners
 * idempotent by payment) and kept as a MISSED_SUCCESS discrepancy RESOLVED by the system (AUTO_APPLIED); a success with another amount,
 * currency or reference becomes the core's sticky MISMATCH plus an OPEN discrepancy. A SUCCEEDED payment is never changed automatically: a
 * provider that now says otherwise (failed, unknown, another amount) is an OPEN discrepancy for a person, who may mark it reversed. A
 * MISMATCH payment is re-asked and kept in the queue.</li>
 * <li><b>Throttling:</b> at most {@code max-calls-per-run} queries per run, {@code calls-per-minute} per provider across instances (rate
 * limit {@code payment-reconcile-provider}, fails closed), and a provider that fails {@code max-consecutive-errors} times in a row is left
 * alone for the rest of the run. A payment whose provider failed is asked again after a doubling back-off (one hour up to
 * {@code max-backoff}); nothing changes on an error.</li>
 * <li><b>Runs:</b> the job {@code payments.reconcile} (every minute, ShedLock, returns {@code Integer}) starts a run that finance requested,
 * else the nightly one after {@code daily-at} (UTC). One run waits or runs at a time (a partial unique index); a run left RUNNING by a
 * crashed instance is marked FAILED. Every provider call runs outside any transaction.</li>
 * </ul>
 */
@Component
public class PaymentReconciler {

	private static final Logger log = LoggerFactory.getLogger(PaymentReconciler.class);

	private final PaymentStore payments;

	private final ReconciliationStore store;

	private final PaymentVerifier verifier;

	private final PaymentProviders providers;

	private final ReconciliationSettings settings;

	private final ReconciliationProperties props;

	private final RateLimiter limiter;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final AuditLog audit;

	private final Clock clock;

	PaymentReconciler(PaymentStore payments, ReconciliationStore store, PaymentVerifier verifier, PaymentProviders providers,
			ReconciliationSettings settings, ReconciliationProperties props, RateLimiter limiter, JdbcClient jdbc, TransactionTemplate tx,
			AuditLog audit, Clock clock) {
		this.payments = payments;
		this.store = store;
		this.verifier = verifier;
		this.providers = providers;
		this.settings = settings;
		this.props = props;
		this.limiter = limiter;
		this.jdbc = jdbc;
		this.tx = tx;
		this.audit = audit;
		this.clock = clock;
	}

	/** @return the payments checked (an Integer: ShedLock refuses primitive return types) */
	@Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT1M")
	@SchedulerLock(name = "payments.reconcile", lockAtMostFor = "PT55M")
	public Integer reconcileJob() {
		return runDue();
	}

	/** One pass of the job: a requested run, else the nightly one when it is due; nothing while the reconciliation is off. */
	public Integer runDue() {
		if (!this.settings.enabled()) {
			return 0;
		}
		Instant now = this.clock.instant();
		this.tx.executeWithoutResult((s) -> this.store.failStale(now.minus(this.props.staleRunAfter()), now));
		UUID run = this.store.nextRequested().orElse(null);
		if (run == null) {
			Instant dueAt = LocalDate.ofInstant(now, ZoneOffset.UTC).atTime(this.props.dailyAt()).toInstant(ZoneOffset.UTC);
			if (now.isBefore(dueAt) || this.store.scheduledSince(dueAt)) {
				return 0;
			}
			run = this.tx.execute((s) -> this.store
				.requestRun(RunTrigger.SCHEDULED, null, now.minus(Duration.ofDays(this.settings.windowDays())), now, now)
				.orElse(null));
			if (run == null) {
				return 0;
			}
		}
		return execute(run, null);
	}

	/**
	 * Executes a REQUESTED run. {@code only} narrows it to these payments (tests and an operator checking named payments); null is the
	 * window. Answers how many payments were checked.
	 */
	public int execute(UUID runId, Collection<UUID> only) {
		Instant started = this.clock.instant();
		if (!Boolean.TRUE.equals(this.tx.execute((s) -> this.store.start(runId, started)))) {
			return 0;
		}
		RunView run = this.store.run(runId).orElseThrow();
		Counts counts = new Counts();
		RunStatus status = RunStatus.COMPLETED;
		String failure = null;
		try {
			check(run, only, counts);
		}
		catch (RateLimitUnavailable ex) {
			status = RunStatus.FAILED;
			failure = "RATE_LIMIT_UNAVAILABLE";
		}
		catch (RuntimeException ex) {
			// the exception class only: a database message can quote values
			log.error("Payment reconciliation run {} failed ({})", runId, ex.getClass().getName());
			status = RunStatus.FAILED;
			failure = "UNEXPECTED";
		}
		RunStatus end = status;
		String code = failure;
		Instant finished = this.clock.instant();
		this.tx.executeWithoutResult((s) -> {
			this.store.finish(runId, end, code, counts, finished);
			this.audit.record(AuditEntry.of("payment.reconciliation.run", (end == RunStatus.COMPLETED) ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE)
				.target("payment_reconciliation_run", runId)
				.metadata("trigger", run.trigger().name())
				.metadata("checked", counts.checked)
				.metadata("applied", counts.applied)
				.metadata("discrepancies", counts.discrepancies)
				.metadata("providerErrors", counts.providerErrors)
				.metadata("deferred", counts.deferred)
				.metadata("failureCode", code));
		});
		log.info("Payment reconciliation run {}: {} checked, {} applied, {} discrepancies, {} provider errors, {} deferred", runId, counts.checked,
				counts.applied, counts.discrepancies, counts.providerErrors, counts.deferred);
		return counts.checked;
	}

	private void check(RunView run, Collection<UUID> only, Counts counts) {
		Instant now = this.clock.instant();
		List<UUID> due = due(run, only, now);
		Set<String> skipped = new HashSet<>();
		Map<String, Integer> errorsInARow = new HashMap<>();
		int calls = 0;
		for (UUID id : due) {
			PaymentRow row = this.payments.find(id).orElse(null);
			if (row == null || row.status() == PaymentStatus.REVERSED) {
				continue;
			}
			String provider = row.providerCode();
			if (skipped.contains(provider) || calls >= this.props.maxCallsPerRun()) {
				counts.deferred++;
				continue;
			}
			if (!allowCall(provider)) {
				skipped.add(provider);
				counts.deferred++;
				continue;
			}
			calls++;
			ProviderStatus answer;
			try {
				PaymentProvider adapter = this.providers.adapter(provider)
					.orElseThrow(() -> new com.nemaz.school.payments.domain.ProviderUnavailableException("adapter_not_configured"));
				answer = adapter.queryStatus(new StatusQuery(row.merchantReference(), row.providerReference(), row.currencyCode()));
			}
			catch (RuntimeException ex) {
				counts.providerErrors++;
				backOff(row);
				int inARow = errorsInARow.merge(provider, 1, Integer::sum);
				if (inARow >= this.props.maxConsecutiveErrors()) {
					skipped.add(provider);
				}
				continue;
			}
			errorsInARow.remove(provider);
			counts.checked++;
			compare(row, answer, run.id(), counts);
			checked(row.id());
		}
	}

	/** The payments the run asks about, oldest first. */
	private List<UUID> due(RunView run, Collection<UUID> only, Instant now) {
		Instant staleBefore = now.minus(this.props.staleAfter());
		if (staleBefore.isAfter(run.windowTo())) {
			staleBefore = run.windowTo();
		}
		var sql = this.jdbc.sql("""
				select p.id from payments p
				 where (p.next_reconcile_at is null or p.next_reconcile_at <= :now)
				   and p.status <> 'REVERSED'
				   and (   (p.verification_status = 'MISMATCH' and coalesce(p.failure_reason, '') <> 'MISMATCH_RETURNED')
				        or (p.verification_status = 'PENDING' and p.status in ('INITIATED', 'PENDING')
				            and p.initiated_at >= :from and p.initiated_at < :stale)
				        or (p.verification_status = 'PENDING' and p.status in ('FAILED', 'CANCELLED')
				            and p.initiated_at >= :from and p.initiated_at < :to)
				        or (p.status = 'SUCCEEDED' and p.completed_at >= :from and p.completed_at < :to))""" + ((only != null)
				? " and p.id in (:only)" : "") + """

				 order by coalesce(p.next_reconcile_at, p.initiated_at), p.id
				 limit :n""")
			.param("now", Timestamp.from(now))
			.param("from", Timestamp.from(run.windowFrom()))
			.param("to", Timestamp.from(run.windowTo()))
			.param("stale", Timestamp.from(staleBefore))
			.param("n", this.props.maxCallsPerRun() * 2);
		if (only != null) {
			if (only.isEmpty()) {
				return List.of();
			}
			sql = sql.param("only", only);
		}
		return sql.query(UUID.class).list();
	}

	/** Compares one answer with our row and records what follows. */
	private void compare(PaymentRow row, ProviderStatus answer, UUID runId, Counts counts) {
		Instant now = this.clock.instant();
		Observation seen = observation(row, answer);
		if (row.mismatch()) {
			// held for a person already (M22a): keep it in the queue with the provider's answer of today; never applied
			DiscrepancyKind kind = mismatchKind(row.failureReason());
			if (Boolean.TRUE.equals(this.tx.execute((s) -> this.store.recordOpen(seen, kind, runId, now)))) {
				counts.discrepancies++;
			}
			return;
		}
		if (row.status() == PaymentStatus.SUCCEEDED) {
			Decision decision = PaymentMatch.decide(row.expected(), answer);
			if (decision == Decision.SUCCEEDED) {
				return;
			}
			DiscrepancyKind kind = decision.mismatch() ? DiscrepancyKind.valueOf(decision.name())
					: (answer == null || answer.status() == null || answer.status() == ProviderPaymentStatus.NOT_FOUND)
							? DiscrepancyKind.UNKNOWN_AT_PROVIDER : DiscrepancyKind.STATUS_MISMATCH;
			if (Boolean.TRUE.equals(this.tx.execute((s) -> this.store.recordOpen(seen, kind, runId, now)))) {
				counts.discrepancies++;
				log.warn("Payment {} disagrees with its provider ({}); a person must look at it", row.id(), kind);
			}
			return;
		}
		// open, FAILED or CANCELLED: the one path to an outcome decides, under the row lock, once
		Result result = this.verifier.applyAnswer(row.id(), answer, Trigger.RECONCILE);
		if (result == null || !result.changed() || result.decision() == null) {
			return;
		}
		if (result.decision() == Decision.SUCCEEDED) {
			counts.applied++;
			this.tx.executeWithoutResult((s) -> this.store.recordAutoApplied(seen, runId, now));
			log.warn("Payment {} was confirmed by its provider but not recorded; the reconciliation applied it", row.id());
		}
		else if (result.decision().mismatch()) {
			DiscrepancyKind kind = DiscrepancyKind.valueOf(result.decision().name());
			if (Boolean.TRUE.equals(this.tx.execute((s) -> this.store.recordOpen(seen, kind, runId, now)))) {
				counts.discrepancies++;
			}
		}
	}

	private static DiscrepancyKind mismatchKind(String failureReason) {
		if (failureReason != null) {
			for (DiscrepancyKind kind : List.of(DiscrepancyKind.AMOUNT_MISMATCH, DiscrepancyKind.CURRENCY_MISMATCH, DiscrepancyKind.REFERENCE_MISMATCH)) {
				if (kind.name().equals(failureReason)) {
					return kind;
				}
			}
		}
		return DiscrepancyKind.STATUS_MISMATCH;
	}

	private static Observation observation(PaymentRow row, ProviderStatus answer) {
		String providerStatus = (answer != null && answer.status() != null) ? answer.status().name() : ProviderPaymentStatus.NOT_FOUND.name();
		String currency = (answer != null && answer.currencyCode() != null) ? answer.currencyCode().trim().toUpperCase(java.util.Locale.ROOT) : null;
		return new Observation(row.id(), row.providerCode(), row.schoolId(), row.status().name(), row.verificationStatus(), row.amountMinor(),
				row.currencyCode(), providerStatus, (answer != null) ? answer.amountMinor() : null,
				(currency != null && currency.matches("^[A-Z]{3}$")) ? currency : null);
	}

	/** Counts one call against the provider's limit; false when the limit is reached (the provider waits for the next run). */
	private boolean allowCall(String provider) {
		try {
			this.limiter.consume("payment-reconcile-provider", provider, this.props.callsPerMinute(), Duration.ofMinutes(1),
					"payment.reconciliation_rate_limited", RateLimiter.FailureMode.CLOSED);
			return true;
		}
		catch (ApiException ex) {
			if (ex.status() == HttpStatus.TOO_MANY_REQUESTS) {
				return false;
			}
			throw new RateLimitUnavailable();
		}
	}

	private void checked(UUID paymentId) {
		Instant now = this.clock.instant();
		this.jdbc.sql("update payments set reconciled_at = :now, reconcile_failures = 0, next_reconcile_at = :next where id = :id")
			.param("now", Timestamp.from(now))
			.param("next", Timestamp.from(now.plus(this.props.recheckAfter())))
			.param("id", paymentId)
			.update();
	}

	private void backOff(PaymentRow row) {
		int failures = this.jdbc.sql("select reconcile_failures from payments where id = :id").param("id", row.id()).query(Integer.class).single();
		Duration wait = Duration.ofHours(1L << Math.min(failures, 10));
		if (wait.compareTo(this.props.maxBackoff()) > 0) {
			wait = this.props.maxBackoff();
		}
		this.jdbc.sql("update payments set reconcile_failures = reconcile_failures + 1, next_reconcile_at = :next where id = :id")
			.param("next", Timestamp.from(this.clock.instant().plus(wait)))
			.param("id", row.id())
			.update();
	}

	/** The rate limiter's store is down: the run stops (fails closed) and is marked FAILED. */
	private static final class RateLimitUnavailable extends RuntimeException {

		private static final long serialVersionUID = 1L;

		RateLimitUnavailable() {
			super("rate_limit_unavailable", null, false, false);
		}

	}

}
