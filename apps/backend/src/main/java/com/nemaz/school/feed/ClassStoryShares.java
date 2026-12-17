package com.nemaz.school.feed;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/**
 * The feed's door for another module that wants something published to a <b>class story</b> (the class feed) on behalf of a
 * teacher (U-26: a portfolio item shared to the class). The other module owns the question "may this content be shared at
 * all" (who, which status, which audience, which consent of its own); the feed owns everything that happens to the post:
 * the same consent gate as for any post ({@code ConsentWithholding}, live on every read afterwards), the same visibility
 * predicate, feed-owned copies of the photos (the feed's media policy, never the source's), and the notification of families.
 * Nothing the source module wrote into a table is touched, and nothing here knows what the source is beyond its type and id.
 *
 * <p>
 * A shared post is an ordinary class post of the sharer (type ACHIEVEMENT) with two differences: its photos and tagged children
 * cannot be edited (the consent decision belongs to the source, so a changed set would be a second, silent decision), and the
 * source can <b>withdraw</b> it, which deletes the post and its copied photos at once (the source was archived, deleted, hidden
 * by a moderation case, narrowed or left by the child).
 */
public interface ClassStoryShares {

	/** The kinds of source the feed accepts (a check constraint of {@code posts.shared_from_type} lists the same). */
	String PORTFOLIO_ITEM = "PORTFOLIO_ITEM";

	/** May the user post to this class's feed now: the feed is on for the school, the class is not archived, the user is a poster of the class (not an assistant unless the school allows it) or a class manager. */
	boolean mayPost(CurrentUser user, UUID schoolId, UUID classId);

	/**
	 * Publishes the post at once and returns it. Authorizes the sharer as a poster of the class, copies the photos
	 * ({@code MediaService.copyImage}), tags the children, runs the feed's consent gate and publishes, in the caller's transaction.
	 *
	 * @throws com.nemaz.school.common.error.ApiException 403 {@code feed.access_denied} / {@code feed.feature_disabled}, 409
	 * {@code class.archived} / {@code feed.already_shared}, 400 {@code feed.tag_invalid} (a tagged child is not in the class),
	 * 422 {@code feed.media_consent_missing} (property {@code students}) or {@code feed.media_confirmation_required}
	 */
	Share share(CurrentUser sharer, ShareRequest request);

	/** The live shares (not deleted) of the given sources, by source id. */
	Map<UUID, Share> sharesOf(String sourceType, Collection<UUID> sourceIds);

	/** Every live share of this source type, for a sweep that re-checks them (ids only). */
	List<Share> liveShares(String sourceType);

	/**
	 * Withdraws the live shares of these sources: the post is deleted and its copied photos discarded (kept, like any delete,
	 * while a moderation case holds the post as evidence). Idempotent. Returns how many posts were withdrawn.
	 */
	int withdraw(String sourceType, Collection<UUID> sourceIds, String reason);

	/**
	 * What the source module asks to publish. {@code caption} becomes the post's text (plain text, may be null),
	 * {@code mediaIds} are READY images of the source (copied in order, at most ten), {@code studentIds} the children shown or
	 * about (all of them need MEDIA_PUBLICATION consent), {@code confirmedNoUnconsentedStudents} the sharer's statement that
	 * nobody without consent appears beyond them.
	 */
	record ShareRequest(String sourceType, UUID sourceId, UUID schoolId, UUID classId, String caption, List<UUID> mediaIds,
			List<UUID> studentIds, boolean confirmedNoUnconsentedStudents) {

		public ShareRequest {
			mediaIds = List.copyOf(mediaIds);
			studentIds = List.copyOf(studentIds);
		}

		@Override
		public String toString() {
			return "ShareRequest[source=" + this.sourceType + ", media=" + this.mediaIds.size() + ", tagged=" + this.studentIds.size() + "]";
		}

	}

	/** A live shared post: ids and the time only. */
	record Share(String sourceType, UUID sourceId, UUID schoolId, UUID classId, UUID postId, UUID sharedBy, Instant sharedAt) {
	}

}
