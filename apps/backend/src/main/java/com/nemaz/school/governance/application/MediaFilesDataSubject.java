package com.nemaz.school.governance.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.media.MediaService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The media module's data-subject hook (M21b), <b>hosted in the governance module</b>: {@code governance} depends on {@code tenancy},
 * which depends on {@code media}, so a hook inside {@code media} would be a dependency cycle (the guard lists it in
 * {@code HOOKS_HOSTED_BY_GOVERNANCE}); it reads the table directly and discards through {@link MediaService}. The module holds the file records a person uploaded ({@code media.owner_id}: kind,
 * purpose, size, status, the file's original name) and the files themselves in object storage. A file belongs to the object that
 * uses it (R-30): every owning module's hook discards the files of what it erases (a portfolio item, a feed post, an ID card photo,
 * a submission), and the identity hook the avatar. This hook runs after them.
 * <ul>
 * <li><b>Export</b>, the person's own uploads: id, purpose, kind, type, size, status and times, the original file name and the id
 * of the school it was uploaded for; never the bytes or a link (the archive lists ids; links are issued on request by the owner
 * object's access rules).</li>
 * <li><b>Erasure:</b> files that never became usable (upload not completed, failed, quarantined) are discarded; the original file
 * name of every upload is cleared (it often is the child's or the person's name). A usable file that is still attached to something
 * the school keeps (a teacher's class photo in a post the school keeps, a document in the library, a lesson attachment) stays,
 * with its uploader unlinked by the anonymized account, and the answer says {@link RetainedReason#LEGAL_RECORD}: it is the
 * school's record. Files under {@code legal_hold} stay ({@link RetainedReason#LEGAL_HOLD}); avatars are the identity hook's.
 * Idempotent.</li>
 * </ul>
 */
@Component
class MediaFilesDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final MediaService media;

	MediaFilesDataSubject(JdbcClient jdbc, MediaService media) {
		this.jdbc = jdbc;
		this.media = media;
	}

	@Override
	public String module() {
		return "media";
	}

	@Override
	public int order() {
		return 800;
	}

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "uploads", ExportRows.list(this.jdbc, """
				select id, school_id, purpose, media_kind, mime_type, size_bytes, original_filename, status, created_at, uploaded_at
				from media where owner_id = :u and status <> 'DELETED' order by created_at, id""", "u", subject.userId()));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		boolean any = false;
		List<UUID> unusable = this.jdbc.sql("""
				select id from media where owner_id = :u and status in ('PENDING_UPLOAD', 'UPLOADED', 'PROCESSING', 'FAILED', 'QUARANTINED')
				  and not legal_hold and (school_id is null or not (school_id = any(:held))) order by id""")
			.param("u", id)
			.param("held", context.heldSchools().toArray(UUID[]::new))
			.query(UUID.class)
			.list();
		for (UUID mediaId : unusable) {
			this.media.discard(mediaId);
			any = true;
		}
		any |= this.jdbc.sql("""
				update media set original_filename = null, updated_at = now(), version = version + 1
				where owner_id = :u and original_filename is not null and not legal_hold
				  and (school_id is null or not (school_id = any(:held)))""")
			.param("u", id)
			.param("held", context.heldSchools().toArray(UUID[]::new))
			.update() > 0;
		record Left(boolean held, boolean kept) {
		}
		Left left = this.jdbc.sql("""
				select exists (select 1 from media where owner_id = :u and status <> 'DELETED'
				                 and (legal_hold or school_id = any(:held))) as held,
				       exists (select 1 from media where owner_id = :u and status = 'READY' and purpose <> 'AVATAR' and not legal_hold
				                 and (school_id is null or not (school_id = any(:held)))) as kept""")
			.param("u", id)
			.param("held", context.heldSchools().toArray(UUID[]::new))
			.query((rs, i) -> new Left(rs.getBoolean("held"), rs.getBoolean("kept")))
			.single();
		Set<RetainedReason> reasons = new java.util.HashSet<>();
		if (left.held()) {
			reasons.add(RetainedReason.LEGAL_HOLD);
		}
		if (left.kept()) {
			reasons.add(RetainedReason.LEGAL_RECORD);
		}
		if (reasons.isEmpty()) {
			return any ? ErasureResult.erased() : ErasureResult.nothingHeld();
		}
		return any ? ErasureResult.partlyRetained(reasons) : ErasureResult.retained(reasons);
	}

}
