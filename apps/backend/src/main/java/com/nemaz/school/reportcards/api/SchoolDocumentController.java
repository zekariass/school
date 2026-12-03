package com.nemaz.school.reportcards.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.reportcards.application.DocumentModels.Capabilities;
import com.nemaz.school.reportcards.application.DocumentModels.ClassIssueRequest;
import com.nemaz.school.reportcards.application.DocumentModels.ClassIssueResult;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentStatus;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentType;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentView;
import com.nemaz.school.reportcards.application.DocumentModels.RevokeRequest;
import com.nemaz.school.reportcards.application.DocumentModels.TemplateView;
import com.nemaz.school.reportcards.application.DocumentModels.TranscriptRequestBody;
import com.nemaz.school.reportcards.application.DocumentQueries;
import com.nemaz.school.reportcards.application.DocumentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Report cards and transcripts for the school's staff (M41). A school the caller cannot see is 404, a member without the
 * permission 403, a school without the feature 403 {@code reportcards.feature_disabled}. Nothing here returns a mark or a rank:
 * a document's content is in its PDF only.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}")
@Tag(name = "report-cards")
public class SchoolDocumentController {

	private final DocumentService documents;

	private final DocumentQueries queries;

	SchoolDocumentController(DocumentService documents, DocumentQueries queries) {
		this.documents = documents;
		this.queries = queries;
	}

	@GetMapping("/documents/capabilities")
	@Operation(operationId = "getReportCardCapabilities",
			summary = "What the caller may do with the school's documents, for staff menus (school.grading.read, school.reportcards.issue or .sign); a school without report cards answers enabled=false")
	public Capabilities capabilities(@PathVariable UUID schoolId) {
		return this.documents.capabilities(CurrentUser.require(), schoolId);
	}

	@GetMapping("/documents/templates")
	@Operation(operationId = "listDocumentTemplates", summary = "The templates the school may use: its country's and the generic ones")
	public List<TemplateView> templates(@PathVariable UUID schoolId) {
		return this.documents.templates(CurrentUser.require(), schoolId);
	}

	@PostMapping("/classes/{classId}/report-cards")
	@Idempotent
	@Operation(operationId = "issueReportCards", summary = """
			Makes the report cards of a class and period from the published results (school.reportcards.issue), one answer per \
			student: ISSUED, AWAITING_SIGNATURE (the school asks for a second person), ALREADY_ISSUED, ALREADY_PENDING, \
			NO_PUBLISHED_RESULT or UNPRINTABLE_TEXT. Repeating changes nothing unless replace is true: then the new card \
			supersedes the old one. 400 reportcards.period_invalid; 404 reportcards.class_not_found; 409 reportcards.nothing_to_issue; \
			429 reportcards.rate_limited; 503 reportcards.secrets_unavailable""")
	public ClassIssueResult issueClass(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody ClassIssueRequest request) {
		return this.documents.issueReportCards(CurrentUser.require(), schoolId, classId, request);
	}

	@PostMapping("/students/{studentId}/transcripts")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "prepareTranscript", summary = """
			Prepares a transcript of the school's own published results (school.reportcards.issue). It waits for the signature of \
			a second person (POST .../documents/{id}/sign) before it is issued. 400 reportcards.year_invalid / replaces_invalid; \
			404 reportcards.student_not_found / request_not_found; 409 reportcards.nothing_to_issue; 422 reportcards.unprintable_text""")
	public DocumentView prepareTranscript(@PathVariable UUID schoolId, @PathVariable UUID studentId,
			@Valid @RequestBody TranscriptRequestBody request) {
		CurrentUser user = CurrentUser.require();
		UUID id = this.documents.prepareTranscript(user, schoolId, studentId, request);
		return this.queries.one(user, schoolId, id);
	}

	@GetMapping("/documents")
	@Operation(operationId = "listSchoolDocuments",
			summary = "The registry of documents, newest first (school.grading.read, school.reportcards.issue or .sign); no marks, no ranks")
	public CursorPage<DocumentView> list(@PathVariable UUID schoolId, @RequestParam(required = false) DocumentType type,
			@RequestParam(required = false) DocumentStatus status, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) UUID classId, @RequestParam(required = false) UUID academicPeriodId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.queries.list(CurrentUser.require(), schoolId, type, status, studentId, classId, academicPeriodId, cursor, limit);
	}

	@GetMapping("/documents/{documentId}")
	@Operation(operationId = "getSchoolDocument", summary = "One document of the registry. 404 reportcards.document_not_found")
	public DocumentView get(@PathVariable UUID schoolId, @PathVariable UUID documentId) {
		return this.queries.get(CurrentUser.require(), schoolId, documentId);
	}

	@PostMapping("/documents/{documentId}/sign")
	@Operation(operationId = "signSchoolDocument", summary = """
			The second person approves and issues a prepared document (school.reportcards.sign), never the preparer. 409 \
			reportcards.signer_same_person / document_status / results_changed""")
	public DocumentView sign(@PathVariable UUID schoolId, @PathVariable UUID documentId) {
		CurrentUser user = CurrentUser.require();
		this.documents.sign(user, schoolId, documentId);
		return this.queries.one(user, schoolId, documentId);
	}

	@PostMapping("/documents/{documentId}/cancel")
	@Operation(operationId = "cancelSchoolDocument", summary = "Drops a document that waits for its signature. 409 reportcards.document_status")
	public DocumentView cancel(@PathVariable UUID schoolId, @PathVariable UUID documentId) {
		CurrentUser user = CurrentUser.require();
		this.documents.cancel(user, schoolId, documentId);
		return this.queries.one(user, schoolId, documentId);
	}

	@PostMapping("/documents/{documentId}/revoke")
	@Operation(operationId = "revokeSchoolDocument", summary = """
			Revokes an issued or superseded document (school.reportcards.issue): its PDF is no longer served and its code answers \
			REVOKED. 409 reportcards.document_status""")
	public DocumentView revoke(@PathVariable UUID schoolId, @PathVariable UUID documentId, @Valid @RequestBody RevokeRequest request) {
		CurrentUser user = CurrentUser.require();
		this.documents.revoke(user, schoolId, documentId, request.reasonCode());
		return this.queries.one(user, schoolId, documentId);
	}

	@GetMapping("/documents/{documentId}/preview")
	@Operation(operationId = "previewSchoolDocument",
			summary = "The document as it will print, watermarked and without a verification code, for the person who is about to approve it",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary"))))
	public ResponseEntity<byte[]> preview(@PathVariable UUID schoolId, @PathVariable UUID documentId) {
		return pdf(this.documents.preview(CurrentUser.require(), schoolId, documentId), "preview.pdf");
	}

	@GetMapping("/documents/{documentId}/print-data")
	@Operation(operationId = "printSchoolDocumentData", summary = """
			The values alone, to print onto pre-printed stationery (school.reportcards.issue, ISSUED only); offsetXMm and \
			offsetYMm (-30 to 30) shift the page for a printer. It carries no verification code. 400 reportcards.offset_invalid""",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary"))))
	public ResponseEntity<byte[]> printData(@PathVariable UUID schoolId, @PathVariable UUID documentId,
			@RequestParam(defaultValue = "0") float offsetXMm, @RequestParam(defaultValue = "0") float offsetYMm) {
		return pdf(this.documents.printData(CurrentUser.require(), schoolId, documentId, offsetXMm, offsetYMm), "print-data.pdf");
	}

	private static ResponseEntity<byte[]> pdf(byte[] bytes, String filename) {
		return ResponseEntity.ok()
			.contentType(MediaType.APPLICATION_PDF)
			.cacheControl(CacheControl.noStore())
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
			.body(bytes);
	}

}
