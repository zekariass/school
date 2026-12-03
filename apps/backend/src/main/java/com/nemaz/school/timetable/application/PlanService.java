package com.nemaz.school.timetable.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.calendar.ManagedCalendarEvents;
import com.nemaz.school.calendar.ManagedCalendarEvents.Kind;
import com.nemaz.school.calendar.ManagedCalendarEvents.Outcome;
import com.nemaz.school.calendar.ManagedCalendarEvents.Spec;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.timetable.AcademicPlanPublished;
import com.nemaz.school.timetable.application.PlanModels.PlanDetailView;
import com.nemaz.school.timetable.application.PlanModels.PlanItemRequest;
import com.nemaz.school.timetable.application.PlanModels.PlanItemType;
import com.nemaz.school.timetable.application.PlanModels.PlanItemView;
import com.nemaz.school.timetable.application.PlanModels.PlanRequest;
import com.nemaz.school.timetable.application.PlanModels.PlanStatus;
import com.nemaz.school.timetable.application.PlanModels.PlanUpdateRequest;
import com.nemaz.school.timetable.application.PlanModels.PlanView;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The annual academic plan (Database_Design §4.30, spec §134.1, M37b): a school's (or a campus's) dates for an academic year,
 * built as a DRAFT, published to the calendar, and kept as the <b>source</b> of what the calendar shows. Callers authorize
 * ({@code school.timetable.manage}, feature {@code timetable}).
 * <ul>
 * <li><b>Publishing</b> makes one all-day calendar event per item through {@link ManagedCalendarEvents} (the calendar module is
 * the only writer of {@code events}: dates in the school's or campus's zone, never instants from here) and stores the event id on
 * the item. Publishing again is a reconciliation: an item whose event exists is updated to match (and left alone when it already
 * does), one without an event gets one. Items are edited while the plan is PUBLISHED: the change moves the item's event in the
 * same transaction, adding an item adds an event, removing one removes it. The calendar API refuses to change these events
 * itself (409 {@code event.managed_elsewhere}).</li>
 * <li><b>Unpublishing</b> (back to DRAFT) removes every event of the plan and clears the links; an <b>archived</b> plan is frozen
 * and keeps its events as the record of the year.</li>
 * <li><b>Notification:</b> only when the plan asked for one ({@code notify_on_publish}) and only the first time it is published
 * ({@link AcademicPlanPublished}): the school's name only, to the school's (campus's) guardians and staff.</li>
 * <li>One PUBLISHED plan per school, academic year and campus (partial unique index).</li>
 * <li>Audit ({@code academic_plan.*}): ids, types, dates and counts, never a title or a description.</li>
 * </ul>
 */
@Service
@Transactional
public class PlanService {

	static final int MAX_ITEMS = 500;

	private static final int MAX_DAYS = 366;

	private static final String PLAN_SELECT = """
			select p.id, p.campus_id, p.academic_year_id, p.name, p.status, p.notify_on_publish, p.published_by, p.published_at, p.created_at,
			       (select count(*) from academic_plan_items i where i.plan_id = p.id) as items
			from academic_plans p""";

	private static final String ITEM_SELECT = """
			select i.id, i.plan_id, i.item_type, i.title, i.description, i.starts_on, i.ends_on, i.academic_period_id, i.grade_level_id,
			       i.event_id
			from academic_plan_items i""";

	/** A plan as the rules need it. */
	private record PlanRow(UUID id, UUID schoolId, UUID campusId, UUID academicYearId, PlanStatus status, boolean notifyOnPublish) {
	}

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final TimetableLookups lookups;

	private final ManagedCalendarEvents calendar;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	PlanService(JdbcClient jdbc, AuditLog audit, TimetableLookups lookups, ManagedCalendarEvents calendar, ApplicationEventPublisher events,
			Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.lookups = lookups;
		this.calendar = calendar;
		this.events = events;
		this.clock = clock;
	}

	// --- reading ------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<PlanView> list(UUID schoolId, PlanStatus status, UUID academicYearId) {
		return this.jdbc.sql(PLAN_SELECT + " " + """
				where p.school_id = :school and (cast(:status as text) is null or p.status = cast(:status as text))
				   and (cast(:year as uuid) is null or p.academic_year_id = cast(:year as uuid))
				 order by p.academic_year_id, p.created_at desc, p.id""")
			.param("school", schoolId)
			.param("status", (status != null) ? status.name() : null)
			.param("year", academicYearId)
			.query(PlanService::planView)
			.list();
	}

	@Transactional(readOnly = true)
	public PlanDetailView get(UUID schoolId, UUID planId) {
		PlanView plan = planView(schoolId, planId);
		return new PlanDetailView(plan, items(planId));
	}

	// --- plans --------------------------------------------------------------------------------

	public PlanDetailView create(UUID schoolId, PlanRequest r) {
		this.lookups.requireYear(schoolId, r.academicYearId());
		this.lookups.requireCampus(schoolId, r.campusId());
		String name = requireText(r.name(), "academic_plan.name_required");
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into academic_plans (id, school_id, campus_id, academic_year_id, name, notify_on_publish, created_by)
				values (:id, :school, :campus, :year, :name, :notify, :by)""")
			.param("id", id)
			.param("school", schoolId)
			.param("campus", r.campusId())
			.param("year", r.academicYearId())
			.param("name", name)
			.param("notify", Boolean.TRUE.equals(r.notifyOnPublish()))
			.param("by", CurrentUser.currentId())
			.update();
		this.audit.record(AuditEntry.of("academic_plan.create", AuditOutcome.SUCCESS).target("academic_plan", id).school(schoolId));
		return get(schoolId, id);
	}

	public PlanDetailView update(UUID schoolId, UUID planId, PlanUpdateRequest r) {
		PlanRow plan = lock(schoolId, planId);
		requireNotArchived(plan);
		String name = (r.name() != null) ? requireText(r.name(), "academic_plan.name_required") : null;
		this.jdbc.sql("""
				update academic_plans set name = coalesce(:name, name), notify_on_publish = coalesce(:notify, notify_on_publish),
				       updated_at = now(), version = version + 1 where id = :id""")
			.param("name", name)
			.param("notify", r.notifyOnPublish())
			.param("id", planId)
			.update();
		this.audit.record(AuditEntry.of("academic_plan.update", AuditOutcome.SUCCESS).target("academic_plan", planId).school(schoolId));
		return get(schoolId, planId);
	}

	/** Deletes a DRAFT with its items (it has no events); a published or archived plan is unpublished or kept. */
	public void delete(UUID schoolId, UUID planId) {
		PlanRow plan = lock(schoolId, planId);
		if (plan.status() != PlanStatus.DRAFT) {
			throw ApiException.conflict("academic_plan.not_draft");
		}
		int items = itemCount(planId);
		this.jdbc.sql("delete from academic_plans where id = :id").param("id", planId).update();
		this.audit.record(AuditEntry.of("academic_plan.delete", AuditOutcome.SUCCESS)
			.target("academic_plan", planId)
			.school(schoolId)
			.metadata("items", items));
	}

	// --- items --------------------------------------------------------------------------------

	public PlanItemView addItem(UUID schoolId, UUID planId, PlanItemRequest r) {
		PlanRow plan = lock(schoolId, planId);
		requireNotArchived(plan);
		if (itemCount(planId) >= MAX_ITEMS) {
			throw ApiException.conflict("academic_plan.too_many_items");
		}
		Checked item = check(plan, r);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into academic_plan_items (id, plan_id, school_id, item_type, title, description, starts_on, ends_on, academic_period_id,
				                                 grade_level_id)
				values (:id, :plan, :school, :type, :title, :description, :starts, :ends, :period, :grade)""")
			.param("id", id)
			.param("plan", planId)
			.param("school", schoolId)
			.params(item.params())
			.update();
		if (plan.status() == PlanStatus.PUBLISHED) {
			sync(plan, id);
		}
		this.audit.record(AuditEntry.of("academic_plan.item.add", AuditOutcome.SUCCESS)
			.target("academic_plan_item", id)
			.school(schoolId)
			.metadata("planId", planId.toString())
			.metadata("type", r.itemType().name())
			.metadata("startsOn", r.startsOn().toString())
			.metadata("endsOn", r.endsOn().toString()));
		return item(planId, id);
	}

	/** Replaces an item; in a published plan its event moves with it. */
	public PlanItemView replaceItem(UUID schoolId, UUID planId, UUID itemId, PlanItemRequest r) {
		PlanRow plan = lock(schoolId, planId);
		requireNotArchived(plan);
		item(planId, itemId);
		Checked item = check(plan, r);
		this.jdbc.sql("""
				update academic_plan_items set item_type = :type, title = :title, description = :description, starts_on = :starts, ends_on = :ends,
				       academic_period_id = :period, grade_level_id = :grade, updated_at = now(), version = version + 1
				where id = :id""")
			.param("id", itemId)
			.params(item.params())
			.update();
		if (plan.status() == PlanStatus.PUBLISHED) {
			sync(plan, itemId);
		}
		this.audit.record(AuditEntry.of("academic_plan.item.update", AuditOutcome.SUCCESS)
			.target("academic_plan_item", itemId)
			.school(schoolId)
			.metadata("planId", planId.toString())
			.metadata("type", r.itemType().name())
			.metadata("startsOn", r.startsOn().toString())
			.metadata("endsOn", r.endsOn().toString()));
		return item(planId, itemId);
	}

	/** Removes an item; in a published plan its event is removed from the calendar with it. */
	public void deleteItem(UUID schoolId, UUID planId, UUID itemId) {
		PlanRow plan = lock(schoolId, planId);
		requireNotArchived(plan);
		PlanItemView item = item(planId, itemId);
		this.jdbc.sql("delete from academic_plan_items where id = :id").param("id", itemId).update();
		if (item.eventId() != null) {
			this.calendar.remove(ManagedCalendarEvents.ACADEMIC_PLAN, schoolId, item.eventId());
		}
		this.audit.record(AuditEntry.of("academic_plan.item.remove", AuditOutcome.SUCCESS)
			.target("academic_plan_item", itemId)
			.school(schoolId)
			.metadata("planId", planId.toString()));
	}

	// --- publishing ---------------------------------------------------------------------------

	/**
	 * Publishes a DRAFT: the plan becomes PUBLISHED and every item gets its calendar event. On a plan that is already PUBLISHED it
	 * reconciles (an item without an event gets one, one whose event differs is updated) and changes nothing else, so a retry is
	 * safe. 409 {@code academic_plan.empty} / {@code already_published} / {@code archived}; 403 {@code calendar.feature_disabled}.
	 */
	public PlanDetailView publish(UUID schoolId, UUID planId) {
		PlanRow draft = lock(schoolId, planId);
		requireNotArchived(draft);
		boolean first = draft.status() == PlanStatus.DRAFT;
		if (first) {
			AdvisoryLocks.acquire(this.jdbc, "timetable.plan:" + schoolId + ":" + draft.academicYearId());
			if (itemCount(planId) == 0) {
				throw ApiException.conflict("academic_plan.empty");
			}
			boolean taken = this.jdbc.sql("""
					select exists (select 1 from academic_plans where school_id = :school and academic_year_id = :year and status = 'PUBLISHED'
					  and campus_id is not distinct from :campus and id <> :id)""")
				.param("school", schoolId)
				.param("year", draft.academicYearId())
				.param("campus", draft.campusId())
				.param("id", planId)
				.query(Boolean.class)
				.single();
			if (taken) {
				throw ApiException.conflict("academic_plan.already_published");
			}
			try {
				this.jdbc.sql("""
						update academic_plans set status = 'PUBLISHED', published_by = :by, published_at = :at, updated_at = now(),
						       version = version + 1 where id = :id""")
					.param("by", CurrentUser.currentId())
					.param("at", Timestamp.from(this.clock.instant()))
					.param("id", planId)
					.update();
			}
			catch (DataIntegrityViolationException ex) {
				if (Constraints.violated(ex, "ux_academic_plan_one_published")) {
					throw ApiException.conflict("academic_plan.already_published");
				}
				throw ex;
			}
		}
		PlanRow plan = new PlanRow(draft.id(), schoolId, draft.campusId(), draft.academicYearId(), PlanStatus.PUBLISHED,
				draft.notifyOnPublish());
		List<UUID> items = this.jdbc.sql("select id from academic_plan_items where plan_id = :plan order by starts_on, id")
			.param("plan", planId)
			.query(UUID.class)
			.list();
		int changed = 0;
		for (UUID itemId : items) {
			if (sync(plan, itemId)) {
				changed++;
			}
		}
		if (first || changed > 0) {
			this.audit.record(AuditEntry.of(first ? "academic_plan.publish" : "academic_plan.republish", AuditOutcome.SUCCESS)
				.target("academic_plan", planId)
				.school(schoolId)
				.metadata("items", items.size())
				.metadata("eventsWritten", changed));
		}
		if (first && plan.notifyOnPublish()) {
			this.events.publishEvent(new AcademicPlanPublished(planId, schoolId, CurrentUser.currentId()));
		}
		return get(schoolId, planId);
	}

	/** Back to DRAFT: every event of the plan is removed from the calendar and the links are cleared. A DRAFT stays as it is. */
	public PlanDetailView unpublish(UUID schoolId, UUID planId) {
		PlanRow plan = lock(schoolId, planId);
		requireNotArchived(plan);
		if (plan.status() == PlanStatus.PUBLISHED) {
			List<UUID> eventIds = this.jdbc.sql("select event_id from academic_plan_items where plan_id = :plan and event_id is not null")
				.param("plan", planId)
				.query(UUID.class)
				.list();
			this.jdbc.sql("update academic_plan_items set event_id = null, updated_at = now(), version = version + 1 where plan_id = :plan and event_id is not null")
				.param("plan", planId)
				.update();
			eventIds.forEach((id) -> this.calendar.remove(ManagedCalendarEvents.ACADEMIC_PLAN, schoolId, id));
			this.jdbc.sql("""
					update academic_plans set status = 'DRAFT', published_by = null, published_at = null, updated_at = now(), version = version + 1
					where id = :id""").param("id", planId).update();
			this.audit.record(AuditEntry.of("academic_plan.unpublish", AuditOutcome.SUCCESS)
				.target("academic_plan", planId)
				.school(schoolId)
				.metadata("eventsRemoved", eventIds.size()));
		}
		return get(schoolId, planId);
	}

	/** Freezes the plan (the year is over, or the plan is not wanted): its events, if any, stay in the calendar as the record. */
	public PlanDetailView archive(UUID schoolId, UUID planId) {
		PlanRow plan = lock(schoolId, planId);
		if (plan.status() != PlanStatus.ARCHIVED) {
			this.jdbc.sql("update academic_plans set status = 'ARCHIVED', updated_at = now(), version = version + 1 where id = :id")
				.param("id", planId)
				.update();
			this.audit.record(AuditEntry.of("academic_plan.archive", AuditOutcome.SUCCESS)
				.target("academic_plan", planId)
				.school(schoolId)
				.metadata("wasPublished", plan.status() == PlanStatus.PUBLISHED));
		}
		return get(schoolId, planId);
	}

	// --- the calendar link --------------------------------------------------------------------

	/** Makes the calendar event of one item equal to the item (creating it when there is none); true when something was written. */
	private boolean sync(PlanRow plan, UUID itemId) {
		PlanItemView item = item(plan.id(), itemId);
		Spec spec = new Spec(plan.schoolId(), (item.gradeLevelId() == null) ? plan.campusId() : null, item.gradeLevelId(), kind(item.itemType()),
				item.title(), item.description(), item.startsOn(), item.endsOn());
		if (item.eventId() != null) {
			Outcome outcome = this.calendar.update(ManagedCalendarEvents.ACADEMIC_PLAN, item.eventId(), spec);
			if (outcome != Outcome.MISSING) {
				return outcome == Outcome.CHANGED;
			}
		}
		UUID eventId = this.calendar.create(ManagedCalendarEvents.ACADEMIC_PLAN, CurrentUser.currentId(), spec);
		this.jdbc.sql("update academic_plan_items set event_id = :event where id = :id").param("event", eventId).param("id", itemId).update();
		return true;
	}

	static Kind kind(PlanItemType type) {
		return switch (type) {
			case EXAM_WINDOW -> Kind.EXAM;
			case HOLIDAY, DEADLINE -> Kind.OTHER;
			case TERM_START, TERM_END, ACTIVITY, MEETING, TRAINING -> Kind.SCHOOL_EVENT;
		};
	}

	// --- checks -------------------------------------------------------------------------------

	/** The checked, cleaned values of an item request, as statement parameters. */
	private record Checked(java.util.Map<String, Object> params) {
	}

	private Checked check(PlanRow plan, PlanItemRequest r) {
		String title = requireText(r.title(), "academic_plan.title_required");
		String description = (r.description() == null) ? null : PlainText.clean(r.description());
		if (description != null && description.isEmpty()) {
			description = null;
		}
		LocalDate from = r.startsOn();
		LocalDate to = r.endsOn();
		if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
			throw ApiException.badRequest("academic_plan.item_dates_invalid");
		}
		boolean oneDay = r.itemType() == PlanItemType.TERM_START || r.itemType() == PlanItemType.TERM_END || r.itemType() == PlanItemType.DEADLINE;
		if (oneDay && !from.equals(to)) {
			throw ApiException.badRequest("academic_plan.item_dates_invalid");
		}
		LocalDate[] year = this.jdbc.sql("select starts_on, ends_on from academic_years where id = :id")
			.param("id", plan.academicYearId())
			.query((rs, i) -> new LocalDate[] { Rows.date(rs, "starts_on"), Rows.date(rs, "ends_on") })
			.single();
		if (from.isBefore(year[0]) || to.isAfter(year[1])) {
			throw ApiException.badRequest("academic_plan.item_outside_year");
		}
		if (r.academicPeriodId() != null) {
			boolean ok = this.jdbc.sql("select exists (select 1 from academic_periods where id = :id and school_id = :school and academic_year_id = :year)")
				.param("id", r.academicPeriodId())
				.param("school", plan.schoolId())
				.param("year", plan.academicYearId())
				.query(Boolean.class)
				.single();
			if (!ok) {
				throw ApiException.badRequest("academic_plan.academic_period_invalid");
			}
		}
		if (r.gradeLevelId() != null) {
			if (plan.campusId() != null) {
				throw ApiException.badRequest("academic_plan.grade_level_campus_conflict");
			}
			boolean ok = this.jdbc.sql("select exists (select 1 from grade_levels where id = :id and school_id = :school)")
				.param("id", r.gradeLevelId())
				.param("school", plan.schoolId())
				.query(Boolean.class)
				.single();
			if (!ok) {
				throw ApiException.badRequest("academic_plan.grade_level_invalid");
			}
		}
		java.util.Map<String, Object> params = new java.util.LinkedHashMap<>();
		params.put("type", r.itemType().name());
		params.put("title", title);
		params.put("description", description);
		params.put("starts", from);
		params.put("ends", to);
		params.put("period", r.academicPeriodId());
		params.put("grade", r.gradeLevelId());
		return new Checked(params);
	}

	private static String requireText(String raw, String code) {
		String text = (raw == null) ? "" : PlainText.clean(raw);
		if (text.isEmpty()) {
			throw ApiException.badRequest(code);
		}
		return text;
	}

	private static void requireNotArchived(PlanRow plan) {
		if (plan.status() == PlanStatus.ARCHIVED) {
			throw ApiException.conflict("academic_plan.archived");
		}
	}

	// --- reads --------------------------------------------------------------------------------

	/** The plan of the school, locked for update (writers of one plan are serialized); 404 {@code academic_plan.not_found}. */
	private PlanRow lock(UUID schoolId, UUID planId) {
		return this.jdbc.sql("""
				select id, campus_id, academic_year_id, status, notify_on_publish from academic_plans
				where id = :id and school_id = :school for update""")
			.param("id", planId)
			.param("school", schoolId)
			.query((rs, i) -> new PlanRow(Rows.uuid(rs, "id"), schoolId, Rows.uuid(rs, "campus_id"), Rows.uuid(rs, "academic_year_id"),
					PlanStatus.valueOf(rs.getString("status")), rs.getBoolean("notify_on_publish")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("academic_plan.not_found"));
	}

	private PlanView planView(UUID schoolId, UUID planId) {
		return this.jdbc.sql(PLAN_SELECT + " where p.id = :id and p.school_id = :school")
			.param("id", planId)
			.param("school", schoolId)
			.query(PlanService::planView)
			.optional()
			.orElseThrow(() -> ApiException.notFound("academic_plan.not_found"));
	}

	private int itemCount(UUID planId) {
		return this.jdbc.sql("select count(*) from academic_plan_items where plan_id = :plan").param("plan", planId).query(Integer.class).single();
	}

	private List<PlanItemView> items(UUID planId) {
		return this.jdbc.sql(ITEM_SELECT + " where i.plan_id = :plan order by i.starts_on, i.ends_on, i.id")
			.param("plan", planId)
			.query(PlanService::itemView)
			.list();
	}

	private PlanItemView item(UUID planId, UUID itemId) {
		return this.jdbc.sql(ITEM_SELECT + " where i.id = :id and i.plan_id = :plan")
			.param("id", itemId)
			.param("plan", planId)
			.query(PlanService::itemView)
			.optional()
			.orElseThrow(() -> ApiException.notFound("academic_plan.item_not_found"));
	}

	private static PlanView planView(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		return new PlanView(Rows.uuid(rs, "id"), Rows.uuid(rs, "academic_year_id"), Rows.uuid(rs, "campus_id"), rs.getString("name"),
				PlanStatus.valueOf(rs.getString("status")), rs.getBoolean("notify_on_publish"), Rows.uuid(rs, "published_by"),
				Rows.instant(rs, "published_at"), rs.getInt("items"), Rows.instant(rs, "created_at"));
	}

	private static PlanItemView itemView(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		return new PlanItemView(Rows.uuid(rs, "id"), Rows.uuid(rs, "plan_id"), PlanItemType.valueOf(rs.getString("item_type")),
				rs.getString("title"), rs.getString("description"), Rows.date(rs, "starts_on"), Rows.date(rs, "ends_on"),
				Rows.uuid(rs, "academic_period_id"), Rows.uuid(rs, "grade_level_id"), Rows.uuid(rs, "event_id"));
	}

}
