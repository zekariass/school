package com.nemaz.school.fees.application;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnMethod;
import com.nemaz.school.fees.application.FeeModels.FeeCategory;
import com.nemaz.school.fees.application.FeeModels.InvoiceStatus;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptMethod;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptStatus;
import com.nemaz.school.fees.application.FeePaymentModels.VoidReason;
import com.nemaz.school.fees.application.FeeReportAccess.Reach;
import com.nemaz.school.fees.application.FeeReportModels.AgeBucket;
import com.nemaz.school.fees.application.FeeReportModels.ArrearsRow;
import com.nemaz.school.fees.application.FeeReportModels.ArrearsTotals;
import com.nemaz.school.fees.application.FeeReportModels.CashDay;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionStatus;
import com.nemaz.school.fees.application.FeeReportModels.CashEntry;
import com.nemaz.school.fees.application.FeeReportModels.CashEntryKind;
import com.nemaz.school.fees.application.FeeReportModels.CashEntrySession;
import com.nemaz.school.fees.application.FeeReportModels.CashEntryStatus;
import com.nemaz.school.fees.application.FeeReportModels.CashTotals;
import com.nemaz.school.fees.application.FeeReportModels.CollectionReturnRow;
import com.nemaz.school.fees.application.FeeReportModels.CollectionRow;
import com.nemaz.school.fees.application.FeeReportModels.MovementKind;
import com.nemaz.school.fees.application.FeeReportModels.RegisterRow;
import com.nemaz.school.fees.application.FeeReportModels.RegisterTotals;
import com.nemaz.school.fees.application.FeeReportModels.StatementInvoice;
import com.nemaz.school.fees.application.FeeReportModels.StatementMovement;
import com.nemaz.school.fees.application.FeeReportModels.StatementReportTotals;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The read-only SQL of the fee reports (M31d), over the ledgers the write paths keep and with their definitions:
 * <ul>
 * <li><b>open</b> is an ISSUED, PARTIALLY_PAID or OVERDUE invoice's total less the sum of its {@code payment_allocations}
 * ({@code FeeLedger.openOn}); <b>overdue</b> is a due date before the school's today (what sets OVERDUE);</li>
 * <li><b>collected</b> is the lines of receipts still ISSUED (a receipt exists exactly when money was confirmed);</li>
 * <li><b>cash</b> is a VERIFIED cash manual payment; <b>credit</b> is the sum of {@code student_fee_credits}.</li>
 * </ul>
 * Every sum is grouped by currency. Every query is limited to the school and, for a campus, to its students.
 */
@Component
class FeeReportQueries {

	/** Invoices that still ask for money, with what was allocated to each. */
	private static final String OPEN_INVOICES = """
			select i.id, i.invoice_number, i.student_id, i.issue_date, i.due_date, i.currency_code, i.total_minor,
			       coalesce((select sum(a.amount_minor) from payment_allocations a where a.invoice_id = i.id), 0) as paid_minor
			from invoices i
			where i.school_id = :s and i.status in ('ISSUED', 'PARTIALLY_PAID', 'OVERDUE')""";

	private final JdbcClient jdbc;

	FeeReportQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	private JdbcClient.StatementSpec sql(String sql, Reach reach) {
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql).param("s", reach.schoolId());
		return reach.schoolWide() ? spec : spec.param("campuses", reach.campusIds());
	}

	private static String open(Reach reach) {
		return "select x.*, x.total_minor - x.paid_minor as open_minor, greatest(0, cast(:today as date) - x.due_date) as days from ("
				+ OPEN_INVOICES + reach.students("i.student_id") + ") x where x.total_minor - x.paid_minor > 0";
	}

	// --- arrears --------------------------------------------------------------------------------------

	List<ArrearsTotals> arrearsTotals(Reach reach, LocalDate today) {
		return sql("select o.currency_code, sum(o.open_minor) as outstanding, "
				+ "coalesce(sum(o.open_minor) filter (where o.days = 0), 0) as not_due, "
				+ "coalesce(sum(o.open_minor) filter (where o.days between 1 and 30), 0) as d30, "
				+ "coalesce(sum(o.open_minor) filter (where o.days between 31 and 60), 0) as d60, "
				+ "coalesce(sum(o.open_minor) filter (where o.days between 61 and 90), 0) as d90, "
				+ "coalesce(sum(o.open_minor) filter (where o.days > 90), 0) as over90, count(*) as invoices, "
				+ "count(distinct o.student_id) as students from (" + open(reach) + ") o group by o.currency_code order by o.currency_code",
				reach)
			.param("today", Date.valueOf(today))
			.query((rs, i) -> new ArrearsTotals(currency(rs), rs.getLong("outstanding"), rs.getLong("not_due"), rs.getLong("d30"),
					rs.getLong("d60"), rs.getLong("d90"), rs.getLong("over90"), rs.getLong("invoices"), rs.getLong("students")))
			.list();
	}

	/** Open invoices, oldest due date first, after ({@code afterDue}, {@code afterId}) when given. */
	List<ArrearsRow> arrears(Reach reach, LocalDate today, LocalDate afterDue, UUID afterId, int limit) {
		String after = (afterId != null) ? " where (o.due_date, o.id) > (cast(:after_due as date), cast(:after_id as uuid))" : "";
		JdbcClient.StatementSpec spec = sql("select o.*, u.display_name from (" + open(reach)
				+ ") o join users u on u.id = o.student_id" + after + " order by o.due_date, o.id limit :limit", reach)
			.param("today", Date.valueOf(today))
			.param("limit", limit);
		if (afterId != null) {
			spec = spec.param("after_due", Date.valueOf(afterDue)).param("after_id", afterId);
		}
		return spec.query((rs, i) -> new ArrearsRow(Rows.uuid(rs, "id"), rs.getString("invoice_number"), Rows.uuid(rs, "student_id"),
				rs.getString("display_name"), Rows.date(rs, "issue_date"), Rows.date(rs, "due_date"), currency(rs),
				rs.getLong("total_minor"), rs.getLong("paid_minor"), rs.getLong("open_minor"), rs.getInt("days"),
				AgeBucket.of(rs.getInt("days"))))
			.list();
	}

	// --- collection summary ---------------------------------------------------------------------------

	/**
	 * The lines of the receipts of the range. The day of a manual payment is the day the money was received; of an in-app
	 * payment, the school-local day of its receipt.
	 */
	List<CollectionRow> collections(Reach reach, String zone, LocalDate from, LocalDate to, int limit) {
		return sql("""
				select p.on_date, p.method, p.currency_code, p.line_type, p.categories,
				       coalesce(sum(p.amount) filter (where p.status = 'ISSUED'), 0) as collected,
				       coalesce(sum(p.amount) filter (where p.status = 'VOIDED'), 0) as voided
				from (
				  select m.on_date, m.method, m.currency_code, m.status, l ->> 'type' as line_type,
				         cast(l ->> 'amountMinor' as bigint) as amount,
				         case when l ->> 'type' = 'INVOICE' then (
				           select string_agg(distinct coalesce(fi.category, 'OTHER'), ',' order by coalesce(fi.category, 'OTHER'))
				           from invoice_lines il left join fee_items fi on fi.id = il.fee_item_id
				           where il.invoice_id = cast(l ->> 'invoiceId' as uuid) and il.total_minor > 0) end as categories
				  from (
				    select r.method, r.currency_code, r.status, r.lines,
				           coalesce(mp.received_on, cast(r.issued_at at time zone :zone as date)) as on_date
				    from receipts r left join manual_payments mp on mp.id = r.manual_payment_id
				    where r.school_id = :s""" + reach.students("r.student_id") + """

				  ) m cross join lateral jsonb_array_elements(m.lines) l
				  where m.on_date between :from and :to
				) p
				group by p.on_date, p.method, p.currency_code, p.line_type, p.categories
				order by p.on_date, p.currency_code, p.method, p.line_type desc, p.categories nulls last
				limit :limit""", reach)
			.param("zone", zone)
			.param("from", Date.valueOf(from))
			.param("to", Date.valueOf(to))
			.param("limit", limit)
			.query((rs, i) -> {
				String categories = rs.getString("categories");
				return new CollectionRow(Rows.date(rs, "on_date"), ReceiptMethod.valueOf(rs.getString("method")),
						(categories != null) ? Arrays.stream(categories.split(",")).map(FeeCategory::valueOf).toList() : List.of(),
						"CREDIT".equals(rs.getString("line_type")), currency(rs), rs.getLong("collected"), rs.getLong("voided"));
			})
			.list();
	}

	List<CollectionReturnRow> returns(Reach reach, LocalDate from, LocalDate to, int limit) {
		return sql("""
				select c.returned_on, c.method, c.currency_code,
				       coalesce(sum(c.amount_minor) filter (where c.status = 'VERIFIED'), 0) as returned,
				       coalesce(sum(c.amount_minor) filter (where c.status = 'VOIDED'), 0) as voided
				from fee_credit_returns c
				where c.school_id = :s and c.status in ('VERIFIED', 'VOIDED') and c.returned_on between :from and :to"""
				+ reach.students("c.student_id")
				+ " group by c.returned_on, c.method, c.currency_code order by c.returned_on, c.currency_code, c.method limit :limit", reach)
			.param("from", Date.valueOf(from))
			.param("to", Date.valueOf(to))
			.param("limit", limit)
			.query((rs, i) -> new CollectionReturnRow(Rows.date(rs, "returned_on"), CreditReturnMethod.valueOf(rs.getString("method")),
					currency(rs), rs.getLong("returned"), rs.getLong("voided")))
			.list();
	}

	// --- cash book ------------------------------------------------------------------------------------

	/** Verified (and since voided) cash in and cash given back, by the person who recorded it. Pending and rejected: not here. */
	private static String cash(Reach reach, UUID recorderId) {
		String recorder = (recorderId != null) ? " and c.recorder_id = :recorder" : "";
		return """
				select c.* from (
				  select m.id, m.received_on as on_date, 'RECEIVED' as kind, m.status, m.recorded_by as recorder_id, m.student_id,
				         rc.receipt_no, m.currency_code, m.amount_minor,
				         (m.verification_mode = 'SINGLE_PERSON' or coalesce(m.void_mode, '') = 'SINGLE_PERSON') as single_person,
				         m.cash_session_id
				  from manual_payments m left join receipts rc on rc.manual_payment_id = m.id
				  where m.school_id = :s and m.method = 'CASH' and m.status in ('VERIFIED', 'VOIDED')
				    and m.received_on between :from and :to
				  union all
				  select cr.id, cr.returned_on, 'RETURNED', cr.status, cr.recorded_by, cr.student_id, null, cr.currency_code,
				         cr.amount_minor, (cr.verification_mode = 'SINGLE_PERSON' or coalesce(cr.void_mode, '') = 'SINGLE_PERSON'),
				         cast(null as uuid)
				  from fee_credit_returns cr
				  where cr.school_id = :s and cr.method = 'CASH' and cr.status in ('VERIFIED', 'VOIDED')
				    and cr.returned_on between :from and :to
				) c where true""" + recorder + reach.students("c.student_id");
	}

	private JdbcClient.StatementSpec cashSql(String sql, Reach reach, UUID recorderId, LocalDate from, LocalDate to) {
		JdbcClient.StatementSpec spec = sql(sql, reach).param("from", Date.valueOf(from)).param("to", Date.valueOf(to));
		return (recorderId != null) ? spec.param("recorder", recorderId) : spec;
	}

	private static final String CASH_SUMS = """
			coalesce(sum(e.amount_minor) filter (where e.kind = 'RECEIVED' and e.status = 'VERIFIED'), 0) as received,
			coalesce(sum(e.amount_minor) filter (where e.kind = 'RECEIVED' and e.status = 'VOIDED'), 0) as voided,
			coalesce(sum(e.amount_minor) filter (where e.kind = 'RETURNED' and e.status = 'VERIFIED'), 0) as returned""";

	List<CashTotals> cashTotals(Reach reach, UUID recorderId, LocalDate from, LocalDate to) {
		return cashSql("select e.currency_code, " + CASH_SUMS + " from (" + cash(reach, recorderId)
				+ ") e group by e.currency_code order by e.currency_code", reach, recorderId, from, to)
			.query((rs, i) -> new CashTotals(currency(rs), rs.getLong("received"), rs.getLong("voided"), rs.getLong("returned")))
			.list();
	}

	List<CashDay> cashDays(Reach reach, UUID recorderId, LocalDate from, LocalDate to, int limit) {
		return cashSql("select e.on_date, e.recorder_id, u.display_name as recorder_name, e.currency_code, " + CASH_SUMS + """
				,
				count(*) filter (where e.kind = 'RECEIVED' and e.status = 'VERIFIED') as received_n,
				count(*) filter (where e.kind = 'RECEIVED' and e.status = 'VOIDED') as voided_n,
				count(*) filter (where e.kind = 'RETURNED' and e.status = 'VERIFIED') as returned_n,
				count(*) filter (where e.single_person) as single_n
				from (""" + cash(reach, recorderId) + """
				) e join users u on u.id = e.recorder_id
				group by e.on_date, e.recorder_id, u.display_name, e.currency_code
				order by e.on_date, u.display_name, e.recorder_id, e.currency_code limit :limit""", reach, recorderId, from, to)
			.param("limit", limit)
			.query((rs, i) -> new CashDay(Rows.date(rs, "on_date"), Rows.uuid(rs, "recorder_id"), rs.getString("recorder_name"),
					currency(rs), rs.getLong("received"), rs.getInt("received_n"), rs.getLong("voided"), rs.getInt("voided_n"),
					rs.getLong("returned"), rs.getInt("returned_n"), rs.getInt("single_n")))
			.list();
	}

	List<CashEntry> cashEntries(Reach reach, UUID recorderId, LocalDate from, LocalDate to, LocalDate afterDate, UUID afterId,
			int limit) {
		String after = (afterId != null) ? " where (e.on_date, e.id) > (cast(:after_date as date), cast(:after_id as uuid))" : "";
		// A session's difference covers all of its students: a campus report does not even select it.
		String difference = reach.schoolWide() ? "case when cs.status in ('CLOSED', 'SIGNED_OFF') then lc.difference_minor end"
				: "cast(null as bigint)";
		String sql = """
				select e.*, r.display_name as recorder_name, st.display_name as student_name,
				       cs.opened_at as session_opened_at, cs.status as session_status,
				       exists (select 1 from cash_session_counts c
				               where c.session_id = cs.id and c.decision_mode = 'SINGLE_PERSON') as session_single_person,
				       %s as session_difference
				from (%s) e join users r on r.id = e.recorder_id join users st on st.id = e.student_id
				left join cash_sessions cs on cs.id = e.cash_session_id and cs.school_id = :s
				left join lateral (select c.difference_minor from cash_session_counts c
				                   where c.session_id = cs.id order by c.attempt desc limit 1) lc on true
				""".formatted(difference, cash(reach, recorderId));
		JdbcClient.StatementSpec spec = cashSql(sql + after + " order by e.on_date, e.id limit :limit", reach, recorderId, from, to)
			.param("limit", limit);
		if (afterId != null) {
			spec = spec.param("after_date", Date.valueOf(afterDate)).param("after_id", afterId);
		}
		return spec.query((rs, i) -> new CashEntry(Rows.uuid(rs, "id"), Rows.date(rs, "on_date"),
				CashEntryKind.valueOf(rs.getString("kind")), CashEntryStatus.valueOf(rs.getString("status")),
				Rows.uuid(rs, "recorder_id"), rs.getString("recorder_name"), Rows.uuid(rs, "student_id"), rs.getString("student_name"),
				rs.getString("receipt_no"), currency(rs), rs.getLong("amount_minor"), rs.getBoolean("single_person"), session(rs)))
			.list();
	}

	private static CashEntrySession session(ResultSet rs) throws SQLException {
		UUID id = Rows.uuid(rs, "cash_session_id");
		if (id == null) {
			return null;
		}
		long difference = rs.getLong("session_difference");
		Long known = rs.wasNull() ? null : difference;
		return new CashEntrySession(id, Rows.instant(rs, "session_opened_at"), CashSessionStatus.valueOf(rs.getString("session_status")),
				rs.getBoolean("session_single_person"), known);
	}

	// --- receipts register ----------------------------------------------------------------------------

	List<Integer> receiptYears(Reach reach) {
		if (!reach.schoolWide()) {
			// a campus sees the years of its own students' receipts, not the years the school's counter has run
			return sql("select distinct r.receipt_year from receipts r where r.school_id = :s" + reach.students("r.student_id")
					+ " order by r.receipt_year desc", reach)
				.query(Integer.class)
				.list();
		}
		return this.jdbc.sql("select receipt_year from receipt_sequences where school_id = :s order by receipt_year desc")
			.param("s", reach.schoolId())
			.query(Integer.class)
			.list();
	}

	record RegisterCount(long receipts, long voided, String first, String last, Long counter) {
	}

	/** How many receipts the year holds and, for the whole school, how far its counter got. */
	RegisterCount registerCount(Reach reach, int year) {
		// the school's counter is read only for the whole school: a campus never sees how far the school's sequence got
		String counterSql = reach.schoolWide()
				? "(select q.last_no from receipt_sequences q where q.school_id = :s and q.receipt_year = :year)"
				: "cast(null as bigint)";
		return sql("""
				select count(*) as n, count(*) filter (where r.status = 'VOIDED') as voided,
				       (array_agg(r.receipt_no order by r.receipt_seq))[1] as first_no,
				       (array_agg(r.receipt_no order by r.receipt_seq desc))[1] as last_no,
				       """ + counterSql + """
				       as counter
				from receipts r where r.school_id = :s and r.receipt_year = :year""" + reach.students("r.student_id"), reach)
			.param("year", year)
			.query((rs, i) -> {
				long counter = rs.getLong("counter");
				boolean none = rs.wasNull();
				return new RegisterCount(rs.getLong("n"), rs.getLong("voided"), rs.getString("first_no"), rs.getString("last_no"),
						(none || !reach.schoolWide()) ? null : counter);
			})
			.single();
	}

	List<RegisterTotals> registerTotals(Reach reach, int year) {
		return sql("""
				select r.currency_code, coalesce(sum(r.amount_minor) filter (where r.status = 'ISSUED'), 0) as issued,
				       coalesce(sum(r.amount_minor) filter (where r.status = 'VOIDED'), 0) as voided
				from receipts r where r.school_id = :s and r.receipt_year = :year""" + reach.students("r.student_id")
				+ " group by r.currency_code order by r.currency_code", reach)
			.param("year", year)
			.query((rs, i) -> new RegisterTotals(currency(rs), rs.getLong("issued"), rs.getLong("voided")))
			.list();
	}

	List<RegisterRow> register(Reach reach, int year, long afterSequence, int limit) {
		return sql("""
				select r.id, r.receipt_seq, r.receipt_no, r.issued_at, r.student_id, u.display_name, r.method, r.currency_code,
				       r.amount_minor, r.status, r.voided_at, r.void_reason_code
				from receipts r join users u on u.id = r.student_id
				where r.school_id = :s and r.receipt_year = :year and r.receipt_seq > :after""" + reach.students("r.student_id")
				+ " order by r.receipt_seq limit :limit", reach)
			.param("year", year)
			.param("after", afterSequence)
			.param("limit", limit)
			.query((rs, i) -> {
				String reason = rs.getString("void_reason_code");
				return new RegisterRow(Rows.uuid(rs, "id"), rs.getLong("receipt_seq"), rs.getString("receipt_no"),
						Rows.instant(rs, "issued_at"), Rows.uuid(rs, "student_id"), rs.getString("display_name"),
						ReceiptMethod.valueOf(rs.getString("method")), currency(rs), rs.getLong("amount_minor"),
						ReceiptStatus.valueOf(rs.getString("status")), Rows.instant(rs, "voided_at"),
						(reason != null) ? VoidReason.valueOf(reason) : null);
			})
			.list();
	}

	// --- student statement ----------------------------------------------------------------------------

	String studentName(UUID studentId) {
		return this.jdbc.sql("select display_name from users where id = :id").param("id", studentId).query(String.class).single();
	}

	List<StatementInvoice> invoices(UUID schoolId, UUID studentId) {
		return this.jdbc.sql("""
				select i.id, i.invoice_number, i.issue_date, i.due_date, i.status, i.currency_code, i.total_minor,
				       coalesce((select sum(a.amount_minor) from payment_allocations a where a.invoice_id = i.id), 0) as paid_minor
				from invoices i where i.school_id = :s and i.student_id = :st and i.status <> 'DRAFT'
				order by i.issue_date, i.id""")
			.param("s", schoolId)
			.param("st", studentId)
			.query((rs, i) -> {
				InvoiceStatus status = InvoiceStatus.valueOf(rs.getString("status"));
				long total = rs.getLong("total_minor");
				long paid = rs.getLong("paid_minor");
				return new StatementInvoice(Rows.uuid(rs, "id"), rs.getString("invoice_number"), Rows.date(rs, "issue_date"),
						Rows.date(rs, "due_date"), status, currency(rs), total, paid, InvoiceRows.balance(status, total, paid));
			})
			.list();
	}

	List<StatementMovement> movements(UUID schoolId, UUID studentId, String zone) {
		return this.jdbc.sql("""
				select e.* from (
				  select r.id, coalesce(mp.received_on, cast(r.issued_at at time zone :zone as date)) as on_date, 'PAYMENT' as kind,
				         r.receipt_no as number, r.method, null as return_method, r.currency_code, r.amount_minor,
				         r.status = 'VOIDED' as voided
				  from receipts r left join manual_payments mp on mp.id = r.manual_payment_id
				  where r.school_id = :s and r.student_id = :st
				  union all
				  select a.id, cast(a.approved_at at time zone :zone as date), 'CREDIT_USED', i.invoice_number, null, null,
				         a.currency_code, a.amount_minor, a.status = 'VOIDED'
				  from fee_credit_applications a join invoices i on i.id = a.invoice_id
				  where a.school_id = :s and a.student_id = :st and a.status in ('APPLIED', 'VOIDED')
				  union all
				  select c.id, c.returned_on, 'CREDIT_RETURNED', null, null, c.method, c.currency_code, c.amount_minor,
				         c.status = 'VOIDED'
				  from fee_credit_returns c
				  where c.school_id = :s and c.student_id = :st and c.status in ('VERIFIED', 'VOIDED')
				) e order by e.on_date, e.id""")
			.param("s", schoolId)
			.param("st", studentId)
			.param("zone", zone)
			.query((rs, i) -> {
				String method = rs.getString("method");
				String returned = rs.getString("return_method");
				return new StatementMovement(Rows.date(rs, "on_date"), MovementKind.valueOf(rs.getString("kind")), rs.getString("number"),
						(method != null) ? ReceiptMethod.valueOf(method) : null,
						(returned != null) ? CreditReturnMethod.valueOf(returned) : null, currency(rs), rs.getLong("amount_minor"),
						rs.getBoolean("voided"));
			})
			.list();
	}

	/** One set of totals per currency that appears anywhere in the student's invoices, receipts or credit. */
	List<StatementReportTotals> statementTotals(UUID schoolId, UUID studentId, LocalDate today, List<StatementInvoice> invoices,
			List<StatementMovement> movements) {
		record Credit(String currency, long balance) {
		}
		List<Credit> credits = this.jdbc.sql("""
				select currency_code, sum(amount_minor) as balance from student_fee_credits
				where school_id = :s and student_id = :st group by currency_code""")
			.param("s", schoolId)
			.param("st", studentId)
			.query((rs, i) -> new Credit(currency(rs), rs.getLong("balance")))
			.list();
		java.util.TreeSet<String> currencies = new java.util.TreeSet<>();
		invoices.forEach((i) -> currencies.add(i.currencyCode()));
		movements.forEach((m) -> currencies.add(m.currencyCode()));
		credits.forEach((c) -> currencies.add(c.currency()));
		List<StatementReportTotals> totals = new ArrayList<>();
		for (String currency : currencies) {
			List<StatementInvoice> standing = invoices.stream()
				.filter((i) -> i.currencyCode().equals(currency) && i.status() != InvoiceStatus.CANCELLED && i.status() != InvoiceStatus.VOID)
				.toList();
			totals.add(new StatementReportTotals(currency, standing.stream().mapToLong(StatementInvoice::totalMinor).sum(),
					standing.stream().mapToLong(StatementInvoice::paidMinor).sum(),
					standing.stream().mapToLong(StatementInvoice::openMinor).sum(),
					standing.stream().filter((i) -> i.dueDate().isBefore(today)).mapToLong(StatementInvoice::openMinor).sum(),
					movements.stream()
						.filter((m) -> m.currencyCode().equals(currency) && m.kind() == MovementKind.PAYMENT && !m.voided())
						.mapToLong(StatementMovement::amountMinor)
						.sum(),
					credits.stream().filter((c) -> c.currency().equals(currency)).mapToLong(Credit::balance).sum()));
		}
		return totals;
	}

	private static String currency(ResultSet rs) throws SQLException {
		return rs.getString("currency_code").trim();
	}

}
