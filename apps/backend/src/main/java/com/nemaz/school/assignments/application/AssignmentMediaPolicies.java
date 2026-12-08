package com.nemaz.school.assignments.application;

import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.media.ContextType;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaInfo;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaPurposePolicy;

import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may upload and read the media of the two purposes this module owns (R-30: there is no media ACL; reads derive from the owning
 * object, through the same SQL predicate as every other read, {@link AssignmentAudience}).
 * <ul>
 * <li><b>ASSIGNMENT</b> (a teacher's attached files, context SCHOOL): <i>create</i> by an ACTIVE LEAD, CO_TEACHER or SUBJECT_TEACHER of
 * a class of the school; <i>read</i> by whoever may read the assignment it is attached to; until it is attached a file is readable by
 * its uploader alone.</li>
 * <li><b>SUBMISSION</b> (a child's work, context SCHOOL): <i>create</i> by an ACTIVE student of the school or a guardian of one of its
 * students; <i>read</i> by whoever may read the submission it is attached to (the student, their guardians, the assignment's
 * reviewers once it is no longer a draft, <b>never classmates</b>; the files of a group's shared hand-in only by the members
 * themselves and the reviewers, never a member's guardian); until it is attached, by its uploader alone, and once attached the
 * uploader is not special any more (a guardian whose link was revoked loses the picture they took too).</li>
 * </ul>
 * Both need the feature on and the school ACTIVE. A file still being scanned or quarantined is never read: the media module answers
 * before it asks a policy. <b>Manage</b> (view in any state, delete through the media API): the uploader while the file is not attached.
 */
final class AssignmentMediaPolicies {

	private AssignmentMediaPolicies() {
	}

	/*
	 * Collaborators are injected lazily: the media module collects every policy while it is being built, and these beans reach the
	 * media module through the academic module's people port.
	 */
	@Component
	@Transactional(readOnly = true)
	static class ForAssignments implements MediaPurposePolicy {

		private final JdbcClient jdbc;

		private final AssignmentAudience audience;

		private final AssignmentAccess access;

		ForAssignments(JdbcClient jdbc, @Lazy AssignmentAudience audience, @Lazy AssignmentAccess access) {
			this.jdbc = jdbc;
			this.audience = audience;
			this.access = access;
		}

		@Override
		public MediaPurpose purpose() {
			return MediaPurpose.ASSIGNMENT;
		}

		@Override
		public boolean canCreate(CurrentUser user, MediaContext context) {
			if (context.type() != ContextType.SCHOOL) {
				return false;
			}
			UUID school = context.id();
			return this.access.enabled(school) && this.access.schoolActive(school) && this.access.teachesAnywhere(school, user.userId());
		}

		private boolean attached(UUID mediaId) {
			return this.jdbc.sql("select exists (select 1 from assignment_attachments where media_id = :m)")
				.param("m", mediaId)
				.query(Boolean.class)
				.single();
		}

		@Override
		public boolean ownerAlwaysReads(MediaInfo media) {
			return !attached(media.id());
		}

		@Override
		public boolean canRead(CurrentUser user, MediaInfo media) {
			if (media.schoolId() == null || !this.access.enabled(media.schoolId())) {
				return false;
			}
			SqlFragment visible = this.audience.readable(user, "a");
			return this.jdbc.sql("select exists (select 1 from assignment_attachments aa join assignments a on a.id = aa.assignment_id"
					+ " where aa.media_id = :m and (" + visible.sql() + "))")
				.param("m", media.id())
				.params(visible.params())
				.query(Boolean.class)
				.single();
		}

		@Override
		public boolean canManage(CurrentUser user, MediaInfo media) {
			return media.ownerId().equals(user.userId()) && !attached(media.id());
		}

	}

	@Component
	@Transactional(readOnly = true)
	static class ForSubmissions implements MediaPurposePolicy {

		private final JdbcClient jdbc;

		private final AssignmentAudience audience;

		private final AssignmentAccess access;

		ForSubmissions(JdbcClient jdbc, @Lazy AssignmentAudience audience, @Lazy AssignmentAccess access) {
			this.jdbc = jdbc;
			this.audience = audience;
			this.access = access;
		}

		@Override
		public MediaPurpose purpose() {
			return MediaPurpose.SUBMISSION;
		}

		@Override
		public boolean canCreate(CurrentUser user, MediaContext context) {
			if (context.type() != ContextType.SCHOOL) {
				return false;
			}
			UUID school = context.id();
			return this.access.enabled(school) && this.access.schoolActive(school)
					&& (this.access.isSchoolStudent(school, user.userId()) || this.access.guardianOfSchool(user, school));
		}

		private boolean attached(UUID mediaId) {
			return this.jdbc.sql("select exists (select 1 from submission_attachments where media_id = :m)")
				.param("m", mediaId)
				.query(Boolean.class)
				.single();
		}

		@Override
		public boolean ownerAlwaysReads(MediaInfo media) {
			return !attached(media.id());
		}

		@Override
		public boolean canRead(CurrentUser user, MediaInfo media) {
			if (media.schoolId() == null || !this.access.enabled(media.schoolId())) {
				return false;
			}
			SqlFragment visible = this.audience.submissionContentReadable(user, "a", "s");
			return this.jdbc.sql("select exists (select 1 from submission_attachments sa join assignment_submissions s on s.id = sa.submission_id"
					+ " join assignments a on a.id = s.assignment_id where sa.media_id = :m and (" + visible.sql() + "))")
				.param("m", media.id())
				.params(visible.params())
				.query(Boolean.class)
				.single();
		}

		@Override
		public boolean canManage(CurrentUser user, MediaInfo media) {
			return media.ownerId().equals(user.userId()) && !attached(media.id());
		}

	}

}
