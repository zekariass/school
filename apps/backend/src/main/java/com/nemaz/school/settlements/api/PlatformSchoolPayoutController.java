package com.nemaz.school.settlements.api;

import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.settlements.application.SchoolPayoutAccounts;
import com.nemaz.school.settlements.application.SchoolPayouts;
import com.nemaz.school.settlements.application.SettlementModels.AccountNumberView;
import com.nemaz.school.settlements.application.SettlementModels.AccountRejectRequest;
import com.nemaz.school.settlements.application.SettlementModels.AccountStatus;
import com.nemaz.school.settlements.application.SettlementModels.AccountView;
import com.nemaz.school.settlements.application.SettlementModels.BalanceView;
import com.nemaz.school.settlements.application.SettlementModels.LineView;
import com.nemaz.school.settlements.application.SettlementModels.PayoutCreateRequest;
import com.nemaz.school.settlements.application.SettlementModels.PayoutFailedRequest;
import com.nemaz.school.settlements.application.SettlementModels.PayoutPaidRequest;
import com.nemaz.school.settlements.application.SettlementModels.PayoutRejectRequest;
import com.nemaz.school.settlements.application.SettlementModels.PayoutStatus;
import com.nemaz.school.settlements.application.SettlementModels.PayoutView;
import com.nemaz.school.settlements.application.SettlementReads;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platform finance's side of school payouts (D46): the balances owed to schools (and their CSV), checking schools' payout accounts, and the
 * payout queue (create, approve, second approval, reject, record the transfer as paid, record that it came back). Permission
 * {@code platform.school_payouts.manage} at platform scope only; everybody else is 403. Nobody acts on a payout to an account they
 * registered (409).
 */
@RestController
@RequestMapping("/api/v1/platform/school-payouts")
@Tag(name = "school-payouts")
public class PlatformSchoolPayoutController {

	private static final String FINANCE = "@authz.platform('" + Permissions.PLATFORM_SCHOOL_PAYOUTS_MANAGE + "')";

	private final SettlementReads reads;

	private final SchoolPayoutAccounts accounts;

	private final SchoolPayouts payouts;

	PlatformSchoolPayoutController(SettlementReads reads, SchoolPayoutAccounts accounts, SchoolPayouts payouts) {
		this.reads = reads;
		this.accounts = accounts;
		this.payouts = payouts;
	}

	// --- balances ------------------------------------------------------------------------------------

	@GetMapping("/balances")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listSchoolSettlementBalances", summary = """
			What the platform owes each school with a settlement ledger, per currency (pending, available, payable now, in a payout), with the \\
			account's status and the open payout; keyset paging; owing=true leaves out schools owed nothing""")
	public CursorPage<BalanceView> balances(@RequestParam(required = false) UUID schoolId, @RequestParam(required = false) String currencyCode,
			@RequestParam(required = false) Boolean owing, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.reads.balances(schoolId, currencyCode, owing, cursor, limit);
	}

	@GetMapping("/balances.csv")
	@RequiresStepUp
	@PreAuthorize(FINANCE)
	@Operation(operationId = "exportSchoolSettlementBalances", summary = """
			The balances as a CSV download (UTF-8 with a byte order mark, CRLF, headers in the caller's language, formulas neutralized; no account \\
			number). Audited (settlements.balances.export), rate limited (20 an hour, 429 settlement.rate_limited), at most 50000 rows (422 \\
			settlement.export_too_large)""",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> balancesCsv(@RequestParam(required = false) Boolean owing) {
		return SchoolPayoutController.csv(this.reads.balancesCsv(CurrentUser.require(), owing));
	}

	// --- accounts ------------------------------------------------------------------------------------

	@GetMapping("/accounts")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listSchoolPayoutAccounts", summary = "Schools' live payout accounts by status (masked numbers), oldest first, keyset paging")
	public CursorPage<AccountView> accounts(@RequestParam(required = false) AccountStatus status, @RequestParam(required = false) UUID schoolId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.accounts.list(status, schoolId, cursor, limit);
	}

	@GetMapping("/accounts/{accountId}/number")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "getSchoolPayoutAccountNumber", summary = """
			The full number of an UNVERIFIED account, to check it with the bank (audited, rate limited, Cache-Control no-store; 409 \\
			settlement.account_decided once decided, settlement.account_own for an account one registered). Keep it on screen only""")
	public ResponseEntity<AccountNumberView> number(@PathVariable UUID accountId) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(this.accounts.revealNumber(CurrentUser.require(), accountId));
	}

	@PostMapping("/accounts/{accountId}/verify")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "verifySchoolPayoutAccount", summary = "Mark an UNVERIFIED account as checked. 409 settlement.account_decided, settlement.account_own")
	public AccountView verify(@PathVariable UUID accountId) {
		return this.accounts.verify(CurrentUser.require(), accountId);
	}

	@PostMapping("/accounts/{accountId}/reject")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "rejectSchoolPayoutAccount", summary = """
			Refuse an account with a reason code (also a VERIFIED one that turned out wrong, unless a payout to it is open: 409 \\
			settlement.account_in_use)""")
	public AccountView reject(@PathVariable UUID accountId, @Valid @RequestBody AccountRejectRequest request) {
		return this.accounts.reject(CurrentUser.require(), accountId, request.reasonCode());
	}

	// --- payouts -------------------------------------------------------------------------------------

	@GetMapping("/payouts")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listPlatformSchoolPayouts", summary = """
			Payouts by status and school, oldest first, keyset paging; an open one carries availableMinor (the school's available balance now)""")
	public CursorPage<PayoutView> payouts(@RequestParam(required = false) PayoutStatus status, @RequestParam(required = false) UUID schoolId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.payouts.list(status, schoolId, cursor, limit, false);
	}

	@PostMapping("/payouts")
	@PreAuthorize(FINANCE)
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createSchoolPayout", summary = """
			Prepare a payout of a school's available balance up to the cut-off (default now): every uncovered ledger entry past the hold period. \\
			404 settlement.school_not_found; 403 settlement.disabled; 400 settlement.cutoff_invalid; 409 settlement.payout_open_exists, \\
			settlement.account_unverified, settlement.payout_own, settlement.nothing_to_pay, settlement.payout_exceeds_balance""")
	public PayoutView create(@Valid @RequestBody PayoutCreateRequest request) {
		return this.payouts.create(CurrentUser.require(), request);
	}

	@GetMapping("/payouts/{payoutId}")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "getPlatformSchoolPayout", summary = "One payout. 404 settlement.payout_not_found")
	public PayoutView payout(@PathVariable UUID payoutId) {
		return this.payouts.get(payoutId);
	}

	@GetMapping("/payouts/{payoutId}/lines")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listPlatformSchoolPayoutLines", summary = "The statement of one payout, oldest first, keyset paging")
	public CursorPage<LineView> lines(@PathVariable UUID payoutId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		this.payouts.get(payoutId);
		return this.payouts.lines(payoutId, cursor, limit);
	}

	@PostMapping("/payouts/{payoutId}/approve")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "approveSchoolPayout", summary = """
			The first of the two approvals every payout needs (CREATED to UNDER_REVIEW; the creator may give it). 409 \\
			settlement.payout_invalid_state, settlement.payout_own, \\
			settlement.payout_exceeds_balance, settlement.account_unverified; 403 settlement.disabled""")
	public PayoutView approve(@PathVariable UUID payoutId) {
		return this.payouts.approve(CurrentUser.require(), payoutId);
	}

	@PostMapping("/payouts/{payoutId}/second-approve")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "secondApproveSchoolPayout", summary = """
			The second approval (UNDER_REVIEW to APPROVED), by a finance person who is neither the creator nor the first approver (409 \\
			settlement.payout_second_person)""")
	public PayoutView secondApprove(@PathVariable UUID payoutId) {
		return this.payouts.secondApprove(CurrentUser.require(), payoutId);
	}

	@PostMapping("/payouts/{payoutId}/reject")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "rejectSchoolPayout", summary = """
			Reject an open payout with a reason code: nothing is paid and what it covered is owed again. An APPROVED one only with NOT_TRANSFERRED \\
			(400 settlement.payout_reject_reason_invalid)""")
	public PayoutView reject(@PathVariable UUID payoutId, @Valid @RequestBody PayoutRejectRequest request) {
		return this.payouts.reject(CurrentUser.require(), payoutId, request.reasonCode());
	}

	@PostMapping("/payouts/{payoutId}/paid")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "markSchoolPayoutPaid", summary = """
			Record the bank transfer made outside the system with its reference: PAID and the PAYOUT ledger entry. Always allowed from APPROVED. \\
			400 settlement.payout_reference_invalid; 409 settlement.payout_invalid_state""")
	public PayoutView paid(@PathVariable UUID payoutId, @Valid @RequestBody PayoutPaidRequest request) {
		return this.payouts.markPaid(CurrentUser.require(), payoutId, request.transferReference());
	}

	@PostMapping("/payouts/{payoutId}/failed")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "markSchoolPayoutFailed", summary = """
			A PAID transfer came back: FAILED, the PAYOUT_RETURNED ledger entry, and what it covered is owed again (WRONG_ACCOUNT or ACCOUNT_CLOSED \\
			sends the account back to UNVERIFIED)""")
	public PayoutView failed(@PathVariable UUID payoutId, @Valid @RequestBody PayoutFailedRequest request) {
		return this.payouts.markFailed(CurrentUser.require(), payoutId, request.reasonCode());
	}

}
