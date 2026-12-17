package com.nemaz.school.payments.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.error.ProblemDetailFactory;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.payments.PayableReversal;
import com.nemaz.school.payments.PayableReversal.ReversalCheck;
import com.nemaz.school.payments.PaymentReversed;
import com.nemaz.school.payments.application.PaymentStore.PaymentRow;
import com.nemaz.school.payments.application.ReconciliationModels.DiscrepancyView;
import com.nemaz.school.payments.application.ReconciliationModels.PaymentSummary;
import com.nemaz.school.payments.application.ReconciliationModels.ReversalPreview;
import com.nemaz.school.payments.application.ReconciliationModels.ReversalView;
import com.nemaz.school.payments.application.ReconciliationModels.ReverseRequest;
import com.nemaz.school.payments.domain.PaymentStatus;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Marking a verified successful payment REVERSED (M29, D30 "corrected by reversal, never edited"): platform finance records that the money
 * went back to the payer outside the system (a refund made by hand) or was taken back (a chargeback), with a reason code and the provider's
 * or bank's reference. Always the whole payment. In <b>one transaction</b>:
 * <ol>
 * <li>the payment row is locked and must still be SUCCEEDED and VERIFIED (409 {@code payment.already_reversed}, {@code payment.reversal_state});</li>
 * <li>the payable's owner reverses its own effects ({@link PayableReversal#reverse}: fees, billing; tutoring only confirms that its own
 * refund flow already gave the money back) or refuses with its own 409; a type without an owner bean is 409
 * {@code payment.reversal_unsupported};</li>
 * <li>REVERSED, a {@code payment_transactions} row (REVERSAL by FINANCE), the append-only {@code payment_reversals} row, every OPEN
 * discrepancy of the payment resolved as REVERSAL_RECORDED, the audit row (ids and codes, never an amount or the reference) and
 * {@link PaymentReversed} (the school settlement ledger listens).</li>
 * </ol>
 * Ships off ({@code payments.reconciliation.enabled}); rate limited per finance person, failing closed.
 */
@Service
public class PaymentReversals {

	static final Pattern REFERENCE = Pattern.compile("^[A-Za-z0-9 ._/#:-]{1,100}$");

	private final Map<String, PayableReversal> owners = new HashMap<>();

	private final PaymentStore payments;

	private final ReconciliationStore store;

	private final ReconciliationSettings settings;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final RateLimiter limiter;

	private final Clock clock;

	private final ProblemDetailFactory problems;

	PaymentReversals(List<PayableReversal> owners, PaymentStore payments, ReconciliationStore store, ReconciliationSettings settings, JdbcClient jdbc,
			AuditLog audit, ApplicationEventPublisher events, RateLimiter limiter, Clock clock, ProblemDetailFactory problems) {
		for (PayableReversal owner : owners) {
			for (String type : owner.payableTypes()) {
				if (this.owners.putIfAbsent(type, owner) != null) {
					throw new IllegalStateException("Two payable reversal beans own the type " + type);
				}
			}
		}
		this.payments = payments;
		this.store = store;
		this.settings = settings;
		this.jdbc = jdbc;
		this.audit = audit;
		this.events = events;
		this.limiter = limiter;
		this.clock = clock;
		this.problems = problems;
	}

	private ReversalPreview refused(PaymentSummary payment, String code) {
		String message = this.problems.create(HttpStatus.CONFLICT, code, new Object[0], LocaleContextHolder.getLocale()).getDetail();
		return new ReversalPreview(payment, false, code, message, List.of());
	}

	/** What reversing the payment would do now (finance's confirmation). Reads only. 404 {@code payment.not_found}. */
	@Transactional(readOnly = true)
	public ReversalPreview preview(UUID paymentId) {
		PaymentSummary payment = this.store.payment(paymentId).orElseThrow(() -> ApiException.notFound("payment.not_found"));
		String state = stateRefusal(payment.status(), payment.verificationStatus());
		if (state != null) {
			return refused(payment, state);
		}
		PayableReversal owner = this.owners.get(payment.payableType());
		if (owner == null) {
			return refused(payment, "payment.reversal_unsupported");
		}
		ReversalCheck check = owner.check(paymentId);
		if (!check.allowed()) {
			return refused(payment, check.refusalCode());
		}
		List<String> effects = new ArrayList<>(check.effects());
		if (payment.schoolId() != null) {
			// the school settlement ledger (D46) credits every verified payment of a school payable and takes it back on PaymentReversed
			effects.add("SCHOOL_SETTLEMENT_REVERSED");
		}
		return new ReversalPreview(payment, true, null, null, effects);
	}

	@Transactional
	public ReversalView reverse(CurrentUser actor, UUID paymentId, ReverseRequest request) {
		this.settings.requireEnabled();
		String reference = (request.providerReference() != null) ? request.providerReference().trim() : "";
		if (!REFERENCE.matcher(reference).matches()) {
			throw ApiException.badRequest("payment.reversal_reference_invalid");
		}
		this.limiter.consume("payment-reversal-write", actor.userId().toString(), 30, Duration.ofHours(1), "payment.reconciliation_rate_limited",
				RateLimiter.FailureMode.CLOSED);
		PaymentRow row = this.payments.lock(paymentId).orElseThrow(() -> ApiException.notFound("payment.not_found"));
		String state = stateRefusal(row.status().name(), row.verificationStatus());
		if (state != null) {
			throw ApiException.conflict(state);
		}
		if (request.discrepancyId() != null) {
			DiscrepancyView d = this.store.discrepancy(request.discrepancyId(), false)
				.orElseThrow(() -> ApiException.notFound("payment.discrepancy_not_found"));
			if (!d.paymentId().equals(paymentId)) {
				throw ApiException.badRequest("payment.discrepancy_other_payment");
			}
		}
		PayableReversal owner = Optional.ofNullable(this.owners.get(row.payableType()))
			.orElseThrow(() -> ApiException.conflict("payment.reversal_unsupported"));
		// the owner's effects first, in this transaction: a refusal rolls everything back
		owner.reverse(new PayableReversal.Reversal(paymentId, row.payableType(), row.payableId(), row.schoolId(), request.reasonCode().name(),
				actor.userId()));
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update payments set status = 'REVERSED', checkout_url = null, next_check_at = null, updated_at = :now, version = version + 1
				 where id = :id and status = 'SUCCEEDED' and verification_status = 'VERIFIED'""")
			.param("now", ReconciliationStore.ts(now))
			.param("id", paymentId)
			.update();
		this.payments.addTransaction(paymentId, "REVERSAL", "FINANCE", reference, PaymentStatus.REVERSED.name(), row.amountMinor(), row.currencyCode(),
				request.reasonCode().name());
		UUID reversalId = Ids.newId();
		this.store.insertReversal(reversalId, paymentId, row.schoolId(), row.payableType(), request.reasonCode(), reference, row.amountMinor(),
				row.currencyCode(), request.discrepancyId(), actor.userId(), now);
		int resolved = this.store.resolveAllOf(paymentId, "REVERSAL_RECORDED", actor.userId(), now);
		this.audit.record(AuditEntry.of("payment.reversed", AuditOutcome.SUCCESS)
			.target("payment", paymentId)
			.school(row.schoolId())
			.metadata("reversalId", reversalId.toString())
			.metadata("reasonCode", request.reasonCode().name())
			.metadata("payableType", row.payableType())
			.metadata("payableId", row.payableId().toString())
			.metadata("provider", row.providerCode())
			.metadata("discrepanciesResolved", resolved));
		this.events.publishEvent(new PaymentReversed(paymentId, row.payableType(), row.payableId(), row.schoolId(), reversalId,
				request.reasonCode().name(), now));
		return this.store.reversalOf(paymentId).orElseThrow();
	}

	/** The core's own refusal for a payment that is not a verified success (null when it may be reversed). */
	static String stateRefusal(String status, String verification) {
		if (PaymentStatus.REVERSED.name().equals(status)) {
			return "payment.already_reversed";
		}
		if (!PaymentStatus.SUCCEEDED.name().equals(status) || !"VERIFIED".equals(verification)) {
			return "payment.reversal_state";
		}
		return null;
	}

}
