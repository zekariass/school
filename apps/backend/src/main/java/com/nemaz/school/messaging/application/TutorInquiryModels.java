package com.nemaz.school.messaging.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Requests and views of the tutor inquiry API (Messaging_Rules R14). What a tutor learns of the person who contacted them is a role
 * label (PARENT or LEARNER), the child's age band and the subject: never a name, a school, a class, a photo, a date of birth, a phone
 * number or an e-mail address (no view has a field for one). Request records that carry message text redact it in {@code toString}.
 */
public final class TutorInquiryModels {

	private TutorInquiryModels() {
	}

	public enum InquirerRole {

		/** Asks for a child (the tutor sees "Parent" and the child's age band). */
		PARENT,

		/** Asks for themself (an adult learner; age band ADULT). */
		LEARNER

	}

	public enum AgeBand {

		PRIMARY, LOWER_SECONDARY, UPPER_SECONDARY, ADULT

	}

	@Schema(name = "TutorInquiryStartRequest", description = """
			A first message to a tutor. The adult says whether they ask for a child (PARENT, with the child's age band) or for themself \
			(LEARNER, age band ADULT); the subject, when given, is one of the tutor's listed subjects. The text is plain text without \
			links (tutor_inquiry.first_message_max_chars, at most 1,000). familyNoticeVersionId is the version of the family notice the \
			adult was shown (GET /tutor-inquiries/capabilities); clientRequestId makes a retry return the same inquiry.""")
	public record StartRequest(@NotNull(message = "validation.required") UUID tutorId,
			@NotNull(message = "validation.required") InquirerRole inquirerRole, @NotNull(message = "validation.required") AgeBand ageBand,
			String subjectName, @NotNull(message = "validation.required") String body,
			@NotNull(message = "validation.required") UUID clientRequestId,
			@NotNull(message = "validation.required") UUID familyNoticeVersionId) {

		@Override
		public String toString() {
			return "StartRequest[redacted]";
		}

	}

	@Schema(name = "TutorInquirySendRequest", description = "A text message (plain text, 1 to 2,000 characters); clientMessageId makes a retry return the same message")
	public record SendRequest(@NotNull(message = "validation.required") String body,
			@NotNull(message = "validation.required") UUID clientMessageId) {

		@Override
		public String toString() {
			return "SendRequest[redacted]";
		}

	}

	@Schema(name = "TutorInquiryCaseReadRequest", description = """
			A platform moderator's case-bound read: the OPEN moderation case it belongs to (a reported message of this conversation, or the \
			tutor's profile) and why (10-300 characters, stored in the audit log: never paste message content into it)""")
	public record CaseReadRequest(@NotNull(message = "validation.required") UUID caseId,
			@NotNull(message = "validation.required") String reason, String cursor, Integer limit) {

		@Override
		public String toString() {
			return "CaseReadRequest[" + this.caseId + "]";
		}

	}

	@Schema(name = "TutorInquiryNotice", description = "A published policy text of the country (DRAFT pending legal review): the family notice")
	public record NoticeView(@NotNull UUID versionId, @NotNull String versionLabel, @NotNull String languageCode, @NotNull String title,
			@NotNull String content) {
	}

	@Schema(name = "TutorInquiryCapabilities", description = """
			What the caller may do: mayInquire (a verified adult of a country where the directory is on), the family notice to show \
			before the first message, the limits in force (platform settings) and the age bands.""")
	public record Capabilities(@NotNull boolean mayInquire, @NotNull boolean isTutor, NoticeView familyNotice,
			@NotNull int dailyNewInquiries, @NotNull int firstMessageMaxChars, @NotNull List<AgeBand> ageBands) {
	}

	@Schema(name = "TutorInquiryCounterpart", description = """
			The other person: to the adult, the tutor (role TUTOR, the tutor's id and public name); to the tutor, only the role PARENT or \
			LEARNER (never a name, an id or contact details)""")
	public record Counterpart(@NotNull String role, UUID tutorId, String displayName) {
	}

	@Schema(name = "TutorInquirySummary")
	public record InquirySummary(@NotNull UUID id,
			@NotNull @Schema(description = "The conversation of the inquiry: the realtime doorbell names it") UUID conversationId, @NotNull String myRole, @NotNull String status, String closedReason,
			@NotNull InquirerRole inquirerRole, @NotNull AgeBand ageBand, String subjectName, @NotNull Counterpart counterpart,
			@NotNull int unread, Instant lastMessageAt, @NotNull Instant createdAt) {
	}

	@Schema(name = "TutorInquiryView", description = """
			One inquiry: the summary, what the caller may do now, the family notice shown at the top of the conversation (both sides) and \
			how many messages carried a contact-details notice""")
	public record InquiryView(@NotNull InquirySummary summary, @NotNull boolean canPost, @NotNull boolean canClose,
			@NotNull boolean canBlock, NoticeView safetyNotice, @NotNull int contactNoticeCount) {
	}

	@Schema(name = "TutorInquiryMessage", description = """
			A message: plain text (null when a moderator hid it). safetyNotice is true when it looked like a phone number, an e-mail \
			address, a link or a payment request outside the platform; both sides then show noticeText.""")
	public record MessageView(@NotNull UUID id, @NotNull boolean mine, @NotNull String senderRole, String body, @NotNull String status,
			@NotNull Instant sentAt, @NotNull boolean safetyNotice, @NotNull List<String> noticeKinds, String noticeText) {

		@Override
		public String toString() {
			return "MessageView[" + this.id + "]";
		}

	}

	@Schema(name = "TutorInquiryMessagePage")
	public record MessagePage(@NotNull List<MessageView> items, String nextCursor) {
	}

	@Schema(name = "TutorInquirySendResult", description = "The message; created is false for a retry of the same clientMessageId")
	public record SendResult(@NotNull MessageView message, @NotNull boolean created) {
	}

	@Schema(name = "TutorInquiryBlock", description = "A block the caller made (the other person by role label only)")
	public record BlockView(@NotNull UUID id, UUID inquiryId, @NotNull String blockedRole, @NotNull Instant createdAt) {
	}

	@Schema(name = "TutorInquiryCaseReadMessage", description = "A message as a platform moderator reads it through a case: every status, the text kept")
	public record CaseReadMessage(@NotNull UUID id, @NotNull UUID senderUserId, @NotNull String senderRole, @NotNull String status,
			String body, @NotNull Instant sentAt, @NotNull List<String> noticeKinds) {

		@Override
		public String toString() {
			return "CaseReadMessage[" + this.id + "]";
		}

	}

	@Schema(name = "TutorInquiryCaseRead")
	public record CaseReadPage(@NotNull UUID inquiryId, @NotNull UUID tutorId, @NotNull UUID inquirerId, @NotNull InquirerRole inquirerRole,
			@NotNull AgeBand ageBand, @NotNull String status, @NotNull List<CaseReadMessage> items, String nextCursor) {
	}

}
