package com.nemaz.school.payments.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.payments.PaymentFailed;
import com.nemaz.school.payments.application.PaymentStore.PaymentRow;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyDetail;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyKind;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyStatus;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyView;
import com.nemaz.school.payments.application.ReconciliationModels.IgnoreRequest;
import com.nemaz.school.payments.application.ReconciliationModels.Overview;
import com.nemaz.school.payments.application.ReconciliationModels.PaymentSummary;
import com.nemaz.school.payments.application.ReconciliationModels.ResolveCode;
import com.nemaz.school.payments.application.ReconciliationModels.ResolveRequest;
import com.nemaz.school.payments.application.ReconciliationModels.RunTrigger;
import com.nemaz.school.payments.application.ReconciliationModels.RunView;
import com.nemaz.school.payments.domain.PaymentStatus;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Platform finance's queue of discrepancies (M29): read them, decide each once (RESOLVED or IGNORED with a reason code; who and when are
 * kept), find a payment by a reference, and ask for a reconciliation run. Deciding never changes money, with one exception:
 * <b>RETURNED_TO_PAYER</b> of a mismatched payment (the provider claimed a success with another amount, currency or reference, so the core
 * held it for a person, M22a) records that the money was returned outside the system and ends the payment (FAILED,
 * {@code MISMATCH_RETURNED}), so its payable can be paid again: a mismatch is never accepted as a success (D30).
 */
@Service
public class PaymentDiscrepancies {

	private static final Set<DiscrepancyKind> MISMATCH_KINDS = Set.of(DiscrepancyKind.AMOUNT_MISMATCH, DiscrepancyKind.CURRENCY_MISMATCH,
			DiscrepancyKind.REFERENCE_MISMATCH);

	private final ReconciliationStore store;

	private final PaymentStore payments;

	private final ReconciliationSettings settings;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final RateLimiter limiter;

	private final Clock clock;

	PaymentDiscrepancies(ReconciliationStore store, PaymentStore payments, ReconciliationSettings settings, JdbcClient jdbc, AuditLog audit,
			ApplicationEventPublisher events, RateLimiter limiter, Clock clock) {
		this.store = store;
		this.payments = payments;
		this.settings = settings;
		this.jdbc = jdbc;
		this.audit = audit;
		this.events = events;
		this.limiter = limiter;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Overview overview() {
		var byKind = this.store.openByKind();
		long open = byKind.stream().mapToLong(ReconciliationModels.KindCount::open).sum();
		return new Overview(this.settings.enabled(), this.settings.windowDays(), open, byKind, this.store.lastFinishedRun().orElse(null),
				this.store.openRun().orElse(null));
	}

	@Transactional(readOnly = true)
	public CursorPage<DiscrepancyView> list(DiscrepancyStatus status, DiscrepancyKind kind, String providerCode, UUID schoolId, UUID paymentId,
			String cursor, Integer limit) {
		return this.store.discrepancies(status, kind, providerCode, schoolId, paymentId, cursor, limit);
	}

	@Transactional(readOnly = true)
	public DiscrepancyDetail get(UUID id) {
		DiscrepancyView d = this.store.discrepancy(id, false).orElseThrow(() -> ApiException.notFound("payment.discrepancy_not_found"));
		PaymentSummary payment = this.store.payment(d.paymentId()).orElseThrow();
		return new DiscrepancyDetail(d, payment, this.store.discrepanciesOf(d.paymentId()));
	}

	/** Finance's view of one payment (no payer). 404 {@code payment.not_found}. */
	@Transactional(readOnly = true)
	public PaymentSummary payment(UUID paymentId) {
		return this.store.payment(paymentId).orElseThrow(() -> ApiException.notFound("payment.not_found"));
	}

	/** A payment by our merchant reference or the provider's reference (exact), taken from a POST body; audited without the value. */
	@Transactional
	public PaymentSummary lookup(CurrentUser actor, String reference) {
		String value = (reference != null) ? reference.trim() : "";
		if (value.isEmpty() || value.length() > 200) {
			throw ApiException.badRequest("payment.lookup_invalid");
		}
		this.limiter.consume("payment-reconcile-lookup", actor.userId().toString(), 120, Duration.ofHours(1), "payment.reconciliation_rate_limited",
				RateLimiter.FailureMode.CLOSED);
		UUID id = this.store.paymentByReference(value).orElse(null);
		this.audit.record(AuditEntry.of("payment.lookup", (id != null) ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE).target("payment", id));
		if (id == null) {
			throw ApiException.notFound("payment.not_found");
		}
		return this.store.payment(id).orElseThrow();
	}

	@Transactional
	public DiscrepancyView resolve(CurrentUser actor, UUID id, ResolveRequest request) {
		decideLimit(actor);
		UUID paymentId = this.store.discrepancy(id, false).orElseThrow(() -> ApiException.notFound("payment.discrepancy_not_found")).paymentId();
		// one lock order with the reversal: the payment, then its discrepancies
		PaymentRow row = this.payments.lock(paymentId).orElseThrow();
		DiscrepancyView d = this.store.discrepancy(id, true).orElseThrow();
		if (d.status() != DiscrepancyStatus.OPEN) {
			throw ApiException.conflict("payment.discrepancy_decided");
		}
		String reference = (request.reference() != null && !request.reference().isBlank()) ? request.reference().trim() : null;
		if (reference != null && !PaymentReversals.REFERENCE.matcher(reference).matches()) {
			throw ApiException.badRequest("payment.reversal_reference_invalid");
		}
		Instant now = this.clock.instant();
		boolean ended = false;
		if (request.resolutionCode() == ResolveCode.RETURNED_TO_PAYER) {
			if (reference == null) {
				throw ApiException.badRequest("payment.discrepancy_reference_required");
			}
			ended = returnMismatch(d, row, reference, now);
		}
		if (!this.store.decide(id, DiscrepancyStatus.RESOLVED, request.resolutionCode().name(), reference, actor.userId(), now)) {
			throw ApiException.conflict("payment.discrepancy_decided");
		}
		this.audit.record(AuditEntry.of("payment.discrepancy.resolve", AuditOutcome.SUCCESS)
			.target("payment_discrepancy", id)
			.school(d.schoolId())
			.metadata("paymentId", d.paymentId().toString())
			.metadata("kind", d.kind().name())
			.metadata("resolutionCode", request.resolutionCode().name())
			.metadata("paymentEnded", ended));
		return this.store.discrepancy(id, false).orElseThrow();
	}

	@Transactional
	public DiscrepancyView ignore(CurrentUser actor, UUID id, IgnoreRequest request) {
		decideLimit(actor);
		UUID paymentId = this.store.discrepancy(id, false).orElseThrow(() -> ApiException.notFound("payment.discrepancy_not_found")).paymentId();
		this.payments.lock(paymentId);
		DiscrepancyView d = this.store.discrepancy(id, true).orElseThrow();
		if (!this.store.decide(id, DiscrepancyStatus.IGNORED, request.reasonCode().name(), null, actor.userId(), this.clock.instant())) {
			throw ApiException.conflict("payment.discrepancy_decided");
		}
		this.audit.record(AuditEntry.of("payment.discrepancy.ignore", AuditOutcome.SUCCESS)
			.target("payment_discrepancy", id)
			.school(d.schoolId())
			.metadata("paymentId", d.paymentId().toString())
			.metadata("kind", d.kind().name())
			.metadata("reasonCode", request.reasonCode().name()));
		return this.store.discrepancy(id, false).orElseThrow();
	}

	/**
	 * RETURNED_TO_PAYER: only a mismatch kind of a payment the core holds as MISMATCH (409 {@code payment.discrepancy_resolution_invalid}
	 * otherwise: a verified payment whose money went back is reversed instead). Locks the payment, marks it {@code MISMATCH_RETURNED} and,
	 * when it was still the payable's live attempt, ends it FAILED so the payable can be paid again ({@link PaymentFailed} follows).
	 */
	private boolean returnMismatch(DiscrepancyView d, PaymentRow row, String reference, Instant now) {
		if (!MISMATCH_KINDS.contains(d.kind())) {
			throw ApiException.conflict("payment.discrepancy_resolution_invalid");
		}
		if (!row.mismatch()) {
			throw ApiException.conflict("payment.discrepancy_resolution_invalid");
		}
		if ("MISMATCH_RETURNED".equals(row.failureReason())) {
			return false;
		}
		boolean live = row.status().live();
		this.jdbc.sql("""
				update payments set failure_reason = 'MISMATCH_RETURNED', status = case when status in ('INITIATED', 'PENDING') then 'FAILED' else status end,
				       checkout_url = null, next_check_at = null, updated_at = :now, version = version + 1
				 where id = :id""").param("now", ReconciliationStore.ts(now)).param("id", row.id()).update();
		this.payments.addTransaction(row.id(), "RECONCILE", "FINANCE", reference, live ? PaymentStatus.FAILED.name() : row.status().name(), null, null,
				"MISMATCH_RETURNED");
		if (live) {
			this.events.publishEvent(new PaymentFailed(row.id(), row.payableType(), row.payableId(), row.schoolId(), row.payerId(),
					PaymentStatus.FAILED.name(), "MISMATCH_RETURNED"));
		}
		return live;
	}

	/** Asks for a run now (the job starts it within a minute). 403 while off; 409 {@code payment.reconciliation_running} while one is open. */
	@Transactional
	public RunView requestRun(CurrentUser actor) {
		this.settings.requireEnabled();
		this.limiter.consume("payment-reconcile-request", actor.userId().toString(), 10, Duration.ofHours(1), "payment.reconciliation_rate_limited",
				RateLimiter.FailureMode.CLOSED);
		Instant now = this.clock.instant();
		UUID run = this.store.requestRun(RunTrigger.MANUAL, actor.userId(), now.minus(Duration.ofDays(this.settings.windowDays())), now, now)
			.orElseThrow(() -> ApiException.conflict("payment.reconciliation_running"));
		this.audit.record(AuditEntry.of("payment.reconciliation.request", AuditOutcome.SUCCESS).target("payment_reconciliation_run", run));
		return this.store.run(run).orElseThrow();
	}

	@Transactional(readOnly = true)
	public CursorPage<RunView> runs(String cursor, Integer limit) {
		return this.store.runs(cursor, limit);
	}

	private void decideLimit(CurrentUser actor) {
		this.limiter.consume("payment-discrepancy-write", actor.userId().toString(), 300, Duration.ofHours(1), "payment.reconciliation_rate_limited",
				RateLimiter.FailureMode.CLOSED);
	}

}
