package com.nemaz.school.governance.api;

import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.governance.application.DataSubjectRequestService;
import com.nemaz.school.governance.application.GovernanceLegalHolds;
import com.nemaz.school.governance.application.GovernanceLegalHolds.Hold;
import com.nemaz.school.governance.application.GovernanceLegalHolds.PlaceRequest;
import com.nemaz.school.governance.application.RequestModels.DecisionRequest;
import com.nemaz.school.governance.application.RequestModels.SchoolRequest;
import com.nemaz.school.governance.application.RetentionPolicyService;
import com.nemaz.school.governance.application.RetentionPolicyService.SchoolPolicies;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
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
 * A school's data governance (M21a): its effective retention policies (read only), the legal holds it places on itself and on
 * people who hold a record in it, and the erasure requests that need its approval. {@code school.data_governance.manage}; 404 for
 * anybody who cannot see the school (another school's administrator included), 403 for members without the permission.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/data-governance")
@Tag(name = "data-governance")
public class SchoolGovernanceController {

	private final RetentionPolicyService policies;

	private final GovernanceLegalHolds holds;

	private final DataSubjectRequestService requests;

	private final SchoolGate gate;

	SchoolGovernanceController(RetentionPolicyService policies, GovernanceLegalHolds holds, DataSubjectRequestService requests,
			SchoolGate gate) {
		this.policies = policies;
		this.holds = holds;
		this.requests = requests;
		this.gate = gate;
	}

	private CurrentUser require(UUID schoolId) {
		CurrentUser user = CurrentUser.require();
		this.gate.require(user, schoolId, Permissions.SCHOOL_DATA_GOVERNANCE_MANAGE);
		return user;
	}

	@GetMapping("/retention-policies")
	@Operation(operationId = "getSchoolRetentionPolicies", summary = """
			The retention period that applies to each data category for this school (its own policy, else its country's, else the \
			platform's; none: never purged) and whether purges run. Read only: the platform sets policies. \
			school.data_governance.manage""")
	public SchoolPolicies policies(@PathVariable UUID schoolId) {
		require(schoolId);
		return this.policies.forSchool(schoolId);
	}

	@GetMapping("/legal-holds")
	@Operation(operationId = "listSchoolLegalHolds", summary = """
			The legal holds this school placed, newest first; active=true for those in force. school.data_governance.manage""")
	public ResponseEntity<CursorPage<Hold>> listHolds(@PathVariable UUID schoolId, @RequestParam(defaultValue = "false") boolean active,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		require(schoolId);
		return noStore(this.holds.list(schoolId, active, cursor, limit));
	}

	@PostMapping("/legal-holds")
	@Idempotent
	@Operation(operationId = "placeSchoolLegalHold", summary = """
			Places a legal hold on this school (SCHOOL with targetId = the school) or on a person who holds a record in it (USER: \
			current or former staff or student, or a guardian it verified; anybody else is 404 governance.subject_not_found). \
			403 governance.hold_other_school for another school. note: plain text, at most 500 characters, never audited. \
			school.data_governance.manage""")
	public ResponseEntity<Hold> placeHold(@PathVariable UUID schoolId, @RequestBody PlaceRequest request) {
		CurrentUser user = require(schoolId);
		return ResponseEntity.status(HttpStatus.CREATED)
			.cacheControl(CacheControl.noStore())
			.body(this.holds.place(user, schoolId, request));
	}

	@PostMapping("/legal-holds/{holdId}/release")
	@Operation(operationId = "releaseSchoolLegalHold", summary = """
			Lifts a hold this school placed (a platform hold cannot be lifted here: 404 governance.hold_not_found). 409 \
			governance.hold_already_released. school.data_governance.manage""")
	public ResponseEntity<Hold> releaseHold(@PathVariable UUID schoolId, @PathVariable UUID holdId) {
		CurrentUser user = require(schoolId);
		return noStore(this.holds.release(user, schoolId, holdId));
	}

	@GetMapping("/requests")
	@Operation(operationId = "listSchoolDataRequests", summary = """
			The erasure requests that need this school's approval (pending=true: those still waiting for it), newest first: ids, \
			type, who filed (SELF or GUARDIAN), the public status and this school's decision. A hold is never named (IN_REVIEW). \
			school.data_governance.manage""")
	public ResponseEntity<CursorPage<SchoolRequest>> listRequests(@PathVariable UUID schoolId,
			@RequestParam(defaultValue = "false") boolean pending, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		require(schoolId);
		return noStore(this.requests.listForSchool(schoolId, pending, cursor, limit));
	}

	@PostMapping("/requests/{requestId}/decision")
	@RequiresStepUp
	@Operation(operationId = "decideSchoolDataRequest", summary = """
			APPROVE or REFUSE (with reasonCode) the erasure for this school's records. One refusal refuses the request; when every \
			school approved, the erasure runs. 404 governance.request_not_found (not this school's to decide), 409 \
			governance.request_already_decided, 400 governance.reason_required or governance.decision_invalid. Audited. \
			school.data_governance.manage""")
	public ResponseEntity<SchoolRequest> decide(@PathVariable UUID schoolId, @PathVariable UUID requestId,
			@RequestBody DecisionRequest decision) {
		CurrentUser user = require(schoolId);
		return noStore(this.requests.decideForSchool(user, schoolId, requestId, decision));
	}

	private static <T> ResponseEntity<T> noStore(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

}
