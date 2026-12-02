package com.nemaz.school.library.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The library's data-subject hook (M21a). Only school staff create library data; students and guardians only read it (nothing
 * of their reading is recorded).
 * <p>
 * <b>Export</b>, the person's own contributions only: the resources they created that are not deleted (texts, type, licence, status,
 * dates, the id of their file; never the people a resource was shared with, never a takedown reason, never a moderation state) and
 * their collections (title, description, audience, dates).
 * <p>
 * <b>Erasure:</b> the resources the person created are removed with their file, tags, rules and collection entries
 * ({@link LibraryRetention#remove}); a resource a moderation case holds is only taken out of every read (soft-deleted: its text
 * and file stay as evidence until the case's retention releases it, {@code MODERATION_EVIDENCE}); the person's collections go; rules
 * that name the person as an audience are removed. Nothing of a school under a legal hold is touched ({@code LEGAL_HOLD}). A school
 * approves the request first (it holds a staff record of the person), and sees nothing of its library change for others. The
 * attestation of rights and a takedown on <em>another</em> person's resource keep only a user id, which the identity hook
 * anonymizes.
 */
@Component
class LibraryDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final LibraryRetention retention;

	private final Clock clock;

	LibraryDataSubject(JdbcClient jdbc, LibraryRetention retention, Clock clock) {
		this.jdbc = jdbc;
		this.retention = retention;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "library";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		List<Map<String, Object>> resources = this.jdbc.sql("""
				select id, school_id, owner_type, title, description, resource_type, media_id, external_url, language_code, author_name,
				       publisher, isbn, license_type, license_details, is_downloadable, status, published_at, created_at
				from library_resources where created_by = :id and deleted_at is null order by created_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("ownedBy", rs.getString("owner_type"));
				row.put("title", rs.getString("title"));
				put(row, "description", rs.getString("description"));
				row.put("type", rs.getString("resource_type"));
				put(row, "fileId", (rs.getObject("media_id") != null) ? rs.getObject("media_id").toString() : null);
				put(row, "link", rs.getString("external_url"));
				put(row, "language", rs.getString("language_code"));
				put(row, "author", rs.getString("author_name"));
				put(row, "publisher", rs.getString("publisher"));
				put(row, "isbn", rs.getString("isbn"));
				row.put("license", rs.getString("license_type"));
				put(row, "licenseDetails", rs.getString("license_details"));
				row.put("downloadable", rs.getBoolean("is_downloadable"));
				row.put("status", rs.getString("status"));
				put(row, "publishedAt", instant(rs.getTimestamp("published_at")));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		List<Map<String, Object>> collections = this.jdbc.sql("""
				select id, school_id, title, description, visibility, created_at from resource_collections
				where owner_id = :id and deleted_at is null order by created_at, id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("title", rs.getString("title"));
				put(row, "description", rs.getString("description"));
				row.put("audience", rs.getString("visibility"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		if (resources.isEmpty() && collections.isEmpty()) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("resources", resources);
		data.put("collections", collections);
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = false;
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		record Row(UUID id, UUID schoolId, boolean held, boolean deleted) {
		}
		// only the person's own (TEACHER-owned) resources: a SCHOOL-owned resource belongs to the school's library and stays; its
		// created_by then points at the anonymized account only (the account row is anonymized, never deleted)
		List<Row> own = this.jdbc.sql("""
				select id, school_id, moderation_case_id is not null, deleted_at is not null
				from library_resources where created_by = :id and owner_type = 'TEACHER' order by id for update""")
			.param("id", id)
			.query((rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getBoolean(3), rs.getBoolean(4)))
			.list();
		Timestamp now = Timestamp.from(this.clock.instant());
		for (Row row : own) {
			if (context.schoolHeld(row.schoolId())) {
				kept.add(RetainedReason.LEGAL_HOLD);
				continue;
			}
			any = true;
			if (row.held()) {
				// evidence hold: out of every read, the text and file stay until the case's retention ends (U-27)
				if (!row.deleted()) {
					this.jdbc.sql("update library_resources set deleted_at = :now, updated_at = :now, version = version + 1 where id = :id")
						.param("now", now)
						.param("id", row.id())
						.update();
				}
				kept.add(RetainedReason.MODERATION_EVIDENCE);
				continue;
			}
			this.retention.remove(row.id());
		}
		int collections = this.jdbc.sql("delete from resource_collections where owner_id = :id and not (school_id = any(:held))")
			.param("id", id)
			.param("held", held)
			.update();
		int rules = this.jdbc.sql("delete from resource_access_rules where user_id = :id and not (school_id = any(:held))")
			.param("id", id)
			.param("held", held)
			.update();
		boolean heldCollections = this.jdbc.sql("""
				select exists (select 1 from resource_collections where owner_id = :id)
				    or exists (select 1 from resource_access_rules where user_id = :id)""")
			.param("id", id)
			.query(Boolean.class)
			.single();
		if (heldCollections) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		return ErasureResult.of(any || collections + rules > 0, kept);
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, value);
		}
	}

	private static String instant(Timestamp ts) {
		return (ts != null) ? ts.toInstant().toString() : null;
	}

}
