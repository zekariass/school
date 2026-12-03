package com.nemaz.school.lessonplans.application;

import java.sql.Array;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.lessonplans.application.LessonPlanAccess.Caller;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Actions;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Capabilities;
import com.nemaz.school.lessonplans.application.LessonPlanModels.CreateRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Decision;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Level;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ListScope;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlanSummary;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlanView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ResourceView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ReviewRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ReviewView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.RevisionRef;
import com.nemaz.school.lessonplans.application.LessonPlanModels.RevisionView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Status;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.UpdateRequest;
import com.nemaz.school.lessonplans.application.LessonPlanRows.PlanRow;
import com.nemaz.school.lessonplans.domain.TemplateRules;
import com.nemaz.school.library.LibraryLookup;
import com.nemaz.school.library.LibraryLookup.LinkedResource;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.timetable.PublishedLessons;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lesson plans and their chain (annual, term, weekly, daily), their revisions and their review. The rules are in the module's
 * README; access comes from {@link LessonPlanAccess} only. Audit rows ({@code lesson_plan.*}) carry ids, levels, revision
 * numbers, the decision and counts, never a title, a content or a comment, and nothing of those is logged or put in an event.
 */
@Service
@Transactional
public class LessonPlanService {

	static final String NOTIFY_SETTING = "lesson_plans.notify_on_review";

	static final String NOTIFICATION = "LESSON_PLAN_REVIEWED";

	private final JdbcClient jdbc;

	private final LessonPlanAccess access;

	private final LessonPlanRows rows;

	private final LessonPlanTemplateService templates;

	private final ClassAccess classes;

	private final CurriculumTagging tagging;

	private final LibraryLookup library;

	private final PublishedLessons timetable;

	private final NotificationService notifications;

	private final SettingsService settings;

	private final AuditLog audit;

	LessonPlanService(JdbcClient jdbc, LessonPlanAccess access, LessonPlanRows rows, LessonPlanTemplateService templates, ClassAccess classes,
			CurriculumTagging tagging, LibraryLookup library, PublishedLessons timetable, NotificationService notifications,
			SettingsService settings, AuditLog audit) {
		this.jdbc = jdbc;
		this.access = access;
		this.rows = rows;
		this.templates = templates;
		this.classes = classes;
		this.tagging = tagging;
		this.library = library;
		this.timetable = timetable;
		this.notifications = notifications;
		this.settings = settings;
		this.audit = audit;
	}

	// --- reading ------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public Capabilities capabilities(CurrentUser user, UUID schoolId) {
		Caller caller = this.access.staffOf(user, schoolId);
		if (!this.access.enabled(schoolId)) {
			return new Capabilities(false, false, false, false, false, false);
		}
		boolean teaches = caller.staff() && this.jdbc.sql("""
				select exists (select 1 from class_teachers ct join classes c on c.id = ct.class_id
				                where c.school_id = :school and c.status = 'ACTIVE' and ct.teacher_id = :me and ct.status = 'ACTIVE'
				                  and ct.role <> 'ASSISTANT')""")
			.param("school", schoolId)
			.param("me", user.userId())
			.query(Boolean.class)
			.single();
		return new Capabilities(true, teaches, this.access.reviewsSomething(caller), caller.readAll() || caller.reviewAll(), caller.manage(),
				caller.staff() && this.timetable.enabled(schoolId));
	}

	@Transactional(readOnly = true)
	public CursorPage<PlanSummary> list(CurrentUser user, UUID schoolId, ListScope scope, Status status, Level level, UUID classId, UUID subjectId,
			UUID ownerId, LocalDate from, LocalDate to, String cursor, Integer limit) {
		Caller caller = this.access.require(user, schoolId);
		ListScope which = (scope != null) ? scope : ListScope.ALL;
		SqlFragment condition = (which == ListScope.TO_REVIEW) ? this.access.reviewable(caller, "p") : this.access.visible(caller, "p");
		Map<String, Object> params = new HashMap<>(condition.params());
		StringBuilder where = new StringBuilder("(").append(condition.sql()).append(')');
		if (which == ListScope.MINE) {
			where.append(" and p.owner_id = :f_me");
			params.put("f_me", user.userId());
		}
		if (which == ListScope.TO_REVIEW) {
			where.append(" and p.status = 'SUBMITTED'");
		}
		filter(where, params, "p.status = :f_status", "f_status", (status != null) ? status.name() : null);
		filter(where, params, "p.plan_level = :f_level", "f_level", (level != null) ? level.name() : null);
		filter(where, params, "p.class_id = :f_class", "f_class", classId);
		filter(where, params, "p.subject_id = :f_subject", "f_subject", subjectId);
		filter(where, params, "p.owner_id = :f_owner", "f_owner", ownerId);
		filter(where, params, "coalesce(p.plan_date, p.week_start) >= :f_from", "f_from", from);
		filter(where, params, "coalesce(p.plan_date, p.week_start) <= :f_to", "f_to", to);
		if (cursor != null) {
			filter(where, params, "p.id < :f_after", "f_after", cursorId(cursor));
		}
		int size = Cursors.clampLimit(limit);
		List<PlanRow> found = this.rows.list(where.toString(), params, size + 1);
		return CursorPage.fromOverfetch(found, size, (r) -> Cursors.encode(r.id().toString())).map(PlanRow::summary);
	}

	@Transactional(readOnly = true)
	public PlanView get(CurrentUser user, UUID schoolId, UUID planId) {
		Caller caller = this.access.require(user, schoolId);
		return view(user, caller, readable(caller, planId));
	}

	@Transactional(readOnly = true)
	public RevisionView revision(CurrentUser user, UUID schoolId, UUID planId, int revision) {
		Caller caller = this.access.require(user, schoolId);
		readable(caller, planId);
		record Stored(String title, String content, List<UUID> objectives, List<UUID> resources, java.time.Instant at) {
			@Override
			public String toString() {
				return "Stored";
			}
		}
		Stored stored = this.jdbc.sql("""
				select title, content::text, objective_ids, resource_ids, created_at from lesson_plan_revisions
				where lesson_plan_id = :plan and revision = :revision""")
			.param("plan", planId)
			.param("revision", revision)
			.query((rs, i) -> new Stored(rs.getString(1), rs.getString(2), uuids(rs.getArray(3)), uuids(rs.getArray(4)), Rows.instant(rs, "created_at")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("lesson_plan.revision_not_found"));
		List<UUID> readableResources = this.library.readable(user, schoolId, stored.resources()).stream().map(LinkedResource::id).toList();
		return new RevisionView(revision, stored.title(), this.rows.read(stored.content()), stored.objectives(),
				stored.resources().stream().filter(readableResources::contains).toList(), stored.at());
	}

	// --- writing ------------------------------------------------------------------------------

	public PlanView create(CurrentUser user, UUID schoolId, CreateRequest r) {
		Caller caller = this.access.require(user, schoolId);
		if (!caller.staff()) {
			throw ApiException.forbidden("lesson_plan.not_teacher");
		}
		ClassRef ref = this.classes.find(r.classId())
			.filter((c) -> c.schoolId().equals(schoolId) && !c.archived())
			.orElseThrow(() -> ApiException.badRequest("lesson_plan.class_invalid"));
		if (!exists("select exists (select 1 from class_subjects cs join subjects s on s.id = cs.subject_id "
				+ "where cs.class_id = :a and cs.subject_id = :b and s.is_active)", r.classId(), r.subjectId())) {
			throw ApiException.badRequest("lesson_plan.subject_invalid");
		}
		if (!this.access.teaches(user.userId(), r.classId(), r.subjectId())) {
			throw ApiException.forbidden("lesson_plan.not_teacher");
		}
		checkDates(r, ref.academicYearId());
		if (r.parentPlanId() != null) {
			requireParent(user.userId(), schoolId, r.parentPlanId(), r.planLevel(), r.classId(), r.subjectId(), ref.academicYearId());
		}
		TemplateView template = this.templates.choose(schoolId, r.planLevel(), r.templateId());
		Map<String, Object> content = TemplateRules.content(template.fields(), r.content());
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into lesson_plans (id, school_id, plan_level, template_id, owner_id, class_id, subject_id, academic_year_id,
				                          academic_period_id, parent_plan_id, week_start, plan_date, title, content)
				values (:id, :school, :level, :template, :owner, :class, :subject, :year, :period, :parent, :week, :date, :title,
				        cast(:content as jsonb))""")
			.param("id", id)
			.param("school", schoolId)
			.param("level", r.planLevel().name())
			.param("template", template.id())
			.param("owner", user.userId())
			.param("class", r.classId())
			.param("subject", r.subjectId())
			.param("year", ref.academicYearId())
			.param("period", r.academicPeriodId())
			.param("parent", r.parentPlanId())
			.param("week", r.weekStart())
			.param("date", r.planDate())
			.param("title", title(r.title()))
			.param("content", this.rows.write(content))
			.update();
		this.audit.record(audit("lesson_plan.create", id, schoolId).metadata("level", r.planLevel().name()));
		return view(user, caller, readable(caller, id));
	}

	public PlanView update(CurrentUser user, UUID schoolId, UUID planId, UpdateRequest r) {
		Caller caller = this.access.require(user, schoolId);
		PlanRow plan = editable(caller, planId);
		if (r.version() != plan.version()) {
			throw ApiException.conflict("lesson_plan.version_conflict");
		}
		PlanSummary now = plan.summary();
		String title = (r.title() != null) ? title(r.title()) : now.title();
		Map<String, Object> content = (r.content() != null)
				? TemplateRules.content(this.templates.get(plan.templateId()).fields(), r.content()) : plan.content();
		UUID parent = Boolean.TRUE.equals(r.clearParent()) ? null : (r.parentPlanId() != null) ? r.parentPlanId() : now.parentPlanId();
		if (parent != null && !parent.equals(now.parentPlanId())) {
			requireParent(user.userId(), schoolId, parent, plan.level(), now.classId(), now.subjectId(), now.academicYearId());
		}
		if (title.equals(now.title()) && content.equals(plan.content()) && Objects.equals(parent, now.parentPlanId())) {
			return view(user, caller, plan);
		}
		this.jdbc.sql("update lesson_plans set title = :title, content = cast(:content as jsonb), parent_plan_id = :parent where id = :id")
			.param("title", title)
			.param("content", this.rows.write(content))
			.param("parent", parent)
			.param("id", planId)
			.update();
		changed(plan);
		this.audit.record(audit("lesson_plan.update", planId, schoolId).metadata("level", plan.level().name()));
		return view(user, caller, readable(caller, planId));
	}

	/** A plan that was never submitted may go; one with a history is archived instead. */
	public void delete(CurrentUser user, UUID schoolId, UUID planId) {
		Caller caller = this.access.require(user, schoolId);
		PlanRow plan = owned(caller, planId);
		if (plan.firstSubmittedAt() != null) {
			throw ApiException.conflict("lesson_plan.has_history");
		}
		this.tagging.removeAllTags(CurriculumTargetType.LESSON_PLAN, planId);
		this.jdbc.sql("delete from lesson_plans where id = :id").param("id", planId).update();
		this.audit.record(audit("lesson_plan.delete", planId, schoolId).metadata("level", plan.level().name()));
	}

	public PlanView submit(CurrentUser user, UUID schoolId, UUID planId) {
		Caller caller = this.access.require(user, schoolId);
		PlanRow plan = editable(caller, planId);
		if (plan.status() != Status.DRAFT) {
			throw ApiException.conflict("lesson_plan.not_draft");
		}
		List<String> missing = TemplateRules.missingRequired(this.templates.get(plan.templateId()).fields(), plan.content());
		if (!missing.isEmpty()) {
			throw ApiException.unprocessable("lesson_plan.required_fields_missing").with("fields", missing);
		}
		int revision = plan.summary().revision();
		this.jdbc.sql("""
				insert into lesson_plan_revisions (lesson_plan_id, school_id, revision, title, content, objective_ids, resource_ids, created_by)
				values (:plan, :school, :revision, :title, cast(:content as jsonb), cast(:objectives as uuid[]), cast(:resources as uuid[]), :by)""")
			.param("plan", planId)
			.param("school", schoolId)
			.param("revision", revision)
			.param("title", plan.summary().title())
			.param("content", this.rows.write(plan.content()))
			.param("objectives", array(objectiveIds(user, planId)))
			.param("resources", array(resourceIds(planId)))
			.param("by", user.userId())
			.update();
		this.jdbc.sql("""
				update lesson_plans set status = 'SUBMITTED', submitted_at = now(), first_submitted_at = coalesce(first_submitted_at, now()),
				       approved_at = null, updated_at = now(), version = version + 1 where id = :id""")
			.param("id", planId)
			.update();
		this.audit.record(audit("lesson_plan.submit", planId, schoolId).metadata("revision", revision));
		return view(user, caller, readable(caller, planId));
	}

	public PlanView review(CurrentUser user, UUID schoolId, UUID planId, ReviewRequest r) {
		Caller caller = this.access.require(user, schoolId);
		this.rows.lock(planId);
		PlanRow plan = readable(caller, planId);
		if (plan.ownerId().equals(user.userId())) {
			throw ApiException.forbidden("lesson_plan.self_review");
		}
		if (!reviews(caller, planId)) {
			throw ApiException.forbidden("lesson_plan.review_denied");
		}
		if (plan.status() != Status.SUBMITTED) {
			throw ApiException.conflict("lesson_plan.not_submitted");
		}
		if (r.revision() != plan.summary().revision()) {
			throw ApiException.conflict("lesson_plan.revision_changed");
		}
		String comment = PlainText.clean(r.comment());
		if (comment.isEmpty() && r.decision() == Decision.CHANGES_REQUESTED) {
			throw ApiException.badRequest("lesson_plan.comment_required");
		}
		UUID reviewId = Ids.newId();
		this.jdbc.sql("""
				insert into lesson_plan_reviews (id, lesson_plan_id, school_id, revision, owner_id, reviewer_id, decision, comment)
				values (:id, :plan, :school, :revision, :owner, :reviewer, :decision, :comment)""")
			.param("id", reviewId)
			.param("plan", planId)
			.param("school", schoolId)
			.param("revision", r.revision())
			.param("owner", plan.ownerId())
			.param("reviewer", user.userId())
			.param("decision", r.decision().name())
			.param("comment", comment.isEmpty() ? null : comment)
			.update();
		this.jdbc.sql("""
				update lesson_plans set status = :status, approved_at = case when :status = 'APPROVED' then now() end,
				       updated_at = now(), version = version + 1 where id = :id""")
			.param("status", r.decision().name())
			.param("id", planId)
			.update();
		this.audit.record(audit("lesson_plan.review", planId, schoolId).metadata("revision", r.revision())
			.metadata("decision", r.decision().name()));
		notifyAuthor(schoolId, plan, reviewId);
		return view(user, caller, readable(caller, planId));
	}

	public PlanView archive(CurrentUser user, UUID schoolId, UUID planId) {
		Caller caller = this.access.require(user, schoolId);
		PlanRow plan = owned(caller, planId);
		if (plan.status() != Status.ARCHIVED) {
			this.jdbc.sql("update lesson_plans set status = 'ARCHIVED', updated_at = now(), version = version + 1 where id = :id")
				.param("id", planId)
				.update();
			this.audit.record(audit("lesson_plan.archive", planId, schoolId));
		}
		return view(user, caller, readable(caller, planId));
	}

	// --- objectives and resources -------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<ObjectiveTag> objectives(CurrentUser user, UUID schoolId, UUID planId) {
		Caller caller = this.access.require(user, schoolId);
		readable(caller, planId);
		return this.tagging.tagsOf(user, CurriculumTargetType.LESSON_PLAN, planId);
	}

	public List<ObjectiveTag> replaceObjectives(CurrentUser user, UUID schoolId, UUID planId, List<UUID> objectiveIds) {
		Caller caller = this.access.require(user, schoolId);
		PlanRow plan = editable(caller, planId);
		Set<UUID> before = Set.copyOf(objectiveIds(user, planId));
		List<ObjectiveTag> after = this.tagging.replaceTags(user, CurriculumTargetType.LESSON_PLAN, planId, objectiveIds);
		if (!before.equals(Set.copyOf(after.stream().map((t) -> t.objective().id()).toList()))) {
			changed(plan);
			this.audit.record(audit("lesson_plan.objectives", planId, schoolId).metadata("count", after.size()));
		}
		return after;
	}

	/** Links library resources the author may read; a link the plan already has may stay even if the author lost access. */
	public PlanView replaceResources(CurrentUser user, UUID schoolId, UUID planId, List<UUID> resourceIds) {
		Caller caller = this.access.require(user, schoolId);
		PlanRow plan = editable(caller, planId);
		List<UUID> wanted = resourceIds.stream().distinct().toList();
		List<UUID> current = resourceIds(planId);
		if (!wanted.equals(current)) {
			List<UUID> added = wanted.stream().filter((r) -> !current.contains(r)).toList();
			if (this.library.readable(user, schoolId, added).size() != added.size()) {
				throw ApiException.unprocessable("lesson_plan.resource_unavailable");
			}
			this.jdbc.sql("delete from lesson_plan_resources where lesson_plan_id = :plan").param("plan", planId).update();
			for (int i = 0; i < wanted.size(); i++) {
				this.jdbc.sql("insert into lesson_plan_resources (lesson_plan_id, school_id, resource_id, position) values (:plan, :school, :resource, :pos)")
					.param("plan", planId)
					.param("school", schoolId)
					.param("resource", wanted.get(i))
					.param("pos", i)
					.update();
			}
			changed(plan);
			this.audit.record(audit("lesson_plan.resources", planId, schoolId).metadata("count", wanted.size()));
		}
		return view(user, caller, readable(caller, planId));
	}

	// --- helpers ------------------------------------------------------------------------------

	private PlanRow readable(Caller caller, UUID planId) {
		return this.rows.one(planId, this.access.visible(caller, "p")).orElseThrow(() -> ApiException.notFound("lesson_plan.not_found"));
	}

	private boolean reviews(Caller caller, UUID planId) {
		return this.rows.one(planId, this.access.reviewable(caller, "p")).isPresent();
	}

	/** The caller's own plan, its row locked: 404 when they may not read it, 403 when it is somebody else's. */
	private PlanRow owned(Caller caller, UUID planId) {
		this.rows.lock(planId);
		PlanRow plan = readable(caller, planId);
		if (!plan.ownerId().equals(caller.userId()) || !caller.staff()) {
			throw ApiException.forbidden("lesson_plan.not_owner");
		}
		return plan;
	}

	private PlanRow editable(Caller caller, UUID planId) {
		PlanRow plan = owned(caller, planId);
		if (plan.status() == Status.ARCHIVED) {
			throw ApiException.conflict("lesson_plan.archived");
		}
		return plan;
	}

	/** A change after a submission starts the next revision as a draft: what was submitted stays as it was. */
	private void changed(PlanRow plan) {
		boolean next = plan.status() != Status.DRAFT;
		this.jdbc.sql("""
				update lesson_plans set status = 'DRAFT', current_revision = current_revision + :step, submitted_at = null, approved_at = null,
				       updated_at = now(), version = version + 1 where id = :id""")
			.param("step", next ? 1 : 0)
			.param("id", plan.id())
			.update();
	}

	private void checkDates(CreateRequest r, UUID yearId) {
		Level level = r.planLevel();
		if ((level == Level.WEEKLY) != (r.weekStart() != null) || (level == Level.DAILY) != (r.planDate() != null)
				|| (level == Level.TERM && r.academicPeriodId() == null)) {
			throw ApiException.badRequest("lesson_plan.dates_invalid");
		}
		if (r.weekStart() != null && r.weekStart().getDayOfWeek() != DayOfWeek.MONDAY) {
			throw ApiException.badRequest("lesson_plan.week_start_invalid");
		}
		if (r.academicPeriodId() != null
				&& !exists("select exists (select 1 from academic_periods where id = :a and academic_year_id = :b)", r.academicPeriodId(), yearId)) {
			throw ApiException.badRequest("lesson_plan.period_invalid");
		}
		LocalDate first = (r.planDate() != null) ? r.planDate() : r.weekStart();
		if (first != null) {
			LocalDate last = (r.planDate() != null) ? r.planDate() : first.plusDays(6);
			boolean inside = this.jdbc.sql("select exists (select 1 from academic_years where id = :year and starts_on <= :last and ends_on >= :first)")
				.param("year", yearId)
				.param("first", first)
				.param("last", last)
				.query(Boolean.class)
				.single();
			if (!inside) {
				throw ApiException.badRequest("lesson_plan.outside_year");
			}
		}
	}

	/** The plan one level up must be the author's own, live, and about the same class, subject and year. */
	private void requireParent(UUID ownerId, UUID schoolId, UUID parentId, Level level, UUID classId, UUID subjectId, UUID yearId) {
		Level up = level.parent();
		boolean fits = up != null && this.jdbc.sql("""
				select exists (select 1 from lesson_plans where id = :id and school_id = :school and owner_id = :owner and plan_level = :level
				                 and class_id = :class and subject_id = :subject and academic_year_id = :year and status <> 'ARCHIVED')""")
			.param("id", parentId)
			.param("school", schoolId)
			.param("owner", ownerId)
			.param("level", (up != null) ? up.name() : null)
			.param("class", classId)
			.param("subject", subjectId)
			.param("year", yearId)
			.query(Boolean.class)
			.single();
		if (!fits) {
			throw ApiException.badRequest("lesson_plan.parent_invalid");
		}
	}

	static String title(String raw) {
		String clean = PlainText.clean(raw).replace('\n', ' ').replace('\t', ' ');
		if (clean.isEmpty()) {
			throw ApiException.badRequest("lesson_plan.title_required");
		}
		return clean;
	}

	/** The generic notice to the author, only when the school asked for it: its name and nothing of the plan or the decision. */
	private void notifyAuthor(UUID schoolId, PlanRow plan, UUID reviewId) {
		if (!this.settings.getBoolean(NOTIFY_SETTING, SettingScope.school(schoolId))) {
			return;
		}
		String school = this.jdbc.sql("select name from schools where id = :id").param("id", schoolId).query(String.class).single();
		this.notifications.notify(NotificationRequest.to(NOTIFICATION, plan.ownerId())
			.args(school)
			.school(schoolId)
			.source("lesson_plan_review", reviewId)
			.path("/lesson-plans/" + plan.id())
			.build());
	}

	private PlanView view(CurrentUser user, Caller caller, PlanRow plan) {
		UUID planId = plan.id();
		boolean mine = plan.ownerId().equals(caller.userId()) && caller.staff();
		boolean live = plan.status() != Status.ARCHIVED;
		Actions actions = new Actions(mine && live, mine && plan.status() == Status.DRAFT,
				plan.status() == Status.SUBMITTED && reviews(caller, planId), mine && live, mine && plan.firstSubmittedAt() == null);
		List<UUID> linked = resourceIds(planId);
		Map<UUID, LinkedResource> readable = new LinkedHashMap<>();
		this.library.readable(user, plan.schoolId(), linked).forEach((r) -> readable.put(r.id(), r));
		List<ResourceView> resources = linked.stream()
			.filter(readable::containsKey)
			.map((id) -> new ResourceView(id, readable.get(id).title(), readable.get(id).resourceType()))
			.toList();
		List<RevisionRef> revisions = this.jdbc
			.sql("select revision, created_at from lesson_plan_revisions where lesson_plan_id = :plan order by revision")
			.param("plan", planId)
			.query((rs, i) -> new RevisionRef(rs.getInt(1), Rows.instant(rs, "created_at")))
			.list();
		List<ReviewView> reviews = this.jdbc.sql("""
				select r.id, r.revision, r.reviewer_id, u.display_name, r.decision, r.comment, r.decided_at
				from lesson_plan_reviews r join users u on u.id = r.reviewer_id where r.lesson_plan_id = :plan order by r.revision""")
			.param("plan", planId)
			.query((rs, i) -> new ReviewView(Rows.uuid(rs, "id"), rs.getInt("revision"), Rows.uuid(rs, "reviewer_id"), rs.getString("display_name"),
					Decision.valueOf(rs.getString("decision")), rs.getString("comment"), Rows.instant(rs, "decided_at")))
			.list();
		return new PlanView(plan.summary(), this.templates.get(plan.templateId()), plan.content(), plan.version(), resources, revisions, reviews,
				actions);
	}

	private List<UUID> objectiveIds(CurrentUser user, UUID planId) {
		return this.tagging.tagsOf(user, CurriculumTargetType.LESSON_PLAN, planId).stream().map((t) -> t.objective().id()).toList();
	}

	private List<UUID> resourceIds(UUID planId) {
		return new ArrayList<>(this.jdbc.sql("select resource_id from lesson_plan_resources where lesson_plan_id = :plan order by position")
			.param("plan", planId)
			.query(UUID.class)
			.list());
	}

	private static String array(List<UUID> ids) {
		return "{" + String.join(",", ids.stream().map(UUID::toString).toList()) + "}";
	}

	private static List<UUID> uuids(Array array) throws SQLException {
		return List.of((UUID[]) array.getArray());
	}

	private boolean exists(String sql, UUID a, UUID b) {
		return this.jdbc.sql(sql).param("a", a).param("b", b).query(Boolean.class).single();
	}

	private static void filter(StringBuilder where, Map<String, Object> params, String condition, String name, Object value) {
		if (value != null) {
			where.append(" and ").append(condition);
			params.put(name, value);
		}
	}

	private static UUID cursorId(String cursor) {
		try {
			return UUID.fromString(Cursors.decode(cursor, 1).getFirst());
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	private static AuditEntry audit(String action, UUID planId, UUID schoolId) {
		return AuditEntry.of(action, AuditOutcome.SUCCESS).target("lesson_plan", planId).school(schoolId);
	}

}
