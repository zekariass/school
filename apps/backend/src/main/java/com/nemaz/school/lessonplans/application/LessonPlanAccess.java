package com.nemaz.school.lessonplans.application;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.tenancy.FeatureService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The access rules of lesson planning, in one place. <b>Plans are for staff only.</b> A school-scoped call by somebody who is
 * neither ACTIVE staff of the school nor holds a lesson-plan permission there answers 404 {@code school.not_found}, students and
 * guardians included, exactly as for an unknown school; a school with the feature off answers staff with 403
 * {@code lesson_plan.feature_disabled}.
 * <p>
 * <b>Reading</b> ({@link #visible}, the one predicate of single reads, lists, the curriculum policy and the review actions):
 * <ul>
 * <li>the author, while ACTIVE staff;</li>
 * <li>a reviewer: the ACTIVE lead teacher of the plan's class, an appointed reviewer of its subject (a head of department),
 * both only while ACTIVE staff, or a holder of {@code school.lesson_plans.review};</li>
 * <li>a holder of {@code school.lesson_plans.read}, once the plan has been submitted at least once. A never-submitted draft is
 * private to its author and reviewers.</li>
 * </ul>
 * <b>Deciding</b> ({@link #reviewable}): a reviewer who is not the author.
 */
@Component
@Transactional(readOnly = true)
class LessonPlanAccess {

	static final String FEATURE = "lesson_planning";

	/** The signed-in person's standing in one school. */
	record Caller(UUID userId, UUID schoolId, boolean staff, boolean readAll, boolean reviewAll, boolean manage) {

		boolean anyone() {
			return this.staff || this.readAll || this.reviewAll || this.manage;
		}

	}

	private final SchoolGate gate;

	private final FeatureService features;

	private final JdbcClient jdbc;

	LessonPlanAccess(SchoolGate gate, FeatureService features, JdbcClient jdbc) {
		this.gate = gate;
		this.features = features;
		this.jdbc = jdbc;
	}

	boolean enabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

	/** The standing, whatever it is; never throws. */
	Caller caller(CurrentUser user, UUID schoolId) {
		boolean staff = this.jdbc.sql("select exists (select 1 from school_staff where school_id = :school and user_id = :user and status = 'ACTIVE')")
			.param("school", schoolId)
			.param("user", user.userId())
			.query(Boolean.class)
			.single();
		return new Caller(user.userId(), schoolId, staff, this.gate.can(user, schoolId, Permissions.SCHOOL_LESSON_PLANS_READ),
				this.gate.can(user, schoolId, Permissions.SCHOOL_LESSON_PLANS_REVIEW),
				this.gate.can(user, schoolId, Permissions.SCHOOL_LESSON_PLANS_MANAGE));
	}

	/** Staff or a permission holder of a visible school, else 404; the feature is not looked at. */
	Caller staffOf(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
		Caller caller = caller(user, schoolId);
		if (!caller.anyone()) {
			throw ApiException.notFound("school.not_found");
		}
		return caller;
	}

	/** {@link #staffOf}, then the feature. */
	Caller require(CurrentUser user, UUID schoolId) {
		Caller caller = staffOf(user, schoolId);
		if (!enabled(schoolId)) {
			throw ApiException.forbidden("lesson_plan.feature_disabled");
		}
		return caller;
	}

	/** {@code school.lesson_plans.manage}: 404 for non-staff, 403 for staff without it, then the feature. */
	Caller requireManage(CurrentUser user, UUID schoolId) {
		Caller caller = staffOf(user, schoolId);
		if (!caller.manage()) {
			throw ApiException.forbidden("lesson_plan.manage_denied");
		}
		if (!enabled(schoolId)) {
			throw ApiException.forbidden("lesson_plan.feature_disabled");
		}
		return caller;
	}

	/** True for the rows of {@code lesson_plans} (alias {@code a}) of the caller's school that the caller may read. */
	SqlFragment visible(Caller caller, String a) {
		Map<String, Object> params = new HashMap<>();
		params.put("lp_me", caller.userId());
		params.put("lp_school", caller.schoolId());
		StringBuilder sql = new StringBuilder(a + ".school_id = :lp_school and (false");
		if (caller.staff()) {
			sql.append(" or ").append(a).append(".owner_id = :lp_me or ").append(classReviewer(a));
		}
		if (caller.reviewAll()) {
			sql.append(" or true");
		}
		if (caller.readAll()) {
			sql.append(" or ").append(a).append(".first_submitted_at is not null");
		}
		return new SqlFragment(sql.append(')').toString(), params);
	}

	/** True for the rows the caller may decide when they are submitted: a reviewer of them who did not write them. */
	SqlFragment reviewable(Caller caller, String a) {
		Map<String, Object> params = new HashMap<>();
		params.put("lp_me", caller.userId());
		params.put("lp_school", caller.schoolId());
		String reviewer = caller.reviewAll() ? "true" : (caller.staff() ? classReviewer(a) : "false");
		return new SqlFragment(a + ".school_id = :lp_school and " + a + ".owner_id <> :lp_me and (" + reviewer + ")", params);
	}

	/** The lead teacher of the plan's class, or an appointed reviewer of its subject (the caller is ACTIVE staff). */
	private static String classReviewer(String a) {
		return "(exists (select 1 from class_teachers lp_ct where lp_ct.class_id = " + a + ".class_id and lp_ct.teacher_id = :lp_me"
				+ " and lp_ct.role = 'LEAD' and lp_ct.status = 'ACTIVE')"
				+ " or exists (select 1 from lesson_plan_reviewers lp_r where lp_r.school_id = " + a + ".school_id and lp_r.user_id = :lp_me"
				+ " and (lp_r.subject_id is null or lp_r.subject_id = " + a + ".subject_id)))";
	}

	/** Whether the caller reviews anything at all in the school (for menus). */
	boolean reviewsSomething(Caller caller) {
		if (caller.reviewAll()) {
			return true;
		}
		return caller.staff() && this.jdbc.sql("""
				select exists (select 1 from class_teachers ct join classes c on c.id = ct.class_id
				                where c.school_id = :school and c.status = 'ACTIVE' and ct.teacher_id = :me and ct.role = 'LEAD' and ct.status = 'ACTIVE')
				    or exists (select 1 from lesson_plan_reviewers where school_id = :school and user_id = :me)""")
			.param("school", caller.schoolId())
			.param("me", caller.userId())
			.query(Boolean.class)
			.single();
	}

	/** Whether the person teaches this subject in this class: its lead or co-teacher, or the subject teacher of it. Never an assistant. */
	boolean teaches(UUID userId, UUID classId, UUID subjectId) {
		return this.jdbc.sql("""
				select exists (select 1 from class_teachers where class_id = :class and teacher_id = :me and status = 'ACTIVE'
				                 and (role in ('LEAD', 'CO_TEACHER') or (role = 'SUBJECT_TEACHER' and subject_id = :subject)))""")
			.param("class", classId)
			.param("me", userId)
			.param("subject", subjectId)
			.query(Boolean.class)
			.single();
	}

}
