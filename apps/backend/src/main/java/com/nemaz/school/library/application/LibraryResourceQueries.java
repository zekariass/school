package com.nemaz.school.library.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.library.application.LibraryModels.ResourceCapabilities;
import com.nemaz.school.library.application.LibraryModels.ResourceView;
import com.nemaz.school.library.application.LibraryModels.RuleView;
import com.nemaz.school.library.application.LibraryRows.ResourceRow;
import com.nemaz.school.media.MediaKind;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.media.MediaSummary;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads of the library: the lists and single reads all go through {@link LibraryVisibility#visible} (one SQL predicate), the
 * answers carry what the API decided (capabilities, whether the original may be downloaded), and nothing is trimmed on the client.
 * Browse by grade, subject, category, type, language, curriculum objective and text; keyset paged newest first.
 */
@Component
@Transactional(readOnly = true)
public class LibraryResourceQueries {

	/** Most resources of one objective a browse inspects (the tagging port reads at most this many ids). */
	static final int OBJECTIVE_BROWSE_CAP = 200;

	/** The list filters; a null field does not filter. {@code status} null means PUBLISHED. */
	public record Filters(String q, UUID gradeLevelId, UUID subjectId, UUID categoryId, String resourceType, String languageCode,
			UUID objectiveId, boolean mine, String status, String cursor, Integer limit) {
	}

	private final JdbcClient jdbc;

	private final LibraryAccess access;

	private final LibraryVisibility visibility;

	private final MediaService media;

	private final CurriculumTagging tagging;

	LibraryResourceQueries(JdbcClient jdbc, LibraryAccess access, LibraryVisibility visibility, MediaService media, CurriculumTagging tagging) {
		this.jdbc = jdbc;
		this.access = access;
		this.visibility = visibility;
		this.media = media;
		this.tagging = tagging;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// lists

	public CursorPage<ResourceView> list(CurrentUser user, UUID schoolId, Filters filters) {
		SqlFragment visible = this.visibility.visible(user, "r");
		Map<String, Object> params = new HashMap<>(visible.params());
		params.put("school", schoolId);
		StringBuilder where = new StringBuilder("r.school_id = :school and (" + visible.sql() + ")");
		return page(user, filters, where, params, null);
	}

	/** Published resources with a PUBLIC rule, of any school that has the library on. */
	public CursorPage<ResourceView> listPublic(CurrentUser user, Filters filters) {
		List<UUID> schools = this.jdbc.sql("""
				select distinct r.school_id from library_resources r
				join resource_access_rules ar on ar.resource_id = r.id and ar.rule_type = 'PUBLIC'
				where r.status = 'PUBLISHED' and r.deleted_at is null and r.moderation_hidden_at is null""")
			.query(UUID.class)
			.list()
			.stream()
			.filter(this.visibility::featureEnabled)
			.toList();
		if (schools.isEmpty()) {
			return new CursorPage<>(List.of(), null);
		}
		SqlFragment visible = this.visibility.visible(user, "r");
		Map<String, Object> params = new HashMap<>(visible.params());
		params.put("schools", schools);
		StringBuilder where = new StringBuilder("r.school_id in (:schools) and (" + visible.sql() + ")"
				+ " and exists (select 1 from resource_access_rules pr where pr.resource_id = r.id and pr.rule_type = 'PUBLIC')");
		return page(user, filters, where, params, "PUBLISHED");
	}

	private CursorPage<ResourceView> page(CurrentUser user, Filters f, StringBuilder where, Map<String, Object> params,
			String forcedStatus) {
		int limit = Cursors.clampLimit(f.limit());
		String status = (forcedStatus != null) ? forcedStatus : (f.status() == null) ? "PUBLISHED" : f.status();
		if (!Set.of("DRAFT", "PENDING_REVIEW", "PUBLISHED", "TAKEN_DOWN", "ARCHIVED").contains(status)) {
			throw ApiException.badRequest("library.status_invalid");
		}
		where.append(" and r.status = :status");
		params.put("status", status);
		if (f.gradeLevelId() != null) {
			where.append(" and r.grade_level_id = :grade");
			params.put("grade", f.gradeLevelId());
		}
		if (f.subjectId() != null) {
			where.append(" and r.subject_id = :subject");
			params.put("subject", f.subjectId());
		}
		if (f.categoryId() != null) {
			where.append(" and r.category_id = :category");
			params.put("category", f.categoryId());
		}
		if (f.resourceType() != null) {
			where.append(" and r.resource_type = :type");
			params.put("type", LibraryRules.resourceType(f.resourceType()));
		}
		if (f.languageCode() != null) {
			where.append(" and r.language_code = :language");
			params.put("language", f.languageCode().trim());
		}
		if (f.mine()) {
			where.append(" and r.created_by = :me");
			params.put("me", user.userId());
		}
		String q = LibraryRules.searchText(f.q());
		if (q != null) {
			where.append(" and (r.title ilike :pattern escape '\\' or r.title % :q)");
			params.put("pattern", LibraryRules.likePattern(q));
			params.put("q", q);
		}
		if (f.objectiveId() != null) {
			List<UUID> tagged = this.tagging.readableTargets(user, CurriculumTargetType.LIBRARY_RESOURCE, f.objectiveId(),
					OBJECTIVE_BROWSE_CAP);
			if (tagged.isEmpty()) {
				return new CursorPage<>(List.of(), null);
			}
			where.append(" and r.id in (:tagged)");
			params.put("tagged", tagged);
		}
		if (f.cursor() != null) {
			where.append(" and r.id < :after");
			params.put("after", cursorId(f.cursor()));
		}
		List<ResourceRow> rows = this.jdbc.sql("select " + LibraryRows.COLUMNS + " from library_resources r where " + where
				+ " order by r.id desc limit :n")
			.params(params)
			.param("n", limit + 1)
			.query(LibraryRows::resource)
			.list();
		CursorPage<ResourceRow> rowPage = CursorPage.fromOverfetch(rows, limit, (row) -> Cursors.encode(row.id().toString()));
		return new CursorPage<>(views(user, rowPage.items(), false), rowPage.nextCursor());
	}

	private static UUID cursorId(String cursor) {
		try {
			return UUID.fromString(Cursors.decode(cursor, 1).getFirst());
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// single reads

	/** A resource of this school the user may read; 404 {@code library.resource_not_found} for every other reason. */
	ResourceRow readable(CurrentUser user, UUID schoolId, UUID resourceId) {
		return this.visibility.find(user, resourceId)
			.filter((r) -> r.schoolId().equals(schoolId))
			.orElseThrow(() -> ApiException.notFound("library.resource_not_found"));
	}

	public ResourceView get(CurrentUser user, UUID schoolId, UUID resourceId) {
		return views(user, List.of(readable(user, schoolId, resourceId)), true).getFirst();
	}

	/** One resource with a PUBLIC rule of any school with the library on. */
	public ResourceView getPublic(CurrentUser user, UUID resourceId) {
		ResourceRow row = this.visibility.find(user, resourceId)
			.filter((r) -> this.jdbc.sql("select exists (select 1 from resource_access_rules where resource_id = :id and rule_type = 'PUBLIC')")
				.param("id", r.id())
				.query(Boolean.class)
				.single())
			.orElseThrow(() -> ApiException.notFound("library.resource_not_found"));
		return views(user, List.of(row), true).getFirst();
	}

	ResourceView viewOf(CurrentUser user, ResourceRow row) {
		return views(user, List.of(row), true).getFirst();
	}

	List<RuleView> rules(UUID resourceId) {
		return this.jdbc.sql("""
				select id, rule_type, grade_level_id, class_id, user_id, audience_roles from resource_access_rules
				where resource_id = :id order by created_at, id""")
			.param("id", resourceId)
			.query((rs, i) -> new RuleView(rs.getObject("id", UUID.class), rs.getString("rule_type"),
					rs.getObject("grade_level_id", UUID.class), rs.getObject("class_id", UUID.class), rs.getObject("user_id", UUID.class),
					List.of((String[]) rs.getArray("audience_roles").getArray())))
			.list();
	}

	// ---------------------------------------------------------------------------------------------------------------
	// views

	/**
	 * The answers for rows the user may read: files, capabilities and, for a single read ({@code withTags}), the curriculum
	 * objectives (the tagging port asks the owner's policy per resource, so lists leave them out).
	 */
	List<ResourceView> views(CurrentUser user, List<ResourceRow> rows, boolean withTags) {
		if (rows.isEmpty()) {
			return List.of();
		}
		Map<UUID, MediaSummary> files = this.media.summaries(rows.stream().map(ResourceRow::mediaId).filter(java.util.Objects::nonNull).toList());
		Map<UUID, List<ObjectiveTag>> tags = withTags ? this.tagging.tagsOfMany(user, CurriculumTargetType.LIBRARY_RESOURCE,
				rows.stream().map(ResourceRow::id).toList()) : Map.of();
		Map<UUID, Boolean> managers = new HashMap<>();
		Map<UUID, Boolean> staff = new HashMap<>();
		List<ResourceView> views = new ArrayList<>();
		for (ResourceRow row : rows) {
			boolean manager = managers.computeIfAbsent(row.schoolId(), (s) -> this.access.manager(user, s));
			boolean staffMember = staff.computeIfAbsent(row.schoolId(), (s) -> this.access.staff(user, s));
			boolean mine = row.createdBy().equals(user.userId());
			boolean editable = !row.deleted() && !row.hidden() && (manager || (mine && staffMember));
			MediaSummary file = (row.mediaId() != null) ? files.get(row.mediaId()) : null;
			boolean canDownload = file != null && file.kind() != MediaKind.IMAGE && (row.downloadable() || editable || mine);
			ResourceCapabilities capabilities = new ResourceCapabilities(editable,
					editable && ("DRAFT".equals(row.status()) || "ARCHIVED".equals(row.status())), editable,
					manager && !row.hidden() && !"TAKEN_DOWN".equals(row.status()), canDownload,
					row.published() && !mine && !row.hidden());
			boolean seesReason = editable || mine || manager;
			views.add(new ResourceView(row.id(), row.schoolId(), row.title(), row.description(), row.resourceType(), row.ownerType(),
					row.status(), file, row.externalUrl(), row.languageCode(), row.gradeLevelId(), row.subjectId(), row.categoryId(),
					row.authorName(), row.publisher(), row.isbn(), row.licenseType(), row.licenseDetails(), row.downloadable(),
					row.rightsConfirmedAt() != null, row.publishedAt(), row.createdAt(), row.updatedAt(), row.version(), mine,
					seesReason ? row.takedownReason() : null, row.hidden(), tags.getOrDefault(row.id(), List.of()), capabilities));
		}
		return views;
	}

}
