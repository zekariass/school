package com.nemaz.school.tutors.api;

import java.util.List;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutors.application.TutorModels.RequirementCreateRequest;
import com.nemaz.school.tutors.application.TutorModels.RequirementPolicyUpdate;
import com.nemaz.school.tutors.application.TutorModels.RequirementPolicyView;
import com.nemaz.school.tutors.application.TutorRequirementService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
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
			summary = "Changes whether a requirement is mandatory, its sort order, whether it is required for minors and its validity period (a value left out stays; audited). It changes the rule only: no profile, request or document is touched, a VERIFIED tutor stays verified, and the new rule applies to the next submission and the next verification, a request already waiting included. 404 tutor.requirement_not_found; 409 tutor.requirement_last_mandatory (a country keeps at least one mandatory document), tutor.requirement_retired; 400 tutor.requirement_needs_document. platform.tutor_requirements.manage")
	public RequirementPolicyView update(@PathVariable String countryCode, @PathVariable String requirementCode,
			@Valid @RequestBody RequirementPolicyUpdate r) {
		return this.requirements.update(CurrentUser.require(), countryCode, requirementCode, r);
	}

	@PostMapping("/{countryCode}")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutorRequirement",
			summary = "Adds a verification requirement to a country (code, names per language with English required, document needed, mandatory, required for minors, validity period, sort order; audited). It applies to the next submission and verification: no tutor is touched. 400 tutor.country_not_available|requirement_needs_document; 409 tutor.requirement_exists (a retired requirement keeps its code), tutor.requirement_last_mandatory (a country without a mandatory document needs the new one to be). platform.tutor_requirements.manage")
	public RequirementPolicyView create(@PathVariable String countryCode, @Valid @RequestBody RequirementCreateRequest r) {
		return this.requirements.create(CurrentUser.require(), countryCode, r);
	}

	@PostMapping("/{countryCode}/{requirementCode}/retire")
	@Operation(operationId = "retireTutorRequirement",
			summary = "Retires a requirement (never deleted): it is asked of nobody from now on and the documents already accepted stay on record; verified tutors stay verified. Retiring a retired requirement changes nothing. 404 tutor.requirement_not_found; 409 tutor.requirement_last_mandatory. platform.tutor_requirements.manage")
	public RequirementPolicyView retire(@PathVariable String countryCode, @PathVariable String requirementCode) {
		return this.requirements.retire(CurrentUser.require(), countryCode, requirementCode);
	}

	@PostMapping("/{countryCode}/{requirementCode}/restore")
	@Operation(operationId = "restoreTutorRequirement",
			summary = "Brings a retired requirement back with the settings it had; restoring an active one changes nothing. 404 tutor.requirement_not_found. platform.tutor_requirements.manage")
	public RequirementPolicyView restore(@PathVariable String countryCode, @PathVariable String requirementCode) {
		return this.requirements.restore(CurrentUser.require(), countryCode, requirementCode);
	}

}
