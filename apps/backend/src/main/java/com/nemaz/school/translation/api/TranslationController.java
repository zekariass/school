package com.nemaz.school.translation.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.translation.application.TranslationCapabilitiesService;
import com.nemaz.school.translation.application.TranslationCapabilitiesService.TranslationCapabilities;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** What the clients need to offer machine translation in a school (the translate endpoints live with each area). */
@RestController
@Tag(name = "translation")
public class TranslationController {

	private final TranslationCapabilitiesService capabilities;

	TranslationController(TranslationCapabilitiesService capabilities) {
		this.capabilities = capabilities;
	}

	@GetMapping("/api/v1/schools/{schoolId}/translation/capabilities")
	@Operation(operationId = "getTranslationCapabilities",
			summary = "Machine translation in a school (decision D5, proposed D76): the provider's name for the label, which areas are on (feed, messaging, announcements, calendar, assignments: the module is entitled, the school's switch <area>.translation.enabled is on and a provider is configured), the languages of the school's country a reader may ask for and the reader's default. For the school's staff, students, guardians of its students and holders of school.read; 404 school.not_found otherwise")
	public TranslationCapabilities capabilities(@PathVariable UUID schoolId) {
		return this.capabilities.capabilities(CurrentUser.require(), schoolId);
	}

}
