package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeeModels.ChildBalanceView;
import com.nemaz.school.fees.application.FeeModels.GuardianInvoiceSummary;
import com.nemaz.school.fees.application.FeeModels.GuardianInvoiceView;
import com.nemaz.school.fees.application.FeeModels.InvoiceStatus;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.payments.OnlinePayments;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a guardian sees of fees: the invoices and balances of the children they are linked to by an ACTIVE, <b>not
 * custody-restricted</b> link with {@code can_view_fees} (read from the database on every call, so a revoked, restricted or
 * switched-off link stops at once). Nothing else: no run, no discount reason, no other family's child, no draft or cancelled
 * invoice. A school that does not have the feature shows nothing (an empty list, 404 for one invoice) rather than an error. Teachers
 * and students never reach this: a student has no children to read.
 */
@Service
@Transactional(readOnly = true)
public class GuardianFeeService {

	private static final String SELECT = """
			select i.id, i.invoice_number, i.school_id, s.name as school_name, i.student_id, u.display_name, i.currency_code, i.issue_date,
			       i.due_date, i.subtotal_minor, i.discount_minor, i.total_minor, i.amount_paid_minor, i.status
			from invoices i join users u on u.id = i.student_id join schools s on s.id = i.school_id""";

	private static final String VISIBLE = "i.status in ('ISSUED', 'PARTIALLY_PAID', 'PAID', 'OVERDUE')";

	private final GuardianAccess guardians;

	private final FeeSettings settings;

	private final InvoiceRows rows;

	private final JdbcClient jdbc;

	private final OnlinePayments online;

	GuardianFeeService(GuardianAccess guardians, FeeSettings settings, InvoiceRows rows, JdbcClient jdbc, OnlinePayments online) {
		this.online = online;
		this.guardians = guardians;
		this.settings = settings;
		this.rows = rows;
		this.jdbc = jdbc;
	}

	/** What each linked child owes, one entry per child and school; children with nothing open are not listed. */
	public List<ChildBalanceView> balances(CurrentUser user) {
		Map<UUID, GuardianGrant> grants = grants(user);
		if (grants.isEmpty()) {
			return List.of();
		}
		List<ChildBalanceView> result = new ArrayList<>();
		this.jdbc.sql("""
				select i.student_id, i.school_id, s.name as school_name, u.display_name, i.currency_code,
				       sum(i.total_minor - i.amount_paid_minor) as outstanding,
				       sum(case when i.status = 'OVERDUE' then i.total_minor - i.amount_paid_minor else 0 end) as overdue,
				       min(i.due_date) as next_due, count(*) as open_invoices, bool_or(%s) as settling
				from invoices i join users u on u.id = i.student_id join schools s on s.id = i.school_id
				where i.student_id in (:students) and i.status in ('ISSUED', 'PARTIALLY_PAID', 'OVERDUE')
				group by i.student_id, i.school_id, s.name, u.display_name, i.currency_code
				order by u.display_name, i.student_id, i.school_id""".formatted(InvoicePayables.SETTLING.formatted("i.id")))
			.param("students", grants.keySet())
			.query((rs, n) -> {
				UUID student = Rows.uuid(rs, "student_id");
				UUID school = Rows.uuid(rs, "school_id");
				if (this.settings.featureEnabled(school)) {
					result.add(new ChildBalanceView(student, rs.getString("display_name"), school, rs.getString("school_name"),
							rs.getString("currency_code").trim(), rs.getLong("outstanding"), rs.getLong("overdue"),
							Rows.date(rs, "next_due"), rs.getInt("open_invoices"),
							!rs.getBoolean("settling") && canPay(grants.get(student), school, rs.getString("currency_code").trim())));
				}
				return 0;
			})
			.list();
		return result;
	}

	/** The invoices of the guardian's children (newest first), optionally of one child. */
	public CursorPage<GuardianInvoiceSummary> invoices(CurrentUser user, UUID studentId, String cursor, Integer limit) {
		Map<UUID, GuardianGrant> grants = grants(user);
		if (studentId != null) {
			grants = grants.containsKey(studentId) ? Map.of(studentId, grants.get(studentId)) : Map.of();
		}
		Set<UUID> schools = enabledSchools(grants.keySet());
		if (schools.isEmpty()) {
			return new CursorPage<>(List.of(), null);
		}
		int size = Cursors.clampLimit(limit);
		UUID after = FeePaging.after(cursor);
		JdbcClient.StatementSpec spec = this.jdbc.sql(SELECT + " where i.student_id in (:students) and i.school_id in (:schools) and "
				+ VISIBLE + ((after != null) ? " and i.id < :after" : "") + " order by i.id desc limit :limit")
			.param("students", grants.keySet())
			.param("schools", schools)
			.param("limit", size + 1);
		if (after != null) {
			spec = spec.param("after", after);
		}
		return FeePaging.page(spec.query(GuardianFeeService::summary).list(), size, GuardianInvoiceSummary::id);
	}

	/** One invoice of a child the guardian may see fees of; 404 for everything else (an unknown id looks the same). */
	public GuardianInvoiceView invoice(CurrentUser user, UUID invoiceId) {
		GuardianInvoiceSummary s = this.jdbc.sql(SELECT + " where i.id = :id and " + VISIBLE)
			.param("id", invoiceId)
			.query(GuardianFeeService::summary)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.invoice_not_found"));
		GuardianGrant grant = grants(user).get(s.studentId());
		if (grant == null || !this.settings.featureEnabled(s.schoolId())) {
			throw ApiException.notFound("fee.invoice_not_found");
		}
		long subtotal = this.jdbc.sql("select subtotal_minor from invoices where id = :id").param("id", invoiceId).query(Long.class).single();
		long discount = this.jdbc.sql("select discount_minor from invoices where id = :id").param("id", invoiceId).query(Long.class).single();
		boolean settling = this.jdbc.sql("select " + InvoicePayables.SETTLING.formatted(":id"))
			.param("id", invoiceId)
			.query(Boolean.class)
			.single();
		return new GuardianInvoiceView(s.id(), s.number(), s.schoolId(), s.schoolName(), s.studentId(), s.studentName(), s.currencyCode(),
				s.issueDate(), s.dueDate(), subtotal, discount, s.totalMinor(), s.paidMinor(), s.balanceMinor(), s.status(),
				!settling && canPay(grant, s.schoolId(), s.currencyCode()), this.rows.lines(invoiceId), this.rows.installments(invoiceId));
	}

	/**
	 * The guardian's own {@code can_pay_fees} flag, at a school that can take the payment now (never a button that fails). The callers
	 * also answer false while a confirmed in-app payment of the invoice (of any invoice of a balance) is not settled yet
	 * ({@link InvoicePayables#SETTLING}): paying would be refused, and the balance still shows that money until its receipt exists.
	 */
	private boolean canPay(GuardianGrant grant, UUID schoolId, String currencyCode) {
		return grant.allows(GuardianPermission.PAY_FEES) && this.online.offered(schoolId, currencyCode);
	}

	/** The children the user may see fees of: ACTIVE, unrestricted links that carry {@code can_view_fees}. */
	private Map<UUID, GuardianGrant> grants(CurrentUser user) {
		Map<UUID, GuardianGrant> grants = new LinkedHashMap<>();
		for (GuardianGrant grant : this.guardians.childrenOf(user.userId())) {
			if (grant.allows(GuardianPermission.VIEW_FEES)) {
				grants.put(grant.studentId(), grant);
			}
		}
		return grants;
	}

	private Set<UUID> enabledSchools(Set<UUID> students) {
		if (students.isEmpty()) {
			return Set.of();
		}
		return this.jdbc.sql("select distinct school_id from invoices where student_id in (:students)")
			.param("students", students)
			.query(UUID.class)
			.list()
			.stream()
			.filter(this.settings::featureEnabled)
			.collect(Collectors.toSet());
	}

	private static GuardianInvoiceSummary summary(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		InvoiceStatus status = InvoiceStatus.valueOf(rs.getString("status"));
		long total = rs.getLong("total_minor");
		long paid = rs.getLong("amount_paid_minor");
		LocalDate issue = Rows.date(rs, "issue_date");
		return new GuardianInvoiceSummary(Rows.uuid(rs, "id"), rs.getString("invoice_number"), Rows.uuid(rs, "school_id"),
				rs.getString("school_name"), Rows.uuid(rs, "student_id"), rs.getString("display_name"),
				rs.getString("currency_code").trim(), issue, Rows.date(rs, "due_date"), total, paid,
				InvoiceRows.balance(status, total, paid), status);
	}

}
