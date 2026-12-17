package com.nemaz.school.tutors.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutors.application.TutorServiceModels.PriceBelowFloorProblem;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceCreateRequest;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceUpdateRequest;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceView;
import com.nemaz.school.tutors.application.TutorServiceModels.ServicesView;
import com.nemaz.school.tutors.application.TutorServiceModels.TimeOffList;
import com.nemaz.school.tutors.application.TutorServiceModels.TimeOffRequest;
import com.nemaz.school.tutors.application.TutorServiceModels.TimeOffView;
import com.nemaz.school.tutors.application.TutorServices;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A tutor's own services and days off (M44). Everything is the caller's own ({@code /tutors/me}); an account without a profile, a
 * student's included, gets 404 {@code tutor.profile_not_found}, and a country where the directory is off 403
 * {@code tutor.directory_disabled}. Setting services up does not need the marketplace to be open (booking is what the setting
 * {@code tutoring.enabled} switches).
 */
@RestController
@RequestMapping("/api/v1/tutors/me")
@Tag(name = "tutors")
public class TutorServiceController {

	private final TutorServices services;

	TutorServiceController(TutorServices services) {
		this.services = services;
	}

	@GetMapping("/services")
	@Operation(operationId = "listMyTutorServices", summary = """
			The tutor's services with their prices, and what is needed to set them up: the lesson lengths the platform allows, the currency of \
			prices, the price floors of online lessons (empty when the platform takes no commission), whether home services are open and \
			whether the marketplace is open for booking""")
	public ServicesView list() {
		return this.services.list(CurrentUser.require());
	}

	@ApiResponse(responseCode = "422", description = "tutoring.price_below_floor (with floorMinor, durationMinutes and currencyCode) or tutoring.fx_rate_missing",
			content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = PriceBelowFloorProblem.class)))
	@PostMapping("/services")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createMyTutorService", summary = """
			Offer individual lessons online (a media format, VIDEO or AUDIO) or at home (places and an optional travel description): one service \
			per delivery mode, with the tutor's own subjects, age groups, notice, booking horizon, buffer and a price per lesson length. The \
			description and travel description are reviewed with the listing. 400 tutoring.service_invalid / tutoring.duration_invalid, 403 \
			tutoring.home_disabled, 409 tutoring.service_exists, 422 tutoring.price_below_floor (with floorMinor) / tutoring.fx_rate_missing""")
	public ServiceView create(@Valid @RequestBody ServiceCreateRequest request) {
		return this.services.create(CurrentUser.require(), request);
	}

	@ApiResponse(responseCode = "422", description = "tutoring.price_below_floor (with floorMinor, durationMinutes and currencyCode) or tutoring.fx_rate_missing",
			content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = PriceBelowFloorProblem.class)))
	@PatchMapping("/services/{serviceId}")
	@Operation(operationId = "updateMyTutorService", summary = """
			Change a service; absent fields stay (lists replace the whole list). A change of the words of an active service sends a listed \
			listing back to review. 404 tutor.service_not_found, 400 tutoring.service_invalid, 422 tutoring.price_below_floor""")
	public ServiceView update(@PathVariable UUID serviceId, @Valid @RequestBody ServiceUpdateRequest request) {
		return this.services.update(CurrentUser.require(), serviceId, request);
	}

	@PostMapping("/services/{serviceId}/pause")
	@Operation(operationId = "pauseMyTutorService", summary = "Pause a service: it is kept but no longer shown or bookable (idempotent). 404 tutor.service_not_found")
	public ServiceView pause(@PathVariable UUID serviceId) {
		return this.services.pause(CurrentUser.require(), serviceId);
	}

	@ApiResponse(responseCode = "422", description = "tutoring.price_below_floor (with floorMinor, durationMinutes and currencyCode) or tutoring.fx_rate_missing",
			content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = PriceBelowFloorProblem.class)))
	@PostMapping("/services/{serviceId}/resume")
	@Operation(operationId = "resumeMyTutorService", summary = """
			Resume a paused service (idempotent). It needs its subjects, places (home) and prices, and an online price still at or above the \
			price floor. 404 tutor.service_not_found, 400 tutoring.service_invalid, 403 tutoring.home_disabled, 422 tutoring.price_below_floor""")
	public ServiceView resume(@PathVariable UUID serviceId) {
		return this.services.resume(CurrentUser.require(), serviceId);
	}

	@DeleteMapping("/services/{serviceId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteMyTutorService", summary = "Delete a service and its prices. 404 tutor.service_not_found")
	public void delete(@PathVariable UUID serviceId) {
		this.services.delete(CurrentUser.require(), serviceId);
	}

	@GetMapping("/availability/exceptions")
	@Operation(operationId = "listMyTutorTimeOff", summary = "The tutor's days and hours off from today on (at most 100)")
	public TimeOffList timeOff() {
		return this.services.timeOff(CurrentUser.require());
	}

	@PostMapping("/availability/exceptions")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "addMyTutorTimeOff", summary = """
			Add a day or a range of days off, or for one day a time window, in a time zone (the tutor's by default). No reason is stored. \
			400 tutoring.time_off_invalid""")
	public TimeOffView addTimeOff(@Valid @RequestBody TimeOffRequest request) {
		return this.services.addTimeOff(CurrentUser.require(), request);
	}

	@DeleteMapping("/availability/exceptions/{exceptionId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteMyTutorTimeOff", summary = "Remove a day off. 404 tutor.time_off_not_found")
	public void deleteTimeOff(@PathVariable UUID exceptionId) {
		this.services.deleteTimeOff(CurrentUser.require(), exceptionId);
	}

}
