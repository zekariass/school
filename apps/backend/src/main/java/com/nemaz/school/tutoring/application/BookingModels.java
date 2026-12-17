package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests and views of individual online lessons (M46, docs/Tutor_Marketplace.md 4.3, 5, 6). Names are unique across the OpenAPI
 * document. A family's view names the learner by first name; a tutor's view names the learner by first name, age band and grade only;
 * no view carries a surname, a school, a phone number, the booking adult's name or the dispute note (only platform operations read it).
 */
public final class BookingModels {

	private BookingModels() {
	}

	@Schema(name = "TutoringBookingStatus", description = """
			HELD (slot held while the family pays), EXPIRED (the hold ran out, no money), CONFIRMED (paid), IN_PROGRESS (somebody joined), \\
			COMPLETED (settled: the tutor is paid after the dispute window), DISPUTED, CANCELLED (a refund is due) and REFUNDED (the money is \\
			owed back or was returned: see refund.status)""")
	public enum BookingStatus {

		HELD, EXPIRED, CONFIRMED, IN_PROGRESS, COMPLETED, DISPUTED, CANCELLED, REFUNDED;

		/** The lesson is still ahead or running and the slot is the learner's. */
		public boolean live() {
			return this == HELD || this == CONFIRMED || this == IN_PROGRESS;
		}

	}

	@Schema(name = "TutoringCancelReason", description = """
			Why a lesson was cancelled (a closed list; no text). A family may give SCHEDULE_CHANGE, NO_LONGER_NEEDED, LEARNER_UNWELL, \\
			TECHNICAL_PROBLEM, OTHER; a tutor TUTOR_UNAVAILABLE, TECHNICAL_PROBLEM, OTHER; platform operations SAFETY, TUTOR_SUSPENDED, \\
			PLATFORM_ERROR, TECHNICAL_PROBLEM, OTHER. LEARNER_LINK_ENDED, ACCOUNT_ERASED and MIN_NOT_REACHED (a group class's weekly time below its \\
			minimum at the enrolment deadline) and TUTOR_CHECKS_CHANGED (the tutor no longer passes the checks a weekly time needs) are the \\
			platform's own (never given by a person)""")
	public enum CancelReason {

		SCHEDULE_CHANGE("FAMILY"), NO_LONGER_NEEDED("FAMILY"), LEARNER_UNWELL("FAMILY"), TUTOR_UNAVAILABLE("TUTOR"),
		TECHNICAL_PROBLEM("FAMILY", "TUTOR", "PLATFORM"), OTHER("FAMILY", "TUTOR", "PLATFORM"), SAFETY("PLATFORM"), TUTOR_SUSPENDED("PLATFORM"),
		PLATFORM_ERROR("PLATFORM"), LEARNER_LINK_ENDED(), ACCOUNT_ERASED(), MIN_NOT_REACHED(), TUTOR_CHECKS_CHANGED();

		private final java.util.Set<String> roles;

		CancelReason(String... roles) {
			this.roles = java.util.Set.of(roles);
		}

		/** The reason of a code a person sent; 400 {@code tutoring.cancel_reason_invalid} for anything that is not one (the role's list is checked next). */
		public static CancelReason parse(String code) {
			try {
				return CancelReason.valueOf(code);
			}
			catch (IllegalArgumentException | NullPointerException ex) {
				throw com.nemaz.school.common.error.ApiException.badRequest("tutoring.cancel_reason_invalid");
			}
		}

		/** Whether a person of the role (FAMILY, TUTOR, PLATFORM) may give this reason; the system-only codes are nobody's. */
		public boolean allowedFor(String role) {
			return this.roles.contains(role);
		}

	}

	@Schema(name = "TutoringDisputeReason", description = "Why a family disputes a completed lesson (a closed list)")
	public enum DisputeReason {

		TUTOR_ABSENT, LESSON_CUT_SHORT, TECHNICAL_PROBLEM, NOT_AS_DESCRIBED, CONDUCT, OTHER

	}

	@Schema(name = "TutoringFamilyCancelReason", description = "The reasons a booking adult may give when cancelling a paid lesson (a closed list; the API checks it)")
	public enum FamilyCancelReason {

		SCHEDULE_CHANGE, NO_LONGER_NEEDED, LEARNER_UNWELL, TECHNICAL_PROBLEM, OTHER

	}

	@Schema(name = "TutoringTutorCancelReason", description = "The reasons a tutor may give when cancelling a paid lesson (a closed list; the API checks it)")
	public enum TutorCancelReason {

		TUTOR_UNAVAILABLE, TECHNICAL_PROBLEM, OTHER

	}

	@Schema(name = "TutoringPlatformCancelReason", description = "The reasons platform operations may give when cancelling a paid lesson (a closed list; the API checks it)")
	public enum PlatformCancelReason {

		SAFETY, TUTOR_SUSPENDED, PLATFORM_ERROR, TECHNICAL_PROBLEM, OTHER

	}

	@Schema(name = "TutoringPlatformRefundReason", description = "Why platform operations refund a completed lesson (a closed list)")
	public enum PlatformRefundReason {

		SERVICE_FAILURE, SAFETY, PLATFORM_ERROR, GOODWILL, OTHER

	}

	@Schema(name = "TutoringDisputeDecisionReason", description = """
			Why platform operations decided a dispute the way they did (a closed list per outcome, M47c: COMPLETED takes NO_FAULT_FOUND or \
			OTHER; REFUNDED takes TUTOR_ABSENT, LESSON_CUT_SHORT, TECHNICAL_PROBLEM, NOT_AS_DESCRIBED, CONDUCT or OTHER; any other pair is 400 \
			tutoring.dispute_reason_invalid)""")
	public enum DisputeDecisionReason {

		TUTOR_ABSENT, LESSON_CUT_SHORT, TECHNICAL_PROBLEM, NOT_AS_DESCRIBED, CONDUCT, NO_FAULT_FOUND, OTHER;

		/** Whether this reason fits a decision for the tutor ({@code refunded} false: the lesson or session stands) or for the family. */
		public boolean fits(boolean refunded) {
			return switch (this) {
				case OTHER -> true;
				case NO_FAULT_FOUND -> !refunded;
				default -> refunded;
			};
		}

	}

	@Schema(name = "TutoringRefundStatus", description = "REQUESTED (owed), APPROVED (finance approved the return), RECORDED (returned, with its reference)")
	public enum RefundStatus {

		REQUESTED, APPROVED, RECORDED

	}

	@Schema(name = "TutoringAgeBand", description = "A learner's age as a tutor sees it: a band, never a date")
	public enum AgeBand {

		UNDER_6, AGE_6_TO_9, AGE_10_TO_12, AGE_13_TO_15, AGE_16_TO_17, MINOR, ADULT;

		/** The band of an age in completed years (null: a child of unknown age). */
		static AgeBand of(Integer years, boolean minor) {
			if (!minor) {
				return ADULT;
			}
			if (years == null) {
				return MINOR;
			}
			if (years < 6) {
				return UNDER_6;
			}
			if (years <= 9) {
				return AGE_6_TO_9;
			}
			if (years <= 12) {
				return AGE_10_TO_12;
			}
			if (years <= 15) {
				return AGE_13_TO_15;
			}
			return AGE_16_TO_17;
		}

	}

	// --- requests ----------------------------------------------------------------------------------

	@Schema(name = "TutoringBookingCreateRequest", description = """
			Hold a lesson: one of the caller's learners, a tutor in the directory, one of the tutor's ACTIVE online services, a length the \\
			service is priced at and a start the service's slots offer (GET /tutor-directory/tutors/{id}/services/{serviceId}/slots)""")
	public record BookingCreateRequest(@NotNull(message = "validation.required") UUID learnerId, @NotNull(message = "validation.required") UUID tutorId,
			@NotNull(message = "validation.required") UUID serviceId, @NotNull(message = "validation.required") @Min(5) @Max(480) Integer durationMinutes,
			@NotNull(message = "validation.required") Instant startsAt) {
	}

	@Schema(name = "TutoringFamilyCancelRequest", description = "A family's reason code; no text")
	public record FamilyCancelRequest(@NotNull(message = "validation.required") @Schema(implementation = FamilyCancelReason.class) String reasonCode) {

		public CancelReason reason() {
			return CancelReason.parse(this.reasonCode);
		}

	}

	@Schema(name = "TutoringTutorCancelRequest", description = "A tutor's reason code; no text")
	public record TutorCancelRequest(@NotNull(message = "validation.required") @Schema(implementation = TutorCancelReason.class) String reasonCode) {

		public CancelReason reason() {
			return CancelReason.parse(this.reasonCode);
		}

	}

	@Schema(name = "TutoringPlatformCancelRequest", description = "Platform operations' reason code; no text")
	public record PlatformCancelRequest(@NotNull(message = "validation.required") @Schema(implementation = PlatformCancelReason.class) String reasonCode) {

		public CancelReason reason() {
			return CancelReason.parse(this.reasonCode);
		}

	}

	@Schema(name = "TutoringRescheduleReason", description = "Why platform operations moved a lesson: a closed list, never text")
	public enum RescheduleReason {

		TUTOR_ASKED, FAMILY_ASKED, SCHEDULING_ERROR, PROVIDER_OUTAGE, OTHER

	}

	@Schema(name = "TutoringPlatformRescheduleRequest", description = """
			Move a CONFIRMED lesson that has not started to another start of the SAME length (durationMinutes must be the lesson's own: 422 \\
			tutoring.reschedule_length_differs), a start the tutor's availability offers (422 tutoring.slot_not_offered), with a reason code; no \\
			money changes""")
	public record PlatformRescheduleRequest(@NotNull(message = "validation.required") Instant startsAt,
			@NotNull(message = "validation.required") @Min(5) @Max(480) Integer durationMinutes, @NotNull(message = "validation.required") RescheduleReason reasonCode) {
	}

	@Schema(name = "TutoringJoinRequest", description = "observe=true: the booking adult watches as an observer instead of taking the learner's seat")
	public record JoinRequest(Boolean observe) {
	}

	@Schema(name = "TutoringDisputeRequest", description = "A reason code and, optionally, a note of at most 1,000 characters (read by platform operations only)")
	public record DisputeRequest(@NotNull(message = "validation.required") DisputeReason reasonCode,
			@Size(max = 1000, message = "validation.tooLong") String note) {

		@Override
		public String toString() {
			return "DisputeRequest[reasonCode=" + this.reasonCode + ", note=redacted]";
		}

	}

	@Schema(name = "TutoringDisputeDecisionRequest", description = "COMPLETED (the tutor is paid) or REFUNDED (the family gets the money back), with a reason code")
	public record DisputeDecisionRequest(@NotNull(message = "validation.required") BookingStatus outcome,
			@NotNull(message = "validation.required") DisputeDecisionReason reasonCode) {
	}

	@Schema(name = "TutoringPlatformRefundRequest", description = "A reason code from the closed list")
	public record PlatformRefundRequest(@NotNull(message = "validation.required") PlatformRefundReason reasonCode) {
	}

	@Schema(name = "TutoringRefundRecordRequest", description = "The reference of the return made outside the system (bank or wallet transfer), 1 to 100 characters")
	public record RefundRecordRequest(@NotNull(message = "validation.required") @Size(min = 1, max = 100, message = "validation.tooLong")
			@jakarta.validation.constraints.Pattern(regexp = "^[A-Za-z0-9 ._/#:-]{1,100}$", message = "validation.invalid") String returnReference) {
	}

	@Schema(name = "TutoringFamilyNoticeAcceptRequest", description = "The version of the family notice the adult read (it must be the current one)")
	public record FamilyNoticeAcceptRequest(@NotNull(message = "validation.required") UUID versionId) {
	}

	@Schema(name = "TutoringFamilyNotice", description = """
			The notice an adult accepts before an online lesson is held (the lesson's audio and video pass through a third-party provider): \\
			the current version of the country in the reader's language, and whether the adult accepted a version still in force""")
	public record FamilyNoticeView(UUID versionId, String versionLabel, String languageCode, String title, String content, boolean accepted) {
	}

	// --- views -------------------------------------------------------------------------------------

	@Schema(name = "TutoringLearnerRef", description = "The learner of a booking as the family knows them (first name; absent once the learner is gone)")
	public record LearnerRef(UUID id, String firstName) {
	}

	@Schema(name = "TutoringTutorRef", description = "The tutor of a booking: the public name of the directory")
	public record TutorRef(UUID id, String displayName) {
	}

	@Schema(name = "TutoringRefundView", description = "The refund of a booking: amount, status and when it was recorded (never who decided it)")
	public record RefundView(UUID id, long amountMinor, String currencyCode, RefundStatus status, String reasonCode, Instant requestedAt, Instant recordedAt) {
	}

	@Schema(name = "TutoringDisputeView", description = "A dispute of the family: reason code, status and outcome (the note is not returned)")
	public record DisputeView(DisputeReason reasonCode, String status, String outcome, Instant openedAt, Instant decidedAt) {
	}

	@Schema(name = "TutoringCancellationView", description = "Who cancelled (FAMILY, TUTOR, PLATFORM), why and when")
	public record CancellationView(String byRole, @Schema(implementation = CancelReason.class) String reasonCode, Instant at) {
	}

	@Schema(name = "TutoringBookingCapabilities", description = """
			What the family may do now: pay (a HELD booking), cancel with a full refund (until cancelFreeUntil), join (from joinOpensAt to \\
			the end), observe (the booking adult watches instead of taking the learner's seat: the same window as joining, and only while the \\
			learner may still take part), dispute (a completed lesson until disputeUntil)""")
	public record FamilyCapabilities(boolean canPay, boolean canCancel, Instant cancelFreeUntil, boolean canJoin, Instant joinOpensAt, boolean canDispute,
			Instant disputeUntil, boolean canObserve) {
	}

	@Schema(name = "TutoringBooking", description = """
			A lesson as the booking adult sees it. Times are instants; timeZone is the tutor's. payableType/payableId are what POST /payments \\
			takes while the booking is HELD. reference is the short readable code of the lesson (LSN-XXXX-XXXX) to quote to support. \\
			review (M50) is absent while reviews are off in the country; otherwise it says whether the caller may review this lesson now and holds \\
			their review""")
	public record FamilyBookingView(UUID id, BookingStatus status, LearnerRef learner, TutorRef tutor, UUID serviceId, String deliveryMode, String mediaFormat,
			Instant startsAt, Instant endsAt, String timeZone, int durationMinutes, long priceMinor, String currencyCode, Instant holdExpiresAt,
			String payableType, UUID payableId, UUID paymentId, CancellationView cancellation, RefundView refund, DisputeView dispute,
			FamilyCapabilities capabilities, String reference, ReviewModels.ReviewState review) {
	}

	@Schema(name = "TutoringBookingHeld", description = """
			The answer of a new hold (ids, times and the price only: it is kept by the idempotency store). Pay it with POST /payments \\
			{payableType: TUTORING_BOOKING, payableId: id} before holdExpiresAt""")
	public record BookingHeldView(UUID id, BookingStatus status, UUID learnerId, UUID tutorId, UUID serviceId, String mediaFormat, Instant startsAt,
			Instant endsAt, String timeZone, int durationMinutes, long priceMinor, String currencyCode, Instant holdExpiresAt, String payableType,
			UUID payableId, String reference) {
	}

	@Schema(name = "TutoringLessonReceipt", description = """
			The receipt of a paid lesson for the booking adult who paid it: the lesson (reference, tutor's public name, start, end and the tutor's \\
			time zone, length), the amount and currency, when it was paid and the payment provider's code and reference. number is a readable \\
			receipt number derived from the payment (LRC-XXXX-XXXX); bookingStatus and refund say whether the lesson was cancelled or refunded \\
			since (a receipt is never withdrawn). No child's name, no tutor contact, no card or account detail""")
	public record LessonReceiptView(UUID bookingId, String bookingReference, String number, TutorRef tutor, Instant startsAt, Instant endsAt, String timeZone,
			int durationMinutes, String mediaFormat, long amountMinor, String currencyCode, Instant paidAt, String providerCode, String providerReference,
			BookingStatus bookingStatus, RefundView refund) {
	}

	@Schema(name = "TutoringFamilyNoticeRequiredProblem", description = """
			The problem details of a hold that was refused. Besides the usual members, tutoring.family_notice_required (409) carries \\
			familyNoticeVersionId: the version of the family notice to show and accept (POST /tutoring/family-notice/accept) before the hold is asked for again""")
	public record FamilyNoticeRequiredProblem(String type, String title, int status, String detail, String instance, String code, String requestId,
			UUID familyNoticeVersionId) {
	}

	@Schema(name = "TutoringLessonLearner", description = "The learner as the tutor sees them: first name, age band and grade only")
	public record LessonLearner(String firstName, AgeBand ageBand, LearnerModels.LevelRef grade, String gradeLabel) {
	}

	@Schema(name = "TutoringLessonCapabilities", description = "What the tutor may do now: join (from joinOpensAt to the end) and cancel (always, with a full refund to the family)")
	public record TutorCapabilities(boolean canJoin, Instant joinOpensAt, boolean canCancel) {
	}

	@Schema(name = "TutoringLesson", description = "A lesson as its tutor sees it (no booking adult, no surname, no school, no payment details)")
	public record TutorLessonView(UUID id, BookingStatus status, LessonLearner learner, UUID serviceId, String mediaFormat, Instant startsAt, Instant endsAt,
			String timeZone, int durationMinutes, long priceMinor, String currencyCode, CancellationView cancellation, TutorCapabilities capabilities,
			String reference) {
	}

	@Schema(name = "TutoringJoinTicket", description = """
			A seat in the lesson's online classroom: the provider's token (a credential: use it once, never store it), when it expires, an \\
			opaque room reference, the provider (which client kit to open) and the seat's role. Answered with Cache-Control: no-store. mediaFormat (VIDEO or AUDIO) is the lesson's format, so the client opens the right room. hostRef is the tutor's seat \
			reference, the opaque id the provider shows for the tutor (never a user id, not a credential): in a group class a learner's or observer's client shows and hears only the participant with this id""")
	public record JoinTicketView(String token, Instant expiresAt, String roomRef, String provider, String role, String mediaFormat, String hostRef) {

		@Override
		public String toString() {
			return "JoinTicketView[token=redacted, expiresAt=" + this.expiresAt + ", roomRef=" + this.roomRef + ", provider=" + this.provider + ", role="
					+ this.role + ", mediaFormat=" + this.mediaFormat + "]";
		}

	}

	// --- wallet ------------------------------------------------------------------------------------

	@Schema(name = "TutorWalletBalance", description = """
			One currency of a tutor's wallet, summed from the ledger: pending (completed lessons inside the dispute window), available \\
			(released earnings minus reversals and payouts), the platform's commission and the payouts so far""")
	public record WalletBalance(String currencyCode, long pendingMinor, long availableMinor, long commissionTotalMinor, long payoutsTotalMinor) {
	}

	@Schema(name = "TutorWallet", description = "The tutor's balances per currency (empty before the first completed lesson)")
	public record WalletView(List<WalletBalance> balances) {

		public WalletView {
			balances = List.copyOf(balances);
		}

	}

	@Schema(name = "TutorWalletEntry", description = """
			One ledger row: EARNING_PENDING (net of commission), COMMISSION (the platform's share, for the record), EARNING_RELEASED, REVERSAL \\
			(a refund after completion; fromReleased says whether it came out of the available balance), COMMISSION_REVERSAL. Amounts are positive. \\
			bookingId names an individual lesson; groupEnrolmentId and groupSessionId one enrolment's share of a group session (M47); \\
			payoutRequestId a PAYOUT (paid out) or PAYOUT_RETURNED (a transfer that came back) of a payout request (M49)""")
	public record WalletEntryView(UUID id, String entryType, long amountMinor, String currencyCode, Boolean fromReleased, UUID bookingId,
			UUID groupEnrolmentId, UUID groupSessionId, Instant createdAt, UUID payoutRequestId) {
	}

	// --- platform ----------------------------------------------------------------------------------

	@Schema(name = "TutoringPlatformBooking", description = """
			A booking for platform operations and finance: ids, times, money and states only (no names). tutorCancellations counts the lessons \\
			the tutor cancelled; dispute carries the note only in the single read; reference is the short readable code of the lesson (LSN-XXXX-XXXX); \\
			rescheduleCount is how many times operations moved the lesson to another start (at most five)""")
	public record PlatformBookingView(UUID id, BookingStatus status, UUID tutorId, UUID bookedBy, UUID learnerId, String mediaFormat, Instant startsAt,
			Instant endsAt, String timeZone, long priceMinor, String currencyCode, String countryCode, Integer commissionBps, UUID paymentId,
			String settlement, CancellationView cancellation, RefundView refund, PlatformDisputeView dispute, Long tutorCancellations, Instant createdAt,
			String reference, int rescheduleCount) {
	}

	@Schema(name = "TutoringPlatformDispute", description = "A dispute for platform operations; note only in the single read (and gone after its retention)")
	public record PlatformDisputeView(DisputeReason reasonCode, String note, String status, String outcome, String decisionReason, Instant openedAt,
			Instant decidedAt) {

		@Override
		public String toString() {
			return "PlatformDisputeView[reasonCode=" + this.reasonCode + ", note=redacted, status=" + this.status + "]";
		}

	}

	@Schema(name = "TutoringPlatformRefund", description = """
			A refund for platform finance: the booking (an individual lesson) or the group enrolment (and, for a session's share, the group \\
			session) it belongs to, the payment it returns, the amount, the state and its people (ids). reference is the short readable code of \
			the lesson (LSN-XXXX-XXXX) or the group enrolment (GRP-XXXX-XXXX) the refund belongs to. batchId (M47c) groups the rows of one \
			platform refund of several settled group sessions: for such a row secondPersonRequired compares the total of every finance refund \
			of settled sessions of the same payment (all batches, a sum that only grows), not one row, with tutoring.refund_second_approval_minor""")
	public record PlatformRefundView(UUID id, UUID bookingId, UUID groupEnrolmentId, UUID groupSessionId, UUID paymentId, UUID payerId, String providerCode,
			long amountMinor, String currencyCode, String reasonCode, RefundStatus status, UUID requestedBy, Instant requestedAt, UUID approvedBy,
			Instant approvedAt, UUID recordedBy, Instant recordedAt, String returnReference, boolean secondPersonRequired, String reference, UUID batchId) {
	}

}
