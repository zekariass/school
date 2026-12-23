package com.nemaz.school.settlements.api;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.settlements.application.SchoolPayoutAccounts;
import com.nemaz.school.settlements.application.SettlementModels.AccountRequest;
import com.nemaz.school.settlements.application.SettlementModels.AccountView;
import com.nemaz.school.settlements.application.SettlementModels.EntryView;
import com.nemaz.school.settlements.application.SettlementModels.LineView;
import com.nemaz.school.settlements.application.SettlementModels.OverviewView;
import com.nemaz.school.settlements.application.SettlementModels.PayoutView;
import com.nemaz.school.settlements.application.SettlementReads;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A school's side of its payouts (D46): what the platform owes it, its settlement ledger, its payouts with their statements, and its payout
 * bank account. {@code school.fees.manage} at the school: a school the caller cannot see is 404, a member without the permission 403; while
 * school payouts are off for the school's country every endpoint but the overview is 403 {@code settlement.disabled}.
 */
@RestController
@Tag(name = "school-payouts")
public class SchoolPayoutController {

	private static final String BASE = "/api/v1/schools/{schoolId}/payouts";

	private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

	private final SettlementReads reads;

	private final SchoolPayoutAccounts accounts;

	SchoolPayoutController(SettlementReads reads, SchoolPayoutAccounts accounts) {
		this.reads = reads;
		this.accounts = accounts;
	}

	@GetMapping(BASE + "/overview")
	@Operation(operationId = "getSchoolPayoutOverview", summary = """
			What the platform owes the school (pending, available, in a payout, payable now, paid out) in the currency of its country, its payout \\
			account (masked) and the payout in progress. enabled false while school payouts are off for the school's country""")
	public OverviewView overview(@PathVariable UUID schoolId) {
		return this.reads.overview(CurrentUser.require(), schoolId);
	}

	@PostMapping(BASE + "/account")
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "registerSchoolPayoutAccount", summary = """
			Register the school's payout bank account (it replaces the current one and must be checked by platform finance again; every finance \\
			person of the school is told). Not idempotent on purpose (the body holds the number). 400 settlement.account_number_invalid, \\
			settlement.holder_invalid, settlement.bank_invalid; 409 settlement.account_in_use (a payout to the current account is open), \\
			settlement.account_exists (the same number); 503 settlement.encryption_unavailable""")
	public AccountView registerAccount(@PathVariable UUID schoolId, @Valid @RequestBody AccountRequest request) {
		return this.accounts.register(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/entries")
	@Operation(operationId = "listSchoolSettlementEntries", summary = """
			The school's settlement ledger, newest first, keyset paging: credits of in-app payments (with the receipt number), the platform's \\
			processing cost, reversals, payouts and returned payouts (signed minor units)""")
	public CursorPage<EntryView> entries(@PathVariable UUID schoolId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.reads.entries(CurrentUser.require(), schoolId, cursor, limit);
	}

	@GetMapping(BASE)
	@Operation(operationId = "listSchoolPayouts", summary = "The school's payouts, newest first, keyset paging (never who in platform finance acted)")
	public CursorPage<PayoutView> payouts(@PathVariable UUID schoolId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.reads.schoolPayouts(CurrentUser.require(), schoolId, cursor, limit);
	}

	@GetMapping(BASE + "/{payoutId}")
	@Operation(operationId = "getSchoolPayout", summary = "One payout of the school. 404 settlement.payout_not_found")
	public PayoutView payout(@PathVariable UUID schoolId, @PathVariable UUID payoutId) {
		return this.reads.schoolPayout(CurrentUser.require(), schoolId, payoutId);
	}

	@GetMapping(BASE + "/{payoutId}/lines")
	@Operation(operationId = "listSchoolPayoutLines", summary = """
			The statement of one payout: the ledger entries it covers (payment id, receipt number, dates, amount), oldest first, keyset paging""")
	public CursorPage<LineView> lines(@PathVariable UUID schoolId, @PathVariable UUID payoutId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.reads.schoolPayoutLines(CurrentUser.require(), schoolId, payoutId, cursor, limit);
	}

	@GetMapping(BASE + "/{payoutId}/statement.csv")
	@RequiresStepUp
	@Operation(operationId = "exportSchoolPayoutStatement", summary = """
			The statement of one payout as a CSV download: UTF-8 with a byte order mark, CRLF, headers in the caller's language, formulas \\
			neutralized. Audited (settlements.statement.export), rate limited (20 an hour, 429 settlement.rate_limited)""",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> statement(@PathVariable UUID schoolId, @PathVariable UUID payoutId) {
		return csv(this.reads.statementCsv(CurrentUser.require(), schoolId, payoutId));
	}

	static ResponseEntity<byte[]> csv(SettlementReads.ExportFile file) {
		return ResponseEntity.ok()
			.contentType(CSV)
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename()).build().toString())
			.cacheControl(CacheControl.noStore())
			.header("X-Content-Type-Options", "nosniff")
			.body(file.content());
	}

}
