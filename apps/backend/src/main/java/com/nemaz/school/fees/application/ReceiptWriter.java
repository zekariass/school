package com.nemaz.school.fees.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLine;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLineType;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptMethod;
import com.nemaz.school.tenancy.CountryResolver;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Issues receipts: <b>gapless numbers per school and year</b> ({@code receipt_sequences}, one counter row locked by the upsert and
 * rolled back with the transaction when anything after it fails, so a number is used exactly when a receipt is committed) and an
 * <b>immutable snapshot</b> with its {@code content_sha256} (the database refuses any later change but the one-time void). The
 * amount is never typed twice: it comes from the payment row. Joins the caller's transaction.
 */
@Component
class ReceiptWriter {

	private final JdbcClient jdbc;

	private final CountryResolver countries;

	private final JsonMapper json;

	private final Clock clock;

	ReceiptWriter(JdbcClient jdbc, CountryResolver countries, JsonMapper json, Clock clock) {
		this.jdbc = jdbc;
		this.countries = countries;
		this.json = json;
		this.clock = clock;
	}

	/** What a receipt is issued for. Exactly one of {@code paymentId} and {@code manualPaymentId} is set. */
	record ReceiptInput(UUID schoolId, UUID studentId, UUID paymentId, UUID manualPaymentId, UUID payerUserId, ReceiptMethod method,
			long amountMinor, String currencyCode, List<ReceiptLine> lines, UUID issuedBy) {

		long allocatedMinor() {
			return this.lines.stream().filter((l) -> l.type() == ReceiptLineType.INVOICE).mapToLong(ReceiptLine::amountMinor).sum();
		}

		long creditMinor() {
			return this.lines.stream().filter((l) -> l.type() == ReceiptLineType.CREDIT).mapToLong(ReceiptLine::amountMinor).sum();
		}

	}

	/** The receipt's id and number. */
	record Issued(UUID id, String number) {
	}

	Issued issue(ReceiptInput input) {
		if (input.allocatedMinor() + input.creditMinor() != input.amountMinor()) {
			throw new IllegalStateException("A receipt's lines must add up to its amount");
		}
		Instant issuedAt = this.clock.instant().truncatedTo(ChronoUnit.MICROS);
		int year = LocalDate.ofInstant(issuedAt, this.countries.schoolZone(input.schoolId())).getYear();
		long seq = this.jdbc.sql("""
				insert into receipt_sequences (school_id, receipt_year, last_no) values (:s, :y, 1)
				on conflict (school_id, receipt_year) do update set last_no = receipt_sequences.last_no + 1
				returning last_no""")
			.param("s", input.schoolId())
			.param("y", year)
			.query(Long.class)
			.single();
		String number = number(year, seq);
		UUID id = Ids.newId();
		String hash = contentHash(input.schoolId(), number, input.studentId(), input.method(), input.paymentId(),
				input.manualPaymentId(), input.amountMinor(), input.currencyCode(), input.lines(), issuedAt);
		this.jdbc.sql("""
				insert into receipts (id, school_id, receipt_year, receipt_seq, receipt_no, student_id, payment_id, manual_payment_id,
				                      payer_user_id, method, amount_minor, currency_code, allocated_minor, credit_minor, lines,
				                      content_sha256, issued_by, issued_at)
				values (:id, :s, :y, :seq, :no, :student, :payment, :manual, :payer, :method, :amount, :currency, :allocated, :credit,
				        cast(:lines as jsonb), :hash, :by, :at)""")
			.param("id", id)
			.param("s", input.schoolId())
			.param("y", year)
			.param("seq", seq)
			.param("no", number)
			.param("student", input.studentId())
			.param("payment", input.paymentId())
			.param("manual", input.manualPaymentId())
			.param("payer", input.payerUserId())
			.param("method", input.method().name())
			.param("amount", input.amountMinor())
			.param("currency", input.currencyCode())
			.param("allocated", input.allocatedMinor())
			.param("credit", input.creditMinor())
			.param("lines", this.json.writeValueAsString(jsonLines(input.lines())))
			.param("hash", hash)
			.param("by", input.issuedBy())
			.param("at", java.sql.Timestamp.from(issuedAt))
			.update();
		return new Issued(id, number);
	}

	static String number(int year, long seq) {
		return "RCT-%d-%06d".formatted(year, seq);
	}

	private static List<Map<String, Object>> jsonLines(List<ReceiptLine> lines) {
		List<Map<String, Object>> out = new ArrayList<>();
		for (ReceiptLine line : lines) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("type", line.type().name());
			m.put("invoiceId", (line.invoiceId() != null) ? line.invoiceId().toString() : null);
			m.put("invoiceNumber", line.invoiceNumber());
			m.put("installmentNo", line.installmentNo());
			m.put("amountMinor", line.amountMinor());
			out.add(m);
		}
		return out;
	}

	/**
	 * The fingerprint of a receipt's content: SHA-256 (hex) over a fixed, line-by-line text of what the receipt says (not over the
	 * stored JSON, whose key order the database normalizes), so it can be recomputed from the stored row at any time.
	 */
	static String contentHash(UUID schoolId, String number, UUID studentId, ReceiptMethod method, UUID paymentId,
			UUID manualPaymentId, long amountMinor, String currencyCode, List<ReceiptLine> lines, Instant issuedAt) {
		StringBuilder text = new StringBuilder("receipt.v1\n");
		text.append(schoolId).append('\n')
			.append(number).append('\n')
			.append(studentId).append('\n')
			.append(method.name()).append('\n')
			.append((paymentId != null) ? "payment:" + paymentId : "manual:" + manualPaymentId).append('\n')
			.append(amountMinor).append(' ').append(currencyCode).append('\n')
			.append(ChronoUnit.MICROS.between(Instant.EPOCH, issuedAt)).append('\n');
		for (ReceiptLine line : lines) {
			text.append(line.type().name())
				.append('|')
				.append((line.invoiceId() != null) ? line.invoiceId() : "-")
				.append('|')
				.append((line.invoiceNumber() != null) ? line.invoiceNumber() : "-")
				.append('|')
				.append((line.installmentNo() != null) ? line.installmentNo() : "-")
				.append('|')
				.append(line.amountMinor())
				.append('\n');
		}
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
