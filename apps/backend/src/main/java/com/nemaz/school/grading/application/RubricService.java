package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.grading.application.GradingModels.CriterionRequest;
import com.nemaz.school.grading.application.GradingModels.CriterionView;
import com.nemaz.school.grading.application.GradingModels.LevelRequest;
import com.nemaz.school.grading.application.GradingModels.LevelView;
import com.nemaz.school.grading.application.GradingModels.RubricRequest;
import com.nemaz.school.grading.application.GradingModels.RubricView;
import com.nemaz.school.grading.application.GradingModels.RubricVisibility;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rubrics (Database_Design §4.22): criteria with levels worth points, owned by a teacher of the school (or written by a grading
 * manager), PRIVATE to the owner or shared with the SCHOOL's teachers. The points of a mark are the level's points times the
 * criterion's weight, summed; the most a rubric gives is {@link #maxPoints}. A rubric that an assessment uses cannot change (its
 * results point at its levels). A rubric the caller may not see is 404, like an unknown id.
 */
@Service
@Transactional
public class RubricService {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	RubricService(JdbcClient jdbc, AuditLog audit, GradingAccess access) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
	}

	/** The structure of a rubric, as the scoring of results needs it. */
	record Structure(UUID id, Map<UUID, BigDecimal> weights, Map<UUID, Map<UUID, BigDecimal>> pointsByCriterionAndLevel) {

		BigDecimal max() {
			BigDecimal total = BigDecimal.ZERO;
			for (Map.Entry<UUID, BigDecimal> c : this.weights.entrySet()) {
				BigDecimal best = this.pointsByCriterionAndLevel.get(c.getKey()).values().stream().max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
				total = total.add(best.multiply(c.getValue()));
			}
			return total.setScale(2, RoundingMode.HALF_UP);
		}

	}

	@Transactional(readOnly = true)
	public List<RubricView> list(CurrentUser user, UUID schoolId) {
		boolean manage = this.access.canManage(user, schoolId);
		return views(user, schoolId, this.jdbc.sql("""
				select id, owner_id, title, description, visibility from assessment_rubrics
				where school_id = :school and (:manage or owner_id = :user or visibility = 'SCHOOL')
				order by lower(title), id limit 500""")
			.param("school", schoolId)
			.param("manage", manage)
			.param("user", user.userId())
			.query(RubricService::header)
			.list());
	}

	@Transactional(readOnly = true)
	public RubricView get(CurrentUser user, UUID schoolId, UUID rubricId) {
		return views(user, schoolId, List.of(visible(user, schoolId, rubricId))).getFirst();
	}

	public RubricView create(CurrentUser user, UUID schoolId, RubricRequest r) {
		if (!this.access.canManage(user, schoolId) && !this.access.isActiveTeacher(schoolId, user.userId())) {
			throw ApiException.forbidden("grading.not_allowed");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into assessment_rubrics (id, school_id, owner_id, title, description, visibility)
				values (:id, :school, :owner, :title, :description, :visibility)""")
			.param("id", id)
			.param("school", schoolId)
			.param("owner", user.userId())
			.param("title", clean(r.title()))
			.param("description", blankToNull(r.description()))
			.param("visibility", visibility(r).name())
			.update();
		insertCriteria(id, r.criteria());
		this.audit.record(AuditEntry.of("grading.rubric.create", AuditOutcome.SUCCESS)
			.target("assessment_rubric", id)
			.school(schoolId)
			.metadata("criteria", r.criteria().size()));
		return get(user, schoolId, id);
	}

	/** Replaces a rubric of the caller (or any, for a grading manager) that no assessment uses yet. */
	public RubricView update(CurrentUser user, UUID schoolId, UUID rubricId, RubricRequest r) {
		Header h = writable(user, schoolId, rubricId);
		if (inUse(h.id())) {
			throw ApiException.conflict("grading.rubric_in_use");
		}
		this.jdbc.sql("""
				update assessment_rubrics set title = :title, description = :description, visibility = :visibility,
				       updated_at = now(), version = version + 1 where id = :id""")
			.param("title", clean(r.title()))
			.param("description", blankToNull(r.description()))
			.param("visibility", visibility(r).name())
			.param("id", rubricId)
			.update();
		this.jdbc.sql("delete from rubric_criteria where rubric_id = :id").param("id", rubricId).update();
		insertCriteria(rubricId, r.criteria());
		this.audit.record(AuditEntry.of("grading.rubric.update", AuditOutcome.SUCCESS)
			.target("assessment_rubric", rubricId)
			.school(schoolId)
			.metadata("criteria", r.criteria().size()));
		return get(user, schoolId, rubricId);
	}

	public void delete(CurrentUser user, UUID schoolId, UUID rubricId) {
		Header h = writable(user, schoolId, rubricId);
		if (inUse(h.id())) {
			throw ApiException.conflict("grading.rubric_in_use");
		}
		this.jdbc.sql("delete from assessment_rubrics where id = :id").param("id", rubricId).update();
		this.audit.record(AuditEntry.of("grading.rubric.delete", AuditOutcome.SUCCESS).target("assessment_rubric", rubricId).school(schoolId));
	}

	/** The structure of a rubric the user may use in an assessment of the school (404 {@code grading.rubric_not_found} otherwise). */
	Structure structure(CurrentUser user, UUID schoolId, UUID rubricId) {
		Header h = visible(user, schoolId, rubricId);
		return structureOf(h.id());
	}

	/** The structure of a rubric the user may use, or null when it is not theirs to use (an assessment names it: 400, not 404). */
	Structure usable(CurrentUser user, UUID schoolId, UUID rubricId) {
		try {
			return structure(user, schoolId, rubricId);
		}
		catch (ApiException ex) {
			return null;
		}
	}

	Structure structureOf(UUID rubricId) {
		Map<UUID, BigDecimal> weights = new LinkedHashMap<>();
		Map<UUID, Map<UUID, BigDecimal>> levels = new LinkedHashMap<>();
		this.jdbc.sql("select id, weight from rubric_criteria where rubric_id = :id order by sort_order")
			.param("id", rubricId)
			.query((rs, i) -> {
				weights.put(Rows.uuid(rs, "id"), rs.getBigDecimal("weight"));
				levels.put(Rows.uuid(rs, "id"), new LinkedHashMap<>());
				return 0;
			})
			.list();
		this.jdbc.sql("""
				select l.id, l.criterion_id, l.points from rubric_levels l join rubric_criteria c on c.id = l.criterion_id
				where c.rubric_id = :id""")
			.param("id", rubricId)
			.query((rs, i) -> {
				levels.get(Rows.uuid(rs, "criterion_id")).put(Rows.uuid(rs, "id"), rs.getBigDecimal("points"));
				return 0;
			})
			.list();
		return new Structure(rubricId, weights, levels);
	}

	// --- internals --------------------------------------------------------------------------------------

	private record Header(UUID id, UUID ownerId, String title, String description, RubricVisibility visibility) {
	}

	private static Header header(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Header(Rows.uuid(rs, "id"), Rows.uuid(rs, "owner_id"), rs.getString("title"), rs.getString("description"),
				RubricVisibility.valueOf(rs.getString("visibility")));
	}

	private Header visible(CurrentUser user, UUID schoolId, UUID rubricId) {
		boolean manage = this.access.canManage(user, schoolId);
		return this.jdbc.sql("""
				select id, owner_id, title, description, visibility from assessment_rubrics
				where id = :id and school_id = :school and (:manage or owner_id = :user or visibility = 'SCHOOL')""")
			.param("id", rubricId)
			.param("school", schoolId)
			.param("manage", manage)
			.param("user", user.userId())
			.query(RubricService::header)
			.optional()
			.orElseThrow(() -> ApiException.notFound("grading.rubric_not_found"));
	}

	/** The rubric for a change: the owner or a grading manager; one that is only shared with the caller is 403. */
	private Header writable(CurrentUser user, UUID schoolId, UUID rubricId) {
		Header h = visible(user, schoolId, rubricId);
		if (!h.ownerId().equals(user.userId()) && !this.access.canManage(user, schoolId)) {
			throw ApiException.forbidden("grading.not_allowed");
		}
		return h;
	}

	private boolean inUse(UUID rubricId) {
		return this.jdbc.sql("select exists (select 1 from assessments where rubric_id = :id)")
			.param("id", rubricId)
			.query(Boolean.class)
			.single();
	}

	private static RubricVisibility visibility(RubricRequest r) {
		return (r.visibility() != null) ? r.visibility() : RubricVisibility.PRIVATE;
	}

	private static String clean(String text) {
		String cleaned = PlainText.clean(text);
		if (cleaned.isEmpty()) {
			throw ApiException.badRequest("grading.text_required");
		}
		return cleaned;
	}

	private static String blankToNull(String text) {
		String cleaned = PlainText.clean(text);
		return cleaned.isEmpty() ? null : cleaned;
	}

	private void insertCriteria(UUID rubricId, List<CriterionRequest> criteria) {
		int order = 1;
		for (CriterionRequest c : criteria) {
			UUID criterion = Ids.newId();
			this.jdbc.sql("""
					insert into rubric_criteria (id, rubric_id, title, description, weight, sort_order)
					values (:id, :rubric, :title, :description, :weight, :order)""")
				.param("id", criterion)
				.param("rubric", rubricId)
				.param("title", clean(c.title()))
				.param("description", blankToNull(c.description()))
				.param("weight", (c.weight() != null) ? c.weight() : BigDecimal.ONE)
				.param("order", order++)
				.update();
			int levelOrder = 1;
			for (LevelRequest l : c.levels()) {
				this.jdbc.sql("""
						insert into rubric_levels (criterion_id, label, points, description, sort_order)
						values (:criterion, :label, :points, :description, :order)""")
					.param("criterion", criterion)
					.param("label", clean(l.label()))
					.param("points", l.points())
					.param("description", blankToNull(l.description()))
					.param("order", levelOrder++)
					.update();
			}
		}
	}

	private List<RubricView> views(CurrentUser user, UUID schoolId, List<Header> headers) {
		if (headers.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = headers.stream().map(Header::id).toList();
		Map<UUID, List<CriterionView>> criteria = new LinkedHashMap<>();
		Map<UUID, List<LevelView>> levels = new LinkedHashMap<>();
		this.jdbc.sql("""
				select l.id, l.criterion_id, l.label, l.points, l.description, l.sort_order from rubric_levels l
				join rubric_criteria c on c.id = l.criterion_id where c.rubric_id in (:ids) order by l.criterion_id, l.sort_order""")
			.param("ids", ids)
			.query((rs, i) -> {
				levels.computeIfAbsent(Rows.uuid(rs, "criterion_id"), (k) -> new ArrayList<>())
					.add(new LevelView(Rows.uuid(rs, "id"), rs.getString("label"), rs.getBigDecimal("points"), rs.getString("description"),
							rs.getInt("sort_order")));
				return 0;
			})
			.list();
		Map<UUID, BigDecimal> max = new LinkedHashMap<>();
		this.jdbc.sql("select id, rubric_id, title, description, weight, sort_order from rubric_criteria where rubric_id in (:ids) order by rubric_id, sort_order")
			.param("ids", ids)
			.query((rs, i) -> {
				UUID id = Rows.uuid(rs, "id");
				List<LevelView> own = levels.getOrDefault(id, List.of());
				UUID rubric = Rows.uuid(rs, "rubric_id");
				BigDecimal best = own.stream().map(LevelView::points).max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
				max.merge(rubric, best.multiply(rs.getBigDecimal("weight")), BigDecimal::add);
				criteria.computeIfAbsent(rubric, (k) -> new ArrayList<>())
					.add(new CriterionView(id, rs.getString("title"), rs.getString("description"), rs.getBigDecimal("weight"), rs.getInt("sort_order"), own));
				return 0;
			})
			.list();
		List<UUID> used = this.jdbc.sql("select distinct rubric_id from assessments where rubric_id in (:ids)").param("ids", ids).query(UUID.class).list();
		return headers.stream()
			.map((h) -> new RubricView(h.id(), h.title(), h.description(), h.visibility(), h.ownerId(), h.ownerId().equals(user.userId()),
					max.getOrDefault(h.id(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP), used.contains(h.id()),
					criteria.getOrDefault(h.id(), List.of())))
			.toList();
	}

}
