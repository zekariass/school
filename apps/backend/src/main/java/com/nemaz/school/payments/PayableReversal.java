package com.nemaz.school.payments;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Implemented by the module that owns a payable type, so that platform finance can mark one of its verified successful payments REVERSED
 * (M29: a refund made outside the system, or a chargeback). The payment core calls it <b>inside the reversal's own transaction</b>, after
 * it locked the payment row and before it writes REVERSED, so the payment and the owner's effects change together or not at all: there is
 * no moment in which the money is gone from the payment but still counted or spendable at the owner's side.
 * <ul>
 * <li>{@link #check}: what reversing would do now, without writing or locking anything (finance's confirmation screen). A refusal is a
 * stable error code of the owner (for example {@code fee.credit_in_use}): the owner cannot reverse it safely now and says what must
 * happen first.</li>
 * <li>{@link #reverse}: do it, idempotently (a second call for the same payment changes nothing). Take the owner's own locks in the
 * owner's usual order, check again under them, and refuse by throwing an {@code ApiException} (409 with the owner's code), which rolls
 * the whole reversal back. Never notify anybody with an amount or a name.</li>
 * </ul>
 * A payable type without a bean cannot be reversed (409 {@code payment.reversal_unsupported}): the core never guesses an owner's rules.
 */
public interface PayableReversal {

	/** The payable types this bean reverses (the same codes as the owner's {@link PayableSource}). */
	Set<String> payableTypes();

	/** What a reversal of the payment would do now, and whether it may happen. Reads only. */
	ReversalCheck check(UUID paymentId);

	/** Reverses the owner's effects of the payment in the caller's transaction, or throws a 409 {@code ApiException} with the reason. */
	void reverse(Reversal reversal);

	/**
	 * The reversal being recorded. Ids and codes only.
	 *
	 * @param paymentId the payment (locked by the core, still SUCCEEDED and VERIFIED)
	 * @param payableType the owner's type
	 * @param payableId the owner's id
	 * @param schoolId the school the money went to, or {@code null}
	 * @param reasonCode REFUND_OUTSIDE, CHARGEBACK, PROVIDER_REVERSED or OTHER
	 * @param actorId the platform finance person who records it
	 */
	record Reversal(UUID paymentId, String payableType, UUID payableId, UUID schoolId, String reasonCode, UUID actorId) {
	}

	/**
	 * What reversing would do.
	 *
	 * @param allowed whether it may happen now
	 * @param refusalCode the owner's error code when it may not ({@code null} when allowed)
	 * @param effects what the owner would do, as codes the console names (for example {@code FEE_RECEIPT_VOIDED}); empty when nothing
	 */
	record ReversalCheck(boolean allowed, String refusalCode, List<String> effects) {

		public static ReversalCheck allowed(List<String> effects) {
			return new ReversalCheck(true, null, List.copyOf(effects));
		}

		public static ReversalCheck refused(String code) {
			return new ReversalCheck(false, code, List.of());
		}

	}

}
