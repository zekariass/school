package com.nemaz.school.fees.application;

import java.util.ArrayList;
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
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeeModels.BillingCycle;
import com.nemaz.school.fees.application.FeeModels.FeeCategory;
import com.nemaz.school.fees.application.FeeModels.FeeItemRequest;
import com.nemaz.school.fees.application.FeeModels.FeeItemUpdate;
import com.nemaz.school.fees.application.FeeModels.FeeItemView;
import com.nemaz.school.fees.application.FeeModels.FeeStructureRequest;
import com.nemaz.school.fees.application.FeeModels.FeeStructureUpdate;
import com.nemaz.school.fees.application.FeeModels.FeeStructureView;
import com.nemaz.school.fees.application.FeeModels.InstallmentShare;
import com.nemaz.school.fees.application.FeeModels.PaymentPlanRequest;
import com.nemaz.school.fees.application.FeeModels.PaymentPlanUpdate;
import com.nemaz.school.fees.application.FeeModels.PaymentPlanView;
import com.nemaz.school.fees.application.FeeModels.StructureItemRequest;
import com.nemaz.school.fees.application.FeeModels.StructureItemView;
import com.nemaz.school.fees.application.FeeModels.StructureStatus;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The fee set-up of a school: fee items, fee structures (items with a billing cycle each, optional items) and payment plans. Every
 * call checks {@code school.fees.read} or {@code school.fees.manage} at the school and that the school has the feature. Money is
 * integer minor units in the currency of the school's country. A fee item's amount is copied into an invoice line when an invoice
 * is issued, so changing it later never touches an invoice.
 */
@Service
@Transactional
public class FeeSetupService {

	static final long MAX_MINOR = 1_000_000_000_000L;

	private static final TypeReference<List<InstallmentShare>> SHARES = new TypeReference<>() {
	};

	private final FeeAccess access;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final JsonMapper json;

	FeeSetupService(FeeAccess access, JdbcClient jdbc, AuditLog audit, JsonMapper json) {
		this.access = access;
		this.jdbc = jdbc;
		this.audit = audit;
		this.json = json;
	}

	// --- fee items ----------------------------------------------------------------------------------

	public FeeItemView createItem(CurrentUser user, UUID schoolId, FeeItemRequest r) {
		this.access.requireManage(user, schoolId);
		String name = name(r.name());
		long amount = amount(r.amountMinor());
		requireYear(schoolId, r.academicYearId());
		requirePeriod(schoolId, r.academicPeriodId(), r.academicYearId());
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into fee_items (id, school_id, name, category, amount_minor, currency_code, academic_year_id, academic_period_id)
				values (:id, :s, :name, :category, :amount, :currency, :year, :period)""")
			.param("id", id)
			.param("s", schoolId)
			.param("name", name)
			.param("category", r.category().name())
			.param("amount", amount)
			.param("currency", this.access.currency(schoolId))
			.param("year", r.academicYearId())
			.param("period", r.academicPeriodId())
			.update();
		this.audit.record(AuditEntry.of("fees.item.create", AuditOutcome.SUCCESS)
			.target("fee_item", id)
			.school(schoolId)
			.metadata("category", r.category().name())
			.metadata("amountMinor", amount));
		return item(schoolId, id);
	}

	public FeeItemView updateItem(CurrentUser user, UUID schoolId, UUID itemId, FeeItemUpdate r) {
		this.access.requireManage(user, schoolId);
		FeeItemView before = item(schoolId, itemId);
		String name = (r.name() != null) ? name(r.name()) : before.name();
		long amount = (r.amountMinor() != null) ? amount(r.amountMinor()) : before.amountMinor();
		boolean active = (r.active() != null) ? r.active() : before.active();
		this.jdbc.sql("""
				update fee_items set name = :name, amount_minor = :amount, is_active = :active, updated_at = now(),
				       version = version + 1
				where id = :id and school_id = :s""")
			.param("name", name)
			.param("amount", amount)
			.param("active", active)
			.param("id", itemId)
			.param("s", schoolId)
			.update();
		this.audit.record(AuditEntry.of("fees.item.update", AuditOutcome.SUCCESS)
			.target("fee_item", itemId)
			.school(schoolId)
			.metadata("amountMinor", amount)
			.metadata("active", active));
		return item(schoolId, itemId);
	}

	@Transactional(readOnly = true)
	public CursorPage<FeeItemView> listItems(CurrentUser user, UUID schoolId, Boolean active, String cursor, Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder where = new StringBuilder("school_id = :s");
		if (active != null) {
			where.append(" and is_active = :active");
		}
		UUID after = FeePaging.after(cursor);
		if (after != null) {
			where.append(" and id < :after");
		}
		JdbcClient.StatementSpec spec = this.jdbc.sql(ITEM_SELECT + " where " + where + " order by id desc limit :limit")
			.param("s", schoolId)
			.param("limit", size + 1);
		if (active != null) {
			spec = spec.param("active", active);
		}
		if (after != null) {
			spec = spec.param("after", after);
		}
		return FeePaging.page(spec.query(FeeSetupService::itemRow).list(), size, FeeItemView::id);
	}

	@Transactional(readOnly = true)
	public FeeItemView getItem(CurrentUser user, UUID schoolId, UUID itemId) {
		this.access.requireRead(user, schoolId);
		return item(schoolId, itemId);
	}

	private static final String ITEM_SELECT = """
			select id, name, category, amount_minor, currency_code, academic_year_id, academic_period_id, is_active from fee_items""";

	private FeeItemView item(UUID schoolId, UUID itemId) {
		return this.jdbc.sql(ITEM_SELECT + " where id = :id and school_id = :s")
			.param("id", itemId)
			.param("s", schoolId)
			.query(FeeSetupService::itemRow)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.item_not_found"));
	}

	private static FeeItemView itemRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new FeeItemView(Rows.uuid(rs, "id"), rs.getString("name"), FeeCategory.valueOf(rs.getString("category")),
				rs.getLong("amount_minor"), rs.getString("currency_code").trim(), Rows.uuid(rs, "academic_year_id"),
				Rows.uuid(rs, "academic_period_id"), rs.getBoolean("is_active"));
	}

	// --- fee structures -----------------------------------------------------------------------------

	public FeeStructureView createStructure(CurrentUser user, UUID schoolId, FeeStructureRequest r) {
		this.access.requireManage(user, schoolId);
		String name = name(r.name());
		requireYear(schoolId, r.academicYearId());
		if (r.academicYearId() == null) {
			throw ApiException.badRequest("fee.year_invalid");
		}
		if (r.gradeLevelId() != null && !exists("grade_levels", schoolId, r.gradeLevelId())) {
			throw ApiException.badRequest("fee.grade_invalid");
		}
		if (r.campusId() != null && !exists("campuses", schoolId, r.campusId())) {
			throw ApiException.badRequest("fee.campus_invalid");
		}
		String currency = this.access.currency(schoolId);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into fee_structures (id, school_id, name, academic_year_id, grade_level_id, campus_id, currency_code)
				values (:id, :s, :name, :year, :grade, :campus, :currency)""")
			.param("id", id)
			.param("s", schoolId)
			.param("name", name)
			.param("year", r.academicYearId())
			.param("grade", r.gradeLevelId())
			.param("campus", r.campusId())
			.param("currency", currency)
			.update();
		insertItems(schoolId, id, currency, r.items());
		this.audit.record(AuditEntry.of("fees.structure.create", AuditOutcome.SUCCESS)
			.target("fee_structure", id)
			.school(schoolId)
			.metadata("items", (r.items() != null) ? r.items().size() : 0));
		return structure(schoolId, id);
	}

	public FeeStructureView updateStructure(CurrentUser user, UUID schoolId, UUID structureId, FeeStructureUpdate r) {
		this.access.requireManage(user, schoolId);
		StructureRow row = lockStructure(schoolId, structureId);
		if (row.status() == StructureStatus.ARCHIVED) {
			throw ApiException.conflict("fee.structure_archived");
		}
		if (r.name() != null) {
			this.jdbc.sql("update fee_structures set name = :name, updated_at = now(), version = version + 1 where id = :id")
				.param("name", name(r.name()))
				.param("id", structureId)
				.update();
		}
		if (r.items() != null) {
			if (row.status() != StructureStatus.DRAFT) {
				throw ApiException.conflict("fee.structure_not_draft");
			}
			this.jdbc.sql("delete from fee_structure_items where structure_id = :id and school_id = :s")
				.param("id", structureId)
				.param("s", schoolId)
				.update();
			insertItems(schoolId, structureId, row.currency(), r.items());
		}
		this.audit.record(AuditEntry.of("fees.structure.update", AuditOutcome.SUCCESS)
			.target("fee_structure", structureId)
			.school(schoolId)
			.metadata("items", (r.items() != null) ? r.items().size() : null));
		return structure(schoolId, structureId);
	}

	/** DRAFT to ACTIVE: assignments and schedules need an ACTIVE structure, which must have at least one item. */
	public FeeStructureView activateStructure(CurrentUser user, UUID schoolId, UUID structureId) {
		this.access.requireManage(user, schoolId);
		StructureRow row = lockStructure(schoolId, structureId);
		if (row.status() != StructureStatus.DRAFT) {
			throw ApiException.conflict("fee.structure_not_draft");
		}
		boolean hasItems = this.jdbc.sql("select exists (select 1 from fee_structure_items where structure_id = :id)")
			.param("id", structureId)
			.query(Boolean.class)
			.single();
		if (!hasItems) {
			throw ApiException.conflict("fee.structure_empty");
		}
		setStatus(structureId, StructureStatus.ACTIVE);
		this.audit.record(AuditEntry.of("fees.structure.activate", AuditOutcome.SUCCESS).target("fee_structure", structureId).school(schoolId));
		return structure(schoolId, structureId);
	}

	/** Retires a structure; refused while a live schedule uses it (end the schedule first). Assignments and invoices stay. */
	public FeeStructureView archiveStructure(CurrentUser user, UUID schoolId, UUID structureId) {
		this.access.requireManage(user, schoolId);
		StructureRow row = lockStructure(schoolId, structureId);
		if (row.status() == StructureStatus.ARCHIVED) {
			return structure(schoolId, structureId);
		}
		boolean liveSchedule = this.jdbc.sql("""
				select exists (select 1 from fee_billing_schedules where fee_structure_id = :id and status in ('ACTIVE', 'PAUSED'))""")
			.param("id", structureId)
			.query(Boolean.class)
			.single();
		if (liveSchedule) {
			throw ApiException.conflict("fee.structure_in_use");
		}
		setStatus(structureId, StructureStatus.ARCHIVED);
		this.jdbc.sql("update fee_billing_schedules set status = 'ENDED', next_run_on = null, updated_at = now(), version = version + 1 "
				+ "where fee_structure_id = :id and status = 'DRAFT'")
			.param("id", structureId)
			.update();
		this.audit.record(AuditEntry.of("fees.structure.archive", AuditOutcome.SUCCESS).target("fee_structure", structureId).school(schoolId));
		return structure(schoolId, structureId);
	}

	@Transactional(readOnly = true)
	public FeeStructureView getStructure(CurrentUser user, UUID schoolId, UUID structureId) {
		this.access.requireRead(user, schoolId);
		return structure(schoolId, structureId);
	}

	@Transactional(readOnly = true)
	public CursorPage<FeeStructureView> listStructures(CurrentUser user, UUID schoolId, UUID academicYearId, StructureStatus status,
			String cursor, Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder where = new StringBuilder("school_id = :s");
		if (academicYearId != null) {
			where.append(" and academic_year_id = :year");
		}
		if (status != null) {
			where.append(" and status = :status");
		}
		UUID after = FeePaging.after(cursor);
		if (after != null) {
			where.append(" and id < :after");
		}
		JdbcClient.StatementSpec spec = this.jdbc.sql("select id from fee_structures where " + where + " order by id desc limit :limit")
			.param("s", schoolId)
			.param("limit", size + 1);
		if (academicYearId != null) {
			spec = spec.param("year", academicYearId);
		}
		if (status != null) {
			spec = spec.param("status", status.name());
		}
		if (after != null) {
			spec = spec.param("after", after);
		}
		List<UUID> ids = spec.query(UUID.class).list();
		List<FeeStructureView> views = ids.stream().map((id) -> structure(schoolId, id)).toList();
		return FeePaging.page(views, size, FeeStructureView::id);
	}

	record StructureRow(UUID id, StructureStatus status, String currency, UUID yearId, UUID gradeLevelId, UUID campusId) {
	}

	/** The structure row, locked FOR UPDATE: for the staff operations that change it (a run never takes this lock, see {@link #structureRow}). */
	StructureRow lockStructure(UUID schoolId, UUID structureId) {
		return structureRow(schoolId, structureId, true);
	}

	/**
	 * The structure row without a lock. Invoice runs read it this way: a run's chunks hold a KEY SHARE lock on the structure (the
	 * foreign key of every invoice they write), so a FOR UPDATE here could wait for a chunk that waits for the run row: a deadlock.
	 */
	StructureRow structureRow(UUID schoolId, UUID structureId) {
		return structureRow(schoolId, structureId, false);
	}

	private StructureRow structureRow(UUID schoolId, UUID structureId, boolean lock) {
		return this.jdbc.sql("""
				select id, status, currency_code, academic_year_id, grade_level_id, campus_id from fee_structures
				where id = :id and school_id = :s""" + (lock ? " for update" : ""))
			.param("id", structureId)
			.param("s", schoolId)
			.query((rs, i) -> new StructureRow(Rows.uuid(rs, "id"), StructureStatus.valueOf(rs.getString("status")),
					rs.getString("currency_code").trim(), Rows.uuid(rs, "academic_year_id"), Rows.uuid(rs, "grade_level_id"),
					Rows.uuid(rs, "campus_id")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.structure_not_found"));
	}

	private void setStatus(UUID structureId, StructureStatus status) {
		this.jdbc.sql("update fee_structures set status = :status, updated_at = now(), version = version + 1 where id = :id")
			.param("status", status.name())
			.param("id", structureId)
			.update();
	}

	private void insertItems(UUID schoolId, UUID structureId, String currency, List<StructureItemRequest> items) {
		if (items == null) {
			return;
		}
		Set<UUID> seen = new HashSet<>();
		for (StructureItemRequest item : items) {
			if (!seen.add(item.feeItemId())) {
				throw ApiException.badRequest("fee.items_duplicate");
			}
			Map<String, Object> row = this.jdbc.sql("select is_active, currency_code from fee_items where id = :id and school_id = :s")
				.param("id", item.feeItemId())
				.param("s", schoolId)
				.query((rs, i) -> Map.<String, Object>of("active", rs.getBoolean("is_active"), "currency", rs.getString("currency_code").trim()))
				.optional()
				.orElseThrow(() -> ApiException.notFound("fee.item_not_found"));
			if (!(Boolean) row.get("active") || !currency.equals(row.get("currency"))) {
				throw ApiException.conflict("fee.item_inactive");
			}
			this.jdbc.sql("""
					insert into fee_structure_items (id, structure_id, school_id, fee_item_id, billing_cycle, is_optional)
					values (:id, :st, :s, :item, :cycle, :optional)""")
				.param("id", Ids.newId())
				.param("st", structureId)
				.param("s", schoolId)
				.param("item", item.feeItemId())
				.param("cycle", item.billingCycle().name())
				.param("optional", Boolean.TRUE.equals(item.optional()))
				.update();
		}
	}

	FeeStructureView structure(UUID schoolId, UUID structureId) {
		FeeStructureView head = this.jdbc.sql("""
				select id, name, academic_year_id, grade_level_id, campus_id, currency_code, status from fee_structures
				where id = :id and school_id = :s""")
			.param("id", structureId)
			.param("s", schoolId)
			.query((rs, i) -> new FeeStructureView(Rows.uuid(rs, "id"), rs.getString("name"), Rows.uuid(rs, "academic_year_id"),
					Rows.uuid(rs, "grade_level_id"), Rows.uuid(rs, "campus_id"), rs.getString("currency_code").trim(),
					StructureStatus.valueOf(rs.getString("status")), List.of()))
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.structure_not_found"));
		List<StructureItemView> items = this.jdbc.sql("""
				select si.id, si.fee_item_id, fi.name, fi.category, fi.amount_minor, si.billing_cycle, si.is_optional
				from fee_structure_items si join fee_items fi on fi.id = si.fee_item_id and fi.school_id = si.school_id
				where si.structure_id = :id and si.school_id = :s order by si.id""")
			.param("id", structureId)
			.param("s", schoolId)
			.query((rs, i) -> new StructureItemView(Rows.uuid(rs, "id"), Rows.uuid(rs, "fee_item_id"), rs.getString("name"),
					FeeCategory.valueOf(rs.getString("category")), rs.getLong("amount_minor"),
					BillingCycle.valueOf(rs.getString("billing_cycle")), rs.getBoolean("is_optional")))
			.list();
		return new FeeStructureView(head.id(), head.name(), head.academicYearId(), head.gradeLevelId(), head.campusId(),
				head.currencyCode(), head.status(), items);
	}

	// --- payment plans ------------------------------------------------------------------------------

	public PaymentPlanView createPlan(CurrentUser user, UUID schoolId, PaymentPlanRequest r) {
		this.access.requireManage(user, schoolId);
		String name = name(r.name());
		if (!Installments.valid(r.installments())) {
			throw ApiException.badRequest("fee.plan_invalid");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("insert into payment_plans (id, school_id, name, installments) values (:id, :s, :name, cast(:shares as jsonb))")
			.param("id", id)
			.param("s", schoolId)
			.param("name", name)
			.param("shares", this.json.writeValueAsString(r.installments()))
			.update();
		this.audit.record(AuditEntry.of("fees.plan.create", AuditOutcome.SUCCESS)
			.target("payment_plan", id)
			.school(schoolId)
			.metadata("installments", r.installments().size()));
		return plan(schoolId, id);
	}

	public PaymentPlanView updatePlan(CurrentUser user, UUID schoolId, UUID planId, PaymentPlanUpdate r) {
		this.access.requireManage(user, schoolId);
		PaymentPlanView before = plan(schoolId, planId);
		String name = (r.name() != null) ? name(r.name()) : before.name();
		boolean active = (r.active() != null) ? r.active() : before.active();
		this.jdbc.sql("update payment_plans set name = :name, is_active = :active, updated_at = now(), version = version + 1 "
				+ "where id = :id and school_id = :s")
			.param("name", name)
			.param("active", active)
			.param("id", planId)
			.param("s", schoolId)
			.update();
		this.audit.record(AuditEntry.of("fees.plan.update", AuditOutcome.SUCCESS)
			.target("payment_plan", planId)
			.school(schoolId)
			.metadata("active", active));
		return plan(schoolId, planId);
	}

	@Transactional(readOnly = true)
	public CursorPage<PaymentPlanView> listPlans(CurrentUser user, UUID schoolId, Boolean active, String cursor, Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder where = new StringBuilder("school_id = :s");
		if (active != null) {
			where.append(" and is_active = :active");
		}
		UUID after = FeePaging.after(cursor);
		if (after != null) {
			where.append(" and id < :after");
		}
		JdbcClient.StatementSpec spec = this.jdbc.sql(PLAN_SELECT + " where " + where + " order by id desc limit :limit")
			.param("s", schoolId)
			.param("limit", size + 1);
		if (active != null) {
			spec = spec.param("active", active);
		}
		if (after != null) {
			spec = spec.param("after", after);
		}
		return FeePaging.page(spec.query(this::planRow).list(), size, PaymentPlanView::id);
	}

	private static final String PLAN_SELECT = "select id, name, installments, is_active from payment_plans";

	@Transactional(readOnly = true)
	public PaymentPlanView getPlan(CurrentUser user, UUID schoolId, UUID planId) {
		this.access.requireRead(user, schoolId);
		return plan(schoolId, planId);
	}

	PaymentPlanView plan(UUID schoolId, UUID planId) {
		return this.jdbc.sql(PLAN_SELECT + " where id = :id and school_id = :s")
			.param("id", planId)
			.param("s", schoolId)
			.query(this::planRow)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.plan_not_found"));
	}

	private PaymentPlanView planRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new PaymentPlanView(Rows.uuid(rs, "id"), rs.getString("name"), shares(rs.getString("installments")),
				rs.getBoolean("is_active"));
	}

	List<InstallmentShare> shares(String jsonText) {
		return new ArrayList<>(this.json.readValue(jsonText, SHARES));
	}

	// --- shared checks --------------------------------------------------------------------------------

	private static String name(String value) {
		String trimmed = (value == null) ? "" : value.trim();
		if (trimmed.isEmpty() || trimmed.length() > 120) {
			throw ApiException.badRequest("fee.name_required");
		}
		return com.nemaz.school.common.text.PlainText.clean(trimmed);
	}

	static long amount(Long value) {
		if (value == null || value <= 0 || value > MAX_MINOR) {
			throw ApiException.badRequest("fee.amount_invalid");
		}
		return value;
	}

	private boolean exists(String table, UUID schoolId, UUID id) {
		return this.jdbc.sql("select exists (select 1 from " + table + " where id = :id and school_id = :s)")
			.param("id", id)
			.param("s", schoolId)
			.query(Boolean.class)
			.single();
	}

	private void requireYear(UUID schoolId, UUID yearId) {
		if (yearId != null && !exists("academic_years", schoolId, yearId)) {
			throw ApiException.badRequest("fee.year_invalid");
		}
	}

	private void requirePeriod(UUID schoolId, UUID periodId, UUID yearId) {
		if (periodId == null) {
			return;
		}
		UUID periodYear = this.jdbc.sql("select academic_year_id from academic_periods where id = :id and school_id = :s")
			.param("id", periodId)
			.param("s", schoolId)
			.query((rs, i) -> Rows.uuid(rs, "academic_year_id"))
			.optional()
			.orElseThrow(() -> ApiException.badRequest("fee.period_invalid"));
		if (yearId != null && !yearId.equals(periodYear)) {
			throw ApiException.badRequest("fee.period_invalid");
		}
	}

}
