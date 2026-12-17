package com.nemaz.school.settlements;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.settlements.application.SettlementModels.AccountNumberView;
import com.nemaz.school.settlements.application.SettlementModels.AccountRequest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The canary of D46: a school's account number, its holder's name, the bank's name, the transfer reference and the amounts never reach a log,
 * an audit row, an event, a notification or the idempotency store, through a whole account and payout cycle. The number exists only sealed
 * and in platform finance's audited read.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class SettlementNoLeakTest extends SettlementTestSupport {

	private static final String LEAK_NUMBER = "77331199552244";

	private static final String HOLDER = "Zebrafinch Academy Holder";

	private static final String BANK = "Quokkabank Settlement";

	private static final String REFERENCE = "XFER-WOMBAT-424242";

	@Test
	void nothingSecretLeavesItsColumn(CapturedOutput output) throws Exception {
		Sx s = school("Settle leak school");
		UUID account = uuid(call(HttpMethod.POST, s.api() + "/account", s.manager(),
				Map.of("bankName", BANK, "holderName", HOLDER, "accountNumber", LEAK_NUMBER), 201), "id");
		Persona f1 = finance("settle-leak-f1");
		call(HttpMethod.GET, PLATFORM + "/accounts/" + account + "/number", f1, null, 200);
		call(HttpMethod.POST, PLATFORM + "/accounts/" + account + "/verify", f1, null, 200);
		available(s, 987_653);
		UUID payout = uuid(this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(PLATFORM + "/payouts")
			.with(f1.bearer())
			.header("Idempotency-Key", UUID.randomUUID().toString())
			.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("schoolId", s.schoolId()))))
			.andReturn()
			.getResponse()
			.getContentAsString()
			.transform(this.json::readTree), "id");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", f1, null, 200);
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", finance("settle-leak-f2"), null, 200);
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", f1, Map.of("transferReference", REFERENCE), 200);
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/failed", f1, Map.of("reasonCode", "RETURNED_BY_BANK"), 200);
		assertThat(perform(HttpMethod.GET, s.api() + "/" + payout + "/statement.csv", s.manager(), null).andReturn().getResponse().getStatus()).isEqualTo(200);
		await().atMost(Duration.ofSeconds(10)).until(() -> count(
				"select count(*) from notifications where user_id = ? and type_code = 'SCHOOL_PAYOUT_FAILED'", s.manager().userId()) == 1);

		String audit = String.join("\n", this.jdbc.queryForList(
				"select action || ' ' || coalesce(metadata::text, '') || ' ' || coalesce(changes::text, '') from audit_logs where action like 'settlements.%' and (school_id = ? or target_id = ?)",
				String.class, s.schoolId(), account));
		assertThat(audit).contains("settlements.account.number_read").contains("settlements.payout.paid");
		String events = String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class));
		String notices = String.join("\n", this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?", String.class, s.schoolId()));
		String idempotency = String.join("\n", this.jdbc.queryForList(
				"select coalesce(response_body::text, '') from idempotency_keys where user_id in (?, ?)", String.class, f1.userId(), s.manager().userId()));
		for (String haystack : new String[] { audit, events, notices, output.getAll() }) {
			assertThat(haystack).doesNotContain(LEAK_NUMBER).doesNotContain(HOLDER).doesNotContain(BANK).doesNotContain(REFERENCE);
		}
		// the idempotency store keeps the creation's answer for 24 hours: finance's own view (the bank's name and the masked number), never more
		assertThat(idempotency).doesNotContain(LEAK_NUMBER).doesNotContain(HOLDER).doesNotContain(REFERENCE).contains("****2244");
		// amounts stay out of audit rows and notices
		assertThat(audit).doesNotContain("987653").doesNotContain("977776");
		assertThat(notices).doesNotContain("987653").doesNotContain("9876");
		// the records that carry a number redact it
		assertThat(new AccountRequest(BANK, HOLDER, LEAK_NUMBER).toString()).doesNotContain(LEAK_NUMBER).doesNotContain(HOLDER);
		assertThat(new AccountNumberView(account, HOLDER, LEAK_NUMBER).toString()).doesNotContain(LEAK_NUMBER).doesNotContain(HOLDER);
	}

}
