package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Requests and answers of the reviews of tutors (M50). The words of a review are plain text; request records with text override
 * {@code toString} so that they never reach a log. No answer carries a name, a surname, a contact or the id of the other side.
 */
public final class ReviewModels {

	private ReviewModels() {
	}

	@Schema(name = "TutoringReviewAuthorRole", description = "The only label of the author: PARENT (the adult booked for a child) or LEARNER (the adult learned themself)")
	public enum AuthorRole {

		PARENT, LEARNER

	}

	@Schema(name = "TutoringReviewStatus", description = "PUBLISHED, HIDDEN_BY_MODERATION (a moderation case hid it; only its author still reads it) or WITHDRAWN (its author took it back)")
	public enum ReviewStatus {

		PUBLISHED, HIDDEN_BY_MODERATION, WITHDRAWN

	}

	@Schema(name = "TutoringReviewCreateRequest", description = "A rating from 1 to 5 and, optionally, words (plain text, at most 1000 characters)")
	public record ReviewCreateRequest(@NotNull(message = "validation.required") @Min(1) @Max(5) Integer rating,
			@Schema(maxLength = 1000, description = "At most 1000 characters (counted as people count them, code points)") String text) {

		@Override
		public String toString() {
			return "ReviewCreateRequest[rating=" + this.rating + ", text=redacted]";
		}

	}

	@Schema(name = "TutoringReviewEditRequest", description = """
			The one edit of a review (while its window is open and the tutor has not replied): a new rating and/or new words; clearText removes the \\
			words. At least one field""")
	public record ReviewEditRequest(@Min(1) @Max(5) Integer rating, @Schema(maxLength = 1000) String text, Boolean clearText) {

		@Override
		public String toString() {
			return "ReviewEditRequest[rating=" + this.rating + ", text=redacted]";
		}

	}

	@Schema(name = "TutoringReviewReplyRequest", description = "The tutor's one public reply (plain text, 1 to 1000 characters)")
	public record ReviewReplyRequest(@NotNull(message = "validation.required") @Schema(minLength = 1, maxLength = 1000) String text) {

		@Override
		public String toString() {
			return "ReviewReplyRequest[text=redacted]";
		}

	}

	@Schema(name = "TutoringReviewReply", description = "The tutor's one reply")
	public record ReplyView(String body, Instant at) {

		@Override
		public String toString() {
			return "ReplyView[text=redacted]";
		}

	}

	@Schema(name = "TutoringOwnReview", description = """
			The caller's own review of a lesson or class: rating, words (null once withdrawn), status, when it was written and edited, whether it may \\
			still be edited (once, until editableUntil, and not after the tutor replied) and the tutor's reply""")
	public record OwnReview(UUID id, int rating, String text, ReviewStatus status, Instant createdAt, Instant editedAt, boolean canEdit, Instant editableUntil,
			boolean canWithdraw, ReplyView reply) {

		@Override
		public String toString() {
			return "OwnReview[id=" + this.id + ", text=redacted]";
		}

	}

	@Schema(name = "TutoringReviewState", description = """
			On a lesson or a class enrolment of the caller, while reviews are on in the country (absent otherwise): canReview says the caller may \\
			write one now (the lesson or class is completed, the window is open and there is none yet), reviewUntil is where that window ends and \\
			review is what the caller wrote""")
	public record ReviewState(boolean canReview, Instant reviewUntil, OwnReview review) {
	}

	@Schema(name = "TutoringTutorReview", description = """
			A review as the tutor reads it: the author's role label, the learner's curriculum level or age band, the subject, the rating, the words and the \\
			tutor's reply. Never a name, an id of the author or of the lesson. canReply says no reply was given yet""")
	public record TutorReviewView(UUID id, int rating, String text, AuthorRole authorRole, String ageBand, Map<String, String> grade,
			String subject, Instant createdAt, boolean edited, ReplyView reply, boolean canReply) {

		@Override
		public String toString() {
			return "TutorReviewView[id=" + this.id + ", text=redacted]";
		}

	}

	@Schema(name = "TutoringReviewSummary", description = """
			The tutor's rating as families see it: the number of different adults who reviewed and the mean of each adult's own mean (one family \\
			counts once), the platform's minimum number of adults before anything is shown, and whether it is shown now. Until the minimum is met \\
			the tutor sees no review and no count (count is 0 and the list empty): reviews written before become visible together""")
	public record ReviewSummary(int count, Double average, int publicMinimum, boolean shownPublicly, boolean reviewsEnabled) {
	}

	@Schema(name = "TutoringTutorReviews", description = "One page of the tutor's own reviews, newest first, with the summary")
	public record TutorReviewsView(ReviewSummary summary, List<TutorReviewView> items, String nextCursor) {

		public TutorReviewsView {
			items = List.copyOf(items);
		}

	}

}
