package com.nemaz.school.media.application;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.media.ContextType;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaStatus;
import com.nemaz.school.media.domain.Media;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The static rules behind the malware scan (U-11): who needs a scan, where bytes live, and that nothing unscanned can be READY. */
class MediaScanRulesTest {

	@Test
	void somePurposeAcceptsDocumentsSoDeployedProfilesMustHaveAScanner() {
		// DeploymentConfigValidator requires a real scanner unconditionally because it cannot read this table. The day this fails,
		// no purpose accepts anything but images any more, and that rule may be relaxed.
		Set<MediaPurpose> withDocuments = new java.util.HashSet<>();
		for (MediaPurpose purpose : MediaPurpose.values()) {
			PurposeRules.Rule rule = PurposeRules.of(purpose);
			if (rule != null && rule.maxBytesByMimeType().keySet().stream().anyMatch((mime) -> MimeCatalog.kind(mime) != MediaKind.IMAGE)) {
				withDocuments.add(purpose);
			}
		}
		assertThat(withDocuments).contains(MediaPurpose.PORTFOLIO, MediaPurpose.IMPORT_FILE, MediaPurpose.SAFEGUARDING);
	}

	@Test
	void everyKindButImagesNeedsAScan() {
		for (MediaKind kind : MediaKind.values()) {
			Media m = Media.pending(UUID.randomUUID(), MediaPurpose.LIBRARY, MediaContext.school(UUID.randomUUID()), null, "b",
					"k/original", "f", "x/y", kind, 10, null);
			assertThat(m.needsScan()).as(kind.name()).isEqualTo(kind != MediaKind.IMAGE);
		}
	}

	@Test
	void aDocumentCannotBecomeReadyWithoutAScanButAnImageCan() {
		Media doc = Media.pending(UUID.randomUUID(), MediaPurpose.PORTFOLIO, MediaContext.school(UUID.randomUUID()), null, "b",
				"k/original", "f.pdf", "application/pdf", MediaKind.DOCUMENT, 10, null);
		doc.uploaded(Instant.now());
		doc.processing();
		assertThatThrownBy(() -> doc.ready(null, null, 1, null)).isInstanceOf(IllegalStateException.class);
		assertThat(doc.getStatus()).isEqualTo(MediaStatus.PROCESSING);

		doc.scanning(Instant.now(), Instant.now());
		doc.scanClean("test", Instant.now());
		doc.ready(null, null, 1, null);
		assertThat(doc.getStatus()).isEqualTo(MediaStatus.READY);

		Media image = Media.pending(UUID.randomUUID(), MediaPurpose.AVATAR, new MediaContext(ContextType.USER, UUID.randomUUID()), null,
				"b", "k/original", "f.jpg", "image/jpeg", MediaKind.IMAGE, 10, null);
		image.processing();
		image.ready(10, 10, null, null);
		assertThat(image.getStatus()).isEqualTo(MediaStatus.READY);
	}

	@Test
	void documentsAreUploadedToAKeyThePlatformDoesNotServeFrom() {
		String original = "schools/s/portfolio/m/original";
		assertThat(MediaKeys.clientKey(MediaKind.IMAGE, original)).isEqualTo(original);
		for (MediaKind kind : List.of(MediaKind.DOCUMENT, MediaKind.VIDEO, MediaKind.OTHER)) {
			assertThat(MediaKeys.clientKey(kind, original)).isEqualTo("schools/s/portfolio/m/upload");
		}
		assertThat(MediaKeys.uploadKey("pending/abc")).isEqualTo("pending/abc");
	}

}
