package com.nemaz.school.fees.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeePaymentModels.CreditBalance;
import com.nemaz.school.fees.application.FeePaymentModels.CreditEntry;
import com.nemaz.school.fees.application.FeePaymentModels.CreditKind;
import com.nemaz.school.fees.application.FeePaymentModels.CreditView;
import com.nemaz.school.fees.application.FeePaymentModels.GuardianReceiptView;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLine;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLineType;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptMethod;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptStatus;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptView;
import com.nemaz.school.fees.application.FeePaymentModels.VoidReason;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.GuardianPermission;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who reads receipts and credits (M31b):
 * <ul>
 * <li><b>Finance staff</b> of the school ({@code school.fees.read}): every receipt (voided ones too) and a student's credit.</li>
 * <li><b>Guardians</b>: the receipts of a child they hold an ACTIVE, not custody-restricted link to, when the link carries
 * {@code can_view_fees}, or when they are the in-app payer of that receipt (added by the implementer: the payer keeps their proof
 * of payment while the link is active and unrestricted, even if {@code can_view_fees} was switched off later). Read live on
 * every request; only schools that have the feature. Everything else is 404 {@code fee.receipt_not_found}, exactly like an unknown
 * id. A guardian never sees who issued or voided a receipt, or why.</li>
 * </ul>
 * A receipt names only its own student: its lines are that student's invoices and the credit kept for them.
 */
@Service
@Transactional(readOnly = true)
public class ReceiptService {

	private static final String STAFF_SELECT = """
			select r.*, u.display_name as student_name from receipts r join users u on u.id = r.student_id""";

	private static final String GUARDIAN_SELECT = """
			select r.*, u.display_name as student_name, s.name as school_name
			from receipts r join users u on u.id = r.student_id join schools s on s.id = r.school_id""";

	private final FeeAccess access;

	private final FeeSettings settings;

	private final GuardianAccess guardians;

	private final JdbcClient jdbc;

	private final JsonMapper json;

	ReceiptService(FeeAccess access, FeeSettings settings, GuardianAccess guardians, JdbcClient jdbc, JsonMapper json) {
		this.access = access;
		this.settings = settings;
		this.guardians = guardians;
		this.jdbc = jdbc;
		this.json = json;
	}

	// --- finance staff --------------------------------------------------------------------------------

	public CursorPage<ReceiptView> list(CurrentUser user, UUID schoolId, UUID studentId, ReceiptStatus status, String cursor,
			Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		UUID after = FeePaging.after(cursor);
		StringBuilder where = new StringBuilder(" where r.school_id = :s");
		MapSqlParameterSource params = new MapSqlParameterSource().addValue("s", schoolId).addValue("limit", size + 1);
		if (studentId != null) {
			where.append(" and r.student_id = :st");
			params.addValue("st", studentId);
		}
		if (status != null) {
			where.append(" and r.status = :status");
			params.addValue("status", status.name());
		}
		if (after != null) {
			where.append(" and r.id < :after");
			params.addValue("after", after);
		}
		List<ReceiptView> rows = this.jdbc.sql(STAFF_SELECT + where + " order by r.id desc limit :limit")
			.paramSource(params)
			.query(this::staff)
			.list();
		return FeePaging.page(rows, size, ReceiptView::id);
	}

	public ReceiptView get(CurrentUser user, UUID schoolId, UUID receiptId) {
		this.access.requireRead(user, schoolId);
		return this.jdbc.sql(STAFF_SELECT + " where r.id = :id and r.school_id = :s")
			.param("id", receiptId)
			.param("s", schoolId)
			.query(this::staff)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.receipt_not_found"));
	}

	/** A student's credit at the school: the balance per currency and the latest 100 movements. */
	public CreditView credit(CurrentUser user, UUID schoolId, UUID studentId) {
		this.access.requireRead(user, schoolId);
		this.access.requireSchoolStudent(schoolId, studentId);
		List<CreditBalance> balances = this.jdbc.sql("""
				select currency_code, sum(amount_minor) as balance from student_fee_credits
				where school_id = :s and student_id = :st group by currency_code order by currency_code""")
			.param("s", schoolId)
			.param("st", studentId)
			.query((rs, i) -> new CreditBalance(rs.getString("currency_code").trim(), rs.getLong("balance")))
			.list();
		List<CreditEntry> entries = this.jdbc.sql("""
				select id, kind, amount_minor, currency_code, payment_id, manual_payment_id, created_at from student_fee_credits
				where school_id = :s and student_id = :st order by id desc limit 100""")
			.param("s", schoolId)
			.param("st", studentId)
			.query((rs, i) -> new CreditEntry(Rows.uuid(rs, "id"), CreditKind.valueOf(rs.getString("kind")), rs.getLong("amount_minor"),
					rs.getString("currency_code").trim(), Rows.uuid(rs, "payment_id"), Rows.uuid(rs, "manual_payment_id"),
					Rows.instant(rs, "created_at")))
			.list();
		return new CreditView(studentId, balances, entries);
	}

	// --- guardians ------------------------------------------------------------------------------------

	/** The receipts of the caller's children (newest first), optionally of one child. */
	public CursorPage<GuardianReceiptView> mine(CurrentUser user, UUID studentId, String cursor, Integer limit) {
		Map<UUID, GuardianGrant> grants = grants(user);
		if (studentId != null) {
			grants = grants.containsKey(studentId) ? Map.of(studentId, grants.get(studentId)) : Map.of();
		}
		Set<UUID> viewable = new HashSet<>();
		grants.forEach((student, grant) -> {
			if (grant.allows(GuardianPermission.VIEW_FEES)) {
				viewable.add(student);
			}
		});
		if (grants.isEmpty()) {
			return new CursorPage<>(List.of(), null);
		}
		Set<UUID> schools = enabledSchools(grants.keySet());
		if (schools.isEmpty()) {
			return new CursorPage<>(List.of(), null);
		}
		int size = Cursors.clampLimit(limit);
		UUID after = FeePaging.after(cursor);
		MapSqlParameterSource params = new MapSqlParameterSource().addValue("students", grants.keySet())
			.addValue("viewable", viewable.isEmpty() ? Set.of(new UUID(0, 0)) : viewable)
			.addValue("me", user.userId())
			.addValue("schools", schools)
			.addValue("limit", size + 1);
		String where = " where r.student_id in (:students) and r.school_id in (:schools)"
				+ " and (r.student_id in (:viewable) or r.payer_user_id = :me)";
		if (after != null) {
			where += " and r.id < :after";
			params.addValue("after", after);
		}
		List<GuardianReceiptView> rows = this.jdbc.sql(GUARDIAN_SELECT + where + " order by r.id desc limit :limit")
			.paramSource(params)
			.query(this::guardian)
			.list();
		return FeePaging.page(rows, size, GuardianReceiptView::id);
	}

	/** One receipt of the caller's child; 404 for everything the caller may not read (an unknown id looks the same). */
	public GuardianReceiptView mine(CurrentUser user, UUID receiptId) {
		record Facts(UUID schoolId, UUID studentId, UUID payerId) {
		}
		Facts facts = this.jdbc.sql("select school_id, student_id, payer_user_id from receipts where id = :id")
			.param("id", receiptId)
			.query((rs, i) -> new Facts(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "payer_user_id")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.receipt_not_found"));
		GuardianGrant grant = grants(user).get(facts.studentId());
		boolean allowed = grant != null
				&& (grant.allows(GuardianPermission.VIEW_FEES) || user.userId().equals(facts.payerId()))
				&& this.settings.featureEnabled(facts.schoolId());
		if (!allowed) {
			throw ApiException.notFound("fee.receipt_not_found");
		}
		return this.jdbc.sql(GUARDIAN_SELECT + " where r.id = :id")
			.param("id", receiptId)
			.query(this::guardian)
			.single();
	}

	/** The caller's ACTIVE, not custody-restricted links (read now). */
	private Map<UUID, GuardianGrant> grants(CurrentUser user) {
		return this.guardians.childrenOf(user.userId())
			.stream()
			.collect(Collectors.toMap(GuardianGrant::studentId, Function.identity(), (a, b) -> a));
	}

	private Set<UUID> enabledSchools(Set<UUID> students) {
		return this.jdbc.sql("select distinct school_id from receipts where student_id in (:students)")
			.param("students", students)
			.query(UUID.class)
			.list()
			.stream()
			.filter(this.settings::featureEnabled)
			.collect(Collectors.toSet());
	}

	// --- mapping --------------------------------------------------------------------------------------

	private ReceiptView staff(ResultSet rs, int i) throws SQLException {
		String voidCode = rs.getString("void_reason_code");
		return new ReceiptView(Rows.uuid(rs, "id"), rs.getString("receipt_no"), Rows.uuid(rs, "student_id"), rs.getString("student_name"),
				ReceiptMethod.valueOf(rs.getString("method")), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
				rs.getLong("allocated_minor"), rs.getLong("credit_minor"), lines(rs.getString("lines")),
				ReceiptStatus.valueOf(rs.getString("status")), Rows.instant(rs, "issued_at"), Rows.uuid(rs, "issued_by"),
				Rows.uuid(rs, "payment_id"), Rows.uuid(rs, "manual_payment_id"), Rows.instant(rs, "voided_at"), Rows.uuid(rs, "voided_by"),
				(voidCode != null) ? VoidReason.valueOf(voidCode) : null, rs.getString("content_sha256"));
	}

	private GuardianReceiptView guardian(ResultSet rs, int i) throws SQLException {
		return new GuardianReceiptView(Rows.uuid(rs, "id"), rs.getString("receipt_no"), Rows.uuid(rs, "school_id"),
				rs.getString("school_name"), Rows.uuid(rs, "student_id"), rs.getString("student_name"),
				ReceiptMethod.valueOf(rs.getString("method")), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
				rs.getLong("allocated_minor"), rs.getLong("credit_minor"), lines(rs.getString("lines")),
				ReceiptStatus.valueOf(rs.getString("status")), Rows.instant(rs, "issued_at"), Rows.instant(rs, "voided_at"));
	}

	private List<ReceiptLine> lines(String stored) {
		List<ReceiptLine> lines = new ArrayList<>();
		for (JsonNode node : this.json.readTree(stored)) {
			JsonNode invoice = node.get("invoiceId");
			JsonNode number = node.get("invoiceNumber");
			JsonNode installment = node.get("installmentNo");
			lines.add(new ReceiptLine(ReceiptLineType.valueOf(node.get("type").asString()),
					(invoice != null && !invoice.isNull()) ? UUID.fromString(invoice.asString()) : null,
					(number != null && !number.isNull()) ? number.asString() : null,
					(installment != null && !installment.isNull()) ? installment.asInt() : null, node.get("amountMinor").asLong()));
		}
		return lines;
	}

}
