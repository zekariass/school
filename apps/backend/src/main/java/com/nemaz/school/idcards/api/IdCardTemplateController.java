package com.nemaz.school.idcards.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.idcards.application.IdCardModels.CreateIdCardTemplate;
import com.nemaz.school.idcards.application.IdCardModels.IdCardTemplateView;
import com.nemaz.school.idcards.application.IdCardModels.UpdateIdCardTemplate;
import com.nemaz.school.idcards.application.IdCardTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The ID card templates of a school (M35); {@code school.idcards.manage} and the feature {@code idcards}. */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/id-card-templates")
@Tag(name = "id-cards")
public class IdCardTemplateController {

	private final IdCardTemplateService templates;

	IdCardTemplateController(IdCardTemplateService templates) {
		this.templates = templates;
	}

	@GetMapping
	@Operation(operationId = "listIdCardTemplates", summary = "The school's card templates (active ones first). school.idcards.manage")
	public List<IdCardTemplateView> list(@PathVariable UUID schoolId) {
		return this.templates.list(CurrentUser.require(), schoolId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createIdCardTemplate",
			summary = "Creates a card template for students or staff: a name, a layout from a closed vocabulary (size, fields, accent token, showLogo; 400 idcard.template_invalid for anything else), whether the photo and the QR are shown and the validity in months (1 to 36, default 12). school.idcards.manage")
	public IdCardTemplateView create(@PathVariable UUID schoolId, @Valid @RequestBody CreateIdCardTemplate r) {
		return this.templates.create(CurrentUser.require(), schoolId, r);
	}

	@PatchMapping("/{templateId}")
	@Operation(operationId = "updateIdCardTemplate",
			summary = "Changes a template (cards already issued keep their dates); active=false retires it. 404 idcard.template_not_found. school.idcards.manage")
	public IdCardTemplateView update(@PathVariable UUID schoolId, @PathVariable UUID templateId, @Valid @RequestBody UpdateIdCardTemplate r) {
		return this.templates.update(CurrentUser.require(), schoolId, templateId, r);
	}

}
