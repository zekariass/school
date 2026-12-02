package com.nemaz.school.grading.application;

import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTargetPolicy;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Who may read and tag an assessment with learning objectives (the {@link CurriculumTargetPolicy} of {@code ASSESSMENT}): the same
 * rule as the gradebook ({@link GradingAccess#findClassRights}), not a second copy. Reading needs the right to read the
 * assessment's subject in its class; tagging needs the right to write it, and an assessment whose results are published, or whose
 * class is archived, takes no new tags (the evidence is fed when the results are published). An unknown id and an assessment the
 * user may not read both answer {@code false}.
 */
@Component
class AssessmentTargetPolicy implements CurriculumTargetPolicy {

	private final JdbcClient jdbc;

	private final GradingAccess access;

	AssessmentTargetPolicy(JdbcClient jdbc, GradingAccess access) {
		this.jdbc = jdbc;
		this.access = access;
	}

	private record Target(UUID schoolId, UUID classId, UUID subjectId, boolean published) {
	}

	private Optional<Target> target(UUID id) {
		return this.jdbc.sql("select school_id, class_id, subject_id, status = 'PUBLISHED' as published from assessments where id = :id")
			.param("id", id)
			.query((rs, i) -> new Target(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"), rs.getBoolean("published")))
			.optional();
	}

	@Override
	public CurriculumTargetType targetType() {
		return CurriculumTargetType.ASSESSMENT;
	}

	@Override
	public boolean canRead(CurrentUser user, UUID targetId) {
		return target(targetId).flatMap((t) -> this.access.findClassRights(user, t.schoolId(), t.classId()).filter((r) -> r.canRead(t.subjectId()))).isPresent();
	}

	@Override
	public boolean canTag(CurrentUser user, UUID targetId) {
		return target(targetId).filter((t) -> !t.published())
			.flatMap((t) -> this.access.findClassRights(user, t.schoolId(), t.classId()).filter((r) -> writable(r, t.subjectId())))
			.isPresent();
	}

	private static boolean writable(ClassRights rights, UUID subjectId) {
		return rights.canWrite(subjectId) && !rights.ref().archived();
	}

	@Override
	public Optional<UUID> schoolOf(UUID targetId) {
		return target(targetId).map(Target::schoolId);
	}

}
