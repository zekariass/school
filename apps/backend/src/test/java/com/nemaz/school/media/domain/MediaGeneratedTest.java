package com.nemaz.school.media.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.media.ContextType;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaStatus;
import org.junit.jupiter.api.Test;

/** Only a document the server generated (a report card, M41, or a report export, U-34) may become READY without the scan (U-11). */
class MediaGeneratedTest {

	private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

	private static Media pending(MediaPurpose purpose) {
		UUID school = UUID.randomUUID();
		return Media.pending(UUID.randomUUID(), purpose, new MediaContext(ContextType.SCHOOL, school), school, "bucket", "pending/x",
				"report.pdf", "application/pdf", MediaKind.DOCUMENT, 10, "00");
	}

	@Test
	void aGeneratedReportCardOrReportExportIsReadyAtOnce() {
		for (MediaPurpose purpose : new MediaPurpose[] { MediaPurpose.REPORT, MediaPurpose.REPORT_EXPORT }) {
			Media media = pending(purpose);
			media.generated(NOW);
			assertThat(media.getStatus()).isEqualTo(MediaStatus.READY);
			assertThat(media.getScannedBy()).isEqualTo("generated");
		}
	}

	@Test
	void anyOtherPurposeOrAnUploadedFileIsRefused() {
		assertThatThrownBy(() -> pending(MediaPurpose.POST).generated(NOW)).isInstanceOf(IllegalStateException.class);
		Media uploaded = pending(MediaPurpose.REPORT);
		uploaded.uploaded(NOW);
		assertThatThrownBy(() -> uploaded.generated(NOW)).isInstanceOf(IllegalStateException.class);
		assertThat(uploaded.getStatus()).isEqualTo(MediaStatus.UPLOADED);
	}

}
