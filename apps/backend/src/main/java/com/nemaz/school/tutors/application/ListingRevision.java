package com.nemaz.school.tutors.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The two ways a tutor's change reaches the listing, in one place.
 * <ul>
 * <li>{@link #textChanged}: the change is words that families will read and a reviewer has to see (headline, bio, photo and, from
 * M26, the subject names and the neighbourhood names): the listing's content revision goes up, and a LISTED listing goes back to
 * PENDING_REVIEW (a decision must name the revision it read). The caller holds the profile's row lock.</li>
 * <li>{@link #touched}: a change of something that is not free text (rate, delivery, levels, availability, areas): only the
 * activity time moves; the directory orders by its week.</li>
 * </ul>
 */
@Component
class ListingRevision {

	private final JdbcClient jdbc;

	private final ListingEvents events;

	ListingRevision(JdbcClient jdbc, ListingEvents events) {
		this.jdbc = jdbc;
		this.events = events;
	}

	void textChanged(UUID tutorId, Instant now) {
		boolean listed = this.jdbc.sql("select listing_status = 'LISTED' from tutor_profiles where user_id = :id")
			.param("id", tutorId)
			.query(Boolean.class)
			.optional()
			.orElse(false);
		this.jdbc.sql("""
				update tutor_profiles set listing_content_rev = listing_content_rev + 1,
				       listing_submitted_at = case when listing_status = 'LISTED' then :now else listing_submitted_at end,
				       listing_status = case when listing_status = 'LISTED' then 'PENDING_REVIEW' else listing_status end,
				       last_active_at = :now, updated_at = :now, version = version + 1
				 where user_id = :id""")
			.param("now", Timestamp.from(now))
			.param("id", tutorId)
			.update();
		if (listed) {
			this.events.changed(tutorId, com.nemaz.school.tutors.TutorListingChanged.Reason.LISTING_CHANGED_FOR_REVIEW);
		}
	}

	void touched(UUID tutorId, Instant now) {
		this.jdbc.sql("update tutor_profiles set last_active_at = :now, updated_at = :now, version = version + 1 where user_id = :id")
			.param("now", Timestamp.from(now))
			.param("id", tutorId)
			.update();
	}

}
