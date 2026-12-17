package com.nemaz.school.payments.domain;

import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * The import point for a provider's settlement report file (M29, owner decision of 16 December 2026: reconciliation starts without these
 * files; the parsers come when the owner has a sample file of each provider). <b>No implementation exists yet.</b> One bean per provider in
 * {@code payments.infrastructure}, whose {@link #providerCode()} is a row of {@code payment_providers}; the import service (not built)
 * stores the file's lines in {@code payment_settlement_lines} (Database_Design §4.26 "As built (M29)") and matches each to a payment by our
 * merchant reference, then compares amount, currency and type with our row, exactly like the status-query pass of the reconciliation
 * (a difference becomes a {@code payment_discrepancies} row with source {@code SETTLEMENT_REPORT}).
 * <p>
 * Rules for a parser (the same as for an adapter, README "Provider adapters"):
 * <ul>
 * <li>read at most {@code maxBytes} and refuse a larger file before parsing anything; never log or keep the file's text (it may hold a
 * payer's name or phone: map only the fields of {@link Line}, drop everything else);</li>
 * <li>amounts exact in minor units with the currency's {@code minor_units} (never rounded), signed as the provider reports them;</li>
 * <li>an unknown line type is {@code OTHER}, never PAYMENT; a line without our merchant reference stays unmatched;</li>
 * <li>a malformed file is refused as a whole with a reason code ({@link Refused}), never imported in part;</li>
 * <li>a contract test against the provider's documented or sample file, stored as a test resource with its source.</li>
 * </ul>
 */
public interface SettlementReportParser {

	/** The provider whose files this reads (a row of {@code payment_providers}). */
	String providerCode();

	/** Parses one file, or throws {@link Refused}. */
	Report parse(InputStream file, long maxBytes);

	/** A parsed file: the period it covers and its lines in file order. */
	record Report(LocalDate periodFrom, LocalDate periodTo, List<Line> lines) {
	}

	/**
	 * One line of a provider's settlement report, as the provider states it.
	 *
	 * @param lineNo position in the file, from 1
	 * @param type PAYMENT, REFUND, CHARGEBACK, FEE, ADJUSTMENT or OTHER
	 * @param merchantReference our reference, when the line names it
	 * @param providerReference the provider's checkout or payment id
	 * @param providerTransactionRef the provider's transaction id
	 * @param amountMinor signed amount in minor units
	 * @param feeMinor the provider's fee on the line, when stated
	 * @param currencyCode ISO 4217
	 * @param settledAt when the provider settled it, when stated
	 */
	record Line(int lineNo, String type, String merchantReference, String providerReference, String providerTransactionRef, long amountMinor,
			Long feeMinor, String currencyCode, Instant settledAt) {

		@Override
		public String toString() {
			return "Line[" + this.lineNo + " " + this.type + "]";
		}

	}

	/** A file that cannot be imported as a whole; {@code reason} is a code (never a quote of the file). */
	final class Refused extends RuntimeException {

		private final String reason;

		public Refused(String reason) {
			super("Settlement report refused: " + reason);
			this.reason = reason;
		}

		public String reason() {
			return this.reason;
		}

	}

}
