package com.nemaz.school.tutoring.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tutoring.application.PayoutAccounts;
import com.nemaz.school.tutoring.application.PayoutModels.AccountRejectRequest;
import com.nemaz.school.tutoring.application.PayoutModels.AccountStatus;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutAccountNumberView;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutAccountView;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutFailedRequest;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutMethodRequest;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutMethodView;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutPaidRequest;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutRejectRequest;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutStatus;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutView;
import com.nemaz.school.tutoring.application.Payouts;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platform finance's side of payouts (M49, D60): the banks and wallets of each country, checking tutors' payout accounts, and the
 * payout queue (review, approve, second approval, reject, record the transfer as paid, record that it came back). Permission
 * {@code platform.tutoring.finance} at platform scope only; everybody else is 403. Nobody acts on their own account or payout (409).
 */
@RestController
@RequestMapping("/api/v1/platform/tutoring")
@Tag(name = "tutoring")
public class PlatformPayoutController {

	private static final String FINANCE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_FINANCE + "')";

	private final PayoutAccounts accounts;

	private final Payouts payouts;

	PlatformPayoutController(PayoutAccounts accounts, Payouts payouts) {
		this.accounts = accounts;
		this.payouts = payouts;
	}

	// --- methods -------------------------------------------------------------------------------------

	@GetMapping("/payout-methods")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listPlatformPayoutMethods", summary = "The payout methods (banks and wallets) of every country, or of one")
	public List<PayoutMethodView> methods(@RequestParam(required = false) String countryCode) {
		return this.accounts.methods(countryCode);
	}

	@PutMapping("/payout-methods/{code}")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "putPlatformPayoutMethod", summary = """
			Add or change a payout method (code: upper-case letters, digits and _). A method stays in its country (409 \\
			tutoring.payout_method_country_fixed); switch it off instead of removing it. 400 tutoring.payout_method_invalid""")
	public PayoutMethodView putMethod(@PathVariable String code, @Valid @RequestBody PayoutMethodRequest request) {
		return this.accounts.putMethod(CurrentUser.require(), code, request);
	}

	// --- accounts ------------------------------------------------------------------------------------

	@GetMapping("/payout-accounts")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listPlatformPayoutAccounts", summary = "Tutors' payout accounts by status (masked numbers), oldest first, keyset paging")
	public CursorPage<PayoutAccountView> accounts(@RequestParam(required = false) AccountStatus status, @RequestParam(required = false) UUID tutorId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.accounts.list(status, tutorId, cursor, limit);
	}

	@GetMapping("/payout-accounts/{accountId}/number")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "getPlatformPayoutAccountNumber", summary = """
			The full number of an UNVERIFIED account, to check it with the bank or wallet (audited, rate limited, Cache-Control no-store; \\
			409 tutoring.payout_account_decided once decided, tutoring.payout_own for one's own). Keep it on screen only""")
	public ResponseEntity<PayoutAccountNumberView> number(@PathVariable UUID accountId) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(this.accounts.revealNumber(CurrentUser.require(), accountId));
	}

	@PostMapping("/payout-accounts/{accountId}/verify")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "verifyPlatformPayoutAccount", summary = "Mark an UNVERIFIED account as checked. 409 tutoring.payout_account_decided, tutoring.payout_own")
	public PayoutAccountView verify(@PathVariable UUID accountId) {
		return this.accounts.verify(CurrentUser.require(), accountId);
	}

	@PostMapping("/payout-accounts/{accountId}/reject")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "rejectPlatformPayoutAccount", summary = """
			Refuse an account with a reason code (also a VERIFIED one that turned out wrong, unless a payout to it is open: 409 \\
			tutoring.payout_account_in_use)""")
	public PayoutAccountView reject(@PathVariable UUID accountId, @Valid @RequestBody AccountRejectRequest request) {
		return this.accounts.reject(CurrentUser.require(), accountId, request.reasonCode());
	}

	// --- payouts -------------------------------------------------------------------------------------

	@GetMapping("/payouts")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listPlatformPayouts", summary = """
			Payout requests by status, tutor and currency, oldest first, keyset paging; an open one carries availableMinor (what the tutor may \\
			still be paid out besides it)""")
	public CursorPage<PayoutView> payouts(@RequestParam(required = false) PayoutStatus status, @RequestParam(required = false) UUID tutorId,
			@RequestParam(required = false) String currencyCode, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.payouts.list(status, tutorId, currencyCode, cursor, limit);
	}

	@GetMapping("/payouts/{payoutId}")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "getPlatformPayout", summary = "One payout request")
	public PayoutView payout(@PathVariable UUID payoutId) {
		return this.payouts.get(payoutId);
	}

	@PostMapping("/payouts/{payoutId}/review")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "reviewPlatformPayout", summary = "Take a REQUESTED payout into review. 409 tutoring.payout_invalid_state, tutoring.payout_own")
	public PayoutView review(@PathVariable UUID payoutId) {
		return this.payouts.review(CurrentUser.require(), payoutId);
	}

	@PostMapping("/payouts/{payoutId}/approve")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "approvePlatformPayout", summary = """
			Approve (the first approval when two are needed: it stays UNDER_REVIEW). 409 tutoring.payout_invalid_state, tutoring.payout_own, \\
			tutoring.payout_exceeds_balance, tutoring.payout_account_unverified""")
	public PayoutView approve(@PathVariable UUID payoutId) {
		return this.payouts.approve(CurrentUser.require(), payoutId);
	}

	@PostMapping("/payouts/{payoutId}/second-approve")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "secondApprovePlatformPayout", summary = """
			The second approval of a payout above tutoring.payout_second_approval_minor, by a finance person other than the first approver (409 \\
			tutoring.payout_second_person)""")
	public PayoutView secondApprove(@PathVariable UUID payoutId) {
		return this.payouts.secondApprove(CurrentUser.require(), payoutId);
	}

	@PostMapping("/payouts/{payoutId}/reject")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "rejectPlatformPayout", summary = """
			Reject an open payout with a reason code: nothing is paid and the amount is available again. An APPROVED one only with \\
			NOT_TRANSFERRED (400 tutoring.payout_reject_reason_invalid)""")
	public PayoutView reject(@PathVariable UUID payoutId, @Valid @RequestBody PayoutRejectRequest request) {
		return this.payouts.reject(CurrentUser.require(), payoutId, request.reasonCode());
	}

	@PostMapping("/payouts/{payoutId}/paid")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "markPlatformPayoutPaid", summary = """
			Record the transfer made outside the system with its reference: PAID and the PAYOUT ledger entry. Always allowed from APPROVED (a \\
			transfer that was made is recorded even if a refund since made the available balance negative). 400 tutoring.payout_reference_invalid; \\
			409 tutoring.payout_invalid_state""")
	public PayoutView paid(@PathVariable UUID payoutId, @Valid @RequestBody PayoutPaidRequest request) {
		return this.payouts.markPaid(CurrentUser.require(), payoutId, request.transferReference());
	}

	@PostMapping("/payouts/{payoutId}/failed")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "markPlatformPayoutFailed", summary = "A PAID transfer came back: FAILED and the PAYOUT_RETURNED ledger entry (the amount is available again)")
	public PayoutView failed(@PathVariable UUID payoutId, @Valid @RequestBody PayoutFailedRequest request) {
		return this.payouts.markFailed(CurrentUser.require(), payoutId, request.reasonCode());
	}

}
