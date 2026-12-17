package com.nemaz.school.settlements;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.payments.PaymentSucceeded;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * D46 school payouts: the settlement ledger credits verified in-app payments of a school once (with the processing cost), holds them for the
 * hold period, reverses them; a school's account is sealed, masked and checked by somebody else; a payout covers exactly the available
 * uncovered entries, always needs two approvals by two different people, writes the ledger only at PAID and FAILED, and the school sees
 * its balance, payouts and statements but never who in platform finance acted.
 */
@IntegrationTest
class SchoolPayoutsTest extends SettlementTestSupport {

	@Autowired
	ApplicationEventPublisher events;

	// --- the ledger ----------------------------------------------------------------------------------

	@Test
	void aVerifiedPaymentIsCreditedOnceWithItsProcessingCostAndHeldForTheHoldPeriod() throws Exception {
		set("settlements.processing_cost_bps", 250);
		set("settlements.hold_days", 7);
		Sx s = school("Settle hold school");
		Instant now = this.clock.instant();
		UUID payment = payment(s, 10_001, now);
		this.tx.executeWithoutResult((st) -> assertThat(this.ledger.credit(payment)).isTrue());
		this.tx.executeWithoutResult((st) -> assertThat(this.ledger.credit(payment)).isFalse());
		assertThat(count("select count(*) from school_settlement_entries where payment_id = ?", payment)).isEqualTo(2);
		// 2.5 percent of 10001 is 250.025: rounded down, in the school's favour
		assertThat(sum("select amount_minor from school_settlement_entries where payment_id = ? and entry_type = 'PROCESSING_COST'", payment)).isEqualTo(-250);
		JsonNode o = overview(s);
		assertThat(o.get("enabled").asBoolean()).isTrue();
		assertThat(o.get("currencyCode").asString()).isEqualTo(s.currency());
		assertThat(o.get("pendingMinor").asLong()).isEqualTo(9_751);
		assertThat(o.get("availableMinor").asLong()).isZero();
		assertThat(o.get("payableNowMinor").asLong()).isZero();
		this.clock.advance(Duration.ofDays(7).plusMinutes(1));
		o = overview(s);
		assertThat(o.get("pendingMinor").asLong()).isZero();
		assertThat(o.get("availableMinor").asLong()).isEqualTo(9_751);
		assertThat(o.get("payableNowMinor").asLong()).isEqualTo(9_751);
		// the entries name the payment
		JsonNode entries = get(s.api() + "/entries", s.manager()).get("items");
		assertThat(entries).hasSize(2);
		assertThat(entries.findValuesAsString("paymentId")).containsOnly(payment.toString());
	}

	@Test
	void theEventCreditsAndNothingButAVerifiedSchoolPaymentEnters() throws Exception {
		Sx s = school("Settle event school");
		UUID payment = payment(s, 5_000, this.clock.instant());
		this.tx.executeWithoutResult((st) -> this.events.publishEvent(new PaymentSucceeded(payment, "TEST_CHARGE", UUID.randomUUID(), s.schoolId(),
				UUID.randomUUID(), "SIMULATED", 5_000, s.currency(), this.clock.instant())));
		await().atMost(Duration.ofSeconds(30))
			.until(() -> count("select count(*) from school_settlement_entries where payment_id = ? and entry_type = 'PAYMENT'", payment) == 1);
		// a failed payment, a mismatched one and a platform charge never enter
		UUID failed = payment(s, 700, this.clock.instant());
		this.jdbc.update("update payments set status = 'FAILED', verification_status = 'PENDING', completed_at = null where id = ?", failed);
		this.tx.executeWithoutResult((st) -> assertThat(this.ledger.credit(failed)).isFalse());
		UUID platform = payment(s, 700, this.clock.instant());
		this.jdbc.update("update payments set school_id = null where id = ?", platform);
		this.tx.executeWithoutResult((st) -> assertThat(this.ledger.credit(platform)).isFalse());
		assertThat(count("select count(*) from school_settlement_entries where payment_id in (?, ?)", failed, platform)).isZero();
		// the sweep credits a verified payment whose event was missed
		UUID missed = payment(s, 900, this.clock.instant());
		this.ledger.sweep();
		assertThat(count("select count(*) from school_settlement_entries where payment_id = ? and entry_type = 'PAYMENT'", missed)).isEqualTo(1);
	}

	@Test
	void aReversalDuringTheHoldNetsThePendingBalanceAndOneAfterAPayoutLowersTheNextPayout() throws Exception {
		set("settlements.processing_cost_bps", 100);
		Sx s = school("Settle reversal school");
		UUID pending = credited(s, 10_000, this.clock.instant());
		reversePayment(pending);
		assertThat(sum("select sum(amount_minor) from school_settlement_entries where payment_id = ?", pending)).isZero();
		assertThat(overview(s).get("pendingMinor").asLong()).isZero();
		assertThat(overview(s).get("availableMinor").asLong()).isZero();
		// a second sweep writes nothing more
		reversePayment(pending);
		assertThat(count("select count(*) from school_settlement_entries where payment_id = ?", pending)).isEqualTo(4);
		// paid out, then reversed: the available balance goes negative and nothing can be paid out
		verifiedAccount(s);
		UUID paidOut = available(s, 20_000);
		Persona f1 = finance("settle-rev-f1");
		UUID payout = uuid(createPayout(s, f1, 201), "id");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", f1, null, 200);
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", finance("settle-rev-f2"), null, 200);
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", f1, Map.of("transferReference", "BANK-REF-1"), 200);
		reversePayment(paidOut);
		assertThat(overview(s).get("availableMinor").asLong()).isEqualTo(-19_800);
		JsonNode refused = createPayout(s, f1, 409);
		assertThat(errorCode(refused)).contains("settlement.nothing_to_pay");
		// new money is first used to cover the reversal
		available(s, 30_000);
		JsonNode next = createPayout(s, f1, 201);
		assertThat(next.get("amountMinor").asLong()).isEqualTo(29_700 - 19_800);
	}

	// --- accounts ------------------------------------------------------------------------------------

	@Test
	void anAccountIsSealedMaskedReadOnceByFinanceAndCheckedBySomebodyElse() throws Exception {
		Sx s = school("Settle account school");
		JsonNode account = registerAccount(s, s.manager(), "1000 2837-4655 1234", 201);
		UUID id = uuid(account, "id");
		assertThat(account.get("accountMasked").asString()).isEqualTo("****1234");
		assertThat(account.get("status").asString()).isEqualTo("UNVERIFIED");
		assertThat(account.toString()).doesNotContain(NUMBER);
		String envelope = this.jdbc.queryForObject("select account_envelope from school_payout_accounts where id = ?", String.class, id);
		assertThat(envelope).startsWith("v1.t1.").doesNotContain(NUMBER);
		// the other finance manager is told, the one who registered it is not
		assertThat(count("select count(*) from notifications where user_id = ? and type_code = 'SCHOOL_PAYOUT_ACCOUNT_CHANGED'", s.manager2().userId()))
			.isEqualTo(1);
		assertThat(count("select count(*) from notifications where user_id = ? and type_code = 'SCHOOL_PAYOUT_ACCOUNT_CHANGED'", s.manager().userId()))
			.isZero();
		// the same number again is refused
		registerAccount(s, s.manager2(), NUMBER, 409);
		// platform finance reads it in full, without caching
		Persona f1 = finance("settle-acc-f1");
		MvcResult read = this.mvc.perform(MockMvcRequestBuilders.get(PLATFORM + "/accounts/" + id + "/number").with(f1.bearer())).andReturn();
		assertThat(read.getResponse().getStatus()).isEqualTo(200);
		assertThat(read.getResponse().getHeader("Cache-Control")).contains("no-store");
		assertThat(this.json.readTree(read.getResponse().getContentAsString()).get("accountNumber").asString()).isEqualTo(NUMBER);
		// somebody who registered an account never checks it (a platform administrator holds school.fees.manage too)
		Sx t = school("Settle own account school");
		Persona both = finance("settle-acc-both");
		UUID own = uuid(registerAccount(t, both, "55554444333322", 201), "id");
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/accounts/" + own + "/verify", both, null, 409))).contains("settlement.account_own");
		call(HttpMethod.GET, PLATFORM + "/accounts/" + own + "/number", both, null, 409);
		// verified, it is not read in full any more; the school is told
		call(HttpMethod.POST, PLATFORM + "/accounts/" + id + "/verify", f1, null, 200);
		assertThat(errorCode(call(HttpMethod.GET, PLATFORM + "/accounts/" + id + "/number", f1, null, 409))).contains("settlement.account_decided");
		await().atMost(Duration.ofSeconds(10)).until(() -> count(
				"select count(*) from notifications where user_id = ? and type_code = 'SCHOOL_PAYOUT_ACCOUNT_VERIFIED'", s.manager().userId()) == 1);
		// a change needs the check again
		JsonNode changed = registerAccount(s, s.manager2(), "99998888777766", 201);
		assertThat(changed.get("status").asString()).isEqualTo("UNVERIFIED");
		assertThat(this.jdbc.queryForObject("select account_envelope is null and holder_name is null and replaced_at is not null from school_payout_accounts where id = ?",
				Boolean.class, id)).isTrue();
		assertThat(overview(s).get("account").get("accountMasked").asString()).isEqualTo("****7766");
	}

	// --- payouts -------------------------------------------------------------------------------------

	@Test
	void aPayoutCoversTheAvailableEntriesNeedsTwoPeopleWhateverTheAmountAndWritesTheLedgerOnlyWhenMoneyMoved() throws Exception {
		Sx s = school("Settle payout school");
		verifiedAccount(s);
		UUID a = available(s, 8_000);
		UUID b = available(s, 7_000);
		credited(s, 3_000, this.clock.instant());
		Persona f1 = finance("settle-pay-f1");
		Persona f2 = finance("settle-pay-f2");
		Persona f3 = finance("settle-pay-f3");
		JsonNode created = createPayout(s, f1, 201);
		UUID payout = uuid(created, "id");
		assertThat(created.get("amountMinor").asLong()).isEqualTo(15_000);
		assertThat(created.get("lineCount").asInt()).isEqualTo(2);
		assertThat(created.get("status").asString()).isEqualTo("CREATED");
		// one open payout per school
		assertThat(errorCode(createPayout(s, f2, 409))).contains("settlement.payout_open_exists");
		// the statement names the payments
		JsonNode lines = get(s.api() + "/" + payout + "/lines", s.manager()).get("items");
		assertThat(lines.findValuesAsString("paymentId")).containsExactlyInAnyOrder(a.toString(), b.toString());
		// two approvals whatever the amount: no second approval before the first, and the first never makes it APPROVED
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", f2, null, 409)))
			.contains("settlement.payout_invalid_state");
		JsonNode first = call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", f2, null, 200);
		assertThat(first.get("status").asString()).isEqualTo("UNDER_REVIEW");
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", f3, null, 409)))
			.contains("settlement.payout_invalid_state");
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", f2, Map.of("transferReference", "EARLY-1"), 409)))
			.contains("settlement.payout_invalid_state");
		// the second approver is neither the first approver nor the creator
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", f2, null, 409)))
			.contains("settlement.payout_second_person");
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", f1, null, 409)))
			.contains("settlement.payout_second_person");
		JsonNode second = call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", f3, null, 200);
		assertThat(second.get("status").asString()).isEqualTo("APPROVED");
		assertThat(second.get("approvedBy").asString()).isEqualTo(f2.userId().toString());
		assertThat(second.get("secondApprovedBy").asString()).isEqualTo(f3.userId().toString());
		assertThat(count("select count(*) from school_settlement_entries where payout_id = ?", payout)).isZero();
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", f2, Map.of("transferReference", "x\u0000"), 400);
		JsonNode paid = call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", f2, Map.of("transferReference", "CBE-2026-000123"), 200);
		assertThat(paid.get("status").asString()).isEqualTo("PAID");
		assertThat(sum("select amount_minor from school_settlement_entries where payout_id = ? and entry_type = 'PAYOUT'", payout)).isEqualTo(-15_000);
		JsonNode o = overview(s);
		assertThat(o.get("availableMinor").asLong()).isZero();
		assertThat(o.get("pendingMinor").asLong()).isEqualTo(3_000);
		assertThat(o.get("paidOutMinor").asLong()).isEqualTo(15_000);
		assertThat(o.path("openPayoutId").isMissingNode() || o.path("openPayoutId").isNull()).isTrue();
		// the finance people of the school are told, generically
		await().atMost(Duration.ofSeconds(10)).until(() -> count(
				"select count(*) from notifications where user_id = ? and type_code = 'SCHOOL_PAYOUT_PAID'", s.manager().userId()) == 1);
		// the school sees its payout without who in platform finance acted
		JsonNode mine = get(s.api() + "/" + payout, s.manager());
		assertThat(mine.get("transferReference").asString()).isEqualTo("CBE-2026-000123");
		for (String field : List.of("createdBy", "approvedBy", "secondApprovedBy", "paidBy", "availableMinor")) {
			assertThat(mine.path(field).isMissingNode() || mine.path(field).isNull()).as(field).isTrue();
		}
		// the transfer came back to a wrong account: the money is owed again and the account must be checked again
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/failed", f1, Map.of("reasonCode", "WRONG_ACCOUNT"), 200);
		assertThat(overview(s).get("availableMinor").asLong()).isEqualTo(15_000);
		assertThat(overview(s).get("payableNowMinor").asLong()).isEqualTo(15_000);
		assertThat(overview(s).get("account").get("status").asString()).isEqualTo("UNVERIFIED");
		assertThat(errorCode(createPayout(s, f1, 409))).contains("settlement.account_unverified");
		// the database refuses a second PAID
		assertThat(count("select count(*) from school_settlement_entries where payout_id = ?", payout)).isEqualTo(2);
	}

	@Test
	void anApprovedPayoutIsRejectedOnlyAsNotTransferredAndAReversalBeforeTheApprovalBlocksIt() throws Exception {
		Sx s = school("Settle reject school");
		verifiedAccount(s);
		UUID a = available(s, 10_000);
		available(s, 2_000);
		Persona f1 = finance("settle-rej-f1");
		UUID payout = uuid(createPayout(s, f1, 201), "id");
		// a reversal of a covered payment after the payout was prepared: the approval sees the money gone
		reversePayment(a);
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", f1, null, 409)))
			.contains("settlement.payout_exceeds_balance");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/reject", f1, Map.of("reasonCode", "BALANCE_CHANGED"), 200);
		assertThat(count("select count(*) from school_payout_lines where payout_id = ? and released_at is null", payout)).isZero();
		// the next payout covers the released entries and the reversal
		JsonNode next = createPayout(s, f1, 201);
		assertThat(next.get("amountMinor").asLong()).isEqualTo(2_000);
		UUID second = uuid(next, "id");
		// the creator may give the first approval; then somebody else gives the second (two people)
		call(HttpMethod.POST, PLATFORM + "/payouts/" + second + "/approve", f1, null, 200);
		call(HttpMethod.POST, PLATFORM + "/payouts/" + second + "/second-approve", finance("settle-rej-f2"), null, 200);
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + second + "/reject", f1, Map.of("reasonCode", "OTHER"), 400)))
			.contains("settlement.payout_reject_reason_invalid");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + second + "/reject", f1, Map.of("reasonCode", "NOT_TRANSFERRED"), 200);
		// nobody notifies the school of a rejection
		assertThat(count("select count(*) from notifications where user_id = ? and type_code like 'SCHOOL_PAYOUT_%' and type_code not like '%ACCOUNT%'",
				s.manager().userId())).isZero();
	}

	@Test
	void nobodyActsOnAPayoutToAnAccountTheyRegistered() throws Exception {
		Sx s = school("Settle own payout school");
		Persona both = finance("settle-own-both");
		UUID account = uuid(registerAccount(s, both, "12341234123412", 201), "id");
		call(HttpMethod.POST, PLATFORM + "/accounts/" + account + "/verify", finance("settle-own-verifier"), null, 200);
		available(s, 4_000);
		assertThat(errorCode(createPayout(s, both, 409))).contains("settlement.payout_own");
		UUID payout = uuid(createPayout(s, finance("settle-own-f1"), 201), "id");
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", both, null, 409))).contains("settlement.payout_own");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", finance("settle-own-f2"), null, 200);
		assertThat(errorCode(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", both, null, 409)))
			.contains("settlement.payout_own");
	}

	@Test
	void whileSwitchedOffTheSchoolSeesNothingAndNoPayoutStarts() throws Exception {
		Sx s = school("Settle off school");
		available(s, 4_000);
		set("settlements.enabled", false);
		JsonNode o = overview(s);
		assertThat(o.get("enabled").asBoolean()).isFalse();
		assertThat(o.path("availableMinor").isMissingNode() || o.path("availableMinor").isNull()).isTrue();
		assertThat(errorCode(call(HttpMethod.GET, s.api() + "/entries", s.manager(), null, 403))).contains("settlement.disabled");
		assertThat(errorCode(registerAccount(s, s.manager(), NUMBER, 403))).contains("settlement.disabled");
		assertThat(errorCode(createPayout(s, finance("settle-off-f1"), 403))).contains("settlement.disabled");
		// the ledger is kept whatever the switch says
		assertThat(count("select count(*) from school_settlement_entries where school_id = ?", s.schoolId())).isEqualTo(1);
		// only platform finance changes the settings, also through the generic settings API (a country administrator, a settings manager)
		String country = this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, s.schoolId()).trim();
		Persona countryAdmin = this.personas.get(com.nemaz.school.support.Personas.Name.COUNTRY_ADMIN_ET);
		assertThat(errorCode(call(HttpMethod.PUT, "/api/v1/platform/settings", countryAdmin,
				Map.of("key", "settlements.enabled", "scope", Map.of("type", "COUNTRY", "countryCode", country), "value", true), 403)))
			.contains("settlement.finance_required");
		Persona settingsOnly = this.personas.withPlatformPermissions("platform.settings.manage");
		assertThat(errorCode(call(HttpMethod.PUT, "/api/v1/platform/settings", settingsOnly,
				Map.of("key", "settlements.hold_days", "scope", Map.of("type", "PLATFORM"), "value", 0), 403)))
			.contains("settlement.finance_required");
	}

	@Test
	void theStatementCsvAndTheBalancesExportAreAuditedWithoutAmounts() throws Exception {
		Sx s = school("Settle csv school");
		verifiedAccount(s);
		available(s, 12_345);
		Persona f1 = finance("settle-csv-f1");
		UUID payout = uuid(createPayout(s, f1, 201), "id");
		MvcResult csv = this.mvc.perform(MockMvcRequestBuilders.get(s.api() + "/" + payout + "/statement.csv").with(s.manager().bearer())).andReturn();
		assertThat(csv.getResponse().getStatus()).isEqualTo(200);
		assertThat(csv.getResponse().getHeader("Cache-Control")).contains("no-store");
		String text = csv.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		assertThat(text).contains("123.45");
		MvcResult balances = this.mvc.perform(MockMvcRequestBuilders.get(PLATFORM + "/balances.csv").with(f1.bearer())).andReturn();
		assertThat(balances.getResponse().getStatus()).isEqualTo(200);
		JsonNode page = get(PLATFORM + "/balances?schoolId=" + s.schoolId(), f1);
		assertThat(page.get("items").get(0).get("inOpenPayoutMinor").asLong()).isEqualTo(12_345);
		List<String> metadata = this.jdbc.queryForList(
				"select coalesce(metadata::text, '') from audit_logs where action in ('settlements.statement.export', 'settlements.balances.export', 'settlements.payout.create') and actor_user_id in (?, ?)",
				String.class, s.manager().userId(), f1.userId());
		assertThat(metadata).hasSizeGreaterThanOrEqualTo(3);
		assertThat(String.join("|", metadata)).doesNotContain("12345").doesNotContain("123.45");
	}

}
