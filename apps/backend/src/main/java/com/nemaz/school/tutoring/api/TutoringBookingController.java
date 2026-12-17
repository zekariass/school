package com.nemaz.school.tutoring.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutoring.application.BookingModels.BookingCreateRequest;
import com.nemaz.school.tutoring.application.BookingModels.BookingHeldView;
import com.nemaz.school.tutoring.application.BookingModels.FamilyCancelRequest;
import com.nemaz.school.tutoring.application.BookingModels.FamilyNoticeRequiredProblem;
import com.nemaz.school.tutoring.application.BookingModels.LessonReceiptView;
import com.nemaz.school.tutoring.application.BookingModels.TutorCancelRequest;
import com.nemaz.school.tutoring.application.BookingModels.DisputeRequest;
import com.nemaz.school.tutoring.application.BookingModels.FamilyBookingView;
import com.nemaz.school.tutoring.application.BookingModels.JoinRequest;
import com.nemaz.school.tutoring.application.BookingModels.JoinTicketView;
import com.nemaz.school.tutoring.application.BookingModels.TutorLessonView;
import com.nemaz.school.tutoring.application.BookingModels.WalletEntryView;
import com.nemaz.school.tutoring.application.BookingModels.WalletView;
import com.nemaz.school.tutoring.application.BookingModels.FamilyNoticeAcceptRequest;
import com.nemaz.school.tutoring.application.BookingModels.FamilyNoticeView;
import com.nemaz.school.tutoring.application.BookingService;
import com.nemaz.school.tutoring.application.FamilyNotice;
import com.nemaz.school.tutoring.application.TutorWallet;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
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
 * Individual online lessons (M46): the booking adult's holds, bookings, cancellations, joins and disputes, and the tutor's lessons and
 * wallet. A student's or managed account is 404 {@code tutoring.not_found} everywhere; a booking the caller is not part of is 404
 * {@code tutoring.booking_not_found}; a tutor endpoint without a tutor profile is 404 {@code tutor.profile_not_found}.
 */
@RestController
@RequestMapping("/api/v1/tutoring")
@Tag(name = "tutoring")
public class TutoringBookingController {

	private final BookingService bookings;

	private final TutorWallet wallet;

	private final FamilyNotice notice;

	TutoringBookingController(BookingService bookings, TutorWallet wallet, FamilyNotice notice) {
		this.bookings = bookings;
		this.wallet = wallet;
		this.notice = notice;
	}

	// --- the family notice of online lessons ---------------------------------------------------------

	@GetMapping("/family-notice")
	@Operation(operationId = "getTutoringFamilyNotice", summary = """
			The notice a booking adult accepts before an online lesson is held (the lesson's audio and video pass through a third-party \
			provider): the current version of the caller's country in their language, and whether they accepted a version in force. 404 \
			tutoring.family_notice_missing when the country has none""")
	public FamilyNoticeView familyNotice() {
		return this.notice.get(CurrentUser.require());
	}

	@PostMapping("/family-notice/accept")
	@Operation(operationId = "acceptTutoringFamilyNotice", summary = """
			Accept the current version of the family notice (409 consent.version_outdated for any other version). Idempotent per version""")
	public FamilyNoticeView acceptFamilyNotice(@Valid @RequestBody FamilyNoticeAcceptRequest request) {
		return this.notice.accept(CurrentUser.require(), request.versionId());
	}

	// --- the family ----------------------------------------------------------------------------------

	@PostMapping("/bookings")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@ApiResponse(responseCode = "409", description = "tutoring.family_notice_required (with familyNoticeVersionId), tutoring.slot_taken, tutoring.learner_busy, "
			+ "tutoring.too_many_holds or tutoring.payments_disabled",
			content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = FamilyNoticeRequiredProblem.class)))
	@Operation(operationId = "createTutoringBooking", summary = """
			Hold a lesson for one of the caller's learners while they pay (tutoring.hold_minutes). Verified adults only (403 tutoring.not_available, \\
			tutoring.disabled); 409 tutoring.family_notice_required (with familyNoticeVersionId: accept it with POST \\
			/tutoring/family-notice/accept first); 404 tutoring.learner_not_found / tutor.service_not_found; 409 tutoring.payments_disabled, tutoring.slot_taken (the \\
			tutor's time is held or booked), tutoring.learner_busy (the learner has a lesson then), tutoring.too_many_holds; 422 \\
			tutoring.slot_not_offered (not a start the service's slots offer), tutoring.learner_not_eligible (the minors rule or the service's \\
			age groups), tutoring.service_not_bookable; 429 tutoring.rate_limited. Then pay with POST /payments {payableType: TUTORING_BOOKING, \\
			payableId}. Idempotent by Idempotency-Key (the answer carries ids, times and the price only)""")
	public BookingHeldView hold(@Valid @RequestBody BookingCreateRequest request) {
		return this.bookings.hold(CurrentUser.require(), request);
	}

	@GetMapping("/bookings")
	@Operation(operationId = "listTutoringBookings", summary = """
			The caller's lessons: scope UPCOMING (held, paid or running; soonest first) or PAST (everything else; latest first), optionally of \\
			one learner. Keyset paging""")
	public CursorPage<FamilyBookingView> list(@RequestParam(defaultValue = "UPCOMING") Scope scope, @RequestParam(required = false) UUID learnerId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.bookings.familyList(CurrentUser.require(), scope == Scope.UPCOMING, learnerId, cursor, limit);
	}

	@GetMapping("/bookings/{bookingId}")
	@Operation(operationId = "getTutoringBooking", summary = "One of the caller's lessons with what they may do now. 404 tutoring.booking_not_found for anybody else's")
	public FamilyBookingView get(@PathVariable UUID bookingId) {
		return this.bookings.familyGet(CurrentUser.require(), bookingId);
	}

	@GetMapping("/bookings/{bookingId}/receipt")
	@Operation(operationId = "getTutoringBookingReceipt", summary = """
			The receipt of a lesson the caller paid: the lesson, the amount, when it was paid and the provider's code and reference. Only the \
			booking adult reads it; 404 tutoring.booking_not_found for anybody else's booking and tutoring.receipt_not_found while nothing was \
			paid (a hold, a hold that ran out)""")
	public LessonReceiptView receipt(@PathVariable UUID bookingId) {
		return this.bookings.receipt(CurrentUser.require(), bookingId);
	}

	@PostMapping("/bookings/{bookingId}/cancel")
	@Operation(operationId = "cancelTutoringBooking", summary = """
			The booking adult cancels a paid lesson until tutoring.cancel_free_hours before the start, with a family's reason code: a full \\
			refund, returned by platform finance. 409 tutoring.cancel_window_passed later, tutoring.invalid_state for a lesson that is not paid \\
			or is over; 400 tutoring.cancel_reason_invalid for a code that is not a family's""")
	public FamilyBookingView cancel(@PathVariable UUID bookingId, @Valid @RequestBody FamilyCancelRequest request) {
		return this.bookings.cancel(CurrentUser.require(), bookingId, request.reason());
	}

	@PostMapping("/bookings/{bookingId}/join")
	@Operation(operationId = "joinTutoringBooking", summary = """
			A seat in the lesson's online classroom: the tutor as host, the booking adult as the learner's seat (named with the learner's first \\
			name) or, with observe=true, as an observer. From classroom.join_opens_minutes before the start to the end (409 classroom.join_not_open \\
			/ classroom.join_closed); 409 tutoring.not_joinable, tutoring.learner_unavailable; 503 classroom.unavailable. The token is a credential: \\
			answered with Cache-Control: no-store, never stored. Not idempotent""")
	public ResponseEntity<JoinTicketView> join(@PathVariable UUID bookingId, @RequestBody(required = false) JoinRequest request) {
		boolean observe = request != null && Boolean.TRUE.equals(request.observe());
		JoinTicketView ticket = this.bookings.join(CurrentUser.require(), bookingId, observe);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ticket);
	}

	@PostMapping("/bookings/{bookingId}/dispute")
	@Operation(operationId = "disputeTutoringBooking", summary = """
			The booking adult disputes a completed lesson before its earnings are released (a reason code and an optional note of at most \\
			1,000 characters, read by platform operations only). 409 tutoring.not_disputable, tutoring.already_disputed, \\
			tutoring.dispute_window_passed; 400 tutoring.dispute_invalid. Not idempotent (a repeat is 409)""")
	public FamilyBookingView dispute(@PathVariable UUID bookingId, @Valid @RequestBody DisputeRequest request) {
		return this.bookings.dispute(CurrentUser.require(), bookingId, request);
	}

	// --- the tutor -----------------------------------------------------------------------------------

	@GetMapping("/lessons")
	@Operation(operationId = "listTutoringLessons", summary = """
			The tutor's paid lessons: scope UPCOMING (paid or running) or PAST. The learner by first name, age band and grade only. 404 \\
			tutor.profile_not_found without a tutor profile""")
	public CursorPage<TutorLessonView> lessons(@RequestParam(defaultValue = "UPCOMING") Scope scope, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.bookings.tutorList(CurrentUser.require(), scope == Scope.UPCOMING, cursor, limit);
	}

	@PostMapping("/lessons/{bookingId}/cancel")
	@Operation(operationId = "cancelTutoringLesson", summary = """
			The tutor cancels a paid lesson, running or not, at any time, with a tutor's reason code: a full refund to the family, counted on \\
			the tutor. Answers the tutor's view. 409 tutoring.invalid_state; 400 tutoring.cancel_reason_invalid""")
	public TutorLessonView cancelLesson(@PathVariable UUID bookingId, @Valid @RequestBody TutorCancelRequest request) {
		return this.bookings.cancelAsTutor(CurrentUser.require(), bookingId, request.reason());
	}

	@GetMapping("/lessons/{bookingId}")
	@Operation(operationId = "getTutoringLesson", summary = "One of the tutor's paid lessons. 404 tutoring.booking_not_found for anybody else's")
	public TutorLessonView lesson(@PathVariable UUID bookingId) {
		return this.bookings.tutorGet(CurrentUser.require(), bookingId);
	}

	@GetMapping("/wallet")
	@Operation(operationId = "getTutorWallet", summary = """
			The tutor's balances per currency, summed from the ledger: pending (inside the dispute window), available, the platform's \\
			commission and payouts so far. 404 tutor.profile_not_found without a tutor profile""")
	public WalletView wallet() {
		return this.wallet.wallet(CurrentUser.require());
	}

	@GetMapping("/wallet/entries")
	@Operation(operationId = "listTutorWalletEntries", summary = "The tutor's ledger, newest first (keyset paging)")
	public CursorPage<WalletEntryView> entries(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.wallet.entries(CurrentUser.require(), cursor, limit);
	}

	/** Which lessons a list shows. */
	@io.swagger.v3.oas.annotations.media.Schema(name = "TutoringListScope")
	public enum Scope {

		UPCOMING, PAST

	}

}
