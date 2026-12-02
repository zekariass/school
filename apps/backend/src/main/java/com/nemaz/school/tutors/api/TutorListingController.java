package com.nemaz.school.tutors.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AvailabilityRequest;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryPreview;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectorySettingsRequest;
import com.nemaz.school.tutors.application.TutorDirectoryModels.LocationsRequest;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SubjectDetailsRequest;
import com.nemaz.school.tutors.application.TutorDirectoryService;
import com.nemaz.school.tutors.application.TutorListingService;
import com.nemaz.school.tutors.application.TutorModels.ProfileView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A tutor's own directory profile (M26): delivery and rate, the places they teach (areas, never an address), the weekly pattern,
 * the curriculum link of each subject, and a preview of the listing as families see it. Everything is the caller's own
 * ({@code /tutors/me}); an account without a profile, a student's included, gets 404 {@code tutor.profile_not_found}, and a
 * country where the directory is off 403 {@code tutor.directory_disabled}.
 */
@RestController
@RequestMapping("/api/v1/tutors/me")
@Tag(name = "tutors")
public class TutorListingController {

	private final TutorListingService listing;

	private final TutorDirectoryService directory;

	TutorListingController(TutorListingService listing, TutorDirectoryService directory) {
		this.listing = listing;
		this.directory = directory;
	}

	@PatchMapping("/directory")
	@Operation(operationId = "updateMyTutorDirectorySettings", summary = """
			Change delivery (online, in person, radius), the learners' age groups, the informational rate and whether new learners are accepted; \
			absent fields stay. 400 tutor.delivery_required / tutor.rate_invalid""")
	public ProfileView settings(@Valid @RequestBody DirectorySettingsRequest request) {
		return this.listing.updateSettings(CurrentUser.require(), request);
	}

	@PutMapping("/locations")
	@Operation(operationId = "replaceMyTutorLocations", summary = """
			Replace the places the tutor teaches: at most 5 areas of the tutor's country, each with an optional neighbourhood name of at most 80 \
			characters, one primary. Never an address. A changed neighbourhood name sends a LISTED listing back to review. 400 tutor.location_invalid""")
	public ProfileView locations(@Valid @RequestBody LocationsRequest request) {
		return this.listing.replaceLocations(CurrentUser.require(), request);
	}

	@PutMapping("/availability")
	@Operation(operationId = "replaceMyTutorAvailability", summary = """
			Replace the weekly pattern (at most 28 windows; ISO day, start and end in the given time zone, the country's by default; no overlap in a \
			day). Informational: nothing is reserved. 400 tutor.availability_invalid""")
	public ProfileView availability(@Valid @RequestBody AvailabilityRequest request) {
		return this.listing.replaceAvailability(CurrentUser.require(), request);
	}

	@PatchMapping("/subjects/{subjectId}")
	@Operation(operationId = "updateMyTutorSubjectDetails", summary = """
			Link a listed subject to a curriculum subject and a range of levels offered to the tutor's country (GET /tutor-directory/curriculum). \
			400 tutor.curriculum_invalid, 404 tutor.subject_not_found""")
	public ProfileView subject(@PathVariable UUID subjectId, @Valid @RequestBody SubjectDetailsRequest request) {
		return this.listing.updateSubjectDetails(CurrentUser.require(), subjectId, request);
	}

	@GetMapping("/directory-preview")
	@Operation(operationId = "getMyTutorDirectoryPreview",
			summary = "The caller's own listing as families would see it, whether it is in the directory and, if not, why not (verification, review, suspension)")
	public DirectoryPreview preview() {
		return this.directory.preview(CurrentUser.require());
	}

}
