package com.nemaz.school.library.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.library.application.LibraryModels.CollectionDetail;
import com.nemaz.school.library.application.LibraryModels.CollectionItemsRequest;
import com.nemaz.school.library.application.LibraryModels.CollectionRequest;
import com.nemaz.school.library.application.LibraryModels.CollectionView;
import com.nemaz.school.library.application.LibraryRows.ResourceRow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Collections: a staff member's ordered list of resources of the school ("Term 1 revision"), PRIVATE or visible to the whole school.
 * A collection never widens access: whoever opens it sees only the resources the one library predicate lets them read, so a draft
 * or a resource shared with another class is simply not there for them. Only staff and managers create collections; the owner
 * changes them (a manager may also delete a SCHOOL one).
 */
@Service
public class LibraryCollectionService {

	private final JdbcClient jdbc;

	private final Clock clock;

	private final AuditLog audit;

	private final LibraryAccess access;

	private final LibraryVisibility visibility;

	private final LibraryResourceQueries queries;

	LibraryCollectionService(JdbcClient jdbc, Clock clock, AuditLog audit, LibraryAccess access, LibraryVisibility visibility,
			LibraryResourceQueries queries) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.audit = audit;
		this.access = access;
		this.visibility = visibility;
		this.queries = queries;
	}

	private record CollectionRow(UUID id, UUID schoolId, UUID ownerId, String title, String description, String visibility,
			java.time.Instant createdAt, java.time.Instant updatedAt, int version) {
	}

	private static final String COLUMNS = "c.id, c.school_id, c.owner_id, c.title, c.description, c.visibility, c.created_at, c.updated_at, c.version";

	private static CollectionRow row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new CollectionRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "owner_id"), rs.getString("title"),
				rs.getString("description"), rs.getString("visibility"), Rows.instant(rs, "created_at"), Rows.instant(rs, "updated_at"),
				rs.getInt("version"));
	}

	@Transactional(readOnly = true)
	public CursorPage<CollectionView> list(CurrentUser user, UUID schoolId, String cursor, Integer limit) {
		this.access.requireMember(user, schoolId);
		int size = Cursors.clampLimit(limit);
		Map<String, Object> params = new HashMap<>();
		params.put("school", schoolId);
		params.put("me", user.userId());
		StringBuilder where = new StringBuilder("c.school_id = :school and c.deleted_at is null and (c.owner_id = :me or c.visibility = 'SCHOOL')");
		if (cursor != null) {
			try {
				params.put("after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			where.append(" and c.id < :after");
		}
		List<CollectionRow> rows = this.jdbc.sql("select " + COLUMNS + " from resource_collections c where " + where + " order by c.id desc limit :n")
			.params(params)
			.param("n", size + 1)
			.query(LibraryCollectionService::row)
			.list();
		CursorPage<CollectionRow> page = CursorPage.fromOverfetch(rows, size, (r) -> Cursors.encode(r.id().toString()));
		return new CursorPage<>(page.items().stream().map((r) -> view(user, r)).toList(), page.nextCursor());
	}

	@Transactional(readOnly = true)
	public CollectionDetail get(CurrentUser user, UUID schoolId, UUID collectionId) {
		this.access.requireMember(user, schoolId);
		CollectionRow row = readable(user, schoolId, collectionId);
		SqlFragment visible = this.visibility.visible(user, "r");
		List<ResourceRow> resources = this.jdbc.sql("select " + LibraryRows.COLUMNS + " from resource_collection_items i"
				+ " join library_resources r on r.id = i.resource_id where i.collection_id = :c and (" + visible.sql()
				+ ") order by i.sort_order, r.id")
			.param("c", collectionId)
			.params(visible.params())
			.query(LibraryRows::resource)
			.list();
		return new CollectionDetail(view(user, row), this.queries.views(user, resources, false));
	}

	@Transactional
	public CollectionView create(CurrentUser user, UUID schoolId, CollectionRequest request) {
		this.access.requireContributor(user, schoolId);
		String title = LibraryRules.title(request.title());
		String description = LibraryRules.text(request.description(), 2000, "library.text_too_long");
		String visibility = visibility(request.visibility(), "PRIVATE");
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into resource_collections (id, school_id, owner_id, title, description, visibility)
				values (:id, :school, :owner, :title, :description, :visibility)""")
			.param("id", id)
			.param("school", schoolId)
			.param("owner", user.userId())
			.param("title", title)
			.param("description", description)
			.param("visibility", visibility)
			.update();
		this.audit.record(AuditEntry.of("library.collection.create", AuditOutcome.SUCCESS).target("library_collection", id).school(schoolId));
		return view(user, find(id));
	}

	@Transactional
	public CollectionView update(CurrentUser user, UUID schoolId, UUID collectionId, CollectionRequest request) {
		CollectionRow row = ownedBy(user, schoolId, collectionId);
		String title = (request.title() == null) ? row.title() : LibraryRules.title(request.title());
		String description = (request.description() == null) ? row.description()
				: LibraryRules.text(request.description(), 2000, "library.text_too_long");
		String visibility = visibility(request.visibility(), row.visibility());
		this.jdbc.sql("""
				update resource_collections set title = :title, description = :description, visibility = :visibility,
				       updated_at = :now, version = version + 1 where id = :id""")
			.param("title", title)
			.param("description", description)
			.param("visibility", visibility)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", collectionId)
			.update();
		this.audit.record(AuditEntry.of("library.collection.update", AuditOutcome.SUCCESS).target("library_collection", collectionId).school(schoolId));
		return view(user, find(collectionId));
	}

	@Transactional
	public void delete(CurrentUser user, UUID schoolId, UUID collectionId) {
		this.access.requireMember(user, schoolId);
		CollectionRow row = readable(user, schoolId, collectionId);
		boolean allowed = row.ownerId().equals(user.userId()) || ("SCHOOL".equals(row.visibility()) && this.access.manager(user, schoolId));
		if (!allowed) {
			throw ApiException.forbidden("library.edit_denied");
		}
		this.jdbc.sql("update resource_collections set deleted_at = :now, updated_at = :now, version = version + 1 where id = :id")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", collectionId)
			.update();
		this.audit.record(AuditEntry.of("library.collection.delete", AuditOutcome.SUCCESS).target("library_collection", collectionId).school(schoolId));
	}

	/** Makes the collection's resources exactly these, in this order; each must be one the owner can read in this school. */
	@Transactional
	public CollectionDetail setItems(CurrentUser user, UUID schoolId, UUID collectionId, CollectionItemsRequest request) {
		CollectionRow row = ownedBy(user, schoolId, collectionId);
		List<UUID> requested = (request == null || request.resourceIds() == null) ? List.of() : request.resourceIds();
		Set<UUID> ids = new LinkedHashSet<>(requested);
		if (ids.size() > LibraryModels.MAX_COLLECTION_ITEMS) {
			throw ApiException.unprocessable("library.too_many_items", LibraryModels.MAX_COLLECTION_ITEMS);
		}
		for (UUID id : ids) {
			if (this.visibility.find(user, id).filter((r) -> r.schoolId().equals(schoolId)).isEmpty()) {
				throw ApiException.unprocessable("library.item_invalid");
			}
		}
		this.jdbc.sql("delete from resource_collection_items where collection_id = :c").param("c", collectionId).update();
		int position = 0;
		for (UUID id : ids) {
			this.jdbc.sql("insert into resource_collection_items (collection_id, school_id, resource_id, sort_order) values (:c, :school, :r, :n)")
				.param("c", collectionId)
				.param("school", schoolId)
				.param("r", id)
				.param("n", position++)
				.update();
		}
		this.jdbc.sql("update resource_collections set updated_at = :now, version = version + 1 where id = :id")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", collectionId)
			.update();
		this.audit.record(AuditEntry.of("library.collection.items", AuditOutcome.SUCCESS)
			.target("library_collection", collectionId)
			.school(schoolId)
			.metadata("items", ids.size()));
		return get(user, schoolId, row.id());
	}

	// ---------------------------------------------------------------------------------------------------------------

	private static String visibility(String raw, String fallback) {
		if (raw == null) {
			return fallback;
		}
		String value = raw.trim().toUpperCase(Locale.ROOT);
		if (!Set.of("PRIVATE", "SCHOOL").contains(value)) {
			throw ApiException.unprocessable("library.visibility_invalid");
		}
		return value;
	}

	private CollectionRow find(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from resource_collections c where c.id = :id and c.deleted_at is null")
			.param("id", id)
			.query(LibraryCollectionService::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("library.collection_not_found"));
	}

	/** A collection of this school the user may open: their own, or one shared with the school. 404 for anything else. */
	private CollectionRow readable(CurrentUser user, UUID schoolId, UUID collectionId) {
		return this.jdbc.sql("select " + COLUMNS + " from resource_collections c where c.id = :id and c.school_id = :school"
				+ " and c.deleted_at is null and (c.owner_id = :me or c.visibility = 'SCHOOL')")
			.param("id", collectionId)
			.param("school", schoolId)
			.param("me", user.userId())
			.query(LibraryCollectionService::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("library.collection_not_found"));
	}

	/** The user's own collection (a collection they only read is 403). Locks the row. */
	private CollectionRow ownedBy(CurrentUser user, UUID schoolId, UUID collectionId) {
		this.access.requireMember(user, schoolId);
		CollectionRow row = readable(user, schoolId, collectionId);
		if (!row.ownerId().equals(user.userId())) {
			throw ApiException.forbidden("library.edit_denied");
		}
		this.access.requireContributor(user, schoolId);
		this.jdbc.sql("select 1 from resource_collections where id = :id for update").param("id", collectionId).query().listOfRows();
		return row;
	}

	private CollectionView view(CurrentUser user, CollectionRow row) {
		SqlFragment visible = this.visibility.visible(user, "r");
		int count = this.jdbc.sql("select count(*) from resource_collection_items i join library_resources r on r.id = i.resource_id"
				+ " where i.collection_id = :c and (" + visible.sql() + ")")
			.param("c", row.id())
			.params(visible.params())
			.query(Integer.class)
			.single();
		return new CollectionView(row.id(), row.title(), row.description(), row.visibility(), row.ownerId().equals(user.userId()),
				count, row.createdAt(), row.updatedAt(), row.version());
	}

}
