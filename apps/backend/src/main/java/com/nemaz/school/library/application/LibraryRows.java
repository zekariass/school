package com.nemaz.school.library.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;

/** The columns of {@code library_resources} as the services read them. */
final class LibraryRows {

	static final String COLUMNS = """
			r.id, r.school_id, r.owner_type, r.title, r.description, r.resource_type, r.media_id, r.external_url, r.language_code,
			r.grade_level_id, r.subject_id, r.category_id, r.author_name, r.publisher, r.isbn, r.license_type, r.license_details,
			r.rights_confirmed_by, r.rights_confirmed_at, r.is_downloadable, r.status, r.takedown_reason, r.taken_down_at,
			r.published_at, r.created_by, r.moderation_case_id, r.moderation_hidden_at, r.moderation_provisional, r.deleted_at,
			r.created_at, r.updated_at, r.version""";

	record ResourceRow(UUID id, UUID schoolId, String ownerType, String title, String description, String resourceType,
			UUID mediaId, String externalUrl, String languageCode, UUID gradeLevelId, UUID subjectId, UUID categoryId,
			String authorName, String publisher, String isbn, String licenseType, String licenseDetails, UUID rightsConfirmedBy,
			Instant rightsConfirmedAt, boolean downloadable, String status, String takedownReason, Instant takenDownAt,
			Instant publishedAt, UUID createdBy, UUID moderationCaseId, Instant moderationHiddenAt, boolean moderationProvisional,
			Instant deletedAt, Instant createdAt, Instant updatedAt, int version) {

		boolean hidden() {
			return this.moderationHiddenAt != null;
		}

		boolean deleted() {
			return this.deletedAt != null;
		}

		boolean published() {
			return "PUBLISHED".equals(this.status);
		}

	}

	static ResourceRow resource(ResultSet rs, int row) throws SQLException {
		return new ResourceRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), rs.getString("owner_type"), rs.getString("title"),
				rs.getString("description"), rs.getString("resource_type"), Rows.uuid(rs, "media_id"), rs.getString("external_url"),
				rs.getString("language_code"), Rows.uuid(rs, "grade_level_id"), Rows.uuid(rs, "subject_id"),
				Rows.uuid(rs, "category_id"), rs.getString("author_name"), rs.getString("publisher"), rs.getString("isbn"),
				rs.getString("license_type"), rs.getString("license_details"), Rows.uuid(rs, "rights_confirmed_by"),
				Rows.instant(rs, "rights_confirmed_at"), rs.getBoolean("is_downloadable"), rs.getString("status"),
				rs.getString("takedown_reason"), Rows.instant(rs, "taken_down_at"), Rows.instant(rs, "published_at"),
				Rows.uuid(rs, "created_by"), Rows.uuid(rs, "moderation_case_id"), Rows.instant(rs, "moderation_hidden_at"),
				rs.getBoolean("moderation_provisional"), Rows.instant(rs, "deleted_at"), Rows.instant(rs, "created_at"),
				Rows.instant(rs, "updated_at"), rs.getInt("version"));
	}

	private LibraryRows() {
	}

}
