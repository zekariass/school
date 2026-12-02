package com.nemaz.school.people.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.people.application.StudentNumberService;
import com.nemaz.school.people.application.StudentNumberService.CreateStudentNumberFormat;
import com.nemaz.school.people.application.StudentNumberService.StudentNumberFormatPreview;
import com.nemaz.school.people.application.StudentNumberService.StudentNumberFormatView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The school's student number format and the bulk numbering of existing students (M35, D21). Everything needs
 * {@code school.idcards.manage} and the feature {@code idcards} (403 {@code idcard.feature_disabled}); students are addressed by
 * their UUID elsewhere, never by number: no endpoint takes a number in a path or a query.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/student-number-formats")
@Tag(name = "student-numbers")
public class StudentNumberController {

	private final StudentNumberService numbers;

	StudentNumberController(StudentNumberService numbers) {
		this.numbers = numbers;
	}

	@GetMapping
	@Operation(operationId = "listStudentNumberFormats",
			summary = "The school's number formats, newest first (the active ones say which number the next admission of this year would get). school.idcards.manage")
	public List<StudentNumberFormatView> list(@PathVariable UUID schoolId) {
		return this.numbers.formats(CurrentUser.require(), schoolId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createStudentNumberFormat",
			summary = "Sets the school's (or a campus's) number format: prefix, two-digit year, zero-padded sequence, optional check digit. It replaces the active format of the same scope (kept as history); the sequence continues, a number is never reused. school.idcards.manage")
	public StudentNumberFormatView create(@PathVariable UUID schoolId, @Valid @RequestBody CreateStudentNumberFormat r) {
		return this.numbers.createFormat(CurrentUser.require(), schoolId, r);
	}

	@PostMapping("/preview")
	@Operation(operationId = "previewStudentNumberFormat",
			summary = "Examples of the numbers a format would give (sequence 1, 2 and 42) for an admission year, without saving it. school.idcards.manage")
	public StudentNumberFormatPreview preview(@PathVariable UUID schoolId, @Valid @RequestBody CreateStudentNumberFormat r,
			@RequestParam(required = false) Integer year) {
		return this.numbers.preview(CurrentUser.require(), schoolId, r, year);
	}

	@PostMapping("/{formatId}/deactivate")
	@Operation(operationId = "deactivateStudentNumberFormat",
			summary = "Takes a format out of use: admissions are then numbered by hand until a new one is set. 409 student_number.format_inactive. school.idcards.manage")
	public StudentNumberFormatView deactivate(@PathVariable UUID schoolId, @PathVariable UUID formatId) {
		return this.numbers.deactivateFormat(CurrentUser.require(), schoolId, formatId);
	}

}
