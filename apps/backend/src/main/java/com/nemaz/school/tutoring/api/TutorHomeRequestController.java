package com.nemaz.school.tutoring.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutoring.application.HomeRequestModels.AddressView;
import com.nemaz.school.tutoring.application.HomeRequestModels.AnswerRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.HomeStatus;
import com.nemaz.school.tutoring.application.HomeRequestModels.ProposeRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.ReasonRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.TutorHomeRequest;
import com.nemaz.school.tutoring.application.HomeRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Home tutorials from the tutor's side (M48): the requests addressed to the caller as a tutor. An account without a tutor profile (a
 * student's included) meets 404 {@code tutoring.not_found}; another tutor's request is 404 {@code tutoring.home_request_not_found}. The
 * tutor sees the learner's first name, age band and grade and the requirements text, never who the family is, and the address only after
 * accepting, while the arrangement is on.
 */
@RestController
@RequestMapping("/api/v1/tutors/me/home-requests")
@Tag(name = "tutoring")
public class TutorHomeRequestController {

	private final HomeRequestService requests;

	TutorHomeRequestController(HomeRequestService requests) {
		this.requests = requests;
	}

	@GetMapping
	@Operation(operationId = "listTutorHomeRequests", summary = "The home requests addressed to the caller, newest first (keyset paging; optional status). Never an address")
	public CursorPage<TutorHomeRequest> list(@RequestParam(required = false) HomeStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.requests.listForTutor(CurrentUser.require(), status, cursor, limit);
	}

	@GetMapping("/{id}")
	@Operation(operationId = "getTutorHomeRequest", summary = "One request addressed to the caller. 404 tutoring.home_request_not_found for anybody else's")
	public TutorHomeRequest get(@PathVariable UUID id) {
		return this.requests.getForTutor(CurrentUser.require(), id);
	}

	@PostMapping("/{id}/accept")
	@Operation(operationId = "acceptTutorHomeRequest", summary = """
			Accept a REQUESTED request (all the preferred times, or the subset named in agreedTimes). The lessons become commitments of the tutor. \\
			409 tutoring.home_request_state / tutoring.home_request_expired / tutoring.home_times_busy / tutoring.home_times_passed / \\
			tutoring.home_service_unavailable / tutoring.home_learner_unavailable / tutoring.home_minors_requirements, 400 tutoring.home_times_not_offered""")
	public TutorHomeRequest accept(@PathVariable UUID id, @RequestBody(required = false) AnswerRequest request) {
		return this.requests.accept(CurrentUser.require(), id, request);
	}

	@PostMapping("/{id}/decline")
	@Operation(operationId = "declineTutorHomeRequest", summary = "Decline a REQUESTED request with a reason code (400 tutoring.home_reason_required without one). 409 tutoring.home_request_state otherwise")
	public TutorHomeRequest decline(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest request) {
		return this.requests.decline(CurrentUser.require(), id, request);
	}

	@PostMapping("/{id}/propose")
	@Operation(operationId = "proposeTutorHomeTimes", summary = """
			Propose other times (one to five, within the service's notice and horizon) for a REQUESTED request: it becomes PROPOSED and waits for the \\
			family for the same time a request does. 409 tutoring.home_request_state / tutoring.home_service_unavailable, 400 tutoring.home_times_invalid""")
	public TutorHomeRequest propose(@PathVariable UUID id, @Valid @RequestBody ProposeRequest request) {
		return this.requests.propose(CurrentUser.require(), id, request);
	}

	@PostMapping("/{id}/complete")
	@Operation(operationId = "completeTutorHomeRequest", summary = "Mark an ACCEPTED arrangement completed once its lessons have taken place (the address is erased at once). 409 tutoring.home_not_finished before the last agreed lesson has taken place (cancel to end it earlier)")
	public TutorHomeRequest complete(@PathVariable UUID id) {
		return this.requests.complete(CurrentUser.require(), id);
	}

	@PostMapping("/{id}/cancel")
	@Operation(operationId = "cancelTutorHomeRequest", summary = "Cancel a PROPOSED or ACCEPTED request (the address is erased at once). 409 tutoring.home_request_state otherwise")
	public TutorHomeRequest cancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest request) {
		return this.requests.cancelByTutor(CurrentUser.require(), id, request);
	}

	@GetMapping("/{id}/address")
	@Operation(operationId = "getTutorHomeAddress", summary = """
			Read the address the family gave, only while the request is ACCEPTED and the tutor is in good standing, until the last agreed lesson plus \\
			the retention window (Cache-Control: no-store; audited, rate limited). 404 tutoring.home_address_not_found otherwise""")
	public ResponseEntity<AddressView> address(@PathVariable UUID id) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Pragma", "no-cache").body(this.requests.addressForTutor(CurrentUser.require(), id));
	}

}
