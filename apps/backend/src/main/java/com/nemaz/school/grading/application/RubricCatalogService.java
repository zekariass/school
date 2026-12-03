package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.RubricCatalog;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The port {@link RubricCatalog}: the same visibility rule as {@link RubricService} (the owner, a grading manager, or any reader
 * when the rubric is shared with the SCHOOL), written as one non-throwing read so that a caller in its own transaction can use it.
 * The rubric text is the teacher's, not a child's: it does not need the {@code grading} feature of the school (that gates assessments).
 */
@Service
class RubricCatalogService implements RubricCatalog {

	private final JdbcClient jdbc;

	private final GradingAccess access;

	RubricCatalogService(JdbcClient jdbc, GradingAccess access) {
		this.jdbc = jdbc;
		this.access = access;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<RubricSnapshot> usable(CurrentUser user, UUID schoolId, UUID rubricId) {
		boolean manage = this.access.canManage(user, schoolId);
		Optional<String> title = this.jdbc.sql("""
				select title from assessment_rubrics
				where id = :id and school_id = :school and (:manage or owner_id = :user or visibility = 'SCHOOL')""")
			.param("id", rubricId)
			.param("school", schoolId)
			.param("manage", manage)
			.param("user", user.userId())
			.query(String.class)
			.optional();
		if (title.isEmpty()) {
			return Optional.empty();
		}
		Map<UUID, List<LevelSnapshot>> levels = new LinkedHashMap<>();
		this.jdbc.sql("""
				select l.id, l.criterion_id, l.label, l.points from rubric_levels l join rubric_criteria c on c.id = l.criterion_id
				where c.rubric_id = :id order by l.criterion_id, l.sort_order""")
			.param("id", rubricId)
			.query((rs, i) -> {
				levels.computeIfAbsent(Rows.uuid(rs, "criterion_id"), (k) -> new ArrayList<>())
					.add(new LevelSnapshot(Rows.uuid(rs, "id"), rs.getString("label"), rs.getBigDecimal("points")));
				return 0;
			})
			.list();
		List<CriterionSnapshot> criteria = this.jdbc.sql("select id, title, weight from rubric_criteria where rubric_id = :id order by sort_order")
			.param("id", rubricId)
			.query((rs, i) -> {
				UUID id = Rows.uuid(rs, "id");
				BigDecimal weight = rs.getBigDecimal("weight");
				return new CriterionSnapshot(id, rs.getString("title"), weight, levels.getOrDefault(id, List.of()));
			})
			.list();
		return Optional.of(new RubricSnapshot(rubricId, title.get(), criteria));
	}

}
