package com.nemaz.school.fees.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeeStudentSearch;
import com.nemaz.school.fees.application.FeeStudentSearch.Choice;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The student picker of the fee screens, for people who may not list the school's students (bursars, finance managers). */
@RestController
@Tag(name = "fees")
public class FeeStudentController {

	private final FeeStudentSearch search;

	FeeStudentController(FeeStudentSearch search) {
		this.search = search;
	}

	@GetMapping("/api/v1/schools/{schoolId}/fees/student-search")
	@Operation(operationId = "searchFeeStudents", summary = """
			Students of the school by name or student number, for the fee screens (school.fees.read, .manage or .record at the \
			school, or at a campus for that campus's students only). ACTIVE students unless includeFormer. Answers only id, \
			display name, class names and campus name, ordered by name, paged by cursor. 429 fee.rate_limited, 403 fee.feature_disabled""")
	public CursorPage<Choice> search(@PathVariable UUID schoolId, @RequestParam(required = false) String q,
			@RequestParam(required = false, defaultValue = "false") boolean includeFormer, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.search.search(CurrentUser.require(), schoolId, q, includeFormer, cursor, limit);
	}

}
