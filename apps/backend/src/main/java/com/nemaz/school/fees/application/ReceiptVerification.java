package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.reportcards.VerifiableReceipts;
import com.nemaz.school.tenancy.CountryResolver;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What the public check of printed papers may say about a receipt (M31b step 4): the school's name, the receipt's number, the
 * school-local date of issue, the amount and whether it was voided. Never the student, the payer, the staff, the lines, the method
 * or the reason of a void. It keeps answering when the school switches fees off: the paper stays in the family's hands.
 */
@Component
class ReceiptVerification implements VerifiableReceipts {

	private final JdbcClient jdbc;

	private final CountryResolver countries;

	ReceiptVerification(JdbcClient jdbc, CountryResolver countries) {
		this.jdbc = jdbc;
		this.countries = countries;
	}

	@Override
	public Optional<Receipt> find(Set<String> hashes) {
		return this.jdbc.sql("""
				select r.verification_hash, r.status, r.school_id, s.name, r.receipt_no, r.issued_at, r.amount_minor, r.currency_code
				from receipts r join schools s on s.id = r.school_id where r.verification_hash in (:hashes)""")
			.param("hashes", hashes)
			.query((rs, i) -> new Receipt(rs.getString("verification_hash"), "VOIDED".equals(rs.getString("status")), rs.getString("name"),
					rs.getString("receipt_no"),
					LocalDate.ofInstant(Rows.instant(rs, "issued_at"), this.countries.schoolZone(Rows.uuid(rs, "school_id"))),
					rs.getLong("amount_minor"), rs.getString("currency_code").trim()))
			.list()
			.stream()
			.findFirst();
	}

}
