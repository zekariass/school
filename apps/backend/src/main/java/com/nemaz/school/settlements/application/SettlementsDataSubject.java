package com.nemaz.school.settlements.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The settlements module's part of data governance (M21a rules, D46). The module holds a school's money, not a person's: the only links to
 * a person are the ids of who registered a school's payout account and who in platform finance acted on an account or a payout.
 * <ul>
 * <li><b>Export</b>: the payout accounts the person registered (ids, the school, the bank, the masked number, the status, when) and the
 * payouts they acted on (ids, the school, the action). Never a full number, a holder's name or an amount of another person.</li>
 * <li><b>Erasure</b>: nothing is erased. Who registered an account and who decided a payout are part of the school's financial record and of
 * the two-person rules (database CHECKs): kept as {@link RetainedReason#LEGAL_RECORD}; the user row they point at is anonymized by the
 * identity hook. Idempotent.</li>
 * </ul>
 */
@Component
class SettlementsDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	SettlementsDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "settlements";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> data = new LinkedHashMap<>();
		List<Map<String, Object>> accounts = this.jdbc.sql("""
				select id, school_id, bank_name, account_last4, status, created_at from school_payout_accounts where created_by = :u order by created_at, id""")
			.param("u", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("bankName", rs.getString("bank_name"));
				row.put("account", SchoolPayoutAccounts.masked(rs.getString("account_last4")));
				row.put("status", rs.getString("status"));
				row.put("registeredAt", rs.getTimestamp("created_at").toInstant().toString());
				return row;
			})
			.list();
		if (!accounts.isEmpty()) {
			data.put("payoutAccountsRegistered", accounts);
		}
		List<Map<String, Object>> acted = this.jdbc.sql("""
				select id, school_id, case when created_by = :u then 'CREATED' end as created, case when approved_by = :u then 'APPROVED' end as approved,
				       case when second_approved_by = :u then 'SECOND_APPROVED' end as second, case when paid_by = :u then 'PAID' end as paid,
				       case when rejected_by = :u then 'REJECTED' end as rejected, case when failed_by = :u then 'FAILED' end as failed
				  from school_payouts
				 where :u in (created_by, approved_by, second_approved_by, paid_by, rejected_by, failed_by) order by created_at, id""")
			.param("u", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("payoutId", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("actions", java.util.stream.Stream.of(rs.getString("created"), rs.getString("approved"), rs.getString("second"),
						rs.getString("paid"), rs.getString("rejected"), rs.getString("failed")).filter(java.util.Objects::nonNull).toList());
				return row;
			})
			.list();
		if (!acted.isEmpty()) {
			data.put("payoutActions", acted);
		}
		return data.isEmpty() ? ExportSection.empty(module()) : new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		boolean referenced = this.jdbc.sql("""
				select exists (select 1 from school_payout_accounts where :u in (created_by, verified_by, rejected_by))
				    or exists (select 1 from school_payouts where :u in (created_by, approved_by, second_approved_by, paid_by, rejected_by, failed_by))""")
			.param("u", context.subjectUserId())
			.query(Boolean.class)
			.single();
		return referenced ? ErasureResult.retained(Set.of(RetainedReason.LEGAL_RECORD)) : ErasureResult.nothingHeld();
	}

}
