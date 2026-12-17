package com.nemaz.school.payments.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The payments module's data-subject hook (M21b, M22a). The module holds the online payments a person made as the payer (what it
 * paid for, the amount, the provider's reference, the status and the times) and, append-only, what the provider said about each
 * ({@code payment_transactions}) and the signed webhook events it sent. It stores no card or wallet number, no name and no phone
 * number.
 * <ul>
 * <li><b>Export</b>, the person's own payments only (as the payer): what it was for (type and id), the amount, status, the
 * references, the times and the provider's status changes. Never another payer's payment, a webhook body or a secret.</li>
 * <li><b>Erasure:</b> payments are <b>financial records and are kept</b> ({@link RetainedReason#LEGAL_RECORD}; counsel decides
 * their period, U-59): they hold ids, amounts and references, and the payer's account is anonymized. A payment that is no longer
 * live loses its checkout link (a link that could still identify the payer's session at the provider). Nothing is deleted;
 * the append-only transactions are not touched. Idempotent.</li>
 * </ul>
 */
@Component
class PaymentsDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	PaymentsDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "payments";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID u = subject.userId();
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "payments", ExportRows.list(this.jdbc, """
				select id, payable_type, payable_id, school_id, country_code, provider_code, amount_minor, currency_code, status,
				       verification_status, merchant_reference, provider_reference, initiated_at, completed_at
				from payments where payer_id = :u order by initiated_at, id""", "u", u));
		ExportRows.putIfAny(data, "providerStatusChanges", ExportRows.list(this.jdbc, """
				select t.payment_id, t.transaction_type, t.provider_status, t.amount_minor, t.currency_code, t.outcome, t.created_at
				from payment_transactions t join payments p on p.id = t.payment_id where p.payer_id = :u order by t.created_at, t.id""",
				"u", u));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID u = context.subjectUserId();
		this.jdbc.sql("""
				update payments set checkout_url = null where payer_id = :u and checkout_url is not null
				  and status not in ('INITIATED', 'PENDING')""")
			.param("u", u)
			.update();
		boolean any = this.jdbc.sql("select exists (select 1 from payments where payer_id = :u)").param("u", u).query(Boolean.class).single();
		return any ? ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD)) : ErasureResult.nothingHeld();
	}

}
