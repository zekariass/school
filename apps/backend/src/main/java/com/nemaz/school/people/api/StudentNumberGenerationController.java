package com.nemaz.school.people.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.people.application.StudentNumberService;
import com.nemaz.school.people.application.StudentNumberService.StudentNumberGenerationRequest;
import com.nemaz.school.people.application.StudentNumberService.StudentNumberGenerationResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Bulk numbering of the students who have no number yet (M35 step 2); see {@link StudentNumberController}. */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/student-numbers")
@Tag(name = "student-numbers")
public class StudentNumberGenerationController {

	private final StudentNumberService numbers;

	StudentNumberGenerationController(StudentNumberService numbers) {
		this.numbers = numbers;
	}

	@PostMapping("/generation")
	@Operation(operationId = "generateStudentNumbers",
			summary = "Numbers the ACTIVE and PENDING students who have none, in a fixed order (admission date, name key, id). dryRun (the default) lists the order and the first and last number and changes nothing; a run needs the expectedCount the dry run showed (409 student_number.generation_changed when it moved) and numbers at most 5000 students per call. Idempotent: a rerun finds nobody left. Audited with counts. school.idcards.manage")
	public StudentNumberGenerationResult generate(@PathVariable UUID schoolId, @Valid @RequestBody(required = false) StudentNumberGenerationRequest r) {
		return this.numbers.generate(CurrentUser.require(), schoolId, r);
	}

}
