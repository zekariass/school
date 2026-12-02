package com.nemaz.school.tutors.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tutors.application.TutorReviewService;
import com.nemaz.school.tutors.application.TutorModels.ItemDecisionRequest;
import com.nemaz.school.tutors.application.TutorModels.ListingDecisionRequest;
import com.nemaz.school.tutors.application.TutorModels.ListingReviewItem;
import com.nemaz.school.tutors.application.TutorModels.QueueItem;
import com.nemaz.school.tutors.application.TutorModels.RequestDecisionRequest;
import com.nemaz.school.tutors.application.TutorModels.RequestStatus;
import com.nemaz.school.tutors.application.TutorModels.ReviewDetail;
import com.nemaz.school.tutors.application.TutorModels.SuspendRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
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
 * The platform's review of tutors (M25). Every endpoint needs {@code platform.tutors.review} at platform scope (platform
 * administrators and platform moderators); a school, campus, organization or country role never has it. Reviewers see only
 * submitted requests, never their own, and every read of a request's documents is rate limited and audited.
 */
@RestController
@RequestMapping("/api/v1/platform/tutors")
@Tag(name = "platform-tutors")
public class TutorReviewController {

	private static final String CAN_REVIEW = "@authz.platform('" + Permissions.PLATFORM_TUTORS_REVIEW + "')";

	private final TutorReviewService reviews;

	TutorReviewController(TutorReviewService reviews) {
		this.reviews = reviews;
	}

	@GetMapping("/verification-requests")
	@PreAuthorize(CAN_REVIEW)
	@Operation(operationId = "listTutorVerificationRequests",
			summary = "Submitted verification requests of one status (default PENDING_REVIEW; DRAFT is refused), oldest first, keyset paged")
	public CursorPage<QueueItem> queue(@RequestParam(required = false) RequestStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.reviews.queue(status, cursor, limit);
	}

	@GetMapping("/verification-requests/{requestId}")
	@PreAuthorize(CAN_REVIEW)
	@Operation(operationId = "getTutorVerificationRequest", summary = """
			One submitted request with its documents (media ids: the files are read through the media API, which audits each read) and the tutor's \
			qualifications. Rate limited and audited (tutor.review.read). 404 tutor.request_not_found (also for a draft); 403 tutor.review_own""")
	public ReviewDetail detail(@PathVariable UUID requestId) {
		return this.reviews.detail(CurrentUser.require(), requestId);
	}

	@PutMapping("/verification-requests/{requestId}/documents/{requirementCode}")
	@PreAuthorize(CAN_REVIEW)
	@Operation(operationId = "decideTutorDocument", summary = "Accept or reject one document of a pending request (a rejection needs a reason code). 409 tutor.request_not_pending")
	public ReviewDetail decideDocument(@PathVariable UUID requestId, @PathVariable String requirementCode, @Valid @RequestBody ItemDecisionRequest request) {
		return this.reviews.decideDocument(CurrentUser.require(), requestId, requirementCode, request);
	}

	@PutMapping("/verification-requests/{requestId}/qualifications/{qualificationId}")
	@PreAuthorize(CAN_REVIEW)
	@Operation(operationId = "decideTutorQualification", summary = "Verify or reject one qualification of the tutor of a pending request (a rejection needs a reason code). 409 tutor.request_not_pending")
	public ReviewDetail decideQualification(@PathVariable UUID requestId, @PathVariable UUID qualificationId, @Valid @RequestBody ItemDecisionRequest request) {
		return this.reviews.decideQualification(CurrentUser.require(), requestId, qualificationId, request);
	}

	@PostMapping("/verification-requests/{requestId}/decision")
	@PreAuthorize(CAN_REVIEW)
	@Operation(operationId = "decideTutorVerificationRequest", summary = """
			Verify, ask for more information or reject a pending request. VERIFY needs every mandatory document accepted (409 \
			tutor.documents_not_accepted); NEEDS_INFO and REJECT need a reason code. The tutor learns the status and the code; the note is internal. \
			409 tutor.request_not_pending""")
	public ReviewDetail decide(@PathVariable UUID requestId, @Valid @RequestBody RequestDecisionRequest request) {
		return this.reviews.decideRequest(CurrentUser.require(), requestId, request);
	}

	@GetMapping("/listing-reviews")
	@PreAuthorize(CAN_REVIEW)
	@Operation(operationId = "listTutorListingReviews", summary = "Listings waiting for review (headline, bio, photo, subjects), oldest first, keyset paged")
	public CursorPage<ListingReviewItem> listingQueue(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.reviews.listingQueue(cursor, limit);
	}

	@PostMapping("/{tutorId}/listing/decision")
	@PreAuthorize(CAN_REVIEW)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "decideTutorListing", summary = """
			Approve (LISTED) or reject (back to DRAFT, with a reason code) the listing text and photo of one content revision. 409 \
			tutor.listing_not_pending / tutor.not_verified / tutor.listing_changed""")
	public void decideListing(@PathVariable UUID tutorId, @Valid @RequestBody ListingDecisionRequest request) {
		this.reviews.decideListing(CurrentUser.require(), tutorId, request);
	}

	@PostMapping("/{tutorId}/suspend")
	@PreAuthorize(CAN_REVIEW)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "suspendTutor", summary = "Take a tutor out of the directory at once (verification becomes SUSPENDED, audited with a reason code). 409 tutor.already_suspended")
	public void suspend(@PathVariable UUID tutorId, @Valid @RequestBody SuspendRequest request) {
		this.reviews.suspend(CurrentUser.require(), tutorId, request);
	}

	@PostMapping("/{tutorId}/reinstate")
	@PreAuthorize(CAN_REVIEW)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "reinstateTutor", summary = "End a suspension: the tutor returns to what the last review said. 409 tutor.not_suspended")
	public void reinstate(@PathVariable UUID tutorId) {
		this.reviews.reinstate(CurrentUser.require(), tutorId);
	}

}
