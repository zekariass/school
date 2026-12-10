package com.nemaz.school.messaging.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.messaging.application.MessagingPolicy;
import com.nemaz.school.messaging.application.TutorInquiryModels.BlockView;
import com.nemaz.school.messaging.application.TutorInquiryModels.Capabilities;
import com.nemaz.school.messaging.application.TutorInquiryModels.InquirySummary;
import com.nemaz.school.messaging.application.TutorInquiryModels.InquiryView;
import com.nemaz.school.messaging.application.TutorInquiryModels.MessagePage;
import com.nemaz.school.messaging.application.TutorInquiryModels.SendRequest;
import com.nemaz.school.messaging.application.TutorInquiryModels.SendResult;
import com.nemaz.school.messaging.application.TutorInquiryModels.StartRequest;
import com.nemaz.school.messaging.application.TutorInquiryQueries;
import com.nemaz.school.messaging.application.TutorInquiryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Contacting a tutor (Messaging_Rules R14, Spec_Review D36): the only conversation outside a school. A verified adult (never a child
 * account, never a tutor) asks a listed, verified, subscribed tutor for a child (PARENT) or for themself (LEARNER); the tutor replies.
 * A child account meets 404 on every endpoint (it has no directory); a conversation the caller cannot use is 404 like an unknown id;
 * refusals are the generic {@code messaging.not_allowed}. Reporting goes through {@code POST /moderation/reports} (target MESSAGE or
 * TUTOR_PROFILE) to the platform queue. There is no booking, payment, review or rating here (D32).
 */
@RestController
@Tag(name = "tutor-inquiries")
public class TutorInquiryController {

	private static final String BASE = "/api/v1/tutor-inquiries";

	private final TutorInquiryService inquiries;

	private final TutorInquiryQueries queries;

	private final MessagingPolicy policy;

	TutorInquiryController(TutorInquiryService inquiries, TutorInquiryQueries queries, MessagingPolicy policy) {
		this.inquiries = inquiries;
		this.queries = queries;
		this.policy = policy;
	}

	@GetMapping(BASE + "/capabilities")
	@Operation(operationId = "getTutorInquiryCapabilities", summary = """
			Whether the caller may contact tutors (a verified adult of a country where the directory is on, not a tutor), the family notice \
			to show before the first message (DRAFT pending legal review) and the limits in force. 404 tutor.directory_not_found for a child account""")
	public Capabilities capabilities() {
		return this.queries.capabilities(CurrentUser.require());
	}

	@PostMapping(BASE)
	@Idempotent
	@Operation(operationId = "startTutorInquiry", summary = """
			Contact a tutor with a first message (plain text, at most tutor_inquiry.first_message_max_chars characters, no links or \
			attachments). 201 the new inquiry, 200 the same inquiry for a repeated clientRequestId. 403 messaging.not_allowed (not a \
			verified adult, a tutor, a tutor who cannot be contacted, a block, a tutor's weekly limit) / messaging.you_blocked, 404 \
			tutor.directory_not_found (a child account), 400 tutor_inquiry.age_band_invalid / subject_invalid / first_message_too_long / \
			links_not_allowed, messaging.message_empty, 409 tutor_inquiry.notice_required / already_open, 429 tutor_inquiry.daily_limit""")
	public ResponseEntity<InquiryView> start(@Valid @RequestBody StartRequest request) {
		TutorInquiryService.Started started = this.inquiries.start(CurrentUser.require(), request);
		return ResponseEntity.status(started.created() ? HttpStatus.CREATED : HttpStatus.OK).body(started.view());
	}

	@GetMapping(BASE)
	@Operation(operationId = "listTutorInquiries", summary = """
			The caller's inquiries, most recent activity first, keyset paged: role INQUIRER (the ones they started), TUTOR (the ones \
			addressed to them) or both. A tutor sees the role label, age band and subject only""")
	public CursorPage<InquirySummary> list(@RequestParam(required = false) String role, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.queries.list(CurrentUser.require(), role, cursor, limit);
	}

	@GetMapping(BASE + "/{inquiryId}")
	@Operation(operationId = "getTutorInquiry", summary = "One inquiry with the safety notice for the top of the conversation. 404 tutor_inquiry.not_found")
	public InquiryView get(@PathVariable UUID inquiryId) {
		CurrentUser user = CurrentUser.require();
		return this.queries.view(user, this.policy.tutorAccess(user, inquiryId));
	}

	@GetMapping(BASE + "/{inquiryId}/messages")
	@Operation(operationId = "listTutorInquiryMessages", summary = """
			The messages, newest first, keyset paged. A message that looked like contact details or a payment request carries \
			safetyNotice (both sides show the notice); a hidden message has no body""")
	public MessagePage messages(@PathVariable UUID inquiryId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		CurrentUser user = CurrentUser.require();
		return this.queries.messages(user, this.policy.tutorAccess(user, inquiryId), cursor, limit);
	}

	@PostMapping(BASE + "/{inquiryId}/messages")
	@Operation(operationId = "sendTutorInquiryMessage", summary = """
			Send a text message (1 to 2,000 characters; no images, voice or files). 201 created, 200 for a repeated clientMessageId. \
			409 messaging.conversation_closed, 403 messaging.not_allowed / messaging.you_blocked, 429 messaging.rate_limited""")
	public ResponseEntity<SendResult> send(@PathVariable UUID inquiryId, @Valid @RequestBody SendRequest request) {
		SendResult result = this.inquiries.send(CurrentUser.require(), inquiryId, request);
		return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result);
	}

	@PostMapping(BASE + "/{inquiryId}/read")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "markTutorInquiryRead", summary = "Marks every message of the inquiry as read for the caller")
	public void read(@PathVariable UUID inquiryId) {
		this.inquiries.markRead(CurrentUser.require(), inquiryId);
	}

	@PostMapping(BASE + "/{inquiryId}/close")
	@Operation(operationId = "closeTutorInquiry", summary = "Either side closes the inquiry: read-only for both from now on (the other side gets a generic notice)")
	public InquiryView close(@PathVariable UUID inquiryId) {
		return this.inquiries.close(CurrentUser.require(), inquiryId);
	}

	@PostMapping(BASE + "/{inquiryId}/block")
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "blockTutorInquiryPerson", summary = """
			Block the other side (a tutor blocks a person, a person blocks a tutor): the inquiry closes, no new inquiry or message is \
			possible between the two; the other side is told only that the inquiry was closed""")
	public BlockView block(@PathVariable UUID inquiryId) {
		return this.inquiries.block(CurrentUser.require(), inquiryId);
	}

	@GetMapping(BASE + "/blocks")
	@Operation(operationId = "listTutorInquiryBlocks", summary = "The blocks the caller made (the other person by role label only)")
	public List<BlockView> blocks() {
		return this.queries.blocks(CurrentUser.require());
	}

	@DeleteMapping(BASE + "/blocks/{blockId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteTutorInquiryBlock", summary = "Lift a block the caller made. 404 tutor_inquiry.block_not_found")
	public void unblock(@PathVariable UUID blockId) {
		this.inquiries.unblock(CurrentUser.require(), blockId);
	}

}
