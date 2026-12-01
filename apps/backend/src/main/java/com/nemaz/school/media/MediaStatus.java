package com.nemaz.school.media;

/** Lifecycle of a media row. */
public enum MediaStatus {

	/** The upload URL was issued; the client has not completed yet. */
	PENDING_UPLOAD,
	/** The object exists and passed the size, type and magic-byte checks; processing is queued. */
	UPLOADED,
	/**
	 * A document (anything that is not an image) is being checked for malware, or waits for its next attempt (U-11). It cannot be
	 * read or attached until the scanner has said it is clean: a scanner that is down or slow leaves the file here, then it is quarantined.
	 */
	SCANNING,
	PROCESSING,
	/** Processed (and, for documents, scanned clean): it can be attached and read. */
	READY,
	/** Processing failed for a permanent reason (unreadable or unsupported content). */
	FAILED,
	/**
	 * Never deliverable to anyone: the content did not match what the client declared (the object was deleted), the malware scan
	 * found something, or the file could not be scanned in time (fail closed).
	 */
	QUARANTINED,
	/** Soft-deleted; objects are removed. */
	DELETED

}
