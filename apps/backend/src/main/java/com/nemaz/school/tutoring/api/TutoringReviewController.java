package com.nemaz.school.tutoring.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutoring.application.ReviewModels.OwnReview;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewCreateRequest;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewEditRequest;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewReplyRequest;
import com.nemaz.school.tutoring.application.ReviewModels.TutorReviewView;
import com.nemaz.school.tutoring.application.ReviewModels.TutorReviewsView;
import com.nemaz.school.tutoring.application.LessonReviewService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reviews of tutors (M50): the paying adult writes, edits once and withdraws; the tutor reads their own reviews and gives one reply. The public
 * list of a tutor's reviews is the directory's ({@code GET /tutor-directory/tutors/{id}/reviews}). A student's or managed account is 404
 * {@code tutoring.not_found} everywhere; a booking, an enrolment or a review of somebody else is 404.
 */
@RestController
@RequestMapping("/api/v1/tutoring")
@Tag(name = "tutoring")
public class TutoringReviewController {

	private final LessonReviewService reviews;

	TutoringReviewController(LessonReviewService reviews) {
		this.reviews = reviews;
	}

	@PostMapping("/bookings/{bookingId}/review")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutoringBookingReview", summary = """
			Review a completed lesson the caller booked and paid (a rating from 1 to 5 and optional words). Once per lesson, within \
			tutoring.review_window_days of its completion. 403 tutoring.review_disabled (reviews off in the country), tutoring.not_available; 404 \
			tutoring.booking_not_found; 409 tutoring.review_not_eligible (not completed, or the caller is the tutor), tutoring.review_window_closed, \
			tutoring.review_exists""")
	public OwnReview reviewBooking(@PathVariable UUID bookingId, @Valid @RequestBody ReviewCreateRequest request) {
		return this.reviews.createForBooking(CurrentUser.require(), bookingId, request);
	}

	@PostMapping("/group-enrolments/{enrolmentId}/review")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutoringGroupEnrolmentReview", summary = """
			Review a completed group class the caller enrolled in and paid (the weekly time completed and at least one session they paid for was \
			held). Same rules and errors as for a lesson; 404 tutoring.group_enrolment_not_found""")
	public OwnReview reviewEnrolment(@PathVariable UUID enrolmentId, @Valid @RequestBody ReviewCreateRequest request) {
		return this.reviews.createForEnrolment(CurrentUser.require(), enrolmentId, request);
	}

	@PatchMapping("/reviews/{reviewId}")
	@Operation(operationId = "editTutoringReview", summary = """
			The author's one edit of their review (rating and/or words), while the window is open and the tutor has not replied. 404 \
			tutoring.review_not_found (also for somebody else's); 409 tutoring.review_locked (edited already, replied, hidden or withdrawn), \
			tutoring.review_window_closed""")
	public OwnReview edit(@PathVariable UUID reviewId, @Valid @RequestBody ReviewEditRequest request) {
		return this.reviews.edit(CurrentUser.require(), reviewId, request);
	}

	@DeleteMapping("/reviews/{reviewId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "withdrawTutoringReview", summary = """
			The author takes their review back: the words and the reply are removed and the review is no longer counted; the lesson's place stays \
			used (no second review). 409 tutoring.review_locked while a moderation case holds it""")
	public void withdraw(@PathVariable UUID reviewId) {
		this.reviews.withdraw(CurrentUser.require(), reviewId);
	}

	@GetMapping("/teaching/reviews")
	@Operation(operationId = "listTutorOwnReviews", summary = """
			The caller's own reviews as a tutor, newest first (keyset paging), with the summary (count, average, the minimum before families see \
			them and whether they are shown now). Role label, grade or age band, subject, rating, words and reply only: never who wrote it. 404 \
			tutor.profile_not_found without a tutor profile""")
	public TutorReviewsView tutorReviews(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.reviews.tutorList(CurrentUser.require(), cursor, limit);
	}

	@PostMapping("/teaching/reviews/{reviewId}/reply")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "replyToTutorReview", summary = """
			The tutor's one public reply to a published review of theirs (plain text, at most 1000 characters; it is shown with the review and the \
			author is told, generically). 404 tutoring.review_not_found; 409 tutoring.review_reply_exists; 403 tutoring.review_disabled""")
	public TutorReviewView reply(@PathVariable UUID reviewId, @Valid @RequestBody ReviewReplyRequest request) {
		return this.reviews.reply(CurrentUser.require(), reviewId, request);
	}

}
