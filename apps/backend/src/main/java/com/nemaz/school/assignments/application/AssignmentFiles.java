package com.nemaz.school.assignments.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.assignments.application.AssignmentModels.AssignmentFileView;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaInfo;
import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.media.MediaSummary;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Attaching files to assignments (purpose ASSIGNMENT) and to submissions (purpose SUBMISSION), both uploaded first to object storage
 * (context SCHOOL) and attached here by id. Only a READY upload of the caller attaches ({@link MediaService#requireAttachable}: a file
 * still being scanned is 409 {@code media.scan_pending}, a quarantined one 409 {@code media.quarantined}, and nothing is ever read
 * or signed for either). A file belongs to one object, so an upload cannot be reused to carry work into another audience. Images and
 * documents (PDF) only; video and audio are not accepted (the media rules of the purposes allow neither).
 */
@Component
class AssignmentFiles {

	static final int MAX_FILES = 10;

	/** The two kinds of owner of files: the table, the key column and the media purpose. */
	enum Owner {

		ASSIGNMENT("assignment_attachments", "assignment_id", MediaPurpose.ASSIGNMENT),
		SUBMISSION("submission_attachments", "submission_id", MediaPurpose.SUBMISSION);

		final String table;

		final String column;

		final MediaPurpose purpose;

		Owner(String table, String column, MediaPurpose purpose) {
			this.table = table;
			this.column = column;
			this.purpose = purpose;
		}

	}

	private final MediaService media;

	private final JdbcClient jdbc;

	AssignmentFiles(MediaService media, JdbcClient jdbc) {
		this.media = media;
		this.jdbc = jdbc;
	}

	/** Checks count and duplicates before anything is written. */
	static void validate(List<UUID> mediaIds) {
		if (mediaIds.size() > MAX_FILES) {
			throw ApiException.badRequest("assignments.too_many_files", MAX_FILES);
		}
		if (new HashSet<>(mediaIds).size() != mediaIds.size()) {
			throw ApiException.badRequest("assignments.file_already_attached");
		}
	}

	/** The media kinds a submission may carry, by the assignment's submission types. */
	static Set<MediaKind> kindsOf(Set<AssignmentModels.SubmissionType> types) {
		Set<MediaKind> kinds = new HashSet<>();
		if (types.contains(AssignmentModels.SubmissionType.PHOTO)) {
			kinds.add(MediaKind.IMAGE);
		}
		if (types.contains(AssignmentModels.SubmissionType.FILE)) {
			kinds.add(MediaKind.DOCUMENT);
		}
		return kinds;
	}

	static final Set<MediaKind> ANY = Set.of(MediaKind.IMAGE, MediaKind.DOCUMENT);

	/** One upload: the caller's own READY upload of the purpose for the school, of an accepted kind, not used by another object. */
	private void requireUsable(Owner owner, CurrentUser user, UUID schoolId, UUID mediaId, UUID exceptOwner, Set<MediaKind> kinds) {
		MediaInfo info = this.media.requireAttachable(mediaId, owner.purpose, MediaContext.school(schoolId), user);
		if (!kinds.contains(info.kind())) {
			throw ApiException.badRequest("assignments.file_kind_not_allowed");
		}
		UUID holder = this.jdbc.sql("select " + owner.column + " from " + owner.table + " where media_id = :m")
			.param("m", mediaId)
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (holder != null && !holder.equals(exceptOwner)) {
			throw ApiException.conflict("assignments.file_already_attached");
		}
	}

	void attach(Owner owner, CurrentUser user, UUID schoolId, UUID ownerId, List<UUID> mediaIds, Set<MediaKind> kinds) {
		int order = 0;
		for (UUID id : mediaIds) {
			requireUsable(owner, user, schoolId, id, null, kinds);
			insert(owner, schoolId, ownerId, id, order++);
		}
	}

	/**
	 * Makes the object's files exactly {@code mediaIds}: files no longer listed are removed and discarded, new ones attached, kept
	 * ones reordered. Returns true when the set of files changed.
	 */
	boolean replace(Owner owner, CurrentUser user, UUID schoolId, UUID ownerId, List<UUID> mediaIds, Set<MediaKind> kinds) {
		Set<UUID> existing = new HashSet<>(idsOf(owner, ownerId));
		Set<UUID> wanted = new HashSet<>(mediaIds);
		boolean added = false;
		int order = 0;
		for (UUID id : mediaIds) {
			if (existing.contains(id)) {
				this.jdbc.sql("update " + owner.table + " set sort_order = :o where " + owner.column + " = :i and media_id = :m")
					.param("o", order++)
					.param("i", ownerId)
					.param("m", id)
					.update();
			}
			else {
				requireUsable(owner, user, schoolId, id, ownerId, kinds);
				insert(owner, schoolId, ownerId, id, order++);
				added = true;
			}
		}
		List<UUID> removed = new ArrayList<>();
		for (UUID id : existing) {
			if (!wanted.contains(id)) {
				removed.add(id);
			}
		}
		for (UUID id : removed) {
			this.jdbc.sql("delete from " + owner.table + " where " + owner.column + " = :i and media_id = :m").param("i", ownerId).param("m", id).update();
			this.media.discard(id);
		}
		return added || !removed.isEmpty();
	}

	private void insert(Owner owner, UUID schoolId, UUID ownerId, UUID mediaId, int order) {
		this.jdbc.sql("insert into " + owner.table + " (" + owner.column + ", school_id, media_id, sort_order) values (:i, :s, :m, :o)")
			.param("i", ownerId)
			.param("s", schoolId)
			.param("m", mediaId)
			.param("o", order)
			.update();
	}

	List<UUID> idsOf(Owner owner, UUID ownerId) {
		return this.jdbc.sql("select media_id from " + owner.table + " where " + owner.column + " = :i order by sort_order, media_id")
			.param("i", ownerId)
			.query(UUID.class)
			.list();
	}

	/** The READY files of several objects, in order. A file that is not READY (any state of the scan) is not listed. */
	Map<UUID, List<AssignmentFileView>> viewsOf(Owner owner, List<UUID> ownerIds) {
		Map<UUID, List<AssignmentFileView>> result = new LinkedHashMap<>();
		if (ownerIds.isEmpty()) {
			return result;
		}
		record Row(UUID owner, UUID media, int order) {
		}
		List<Row> rows = this.jdbc
			.sql("select " + owner.column + " as owner_id, media_id, sort_order from " + owner.table + " where " + owner.column
					+ " in (:ids) order by " + owner.column + ", sort_order, media_id")
			.param("ids", ownerIds)
			.query((rs, i) -> new Row(Rows.uuid(rs, "owner_id"), Rows.uuid(rs, "media_id"), rs.getInt("sort_order")))
			.list();
		Map<UUID, MediaSummary> summaries = this.media.summaries(rows.stream().map(Row::media).toList());
		for (Row row : rows) {
			MediaSummary s = summaries.get(row.media());
			if (s != null) {
				result.computeIfAbsent(row.owner(), (k) -> new ArrayList<>())
					.add(new AssignmentFileView(s.id(), row.order(), s.kind(), s.mimeType(), s.width(), s.height(), s.variants()));
			}
		}
		return result;
	}

	/** Releases the files of a deleted object (the objects go with them) and removes the attachments. */
	void discardAll(Owner owner, UUID ownerId) {
		List<UUID> ids = idsOf(owner, ownerId);
		this.jdbc.sql("delete from " + owner.table + " where " + owner.column + " = :i").param("i", ownerId).update();
		ids.forEach(this.media::discard);
	}

}
