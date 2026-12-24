package com.nemaz.school.engagement.application;

import java.util.UUID;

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
 * Who may upload and read media of purpose CERTIFICATE_ART (rule book C5, R-30: there is no media ACL; reads derive from the owning
 * {@code certificate_art} row). The image is the school's own art for its certificates: a background, an emblem or a scanned signature.
 * <ul>
 * <li><b>Create</b> (an upload for the school, before it is registered as art, C5.1): a holder of {@code school.points.manage} while the
 * feature {@code certificates} is on.</li>
 * <li><b>Read</b> (signed URLs of re-encoded variants, never the original, C5.3): the school's points managers always; everybody else
 * only <em>active</em> art that an <em>active</em> template uses (as background, emblem or signature) and only while they may print a
 * certificate of that school ({@link CertificateAccess#mayPrintInSchool}: the school's points readers and teachers, its students and the
 * guardians of its students while families may print). Inactive or unused art, and a file that is not registered as art, are the
 * managers' (the uploader reads their own unregistered upload).</li>
 * <li><b>Manage</b> (the generic {@code DELETE /media/{id}}, C5.5): never for registered art (it is deleted through
 * {@code DELETE .../certificates/art/{artId}}, which discards the file); an unregistered upload only by its uploader while they still
 * manage badges.</li>
 * </ul>
 * Signature images are therefore visible to everybody who may print a certificate that carries them (C5.4).
 */
/*
 * Collaborators are injected lazily: the media module collects every policy while it is being built, and these beans reach the media
 * module through other modules.
 */
@Component
@Transactional(readOnly = true)
class CertificateArtMediaPolicy implements MediaPurposePolicy {

	private final JdbcClient jdbc;

	private final CertificateAccess access;

	CertificateArtMediaPolicy(JdbcClient jdbc, @Lazy CertificateAccess access) {
		this.jdbc = jdbc;
		this.access = access;
	}

	@Override
	public MediaPurpose purpose() {
		return MediaPurpose.CERTIFICATE_ART;
	}

	@Override
	public boolean canCreate(CurrentUser user, MediaContext context) {
		return context.type() == ContextType.SCHOOL && this.access.enabled(context.id()) && this.access.canManage(user, context.id());
	}

	private boolean registered(UUID mediaId) {
		return this.jdbc.sql("select exists (select 1 from certificate_art where media_id = :m)").param("m", mediaId).query(Boolean.class).single();
	}

	/** Active art of an active template: as its background, its emblem or one of its signatures. */
	private boolean usedByActiveTemplate(UUID mediaId) {
		return this.jdbc.sql("""
				select exists (
				  select 1 from certificate_art a
				  where a.media_id = :m and a.is_active and (
				    exists (select 1 from certificate_templates t where t.school_id = a.school_id and t.is_active
				            and (t.background_art_id = a.id or t.emblem_art_id = a.id))
				    or exists (select 1 from certificate_template_signatures s join certificate_templates t
				                 on t.id = s.template_id and t.school_id = s.school_id
				               where s.school_id = a.school_id and s.art_id = a.id and t.is_active)))""")
			.param("m", mediaId)
			.query(Boolean.class)
			.single();
	}

	@Override
	public boolean ownerAlwaysReads(MediaInfo media) {
		return !registered(media.id());
	}

	@Override
	public boolean canRead(CurrentUser user, MediaInfo media) {
		UUID schoolId = media.schoolId();
		if (schoolId == null) {
			return false;
		}
		if (this.access.canManage(user, schoolId)) {
			return true;
		}
		return this.access.enabled(schoolId) && usedByActiveTemplate(media.id()) && this.access.mayPrintInSchool(user, schoolId);
	}

	@Override
	public boolean canManage(CurrentUser user, MediaInfo media) {
		if (registered(media.id())) {
			return false;
		}
		UUID schoolId = media.schoolId();
		return schoolId != null && media.ownerId().equals(user.userId()) && this.access.canManage(user, schoolId);
	}

}
