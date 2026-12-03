package com.nemaz.school.grading.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.tenancy.FeatureService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The access rules that question banks and online exams add to the gradebook's ({@link GradingAccess}), in one place (M42).
 * <ul>
 * <li>Everything of exams needs the school's {@code grading} and {@code exams} features (403, after the permission checks).</li>
 * <li>A sitting is managed by the quiz's creator, the class's ACTIVE LEAD teacher and holders of {@code school.exams.manage},
 * each of whom also needs the gradebook's right over the subject.</li>
 * <li><b>The paper is confidential until the sitting opens:</b> until then the quiz exists only for those who manage the sitting,
 * whatever else a grader may read of the class.</li>
 * </ul>
 */
@Component
class ExamAccess {

	static final String FEATURE = "exams";

	private final SchoolGate gate;

	private final FeatureService features;

	private final JdbcClient jdbc;

	private final Clock clock;

	ExamAccess(SchoolGate gate, FeatureService features, JdbcClient jdbc, Clock clock) {
		this.gate = gate;
		this.features = features;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	boolean enabled(UUID schoolId) {
		return this.features.isEnabled(GradingAccess.FEATURE, schoolId) && this.features.isEnabled(FEATURE, schoolId);
	}

	void requireEnabled(UUID schoolId) {
		if (!this.features.isEnabled(GradingAccess.FEATURE, schoolId)) {
			throw ApiException.forbidden("grading.feature_disabled");
		}
		if (!this.features.isEnabled(FEATURE, schoolId)) {
			throw ApiException.forbidden("exam.feature_disabled");
		}
	}

	boolean canManageExams(CurrentUser user, UUID schoolId) {
		return this.gate.can(user, schoolId, Permissions.SCHOOL_EXAMS_MANAGE);
	}

	private boolean isLead(UUID classId, UUID userId) {
		return this.jdbc.sql("select exists (select 1 from class_teachers where class_id = :class and teacher_id = :user and status = 'ACTIVE' and role = 'LEAD')")
			.param("class", classId)
			.param("user", userId)
			.query(Boolean.class)
			.single();
	}

	/** The class's lead teacher or an exam manager of the school: they manage every sitting of the class. */
	boolean managesEveryPaper(CurrentUser user, UUID schoolId, UUID classId) {
		return canManageExams(user, schoolId) || isLead(classId, user.userId());
	}

	boolean managesSitting(CurrentUser user, UUID schoolId, UUID classId, UUID quizCreatedBy) {
		return user.userId().equals(quizCreatedBy) || managesEveryPaper(user, schoolId, classId);
	}

	/** Ending an exam early or releasing its answers touches everyone who sits it: only those who manage the sitting. */
	void requireMayRunSitting(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, UUID quizCreatedBy) {
		boolean scheduled = this.jdbc.sql("select exists (select 1 from exam_sittings where quiz_id = :quiz and status = 'SCHEDULED')")
			.param("quiz", quizId)
			.query(Boolean.class)
			.single();
		if (scheduled && !managesSitting(user, schoolId, classId, quizCreatedBy)) {
			throw ApiException.forbidden("exam.not_allowed");
		}
	}

	/** The quiz has a sitting that has not opened yet. */
	boolean pendingSitting(UUID quizId) {
		return this.jdbc.sql("select exists (select 1 from exam_sittings where quiz_id = :quiz and status = 'SCHEDULED' and opens_at > :now)")
			.param("quiz", quizId)
			.param("now", Timestamp.from(this.clock.instant()))
			.query(Boolean.class)
			.single();
	}

	boolean paperHidden(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, UUID quizCreatedBy) {
		return pendingSitting(quizId) && !managesSitting(user, schoolId, classId, quizCreatedBy);
	}

}
