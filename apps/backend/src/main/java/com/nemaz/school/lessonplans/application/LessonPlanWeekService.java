package com.nemaz.school.lessonplans.application;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.lessonplans.application.LessonPlanAccess.Caller;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Level;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlanSummary;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.WeekRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.WeekResult;
import com.nemaz.school.timetable.PublishedLessons;
import com.nemaz.school.timetable.PublishedLessons.LedLesson;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Plan this week": one empty DAILY draft for every lesson of the week that the caller leads in the published timetable (never
 * one cancelled for its date), linked to the lesson and under the caller's weekly plan of the class and subject when there is
 * one. Idempotent: a lesson and date have at most one live plan (partial unique index), so a second call makes nothing new.
 * Only the lesson's LEAD teacher gets a draft, so that a co-taught lesson has one author.
 */
@Service
@Transactional
public class LessonPlanWeekService {

	private final JdbcClient jdbc;

	private final LessonPlanAccess access;

	private final LessonPlanRows rows;

	private final LessonPlanTemplateService templates;

	private final PublishedLessons timetable;

	private final AuditLog audit;

	LessonPlanWeekService(JdbcClient jdbc, LessonPlanAccess access, LessonPlanRows rows, LessonPlanTemplateService templates,
			PublishedLessons timetable, AuditLog audit) {
		this.jdbc = jdbc;
		this.access = access;
		this.rows = rows;
		this.templates = templates;
		this.timetable = timetable;
		this.audit = audit;
	}

	public WeekResult planWeek(CurrentUser user, UUID schoolId, WeekRequest r) {
		Caller caller = this.access.require(user, schoolId);
		if (!caller.staff()) {
			throw ApiException.forbidden("lesson_plan.not_teacher");
		}
		if (!this.timetable.enabled(schoolId)) {
			throw ApiException.conflict("lesson_plan.timetable_unavailable");
		}
		LocalDate monday = r.weekStart();
		if (monday.getDayOfWeek() != DayOfWeek.MONDAY) {
			throw ApiException.badRequest("lesson_plan.week_start_invalid");
		}
		AdvisoryLocks.acquire(this.jdbc, "lesson-plan-week:" + schoolId + ":" + user.userId());
		List<LedLesson> lessons = this.timetable.ledBy(schoolId, user.userId(), monday, monday.plusDays(6));
		List<UUID> made = new ArrayList<>();
		if (!lessons.isEmpty()) {
			TemplateView template = this.templates.choose(schoolId, Level.DAILY, r.templateId());
			for (LedLesson lesson : lessons) {
				draft(user.userId(), schoolId, template.id(), monday, lesson).ifPresent(made::add);
			}
		}
		if (!made.isEmpty()) {
			this.audit.record(AuditEntry.of("lesson_plan.week.create", AuditOutcome.SUCCESS)
				.target("school", schoolId)
				.school(schoolId)
				.metadata("weekStart", monday.toString())
				.metadata("count", made.size()));
		}
		List<PlanSummary> created = made.stream().map((id) -> this.rows.raw(id).orElseThrow().summary()).toList();
		return new WeekResult(created, lessons.size(), lessons.size() - created.size());
	}

	private Optional<UUID> draft(UUID ownerId, UUID schoolId, UUID templateId, LocalDate monday, LedLesson lesson) {
		UUID id = Ids.newId();
		String title = LessonPlanService.title(shortened(lesson.subjectName() + " · " + lesson.className()));
		int inserted = this.jdbc.sql("""
				insert into lesson_plans (id, school_id, plan_level, template_id, owner_id, class_id, subject_id, academic_year_id,
				                          academic_period_id, parent_plan_id, plan_date, timetable_entry_id, title)
				select :id, c.school_id, 'DAILY', :template, :owner, c.id, :subject, c.academic_year_id,
				       (select ap.id from academic_periods ap where ap.academic_year_id = c.academic_year_id
				          and :date between ap.starts_on and ap.ends_on),
				       (select w.id from lesson_plans w where w.school_id = c.school_id and w.owner_id = :owner and w.plan_level = 'WEEKLY'
				          and w.class_id = c.id and w.subject_id = :subject and w.week_start = :monday and w.status <> 'ARCHIVED'
				          order by w.id desc limit 1),
				       :date, :entry, :title
				from classes c where c.id = :class and c.school_id = :school
				on conflict (timetable_entry_id, plan_date)
				  where plan_level = 'DAILY' and timetable_entry_id is not null and status <> 'ARCHIVED'
				do nothing""")
			.param("id", id)
			.param("template", templateId)
			.param("owner", ownerId)
			.param("subject", lesson.subjectId())
			.param("date", lesson.date())
			.param("monday", monday)
			.param("entry", lesson.entryId())
			.param("title", title)
			.param("class", lesson.classId())
			.param("school", schoolId)
			.update();
		return (inserted == 1) ? Optional.of(id) : Optional.empty();
	}

	private static String shortened(String title) {
		return (title.codePointCount(0, title.length()) <= 200) ? title : title.substring(0, title.offsetByCodePoints(0, 200));
	}

}
