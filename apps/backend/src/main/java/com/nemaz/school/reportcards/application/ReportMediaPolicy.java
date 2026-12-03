package com.nemaz.school.reportcards.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaInfo;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaPurposePolicy;

import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may read the PDF of a document (media purpose REPORT, R-30: access follows the owning row). Nobody uploads, replaces,
 * attaches or deletes one through the media API: the platform writes it when the document is issued. A signed link is given only
 * while the document is ISSUED (never for a superseded or revoked one), the school has the feature, and the caller reads the
 * registry as staff or is the student or their guardian ({@link DocumentAccess}), checked on every request. The person who
 * happened to issue it has no right of their own. Every read is audited.
 */
/*
 * Collaborators are injected lazily: the media module collects every policy while it is being built, and these beans reach the media
 * module through other modules.
 */
@Component
@Transactional(readOnly = true)
class ReportMediaPolicy implements MediaPurposePolicy {

	private final JdbcClient jdbc;

	private final DocumentAccess access;

	ReportMediaPolicy(JdbcClient jdbc, @Lazy DocumentAccess access) {
		this.jdbc = jdbc;
		this.access = access;
	}

	@Override
	public MediaPurpose purpose() {
		return MediaPurpose.REPORT;
	}

	@Override
	public boolean acceptsUploads() {
		return false;
	}

	@Override
	public boolean canCreate(CurrentUser user, MediaContext context) {
		return false;
	}

	private record Owner(UUID schoolId, UUID studentId) {
	}

	@Override
	public boolean canRead(CurrentUser user, MediaInfo media) {
		List<Owner> owners = this.jdbc.sql("select school_id, student_id from school_documents where media_id = :media and status = 'ISSUED'")
			.param("media", media.id())
			.query((rs, i) -> new Owner(rs.getObject("school_id", UUID.class), rs.getObject("student_id", UUID.class)))
			.list();
		return owners.stream()
			.anyMatch((o) -> this.access.enabled(o.schoolId())
					&& (this.access.canReadAll(user, o.schoolId()) || this.access.isFamilyOf(user.userId(), o.schoolId(), o.studentId())));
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

}
