package com.nemaz.school.tutoring.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tutoring.application.BookingModels.PlatformCancelRequest;
import com.nemaz.school.tutoring.application.GroupClassReview;
import com.nemaz.school.tutoring.application.GroupDisputes;
import com.nemaz.school.tutoring.application.GroupModels.ClassReviewItem;
import com.nemaz.school.tutoring.application.GroupModels.ClassReviewRequest;
import com.nemaz.school.tutoring.application.GroupModels.GroupDisputeDecisionRequest;
import com.nemaz.school.tutoring.application.GroupModels.PlatformEnrolmentView;
import com.nemaz.school.tutoring.application.GroupModels.PlatformGroupDisputeView;
import com.nemaz.school.tutoring.application.GroupModels.SessionRefundRequest;
import com.nemaz.school.tutoring.application.GroupModels.PlatformSectionView;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupPlatform;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The platform's side of group classes (M47): operations ({@code platform.tutoring.manage}; the reads also {@code platform.tutoring.finance})
 * read weekly times with their sessions and enrolments, cancel a weekly time or one enrolment with a reason code. Refunds are the lessons'
 * finance endpoints ({@code /platform/tutoring/refunds}). Both permissions at platform scope only; everybody else is 403. The review of a
 * class's words and image is {@code platform.tutors.review} (D67).
 */
@RestController
@RequestMapping("/api/v1/platform/tutoring")
@Tag(name = "tutoring")
public class PlatformTutoringGroupController {

	private static final String MANAGE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_MANAGE + "')";

	private static final String FINANCE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_FINANCE + "')";

	private static final String REVIEW = "@authz.platform('" + Permissions.PLATFORM_TUTORS_REVIEW + "')";

	private final GroupPlatform groups;

	private final GroupDisputes disputes;

	private final GroupClassReview reviews;

	PlatformTutoringGroupController(GroupPlatform groups, GroupDisputes disputes, GroupClassReview reviews) {
		this.groups = groups;
		this.disputes = disputes;
		this.reviews = reviews;
	}

	// --- the review of a class on its own (D67) -------------------------------------------------------------

	@GetMapping("/group-class-reviews")
	@PreAuthorize(REVIEW)
	@Operation(operationId = "listPlatformTutoringGroupClassReviews", summary = """
			Group classes waiting for review (new, changed or sent again): title, description, the new image and the one families read now, \
			oldest first, keyset paging. A class is reviewed on its own: the tutor's listing is not touched (D67)""")
	public CursorPage<ClassReviewItem> classQueue(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.reviews.queue(cursor, limit);
	}

	@PostMapping("/group-classes/{classId}/review")
	@PreAuthorize(REVIEW)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "decidePlatformTutoringGroupClassReview", summary = """
			Approve (PUBLISHED: families find it) or reject (back to DRAFT with a reason code) one group class at the revision the reviewer \
			read. 403 tutor.review_own (never one's own class), 404 tutoring.group_class_not_found, 409 tutoring.group_class_not_pending / \
			tutoring.group_class_changed / tutor.not_verified (an approval needs the tutor verified and not suspended)""")
	public void decideClass(@PathVariable UUID classId, @Valid @RequestBody ClassReviewRequest request) {
		this.reviews.decide(CurrentUser.require(), classId, request);
	}

	@GetMapping("/group-sections")
	@PreAuthorize(MANAGE + " or " + FINANCE)
	@Operation(operationId = "listPlatformTutoringGroupSections", summary = """
			Weekly times of group classes by status, tutor and class: ids, rhythm, money per session, places and states only (no names); newest \
			first, keyset paging""")
	public CursorPage<PlatformSectionView> list(@RequestParam(required = false) SectionStatus status, @RequestParam(required = false) UUID tutorId,
			@RequestParam(required = false) UUID classId, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.groups.list(status, tutorId, classId, cursor, limit);
	}

	@GetMapping("/group-sections/{sectionId}")
	@PreAuthorize(MANAGE + " or " + FINANCE)
	@Operation(operationId = "getPlatformTutoringGroupSection", summary = """
			One weekly time with its sessions, enrolments (ids, money, states, refunds) and the number of weekly times the tutor cancelled \
			(audited, rate limited)""")
	public PlatformSectionView get(@PathVariable UUID sectionId) {
		return this.groups.get(CurrentUser.require(), sectionId);
	}

	@GetMapping("/group-enrolments/{enrolmentId}")
	@PreAuthorize(MANAGE + " or " + FINANCE)
	@Operation(operationId = "getPlatformTutoringGroupEnrolment", summary = """
			One enrolment by id with its money, states, refunds and reference (ids and codes only, no names); audited, rate limited. 404 \
			tutoring.group_enrolment_not_found""")
	public PlatformEnrolmentView getEnrolment(@PathVariable UUID enrolmentId) {
		return this.groups.getEnrolment(CurrentUser.require(), enrolmentId);
	}

	@PostMapping("/group-sections/{sectionId}/cancel")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "cancelPlatformTutoringGroupSection", summary = """
			Cancel a published weekly time with a reason code: every family is refunded the sessions that have not started. 409 \
			tutoring.invalid_state, tutoring.own_lesson""")
	public PlatformSectionView cancelSection(@PathVariable UUID sectionId, @Valid @RequestBody PlatformCancelRequest request) {
		return this.groups.cancelSection(CurrentUser.require(), sectionId, request.reason());
	}

	@PostMapping("/group-enrolments/{enrolmentId}/cancel")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "cancelPlatformTutoringGroupEnrolment", summary = """
			Cancel one paid enrolment with a reason code: refunded for every session that has not started. 409 tutoring.invalid_state, \
			tutoring.own_lesson""")
	public PlatformSectionView cancelEnrolment(@PathVariable UUID enrolmentId, @Valid @RequestBody PlatformCancelRequest request) {
		return this.groups.cancelEnrolment(CurrentUser.require(), enrolmentId, request.reason());
	}

	// --- disputes of held sessions and refunds after settlement (M47c) -------------------------------------

	@PostMapping("/group-enrolments/{enrolmentId}/refund")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "refundPlatformTutoringGroupSessions", summary = """
			Finance refunds one or more held sessions of an enrolment after they were settled (goodwill, a service failure), with a reason code: \
			one refund record per session (a batch: the second-person rule of the refund steps compares its total), each session's share at most \
			once and never more than was paid less what is owed back already; the tutor's earning and the commission are reversed when decided \
			(from the available balance when already released). 409 tutoring.group_session_not_refundable, tutoring.group_session_disputed, \
			tutoring.group_refund_exceeds_paid, tutoring.own_lesson; 400 tutoring.group_refund_invalid; 404 tutoring.group_enrolment_not_found, \
			tutoring.group_session_not_found""")
	public PlatformEnrolmentView refundSessions(@PathVariable UUID enrolmentId, @Valid @RequestBody SessionRefundRequest request) {
		return this.disputes.refundSessions(CurrentUser.require(), enrolmentId, request.sessionIds(), request.reasonCode());
	}

	@GetMapping("/group-disputes")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "listPlatformTutoringGroupDisputes", summary = """
			Families' disputes of held group sessions by status (OPEN, DECIDED), oldest first, keyset paging: ids, the session, the share, codes \
			and states (no note)""")
	public CursorPage<PlatformGroupDisputeView> listDisputes(@RequestParam(required = false) GroupDisputeStatus status,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.disputes.list((status == null) ? null : status.name(), cursor, limit);
	}

	@GetMapping("/group-disputes/{disputeId}")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "getPlatformTutoringGroupDispute", summary = """
			One dispute of a group session with the family's note (their words: audited, rate limited). 404 tutoring.group_dispute_not_found""")
	public PlatformGroupDisputeView getDispute(@PathVariable UUID disputeId) {
		return this.disputes.get(CurrentUser.require(), disputeId);
	}

	@PostMapping("/group-disputes/{disputeId}/decision")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "decidePlatformTutoringGroupDispute", summary = """
			Decide an OPEN dispute of a group session: COMPLETED (the tutor keeps the share; released now when the earnings hold has passed, else at \
			its time) or REFUNDED (a refund record of the share; the earning and the commission are reversed now), with a reason code. 409 \
			tutoring.invalid_state when it was decided, tutoring.own_lesson for the tutor, the booking adult or the payer""")
	public PlatformGroupDisputeView decideDispute(@PathVariable UUID disputeId, @Valid @RequestBody GroupDisputeDecisionRequest request) {
		return this.disputes.decide(CurrentUser.require(), disputeId, request.outcome(), request.reasonCode());
	}

	/** The state of a dispute. */
	@io.swagger.v3.oas.annotations.media.Schema(name = "TutoringGroupDisputeStatus")
	public enum GroupDisputeStatus {

		OPEN, DECIDED

	}

}
