package com.nemaz.school.media;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/** What owning modules use: attach media to their objects, show summaries, release media. */
public interface MediaService {

	/** The summary of READY media, empty for unknown, not-ready or deleted media. */
	Optional<MediaSummary> summary(UUID mediaId);

	/** Summaries of the READY media among {@code ids}. */
	Map<UUID, MediaSummary> summaries(Collection<UUID> ids);

	/**
	 * Checks that {@code mediaId} may be attached as {@code purpose} media of {@code context} by
	 * {@code user}: it exists, is READY, has that purpose and context, and the user uploaded it
	 * or manages the context. Otherwise throws a 404, 409 or 400 {@code ApiException}.
	 */
	MediaInfo requireAttachable(UUID mediaId, MediaPurpose purpose, MediaContext context, CurrentUser user);

	/**
	 * Opens the original bytes of READY media of any kind (the roster import reads its upload this way). Not an
	 * access check: the caller has made it through {@link #requireAttachable}. Empty for unknown or not-ready media.
	 */
	Optional<MediaContent> content(UUID mediaId);

	/**
	 * Stores a document the <b>platform itself generated</b> from its own data (a report card or transcript, M41) as READY
	 * media. There is no upload and no malware scan, because no byte of it came from a client; it is therefore accepted for
	 * {@link MediaPurpose#REPORT} PDFs only (an {@link IllegalArgumentException} otherwise). Not an access check: the owning
	 * module decides who may create it, and its {@link MediaPurposePolicy} who may read it. Runs in the caller's transaction;
	 * the object is removed again when that transaction does not commit.
	 */
	UUID storeGenerated(GeneratedDocument document);

	/** What {@link #storeGenerated} writes; {@code filename} is the download name and must name no person. */
	record GeneratedDocument(MediaPurpose purpose, MediaContext context, UUID ownerId, String filename, String mimeType,
			byte[] content) {

		@Override
		public String toString() {
			return "GeneratedDocument[purpose=" + this.purpose + ", bytes=" + this.content.length + "]";
		}

	}

	/**
	 * Stores a file the platform generated from its own data in the background (a report export, U-34) as READY media of purpose
	 * {@link MediaPurpose#REPORT_EXPORT}, streaming it from {@code file} (nothing is held in memory; the caller deletes its temporary
	 * file). No upload and no malware scan: no byte of it came from a client. Not an access check. Runs in the caller's transaction;
	 * the object is removed again when that transaction does not commit. The context is the school (SCHOOL) or, for a platform
	 * report, the person who asked (USER).
	 */
	UUID storeGeneratedFile(GeneratedFile file);

	/** What {@link #storeGeneratedFile} writes; {@code filename} is the download name and must name no person. */
	record GeneratedFile(MediaPurpose purpose, MediaContext context, UUID ownerId, String filename, String mimeType,
			java.nio.file.Path path) {

		@Override
		public String toString() {
			return "GeneratedFile[purpose=" + this.purpose + "]";
		}

	}

	/**
	 * Copies a READY <b>image</b> into a new, independent media row of {@code purpose} in {@code context}, owned by
	 * {@code ownerId} (U-26: a portfolio photo shared to the class feed becomes a feed file, so the feed's own purpose policy,
	 * consent withholding and deletion apply to it and the original is never reachable through the new owner). The stored
	 * objects (the original and every rendition, already re-encoded without metadata) are copied inside the store: no byte
	 * travels through the API and nothing is re-scanned or re-processed. Not an access check: the caller has authorized both the
	 * source and the target. Runs in the caller's transaction; the copied objects are removed again when it does not commit.
	 * Only images: anything else (or media that is not READY) is a 409 {@code media.copy_not_supported}.
	 */
	UUID copyImage(UUID sourceMediaId, MediaPurpose purpose, MediaContext context, UUID ownerId);

	/**
	 * Deletes media that is no longer referenced (soft delete, then its objects are removed). Unknown ids are ignored, and so is
	 * media under {@code legal_hold} (it stays until the hold is lifted).
	 */
	void discard(UUID mediaId);

}
