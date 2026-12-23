package com.nemaz.school.governance.api;

import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.governance.application.DataSubjectRequestService;
import com.nemaz.school.governance.application.GovernanceLegalHolds;
import com.nemaz.school.governance.application.GovernanceLegalHolds.Hold;
import com.nemaz.school.governance.application.GovernanceLegalHolds.PlaceRequest;
import com.nemaz.school.governance.application.RequestModels.DecisionRequest;
import com.nemaz.school.governance.application.RequestModels.PlatformRequest;
import com.nemaz.school.governance.application.RequestModels.Status;
import com.nemaz.school.governance.application.RetentionPolicyService;
import com.nemaz.school.governance.application.RetentionPolicyService.Policy;
import com.nemaz.school.governance.application.RetentionPolicyService.PolicyList;
import com.nemaz.school.governance.application.RetentionPolicyService.PolicyRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The platform's data governance (M21a): retention policies at every scope, legal holds on any person or school, and the
 * data-subject requests of every school. {@code platform.data_governance.manage} (platform administrators); the answers carry
 * ids and codes, and the hold note only on the hold itself.
 */
@RestController
@RequestMapping("/api/v1/platform/data-governance")
@Tag(name = "data-governance")
@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_DATA_GOVERNANCE_MANAGE + "')")
public class PlatformGovernanceController {

	private final RetentionPolicyService policies;

	private final GovernanceLegalHolds holds;

	private final DataSubjectRequestService requests;

	PlatformGovernanceController(RetentionPolicyService policies, GovernanceLegalHolds holds, DataSubjectRequestService requests) {
		this.policies = policies;
		this.holds = holds;
		this.requests = requests;
	}

	@GetMapping("/retention-policies")
	@Operation(operationId = "listRetentionPolicies", summary = """
			Every retention policy (platform, country and school rows), the data categories the modules register and whether purges \
			run at platform level. Periods are placeholders until legallyReviewed (U-10). platform.data_governance.manage""")
	public PolicyList listPolicies() {
		return this.policies.list();
	}

	@PutMapping("/retention-policies")
	@Operation(operationId = "setRetentionPolicy", summary = """
			Creates or replaces the policy of one category at one scope (PLATFORM; COUNTRY with countryCode; SCHOOL with schoolId). \
			The action must be the one the category's purge performs. 400 governance.policy_invalid or \
			governance.retention_days_invalid (1 to 36500), 422 governance.unknown_category, governance.action_not_supported or \
			governance.unknown_country, 404 school.not_found. Audited (codes and the period only). platform.data_governance.manage""")
	public Policy setPolicy(@RequestBody PolicyRequest request) {
		return this.policies.set(CurrentUser.require(), request);
	}

	@DeleteMapping("/retention-policies/{policyId}")
	@Operation(operationId = "deleteRetentionPolicy", summary = """
			Removes a country or school policy (the platform policy then applies). A platform policy cannot be removed (409 \
			governance.platform_policy_required); 404 governance.policy_not_found. platform.data_governance.manage""")
	public ResponseEntity<Void> deletePolicy(@PathVariable UUID policyId) {
		this.policies.delete(CurrentUser.require(), policyId);
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/legal-holds")
	@Operation(operationId = "listPlatformLegalHolds", summary = """
			Every legal hold (platform and school holds), newest first; active=true for the holds in force. \
			platform.data_governance.manage""")
	public ResponseEntity<CursorPage<Hold>> listHolds(@RequestParam(defaultValue = "false") boolean active,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return noStore(this.holds.list(null, active, cursor, limit));
	}

	@PostMapping("/legal-holds")
	@Idempotent
	@Operation(operationId = "placePlatformLegalHold", summary = """
			Places a legal hold on a person (USER) or a school (SCHOOL): every retention purge and every erasure of their data stops \
			until it is lifted, and their data-subject requests wait for the platform. reasonCode is required, note optional (plain \
			text, at most 500 characters, kept only on the hold: never audited). 404 governance.subject_not_found or \
			school.not_found, 400 governance.hold_invalid or governance.note_too_long. platform.data_governance.manage""")
	public ResponseEntity<Hold> placeHold(@RequestBody PlaceRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED)
			.cacheControl(CacheControl.noStore())
			.body(this.holds.place(CurrentUser.require(), null, request));
	}

	@PostMapping("/legal-holds/{holdId}/release")
	@Operation(operationId = "releasePlatformLegalHold", summary = """
			Lifts any legal hold (a school's too). 404 governance.hold_not_found, 409 governance.hold_already_released. Held \
			data-subject requests are not resumed by this: resume them one by one. platform.data_governance.manage""")
	public ResponseEntity<Hold> releaseHold(@PathVariable UUID holdId) {
		return noStore(this.holds.release(CurrentUser.require(), null, holdId));
	}

	@GetMapping("/requests")
	@Operation(operationId = "listPlatformDataRequests", summary = """
			Every data-subject request with its stored status (HELD included), approvals and per-module outcomes, newest first; \
			optional status filter. platform.data_governance.manage""")
	public ResponseEntity<CursorPage<PlatformRequest>> listRequests(@RequestParam(required = false) Status status,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return noStore(this.requests.listAll(status, cursor, limit));
	}

	@GetMapping("/requests/{requestId}")
	@Operation(operationId = "getPlatformDataRequest", summary = """
			One data-subject request with its approvals and per-module outcomes (codes only). 404 governance.request_not_found. \
			platform.data_governance.manage""")
	public ResponseEntity<PlatformRequest> getRequest(@PathVariable UUID requestId) {
		return noStore(this.requests.platformView(requestId));
	}

	@PostMapping("/requests/{requestId}/decision")
	@RequiresStepUp
	@Operation(operationId = "decidePlatformDataRequest", summary = """
			APPROVE or REFUSE (with reasonCode) the platform's own approval of an erasure that no school holds a record of; REFUSE \
			(with reasonCode) any open request; RESUME a HELD request once no hold applies (409 governance.still_held, \
			governance.request_not_held). 409 governance.request_already_decided, 400 governance.reason_required, \
			404 governance.request_not_found. Audited. platform.data_governance.manage""")
	public ResponseEntity<PlatformRequest> decide(@PathVariable UUID requestId, @RequestBody DecisionRequest decision) {
		return noStore(this.requests.decideForPlatform(CurrentUser.require(), requestId, decision));
	}

	private static <T> ResponseEntity<T> noStore(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

}
