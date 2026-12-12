package com.nemaz.school.tutoring.api;

import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;
import com.nemaz.school.tutoring.application.BookingModels.DisputeDecisionRequest;
import com.nemaz.school.tutoring.application.BookingModels.PlatformCancelRequest;
import com.nemaz.school.tutoring.application.BookingModels.PlatformBookingView;
import com.nemaz.school.tutoring.application.BookingModels.PlatformRefundRequest;
import com.nemaz.school.tutoring.application.BookingModels.PlatformRefundView;
import com.nemaz.school.tutoring.application.BookingModels.PlatformRescheduleRequest;
import com.nemaz.school.tutoring.application.BookingModels.RefundRecordRequest;
import com.nemaz.school.tutoring.application.BookingModels.RefundStatus;
import com.nemaz.school.tutoring.application.PlatformLessons;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The platform's side of individual lessons (M46): operations ({@code platform.tutoring.manage}) read bookings, cancel or refund one with
 * a reason code and decide disputes; finance ({@code platform.tutoring.finance}) approves refunds and records the return made outside the
 * system. Both permissions at platform scope only (platform administrators); everybody else is 403.
 */
@RestController
@RequestMapping("/api/v1/platform/tutoring")
@Tag(name = "tutoring")
public class PlatformTutoringController {

	private static final String MANAGE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_MANAGE + "')";

	private static final String FINANCE = "@authz.platform('" + Permissions.PLATFORM_TUTORING_FINANCE + "')";

	private final PlatformLessons lessons;

	PlatformTutoringController(PlatformLessons lessons) {
		this.lessons = lessons;
	}

	@GetMapping("/bookings")
	@PreAuthorize(MANAGE + " or " + FINANCE)
	@Operation(operationId = "listPlatformTutoringBookings", summary = """
			Bookings by status, tutor, booking adult, who cancelled (FAMILY, TUTOR, PLATFORM) and start range; ids, times, money and states \\
			only (no names); latest start first, keyset paging""")
	public CursorPage<PlatformBookingView> list(@RequestParam(required = false) BookingStatus status, @RequestParam(required = false) UUID tutorId,
			@RequestParam(required = false) UUID bookedBy, @RequestParam(required = false) CancelledBy cancelledBy,
			@RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.lessons.list(status, tutorId, bookedBy, (cancelledBy == null) ? null : cancelledBy.name(), from, to, cursor, limit);
	}

	@GetMapping("/bookings/{bookingId}")
	@PreAuthorize(MANAGE + " or " + FINANCE)
	@Operation(operationId = "getPlatformTutoringBooking", summary = """
			One booking with its dispute note (the family's words; audited, rate limited) and the number of lessons the tutor cancelled""")
	public PlatformBookingView get(@PathVariable UUID bookingId) {
		return this.lessons.get(CurrentUser.require(), bookingId);
	}

	@PostMapping("/bookings/{bookingId}/cancel")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "cancelPlatformTutoringBooking", summary = "Cancel a paid lesson that has not ended, with a reason code: a full refund. 409 tutoring.invalid_state")
	public PlatformBookingView cancel(@PathVariable UUID bookingId, @Valid @RequestBody PlatformCancelRequest request) {
		return this.lessons.cancel(CurrentUser.require(), bookingId, request.reason());
	}

	@PostMapping("/bookings/{bookingId}/reschedule")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "reschedulePlatformTutoringBooking", summary = """
			Move a CONFIRMED lesson that has not started to another start of the same length that the tutor's availability offers, with a \\
			reason code. No money changes. 409 tutoring.invalid_state, tutoring.own_lesson, tutoring.reschedule_started, tutoring.reschedule_limit, \\
			tutoring.slot_taken, tutoring.learner_busy; 422 tutoring.reschedule_length_differs, tutoring.slot_not_offered, tutoring.reschedule_same_time""")
	public PlatformBookingView reschedule(@PathVariable UUID bookingId, @Valid @RequestBody PlatformRescheduleRequest request) {
		return this.lessons.reschedule(CurrentUser.require(), bookingId, request.startsAt(), request.durationMinutes(), request.reasonCode());
	}

	@PostMapping("/bookings/{bookingId}/refund")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "refundPlatformTutoringBooking", summary = """
			Refund a COMPLETED lesson with a reason code: the tutor's earning and the commission are reversed (from the available balance when \\
			already released). 409 tutoring.invalid_state""")
	public PlatformBookingView refund(@PathVariable UUID bookingId, @Valid @RequestBody PlatformRefundRequest request) {
		return this.lessons.refundCompleted(CurrentUser.require(), bookingId, request.reasonCode().name());
	}

	@PostMapping("/bookings/{bookingId}/dispute-decision")
	@PreAuthorize(MANAGE)
	@Operation(operationId = "decidePlatformTutoringDispute", summary = """
			Decide a dispute: COMPLETED (the tutor is paid after the hold) or REFUNDED (a full refund; the earning is reversed), with a reason \\
			code. 409 tutoring.invalid_state when the booking is not DISPUTED""")
	public PlatformBookingView decide(@PathVariable UUID bookingId, @Valid @RequestBody DisputeDecisionRequest request) {
		return this.lessons.decideDispute(CurrentUser.require(), bookingId, request.outcome(), request.reasonCode().name());
	}

	@GetMapping("/refunds")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "listPlatformTutoringRefunds", summary = "Refunds by status (REQUESTED, APPROVED, RECORDED), oldest first, keyset paging")
	public CursorPage<PlatformRefundView> refunds(@RequestParam(required = false) RefundStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.lessons.refunds(status, cursor, limit);
	}

	@PostMapping("/refunds/{refundId}/approve")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "approvePlatformTutoringRefund", summary = """
			Approve a REQUESTED refund. 409 tutoring.refund_invalid_state, tutoring.refund_own (a refund of a lesson the caller booked, paid or \\
			taught)""")
	public PlatformRefundView approve(@PathVariable UUID refundId) {
		return this.lessons.approve(CurrentUser.require(), refundId);
	}

	@PostMapping("/refunds/{refundId}/record")
	@PreAuthorize(FINANCE)
	@Operation(operationId = "recordPlatformTutoringRefund", summary = """
			Record the return of an APPROVED refund made outside the system, with its reference. Above tutoring.refund_second_approval_minor a \\
			finance person other than the approver records it (409 tutoring.refund_second_person). The family is told; a cancelled booking \\
			becomes REFUNDED""")
	public PlatformRefundView record(@PathVariable UUID refundId, @Valid @RequestBody RefundRecordRequest request) {
		return this.lessons.record(CurrentUser.require(), refundId, request.returnReference());
	}

	/** Who cancelled a booking. */
	@io.swagger.v3.oas.annotations.media.Schema(name = "TutoringCancelledBy")
	public enum CancelledBy {

		FAMILY, TUTOR, PLATFORM

	}

}
