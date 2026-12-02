package com.nemaz.school.idcards.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.guardians.GuardianAccess;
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
 * Who may upload and read media of purpose ID_PHOTO (R-30: there is no media ACL; reads derive from the owning card). The photo
 * is a school record shown on the card: it never leaves it, so it is <b>never readable through a post, a story, a message or any
 * other object</b> (those modules attach only their own purposes: {@code requireAttachable} refuses this one), and the
 * media-publication consent rule, which governs a photo shown outside the school record, does not apply.
 * <ul>
 * <li><b>Create</b> (an upload for the school, before the card has it): a holder of {@code school.idcards.manage} while the feature
 * is on.</li>
 * <li><b>Read</b> (signed URLs of re-encoded variants, never the original): while the school has the feature, a holder of
 * {@code school.idcards.manage}, the student whose card it is, the staff member whose card it is and the student's ACTIVE, not
 * custody-restricted guardians. Until a card has it, the uploader reads their own upload. A teacher who scans a card learns the
 * first name and avatar only, never this photo.</li>
 * <li><b>Manage</b> (delete through the media API): the uploader or a manager while no card has the file; a photo on a card is
 * changed through the card ({@code PUT /id-cards/{id}/photo}), which discards the old one when no card uses it.</li>
 * </ul>
 */
/*
 * Collaborators are injected lazily: the media module collects every policy while it is being built, and these beans reach the media
 * module through other modules.
 */
@Component
@Transactional(readOnly = true)
class IdCardPhotoPolicy implements MediaPurposePolicy {

	private final JdbcClient jdbc;

	private final IdCardAccess access;

	private final GuardianAccess guardians;

	IdCardPhotoPolicy(JdbcClient jdbc, @Lazy IdCardAccess access, @Lazy GuardianAccess guardians) {
		this.jdbc = jdbc;
		this.access = access;
		this.guardians = guardians;
	}

	@Override
	public MediaPurpose purpose() {
		return MediaPurpose.ID_PHOTO;
	}

	@Override
	public boolean canCreate(CurrentUser user, MediaContext context) {
		return context.type() == ContextType.SCHOOL && this.access.enabled(context.id()) && this.access.canManage(user, context.id());
	}

	private record Holder(UUID schoolId, UUID studentId, UUID staffUserId) {
	}

	private List<Holder> holders(UUID mediaId) {
		return this.jdbc.sql("""
				select c.school_id, c.student_id, st.user_id as staff_user_id from id_cards c
				left join school_staff st on st.id = c.staff_id where c.photo_media_id = :m""")
			.param("m", mediaId)
			.query((rs, i) -> new Holder(rs.getObject("school_id", UUID.class), rs.getObject("student_id", UUID.class),
					rs.getObject("staff_user_id", UUID.class)))
			.list();
	}

	@Override
	public boolean ownerAlwaysReads(MediaInfo media) {
		return holders(media.id()).isEmpty();
	}

	@Override
	public boolean canRead(CurrentUser user, MediaInfo media) {
		for (Holder holder : holders(media.id())) {
			if (!this.access.enabled(holder.schoolId())) {
				continue;
			}
			if (this.access.canManage(user, holder.schoolId()) || user.userId().equals(holder.studentId())
					|| user.userId().equals(holder.staffUserId())
					|| (holder.studentId() != null && this.guardians.isActiveGuardian(user.userId(), holder.studentId()))) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean canManage(CurrentUser user, MediaInfo media) {
		if (!holders(media.id()).isEmpty()) {
			return false;
		}
		return media.ownerId().equals(user.userId()) || canCreate(user, media.context());
	}

}
