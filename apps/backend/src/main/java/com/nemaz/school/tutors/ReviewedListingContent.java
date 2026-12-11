package com.nemaz.school.tutors;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The SPI through which another module adds words and pictures of a tutor to the <b>listing review</b> (M47: the titles, descriptions and
 * images of group classes). The reviewers' queue shows what every bean answers beside the bio and the services' words; the listing decision
 * then tells every bean, in the reviewer's transaction, that what the tutor submitted was approved or rejected. A decision always names the
 * revision the reviewer read (a change meanwhile raises it through {@link GroupClassOffering#reviewedContentChanged}), so a bean never
 * approves something the reviewer did not see.
 */
public interface ReviewedListingContent {

	/**
	 * One piece of reviewed content.
	 *
	 * @param kind what it is (upper case, e.g. {@code GROUP_CLASS})
	 * @param id its id
	 * @param title its title (plain text)
	 * @param text its longer words (plain text), or null
	 * @param mediaId its picture (a media id the reviewer may read), or null
	 */
	record Item(String kind, UUID id, String title, String text, UUID mediaId) {
	}

	/** What the tutor submitted and is waiting for the review (shown in the queue). */
	List<Item> pending(UUID tutorId);

	/** The reviewer approved the listing: what was pending is public now. */
	void approved(UUID tutorId, Instant at);

	/** The reviewer rejected the listing: what was pending goes back to the tutor's drafts. */
	void rejected(UUID tutorId, Instant at);

}
