package com.nemaz.school.settlements.application;

import com.nemaz.school.payments.PaymentReversed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Writes the reversal of a school payment the moment platform finance marks it REVERSED (M29, {@link PaymentReversed}), instead of waiting
 * for the sweep, which stays the safety net. Idempotent (the ledger writes a reversal once per payment, under the school's lock); delivered
 * at least once. A payment the ledger has not credited yet (its success event is still on its way) is credited first and reversed at once,
 * so the two net to zero whatever order the events arrive in.
 */
@Component
class SettlementReversals {

	private static final Logger log = LoggerFactory.getLogger(SettlementReversals.class);

	private final SettlementLedger ledger;

	SettlementReversals(SettlementLedger ledger) {
		this.ledger = ledger;
	}

	@ApplicationModuleListener
	void on(PaymentReversed event) {
		if (event.schoolId() == null) {
			return;
		}
		try {
			this.ledger.credit(event.paymentId());
			this.ledger.reverse(event.paymentId());
		}
		catch (RuntimeException ex) {
			// ids and the exception class only; the event stays incomplete and is delivered again (the sweep would write it too)
			log.error("The reversal of payment {} could not be written to its school's settlement ledger ({}); it will be retried",
					event.paymentId(), ex.getClass().getName());
			throw ex;
		}
	}

}
