package com.nemaz.school.tutors.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.subscriptions.SubscriptionStatus;
import com.nemaz.school.tutors.application.TutorListingAdmin;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingActionRequest;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingExtendRequest;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingHistoryView;
import com.nemaz.school.tutors.application.TutorListingAdminModels.ListingRunView;
import com.nemaz.school.tutors.application.TutorServiceModels.FloorPreview;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceMedia;
import com.nemaz.school.tutors.application.TutorServices;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The marketplace console's listing administration (M49): tutor listing runs by state with their directory visibility, one tutor's
 * history, extend, suspend and reinstate with a reason ({@code platform.tutoring.manage}; the reads also {@code platform.tutoring.finance}),
 * and the price floor of a sample lesson with the settings in force (also {@code platform.settings.manage}). Platform scope only.
 */
@RestController
@RequestMapping("/api/v1/platform/tutors")
@Tag(name = "tutors")
public class PlatformTutorListingController {

	private static final String MANAGE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_MANAGE + "')";

	private static final String FINANCE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_FINANCE + "')";

	private static final String SETTINGS = "@authz.platform('" + Permissions.PLATFORM_SETTINGS_MANAGE + "')";

	private final TutorListingAdmin admin;

	private final TutorServices services;

	PlatformTutorListingController(TutorListingAdmin admin, TutorServices services) {
		this.admin = admin;
		this.services = services;
	}

	@GetMapping("/listing-runs")
	@PreAuthorize(MANAGE + " or " + FINANCE)
	@Operation(operationId = "listPlatformTutorListingRuns", summary = """
			Each tutor's latest listing run by status (TRIALING, ACTIVE, PAST_DUE, EXPIRED, SUSPENDED, CANCELLED), country and tutor, with the \\
			directory visibility; newest first, keyset paging. Renewal is manual: nothing renews by itself""")
	public CursorPage<ListingRunView> runs(@RequestParam(required = false) SubscriptionStatus status, @RequestParam(required = false) String countryCode,
			@RequestParam(required = false) UUID tutorId, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.admin.list(status, countryCode, tutorId, cursor, limit);
	}

	@GetMapping("/{tutorId}/listing-history")
	@PreAuthorize(MANAGE + " or " + FINANCE)
	@Operation(operationId = "getPlatformTutorListingHistory", summary = "One tutor's runs, invoices and the acts of platform operations (with their notes)")
	public ListingHistoryView history(@PathVariable UUID tutorId) {
		return this.admin.history(tutorId);
	}

	@PostMapping("/listing-runs/{subscriptionId}/extend")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "extendPlatformTutorListingRun", summary = """
			Extend the tutor's live run by 1 to 366 days with a reason code and a note (no charge). 409 tutor.subscription_not_live, \\
			tutor.subscription_not_current, tutor.listing_own""")
	public ListingRunView extend(@PathVariable UUID subscriptionId, @Valid @RequestBody ListingExtendRequest request) {
		return this.admin.extend(CurrentUser.require(), subscriptionId, request);
	}

	@PostMapping("/listing-runs/{subscriptionId}/suspend")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "suspendPlatformTutorListingRun", summary = """
			Suspend the tutor's live run with a reason code and a note: hidden at once, frozen, no trial or invoice beside it; paid lessons are \\
			kept. 409 tutor.subscription_not_live""")
	public ListingRunView suspend(@PathVariable UUID subscriptionId, @Valid @RequestBody ListingActionRequest request) {
		return this.admin.suspend(CurrentUser.require(), subscriptionId, request);
	}

	@PostMapping("/listing-runs/{subscriptionId}/reinstate")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "reinstatePlatformTutorListingRun", summary = """
			Lift a suspension: the run takes the status its dates give (ACTIVE or TRIALING, PAST_DUE in the grace, else EXPIRED). 409 \\
			tutor.subscription_not_suspended""")
	public ListingRunView reinstate(@PathVariable UUID subscriptionId, @Valid @RequestBody ListingActionRequest request) {
		return this.admin.reinstate(CurrentUser.require(), subscriptionId, request);
	}

	@GetMapping("/price-floor")
	@PreAuthorize(SETTINGS + " or " + FINANCE + " or " + MANAGE)
	@Operation(operationId = "getPlatformTutoringPriceFloor", summary = """
			The price floor of a sample online lesson with the settings in force for the country (the formula every price check uses). 400 \\
			tutoring.country_unknown""")
	public FloorPreview priceFloor(@RequestParam @Pattern(regexp = "^[A-Z]{2}$") String countryCode, @RequestParam ServiceMedia mediaFormat,
			@RequestParam @Min(5) @Max(480) int minutes, @RequestParam(defaultValue = "1") @Min(1) @Max(50) int payingLearners) {
		return this.services.floorPreview(countryCode, mediaFormat, minutes, payingLearners);
	}

}
