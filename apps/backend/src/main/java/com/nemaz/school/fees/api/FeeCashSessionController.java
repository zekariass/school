package com.nemaz.school.fees.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionCloseForCashierRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionCloseRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionOpenRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionRejectRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionSignOffRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionStatus;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionView;
import com.nemaz.school.fees.application.CashSessionService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cashier sessions (M31b): opened and closed by the cashier ({@code school.fees.record}), closed for an absent cashier by a
 * holder of {@code school.fees.verify}, signed off or sent back by a holder who is neither the cashier nor the counter (the school's single-person mode is the only exception, flagged), read with
 * {@code school.fees.read}. A school the caller cannot see is 404, a member without the permission 403, a school without the
 * feature 403 {@code fee.feature_disabled}.
 */
@RestController
@Tag(name = "fees")
public class FeeCashSessionController {

	private static final String BASE = "/api/v1/schools/{schoolId}/fees/cash-sessions";

	private final CashSessionService sessions;

	FeeCashSessionController(CashSessionService sessions) {
		this.sessions = sessions;
	}

	@GetMapping(BASE)
	@Operation(operationId = "listFeeCashSessions", summary = "The school's cash sessions, newest first, by status or only the caller's own (school.fees.read): the sign-off queue is status=CLOSED")
	public CursorPage<CashSessionView> list(@PathVariable UUID schoolId, @RequestParam(required = false) CashSessionStatus status,
			@RequestParam(required = false) Boolean mine, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.sessions.list(CurrentUser.require(), schoolId, status, Boolean.TRUE.equals(mine), cursor, limit);
	}

	@PostMapping(BASE)
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "openFeeCashSession", summary = "Opens the caller's cash session with its opening float (school.fees.record). Cash the caller records while it is open belongs to it. 400 fee.cash_amount_invalid, fee.campus_invalid; 409 fee.cash_session_open (one per cashier); 429 fee.rate_limited")
	public CashSessionView open(@PathVariable UUID schoolId, @Valid @RequestBody CashSessionOpenRequest request) {
		return this.sessions.open(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/{sessionId}")
	@Operation(operationId = "getFeeCashSession", summary = "One cash session with its counts (school.fees.read); its payments are the manual payments with cashSessionId. 404 fee.cash_session_not_found")
	public CashSessionView get(@PathVariable UUID schoolId, @PathVariable UUID sessionId) {
		return this.sessions.get(CurrentUser.require(), schoolId, sessionId);
	}

	@PostMapping(BASE + "/{sessionId}/close")
	@Idempotent
	@Operation(operationId = "closeFeeCashSession", summary = "The cashier's count of their open session, or a new count after a rejection (school.fees.record, only the cashier). The server computes what was expected and the difference. 400 fee.cash_amount_invalid; 403 fee.cash_session_not_yours; 409 fee.cash_session_state, fee.cash_difference_reason_required; 429 fee.rate_limited")
	public CashSessionView close(@PathVariable UUID schoolId, @PathVariable UUID sessionId,
			@Valid @RequestBody CashSessionCloseRequest request) {
		return this.sessions.close(CurrentUser.require(), schoolId, sessionId, request);
	}

	@PostMapping(BASE + "/{sessionId}/close-for-cashier")
	@Idempotent
	@Operation(operationId = "closeFeeCashSessionForCashier", summary = "Counts an open or sent-back session of an absent cashier, with a reason code (school.fees.verify, never the cashier). Somebody else then signs it off. 400 fee.cash_amount_invalid; 403 fee.cash_session_own; 409 fee.cash_session_state, fee.cash_difference_reason_required; 429 fee.rate_limited")
	public CashSessionView closeForCashier(@PathVariable UUID schoolId, @PathVariable UUID sessionId,
			@Valid @RequestBody CashSessionCloseForCashierRequest request) {
		return this.sessions.closeForCashier(CurrentUser.require(), schoolId, sessionId, request);
	}

	@PostMapping(BASE + "/{sessionId}/sign-off")
	@Operation(operationId = "signOffFeeCashSession", summary = "Signs off the waiting count (school.fees.verify, never the cashier or the person who counted, unless the school is in single-person mode, which is flagged). 403 fee.second_person_required; 409 fee.cash_session_state, fee.cash_session_pending_entries, fee.cash_session_changed; 429 fee.rate_limited")
	public CashSessionView signOff(@PathVariable UUID schoolId, @PathVariable UUID sessionId,
			@Valid @RequestBody CashSessionSignOffRequest request) {
		return this.sessions.signOff(CurrentUser.require(), schoolId, sessionId, request);
	}

	@PostMapping(BASE + "/{sessionId}/reject")
	@Operation(operationId = "rejectFeeCashSession", summary = "Sends the waiting count back with a reason code (school.fees.verify, never the cashier unless in single-person mode); the cashier counts again. No money moves. 403 fee.second_person_required; 409 fee.cash_session_state")
	public CashSessionView reject(@PathVariable UUID schoolId, @PathVariable UUID sessionId,
			@Valid @RequestBody CashSessionRejectRequest request) {
		return this.sessions.reject(CurrentUser.require(), schoolId, sessionId, request);
	}

}
