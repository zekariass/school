package com.nemaz.school.fees.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLine;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLineType;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptMethod;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The receipt's number and content fingerprint: fixed format, deterministic, and changed by any printed field. */
class ReceiptContentTest {

	private static final UUID SCHOOL = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

	private static final UUID STUDENT = UUID.fromString("00000000-0000-0000-0000-0000000000b1");

	private static final UUID INVOICE = UUID.fromString("00000000-0000-0000-0000-0000000000c1");

	private static final UUID PAYMENT = UUID.fromString("00000000-0000-0000-0000-0000000000d1");

	private static final Instant AT = Instant.parse("2026-12-02T08:15:30.123456Z");

	private static String hash(long amount, List<ReceiptLine> lines, Instant at) {
		return ReceiptWriter.contentHash(SCHOOL, "RCT-2026-000001", STUDENT, ReceiptMethod.ONLINE, PAYMENT, null, amount, "XXX", lines, at);
	}

	@Test
	void numbersArePaddedPerYear() {
		assertThat(ReceiptWriter.number(2026, 1)).isEqualTo("RCT-2026-000001");
		assertThat(ReceiptWriter.number(2027, 1_234_567)).isEqualTo("RCT-2027-1234567");
	}

	@Test
	void theFingerprintIsDeterministicAndCoversEveryPrintedField() {
		List<ReceiptLine> lines = List.of(new ReceiptLine(ReceiptLineType.INVOICE, INVOICE, "INV-2026-000007", 2, 700),
				new ReceiptLine(ReceiptLineType.CREDIT, null, null, null, 300));
		String base = hash(1_000, lines, AT);
		assertThat(base).matches("^[0-9a-f]{64}$").isEqualTo(hash(1_000, List.copyOf(lines), AT));
		assertThat(hash(1_001, lines, AT)).isNotEqualTo(base);
		assertThat(hash(1_000, List.of(lines.get(0), new ReceiptLine(ReceiptLineType.CREDIT, null, null, null, 301)), AT)).isNotEqualTo(base);
		assertThat(hash(1_000, List.of(new ReceiptLine(ReceiptLineType.INVOICE, INVOICE, "INV-2026-000007", 1, 700), lines.get(1)), AT))
			.isNotEqualTo(base);
		assertThat(hash(1_000, lines, AT.plusNanos(1_000))).isNotEqualTo(base);
		assertThat(ReceiptWriter.contentHash(SCHOOL, "RCT-2026-000001", STUDENT, ReceiptMethod.CASH, null, PAYMENT, 1_000, "XXX", lines, AT))
			.isNotEqualTo(base);
	}

}
