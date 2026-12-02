package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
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
import com.nemaz.school.fees.application.FeeModels.AssignmentRequest;
import com.nemaz.school.fees.application.FeeModels.AssignmentStatus;
import com.nemaz.school.fees.application.FeeModels.AssignmentView;
import com.nemaz.school.fees.application.FeeModels.BulkAssignmentRequest;
import com.nemaz.school.fees.application.FeeModels.BulkAssignmentResult;
import com.nemaz.school.fees.application.FeeModels.DiscountReason;
import com.nemaz.school.fees.application.FeeModels.DiscountRequest;
import com.nemaz.school.fees.application.FeeModels.DiscountType;
import com.nemaz.school.fees.application.FeeModels.DiscountView;
import com.nemaz.school.fees.application.FeeModels.OptionalItemsRequest;
import com.nemaz.school.fees.application.FeeModels.StructureStatus;
import com.nemaz.school.fees.application.FeeSetupService.StructureRow;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who is charged what: the assignment of a fee structure to a student (one ACTIVE assignment per student and academic year, by
 * hand or in bulk for a grade or class), the optional items a student takes, and discounts (a percent or a fixed amount with a
 * <b>reason code only</b> and the approver). Staff with {@code school.fees.read} see assignments and discounts; creating and ending
 * them needs {@code school.fees.manage}. Teachers, students and guardians never reach these endpoints.
 */
@Service
@Transactional
public class FeeAssignmentService {

	private final FeeAccess access;

	private final FeeSetupService setup;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	FeeAssignmentService(FeeAccess access, FeeSetupService setup, JdbcClient jdbc, AuditLog audit) {
		this.access = access;
		this.setup = setup;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	// --- assignments --------------------------------------------------------------------------------

	public AssignmentView assign(CurrentUser user, UUID schoolId, AssignmentRequest r) {
		this.access.requireManage(user, schoolId);
		this.access.requireActiveStudent(schoolId, r.studentId());
		StructureRow structure = activeStructure(schoolId, r.feeStructureId());
		requirePlan(schoolId, r.paymentPlanId());
		LocalDate effectiveOn = (r.effectiveOn() != null) ? r.effectiveOn() : this.access.today(schoolId);
		UUID id = Ids.newId();
		try {
			insertAssignment(id, schoolId, r.studentId(), structure, r.paymentPlanId(), effectiveOn, user.userId());
		}
		catch (DataIntegrityViolationException ex) {
			if (Constraints.violated(ex, "ux_fee_assignment_active")) {
				throw ApiException.conflict("fee.assignment_exists");
			}
			throw ex;
		}
		replaceOptionalItems(schoolId, id, r.feeStructureId(), r.optionalItemIds());
		this.audit.record(AuditEntry.of("fees.assignment.create", AuditOutcome.SUCCESS)
			.target("fee_assignment", id)
			.school(schoolId)
			.metadata("studentId", r.studentId().toString())
			.metadata("feeStructureId", r.feeStructureId().toString()));
		return assignment(schoolId, id);
	}

	/** Assigns the structure to every ACTIVE student of a grade or class that has no ACTIVE assignment for the year yet. */
	public BulkAssignmentResult assignBulk(CurrentUser user, UUID schoolId, BulkAssignmentRequest r) {
		this.access.requireManage(user, schoolId);
		if ((r.gradeLevelId() == null) == (r.classId() == null)) {
			throw ApiException.badRequest("fee.bulk_target_invalid");
		}
		StructureRow structure = activeStructure(schoolId, r.feeStructureId());
		requirePlan(schoolId, r.paymentPlanId());
		LocalDate effectiveOn = (r.effectiveOn() != null) ? r.effectiveOn() : this.access.today(schoolId);
		List<UUID> students;
		if (r.classId() != null) {
			students = this.jdbc.sql("""
					select distinct cs.student_id from class_students cs
					join classes c on c.id = cs.class_id and c.school_id = cs.school_id
					join school_students ss on ss.student_id = cs.student_id and ss.school_id = cs.school_id and ss.status = 'ACTIVE'
					where cs.school_id = :s and cs.class_id = :class and cs.status = 'ACTIVE' and c.status = 'ACTIVE'""")
				.param("s", schoolId)
				.param("class", r.classId())
				.query(UUID.class)
				.list();
			boolean classKnown = this.jdbc.sql("select exists (select 1 from classes where id = :id and school_id = :s)")
				.param("id", r.classId())
				.param("s", schoolId)
				.query(Boolean.class)
				.single();
			if (!classKnown) {
				throw ApiException.notFound("class.not_found");
			}
		}
		else {
			boolean gradeKnown = this.jdbc.sql("select exists (select 1 from grade_levels where id = :id and school_id = :s)")
				.param("id", r.gradeLevelId())
				.param("s", schoolId)
				.query(Boolean.class)
				.single();
			if (!gradeKnown) {
				throw ApiException.badRequest("fee.grade_invalid");
			}
			students = this.jdbc.sql("""
					select distinct cs.student_id from class_students cs
					join classes c on c.id = cs.class_id and c.school_id = cs.school_id
					join school_students ss on ss.student_id = cs.student_id and ss.school_id = cs.school_id and ss.status = 'ACTIVE'
					where cs.school_id = :s and cs.status = 'ACTIVE' and c.status = 'ACTIVE' and c.academic_year_id = :year
					  and c.grade_level_id = :grade and (cast(:campus as uuid) is null or c.campus_id = :campus)""")
				.param("s", schoolId)
				.param("year", structure.yearId())
				.param("grade", r.gradeLevelId())
				.param("campus", structure.campusId())
				.query(UUID.class)
				.list();
		}
		int assigned = 0;
		int already = 0;
		for (UUID student : students) {
			boolean has = this.jdbc.sql("""
					select exists (select 1 from student_fee_assignments where student_id = :st and academic_year_id = :year and status = 'ACTIVE')""")
				.param("st", student)
				.param("year", structure.yearId())
				.query(Boolean.class)
				.single();
			if (has) {
				already++;
				continue;
			}
			insertAssignment(Ids.newId(), schoolId, student, structure, r.paymentPlanId(), effectiveOn, user.userId());
			assigned++;
		}
		this.audit.record(AuditEntry.of("fees.assignment.bulk", AuditOutcome.SUCCESS)
			.target("fee_structure", r.feeStructureId())
			.school(schoolId)
			.metadata("considered", students.size())
			.metadata("assigned", assigned)
			.metadata("alreadyAssigned", already));
		return new BulkAssignmentResult(students.size(), assigned, already);
	}

	/** Replaces the optional items (transport, meals) a student takes; invoices already issued are not touched. */
	public AssignmentView setOptionalItems(CurrentUser user, UUID schoolId, UUID assignmentId, OptionalItemsRequest r) {
		this.access.requireManage(user, schoolId);
		AssignmentView current = assignment(schoolId, assignmentId);
		if (current.status() != AssignmentStatus.ACTIVE) {
			throw ApiException.conflict("fee.assignment_ended");
		}
		replaceOptionalItems(schoolId, assignmentId, current.feeStructureId(), r.optionalItemIds());
		this.audit.record(AuditEntry.of("fees.assignment.items", AuditOutcome.SUCCESS)
			.target("fee_assignment", assignmentId)
			.school(schoolId)
			.metadata("items", (r.optionalItemIds() != null) ? r.optionalItemIds().size() : 0));
		return assignment(schoolId, assignmentId);
	}

	public AssignmentView end(CurrentUser user, UUID schoolId, UUID assignmentId) {
		this.access.requireManage(user, schoolId);
		AssignmentView current = assignment(schoolId, assignmentId);
		if (current.status() == AssignmentStatus.ENDED) {
			return current;
		}
		this.jdbc.sql("""
				update student_fee_assignments set status = 'ENDED', ended_on = :today, updated_at = now(), version = version + 1
				where id = :id and school_id = :s""")
			.param("today", this.access.today(schoolId))
			.param("id", assignmentId)
			.param("s", schoolId)
			.update();
		this.audit.record(AuditEntry.of("fees.assignment.end", AuditOutcome.SUCCESS)
			.target("fee_assignment", assignmentId)
			.school(schoolId)
			.metadata("studentId", current.studentId().toString()));
		return assignment(schoolId, assignmentId);
	}

	@Transactional(readOnly = true)
	public AssignmentView get(CurrentUser user, UUID schoolId, UUID assignmentId) {
		this.access.requireRead(user, schoolId);
		return assignment(schoolId, assignmentId);
	}

	@Transactional(readOnly = true)
	public CursorPage<AssignmentView> list(CurrentUser user, UUID schoolId, UUID studentId, UUID feeStructureId, AssignmentStatus status,
			String cursor, Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder where = new StringBuilder("a.school_id = :s");
		if (studentId != null) {
			where.append(" and a.student_id = :student");
		}
		if (feeStructureId != null) {
			where.append(" and a.fee_structure_id = :structure");
		}
		if (status != null) {
			where.append(" and a.status = :status");
		}
		UUID after = FeePaging.after(cursor);
		if (after != null) {
			where.append(" and a.id < :after");
		}
		JdbcClient.StatementSpec spec = this.jdbc.sql(ASSIGNMENT_SELECT + " where " + where + " order by a.id desc limit :limit")
			.param("s", schoolId)
			.param("limit", size + 1);
		if (studentId != null) {
			spec = spec.param("student", studentId);
		}
		if (feeStructureId != null) {
			spec = spec.param("structure", feeStructureId);
		}
		if (status != null) {
			spec = spec.param("status", status.name());
		}
		if (after != null) {
			spec = spec.param("after", after);
		}
		List<AssignmentView> rows = spec.query(this::assignmentRow).list();
		return FeePaging.page(rows, size, AssignmentView::id);
	}

	private static final String ASSIGNMENT_SELECT = """
			select a.id, a.student_id, u.display_name, a.academic_year_id, a.fee_structure_id, a.payment_plan_id, a.status,
			       a.effective_on, a.ended_on
			from student_fee_assignments a join users u on u.id = a.student_id""";

	private AssignmentView assignment(UUID schoolId, UUID assignmentId) {
		return this.jdbc.sql(ASSIGNMENT_SELECT + " where a.id = :id and a.school_id = :s")
			.param("id", assignmentId)
			.param("s", schoolId)
			.query(this::assignmentRow)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.assignment_not_found"));
	}

	private AssignmentView assignmentRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		UUID id = Rows.uuid(rs, "id");
		List<UUID> items = this.jdbc.sql("select structure_item_id from student_fee_assignment_items where assignment_id = :id order by structure_item_id")
			.param("id", id)
			.query(UUID.class)
			.list();
		return new AssignmentView(id, Rows.uuid(rs, "student_id"), rs.getString("display_name"), Rows.uuid(rs, "academic_year_id"),
				Rows.uuid(rs, "fee_structure_id"), Rows.uuid(rs, "payment_plan_id"), AssignmentStatus.valueOf(rs.getString("status")),
				Rows.date(rs, "effective_on"), Rows.date(rs, "ended_on"), items);
	}

	private void insertAssignment(UUID id, UUID schoolId, UUID studentId, StructureRow structure, UUID planId, LocalDate effectiveOn,
			UUID by) {
		this.jdbc.sql("""
				insert into student_fee_assignments (id, school_id, student_id, academic_year_id, fee_structure_id, payment_plan_id,
				                                     effective_on, assigned_by)
				values (:id, :s, :st, :year, :structure, :plan, :on, :by)""")
			.param("id", id)
			.param("s", schoolId)
			.param("st", studentId)
			.param("year", structure.yearId())
			.param("structure", structure.id())
			.param("plan", planId)
			.param("on", effectiveOn)
			.param("by", by)
			.update();
	}

	private StructureRow activeStructure(UUID schoolId, UUID structureId) {
		StructureRow structure = this.setup.lockStructure(schoolId, structureId);
		if (structure.status() != StructureStatus.ACTIVE) {
			throw ApiException.conflict("fee.structure_not_active");
		}
		return structure;
	}

	private void requirePlan(UUID schoolId, UUID planId) {
		if (planId == null) {
			return;
		}
		if (!this.setup.plan(schoolId, planId).active()) {
			throw ApiException.conflict("fee.plan_inactive");
		}
	}

	private void replaceOptionalItems(UUID schoolId, UUID assignmentId, UUID structureId, List<UUID> itemIds) {
		this.jdbc.sql("delete from student_fee_assignment_items where assignment_id = :id and school_id = :s")
			.param("id", assignmentId)
			.param("s", schoolId)
			.update();
		if (itemIds == null) {
			return;
		}
		Set<UUID> seen = new HashSet<>();
		for (UUID itemId : itemIds) {
			if (!seen.add(itemId)) {
				continue;
			}
			boolean optional = this.jdbc.sql("""
					select exists (select 1 from fee_structure_items where id = :id and structure_id = :structure and school_id = :s
					               and is_optional)""")
				.param("id", itemId)
				.param("structure", structureId)
				.param("s", schoolId)
				.query(Boolean.class)
				.single();
			if (!optional) {
				throw ApiException.badRequest("fee.optional_item_invalid");
			}
			this.jdbc.sql("insert into student_fee_assignment_items (assignment_id, school_id, structure_item_id) values (:a, :s, :i)")
				.param("a", assignmentId)
				.param("s", schoolId)
				.param("i", itemId)
				.update();
		}
	}

	// --- discounts ----------------------------------------------------------------------------------

	public DiscountView createDiscount(CurrentUser user, UUID schoolId, DiscountRequest r) {
		this.access.requireManage(user, schoolId);
		this.access.requireActiveStudent(schoolId, r.studentId());
		if (r.type() == DiscountType.PERCENT) {
			if (r.valueBps() == null || r.valueBps() < 1 || r.valueBps() > 10_000 || r.amountMinor() != null) {
				throw ApiException.badRequest("fee.discount_invalid");
			}
		}
		else if (r.amountMinor() == null || r.amountMinor() <= 0 || r.amountMinor() > FeeSetupService.MAX_MINOR || r.valueBps() != null) {
			throw ApiException.badRequest("fee.discount_invalid");
		}
		if (r.validTo() != null && r.validTo().isBefore(r.validFrom())) {
			throw ApiException.badRequest("fee.discount_invalid");
		}
		if (r.feeItemId() != null) {
			boolean known = this.jdbc.sql("select exists (select 1 from fee_items where id = :id and school_id = :s)")
				.param("id", r.feeItemId())
				.param("s", schoolId)
				.query(Boolean.class)
				.single();
			if (!known) {
				throw ApiException.notFound("fee.item_not_found");
			}
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into fee_discounts (id, school_id, student_id, fee_item_id, discount_type, value_bps, amount_minor, reason_code,
				                           valid_from, valid_to, approved_by)
				values (:id, :s, :st, :item, :type, :bps, :amount, :reason, :from, :to, :by)""")
			.param("id", id)
			.param("s", schoolId)
			.param("st", r.studentId())
			.param("item", r.feeItemId())
			.param("type", r.type().name())
			.param("bps", r.valueBps())
			.param("amount", r.amountMinor())
			.param("reason", r.reasonCode().name())
			.param("from", r.validFrom())
			.param("to", r.validTo())
			.param("by", user.userId())
			.update();
		// the reason is a code, but it still says something about a child: the audit row names the discount, not the reason
		this.audit.record(AuditEntry.of("fees.discount.create", AuditOutcome.SUCCESS)
			.target("fee_discount", id)
			.school(schoolId)
			.metadata("studentId", r.studentId().toString())
			.metadata("type", r.type().name()));
		return discount(schoolId, id);
	}

	public DiscountView endDiscount(CurrentUser user, UUID schoolId, UUID discountId) {
		this.access.requireManage(user, schoolId);
		DiscountView current = discount(schoolId, discountId);
		if ("ENDED".equals(current.status())) {
			return current;
		}
		this.jdbc.sql("update fee_discounts set status = 'ENDED', updated_at = now(), version = version + 1 where id = :id and school_id = :s")
			.param("id", discountId)
			.param("s", schoolId)
			.update();
		this.audit.record(AuditEntry.of("fees.discount.end", AuditOutcome.SUCCESS)
			.target("fee_discount", discountId)
			.school(schoolId)
			.metadata("studentId", current.studentId().toString()));
		return discount(schoolId, discountId);
	}

	@Transactional(readOnly = true)
	public CursorPage<DiscountView> listDiscounts(CurrentUser user, UUID schoolId, UUID studentId, String status, String cursor,
			Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder where = new StringBuilder("d.school_id = :s");
		if (studentId != null) {
			where.append(" and d.student_id = :student");
		}
		if (status != null) {
			where.append(" and d.status = :status");
		}
		UUID after = FeePaging.after(cursor);
		if (after != null) {
			where.append(" and d.id < :after");
		}
		JdbcClient.StatementSpec spec = this.jdbc.sql(DISCOUNT_SELECT + " where " + where + " order by d.id desc limit :limit")
			.param("s", schoolId)
			.param("limit", size + 1);
		if (studentId != null) {
			spec = spec.param("student", studentId);
		}
		if (status != null) {
			spec = spec.param("status", status);
		}
		if (after != null) {
			spec = spec.param("after", after);
		}
		return FeePaging.page(spec.query(FeeAssignmentService::discountRow).list(), size, DiscountView::id);
	}

	private static final String DISCOUNT_SELECT = """
			select d.id, d.student_id, u.display_name, d.fee_item_id, d.discount_type, d.value_bps, d.amount_minor, d.reason_code,
			       d.valid_from, d.valid_to, d.approved_by, d.status
			from fee_discounts d join users u on u.id = d.student_id""";

	private DiscountView discount(UUID schoolId, UUID discountId) {
		return this.jdbc.sql(DISCOUNT_SELECT + " where d.id = :id and d.school_id = :s")
			.param("id", discountId)
			.param("s", schoolId)
			.query(FeeAssignmentService::discountRow)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.discount_not_found"));
	}

	private static DiscountView discountRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		Integer bps = Rows.integer(rs, "value_bps");
		long amount = rs.getLong("amount_minor");
		Long amountMinor = rs.wasNull() ? null : amount;
		return new DiscountView(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), rs.getString("display_name"),
				Rows.uuid(rs, "fee_item_id"), DiscountType.valueOf(rs.getString("discount_type")), bps, amountMinor,
				DiscountReason.valueOf(rs.getString("reason_code")), Rows.date(rs, "valid_from"), Rows.date(rs, "valid_to"),
				Rows.uuid(rs, "approved_by"), rs.getString("status"));
	}

}
