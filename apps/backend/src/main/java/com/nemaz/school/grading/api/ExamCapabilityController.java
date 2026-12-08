package com.nemaz.school.grading.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.ExamCapabilityService;
import com.nemaz.school.grading.application.ExamModels.Capabilities;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The capability read of online exams and question banks (M42): booleans about the caller only. */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/exams/capabilities")
@Tag(name = "exams")
public class ExamCapabilityController {

	private final ExamCapabilityService capabilities;

	ExamCapabilityController(ExamCapabilityService capabilities) {
		this.capabilities = capabilities;
	}

	@GetMapping
	@Operation(operationId = "getExamCapabilities", summary = "What online exams offer the caller in the school; all false while the features are off. 404 for a school the caller cannot see")
	public Capabilities get(@PathVariable UUID schoolId) {
		return this.capabilities.of(CurrentUser.require(), schoolId);
	}

}
