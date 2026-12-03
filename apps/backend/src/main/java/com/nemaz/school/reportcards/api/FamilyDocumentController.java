package com.nemaz.school.reportcards.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.reportcards.application.DocumentModels.MyDocumentView;
import com.nemaz.school.reportcards.application.DocumentModels.RequestStatus;
import com.nemaz.school.reportcards.application.DocumentModels.TranscriptRequestCreate;
import com.nemaz.school.reportcards.application.DocumentModels.TranscriptRequestDecline;
import com.nemaz.school.reportcards.application.DocumentModels.TranscriptRequestView;
import com.nemaz.school.reportcards.application.DocumentQueries;
import com.nemaz.school.reportcards.application.TranscriptRequestService;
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
 * What students and guardians do with documents (M41): their own issued documents and transcript requests. A student reads their
 * own; a guardian names the child (an ACTIVE link, not custody-restricted, allowing academics). Anything else is 404
 * {@code reportcards.student_not_found}, as for an unknown id. The school answers requests under the same paths.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}")
@Tag(name = "report-cards")
public class FamilyDocumentController {

	private final DocumentQueries queries;

	private final TranscriptRequestService requests;

	FamilyDocumentController(DocumentQueries queries, TranscriptRequestService requests) {
		this.queries = queries;
		this.requests = requests;
	}

	@GetMapping("/my-documents")
	@Operation(operationId = "listMyDocuments",
			summary = "The issued documents of the student; the PDF is opened with GET /media/{mediaId}/url. 404 reportcards.student_not_found")
	public List<MyDocumentView> mine(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId) {
		return this.queries.mine(CurrentUser.require(), schoolId, studentId);
	}

	@PostMapping("/transcript-requests")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "requestTranscript",
			summary = "A student or guardian asks the school for a transcript (one open request per student, 409 reportcards.request_exists)")
	public TranscriptRequestView request(@PathVariable UUID schoolId, @Valid @RequestBody TranscriptRequestCreate request) {
		return this.requests.request(CurrentUser.require(), schoolId, request);
	}

	@GetMapping("/my-transcript-requests")
	@Operation(operationId = "listMyTranscriptRequests", summary = "The student's own requests, newest first")
	public List<TranscriptRequestView> myRequests(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId) {
		return this.requests.mine(CurrentUser.require(), schoolId, studentId);
	}

	@GetMapping("/transcript-requests")
	@Operation(operationId = "listTranscriptRequests", summary = "The requests families made (school.reportcards.issue), newest first")
	public CursorPage<TranscriptRequestView> list(@PathVariable UUID schoolId, @RequestParam(required = false) RequestStatus status,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.requests.list(CurrentUser.require(), schoolId, status, cursor, limit);
	}

	@PostMapping("/transcript-requests/{requestId}/decline")
	@Operation(operationId = "declineTranscriptRequest",
			summary = "Declines an open request with a reason code (school.reportcards.issue). 404 reportcards.request_not_found")
	public TranscriptRequestView decline(@PathVariable UUID schoolId, @PathVariable UUID requestId,
			@Valid @RequestBody TranscriptRequestDecline decline) {
		return this.requests.decline(CurrentUser.require(), schoolId, requestId, decline.reasonCode());
	}

}
