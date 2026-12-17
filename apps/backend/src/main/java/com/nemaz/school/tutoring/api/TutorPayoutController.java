package com.nemaz.school.tutoring.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutoring.application.PayoutAccounts;
import com.nemaz.school.tutoring.application.PayoutModels;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutAccountCreateRequest;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutAccountView;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutCreateRequest;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutMethodView;
import com.nemaz.school.tutoring.application.PayoutModels.PayoutView;
import com.nemaz.school.tutoring.application.Payouts;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The tutor's payouts (M49): where the money goes (accounts of a bank or wallet of the tutor's country, checked by platform finance) and
 * the requests. Every endpoint is the caller's own; an account without a tutor profile is 404 {@code tutor.profile_not_found}.
 */
@RestController
@RequestMapping("/api/v1/tutoring/wallet")
@Tag(name = "tutoring")
public class TutorPayoutController {

	private final PayoutAccounts accounts;

	private final Payouts payouts;

	TutorPayoutController(PayoutAccounts accounts, Payouts payouts) {
		this.accounts = accounts;
		this.payouts = payouts;
	}

	@GetMapping("/payout-methods")
	@Operation(operationId = "listTutorPayoutMethods", summary = "The banks and wallets of the tutor's country that payouts can go to")
	public List<PayoutMethodView> methods() {
		return this.accounts.methodsForTutor(CurrentUser.require());
	}

	@GetMapping("/payout-terms")
	@Operation(operationId = "getTutorPayoutTerms", summary = "The currency, the minimum and the most a payout request may have now")
	public PayoutModels.PayoutTermsView terms() {
		return this.payouts.terms(CurrentUser.require());
	}

	@GetMapping("/payout-accounts")
	@Operation(operationId = "listTutorPayoutAccounts", summary = "The tutor's payout accounts, the numbers masked (****1234)")
	public List<PayoutAccountView> accounts() {
		return this.accounts.mine(CurrentUser.require());
	}

	@PostMapping("/payout-accounts")
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutorPayoutAccount", summary = """
			Add a payout account (UNVERIFIED until platform finance checks it). The number is sealed when stored and never shown again in full. \\
			Not idempotent on purpose (the number would be hashed into the idempotency store): a repeat of the same number is 409 \\
			tutoring.payout_account_exists. 400 tutoring.payout_method_invalid, tutoring.payout_account_number_invalid, tutoring.payout_holder_invalid; \\
			409 tutoring.payout_account_limit (3); 503 tutoring.encryption_unavailable""")
	public PayoutAccountView addAccount(@Valid @RequestBody PayoutAccountCreateRequest request) {
		return this.accounts.add(CurrentUser.require(), request);
	}

	@DeleteMapping("/payout-accounts/{accountId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteTutorPayoutAccount", summary = """
			Remove a payout account: the name and number are erased (the payouts made to it keep the bank and the last four). 409 \\
			tutoring.payout_account_in_use while a payout to it is open""")
	public void removeAccount(@PathVariable UUID accountId) {
		this.accounts.remove(CurrentUser.require(), accountId);
	}

	@GetMapping("/payouts")
	@Operation(operationId = "listTutorPayouts", summary = "The tutor's payout requests, newest first, keyset paging")
	public CursorPage<PayoutView> payouts(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.payouts.mine(CurrentUser.require(), cursor, limit);
	}

	@GetMapping("/payouts/{payoutId}")
	@Operation(operationId = "getTutorPayout", summary = "One of the tutor's payout requests")
	public PayoutView payout(@PathVariable UUID payoutId) {
		return this.payouts.mineOne(CurrentUser.require(), payoutId);
	}

	@PostMapping("/payouts")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutorPayout", summary = """
			Ask for a payout to a VERIFIED account (409 tutoring.payout_account_unverified): at least tutoring.payout_min_minor (422 \\
			tutoring.payout_below_minimum with minimumMinor), at most the available balance less any open request (409 \\
			tutoring.payout_exceeds_balance with availableMinor; a negative balance after a refund blocks requests), one open request at a time \\
			(409 tutoring.payout_open_exists), in the currency of the tutor's country (422 tutoring.payout_currency_invalid)""")
	public PayoutView request(@Valid @RequestBody PayoutCreateRequest request) {
		return this.payouts.request(CurrentUser.require(), request);
	}

	@PostMapping("/payouts/{payoutId}/withdraw")
	@Operation(operationId = "withdrawTutorPayout", summary = """
			Take back the tutor's own payout request, only while it is REQUESTED (a request that finance took into review or approved is \\
			409 tutoring.payout_invalid_state; someone else's is 404 tutoring.payout_not_found). The request becomes WITHDRAWN: nothing is paid, \\
			the ledger is not touched and the amount is available again. Repeating it on a withdrawn request answers it unchanged""")
	public PayoutView withdraw(@PathVariable UUID payoutId) {
		return this.payouts.withdraw(CurrentUser.require(), payoutId);
	}

}
