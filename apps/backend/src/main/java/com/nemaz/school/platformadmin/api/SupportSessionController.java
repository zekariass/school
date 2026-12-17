package com.nemaz.school.platformadmin.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.platformadmin.application.SupportModels.OpenRequest;
import com.nemaz.school.platformadmin.application.SupportModels.OversightRow;
import com.nemaz.school.platformadmin.application.SupportModels.SessionView;
import com.nemaz.school.platformadmin.application.SupportModels.SupportAccountView;
import com.nemaz.school.platformadmin.application.SupportSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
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
 * The support view (M13d, docs/Safeguarding_Rules.md S7.4): a time-boxed, audited, read-only window on one account. Permissions
 * are checked at PLATFORM scope; the service decides the rest and answers 404 for every session that is not the caller's own
 * open one.
 */
@RestController
@RequestMapping("/api/v1/platform/support/sessions")
@Tag(name = "platform-support")
public class SupportSessionController {

	private static final String CAN_VIEW = "@authz.platform('" + Permissions.PLATFORM_SUPPORT_VIEW + "')";

	private final SupportSessionService sessions;

	SupportSessionController(SupportSessionService sessions) {
		this.sessions = sessions;
	}

	@PostMapping
	@RequiresStepUp
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@PreAuthorize(CAN_VIEW)
	@Operation(operationId = "openSupportSession", summary = """
			Open a support window on one account (platform.support.view) with a reason code and a reason of 10 to 500 characters. \
			It lasts a fixed time (30 minutes by default) and is never extended: a new window needs a new reason. Not on oneself \
			or on platform staff (403 support.target_not_allowed). Rate limited per agent; audited (support.session.opened, \
			without the reason text, which platform administrators see in the oversight list)""")
	public SessionView open(@Valid @RequestBody OpenRequest request) {
		return this.sessions.open(CurrentUser.require(), request);
	}

	@GetMapping("/mine")
	@PreAuthorize(CAN_VIEW)
	@Operation(operationId = "listMySupportSessions", summary = "The caller's own support windows that are open now")
	public List<SessionView> mine() {
		return this.sessions.mine(CurrentUser.require());
	}

	@GetMapping("/{sessionId}/account")
	@PreAuthorize(CAN_VIEW)
	@Operation(operationId = "getSupportAccountView", summary = """
			The read-only support view of the window's account: status, memberships, devices, recent audit actions and \
			notification delivery statuses (an allowlist: never content, children's names other than the account's own, or \
			secrets). Only the caller's own window while open and not expired; otherwise 404 support.session_not_found. Every \
			read is audited (support.account.read)""")
	public SupportAccountView account(@PathVariable UUID sessionId) {
		return this.sessions.read(CurrentUser.require(), sessionId);
	}

	@PostMapping("/{sessionId}/close")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize(CAN_VIEW)
	@Operation(operationId = "closeSupportSession", summary = "Close the caller's own open support window (audited); 404 otherwise")
	public void close(@PathVariable UUID sessionId) {
		this.sessions.close(CurrentUser.require(), sessionId);
	}

	@GetMapping
	@PreAuthorize("@authz.platform('" + Permissions.AUDIT_READ + "')")
	@Operation(operationId = "listSupportSessions", summary = """
			Every support window, newest first, for platform administrators (audit.read): agent, account, reason code and reason \
			text, opened, expires, closed, state and read count. Filters: agentId, targetUserId, from, to (opened at)""")
	public CursorPage<OversightRow> oversight(@RequestParam(required = false) UUID agentId,
			@RequestParam(required = false) UUID targetUserId, @RequestParam(required = false) Instant from,
			@RequestParam(required = false) Instant to, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.sessions.oversight(agentId, targetUserId, from, to, cursor, limit);
	}

}
