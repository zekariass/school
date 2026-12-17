package com.nemaz.school.tutors.api;

import java.util.UUID;

import com.nemaz.school.billing.PlatformInvoice;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutors.application.TutorListingModels.IssuedInvoice;
import com.nemaz.school.tutors.application.TutorListingModels.ListingSubscriptionView;
import com.nemaz.school.tutors.application.TutorListingSubscriptionService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A tutor's own listing subscription: the state, the free trial, the invoice of the next period and the invoices so far. Everything is
 * the caller's own ({@code /tutors/me/listing-subscription}); an account without a tutor profile gets 404 {@code tutor.profile_not_found},
 * a country where the directory is off 403 {@code tutor.directory_disabled}. Paying an invoice is the payment core's
 * ({@code POST /payments} with payableType {@code PLATFORM_INVOICE} and the invoice id, then {@code POST /payments/{id}/confirm}); success
 * is only what the server verified with the provider, never what the browser says. Paying buys a listing, never rank.
 */
@RestController
@RequestMapping("/api/v1/tutors/me/listing-subscription")
@Tag(name = "tutors")
public class TutorListingSubscriptionController {

	private final TutorListingSubscriptionService listing;

	TutorListingSubscriptionController(TutorListingSubscriptionService listing) {
		this.listing = listing;
	}

	@GetMapping
	@Operation(operationId = "getMyTutorListingSubscription", summary = """
			The caller's listing subscription: state (NONE, TRIALING, ACTIVE, GRACE, EXPIRED), the dates, whether the listing shows now, whether a free \
			trial can be started (trialAvailable, trialDays), the price of the next period in the tutor's country (null when the country has none), \
			whether the tutor can subscribe (canSubscribe, else blocked) and the open invoice if there is one. 404 tutor.profile_not_found, 403 \
			tutor.directory_disabled""")
	public ListingSubscriptionView mine() {
		return this.listing.view(CurrentUser.require());
	}

	@PostMapping("/trial")
	@Operation(operationId = "startMyTutorListingTrial", summary = """
			Starts the free trial (once per tutor, only before any other subscription; its length is a platform setting). Needs a VERIFIED tutor with an \
			approved listing and a price for the tutor's country. 409 tutor.trial_unavailable|trial_used|not_verified|subscription_listing_not_approved, \
			403 tutor.suspended, 422 tutor.subscription_no_price, 429 tutor.rate_limited""")
	public ListingSubscriptionView startTrial() {
		return this.listing.startTrial(CurrentUser.require());
	}

	@PostMapping("/invoices")
	@Idempotent
	@Operation(operationId = "createMyTutorListingInvoice", summary = """
			The invoice for the next period at the price of today (201), or the invoice that is already open at the price it was issued at (200). Pay it with \
			POST /payments {payableType: PLATFORM_INVOICE, payableId}. One period ahead at most. 409 tutor.subscription_paid_ahead|not_verified|\
			subscription_listing_not_approved, 403 tutor.suspended, 422 tutor.subscription_no_price, 429 tutor.rate_limited""")
	public ResponseEntity<PlatformInvoice> issue() {
		IssuedInvoice issued = this.listing.issueInvoice(CurrentUser.require());
		return ResponseEntity.status(issued.created() ? HttpStatus.CREATED : HttpStatus.OK).body(issued.invoice());
	}

	@GetMapping("/invoices")
	@Operation(operationId = "listMyTutorListingInvoices", summary = "The caller's invoices and receipts, newest first (keyset). 400 invalid_cursor")
	public CursorPage<PlatformInvoice> invoices(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.listing.invoices(CurrentUser.require(), cursor, limit);
	}

	@GetMapping("/invoices/{invoiceId}")
	@Operation(operationId = "getMyTutorListingInvoice", summary = """
			One of the caller's invoices; once paid it is also the receipt (number, period, amount, currency, paid date, provider). 404 \
			billing.invoice_not_found for anybody else's""")
	public PlatformInvoice invoice(@PathVariable UUID invoiceId) {
		return this.listing.invoice(CurrentUser.require(), invoiceId);
	}

}
