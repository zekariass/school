package com.nemaz.school.lessonplans.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ReviewerRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ReviewerView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Appointed reviewers (heads of department: the platform has no department model, so a school names the people, for one subject
 * or for all). An appointment counts only while the person is ACTIVE staff. {@code school.lesson_plans.manage}.
 */
@Service
@Transactional
public class LessonPlanReviewerService {

	private static final String SELECT = """
			select r.id, r.user_id, u.display_name, r.subject_id, s.name as subject_name
			from lesson_plan_reviewers r join users u on u.id = r.user_id left join subjects s on s.id = r.subject_id""";

	private final JdbcClient jdbc;

	private final LessonPlanAccess access;

	private final AuditLog audit;

	LessonPlanReviewerService(JdbcClient jdbc, LessonPlanAccess access, AuditLog audit) {
		this.jdbc = jdbc;
		this.access = access;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	public List<ReviewerView> list(CurrentUser user, UUID schoolId) {
		this.access.requireManage(user, schoolId);
		return this.jdbc.sql(SELECT + " where r.school_id = :school order by r.id")
			.param("school", schoolId)
			.query((rs, i) -> view(rs))
			.list();
	}

	public ReviewerView appoint(CurrentUser user, UUID schoolId, ReviewerRequest r) {
		this.access.requireManage(user, schoolId);
		boolean staff = this.jdbc.sql("""
				select exists (select 1 from school_staff where school_id = :school and user_id = :user and status = 'ACTIVE'
				                 and staff_type in ('TEACHER', 'ADMINISTRATOR'))""")
			.param("school", schoolId)
			.param("user", r.userId())
			.query(Boolean.class)
			.single();
		if (!staff) {
			throw ApiException.badRequest("lesson_plan.reviewer_invalid");
		}
		if (r.subjectId() != null && !this.jdbc.sql("select exists (select 1 from subjects where id = :id and school_id = :school)")
			.param("id", r.subjectId())
			.param("school", schoolId)
			.query(Boolean.class)
			.single()) {
			throw ApiException.badRequest("lesson_plan.subject_invalid");
		}
		AdvisoryLocks.acquire(this.jdbc, "lesson-plan-reviewer:" + schoolId + ":" + r.userId());
		boolean already = this.jdbc.sql("""
				select exists (select 1 from lesson_plan_reviewers where school_id = :school and user_id = :user
				                 and subject_id is not distinct from cast(:subject as uuid))""")
			.param("school", schoolId)
			.param("user", r.userId())
			.param("subject", r.subjectId())
			.query(Boolean.class)
			.single();
		if (already) {
			throw ApiException.conflict("lesson_plan.reviewer_exists");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("insert into lesson_plan_reviewers (id, school_id, user_id, subject_id, created_by) values (:id, :school, :user, :subject, :by)")
			.param("id", id)
			.param("school", schoolId)
			.param("user", r.userId())
			.param("subject", r.subjectId())
			.param("by", user.userId())
			.update();
		this.audit.record(AuditEntry.of("lesson_plan.reviewer.add", AuditOutcome.SUCCESS)
			.target("lesson_plan_reviewer", id)
			.school(schoolId)
			.metadata("userId", r.userId().toString()));
		return this.jdbc.sql(SELECT + " where r.id = :id").param("id", id).query((rs, i) -> view(rs)).single();
	}

	public void remove(CurrentUser user, UUID schoolId, UUID reviewerId) {
		this.access.requireManage(user, schoolId);
		int removed = this.jdbc.sql("delete from lesson_plan_reviewers where id = :id and school_id = :school")
			.param("id", reviewerId)
			.param("school", schoolId)
			.update();
		if (removed == 0) {
			throw ApiException.notFound("lesson_plan.reviewer_not_found");
		}
		this.audit.record(AuditEntry.of("lesson_plan.reviewer.remove", AuditOutcome.SUCCESS)
			.target("lesson_plan_reviewer", reviewerId)
			.school(schoolId));
	}

	private static ReviewerView view(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new ReviewerView(Rows.uuid(rs, "id"), Rows.uuid(rs, "user_id"), rs.getString("display_name"), Rows.uuid(rs, "subject_id"),
				rs.getString("subject_name"));
	}

}
