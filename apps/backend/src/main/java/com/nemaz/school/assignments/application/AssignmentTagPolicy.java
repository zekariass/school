package com.nemaz.school.assignments.application;

import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTargetPolicy;
import com.nemaz.school.curriculum.CurriculumTargetType;

import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may read and change the learning-objective tags of an assignment (M16a port, M17 follow-up): the same predicates as the
 * assignment's own read and edit rules, never a second copy. <b>Read</b>: whoever may read the assignment
 * ({@link AssignmentAudience#readable}). <b>Tag</b>: the assignment's reviewing teachers (LEAD, CO_TEACHER, the SUBJECT_TEACHER of its
 * subject) unless it is ARCHIVED. An unknown id answers false, like an assignment nobody may see.
 */
@Component
@Transactional(readOnly = true)
class AssignmentTagPolicy implements CurriculumTargetPolicy {

	private final JdbcClient jdbc;

	private final AssignmentAudience audience;

	AssignmentTagPolicy(JdbcClient jdbc, @Lazy AssignmentAudience audience) {
		this.jdbc = jdbc;
		this.audience = audience;
	}

	@Override
	public CurriculumTargetType targetType() {
		return CurriculumTargetType.ASSIGNMENT;
	}

	@Override
	public boolean canRead(CurrentUser user, UUID targetId) {
		SqlFragment visible = this.audience.readable(user, "a");
		return this.jdbc.sql("select exists (select 1 from assignments a where a.id = :id and (" + visible.sql() + "))")
			.param("id", targetId)
			.params(visible.params())
			.query(Boolean.class)
			.single();
	}

	@Override
	public boolean canTag(CurrentUser user, UUID targetId) {
		SqlFragment reviewers = this.audience.reviewers(user, "a");
		return this.jdbc.sql("select exists (select 1 from assignments a where a.id = :id and a.status <> 'ARCHIVED' and (" + reviewers.sql() + "))")
			.param("id", targetId)
			.params(reviewers.params())
			.query(Boolean.class)
			.single();
	}

	@Override
	public Optional<UUID> schoolOf(UUID targetId) {
		return this.jdbc.sql("select school_id from assignments where id = :id").param("id", targetId).query(UUID.class).optional();
	}

}
