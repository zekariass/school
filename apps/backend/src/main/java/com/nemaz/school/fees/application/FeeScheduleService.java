package com.nemaz.school.fees.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.BillingPeriods.Period;
import com.nemaz.school.fees.application.FeeModels.ApprovalMode;
import com.nemaz.school.fees.application.FeeModels.BillingCycle;
import com.nemaz.school.fees.application.FeeModels.ScheduleRequest;
import com.nemaz.school.fees.application.FeeModels.ScheduleStatus;
import com.nemaz.school.fees.application.FeeModels.ScheduleUpdate;
import com.nemaz.school.fees.application.FeeModels.ScheduleView;
import com.nemaz.school.fees.application.FeeModels.StructureStatus;
import com.nemaz.school.fees.application.FeeSetupService.StructureRow;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Billing schedules, the periodic payment set-up of a school. A schedule bills the items of its structure that have the schedule's
 * billing cycle (a school with monthly tuition and a yearly registration fee has two schedules on one structure). It is created
 * as DRAFT and <b>activated by a second person</b> (a different holder of {@code school.fees.manage}); a school that switched
 * {@code fees.single_person_mode} on, or {@code fees.second_approval} off, may activate its own, and the audit row says so. After
 * the activation the job {@code fees.schedule-run} invoices every period by itself, with no further approval. A schedule bills from
 * the day it is activated on: earlier periods are not back-billed (a manual run does that, with a dry run first).
 */
@Service
@Transactional
public class FeeScheduleService {

	private final FeeAccess access;

	private final FeeSetupService setup;

	private final FeeBasis basis;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	FeeScheduleService(FeeAccess access, FeeSetupService setup, FeeBasis basis, JdbcClient jdbc, AuditLog audit) {
		this.access = access;
		this.setup = setup;
		this.basis = basis;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	public ScheduleView create(CurrentUser user, UUID schoolId, ScheduleRequest r) {
		this.access.requireManage(user, schoolId);
		StructureRow structure = this.setup.lockStructure(schoolId, r.feeStructureId());
		if (structure.status() == StructureStatus.ARCHIVED) {
			throw ApiException.conflict("fee.structure_archived");
		}
		int day = (r.dayOfMonth() != null) ? r.dayOfMonth() : 1;
		int dueAfter = (r.dueAfterDays() != null) ? r.dueAfterDays() : 14;
		validate(day, dueAfter, r.startsOn(), r.endsOn());
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into fee_billing_schedules (id, school_id, fee_structure_id, cycle, day_of_month, due_after_days, starts_on,
					                                   ends_on, created_by)
					values (:id, :s, :structure, :cycle, :day, :due, :starts, :ends, :by)""")
				.param("id", id)
				.param("s", schoolId)
				.param("structure", r.feeStructureId())
				.param("cycle", r.cycle().name())
				.param("day", day)
				.param("due", dueAfter)
				.param("starts", r.startsOn())
				.param("ends", r.endsOn())
				.param("by", user.userId())
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			if (Constraints.violated(ex, "ux_fee_schedule_live")) {
				throw ApiException.conflict("fee.schedule_exists");
			}
			throw ex;
		}
		this.audit.record(AuditEntry.of("fees.schedule.create", AuditOutcome.SUCCESS)
			.target("fee_schedule", id)
			.school(schoolId)
			.metadata("cycle", r.cycle().name())
			.metadata("feeStructureId", r.feeStructureId().toString()));
		return view(schoolId, id);
	}

	public ScheduleView update(CurrentUser user, UUID schoolId, UUID scheduleId, ScheduleUpdate r) {
		this.access.requireManage(user, schoolId);
		ScheduleRow s = lock(schoolId, scheduleId);
		if (s.status() != ScheduleStatus.DRAFT) {
			throw ApiException.conflict("fee.schedule_not_draft");
		}
		int day = (r.dayOfMonth() != null) ? r.dayOfMonth() : s.dayOfMonth();
		int dueAfter = (r.dueAfterDays() != null) ? r.dueAfterDays() : s.dueAfterDays();
		LocalDate starts = (r.startsOn() != null) ? r.startsOn() : s.startsOn();
		LocalDate ends = (r.endsOn() != null) ? r.endsOn() : s.endsOn();
		validate(day, dueAfter, starts, ends);
		this.jdbc.sql("""
				update fee_billing_schedules set day_of_month = :day, due_after_days = :due, starts_on = :starts, ends_on = :ends,
				       updated_at = now(), version = version + 1
				where id = :id""")
			.param("day", day)
			.param("due", dueAfter)
			.param("starts", starts)
			.param("ends", ends)
			.param("id", scheduleId)
			.update();
		this.audit.record(AuditEntry.of("fees.schedule.update", AuditOutcome.SUCCESS).target("fee_schedule", scheduleId).school(schoolId));
		return view(schoolId, scheduleId);
	}

	/**
	 * Activates a DRAFT schedule. Needs {@code school.fees.manage} and, unless the school allows otherwise, somebody other than the
	 * creator ({@code 403 fee.second_person_required}). The structure must be ACTIVE and have items of the schedule's cycle, and
	 * at least one billing period must still lie ahead.
	 */
	public ScheduleView activate(CurrentUser user, UUID schoolId, UUID scheduleId) {
		this.access.requireManage(user, schoolId);
		ScheduleRow s = lock(schoolId, scheduleId);
		if (s.status() != ScheduleStatus.DRAFT) {
			throw ApiException.conflict("fee.schedule_state");
		}
		requireBillable(schoolId, s);
		ApprovalMode mode = this.access.approval(schoolId, s.createdBy(), user.userId());
		LocalDate today = this.access.today(schoolId);
		Period first = BillingPeriods.firstOnOrAfter(periods(schoolId, s), today)
			.orElseThrow(() -> ApiException.conflict("fee.schedule_no_periods"));
		this.jdbc.sql("""
				update fee_billing_schedules set status = 'ACTIVE', approved_by = :by, approved_at = now(), activation_mode = :mode,
				       next_run_on = :next, updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("mode", mode.name())
			.param("next", first.issueDate())
			.param("id", scheduleId)
			.update();
		this.audit.record(AuditEntry.of("fees.schedule.activate", AuditOutcome.SUCCESS)
			.target("fee_schedule", scheduleId)
			.school(schoolId)
			.metadata("activationMode", mode.name())
			// a one-person school approving its own schedule is allowed, never silent
			.metadata("flagged", mode != ApprovalMode.SECOND_PERSON)
			.metadata("createdBy", s.createdBy().toString()));
		return view(schoolId, scheduleId);
	}

	public ScheduleView pause(CurrentUser user, UUID schoolId, UUID scheduleId) {
		this.access.requireManage(user, schoolId);
		ScheduleRow s = lock(schoolId, scheduleId);
		if (s.status() != ScheduleStatus.ACTIVE) {
			throw ApiException.conflict("fee.schedule_state");
		}
		this.jdbc.sql("update fee_billing_schedules set status = 'PAUSED', next_run_on = null, updated_at = now(), version = version + 1 where id = :id")
			.param("id", scheduleId)
			.update();
		this.audit.record(AuditEntry.of("fees.schedule.pause", AuditOutcome.SUCCESS).target("fee_schedule", scheduleId).school(schoolId));
		return view(schoolId, scheduleId);
	}

	/** Resumes a PAUSED schedule: periods that fell in the pause are not back-billed. No new approval: its terms cannot change after activation. */
	public ScheduleView resume(CurrentUser user, UUID schoolId, UUID scheduleId) {
		this.access.requireManage(user, schoolId);
		ScheduleRow s = lock(schoolId, scheduleId);
		if (s.status() != ScheduleStatus.PAUSED) {
			throw ApiException.conflict("fee.schedule_state");
		}
		requireBillable(schoolId, s);
		Period first = BillingPeriods.firstOnOrAfter(periods(schoolId, s), this.access.today(schoolId))
			.orElseThrow(() -> ApiException.conflict("fee.schedule_no_periods"));
		this.jdbc.sql("update fee_billing_schedules set status = 'ACTIVE', next_run_on = :next, updated_at = now(), version = version + 1 where id = :id")
			.param("next", first.issueDate())
			.param("id", scheduleId)
			.update();
		this.audit.record(AuditEntry.of("fees.schedule.resume", AuditOutcome.SUCCESS).target("fee_schedule", scheduleId).school(schoolId));
		return view(schoolId, scheduleId);
	}

	public ScheduleView end(CurrentUser user, UUID schoolId, UUID scheduleId) {
		this.access.requireManage(user, schoolId);
		ScheduleRow s = lock(schoolId, scheduleId);
		if (s.status() == ScheduleStatus.ENDED) {
			return view(schoolId, scheduleId);
		}
		this.jdbc.sql("update fee_billing_schedules set status = 'ENDED', next_run_on = null, updated_at = now(), version = version + 1 where id = :id")
			.param("id", scheduleId)
			.update();
		this.audit.record(AuditEntry.of("fees.schedule.end", AuditOutcome.SUCCESS).target("fee_schedule", scheduleId).school(schoolId));
		return view(schoolId, scheduleId);
	}

	@Transactional(readOnly = true)
	public ScheduleView get(CurrentUser user, UUID schoolId, UUID scheduleId) {
		this.access.requireRead(user, schoolId);
		return view(schoolId, scheduleId);
	}

	@Transactional(readOnly = true)
	public CursorPage<ScheduleView> list(CurrentUser user, UUID schoolId, UUID feeStructureId, ScheduleStatus status, String cursor,
			Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder where = new StringBuilder("school_id = :s");
		if (feeStructureId != null) {
			where.append(" and fee_structure_id = :structure");
		}
		if (status != null) {
			where.append(" and status = :status");
		}
		UUID after = FeePaging.after(cursor);
		if (after != null) {
			where.append(" and id < :after");
		}
		JdbcClient.StatementSpec spec = this.jdbc.sql(SELECT + " where " + where + " order by id desc limit :limit")
			.param("s", schoolId)
			.param("limit", size + 1);
		if (feeStructureId != null) {
			spec = spec.param("structure", feeStructureId);
		}
		if (status != null) {
			spec = spec.param("status", status.name());
		}
		if (after != null) {
			spec = spec.param("after", after);
		}
		return FeePaging.page(spec.query(FeeScheduleService::viewRow).list(), size, ScheduleView::id);
	}

	// --- shared with the invoice runs ----------------------------------------------------------------

	record ScheduleRow(UUID id, UUID schoolId, UUID structureId, BillingCycle cycle, int dayOfMonth, int dueAfterDays,
			LocalDate startsOn, LocalDate endsOn, LocalDate nextRunOn, ScheduleStatus status, UUID createdBy) {
	}

	ScheduleRow lock(UUID schoolId, UUID scheduleId) {
		return row(schoolId, scheduleId, true);
	}

	ScheduleRow row(UUID schoolId, UUID scheduleId, boolean forUpdate) {
		return this.jdbc.sql("""
				select id, school_id, fee_structure_id, cycle, day_of_month, due_after_days, starts_on, ends_on, next_run_on, status,
				       created_by from fee_billing_schedules where id = :id and school_id = :s""" + (forUpdate ? " for update" : ""))
			.param("id", scheduleId)
			.param("s", schoolId)
			.query((rs, i) -> new ScheduleRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "fee_structure_id"),
					BillingCycle.valueOf(rs.getString("cycle")), rs.getInt("day_of_month"), rs.getInt("due_after_days"),
					Rows.date(rs, "starts_on"), Rows.date(rs, "ends_on"), Rows.date(rs, "next_run_on"),
					ScheduleStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "created_by")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.schedule_not_found"));
	}

	List<Period> periods(UUID schoolId, ScheduleRow s) {
		return BillingPeriods.of(s.cycle(), s.dayOfMonth(), s.startsOn(), s.endsOn(), this.basis.of(schoolId, s.structureId()));
	}

	private void requireBillable(UUID schoolId, ScheduleRow s) {
		StructureRow structure = this.setup.lockStructure(schoolId, s.structureId());
		if (structure.status() != StructureStatus.ACTIVE) {
			throw ApiException.conflict("fee.structure_not_active");
		}
		boolean items = this.jdbc.sql("select exists (select 1 from fee_structure_items where structure_id = :id and billing_cycle = :cycle)")
			.param("id", s.structureId())
			.param("cycle", s.cycle().name())
			.query(Boolean.class)
			.single();
		if (!items) {
			throw ApiException.conflict("fee.schedule_no_items");
		}
	}

	private static void validate(int day, int dueAfter, LocalDate starts, LocalDate ends) {
		if (day < 1 || day > 28 || dueAfter < 0 || dueAfter > 365 || starts == null || (ends != null && ends.isBefore(starts))) {
			throw ApiException.badRequest("fee.schedule_invalid");
		}
	}

	private static final String SELECT = """
			select id, fee_structure_id, cycle, day_of_month, due_after_days, starts_on, ends_on, next_run_on, status, created_by,
			       approved_by, approved_at, activation_mode from fee_billing_schedules""";

	private ScheduleView view(UUID schoolId, UUID scheduleId) {
		return this.jdbc.sql(SELECT + " where id = :id and school_id = :s")
			.param("id", scheduleId)
			.param("s", schoolId)
			.query(FeeScheduleService::viewRow)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.schedule_not_found"));
	}

	private static ScheduleView viewRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		String mode = rs.getString("activation_mode");
		Instant approvedAt = Rows.instant(rs, "approved_at");
		return new ScheduleView(Rows.uuid(rs, "id"), Rows.uuid(rs, "fee_structure_id"), BillingCycle.valueOf(rs.getString("cycle")),
				rs.getInt("day_of_month"), rs.getInt("due_after_days"), Rows.date(rs, "starts_on"), Rows.date(rs, "ends_on"),
				Rows.date(rs, "next_run_on"), ScheduleStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "created_by"),
				Rows.uuid(rs, "approved_by"), approvedAt, (mode != null) ? ApprovalMode.valueOf(mode) : null);
	}

}
