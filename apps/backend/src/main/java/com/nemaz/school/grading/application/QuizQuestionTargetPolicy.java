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
 * Who may read and tag a quiz question with learning objectives (the {@link CurriculumTargetPolicy} of {@code QUIZ_QUESTION}): the
 * gradebook's own rule for the quiz's assessment ({@link GradingAccess#findClassRights}), not a second copy. Reading needs the right to
 * read the assessment's subject; tagging needs the right to write it, a class that is not archived and an assessment whose results are
 * not published. A question tag says nothing about a key: only the objective's identity is read through the port. An unknown id and a
 * question the user may not read both answer {@code false}.
 */
@Component
class QuizQuestionTargetPolicy implements CurriculumTargetPolicy {

	private final JdbcClient jdbc;

	private final GradingAccess access;

	private final ExamAccess exams;

	QuizQuestionTargetPolicy(JdbcClient jdbc, GradingAccess access, ExamAccess exams) {
		this.jdbc = jdbc;
		this.access = access;
		this.exams = exams;
	}

	private record Target(UUID schoolId, UUID classId, UUID subjectId, boolean published, UUID quizId, UUID createdBy) {
	}

	private Optional<Target> target(UUID questionId) {
		return this.jdbc.sql("""
				select a.school_id, a.class_id, a.subject_id, a.status = 'PUBLISHED' as published, q.id as quiz_id, q.created_by
				from quiz_questions qq join quizzes q on q.id = qq.quiz_id
				join assessments a on a.quiz_id = qq.quiz_id and a.school_id = qq.school_id where qq.id = :id""")
			.param("id", questionId)
			.query((rs, i) -> new Target(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"), rs.getBoolean("published"),
					Rows.uuid(rs, "quiz_id"), Rows.uuid(rs, "created_by")))
			.optional();
	}

	@Override
	public CurriculumTargetType targetType() {
		return CurriculumTargetType.QUIZ_QUESTION;
	}

	@Override
	public boolean canRead(CurrentUser user, UUID targetId) {
		return target(targetId).filter((t) -> visible(user, t))
			.flatMap((t) -> this.access.findClassRights(user, t.schoolId(), t.classId()).filter((r) -> r.canRead(t.subjectId())))
			.isPresent();
	}

	@Override
	public boolean canTag(CurrentUser user, UUID targetId) {
		return target(targetId).filter((t) -> !t.published() && visible(user, t))
			.flatMap((t) -> this.access.findClassRights(user, t.schoolId(), t.classId()).filter((r) -> writable(r, t.subjectId())))
			.isPresent();
	}

	/** M42: the questions of an exam that has not opened exist only for those who manage its sitting. */
	private boolean visible(CurrentUser user, Target t) {
		return !this.exams.paperHidden(user, t.schoolId(), t.classId(), t.quizId(), t.createdBy());
	}

	private static boolean writable(ClassRights rights, UUID subjectId) {
		return rights.canWrite(subjectId) && !rights.ref().archived();
	}

	@Override
	public Optional<UUID> schoolOf(UUID targetId) {
		return target(targetId).map(Target::schoolId);
	}

}
