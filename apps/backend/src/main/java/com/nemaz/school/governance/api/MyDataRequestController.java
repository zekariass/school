package com.nemaz.school.governance.api;

import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.governance.application.DataSubjectRequestService;
import com.nemaz.school.governance.application.RequestModels.Archive;
import com.nemaz.school.governance.application.RequestModels.CreateRequest;
import com.nemaz.school.governance.application.RequestModels.MyRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A person's data-subject requests (M21a): export or erasure of their own data, or a guardian's for their child. Any signed-in
 * user may call these; what they may do is decided per request (the rules are in the governance module README). Switched off
 * until the legal review: while {@code governance.requests.enabled} is off, filing and downloading answer 409
 * {@code governance.requests_disabled}.
 */
@RestController
@RequestMapping("/api/v1/me/data-requests")
@Tag(name = "data-governance")
public class MyDataRequestController {

	private final DataSubjectRequestService requests;

	MyDataRequestController(DataSubjectRequestService requests) {
		this.requests = requests;
	}

	@PostMapping
	@Idempotent
	@Operation(operationId = "createDataRequest", summary = """
			Files an EXPORT or ERASURE request for oneself (subjectUserId absent or one's own id) or for one's child (an ACTIVE \
			guardian link that is not custody-restricted and allows consent decisions; anybody else is 404 \
			governance.subject_not_found). Needs a sign-in of the last governance.requests.reauth_minutes (403 \
			governance.reauthentication_required); a school-managed child account cannot file (403 governance.managed_account); one \
			open request per person and type (409 governance.request_already_open); 409 governance.requests_disabled while off. An \
			export is READY at once; an erasure waits IN_REVIEW for the approval of every school that holds a record of the person""")
	public ResponseEntity<MyRequest> create(@RequestBody CreateRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED)
			.cacheControl(CacheControl.noStore())
			.body(this.requests.create(CurrentUser.require(), request));
	}

	@GetMapping
	@Operation(operationId = "listMyDataRequests", summary = "The requests the caller filed, newest first (public status only).")
	public ResponseEntity<CursorPage<MyRequest>> list(@RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return noStore(this.requests.listMine(CurrentUser.require(), cursor, limit));
	}

	@GetMapping("/{requestId}")
	@Operation(operationId = "getMyDataRequest", summary = "One request the caller filed; 404 governance.request_not_found otherwise.")
	public ResponseEntity<MyRequest> get(@PathVariable UUID requestId) {
		return noStore(this.requests.mine(CurrentUser.require(), requestId));
	}

	@PostMapping("/{requestId}/cancel")
	@Operation(operationId = "cancelMyDataRequest", summary = """
			Cancels a request the caller filed while it is IN_REVIEW or READY (409 governance.request_not_cancellable once an \
			erasure runs or the request ended).""")
	public ResponseEntity<MyRequest> cancel(@PathVariable UUID requestId) {
		return noStore(this.requests.cancel(CurrentUser.require(), requestId));
	}

	@GetMapping("/{requestId}/export")
	@RequiresStepUp
	@Operation(operationId = "downloadMyDataExport", summary = """
			The machine-readable archive (JSON) of a READY export: the person's own data from every module that can export, and \
			the modules that cannot yet. Assembled now, never stored; the right to act for the person is checked again. 409 \
			governance.export_not_ready, governance.export_expired, governance.export_download_limit, \
			governance.request_in_review; 404 governance.request_not_found. Every download is audited.""")
	public ResponseEntity<Archive> export(@PathVariable UUID requestId) {
		Archive archive = this.requests.export(CurrentUser.require(), requestId);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"data-export-" + requestId + ".json\"")
			.body(archive);
	}

	private static <T> ResponseEntity<T> noStore(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

}
