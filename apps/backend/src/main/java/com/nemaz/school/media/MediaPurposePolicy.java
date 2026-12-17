package com.nemaz.school.media;

import com.nemaz.school.common.security.CurrentUser;

/**
 * Who may create and read media of one {@link MediaPurpose} (R-30: access derives from the
 * owning object, there is no ACL table). The module that owns the object implements it as a
 * Spring bean, so the media module depends on no business module. Implementations must deny
 * by default and must not reveal whether a context exists.
 */
public interface MediaPurposePolicy {

	MediaPurpose purpose();

	/**
	 * Whether clients upload media of this purpose at all. A purpose whose files the platform only writes itself
	 * ({@link MediaService#storeGenerated}) answers no: an upload request is refused like an unsupported purpose
	 * ({@code media.purpose_not_supported}) and the purpose is not listed by {@code GET /media/policies}; the policy
	 * still decides who reads.
	 */
	default boolean acceptsUploads() {
		return true;
	}

	/** May {@code user} upload media of this purpose to {@code context}? */
	boolean canCreate(CurrentUser user, MediaContext context);

	/** May {@code user} read this READY media (its signed URLs)? The owner may always read it. */
	boolean canRead(CurrentUser user, MediaInfo media);

	/**
	 * A narrowing hook, asked <em>after</em> the read itself was allowed (uploader, manager or {@link #canRead}): may {@code user}
	 * get a signed link to the <em>original</em> of this READY media (a document or an audio file; an image original is never
	 * signed)? The default is yes. A purpose whose owner may allow viewing renditions (previews, image variants) but not the file
	 * itself, like a library resource whose licence forbids copies, answers no (403 {@code media.original_not_allowed}).
	 */
	default boolean canReadOriginal(CurrentUser user, MediaInfo media) {
		return true;
	}

	/**
	 * May {@code user} delete or attach this media? The default is the uploader, or anyone who
	 * may create media in the same context (the administrators of the owning object).
	 */
	default boolean canManage(CurrentUser user, MediaInfo media) {
		return media.ownerId().equals(user.userId()) || canCreate(user, media.context());
	}

	/**
	 * The school that owns the context, recorded on the media row ({@code media.school_id}). The default knows only
	 * SCHOOL contexts; a policy whose contexts belong to a school through another object (a class) overrides it.
	 */
	default java.util.UUID schoolOf(MediaContext context) {
		return (context.type() == ContextType.SCHOOL) ? context.id() : null;
	}

	/**
	 * Whether the uploader may read their own media whatever the policy says. The default is yes (an avatar, a post
	 * photo before it is published). Purposes whose media becomes part of a private conversation answer no once it is
	 * attached: reading then follows {@link #canRead} like for everybody, so a person who lost access to the
	 * conversation loses the picture they sent too.
	 */
	default boolean ownerAlwaysReads(MediaInfo media) {
		return true;
	}

	/**
	 * Whether the answer of {@code GET /media/{id}/url} may be kept by the browser for a few minutes. The default is yes; a purpose
	 * whose files are private to one person (a generated report, U-34) answers no and gets {@code Cache-Control: no-store}.
	 */
	default boolean cacheSignedUrls() {
		return true;
	}

	/**
	 * The longest life of a signed read link of this purpose, or {@code null} for the platform's {@code readUrlTtl}. A shorter value
	 * wins; a longer one never does.
	 */
	default java.time.Duration signedUrlLifetime() {
		return null;
	}

	/** Whether each signed-URL read is written to the audit log (sensitive purposes). */
	default boolean auditReads() {
		return false;
	}

}
