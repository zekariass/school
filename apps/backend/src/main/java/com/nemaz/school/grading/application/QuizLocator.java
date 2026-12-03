package com.nemaz.school.grading.application;

import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.AssessmentService.Row;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.QuizRows.QuizRow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Finds a quiz of a class for the people who grade the class, under the gradebook's own rules ({@link GradingAccess}): a school or
 * class the caller cannot see is 404, someone who may see the class but not grade it 403 {@code grading.not_allowed}, a quiz
 * (assessment) of a subject the caller may not read is 404 {@code quiz.not_found} as if it did not exist, a subject they may read but
 * not write 403 {@code grading.subject_not_allowed}, a school without grading 403 {@code grading.feature_disabled}. The quiz row is
 * locked first and the assessment's row after it, everywhere, so two requests cannot wait for each other.
 */
@Component
class QuizLocator {

	/** A quiz with its assessment and the caller's rights over the class. */
	record Located(ClassRights rights, Row assessment, QuizRow quiz) {
	}

	private final JdbcClient jdbc;

	private final GradingAccess access;

	private final QuizRows rows;

	private final ExamAccess exams;

	QuizLocator(JdbcClient jdbc, GradingAccess access, QuizRows rows, ExamAccess exams) {
		this.jdbc = jdbc;
		this.access = access;
		this.rows = rows;
		this.exams = exams;
	}

	/** For reading: the caller may read the quiz's subject. */
	Located read(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, boolean lock) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		return requirePaperVisible(user, find(rights, quizId, lock));
	}

	/** For writing: the caller may write the quiz's subject and the class is not archived. */
	Located write(CurrentUser user, UUID schoolId, UUID classId, UUID quizId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		Located found = requirePaperVisible(user, find(rights, quizId, true));
		GradingAccess.requireWrite(rights, found.assessment().subjectId());
		GradingAccess.requireOpen(rights);
		return found;
	}

	/** M42: until its sitting opens, the paper of an exam exists only for those who manage the sitting (404 for other graders). */
	private Located requirePaperVisible(CurrentUser user, Located found) {
		if (this.exams.paperHidden(user, found.rights().ref().schoolId(), found.rights().ref().id(), found.quiz().id(), found.quiz().createdBy())) {
			throw ApiException.notFound("quiz.not_found");
		}
		return found;
	}

	Located find(ClassRights rights, UUID quizId, boolean lock) {
		QuizRow quiz = this.rows.quiz(quizId, lock).filter((q) -> rights.ref().schoolId().equals(q.schoolId())).orElseThrow(() -> ApiException.notFound("quiz.not_found"));
		Row assessment = this.jdbc.sql("select " + AssessmentService.COLUMNS + " from assessments a where a.quiz_id = :quiz and a.class_id = :class and a.school_id = :school"
				+ (lock ? " for update" : ""))
			.param("quiz", quizId)
			.param("class", rights.ref().id())
			.param("school", rights.ref().schoolId())
			.query(AssessmentService::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("quiz.not_found"));
		if (!rights.canRead(assessment.subjectId())) {
			throw ApiException.notFound("quiz.not_found");
		}
		return new Located(rights, assessment, quiz);
	}

}
