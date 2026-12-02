package com.nemaz.school.grading.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.QuizLocator.Located;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The learning objectives of a quiz question (M16 tagging). The gradebook's rules come first ({@link QuizLocator}: a quiz the caller may
 * not read is 404, one they may read but not write 403), then {@link CurriculumTagging} checks the objectives and the school's
 * {@code curriculum} feature. A quiz whose marks are published takes no new tags (409 {@code grading.assessment_published}).
 */
@Service
@Transactional
public class QuizTags {

	private final QuizLocator locator;

	private final CurriculumTagging tagging;

	private final JdbcClient jdbc;

	QuizTags(QuizLocator locator, CurriculumTagging tagging, JdbcClient jdbc) {
		this.locator = locator;
		this.tagging = tagging;
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public List<ObjectiveTag> get(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, UUID questionId) {
		this.locator.read(user, schoolId, classId, quizId, false);
		requireQuestion(quizId, questionId);
		return this.tagging.tagsOf(user, CurriculumTargetType.QUIZ_QUESTION, questionId);
	}

	public List<ObjectiveTag> replace(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, UUID questionId, List<UUID> objectiveIds) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		requireQuestion(quizId, questionId);
		if (l.assessment().status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		return this.tagging.replaceTags(user, CurriculumTargetType.QUIZ_QUESTION, questionId, objectiveIds);
	}

	private void requireQuestion(UUID quizId, UUID questionId) {
		boolean found = this.jdbc.sql("select exists (select 1 from quiz_questions where id = :id and quiz_id = :quiz)")
			.param("id", questionId)
			.param("quiz", quizId)
			.query(Boolean.class)
			.single();
		if (!found) {
			throw ApiException.notFound("quiz.question_not_found");
		}
	}

}
