package com.nemaz.school.messaging.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.messaging.application.TutorInquiryCaseReads;
import com.nemaz.school.messaging.application.TutorInquiryModels.CaseReadPage;
import com.nemaz.school.messaging.application.TutorInquiryModels.CaseReadRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The case-bound read of a tutor conversation by a platform moderator (Messaging_Rules R14.9): the only way anybody outside the
 * conversation reads it. There is no list of tutor conversations and no general review.
 */
@RestController
@Tag(name = "tutor-inquiries")
public class TutorInquiryCaseReadController {

	private final TutorInquiryCaseReads reads;

	TutorInquiryCaseReadController(TutorInquiryCaseReads reads) {
		this.reads = reads;
	}

	@PostMapping("/api/v1/platform/tutor-inquiries/conversations/{conversationId}/case-read")
	@PreAuthorize("@authz.platform('platform.moderation.manage')")
	@Operation(operationId = "caseReadTutorInquiry", summary = """
			A platform moderator reads a tutor conversation through an OPEN moderation case they may work whose target is a message of \
			this conversation or the profile of its tutor (the moderation case content answers kind TUTOR_INQUIRY_REVIEW with this \
			conversation). A reason of 10-300 characters is mandatory (400 messaging.review_reason_required); every call writes the audit \
			entry tutor_inquiry.case_read (reviewer, case, conversation, reason, count; never text); 30 an hour (429 \
			messaging.review_rate_limited). 404 tutor_inquiry.not_found for anything else""")
	public CaseReadPage read(@PathVariable UUID conversationId, @Valid @RequestBody CaseReadRequest request) {
		return this.reads.read(CurrentUser.require(), conversationId, request);
	}

}
