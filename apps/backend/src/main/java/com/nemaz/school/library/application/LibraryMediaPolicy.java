package com.nemaz.school.library.application;

import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.library.application.LibraryRows.ResourceRow;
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
 * Who may upload and read media of purpose LIBRARY (R-30: there is no media ACL; reads derive from the owning resource).
 * <ul>
 * <li><b>Create</b> (an upload for the school, before the resource exists): school staff and library managers, while the school
 * has the library on. The context is the school.</li>
 * <li><b>Read</b> (signed links, images as variants and a PDF's preview): the file must belong to a resource and the caller must
 * read that resource now ({@link LibraryVisibility}: audience rules, status, takedown, the moderation hide, the live links of
 * guardians); the school's moderators also read the file of a resource a case concerns. Until it is attached, a file is readable
 * by its uploader alone.</li>
 * <li><b>The original</b> of a document or an audio file ({@link #canReadOriginal}) is signed only for a resource whose licence
 * and owner allow downloading, or for the people who may edit it (and moderators of a held resource). A reader of a resource that
 * may not be downloaded gets the preview rendition only; images are always variants.</li>
 * <li><b>Manage</b> (view in any state, delete through the media API): the uploader while the file is not attached; an attached
 * file is removed with its resource.</li>
 * </ul>
 */
/*
 * Collaborators are injected lazily: the media module collects every policy while it is being built, and these beans reach the media
 * module through the services that attach files.
 */
@Component
@Transactional(readOnly = true)
class LibraryMediaPolicy implements MediaPurposePolicy {

	private final JdbcClient jdbc;

	private final LibraryAccess access;

	private final LibraryVisibility visibility;

	private final LibraryModeration moderation;

	LibraryMediaPolicy(JdbcClient jdbc, @Lazy LibraryAccess access, @Lazy LibraryVisibility visibility, @Lazy LibraryModeration moderation) {
		this.jdbc = jdbc;
		this.access = access;
		this.visibility = visibility;
		this.moderation = moderation;
	}

	@Override
	public MediaPurpose purpose() {
		return MediaPurpose.LIBRARY;
	}

	@Override
	public boolean canCreate(CurrentUser user, MediaContext context) {
		return context.type() == ContextType.SCHOOL && this.access.featureEnabled(context.id())
				&& this.access.canContribute(user, context.id());
	}

	private Optional<ResourceRow> resourceOf(UUID mediaId) {
		return this.jdbc.sql("select " + LibraryRows.COLUMNS + " from library_resources r where r.media_id = :m")
			.param("m", mediaId)
			.query(LibraryRows::resource)
			.optional();
	}

	@Override
	public boolean ownerAlwaysReads(MediaInfo media) {
		return resourceOf(media.id()).isEmpty();
	}

	@Override
	public boolean canRead(CurrentUser user, MediaInfo media) {
		ResourceRow row = resourceOf(media.id()).orElse(null);
		if (row == null) {
			return false;
		}
		if (this.moderation.readsHeld(user, row.id())) {
			return true; // content a moderation case concerns stays readable by the school's moderators, hidden or deleted too
		}
		return this.visibility.find(user, row.id()).isPresent();
	}

	@Override
	public boolean canReadOriginal(CurrentUser user, MediaInfo media) {
		ResourceRow row = resourceOf(media.id()).orElse(null);
		if (row == null) {
			return true; // not attached: only its uploader got this far
		}
		if (this.moderation.readsHeld(user, row.id())) {
			return true;
		}
		return row.downloadable() || row.createdBy().equals(user.userId()) || this.access.canEdit(user, row)
				|| this.access.manager(user, row.schoolId());
	}

	@Override
	public boolean canManage(CurrentUser user, MediaInfo media) {
		return media.ownerId().equals(user.userId()) && resourceOf(media.id()).isEmpty();
	}

}
