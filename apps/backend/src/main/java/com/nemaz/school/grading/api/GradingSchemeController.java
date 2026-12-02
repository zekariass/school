package com.nemaz.school.grading.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.grading.application.GradingAccess;
import com.nemaz.school.grading.application.GradingModels.RubricRequest;
import com.nemaz.school.grading.application.GradingModels.RubricView;
import com.nemaz.school.grading.application.GradingModels.SchemeCopyRequest;
import com.nemaz.school.grading.application.GradingModels.SchemeRequest;
import com.nemaz.school.grading.application.GradingModels.SchemeView;
import com.nemaz.school.grading.application.RubricService;
import com.nemaz.school.grading.application.SchemeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * Grading schemes and rubrics of a school (M18a). Members of the school read both (a rubric only when it is theirs or shared with
 * the school); {@code school.grading.manage} writes schemes; a teacher or a grading manager writes rubrics (the owner changes
 * their own). A school without grading answers 403 {@code grading.feature_disabled}.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/grading")
@Tag(name = "grading")
public class GradingSchemeController {

	private final GradingAccess access;

	private final SchemeService schemes;

	private final RubricService rubrics;

	GradingSchemeController(GradingAccess access, SchemeService schemes, RubricService rubrics) {
		this.access = access;
		this.schemes = schemes;
		this.rubrics = rubrics;
	}

	// --- schemes ---------------------------------------------------------------------------------------

	@GetMapping("/schemes")
	@Operation(operationId = "listGradingSchemes",
			summary = "The school's grading schemes (the default first) and the default templates of the school's country, each with its bands (highest first). A mark is scaled to the scheme's scale and belongs to the band with the highest minimum at or below it. Members of the school")
	public List<SchemeView> listSchemes(@PathVariable UUID schoolId) {
		this.access.requireMember(CurrentUser.require(), schoolId);
		return this.schemes.list(schoolId);
	}

	@GetMapping("/schemes/{schemeId}")
	@Operation(operationId = "getGradingScheme", summary = "One scheme of the school or template of its country. 404 grading.scheme_not_found")
	public SchemeView getScheme(@PathVariable UUID schoolId, @PathVariable UUID schemeId) {
		this.access.requireMember(CurrentUser.require(), schoolId);
		return this.schemes.get(schoolId, schemeId);
	}

	@PostMapping("/schemes")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createGradingScheme",
			summary = "A new grading scheme of the school (school.grading.manage). 400 grading.band_invalid / grading.bands_overlap; 409 grading.scheme_name_taken")
	public SchemeView createScheme(@PathVariable UUID schoolId, @Valid @RequestBody SchemeRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.schemes.create(schoolId, r);
	}

	@PostMapping("/schemes/from-template/{templateId}")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "copyGradingSchemeTemplate",
			summary = "Copies a template of the school's country, bands included, into a scheme of the school that it can change (school.grading.manage). 404 grading.scheme_not_found; 409 grading.scheme_name_taken")
	public SchemeView copyTemplate(@PathVariable UUID schoolId, @PathVariable UUID templateId, @Valid @RequestBody(required = false) SchemeCopyRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.schemes.copyTemplate(schoolId, templateId, r);
	}

	@PutMapping("/schemes/{schemeId}")
	@Operation(operationId = "updateGradingScheme",
			summary = "Replaces the name, type, scale and bands of one of the school's schemes (school.grading.manage). What was already marked keeps its labels. 409 grading.template_read_only for a template")
	public SchemeView updateScheme(@PathVariable UUID schoolId, @PathVariable UUID schemeId, @Valid @RequestBody SchemeRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.schemes.update(schoolId, schemeId, r);
	}

	@PostMapping("/schemes/{schemeId}/default")
	@Operation(operationId = "setDefaultGradingScheme",
			summary = "Makes one of the school's schemes its default: used by assessments that name none and by period grades (school.grading.manage)")
	public SchemeView setDefault(@PathVariable UUID schoolId, @PathVariable UUID schemeId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.schemes.setDefault(schoolId, schemeId);
	}

	@DeleteMapping("/schemes/{schemeId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteGradingScheme",
			summary = "Deletes a scheme of the school that no assessment uses (school.grading.manage). 409 grading.scheme_in_use / grading.template_read_only")
	public void deleteScheme(@PathVariable UUID schoolId, @PathVariable UUID schemeId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		this.schemes.delete(schoolId, schemeId);
	}

	// --- rubrics ---------------------------------------------------------------------------------------

	@GetMapping("/rubrics")
	@Operation(operationId = "listGradingRubrics",
			summary = "The rubrics the caller may use: their own and those shared with the school (a grading manager sees all). Members of the school")
	public List<RubricView> listRubrics(@PathVariable UUID schoolId, @RequestParam(required = false) Boolean mine) {
		CurrentUser user = CurrentUser.require();
		this.access.requireMember(user, schoolId);
		List<RubricView> all = this.rubrics.list(user, schoolId);
		return Boolean.TRUE.equals(mine) ? all.stream().filter(RubricView::mine).toList() : all;
	}

	@GetMapping("/rubrics/{rubricId}")
	@Operation(operationId = "getGradingRubric", summary = "One rubric the caller may use. 404 grading.rubric_not_found")
	public RubricView getRubric(@PathVariable UUID schoolId, @PathVariable UUID rubricId) {
		CurrentUser user = CurrentUser.require();
		this.access.requireMember(user, schoolId);
		return this.rubrics.get(user, schoolId, rubricId);
	}

	@PostMapping("/rubrics")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createGradingRubric",
			summary = "A new rubric owned by the caller: a teacher of the school or a grading manager (403 grading.not_allowed otherwise)")
	public RubricView createRubric(@PathVariable UUID schoolId, @Valid @RequestBody RubricRequest r) {
		CurrentUser user = CurrentUser.require();
		this.access.requireMember(user, schoolId);
		return this.rubrics.create(user, schoolId, r);
	}

	@PutMapping("/rubrics/{rubricId}")
	@Operation(operationId = "updateGradingRubric",
			summary = "Replaces a rubric of the caller (a grading manager: any). 409 grading.rubric_in_use once an assessment uses it; 403 grading.not_allowed for a rubric only shared with the caller")
	public RubricView updateRubric(@PathVariable UUID schoolId, @PathVariable UUID rubricId, @Valid @RequestBody RubricRequest r) {
		CurrentUser user = CurrentUser.require();
		this.access.requireMember(user, schoolId);
		return this.rubrics.update(user, schoolId, rubricId, r);
	}

	@DeleteMapping("/rubrics/{rubricId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteGradingRubric", summary = "Deletes a rubric of the caller (a grading manager: any) that no assessment uses. 409 grading.rubric_in_use")
	public void deleteRubric(@PathVariable UUID schoolId, @PathVariable UUID rubricId) {
		CurrentUser user = CurrentUser.require();
		this.access.requireMember(user, schoolId);
		this.rubrics.delete(user, schoolId, rubricId);
	}

}
