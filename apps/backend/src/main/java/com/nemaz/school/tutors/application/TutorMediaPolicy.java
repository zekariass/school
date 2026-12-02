package com.nemaz.school.tutors.application;

import java.util.UUID;

import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.media.ContextType;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaInfo;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaPurposePolicy;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Verification documents (purpose {@code VERIFICATION_DOC}): identity documents and qualification certificates of a tutor.
 * <ul>
 * <li><b>Create:</b> a tutor (an account with a tutor profile, the directory on for its country), for their own account only.</li>
 * <li><b>Read:</b> the tutor, and platform reviewers ({@code platform.tutors.review}) once the file belongs to a <b>submitted</b>
 * request (a draft is the tutor's own). No school role, no administrator of any level and no other tutor ever reads one: a school
 * administrator has no path here at all, whatever the document's context says. Every signed-URL read is audited.</li>
 * <li><b>Manage (delete):</b> the tutor, and only while the file is not attached to anything: a document that is part of a
 * review is evidence and is released only by the module (a replaced document) or by retention.</li>
 * </ul>
 * Files are scanned for malware before they are READY, and only READY files attach or are signed (the media module's rule).
 */
@Component
class TutorMediaPolicy implements MediaPurposePolicy {

	private final AccessControl access;

	private final JdbcClient jdbc;

	private final TutorAccess tutors;

	TutorMediaPolicy(AccessControl access, JdbcClient jdbc, TutorAccess tutors) {
		this.access = access;
		this.jdbc = jdbc;
		this.tutors = tutors;
	}

	@Override
	public MediaPurpose purpose() {
		return MediaPurpose.VERIFICATION_DOC;
	}

	@Override
	public boolean canCreate(CurrentUser user, MediaContext context) {
		if (context.type() != ContextType.USER || !context.id().equals(user.userId()) || !this.tutors.hasProfile(user.userId())) {
			return false;
		}
		return this.tutors.enabled(this.tutors.require(user.userId(), false).countryCode());
	}

	@Override
	public boolean canRead(CurrentUser user, MediaInfo media) {
		if (media.context().type() != ContextType.USER) {
			return false;
		}
		if (media.context().id().equals(user.userId())) {
			return true;
		}
		return this.access.can(user, Permissions.PLATFORM_TUTORS_REVIEW, AccessScope.platform()) && submitted(media.id(), media.context().id());
	}

	@Override
	public boolean canManage(CurrentUser user, MediaInfo media) {
		return media.ownerId().equals(user.userId()) && !attached(media.id());
	}

	@Override
	public boolean auditReads() {
		return true;
	}

	/** Attached as a document of a submitted request, or as the document of a qualification of a tutor who has submitted one. */
	private boolean submitted(UUID mediaId, UUID tutorId) {
		return this.jdbc.sql("""
				select exists (select 1 from tutor_verification_documents d join tutor_verification_requests r on r.id = d.request_id
				                where d.media_id = :m and r.tutor_id = :t and r.status <> 'DRAFT')
				    or exists (select 1 from tutor_qualifications q
				                where q.document_media_id = :m and q.tutor_id = :t
				                  and exists (select 1 from tutor_verification_requests r where r.tutor_id = :t and r.status <> 'DRAFT'))""")
			.param("m", mediaId)
			.param("t", tutorId)
			.query(Boolean.class)
			.single();
	}

	private boolean attached(UUID mediaId) {
		return this.jdbc.sql("""
				select exists (select 1 from tutor_verification_documents where media_id = :m)
				    or exists (select 1 from tutor_qualifications where document_media_id = :m)""")
			.param("m", mediaId)
			.query(Boolean.class)
			.single();
	}

}
