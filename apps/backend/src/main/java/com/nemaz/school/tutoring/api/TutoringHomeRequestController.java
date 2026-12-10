package com.nemaz.school.tutoring.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutoring.application.HomeRequestModels.AddressRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.AddressView;
import com.nemaz.school.tutoring.application.HomeRequestModels.AnswerRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.FamilyHomeRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.HomeRequestCreate;
import com.nemaz.school.tutoring.application.HomeRequestModels.HomeRequestCreated;
import com.nemaz.school.tutoring.application.HomeRequestModels.HomeStatus;
import com.nemaz.school.tutoring.application.HomeRequestModels.ReasonRequest;
import com.nemaz.school.tutoring.application.HomeRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Home tutorials from the family's side (M48). A verified adult asks a tutor to come to their learner's home; everything is the caller's
 * own (another adult's request is 404 {@code tutoring.home_request_not_found}); a student's or managed account meets 404
 * {@code tutoring.not_found}, an adult who is not verified 403 {@code tutoring.not_available}, a country where the marketplace or home
 * tutorials are off 403 {@code tutoring.disabled} / {@code tutoring.home_disabled}. No money, no commission.
 */
@RestController
@RequestMapping("/api/v1/tutoring/home-requests")
@Tag(name = "tutoring")
public class TutoringHomeRequestController {

	private final HomeRequestService requests;

	TutoringHomeRequestController(HomeRequestService requests) {
		this.requests = requests;
	}

	@PostMapping
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutoringHomeRequest", summary = """
			Ask a tutor to come to the learner's home: tutorId, serviceId (the tutor's ACTIVE HOME service), learnerId, areaId (inside one of the \\
			service's places) and one to five preferred times, plus optional requirements (plain text, at most 1000 characters; never an address). \\
			404 tutoring.home_tutor_not_found (an unknown, unlisted or not contactable tutor, a service that is not an active home service, and a \\
			child the tutor may not teach: the same answer, it never says why), 404 tutoring.learner_not_found, 422 tutoring.home_area_not_served / \\
			tutoring.home_age_not_offered, 400 tutoring.home_times_invalid / tutoring.duration_invalid / tutoring.home_request_invalid, 409 \\
			tutoring.home_request_exists (one live request per tutor), 429 (new requests per day). Idempotent by Idempotency-Key; the answer is ids and \\
			state only""")
	public HomeRequestCreated create(@Valid @RequestBody HomeRequestCreate request) {
		return this.requests.create(CurrentUser.require(), request);
	}

	@GetMapping
	@Operation(operationId = "listTutoringHomeRequests", summary = "The caller's home requests, newest first (keyset paging; optional status). An address is never in a list")
	public CursorPage<FamilyHomeRequest> list(@RequestParam(required = false) HomeStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.requests.listForFamily(CurrentUser.require(), status, cursor, limit);
	}

	@GetMapping("/{id}")
	@Operation(operationId = "getTutoringHomeRequest", summary = "One of the caller's home requests (addressGiven says only that an address was given). 404 tutoring.home_request_not_found for anybody else's")
	public FamilyHomeRequest get(@PathVariable UUID id) {
		return this.requests.getForFamily(CurrentUser.require(), id);
	}

	@PostMapping("/{id}/accept-proposal")
	@Operation(operationId = "acceptTutoringHomeProposal", summary = """
			Accept the other times the tutor proposed (all of them, or the subset named in agreedTimes): the request becomes ACCEPTED and the family \\
			can then give the address. 409 tutoring.home_request_state / tutoring.home_request_expired / tutoring.home_times_busy / tutoring.home_times_passed, \\
			400 tutoring.home_times_not_offered""")
	public FamilyHomeRequest acceptProposal(@PathVariable UUID id, @RequestBody(required = false) AnswerRequest request) {
		return this.requests.acceptProposal(CurrentUser.require(), id, request);
	}

	@PostMapping("/{id}/decline")
	@Operation(operationId = "declineTutoringHomeProposal", summary = "Decline the tutor's proposal: the request ends DECLINED. 409 tutoring.home_request_state unless the request is PROPOSED")
	public FamilyHomeRequest decline(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest request) {
		return this.requests.declineProposal(CurrentUser.require(), id, request);
	}

	@PostMapping("/{id}/cancel")
	@Operation(operationId = "cancelTutoringHomeRequest", summary = "Cancel a request that is REQUESTED, PROPOSED or ACCEPTED (the address is erased at once). 409 tutoring.home_request_state otherwise")
	public FamilyHomeRequest cancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest request) {
		return this.requests.cancelByFamily(CurrentUser.require(), id, request);
	}

	@PutMapping("/{id}/address")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "putTutoringHomeAddress", summary = """
			Give (or correct) the address of an ACCEPTED request: plain text of 5 to 300 characters, sealed before it is stored. Only after the tutor \\
			accepted (409 tutoring.home_request_state), 400 tutoring.home_address_invalid, 503 tutoring.encryption_unavailable (nothing is stored \\
			in the clear). Not idempotent-keyed: it is not kept by the idempotency store. The tutor gets a generic notice""")
	public void putAddress(@PathVariable UUID id, @Valid @RequestBody AddressRequest request) {
		this.requests.putAddress(CurrentUser.require(), id, request);
	}

	@GetMapping("/{id}/address")
	@Operation(operationId = "getTutoringHomeAddress", summary = """
			Read the address the caller gave (Cache-Control: no-store; audited, rate limited). 404 tutoring.home_address_not_found when none was given, \\
			when the request is not ACCEPTED any more and when the retention window has passed""")
	public ResponseEntity<AddressView> address(@PathVariable UUID id) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Pragma", "no-cache").body(this.requests.addressForFamily(CurrentUser.require(), id));
	}

}
