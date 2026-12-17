package com.nemaz.school.reports.application;

import java.time.Clock;
import java.time.Duration;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaInfo;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaPurposePolicy;
import com.nemaz.school.reports.application.ReportJobModels.Job;
import com.nemaz.school.reports.application.ReportJobModels.Status;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may read a generated report file (media purpose REPORT_EXPORT, R-30: access follows the owning row, here the job). Nobody
 * uploads, attaches or deletes one through the media API. The file is for <b>the person who asked for it and nobody else</b> (not
 * the school's administrators, not the platform) and only while its job is COMPLETED and not expired <b>and that person still passes
 * the report's own access check</b>, asked again on every read: a role revoked since the job ran takes the file away (404). The
 * uploader's own right is switched off ({@link #ownerAlwaysReads}) so that this rule is the only one. Signed links live
 * {@code school.reports.signed-url-lifetime} (two minutes) and are never cached by the browser; every read is audited.
 */
/*
 * Collaborators are injected lazily: the media module collects every policy while it is being built, and the report sources of other
 * modules reach the media module through theirs.
 */
@Component
@Transactional(readOnly = true)
class ReportExportPolicy implements MediaPurposePolicy {

	private final ReportJobStore store;

	private final ReportSources sources;

	private final ReportProperties properties;

	private final Clock clock;

	ReportExportPolicy(ReportJobStore store, @Lazy ReportSources sources, ReportProperties properties, Clock clock) {
		this.store = store;
		this.sources = sources;
		this.properties = properties;
		this.clock = clock;
	}

	@Override
	public MediaPurpose purpose() {
		return MediaPurpose.REPORT_EXPORT;
	}

	@Override
	public boolean acceptsUploads() {
		return false;
	}

	@Override
	public boolean canCreate(CurrentUser user, MediaContext context) {
		return false;
	}

	@Override
	public boolean canRead(CurrentUser user, MediaInfo media) {
		Job job = this.store.findByMedia(media.id()).orElse(null);
		if (job == null || !job.requestedBy().equals(user.userId()) || job.status() != Status.COMPLETED || job.expiresAt() == null
				|| !job.expiresAt().isAfter(this.clock.instant())) {
			return false;
		}
		return this.sources.find(job.type()).map((source) -> source.mayAccess(user, job.schoolId(), job.parameters())).orElse(false);
	}

	@Override
	public boolean canManage(CurrentUser user, MediaInfo media) {
		return false;
	}

	@Override
	public boolean ownerAlwaysReads(MediaInfo media) {
		return false;
	}

	@Override
	public boolean auditReads() {
		return true;
	}

	@Override
	public boolean cacheSignedUrls() {
		return false;
	}

	@Override
	public Duration signedUrlLifetime() {
		return this.properties.signedUrlLifetime();
	}

}
