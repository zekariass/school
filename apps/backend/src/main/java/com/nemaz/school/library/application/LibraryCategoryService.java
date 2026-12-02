package com.nemaz.school.library.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.library.application.LibraryModels.CategoryRequest;
import com.nemaz.school.library.application.LibraryModels.CategoryView;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The school's resource categories (a tree: Mathematics, Mathematics > Algebra). Members read them; {@code school.library.manage}
 * writes them. A category with resources or sub-categories cannot be deleted.
 */
@Service
public class LibraryCategoryService {

	private static final TypeReference<Map<String, String>> NAMES = new TypeReference<>() {
	};

	private static final int MAX_CATEGORIES = 500;

	private final JdbcClient jdbc;

	private final Clock clock;

	private final AuditLog audit;

	private final LibraryAccess access;

	private final JsonMapper json;

	LibraryCategoryService(JdbcClient jdbc, Clock clock, AuditLog audit, LibraryAccess access, JsonMapper json) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.audit = audit;
		this.access = access;
		this.json = json;
	}

	@Transactional(readOnly = true)
	public List<CategoryView> list(CurrentUser user, UUID schoolId) {
		this.access.requireMember(user, schoolId);
		return this.jdbc.sql("select id, parent_id, name_i18n::text as names, sort_order from resource_categories where school_id = :school order by sort_order, id")
			.param("school", schoolId)
			.query((rs, i) -> view(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class), rs.getString("names"), rs.getInt("sort_order")))
			.list();
	}

	@Transactional
	public CategoryView create(CurrentUser user, UUID schoolId, CategoryRequest request) {
		this.access.requireManager(user, schoolId);
		Map<String, String> name = LibraryRules.categoryName(request.name());
		int sort = sortOrder(request.sortOrder());
		int count = this.jdbc.sql("select count(*) from resource_categories where school_id = :school").param("school", schoolId).query(Integer.class).single();
		if (count >= MAX_CATEGORIES) {
			throw ApiException.unprocessable("library.too_many_categories", MAX_CATEGORIES);
		}
		requireParent(schoolId, null, request.parentId());
		UUID id = Ids.newId();
		this.jdbc.sql("insert into resource_categories (id, school_id, parent_id, name_i18n, sort_order) values (:id, :school, :parent, cast(:name as jsonb), :sort)")
			.param("id", id)
			.param("school", schoolId)
			.param("parent", request.parentId())
			.param("name", write(name))
			.param("sort", sort)
			.update();
		this.audit.record(AuditEntry.of("library.category.create", AuditOutcome.SUCCESS).target("library_category", id).school(schoolId));
		return new CategoryView(id, request.parentId(), name, sort);
	}

	@Transactional
	public CategoryView update(CurrentUser user, UUID schoolId, UUID categoryId, CategoryRequest request) {
		this.access.requireManager(user, schoolId);
		CategoryView current = find(schoolId, categoryId);
		Map<String, String> name = (request.name() == null) ? current.name() : LibraryRules.categoryName(request.name());
		int sort = (request.sortOrder() == null) ? current.sortOrder() : sortOrder(request.sortOrder());
		UUID parent = (request.parentId() == null) ? current.parentId() : request.parentId();
		if (!java.util.Objects.equals(parent, current.parentId())) {
			requireParent(schoolId, categoryId, parent);
		}
		this.jdbc.sql("""
				update resource_categories set parent_id = :parent, name_i18n = cast(:name as jsonb), sort_order = :sort,
				       updated_at = :now, version = version + 1 where id = :id and school_id = :school""")
			.param("parent", parent)
			.param("name", write(name))
			.param("sort", sort)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", categoryId)
			.param("school", schoolId)
			.update();
		this.audit.record(AuditEntry.of("library.category.update", AuditOutcome.SUCCESS).target("library_category", categoryId).school(schoolId));
		return new CategoryView(categoryId, parent, name, sort);
	}

	@Transactional
	public void delete(CurrentUser user, UUID schoolId, UUID categoryId) {
		this.access.requireManager(user, schoolId);
		find(schoolId, categoryId);
		boolean inUse = this.jdbc.sql("""
				select exists (select 1 from library_resources where category_id = :id and deleted_at is null)
				    or exists (select 1 from resource_categories where parent_id = :id)""")
			.param("id", categoryId)
			.query(Boolean.class)
			.single();
		if (inUse) {
			throw ApiException.conflict("library.category_in_use");
		}
		// resources deleted earlier may still name it: let go of them first
		this.jdbc.sql("update library_resources set category_id = null where category_id = :id").param("id", categoryId).update();
		this.jdbc.sql("delete from resource_categories where id = :id and school_id = :school").param("id", categoryId).param("school", schoolId).update();
		this.audit.record(AuditEntry.of("library.category.delete", AuditOutcome.SUCCESS).target("library_category", categoryId).school(schoolId));
	}

	private CategoryView find(UUID schoolId, UUID categoryId) {
		return this.jdbc.sql("select id, parent_id, name_i18n::text as names, sort_order from resource_categories where id = :id and school_id = :school")
			.param("id", categoryId)
			.param("school", schoolId)
			.query((rs, i) -> view(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class), rs.getString("names"), rs.getInt("sort_order")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("library.category_not_found"));
	}

	/** The parent is a category of this school and the category is not its own ancestor. */
	private void requireParent(UUID schoolId, UUID categoryId, UUID parentId) {
		if (parentId == null) {
			return;
		}
		UUID cursor = parentId;
		for (int depth = 0; depth < 20 && cursor != null; depth++) {
			if (cursor.equals(categoryId)) {
				throw ApiException.unprocessable("library.category_parent_invalid");
			}
			UUID current = cursor;
			var parent = this.jdbc.sql("select parent_id from resource_categories where id = :id and school_id = :school")
				.param("id", current)
				.param("school", schoolId)
				.query((rs, i) -> java.util.Optional.ofNullable(rs.getObject("parent_id", UUID.class)))
				.optional();
			if (parent.isEmpty()) {
				throw ApiException.unprocessable("library.category_parent_invalid");
			}
			cursor = parent.get().orElse(null);
		}
	}

	private static int sortOrder(Integer raw) {
		int value = (raw == null) ? 0 : raw;
		if (value < -1000 || value > 1000) {
			throw ApiException.unprocessable("library.sort_order_invalid");
		}
		return value;
	}

	private String write(Map<String, String> names) {
		return this.json.writeValueAsString(names);
	}

	private CategoryView view(UUID id, UUID parent, String names, int sort) {
		return new CategoryView(id, parent, this.json.readValue(names, NAMES), sort);
	}

}
