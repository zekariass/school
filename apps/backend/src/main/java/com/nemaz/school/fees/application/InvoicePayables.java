package com.nemaz.school.fees.application;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.payments.Payable;
import com.nemaz.school.payments.PayableSource;
import com.nemaz.school.tenancy.CountryResolver;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * School fee invoices as payables of the payment core (M31b): {@code SCHOOL_INVOICE} (what is still open on the invoice) and
 * {@code SCHOOL_INVOICE_INSTALLMENT} (what is still open on one instalment). The amount always comes from here, computed from the
 * invoice and its allocations: never from the client.
 * <p>
 * Who may pay, read live on every attempt: an adult with an ACTIVE, not custody-restricted link to the invoice's student that
 * carries <b>both</b> {@code can_view_fees} and {@code can_pay_fees} (added by the implementer: paying shows the amount due, which
 * only a guardian who may see the child's fees may learn), at a school that has the {@code fees} feature (the core checks
 * {@code payments}). Everybody else, and an unknown, draft, void or cancelled invoice, is "not found" (the core answers 404). A paid
 * invoice is 409 {@code fee.nothing_due}; a live attempt on the same invoice under the other payable type (the whole invoice
 * while an instalment is being paid, or the reverse) is 409 {@code fee.payment_in_progress}, so one invoice has one checkout at a
 * time.
 * <p>
 * A payment of the invoice (whole or any instalment) that the provider confirmed but that is not settled yet ({@link #SETTLING}:
 * SUCCEEDED and VERIFIED, no receipt; {@link FeeOnlinePayments} settles it asynchronously) is also 409
 * {@code fee.payment_in_progress}, for every payable of the invoice and every payer: until its receipt is written the ledger still
 * shows that money as open, so nobody starts paying it again. Live attempts and unsettled successes are read in one statement (one
 * snapshot), so a payment cannot pass from one state to the other between two reads.
 */
@Component
class InvoicePayables implements PayableSource {

	static final String INVOICE = "SCHOOL_INVOICE";

	static final String INSTALLMENT = "SCHOOL_INVOICE_INSTALLMENT";

	static final Set<String> TYPES = Set.of(INVOICE, INSTALLMENT);

	private static final Set<String> VISIBLE = Set.of("ISSUED", "PARTIALLY_PAID", "PAID", "OVERDUE");

	/**
	 * SQL condition: the invoice {@code %s} (an SQL expression) has an in-app payment that succeeded (SUCCEEDED, VERIFIED) and has
	 * no receipt yet, i.e. money received that the ledger does not show yet. A mismatched payment is never SUCCEEDED (it keeps the
	 * invoice's one live attempt until a person resolves it); a FAILED, CANCELLED or REVERSED one is no money received.
	 */
	static final String SETTLING = """
			exists (select 1 from payments sp
			        where sp.invoice_id = %s and sp.status = 'SUCCEEDED' and sp.verification_status = 'VERIFIED'
			          and not exists (select 1 from receipts sr where sr.payment_id = sp.id))""";

	private final JdbcClient jdbc;

	private final GuardianAccess guardians;

	private final FeeSettings settings;

	private final FeeLedger ledger;

	private final CountryResolver countries;

	InvoicePayables(JdbcClient jdbc, GuardianAccess guardians, FeeSettings settings, FeeLedger ledger, CountryResolver countries) {
		this.jdbc = jdbc;
		this.guardians = guardians;
		this.settings = settings;
		this.ledger = ledger;
		this.countries = countries;
	}

	@Override
	public Set<String> payableTypes() {
		return TYPES;
	}

	private record Target(UUID invoiceId, UUID schoolId, UUID studentId, String currency, String status) {
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<Payable> resolveForPayer(UUID payerId, String payableType, UUID payableId) {
		if (payerId == null || payableId == null || !TYPES.contains(payableType)) {
			return Optional.empty();
		}
		String sql = INVOICE.equals(payableType)
				? "select i.id, i.school_id, i.student_id, i.currency_code, i.status from invoices i where i.id = :id"
				: "select i.id, i.school_id, i.student_id, i.currency_code, i.status from invoice_installments n "
						+ "join invoices i on i.id = n.invoice_id where n.id = :id";
		Target target = this.jdbc.sql(sql)
			.param("id", payableId)
			.query((rs, i) -> new Target(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "student_id"),
					rs.getString("currency_code").trim(), rs.getString("status")))
			.optional()
			.orElse(null);
		if (target == null || !VISIBLE.contains(target.status()) || !this.settings.featureEnabled(target.schoolId())
				|| !mayPay(payerId, target.studentId())) {
			return Optional.empty();
		}
		// a live attempt under the other payable type, or a success of any payable of the invoice not settled yet (a live attempt of
		// this same payable is the core's to answer: its payer resumes it, anybody else gets payment.in_progress)
		boolean inProgress = this.jdbc.sql("""
				select exists (select 1 from payments
				               where invoice_id = :inv and status in ('INITIATED', 'PENDING')
				                 and not (payable_type = :type and payable_id = :id))
				       or %s""".formatted(SETTLING.formatted(":inv")))
			.param("inv", target.invoiceId())
			.param("type", payableType)
			.param("id", payableId)
			.query(Boolean.class)
			.single();
		if (inProgress) {
			throw ApiException.conflict("fee.payment_in_progress");
		}
		long due = INVOICE.equals(payableType) ? this.ledger.openOn(target.invoiceId())
				: this.ledger.openOnInstallment(target.invoiceId(), payableId);
		if (due <= 0) {
			throw ApiException.conflict("fee.nothing_due");
		}
		return Optional.of(new Payable(payableType, payableId, target.schoolId(), this.countries.forSchool(target.schoolId()).code(), due,
				target.currency()));
	}

	/** An ACTIVE, not custody-restricted link with both fee flags (read now). */
	private boolean mayPay(UUID payerId, UUID studentId) {
		for (GuardianGrant grant : this.guardians.childrenOf(payerId)) {
			if (grant.studentId().equals(studentId)) {
				return grant.allows(GuardianPermission.VIEW_FEES) && grant.allows(GuardianPermission.PAY_FEES);
			}
		}
		return false;
	}

}
