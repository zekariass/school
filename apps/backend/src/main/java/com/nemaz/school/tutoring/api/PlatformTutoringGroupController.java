package com.nemaz.school.tutoring.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tutoring.application.BookingModels.PlatformCancelRequest;
import com.nemaz.school.tutoring.application.GroupModels.PlatformEnrolmentView;
import com.nemaz.school.tutoring.application.GroupModels.PlatformSectionView;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupPlatform;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The platform's side of group classes (M47): operations ({@code platform.tutoring.manage}; the reads also {@code platform.tutoring.finance})
 * read weekly times with their sessions and enrolments, cancel a weekly time or one enrolment with a reason code. Refunds are the lessons'
 * finance endpoints ({@code /platform/tutoring/refunds}). Both permissions at platform scope only; everybody else is 403.
 */
@RestController
@RequestMapping("/api/v1/platform/tutoring")
@Tag(name = "tutoring")
public class PlatformTutoringGroupController {

	private static final String MANAGE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_MANAGE + "')";

	private static final String FINANCE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_FINANCE + "')";

	private final GroupPlatform groups;

	PlatformTutoringGroupController(GroupPlatform groups) {
		this.groups = groups;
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

}
