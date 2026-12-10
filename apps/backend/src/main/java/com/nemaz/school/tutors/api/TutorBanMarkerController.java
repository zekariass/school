package com.nemaz.school.tutors.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutors.application.TutorBanMarkers;
import com.nemaz.school.tutors.application.TutorBanMarkers.ClearRequest;
import com.nemaz.school.tutors.application.TutorBanMarkers.MarkerView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The ban markers of tutors removed by a moderation case (M27a), for platform moderators: which markers a case holds (kinds and dates,
 * never a value or a hash) and clearing one with a reason. Both are audited and rate limited.
 */
@RestController
@Tag(name = "tutors")
public class TutorBanMarkerController {

	private final TutorBanMarkers markers;

	TutorBanMarkerController(TutorBanMarkers markers) {
		this.markers = markers;
	}

	@GetMapping("/api/v1/platform/tutors/ban-markers")
	@PreAuthorize("@authz.platform('platform.moderation.manage')")
	@Operation(operationId = "listTutorBanMarkers", summary = """
			The ban markers a moderation case holds (kind PHONE or DOCUMENT, the key id, when): never a value or a hash. Audited, 60 an hour""")
	public List<MarkerView> ofCase(@RequestParam UUID caseId) {
		return this.markers.ofCase(CurrentUser.require(), caseId);
	}

	@PostMapping("/api/v1/platform/tutors/ban-markers/{markerId}/clear")
	@PreAuthorize("@authz.platform('platform.moderation.manage')")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "clearTutorBanMarker", summary = """
			Clear one ban marker with a reason of 10-300 characters (stored in the audit log): the phone or document can start a tutor \
			profile or a verification again. 404 tutor.ban_marker_not_found, 400 tutor.reason_required / tutor.reason_too_long""")
	public void clear(@PathVariable UUID markerId, @Valid @RequestBody ClearRequest request) {
		this.markers.clear(CurrentUser.require(), markerId, request.reason());
	}

}
