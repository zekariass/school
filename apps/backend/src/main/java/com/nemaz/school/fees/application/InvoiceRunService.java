package com.nemaz.school.fees.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import com.nemaz.school.fees.InvoiceRunFinished;
import com.nemaz.school.fees.application.BillingPeriods.Basis;
import com.nemaz.school.fees.application.BillingPeriods.Period;
import com.nemaz.school.fees.application.DiscountMath.Discount;
import com.nemaz.school.fees.application.FeeModels.ApprovalMode;
import com.nemaz.school.fees.application.FeeModels.BillingCycle;
import com.nemaz.school.fees.application.FeeModels.DiscountType;
import com.nemaz.school.fees.application.FeeModels.InstallmentShare;
import com.nemaz.school.fees.application.FeeModels.ManualRunRequest;
import com.nemaz.school.fees.application.FeeModels.RunExceptionView;
import com.nemaz.school.fees.application.FeeModels.RunStatus;
import com.nemaz.school.fees.application.FeeModels.RunTrigger;
import com.nemaz.school.fees.application.FeeModels.RunView;
import com.nemaz.school.fees.application.FeeModels.StructureStatus;
import com.nemaz.school.fees.application.FeeScheduleService.ScheduleRow;
import com.nemaz.school.fees.application.FeeSetupService.StructureRow;
import com.nemaz.school.fees.application.InvoiceWriter.Assignment;
import com.nemaz.school.fees.application.InvoiceWriter.Ctx;
import com.nemaz.school.fees.application.InvoiceWriter.Draft;
import com.nemaz.school.fees.application.InvoiceWriter.ItemRow;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Invoice runs: the scheduled run of a billing schedule period and the manual run (dry run first, a second person's approval by
 * setting). One run bills one structure for one billing period ({@code billing_key}).
 * <ul>
 * <li><b>Idempotent:</b> an invoice is unique per (school, student, billing_key), so a rerun, a retry after a crash or a second
 * instance can never bill a student twice; a run is claimed by one instance at a time ({@code lease_until}).</li>
 * <li><b>Chunked and resumable:</b> students are billed {@value #CHUNK} at a time, each chunk in its own transaction with
 * {@code FOR UPDATE SKIP LOCKED} on the assignments; a run that stopped halfway ({@code FAILED}, or {@code RUNNING} past its lease)
 * is simply claimed again and bills those not yet billed.</li>
 * <li><b>Exceptions</b> (students of the structure's grade without an assignment) are stored as ids and a code on the run, listed
 * in the app, and never put in a notification.</li>
 * </ul>
 * The methods that run a run are deliberately not transactional as a whole: every chunk is its own transaction.
 */
@Service
public class InvoiceRunService {

	private static final Logger log = LoggerFactory.getLogger(InvoiceRunService.class);

	static final int CHUNK = 100;

	static final int MAX_PERIODS_PER_PASS = 12;

	static final Duration LEASE = Duration.ofMinutes(15);

	static final Duration DRY_RUN_VALID = Duration.ofHours(24);

	private static final UUID NIL = new UUID(0L, 0L);

	private final FeeAccess access;

	private final FeeSetupService setup;

	private final FeeScheduleService schedules;

	private final FeeBasis basis;

	private final InvoiceWriter writer;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	InvoiceRunService(FeeAccess access, FeeSetupService setup, FeeScheduleService schedules, FeeBasis basis, InvoiceWriter writer,
			JdbcClient jdbc, TransactionTemplate tx, AuditLog audit, ApplicationEventPublisher events, Clock clock) {
		this.access = access;
		this.setup = setup;
		this.schedules = schedules;
		this.basis = basis;
		this.writer = writer;
		this.jdbc = jdbc;
		this.tx = tx;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
	}

	// --- manual runs --------------------------------------------------------------------------------

	/**
	 * A manual run for the period that contains {@code periodDate}. A dry run counts what a real run would bill and records the
	 * result; a real run needs that dry run ({@code dryRunId}, same period, at most 24 hours old) and then either waits for a second
	 * person ({@link #approve}) or, where the school allows one person to do both, runs at once.
	 */
	public RunView manualRun(CurrentUser user, UUID schoolId, ManualRunRequest r) {
		this.access.requireManage(user, schoolId);
		Instant now = this.clock.instant();
		UUID runId;
		try {
			runId = this.tx.execute((status) -> createManual(user, schoolId, r, now));
		}
		catch (DataIntegrityViolationException ex) {
			if (Constraints.violated(ex, "ux_invoice_run_manual_live")) {
				throw ApiException.conflict("fee.run_in_progress");
			}
			throw ex;
		}
		RunView created = view(schoolId, runId);
		if (!r.dryRun() && !created.awaitingApproval()) {
			execute(runId);
			return view(schoolId, runId);
		}
		return created;
	}

	private UUID createManual(CurrentUser user, UUID schoolId, ManualRunRequest r, Instant now) {
		StructureRow structure = this.setup.structureRow(schoolId, r.feeStructureId());
		if (structure.status() != StructureStatus.ACTIVE) {
			throw ApiException.conflict("fee.structure_not_active");
		}
		Ctx ctx = context(schoolId, structure, r.billingCycle(), keyOf(schoolId, r), this.access.today(schoolId),
				dueAfter(r.dueAfterDays()), null);
		if (ctx.items().isEmpty()) {
			throw ApiException.conflict("fee.run_no_items");
		}
		UUID id = Ids.newId();
		if (r.dryRun()) {
			Counts counts = dryCount(ctx);
			insertRun(id, ctx, null, RunTrigger.MANUAL, true, null, user.userId(), null, null, RunStatus.DONE, now);
			this.jdbc.sql("""
					update invoice_runs set students_considered = :c, invoices_created = :n, invoices_skipped = :k,
					       started_at = :now, finished_at = :now where id = :id""")
				.param("c", counts.considered())
				.param("n", counts.created())
				.param("k", counts.considered() - counts.created())
				.param("now", Timestamp.from(now))
				.param("id", id)
				.update();
			int exceptions = replaceExceptions(ctx, id);
			this.jdbc.sql("update invoice_runs set exceptions_count = :e where id = :id").param("e", exceptions).param("id", id).update();
			this.audit.record(AuditEntry.of("fees.run.dry", AuditOutcome.SUCCESS)
				.target("invoice_run", id)
				.school(schoolId)
				.metadata("billingKey", ctx.billingKey())
				.metadata("wouldCreate", counts.created())
				.metadata("exceptions", exceptions));
			return id;
		}
		if (r.dryRunId() == null || !dryRunFits(schoolId, r.dryRunId(), ctx, now)) {
			throw ApiException.conflict("fee.run_dry_run_required");
		}
		ApprovalMode mode = this.access.approvalMode(schoolId);
		boolean needsSecondPerson = mode == ApprovalMode.SECOND_PERSON;
		insertRun(id, ctx, null, RunTrigger.MANUAL, false, r.dryRunId(), user.userId(), needsSecondPerson ? null : user.userId(),
				needsSecondPerson ? null : mode, RunStatus.QUEUED, now);
		this.audit.record(AuditEntry.of("fees.run.request", AuditOutcome.SUCCESS)
			.target("invoice_run", id)
			.school(schoolId)
			.metadata("billingKey", ctx.billingKey())
			.metadata("awaitingApproval", needsSecondPerson)
			// the school allowed one person to request and approve: never silent
			.metadata("flagged", !needsSecondPerson));
		return id;
	}

	/** Approves a queued manual run (a different holder of {@code school.fees.manage}, unless the school allows one person) and runs it. */
	public RunView approve(CurrentUser user, UUID schoolId, UUID runId) {
		this.access.requireManage(user, schoolId);
		this.tx.executeWithoutResult((status) -> {
			RunRow run = lockRun(schoolId, runId);
			if (run.trigger() != RunTrigger.MANUAL || run.dryRun() || run.status() != RunStatus.QUEUED || run.approvedBy() != null) {
				throw ApiException.conflict("fee.run_state_invalid");
			}
			ApprovalMode mode = this.access.approval(schoolId, run.requestedBy(), user.userId());
			this.jdbc.sql("update invoice_runs set approved_by = :by, approval_mode = :mode where id = :id")
				.param("by", user.userId())
				.param("mode", mode.name())
				.param("id", runId)
				.update();
			this.audit.record(AuditEntry.of("fees.run.approve", AuditOutcome.SUCCESS)
				.target("invoice_run", runId)
				.school(schoolId)
				.metadata("approvalMode", mode.name())
				.metadata("flagged", mode != ApprovalMode.SECOND_PERSON));
		});
		execute(runId);
		return view(schoolId, runId);
	}

	/** Cancels a manual run that is still waiting for its approval. */
	public RunView cancel(CurrentUser user, UUID schoolId, UUID runId) {
		this.access.requireManage(user, schoolId);
		this.tx.executeWithoutResult((status) -> {
			RunRow run = lockRun(schoolId, runId);
			if (run.trigger() != RunTrigger.MANUAL || run.dryRun() || run.status() != RunStatus.QUEUED) {
				throw ApiException.conflict("fee.run_state_invalid");
			}
			this.jdbc.sql("update invoice_runs set status = 'CANCELLED', finished_at = now() where id = :id").param("id", runId).update();
			this.audit.record(AuditEntry.of("fees.run.cancel", AuditOutcome.SUCCESS).target("invoice_run", runId).school(schoolId));
		});
		return view(schoolId, runId);
	}

	private String keyOf(UUID schoolId, ManualRunRequest r) {
		StructureRow structure = this.setup.structureRow(schoolId, r.feeStructureId());
		Basis b = this.basis.of(schoolId, structure.id());
		return BillingPeriods.keyFor(r.billingCycle(), r.periodDate(), b).orElseThrow(() -> ApiException.badRequest("fee.run_period_invalid"));
	}

	private static int dueAfter(Integer requested) {
		int due = (requested != null) ? requested : 14;
		if (due < 0 || due > 365) {
			throw ApiException.badRequest("fee.run_period_invalid");
		}
		return due;
	}

	private boolean dryRunFits(UUID schoolId, UUID dryRunId, Ctx ctx, Instant now) {
		return this.jdbc.sql("""
				select exists (select 1 from invoice_runs where id = :id and school_id = :s and dry_run and status = 'DONE'
				  and trigger = 'MANUAL' and fee_structure_id = :structure and billing_key = :key and billing_cycle = :cycle
				  and created_at >= :since)""")
			.param("id", dryRunId)
			.param("s", schoolId)
			.param("structure", ctx.structureId())
			.param("key", ctx.billingKey())
			.param("cycle", ctx.cycle().name())
			.param("since", Timestamp.from(now.minus(DRY_RUN_VALID)))
			.query(Boolean.class)
			.single();
	}

	// --- scheduled runs -----------------------------------------------------------------------------

	/**
	 * Bills every period of an ACTIVE schedule that is due in the school's own date (at most {@value #MAX_PERIODS_PER_PASS} per
	 * pass), then moves {@code next_run_on} on, or ends the schedule after its last period. Returns how many invoices were created.
	 * Safe to repeat and to run on several instances at once.
	 */
	public int runSchedule(UUID schoolId, UUID scheduleId) {
		int created = 0;
		for (int pass = 0; pass < MAX_PERIODS_PER_PASS; pass++) {
			ScheduleRow s = this.schedules.row(schoolId, scheduleId, false);
			LocalDate today = this.access.today(schoolId);
			if (s.status() != FeeModels.ScheduleStatus.ACTIVE || s.nextRunOn() == null || s.nextRunOn().isAfter(today)) {
				break;
			}
			List<Period> periods = this.schedules.periods(schoolId, s);
			Period period = periods.stream().filter((p) -> p.issueDate().equals(s.nextRunOn())).findFirst().orElse(null);
			if (period == null) {
				// the academic year or the schedule's dates changed since: continue with the next period that still exists
				moveOn(schoolId, s, BillingBoundary.from(periods, s.nextRunOn().minusDays(1)));
				continue;
			}
			UUID runId = this.tx.execute((status) -> findOrCreateScheduledRun(schoolId, s, period, today));
			Outcome outcome = execute(runId);
			created += outcome.created();
			if (outcome.status() != RunStatus.DONE) {
				break;
			}
			moveOn(schoolId, s, BillingBoundary.from(periods, period.issueDate()));
		}
		return created;
	}

	/** The next period after a date, or the end of the schedule. */
	private record BillingBoundary(Period next) {

		static BillingBoundary from(List<Period> periods, LocalDate after) {
			return new BillingBoundary(BillingPeriods.firstAfter(periods, after).orElse(null));
		}

	}

	private void moveOn(UUID schoolId, ScheduleRow s, BillingBoundary boundary) {
		this.tx.executeWithoutResult((status) -> {
			if (boundary.next() != null) {
				this.jdbc.sql("""
						update fee_billing_schedules set next_run_on = :next, updated_at = now(), version = version + 1
						where id = :id and school_id = :s and status = 'ACTIVE'""")
					.param("next", boundary.next().issueDate())
					.param("id", s.id())
					.param("s", schoolId)
					.update();
			}
			else {
				this.jdbc.sql("""
						update fee_billing_schedules set status = 'ENDED', next_run_on = null, updated_at = now(), version = version + 1
						where id = :id and school_id = :s and status = 'ACTIVE'""")
					.param("id", s.id())
					.param("s", schoolId)
					.update();
			}
		});
	}

	private UUID findOrCreateScheduledRun(UUID schoolId, ScheduleRow s, Period period, LocalDate today) {
		StructureRow structure = this.setup.structureRow(schoolId, s.structureId());
		Ctx ctx = context(schoolId, structure, s.cycle(), period.key(), today, s.dueAfterDays(), null);
		// one instance at a time creates the run of a schedule's period (this lock does not conflict with the foreign keys of invoices)
		this.jdbc.sql("select id from fee_billing_schedules where id = :id and school_id = :s for no key update")
			.param("id", s.id())
			.param("s", schoolId)
			.query(UUID.class)
			.optional();
		UUID id = Ids.newId();
		UUID inserted = this.jdbc.sql("""
				insert into invoice_runs (id, school_id, schedule_id, fee_structure_id, billing_cycle, billing_key, issue_date,
				                          due_after_days, trigger, dry_run, status)
				values (:id, :s, :schedule, :structure, :cycle, :key, :issue, :due, 'SCHEDULE', false, 'QUEUED')
				on conflict (schedule_id, billing_key) where trigger = 'SCHEDULE' and not dry_run do nothing
				returning id""")
			.param("id", id)
			.param("s", schoolId)
			.param("schedule", s.id())
			.param("structure", s.structureId())
			.param("cycle", s.cycle().name())
			.param("key", period.key())
			.param("issue", today)
			.param("due", s.dueAfterDays())
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (inserted != null) {
			return inserted;
		}
		return this.jdbc.sql("select id from invoice_runs where schedule_id = :schedule and billing_key = :key and trigger = 'SCHEDULE' and not dry_run")
			.param("schedule", s.id())
			.param("key", ctx.billingKey())
			.query(UUID.class)
			.single();
	}

	// --- executing a run ----------------------------------------------------------------------------

	/** What executing a run did. */
	public record Outcome(RunStatus status, int created) {
	}

	/**
	 * Executes a real run: claims it (one instance at a time; a run that is DONE, CANCELLED, waiting for its approval or held by
	 * another instance is left alone), bills the students not billed yet in chunks, records the exceptions and finishes. A failure
	 * marks the run FAILED (to be claimed again by the next pass) instead of throwing.
	 */
	public Outcome execute(UUID runId) {
		Ctx ctx = this.tx.execute((status) -> claim(runId));
		if (ctx == null) {
			return new Outcome(statusOf(runId), 0);
		}
		try {
			int exceptions = this.tx.execute((status) -> replaceExceptions(ctx, runId));
			int considered = considered(ctx);
			UUID after = NIL;
			Map<UUID, List<InstallmentShare>> plans = new HashMap<>();
			while (true) {
				UUID cursor = after;
				List<Assignment> done = this.tx.execute((status) -> chunk(ctx, cursor, plans));
				if (done == null || done.isEmpty()) {
					break;
				}
				after = done.getLast().id();
			}
			return this.tx.execute((status) -> finish(ctx, considered, exceptions));
		}
		catch (RuntimeException ex) {
			log.error("Invoice run {} failed: {}", runId, ex.getClass().getSimpleName());
			this.tx.executeWithoutResult((status) -> this.jdbc.sql("""
					update invoice_runs set status = 'FAILED', error_code = 'RUN_FAILED', lease_until = null, finished_at = now()
					where id = :id and status = 'RUNNING'""")
				.param("id", runId)
				.update());
			return new Outcome(RunStatus.FAILED, 0);
		}
	}

	/** Marks the run RUNNING for this instance, or null when it cannot be claimed. */
	private Ctx claim(UUID runId) {
		Instant now = this.clock.instant();
		RunRow run = this.jdbc.sql(RUN_SELECT + " where r.id = :id and r.dry_run = false and (r.trigger = 'SCHEDULE' or r.approved_by is not null)"
				+ " and (r.status in ('QUEUED', 'FAILED') or (r.status = 'RUNNING' and r.lease_until < :now)) for update skip locked")
			.param("id", runId)
			.param("now", Timestamp.from(now))
			.query(InvoiceRunService::runRow)
			.optional()
			.orElse(null);
		if (run == null) {
			return null;
		}
		this.jdbc.sql("""
				update invoice_runs set status = 'RUNNING', started_at = coalesce(started_at, :now), lease_until = :lease,
				       error_code = null, finished_at = null where id = :id""")
			.param("now", Timestamp.from(now))
			.param("lease", Timestamp.from(now.plus(LEASE)))
			.param("id", runId)
			.update();
		StructureRow structure = this.setup.structureRow(run.schoolId(), run.structureId());
		return context(run.schoolId(), structure, run.cycle(), run.billingKey(), run.issueDate(), run.dueAfterDays(), run.id());
	}

	private Ctx context(UUID schoolId, StructureRow structure, BillingCycle cycle, String key, LocalDate issueDate, int dueAfterDays,
			UUID runId) {
		List<ItemRow> items = this.jdbc.sql("""
				select si.id, si.fee_item_id, fi.name, fi.amount_minor, si.is_optional
				from fee_structure_items si join fee_items fi on fi.id = si.fee_item_id and fi.school_id = si.school_id
				where si.structure_id = :st and si.school_id = :s and si.billing_cycle = :cycle order by si.id""")
			.param("st", structure.id())
			.param("s", schoolId)
			.param("cycle", cycle.name())
			.query((rs, i) -> new ItemRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "fee_item_id"), rs.getString("name"),
					rs.getLong("amount_minor"), rs.getBoolean("is_optional")))
			.list();
		return new Ctx(runId, schoolId, structure.id(), structure.yearId(), structure.gradeLevelId(), structure.campusId(),
				structure.currency(), cycle, key, issueDate, dueAfterDays, items);
	}

	private static final String ASSIGNMENTS = """
			select a.id, a.student_id, a.payment_plan_id from student_fee_assignments a
			join school_students ss on ss.student_id = a.student_id and ss.school_id = a.school_id and ss.status = 'ACTIVE'
			where a.school_id = :s and a.fee_structure_id = :structure and a.status = 'ACTIVE' and a.effective_on <= :issue
			  and not exists (select 1 from invoices i where i.school_id = a.school_id and i.student_id = a.student_id
			                  and i.billing_key = :key)
			  and a.id > :after order by a.id limit :limit""";

	/** One chunk: the next assignments not billed yet, locked with SKIP LOCKED; returns the ones it looked at (empty = done). */
	private List<Assignment> chunk(Ctx ctx, UUID after, Map<UUID, List<InstallmentShare>> plans) {
		List<Assignment> assignments = assignments(ctx, after, true);
		if (assignments.isEmpty()) {
			return assignments;
		}
		Loaded loaded = load(ctx, assignments, plans);
		for (Assignment a : assignments) {
			Draft draft = this.writer.draft(ctx, loaded.optionals().getOrDefault(a.id(), Set.of()),
					loaded.discounts().getOrDefault(a.studentId(), List.of()));
			if (draft != null) {
				this.writer.write(ctx, a, draft, (a.planId() != null) ? loaded.plans().get(a.planId()) : null);
			}
		}
		this.jdbc.sql("update invoice_runs set lease_until = :lease where id = :id")
			.param("lease", Timestamp.from(this.clock.instant().plus(LEASE)))
			.param("id", ctx.runId())
			.update();
		return assignments;
	}

	private List<Assignment> assignments(Ctx ctx, UUID after, boolean lock) {
		return this.jdbc.sql(ASSIGNMENTS + (lock ? " for update of a skip locked" : ""))
			.param("s", ctx.schoolId())
			.param("structure", ctx.structureId())
			.param("issue", ctx.issueDate())
			.param("key", ctx.billingKey())
			.param("after", after)
			.param("limit", CHUNK)
			.query((rs, i) -> new Assignment(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "payment_plan_id")))
			.list();
	}

	private record Loaded(Map<UUID, Set<UUID>> optionals, Map<UUID, List<Discount>> discounts, Map<UUID, List<InstallmentShare>> plans) {
	}

	private Loaded load(Ctx ctx, List<Assignment> assignments, Map<UUID, List<InstallmentShare>> planCache) {
		List<UUID> assignmentIds = assignments.stream().map(Assignment::id).toList();
		List<UUID> studentIds = assignments.stream().map(Assignment::studentId).toList();
		Map<UUID, Set<UUID>> optionals = new HashMap<>();
		this.jdbc.sql("select assignment_id, structure_item_id from student_fee_assignment_items where school_id = :s and assignment_id in (:ids)")
			.param("s", ctx.schoolId())
			.param("ids", assignmentIds)
			.query((rs, i) -> {
				optionals.computeIfAbsent(Rows.uuid(rs, "assignment_id"), (k) -> new HashSet<>()).add(Rows.uuid(rs, "structure_item_id"));
				return 0;
			})
			.list();
		Map<UUID, List<Discount>> discounts = new HashMap<>();
		this.jdbc.sql("""
				select student_id, fee_item_id, discount_type, value_bps, amount_minor from fee_discounts
				where school_id = :s and status = 'ACTIVE' and valid_from <= :issue and (valid_to is null or valid_to >= :issue)
				  and student_id in (:ids) order by created_at, id""")
			.param("s", ctx.schoolId())
			.param("issue", ctx.issueDate())
			.param("ids", studentIds)
			.query((rs, i) -> {
				Integer bps = Rows.integer(rs, "value_bps");
				long amount = rs.getLong("amount_minor");
				Long amountMinor = rs.wasNull() ? null : amount;
				discounts.computeIfAbsent(Rows.uuid(rs, "student_id"), (k) -> new ArrayList<>())
					.add(new Discount(Rows.uuid(rs, "fee_item_id"), DiscountType.valueOf(rs.getString("discount_type")), bps, amountMinor));
				return 0;
			})
			.list();
		for (Assignment a : assignments) {
			if (a.planId() != null && !planCache.containsKey(a.planId())) {
				planCache.put(a.planId(), this.setup.plan(ctx.schoolId(), a.planId()).installments());
			}
		}
		return new Loaded(optionals, discounts, planCache);
	}

	record Counts(int considered, int created) {
	}

	/** A dry run: what a real run would bill now, with nothing written. */
	private Counts dryCount(Ctx ctx) {
		int considered = considered(ctx);
		int created = 0;
		UUID after = NIL;
		Map<UUID, List<InstallmentShare>> plans = new HashMap<>();
		while (true) {
			List<Assignment> assignments = assignments(ctx, after, false);
			if (assignments.isEmpty()) {
				break;
			}
			Loaded loaded = load(ctx, assignments, plans);
			for (Assignment a : assignments) {
				if (this.writer.draft(ctx, loaded.optionals().getOrDefault(a.id(), Set.of()),
						loaded.discounts().getOrDefault(a.studentId(), List.of())) != null) {
					created++;
				}
			}
			after = assignments.getLast().id();
		}
		return new Counts(considered, created);
	}

	/** The ACTIVE assignments of ACTIVE students that the run is about (billed or not). */
	private int considered(Ctx ctx) {
		return this.jdbc.sql("""
				select count(*) from student_fee_assignments a
				join school_students ss on ss.student_id = a.student_id and ss.school_id = a.school_id and ss.status = 'ACTIVE'
				where a.school_id = :s and a.fee_structure_id = :structure and a.status = 'ACTIVE' and a.effective_on <= :issue""")
			.param("s", ctx.schoolId())
			.param("structure", ctx.structureId())
			.param("issue", ctx.issueDate())
			.query(Integer.class)
			.single();
	}

	/** Records the students of the structure's grade that have no assignment (replaces what an earlier attempt of the run wrote). */
	private int replaceExceptions(Ctx ctx, UUID runId) {
		this.jdbc.sql("delete from invoice_run_exceptions where run_id = :id").param("id", runId).update();
		if (ctx.gradeLevelId() == null) {
			return 0;
		}
		return this.jdbc.sql("""
				insert into invoice_run_exceptions (id, run_id, school_id, student_id, reason_code)
				select uuidv7(), :run, :s, x.student_id, 'NO_ASSIGNMENT' from (
				  select distinct cs.student_id from class_students cs
				  join classes c on c.id = cs.class_id and c.school_id = cs.school_id
				  join school_students ss on ss.student_id = cs.student_id and ss.school_id = cs.school_id and ss.status = 'ACTIVE'
				  where cs.school_id = :s and cs.status = 'ACTIVE' and c.status = 'ACTIVE' and c.academic_year_id = :year
				    and c.grade_level_id = :grade and (cast(:campus as uuid) is null or c.campus_id = :campus)
				    and not exists (select 1 from student_fee_assignments a where a.student_id = cs.student_id
				                    and a.academic_year_id = :year and a.status = 'ACTIVE')
				) x""")
			.param("run", runId)
			.param("s", ctx.schoolId())
			.param("year", ctx.yearId())
			.param("grade", ctx.gradeLevelId())
			.param("campus", ctx.campusId())
			.update();
	}

	private Outcome finish(Ctx ctx, int considered, int exceptions) {
		Instant now = this.clock.instant();
		int created = this.jdbc.sql("select count(*) from invoices where run_id = :id").param("id", ctx.runId()).query(Integer.class).single();
		this.jdbc.sql("""
				update invoice_runs set status = 'DONE', finished_at = :now, lease_until = null, students_considered = :considered,
				       invoices_created = :created, invoices_skipped = :skipped, exceptions_count = :exceptions
				where id = :id""")
			.param("now", Timestamp.from(now))
			.param("considered", considered)
			.param("created", created)
			.param("skipped", Math.max(0, considered - created))
			.param("exceptions", exceptions)
			.param("id", ctx.runId())
			.update();
		boolean scheduled = this.jdbc.sql("select trigger = 'SCHEDULE' from invoice_runs where id = :id")
			.param("id", ctx.runId())
			.query(Boolean.class)
			.single();
		AuditEntry entry = AuditEntry.of("fees.run.complete", AuditOutcome.SUCCESS)
			.target("invoice_run", ctx.runId())
			.school(ctx.schoolId())
			.metadata("billingKey", ctx.billingKey())
			.metadata("created", created)
			.metadata("skipped", Math.max(0, considered - created))
			.metadata("exceptions", exceptions);
		this.audit.record(scheduled ? entry.actor(null) : entry);
		this.events.publishEvent(new InvoiceRunFinished(ctx.runId(), ctx.schoolId(), created, Math.max(0, considered - created), exceptions));
		return new Outcome(RunStatus.DONE, created);
	}

	private RunStatus statusOf(UUID runId) {
		return this.jdbc.sql("select status from invoice_runs where id = :id")
			.param("id", runId)
			.query((rs, i) -> RunStatus.valueOf(rs.getString("status")))
			.single();
	}

	// --- reading runs -------------------------------------------------------------------------------

	@org.springframework.transaction.annotation.Transactional(readOnly = true)
	public RunView get(CurrentUser user, UUID schoolId, UUID runId) {
		this.access.requireRead(user, schoolId);
		return view(schoolId, runId);
	}

	@org.springframework.transaction.annotation.Transactional(readOnly = true)
	public CursorPage<RunView> list(CurrentUser user, UUID schoolId, RunTrigger trigger, Boolean dryRun, RunStatus status, String cursor,
			Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder where = new StringBuilder("r.school_id = :s");
		if (trigger != null) {
			where.append(" and r.trigger = :trigger");
		}
		if (dryRun != null) {
			where.append(" and r.dry_run = :dry");
		}
		if (status != null) {
			where.append(" and r.status = :status");
		}
		UUID after = FeePaging.after(cursor);
		if (after != null) {
			where.append(" and r.id < :after");
		}
		JdbcClient.StatementSpec spec = this.jdbc.sql(RUN_SELECT + " where " + where + " order by r.id desc limit :limit")
			.param("s", schoolId)
			.param("limit", size + 1);
		if (trigger != null) {
			spec = spec.param("trigger", trigger.name());
		}
		if (dryRun != null) {
			spec = spec.param("dry", dryRun);
		}
		if (status != null) {
			spec = spec.param("status", status.name());
		}
		if (after != null) {
			spec = spec.param("after", after);
		}
		return FeePaging.page(spec.query(InvoiceRunService::runRow).list().stream().map(InvoiceRunService::toView).toList(), size,
				RunView::id);
	}

	@org.springframework.transaction.annotation.Transactional(readOnly = true)
	public CursorPage<RunExceptionView> exceptions(CurrentUser user, UUID schoolId, UUID runId, String cursor, Integer limit) {
		this.access.requireRead(user, schoolId);
		view(schoolId, runId);
		int size = Cursors.clampLimit(limit);
		UUID after = FeePaging.after(cursor);
		StringBuilder sql = new StringBuilder("""
				select e.id, e.student_id, u.display_name, e.reason_code from invoice_run_exceptions e
				join users u on u.id = e.student_id where e.run_id = :run and e.school_id = :s""");
		if (after != null) {
			sql.append(" and e.id < :after");
		}
		sql.append(" order by e.id desc limit :limit");
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql.toString()).param("run", runId).param("s", schoolId).param("limit", size + 1);
		if (after != null) {
			spec = spec.param("after", after);
		}
		record Row(UUID id, RunExceptionView view) {
		}
		List<Row> rows = spec.query((rs, i) -> new Row(Rows.uuid(rs, "id"),
				new RunExceptionView(Rows.uuid(rs, "student_id"), rs.getString("display_name"), rs.getString("reason_code")))).list();
		return FeePaging.page(rows, size, Row::id).map(Row::view);
	}

	RunView view(UUID schoolId, UUID runId) {
		return this.jdbc.sql(RUN_SELECT + " where r.id = :id and r.school_id = :s")
			.param("id", runId)
			.param("s", schoolId)
			.query(InvoiceRunService::runRow)
			.optional()
			.map(InvoiceRunService::toView)
			.orElseThrow(() -> ApiException.notFound("fee.run_not_found"));
	}

	private RunRow lockRun(UUID schoolId, UUID runId) {
		return this.jdbc.sql(RUN_SELECT + " where r.id = :id and r.school_id = :s for update of r")
			.param("id", runId)
			.param("s", schoolId)
			.query(InvoiceRunService::runRow)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.run_not_found"));
	}

	private void insertRun(UUID id, Ctx ctx, UUID scheduleId, RunTrigger trigger, boolean dry, UUID basedOn, UUID requestedBy,
			UUID approvedBy, ApprovalMode mode, RunStatus status, Instant now) {
		this.jdbc.sql("""
				insert into invoice_runs (id, school_id, schedule_id, fee_structure_id, billing_cycle, billing_key, issue_date,
				                          due_after_days, trigger, dry_run, based_on_run_id, status, requested_by, approved_by,
				                          approval_mode, created_at)
				values (:id, :s, :schedule, :structure, :cycle, :key, :issue, :due, :trigger, :dry, :based, :status, :requested,
				        :approved, :mode, :now)""")
			.param("id", id)
			.param("s", ctx.schoolId())
			.param("schedule", scheduleId)
			.param("structure", ctx.structureId())
			.param("cycle", ctx.cycle().name())
			.param("key", ctx.billingKey())
			.param("issue", ctx.issueDate())
			.param("due", ctx.dueAfterDays())
			.param("trigger", trigger.name())
			.param("dry", dry)
			.param("based", basedOn)
			.param("status", status.name())
			.param("requested", requestedBy)
			.param("approved", approvedBy)
			.param("mode", (mode != null) ? mode.name() : null)
			.param("now", Timestamp.from(now))
			.update();
	}

	record RunRow(UUID id, UUID schoolId, UUID scheduleId, UUID structureId, BillingCycle cycle, String billingKey, LocalDate issueDate,
			int dueAfterDays, RunTrigger trigger, boolean dryRun, RunStatus status, int considered, int created, int skipped,
			int exceptions, UUID requestedBy, UUID approvedBy, ApprovalMode approvalMode, Instant startedAt, Instant finishedAt) {
	}

	private static final String RUN_SELECT = """
			select r.id, r.school_id, r.schedule_id, r.fee_structure_id, r.billing_cycle, r.billing_key, r.issue_date, r.due_after_days,
			       r.trigger, r.dry_run, r.status, r.students_considered, r.invoices_created, r.invoices_skipped, r.exceptions_count,
			       r.requested_by, r.approved_by, r.approval_mode, r.started_at, r.finished_at
			from invoice_runs r""";

	private static RunRow runRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		String mode = rs.getString("approval_mode");
		return new RunRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "schedule_id"),
				Rows.uuid(rs, "fee_structure_id"), BillingCycle.valueOf(rs.getString("billing_cycle")), rs.getString("billing_key"),
				Rows.date(rs, "issue_date"), rs.getInt("due_after_days"), RunTrigger.valueOf(rs.getString("trigger")),
				rs.getBoolean("dry_run"), RunStatus.valueOf(rs.getString("status")), rs.getInt("students_considered"),
				rs.getInt("invoices_created"), rs.getInt("invoices_skipped"), rs.getInt("exceptions_count"),
				Rows.uuid(rs, "requested_by"), Rows.uuid(rs, "approved_by"), (mode != null) ? ApprovalMode.valueOf(mode) : null,
				Rows.instant(rs, "started_at"), Rows.instant(rs, "finished_at"));
	}

	private static RunView toView(RunRow r) {
		boolean awaiting = r.trigger() == RunTrigger.MANUAL && !r.dryRun() && r.status() == RunStatus.QUEUED && r.approvedBy() == null;
		return new RunView(r.id(), r.scheduleId(), r.structureId(), r.cycle(), r.billingKey(), r.issueDate(), r.trigger(), r.dryRun(),
				r.status(), r.considered(), r.created(), r.skipped(), r.exceptions(), r.requestedBy(), r.approvedBy(),
				r.approvalMode(), awaiting, r.startedAt(), r.finishedAt());
	}

}
