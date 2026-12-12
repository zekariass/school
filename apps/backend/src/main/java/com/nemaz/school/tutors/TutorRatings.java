package com.nemaz.school.tutors;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The SPI through which the booking module (M50) tells the directory what families said about a tutor: the rating and the "recently
 * booked" count of cards and profiles, and the page of public reviews. The directory decides <b>who may see a tutor</b>; this decides
 * what may be shown <b>about</b> them: nothing at all while reviews are off in the country, and a rating and the reviews only at or above
 * the platform's minimum number of published reviews (so one family cannot be picked out). Nothing here is used to order a search: the
 * order of the directory never reads a rating (see the tutors README). With no bean nothing is shown.
 */
public interface TutorRatings {

	/** The average (one decimal) and the number of the published reviews of a tutor. */
	record Rating(double average, int count) {
	}

	/** What a card or a profile shows: either part is null when it is not shown (off, or below its minimum). */
	record Summary(Rating rating, Integer recentlyBooked) {
	}

	/** The tutor's one public reply to a review. */
	record Reply(String body, Instant at) {

		@Override
		public String toString() {
			return "Reply[text=redacted]";
		}

	}

	/**
	 * A published review as the public reads it: the author's role label (PARENT or LEARNER), the learner's curriculum level (or, without one,
	 * age band) and the subject of the lesson, the rating and the words. Never a name, an id of the author or the booking.
	 */
	record Review(UUID id, String authorRole, String ageBand, Map<String, String> grade, String subject, int rating, String body,
			Instant createdAt, boolean edited, Reply reply) {

		@Override
		public String toString() {
			return "Review[id=" + this.id + ", text=redacted]";
		}

	}

	/** One page of reviews, newest first, and the cursor of the next page (null at the end). */
	record ReviewPage(List<Review> items, String nextCursor) {

		public ReviewPage {
			items = List.copyOf(items);
		}

	}

	/** Per tutor, what to show now in the country; tutors with nothing to show are absent. */
	Map<UUID, Summary> summaries(Collection<UUID> tutorIds, String countryCode);

	/** The published reviews of a tutor for a visitor of the country; an empty page while reviews are off or below the minimum. */
	ReviewPage reviews(UUID tutorId, String countryCode, String cursor, Integer limit);

}
