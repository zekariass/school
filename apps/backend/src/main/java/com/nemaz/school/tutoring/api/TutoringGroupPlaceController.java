package com.nemaz.school.tutoring.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutoring.application.GroupClassService;
import com.nemaz.school.tutoring.application.GroupModels.FamilyPlaceView;
import com.nemaz.school.tutoring.application.GroupModels.PlaceCreateRequest;
import com.nemaz.school.tutoring.application.GroupModels.PlaceReasonRequest;
import com.nemaz.school.tutoring.application.GroupModels.PlaceRequestedView;
import com.nemaz.school.tutoring.application.GroupModels.PlaceRosterEntry;
import com.nemaz.school.tutoring.application.GroupModels.TutorSectionView;
import com.nemaz.school.tutoring.application.GroupModels.VenueRequest;
import com.nemaz.school.tutoring.application.GroupModels.VenueView;
import com.nemaz.school.tutoring.application.GroupPlaces;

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
 * Places in HOME group classes (M47d): a family's requests ({@code /tutoring/group-places}), the tutor's answers and the sealed venue
 * ({@code /tutoring/teaching/...}). No money anywhere. A student's or managed account is 404 {@code tutoring.not_found}; anything the
 * caller is not part of is 404. The venue reads are {@code Cache-Control: no-store}, audited and limited.
 */
@RestController
@RequestMapping("/api/v1/tutoring")
@Tag(name = "tutoring")
public class TutoringGroupPlaceController {

	private final GroupPlaces places;

	private final GroupClassService classes;

	TutoringGroupPlaceController(GroupPlaces places, GroupClassService classes) {
		this.places = places;
		this.classes = classes;
	}

	// --- families -----------------------------------------------------------------------------------

	@PostMapping("/group-places")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutoringGroupPlace", summary = """
			Ask for a place in a HOME weekly time for one of the caller's learners (nothing is paid or held; the tutor accepts or declines). 403 \
			tutoring.disabled, tutoring.group_classes_disabled, tutoring.home_disabled, tutoring.not_available; 404 tutoring.learner_not_found, \
			tutoring.group_section_not_found; 422 tutoring.learner_not_eligible; 409 tutoring.enrolment_closed, tutoring.section_full, \
			tutoring.learner_busy, tutoring.already_enrolled. Idempotent by Idempotency-Key""")
	public PlaceRequestedView request(@Valid @RequestBody PlaceCreateRequest request) {
		return this.places.request(CurrentUser.require(), request);
	}

	@GetMapping("/group-places")
	@Operation(operationId = "listTutoringGroupPlaces", summary = "The caller's requests and places in HOME classes: scope UPCOMING (requested or accepted) or PAST; newest first, keyset paging")
	public CursorPage<FamilyPlaceView> list(@RequestParam(defaultValue = "UPCOMING") TutoringBookingController.Scope scope,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.places.list(CurrentUser.require(), scope == TutoringBookingController.Scope.UPCOMING, cursor, limit);
	}

	@GetMapping("/group-places/{placeId}")
	@Operation(operationId = "getTutoringGroupPlace", summary = "One of the caller's places (never the venue: read it with GET .../venue). 404 tutoring.group_place_not_found for anybody else's")
	public FamilyPlaceView get(@PathVariable UUID placeId) {
		return this.places.get(CurrentUser.require(), placeId);
	}

	@PostMapping("/group-places/{placeId}/cancel")
	@Operation(operationId = "cancelTutoringGroupPlace", summary = """
			The requesting adult withdraws a request or ends an accepted place with a family's reason code (CHANGED_MIND, SCHEDULE_CONFLICT, \
			FOUND_ANOTHER, OTHER); nothing was paid, so nothing is refunded. 400 tutoring.group_place_reason_invalid; 409 tutoring.invalid_state""")
	public FamilyPlaceView cancel(@PathVariable UUID placeId, @Valid @RequestBody PlaceReasonRequest request) {
		return this.places.cancel(CurrentUser.require(), placeId, request.reasonCode());
	}

	@GetMapping("/group-places/{placeId}/venue")
	@Operation(operationId = "getTutoringGroupPlaceVenue", summary = """
			The venue (where the tutor teaches) to the adult of an ACCEPTED place, on demand, while the weekly time lives: Cache-Control no-store, \
			audited (ids and role only), limited (fails closed with 503 rate_limit.unavailable). 404 tutoring.group_venue_not_found for anybody \
			else, a request that is not accepted, a time that ended and a learner the adult may no longer act for. Never cache or store the answer""")
	public ResponseEntity<VenueView> venueForFamily(@PathVariable UUID placeId) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(this.places.venueForFamily(CurrentUser.require(), placeId));
	}

	// --- the tutor ---------------------------------------------------------------------------------------

	@PostMapping("/teaching/group-places/{placeId}/accept")
	@Operation(operationId = "acceptTutoringGroupPlace", summary = """
			The tutor accepts a request: it becomes a seat (counted under the weekly time's lock) and the family may read the venue. 409 \
			tutoring.section_full, tutoring.enrolment_closed, tutoring.learner_busy, tutoring.group_place_expired, tutoring.invalid_state, \
			tutoring.learner_unavailable; 404 tutoring.group_place_not_found""")
	public PlaceRosterEntry accept(@PathVariable UUID placeId) {
		return this.places.accept(CurrentUser.require(), placeId);
	}

	@PostMapping("/teaching/group-places/{placeId}/decline")
	@Operation(operationId = "declineTutoringGroupPlace", summary = "The tutor declines a request with a tutor's reason code (NOT_AVAILABLE, NOT_A_FIT, CLASS_FULL, OTHER). 409 tutoring.invalid_state once answered")
	public PlaceRosterEntry decline(@PathVariable UUID placeId, @Valid @RequestBody PlaceReasonRequest request) {
		return this.places.decline(CurrentUser.require(), placeId, request.reasonCode());
	}

	@PostMapping("/teaching/group-places/{placeId}/remove")
	@Operation(operationId = "removeTutoringGroupPlace", summary = "The tutor ends an accepted place with a tutor's reason code; the family is told. 409 tutoring.invalid_state")
	public PlaceRosterEntry remove(@PathVariable UUID placeId, @Valid @RequestBody PlaceReasonRequest request) {
		return this.places.remove(CurrentUser.require(), placeId, request.reasonCode());
	}

	@PutMapping("/teaching/group-sections/{sectionId}/venue")
	@Operation(operationId = "putTutoringGroupSectionVenue", summary = """
			Give or correct the venue of one of the caller's HOME weekly times (5 to 300 characters of plain text): sealed before it is stored, never \
			returned here (the answer is the weekly time). A published time must have one. Families with an accepted place are told once when it \
			changes. 400 tutoring.group_venue_invalid; 409 tutoring.invalid_state; 503 tutoring.encryption_unavailable (nothing is stored)""")
	public TutorSectionView putVenue(@PathVariable UUID sectionId, @Valid @RequestBody VenueRequest request) {
		CurrentUser user = CurrentUser.require();
		this.places.putVenue(user, sectionId, request);
		return this.classes.getSection(user, sectionId);
	}

	@GetMapping("/teaching/group-sections/{sectionId}/venue")
	@Operation(operationId = "getMyTutoringGroupSectionVenue", summary = """
			The venue of the caller's own HOME weekly time, on demand: Cache-Control no-store, audited (ids and role only), limited (fails closed). \
			404 tutoring.group_venue_not_found when none was given, the time ended or the tutor may no longer teach it""")
	public ResponseEntity<VenueView> venueForTutor(@PathVariable UUID sectionId) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(this.places.venueForTutor(CurrentUser.require(), sectionId));
	}

}
