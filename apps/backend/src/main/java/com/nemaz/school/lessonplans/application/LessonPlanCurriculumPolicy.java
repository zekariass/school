package com.nemaz.school.lessonplans.application;

import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTargetPolicy;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.lessonplans.application.LessonPlanAccess.Caller;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Status;
import com.nemaz.school.lessonplans.application.LessonPlanRows.PlanRow;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may read and tag a lesson plan with curriculum objectives (M16a port): the module's one read predicate decides, so a tag
 * is never readable without its plan, and only the author may change them (while the plan is not archived). Nothing is readable
 * while the school has lesson planning off.
 */
@Component
@Transactional(readOnly = true)
class LessonPlanCurriculumPolicy implements CurriculumTargetPolicy {

	private final LessonPlanRows rows;

	private final LessonPlanAccess access;

	LessonPlanCurriculumPolicy(LessonPlanRows rows, LessonPlanAccess access) {
		this.rows = rows;
		this.access = access;
	}

	@Override
	public CurriculumTargetType targetType() {
		return CurriculumTargetType.LESSON_PLAN;
	}

	@Override
	public boolean canRead(CurrentUser user, UUID targetId) {
		Optional<PlanRow> plan = this.rows.raw(targetId);
		if (plan.isEmpty() || !this.access.enabled(plan.get().schoolId())) {
			return false;
		}
		Caller caller = this.access.caller(user, plan.get().schoolId());
		return this.rows.one(targetId, this.access.visible(caller, "p")).isPresent();
	}

	@Override
	public boolean canTag(CurrentUser user, UUID targetId) {
		Optional<PlanRow> plan = this.rows.raw(targetId);
		return plan.isPresent() && canRead(user, targetId) && plan.get().ownerId().equals(user.userId())
				&& plan.get().status() != Status.ARCHIVED && this.access.caller(user, plan.get().schoolId()).staff();
	}

	@Override
	public Optional<UUID> schoolOf(UUID targetId) {
		return this.rows.raw(targetId).map(PlanRow::schoolId);
	}

}
