package com.nemaz.school.reportcards.api;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.reportcards.application.DocumentModels.FamilyCapabilities;
import com.nemaz.school.reportcards.application.TranscriptRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Where a student or guardian has documents (M41), across their schools. */
@RestController
@RequestMapping("/api/v1/me/documents")
@Tag(name = "report-cards")
public class MyDocumentController {

	private final TranscriptRequestService requests;

	MyDocumentController(TranscriptRequestService requests) {
		this.requests = requests;
	}

	@GetMapping("/capabilities")
	@Operation(operationId = "getMyDocumentCapabilities", summary = """
			The students and schools whose documents the caller reads (themself, or children through an ACTIVE, unrestricted link \
			allowing academics), only schools with report cards on; everybody else gets an empty list. For the menu""")
	public FamilyCapabilities capabilities() {
		return this.requests.capabilities(CurrentUser.require());
	}

}
