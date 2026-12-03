package com.nemaz.school.tutors.api;

import java.util.List;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tutors.application.TutorModels.RequirementPolicyUpdate;
import com.nemaz.school.tutors.application.TutorModels.RequirementPolicyView;
import com.nemaz.school.tutors.application.TutorRequirementService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The platform's configuration of what a country asks of a tutor: which verification requirements are mandatory. */
@RestController
@RequestMapping("/api/v1/platform/tutors/requirements")
@Tag(name = "platform-tutors")
@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_TUTOR_REQUIREMENTS_MANAGE + "')")
public class TutorRequirementController {

	private final TutorRequirementService requirements;

	TutorRequirementController(TutorRequirementService requirements) {
		this.requirements = requirements;
	}

	@GetMapping("/{countryCode}")
	@Operation(operationId = "listTutorRequirements",
			summary = "The verification requirements of a country in the order tutors see them (empty for a country without any), with the name in the caller's language. platform.tutors.requirements.manage")
	public List<RequirementPolicyView> list(@PathVariable String countryCode) {
		return this.requirements.list(CurrentUser.require(), countryCode);
	}

	@PatchMapping("/{countryCode}/{requirementCode}")
	@Operation(operationId = "updateTutorRequirement",
			summary = "Changes whether a requirement is mandatory and its sort order (a value left out stays; audited). It changes the rule only: no profile or request is touched, a VERIFIED tutor stays verified, and the new rule applies to the next submission and the next verification, a request already waiting included. 404 tutor.requirement_not_found; 409 tutor.requirement_last_mandatory (a country keeps at least one mandatory document). platform.tutors.requirements.manage")
	public RequirementPolicyView update(@PathVariable String countryCode, @PathVariable String requirementCode,
			@Valid @RequestBody RequirementPolicyUpdate r) {
		return this.requirements.update(CurrentUser.require(), countryCode, requirementCode, r);
	}

}
