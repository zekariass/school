package com.nemaz.school.payments.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.payments.PaymentFailed;
import com.nemaz.school.payments.PaymentSucceeded;
import com.nemaz.school.payments.application.PaymentStore.PaymentRow;
import com.nemaz.school.payments.domain.PaymentMatch;
import com.nemaz.school.payments.domain.PaymentMatch.Decision;
import com.nemaz.school.payments.domain.PaymentProvider;
import com.nemaz.school.payments.domain.PaymentProvider.StatusQuery;
import com.nemaz.school.payments.domain.PaymentStatus;
import com.nemaz.school.payments.domain.ProviderStatus;
import com.nemaz.school.payments.domain.ProviderUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The only path to a payment's outcome (D30). Every trigger (a verified webhook, the payer's return from checkout, the status
 * poller, a resumed attempt) comes here, and here the server asks the provider itself, then decides with {@link PaymentMatch}
 * under a row lock:
 * <ul>
 * <li>the provider call runs outside any transaction (no database connection or lock is held while waiting for it);</li>
 * <li>the decision runs in one short transaction that locks the payment row and re-reads it, so parallel triggers (duplicate
 * webhooks, a webhook racing the poller) apply an outcome once: SUCCEEDED, its audit row and {@link PaymentSucceeded} happen
 * exactly once per payment;</li>
 * <li>SUCCEEDED and a MISMATCH are final for the automatic paths; a FAILED or CANCELLED payment still turns SUCCEEDED when the
 * provider later confirms a matching success (the money arrived);</li>
 * <li>the provider's answer is kept only as the normalized row of {@code payment_transactions}, written when it changes the
 * payment.</li>
 * </ul>
 */
@Component
class PaymentVerifier {

	private static final Logger log = LoggerFactory.getLogger(PaymentVerifier.class);

	/** What asked for the check (stored with the transaction row and the audit). */
	enum Trigger {

		INITIATE, WEBHOOK, CONFIRM, POLL,
		/** The reconciliation (M29) asked the provider and applies its answer through the same rule. */
		RECONCILE

	}

	/** The payment after the check, and whether this check changed it. */
	record Result(PaymentRow payment, Decision decision, boolean changed) {
	}

	private final PaymentStore store;

	private final PaymentProviders providers;

	private final TransactionTemplate tx;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final PaymentProperties props;

	PaymentVerifier(PaymentStore store, PaymentProviders providers, TransactionTemplate tx, AuditLog audit,
			ApplicationEventPublisher events, Clock clock, PaymentProperties props) {
		this.store = store;
		this.providers = providers;
		this.tx = tx;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
		this.props = props;
	}

	/**
	 * Asks the provider about the payment and applies the answer. Throws {@link ProviderUnavailableException} when the provider
	 * cannot be asked (nothing changes then).
	 */
	Result verify(UUID paymentId, Trigger trigger) {
		PaymentRow row = this.store.find(paymentId).orElseThrow(() -> new IllegalStateException("Unknown payment"));
		if (row.final_()) {
			return new Result(row, null, false);
		}
		PaymentProvider adapter = this.providers.adapter(row.providerCode())
			.orElseThrow(() -> new ProviderUnavailableException("adapter_not_configured"));
		ProviderStatus answer = adapter.queryStatus(new StatusQuery(row.merchantReference(), row.providerReference(), row.currencyCode()));
		return this.tx.execute((status) -> apply(paymentId, answer, trigger));
	}

	/**
	 * Applies an answer the caller already got from the provider (the reconciliation asks once and compares, M29), through exactly the
	 * same decision as {@link #verify}: row lock, re-read, {@link PaymentMatch}, once. Never call it inside another transaction.
	 */
	Result applyAnswer(UUID paymentId, ProviderStatus answer, Trigger trigger) {
		return this.tx.execute((status) -> apply(paymentId, answer, trigger));
	}

	private Result apply(UUID paymentId, ProviderStatus answer, Trigger trigger) {
		PaymentRow row = this.store.lock(paymentId).orElseThrow(() -> new IllegalStateException("Unknown payment"));
		if (row.final_()) {
			return new Result(row, null, false);
		}
		Instant now = this.clock.instant();
		Decision decision = PaymentMatch.decide(row.expected(), answer);
		String providerStatus = (answer != null && answer.status() != null) ? answer.status().name() : "NOT_FOUND";
		switch (decision) {
			case SUCCEEDED -> {
				this.store.addTransaction(paymentId, "VERIFY", trigger.name(), answer.providerTransactionRef(), providerStatus,
						answer.amountMinor(), answer.currencyCode(), decision.name());
				this.store.markSucceeded(paymentId, answer.providerReference(), now);
				this.audit.record(entry("payment.succeeded", AuditOutcome.SUCCESS, row, trigger)
					.metadata("late", row.status().live() ? null : row.status().name()));
				this.events.publishEvent(new PaymentSucceeded(paymentId, row.payableType(), row.payableId(), row.schoolId(),
						row.payerId(), row.providerCode(), row.amountMinor(), row.currencyCode(), now));
			}
			case AMOUNT_MISMATCH, CURRENCY_MISMATCH, REFERENCE_MISMATCH -> {
				this.store.addTransaction(paymentId, "VERIFY", trigger.name(), answer.providerTransactionRef(), providerStatus,
						answer.amountMinor(), answer.currencyCode(), decision.name());
				this.store.markMismatch(paymentId, decision.name(), now);
				this.audit.record(entry("payment.mismatch", AuditOutcome.FAILURE, row, trigger).metadata("reason", decision.name()));
				log.warn("Payment {} needs review: the provider's answer did not match ({})", paymentId, decision);
			}
			case FAILED, CANCELLED -> {
				if (!row.status().live()) {
					return new Result(row, decision, false);
				}
				PaymentStatus ended = (decision == Decision.FAILED) ? PaymentStatus.FAILED : PaymentStatus.CANCELLED;
				String reason = (decision == Decision.FAILED) ? "PROVIDER_FAILED" : "PROVIDER_CANCELLED";
				end(row, ended, reason, trigger, providerStatus, answer, now);
			}
			case PENDING -> {
				if (!row.status().live()) {
					return new Result(row, decision, false);
				}
				Instant cutoff = (trigger == Trigger.INITIATE) ? row.expiresAt() : row.expiresAt().plus(this.props.expiryGrace());
				if (now.isAfter(cutoff)) {
					end(row, PaymentStatus.CANCELLED, "EXPIRED", trigger, providerStatus, answer, now);
				}
				else {
					this.store.scheduleNextCheck(paymentId, now, now.plus(backoff(row.checkAttempts())));
					return new Result(this.store.find(paymentId).orElseThrow(), decision, false);
				}
			}
		}
		return new Result(this.store.find(paymentId).orElseThrow(), decision, true);
	}

	private void end(PaymentRow row, PaymentStatus status, String reason, Trigger trigger, String providerStatus,
			ProviderStatus answer, Instant now) {
		this.store.addTransaction(row.id(), "VERIFY", trigger.name(), (answer != null) ? answer.providerTransactionRef() : null,
				providerStatus, (answer != null) ? answer.amountMinor() : null, (answer != null) ? answer.currencyCode() : null,
				reason);
		this.store.markEnded(row.id(), status, reason, now);
		this.audit.record(entry("payment.ended", AuditOutcome.SUCCESS, row, trigger).metadata("status", status.name())
			.metadata("reason", reason));
		this.events.publishEvent(new PaymentFailed(row.id(), row.payableType(), row.payableId(), row.schoolId(), row.payerId(),
				status.name(), reason));
	}

	/** Exponential, from one minute up to {@code pollMaxBackoff}. */
	Duration backoff(int attempts) {
		Duration delay = Duration.ofMinutes(1L << Math.min(Math.max(attempts, 0), 10));
		return (delay.compareTo(this.props.pollMaxBackoff()) > 0) ? this.props.pollMaxBackoff() : delay;
	}

	static AuditEntry entry(String action, AuditOutcome outcome, PaymentRow row, Trigger trigger) {
		return AuditEntry.of(action, outcome)
			.target("payment", row.id())
			.school(row.schoolId())
			.metadata("provider", row.providerCode())
			.metadata("payableType", row.payableType())
			.metadata("payableId", row.payableId().toString())
			.metadata("amountMinor", row.amountMinor())
			.metadata("currency", row.currencyCode())
			.metadata("trigger", (trigger != null) ? trigger.name() : null);
	}

}
