package com.nemaz.school.billing;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.subscriptions.PriceQuote;

/**
 * Issuing and reading the platform's invoices for a subscriber module (the tutors module today). Paying is the payment core's
 * ({@code POST /payments} with payable type {@code PLATFORM_INVOICE}); settling reaches the subscriber through
 * {@link PlatformInvoiceSubscriber}.
 */
public interface PlatformInvoices {

	/** The payable type the payment core knows invoices by. */
	String PAYABLE_TYPE = "PLATFORM_INVOICE";

	/** Invoice status {@code ISSUED}: open and payable. */
	String ISSUED = "ISSUED";

	/**
	 * Issues an invoice for one period at the quoted price, numbered per platform and year. The caller has checked who may be invoiced
	 * and holds the subscriber's lock; there is at most one open invoice per subscriber (a second one is 409 {@code billing.invoice_open}).
	 */
	PlatformInvoice issue(String subscriberType, UUID subscriberId, PriceQuote quote, LocalDate periodStart, LocalDate periodEnd, LocalDate dueDate);

	/** The subscriber's open (ISSUED or OVERDUE) invoice, if any. */
	Optional<PlatformInvoice> open(String subscriberType, UUID subscriberId);

	/** One invoice of the subscriber; empty for anybody else's (the caller answers 404). */
	Optional<PlatformInvoice> find(UUID invoiceId, String subscriberType, UUID subscriberId);

	/**
	 * Whether a payment of the invoice is still going on: one initiated or pending at the provider, or one the provider confirmed that
	 * billing has not settled yet. The invoice must not be voided or replaced while this is true (the money may still arrive).
	 */
	boolean paymentInProgress(UUID invoiceId);

	/**
	 * Voids the subscriber's open invoice (no one can pay it any more); how many (0 or 1). For when the subscriber leaves (a tutor who
	 * erased their profile); paid invoices are accounting records and are never touched.
	 */
	int voidOpen(String subscriberType, UUID subscriberId, String reasonCode);

	/** The subscriber's invoices, newest first (keyset). */
	CursorPage<PlatformInvoice> list(String subscriberType, UUID subscriberId, String cursor, Integer limit);

}
