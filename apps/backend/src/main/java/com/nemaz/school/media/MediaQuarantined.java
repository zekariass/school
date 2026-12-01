package com.nemaz.school.media;

import java.util.UUID;

/**
 * A file was quarantined by the malware scan (infected, or not scannable in time: {@code reason}). Owning modules react to it (the
 * notifications module tells the uploader, generically); it carries no file name, no signature and no text. Delivered at least once.
 *
 * @param reason {@link #INFECTED} or {@link #SCAN_FAILED}
 */
public record MediaQuarantined(UUID mediaId, UUID ownerId, UUID schoolId, MediaPurpose purpose, String reason) {

	public static final String INFECTED = "infected";

	public static final String SCAN_FAILED = "scan_failed";

}
