package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;

/**
 * M49 payouts (docs/Tutor_Marketplace.md 4.6, 5, 6.5; D60): payout methods are data, accounts are sealed and masked and checked by a
 * finance person who is not the tutor, requests stay within the available balance (the ledger less open requests), one at a time, need
 * a verified account, a second different approver above the threshold, nobody acts on their own payout, PAID and FAILED write the ledger
 * once, and the account number never leaves its sealed column except in finance's audited read.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PayoutsTest extends BookingTestSupport {

	static final String TUTOR_WALLET = "/api/v1/tutoring/wallet";

	static final String METHOD = "M49_TEST_BANK";

	/** An account number that must never appear in a log, an audit row, an event, a notification or an answer but the audited read. */
	static final String NUMBER = "9988776655443322";

	@org.springframework.beans.factory.annotation.Autowired
	List<com.nemaz.school.governance.PersonalDataHook> hooks;

	@BeforeEach
	void method() {
		this.jdbc.update("""
				insert into tutor_payout_methods (code, country_code, kind, name, account_pattern) values (?, ?, 'BANK', 'Test bank', '^[0-9]{10,16}$')
				on conflict (code) do update set is_enabled = true""", METHOD, COUNTRY);
	}

	@AfterEach
	void wipePayouts() {
		for (String key : List.of("tutoring.payout_min_minor", "tutoring.payout_second_approval_minor")) {
			for (SettingScope scope : List.of(SettingScope.platform(), SettingScope.country(COUNTRY))) {
				try {
					this.settings.clear(key, scope, this.personas.platformAdmin().userId());
				}
				catch (com.nemaz.school.common.error.ApiException ex) {
					// nothing to clear
				}
			}
		}
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("delete from tutor_wallet_entries");
			this.jdbc.update("delete from tutor_payout_requests");
			this.jdbc.update("delete from tutor_payout_accounts");
			this.jdbc.update("delete from tutor_payout_methods where code like 'M49_%'");
		});
	}

	// --- helpers -------------------------------------------------------------------------------------

	/** Released earnings of {@code amount} for the tutor (an anchor booking and its EARNING_PENDING and EARNING_RELEASED rows). */
	UUID released(Tutor tutor, long amount) {
		UUID booking = Ids.newId();
		Instant start = Instant.parse("2026-01-05T10:00:00Z").plusSeconds(count("select count(*) from tutoring_bookings") * 7200L);
		this.jdbc.update("""
				insert into tutoring_bookings (id, tutor_id, media_format, starts_at, ends_at, time_zone, buffer_minutes, duration_minutes, price_minor,
				                               currency_code, country_code, status, hold_expires_at)
				values (?, ?, 'VIDEO', ?, ?, 'UTC', 0, 60, ?, 'ETB', ?, 'HELD', ?)""", booking, tutor.id(), Timestamp.from(start),
				Timestamp.from(start.plusSeconds(3600)), amount, COUNTRY, Timestamp.from(start.minusSeconds(60)));
		this.jdbc.update("""
				insert into tutor_wallet_entries (tutor_id, booking_id, entry_type, amount_minor, currency_code, created_at)
				values (?, ?, 'EARNING_PENDING', ?, 'ETB', now()), (?, ?, 'EARNING_RELEASED', ?, 'ETB', now())""", tutor.id(), booking, amount, tutor.id(),
				booking, amount);
		return booking;
	}

	/** A refund after release of the anchor booking: the earning taken back from the available balance. */
	void reversed(Tutor tutor, UUID booking, long amount) {
		this.jdbc.update("""
				insert into tutor_wallet_entries (tutor_id, booking_id, entry_type, amount_minor, currency_code, from_released, created_at)
				values (?, ?, 'REVERSAL', ?, 'ETB', true, now())""", tutor.id(), booking, amount);
	}

	UUID account(Tutor tutor, String number) throws Exception {
		return id(call(HttpMethod.POST, TUTOR_WALLET + "/payout-accounts", tutor.persona(),
				map("methodCode", METHOD, "holderName", "Abebe Tutor", "accountNumber", number), 201));
	}

	UUID verifiedAccount(Tutor tutor) throws Exception {
		UUID account = account(tutor, NUMBER);
		call(HttpMethod.POST, PLATFORM + "/payout-accounts/" + account + "/verify", admin("verifier"), null, 200);
		return account;
	}

	JsonNode request(Tutor tutor, UUID account, long amount, int status) throws Exception {
		return call(HttpMethod.POST, TUTOR_WALLET + "/payouts", tutor.persona(), map("accountId", account, "amountMinor", amount, "currencyCode", "ETB"), status);
	}

	long available(Tutor tutor) throws Exception {
		JsonNode wallet = call(HttpMethod.GET, "/api/v1/tutoring/wallet", tutor.persona(), null, 200);
		for (JsonNode b : wallet.get("balances")) {
			if ("ETB".equals(b.get("currencyCode").asString())) {
				return b.get("availableMinor").asLong();
			}
		}
		return 0;
	}

	/** A tutor profile in the directory for an existing person (a finance person who is also a tutor). */
	Tutor tutorOf(Persona person) {
		this.jdbc.update("""
				insert into tutor_profiles (user_id, country_code, headline, bio, adult_confirmed_at, verification_status, verified_at, listing_status, listing_content_rev)
				values (?, ?, 'Maths', 'Maths lessons', now(), 'VERIFIED', now(), 'LISTED', 1)""", person.userId(), COUNTRY);
		return new Tutor(person, null);
	}

	// --- accounts --------------------------------------------------------------------------------------

	@Test
	void anAccountIsSealedMaskedAndCheckedByAnotherFinancePerson(CapturedOutput output) throws Exception {
		// only what this test makes the application write (a failed test elsewhere prints its own requests)
		int mark = output.getAll().length();
		Tutor tutor = tutor("payout-account-tutor");
		JsonNode methods = call(HttpMethod.GET, TUTOR_WALLET + "/payout-methods", tutor.persona(), null, 200);
		assertThat(methods.toString()).contains("\"" + METHOD + "\"");
		// a number the method's pattern refuses, an unknown method
		assertThat(code(call(HttpMethod.POST, TUTOR_WALLET + "/payout-accounts", tutor.persona(),
				map("methodCode", METHOD, "holderName", "Abebe", "accountNumber", "12-34"), 400))).isEqualTo("tutoring.payout_account_number_invalid");
		assertThat(code(call(HttpMethod.POST, TUTOR_WALLET + "/payout-accounts", tutor.persona(),
				map("methodCode", "M49_NONE", "holderName", "Abebe", "accountNumber", NUMBER), 400))).isEqualTo("tutoring.payout_method_invalid");
		// spaces and dashes are removed; the answer is masked
		JsonNode added = call(HttpMethod.POST, TUTOR_WALLET + "/payout-accounts", tutor.persona(),
				map("methodCode", METHOD, "holderName", "Abebe Tutor", "accountNumber", "9988 7766-5544 3322"), 201);
		UUID account = id(added);
		assertThat(added.get("accountMasked").asString()).isEqualTo("****3322");
		assertThat(added.get("status").asString()).isEqualTo("UNVERIFIED");
		assertThat(added.toString()).doesNotContain(NUMBER);
		// stored sealed: the column never holds the number in the clear
		String envelope = this.jdbc.queryForObject("select account_envelope from tutor_payout_accounts where id = ?", String.class, account);
		assertThat(envelope).startsWith("v1.").doesNotContain(NUMBER);
		// the same number again is refused; a list shows it masked
		assertThat(code(call(HttpMethod.POST, TUTOR_WALLET + "/payout-accounts", tutor.persona(),
				map("methodCode", METHOD, "holderName", "Abebe Tutor", "accountNumber", NUMBER), 409))).isEqualTo("tutoring.payout_account_exists");
		assertThat(call(HttpMethod.GET, TUTOR_WALLET + "/payout-accounts", tutor.persona(), null, 200).toString()).doesNotContain(NUMBER);
		// finance reads the number (no-store, audited); the tutor cannot; nobody verifies their own account
		Persona finance = admin("payout-finance");
		var reveal = perform(HttpMethod.GET, PLATFORM + "/payout-accounts/" + account + "/number", finance, null).andReturn().getResponse();
		assertThat(reveal.getStatus()).isEqualTo(200);
		assertThat(reveal.getHeader("Cache-Control")).contains("no-store");
		assertThat(this.json.readTree(reveal.getContentAsString()).get("accountNumber").asString()).isEqualTo(NUMBER);
		assertThat(count("select count(*) from audit_logs where action = 'tutoring.payout_account.number_read' and target_id = ?", account)).isEqualTo(1);
		call(HttpMethod.GET, PLATFORM + "/payout-accounts/" + account + "/number", tutor.persona(), null, 403);
		Persona tutorWhoIsFinance = this.personas.withRole("payout-self-finance", "PLATFORM_ADMIN", AccessScope.platform());
		Tutor selfTutor = tutorOf(tutorWhoIsFinance);
		UUID own = account(selfTutor, "1234567890");
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payout-accounts/" + own + "/verify", tutorWhoIsFinance, null, 409))).isEqualTo("tutoring.payout_own");
		assertThat(code(call(HttpMethod.GET, PLATFORM + "/payout-accounts/" + own + "/number", tutorWhoIsFinance, null, 409))).isEqualTo("tutoring.payout_own");
		// verified: the number is no longer readable; the tutor is told (generic)
		call(HttpMethod.POST, PLATFORM + "/payout-accounts/" + account + "/verify", finance, null, 200);
		assertThat(code(call(HttpMethod.GET, PLATFORM + "/payout-accounts/" + account + "/number", finance, null, 409))).isEqualTo("tutoring.payout_account_decided");
		assertThat(notices(tutor.id(), "TUTORING_PAYOUT_ACCOUNT_VERIFIED")).isEqualTo(1);
		// at most three live accounts
		account(tutor, "1111111111");
		account(tutor, "2222222222");
		assertThat(code(call(HttpMethod.POST, TUTOR_WALLET + "/payout-accounts", tutor.persona(),
				map("methodCode", METHOD, "holderName", "Abebe Tutor", "accountNumber", "3333333333"), 409))).isEqualTo("tutoring.payout_account_limit");
		// removing erases the name and the sealed number and keeps the last four
		call(HttpMethod.DELETE, TUTOR_WALLET + "/payout-accounts/" + account, tutor.persona(), null, 204);
		assertThat(this.jdbc.queryForObject(
				"select account_envelope is null and holder_name is null and account_last4 = '3322' from tutor_payout_accounts where id = ?", Boolean.class, account))
			.isTrue();
		// canary: the number is nowhere but its sealed column
		assertThat(String.join("\n", this.jdbc.queryForList(
				"select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where action like 'tutoring.payout%'", String.class)))
			.doesNotContain(NUMBER, "3322");
		assertThat(String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class))).doesNotContain(NUMBER);
		assertThat(String.join("\n", this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where user_id = ?", String.class, tutor.id())))
			.doesNotContain(NUMBER, "3322");
		assertThat(String.join("\n", this.jdbc.queryForList("select coalesce(response_body::text, '') from idempotency_keys where user_id = ?", String.class,
				tutor.id()))).doesNotContain(NUMBER);
		assertThat(output.getAll().substring(mark)).doesNotContain(NUMBER);
	}

	// --- requests --------------------------------------------------------------------------------------

	@Test
	void aRequestStaysWithinTheBalanceAndGoesThroughTheStates() throws Exception {
		set("tutoring.payout_min_minor", 1_000);
		set("tutoring.payout_second_approval_minor", 1_000_000);
		Tutor tutor = tutor("payout-flow-tutor");
		released(tutor, 30_000);
		UUID unverified = account(tutor, "5555555555");
		assertThat(code(request(tutor, unverified, 10_000, 409))).isEqualTo("tutoring.payout_account_unverified");
		UUID account = verifiedAccount(tutor);
		assertThat(code(request(tutor, account, 500, 422))).isEqualTo("tutoring.payout_below_minimum");
		assertThat(code(request(tutor, account, 30_001, 409))).isEqualTo("tutoring.payout_exceeds_balance");
		JsonNode asked = request(tutor, account, 20_000, 201);
		UUID payout = id(asked);
		assertThat(asked.get("status").asString()).isEqualTo("REQUESTED");
		assertThat(asked.get("secondApprovalRequired").asBoolean()).isFalse();
		// one open request at a time
		assertThat(code(request(tutor, account, 5_000, 409))).isEqualTo("tutoring.payout_open_exists");
		// the account of an open payout cannot be removed
		assertThat(code(call(HttpMethod.DELETE, TUTOR_WALLET + "/payout-accounts/" + account, tutor.persona(), null, 409))).isEqualTo("tutoring.payout_account_in_use");
		// nothing in the ledger until PAID
		assertThat(available(tutor)).isEqualTo(30_000);
		Persona finance = admin("payout-flow-finance");
		JsonNode queued = call(HttpMethod.GET, PLATFORM + "/payouts?status=REQUESTED&tutorId=" + tutor.id(), finance, null, 200);
		assertThat(queued.get("items").get(0).get("availableMinor").asLong()).isEqualTo(30_000);
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", finance, map("transferReference", "TRX-1"), 409)))
			.isEqualTo("tutoring.payout_invalid_state");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/review", finance, null, 200);
		JsonNode approved = call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", finance, null, 200);
		assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", finance, map("transferReference", "TRX<42>"), 400)))
			.isEqualTo("tutoring.payout_reference_invalid");
		JsonNode paid = call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", finance, map("transferReference", "TRX-42"), 200);
		assertThat(paid.get("status").asString()).isEqualTo("PAID");
		assertThat(paid.get("transferReference").asString()).isEqualTo("TRX-42");
		assertThat(available(tutor)).isEqualTo(10_000);
		assertThat(count("select count(*) from tutor_wallet_entries where payout_request_id = ? and entry_type = 'PAYOUT' and amount_minor = 20000", payout)).isEqualTo(1);
		assertThat(notices(tutor.id(), "TUTORING_PAYOUT_PAID")).isEqualTo(1);
		// the transfer came back: the amount is available again, once
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/failed", finance, map("reasonCode", "RETURNED_BY_BANK"), 200);
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/failed", finance, map("reasonCode", "OTHER"), 409)))
			.isEqualTo("tutoring.payout_invalid_state");
		assertThat(available(tutor)).isEqualTo(30_000);
		// a rejected request releases the amount; the database refuses a move the state machine does not allow
		UUID second = id(request(tutor, account, 30_000, 201));
		call(HttpMethod.POST, PLATFORM + "/payouts/" + second + "/reject", finance, map("reasonCode", "UNDER_INVESTIGATION"), 200);
		assertThat(notices(tutor.id(), "TUTORING_PAYOUT_REJECTED")).isEqualTo(1);
		assertThat(available(tutor)).isEqualTo(30_000);
		assertThatThrownBy(() -> this.jdbc.update("update tutor_payout_requests set status = 'APPROVED' where id = ?", second))
			.isInstanceOf(DataAccessException.class);
		// the tutor sees their own requests only
		assertThat(call(HttpMethod.GET, TUTOR_WALLET + "/payouts", tutor.persona(), null, 200).get("items")).hasSize(2);
		call(HttpMethod.GET, TUTOR_WALLET + "/payouts/" + second, tutor("payout-other-tutor").persona(), null, 404);
		// the audit rows carry the amount, never the account or the reference
		assertThat(String.join("\n", this.jdbc.queryForList("select coalesce(metadata::text, '') from audit_logs where target_id = ?", String.class, payout)))
			.contains("20000")
			.doesNotContain("TRX-42", NUMBER);
	}

	@Test
	void aTutorWithdrawsOnlyTheirOwnRequestWhileItIsRequested() throws Exception {
		set("tutoring.payout_min_minor", 100);
		Tutor tutor = tutor("payout-withdraw-tutor");
		released(tutor, 30_000);
		UUID account = verifiedAccount(tutor);
		UUID payout = id(request(tutor, account, 30_000, 201));
		Tutor other = tutor("payout-withdraw-other");
		Persona finance = admin("payout-withdraw-finance");
		String path = TUTOR_WALLET + "/payouts/" + payout + "/withdraw";
		// the terms: the country's currency, the minimum, and what may be asked for (the ledger less an open request)
		JsonNode terms = call(HttpMethod.GET, TUTOR_WALLET + "/payout-terms", tutor.persona(), null, 200);
		assertThat(terms.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(terms.get("minimumMinor").asLong()).isEqualTo(100);
		assertThat(terms.get("availableMinor").asLong()).isZero();
		call(HttpMethod.GET, TUTOR_WALLET + "/payout-terms", admin("payout-terms-finance"), null, 404);
		// another tutor, a finance person who is no tutor and an unknown id meet "nothing here"
		assertThat(code(call(HttpMethod.POST, path, other.persona(), null, 404))).isEqualTo("tutoring.payout_not_found");
		assertThat(code(call(HttpMethod.POST, path, finance, null, 404))).isEqualTo("tutor.profile_not_found");
		call(HttpMethod.POST, TUTOR_WALLET + "/payouts/" + Ids.newId() + "/withdraw", tutor.persona(), null, 404);
		assertThat(this.jdbc.queryForObject("select status from tutor_payout_requests where id = ?", String.class, payout)).isEqualTo("REQUESTED");
		// the amount is held by the open request: another one is refused until it is withdrawn
		assertThat(code(request(tutor, account, 100, 409))).isEqualTo("tutoring.payout_open_exists");
		int entries = count("select count(*) from tutor_wallet_entries where tutor_id = ?", tutor.id());
		JsonNode withdrawn = call(HttpMethod.POST, path, tutor.persona(), null, 200);
		assertThat(withdrawn.get("status").asString()).isEqualTo("WITHDRAWN");
		assertThat(withdrawn.get("withdrawnAt").asString()).isNotBlank();
		// a repeat (the first answer may have been lost) answers the same request, writes nothing more
		assertThat(call(HttpMethod.POST, path, tutor.persona(), null, 200).get("status").asString()).isEqualTo("WITHDRAWN");
		assertThat(count("select count(*) from audit_logs where action = 'tutoring.payout.withdraw' and target_id = ?", payout)).isEqualTo(1);
		// no ledger effect, nobody is notified (the tutor acted), the money is available at once
		assertThat(count("select count(*) from tutor_wallet_entries where tutor_id = ?", tutor.id())).isEqualTo(entries);
		assertThat(count("select count(*) from notifications where user_id = ? and type_code in ('TUTORING_PAYOUT_PAID', 'TUTORING_PAYOUT_REJECTED', 'TUTORING_PAYOUT_FAILED')", tutor.id())).isZero();
		assertThat(available(tutor)).isEqualTo(30_000);
		assertThat(call(HttpMethod.GET, PLATFORM + "/payouts?status=WITHDRAWN&tutorId=" + tutor.id(), finance, null, 200).get("items")).hasSize(1);
		// finance can do nothing with a withdrawn request
		for (String step : List.of("review", "approve")) {
			assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/" + step, finance, null, 409))).isEqualTo("tutoring.payout_invalid_state");
		}
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/reject", finance, map("reasonCode", "OTHER"), 409)))
			.isEqualTo("tutoring.payout_invalid_state");
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", finance, map("transferReference", "TRX-W"), 409)))
			.isEqualTo("tutoring.payout_invalid_state");
		// the account is no longer held, and a new request can be made at once
		UUID again = id(request(tutor, account, 30_000, 201));
		// once finance has taken a request in, the tutor cannot withdraw it (UNDER_REVIEW, APPROVED, PAID, REJECTED)
		call(HttpMethod.POST, PLATFORM + "/payouts/" + again + "/review", finance, null, 200);
		String second = TUTOR_WALLET + "/payouts/" + again + "/withdraw";
		assertThat(code(call(HttpMethod.POST, second, tutor.persona(), null, 409))).isEqualTo("tutoring.payout_invalid_state");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + again + "/approve", finance, null, 200);
		assertThat(code(call(HttpMethod.POST, second, tutor.persona(), null, 409))).isEqualTo("tutoring.payout_invalid_state");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + again + "/paid", finance, map("transferReference", "TRX-W2"), 200);
		assertThat(code(call(HttpMethod.POST, second, tutor.persona(), null, 409))).isEqualTo("tutoring.payout_invalid_state");
		// the database refuses every other way into the state and a withdrawn row that finance touched
		assertThatThrownBy(() -> this.jdbc.update("update tutor_payout_requests set status = 'WITHDRAWN', withdrawn_at = now() where id = ?", again))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> this.jdbc.update("update tutor_payout_requests set status = 'REQUESTED' where id = ?", payout))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> this.jdbc.update("update tutor_payout_requests set withdrawn_at = null where id = ?", payout))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> this.jdbc.update("update tutor_payout_requests set withdrawn_at = now() + interval '1 hour' where id = ?", payout))
			.isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> this.jdbc.update("update tutor_payout_requests set transfer_reference = 'X-1' where id = ?", payout))
			.isInstanceOf(DataAccessException.class);
	}

	@Test
	void aLargePayoutNeedsASecondDifferentApproverAndNobodyActsOnTheirOwn() throws Exception {
		set("tutoring.payout_min_minor", 100);
		set("tutoring.payout_second_approval_minor", 10_000);
		Tutor tutor = tutor("payout-two-tutor");
		released(tutor, 50_000);
		UUID account = verifiedAccount(tutor);
		UUID payout = id(request(tutor, account, 20_000, 201));
		Persona first = admin("payout-first");
		Persona second = admin("payout-second");
		// a second approval before the first is refused; the first leaves it UNDER_REVIEW
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", first, null, 409))).isEqualTo("tutoring.payout_invalid_state");
		// the tutor learns that a second approval is wanted only after a first approval (asking and withdrawing must not reveal the threshold)
		assertThat(call(HttpMethod.GET, TUTOR_WALLET + "/payouts/" + payout, tutor.persona(), null, 200).get("secondApprovalRequired").asBoolean()).isFalse();
		assertThat(call(HttpMethod.GET, PLATFORM + "/payouts/" + payout, first, null, 200).get("secondApprovalRequired").asBoolean()).isTrue();
		JsonNode once = call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", first, null, 200);
		assertThat(call(HttpMethod.GET, TUTOR_WALLET + "/payouts/" + payout, tutor.persona(), null, 200).get("secondApprovalRequired").asBoolean()).isTrue();
		assertThat(once.get("status").asString()).isEqualTo("UNDER_REVIEW");
		assertThat(once.get("secondApprovalRequired").asBoolean()).isTrue();
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", second, null, 409))).isEqualTo("tutoring.payout_invalid_state");
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", first, null, 409))).isEqualTo("tutoring.payout_second_person");
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", second, map("transferReference", "TRX-2"), 409)))
			.isEqualTo("tutoring.payout_invalid_state");
		assertThat(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/second-approve", second, null, 200).get("status").asString()).isEqualTo("APPROVED");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", first, map("transferReference", "TRX-2"), 200);
		// the database backs the rule too
		assertThatThrownBy(() -> this.jdbc.update("update tutor_payout_requests set second_approved_by = approved_by where id = ?", payout))
			.isInstanceOf(DataAccessException.class);
		// a finance person who is the tutor cannot review, approve or reject their own payout
		Persona selfFinance = this.personas.withRole("payout-own-finance", "PLATFORM_ADMIN", AccessScope.platform());
		Tutor self = tutorOf(selfFinance);
		released(self, 50_000);
		UUID ownAccount = account(self, "7777777777");
		call(HttpMethod.POST, PLATFORM + "/payout-accounts/" + ownAccount + "/verify", first, null, 200);
		UUID own = id(request(self, ownAccount, 5_000, 201));
		for (String step : List.of("review", "approve")) {
			assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + own + "/" + step, selfFinance, null, 409))).isEqualTo("tutoring.payout_own");
		}
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + own + "/reject", selfFinance, map("reasonCode", "OTHER"), 409))).isEqualTo("tutoring.payout_own");
	}

	@Test
	void aTransferMadeIsAlwaysRecordableAndANegativeBalanceBlocksRequests() throws Exception {
		set("tutoring.payout_min_minor", 100);
		Tutor tutor = tutor("payout-negative-tutor");
		UUID booking = released(tutor, 10_000);
		UUID account = verifiedAccount(tutor);
		UUID payout = id(request(tutor, account, 10_000, 201));
		Persona finance = admin("payout-negative-finance");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", finance, null, 200);
		// a refund after release takes the earning back after the approval; finance may already have transferred the money
		reversed(tutor, booking, 10_000);
		// an approved payout is rejected only as "not transferred"
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/reject", finance, map("reasonCode", "BALANCE_CHANGED"), 400)))
			.isEqualTo("tutoring.payout_reject_reason_invalid");
		// the transfer was made: recording it is always allowed; the balance goes negative
		assertThat(call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", finance, map("transferReference", "TRX-3"), 200).get("status").asString())
			.isEqualTo("PAID");
		assertThat(available(tutor)).isEqualTo(-10_000);
		// a negative balance blocks requests until it is earned back
		assertThat(code(request(tutor, account, 100, 409))).isEqualTo("tutoring.payout_exceeds_balance");
		released(tutor, 10_500);
		assertThat(available(tutor)).isEqualTo(500);
		// an approved request that was not transferred is rejected with NOT_TRANSFERRED: the amount is available again
		UUID second = id(request(tutor, account, 500, 201));
		call(HttpMethod.POST, PLATFORM + "/payouts/" + second + "/approve", finance, null, 200);
		call(HttpMethod.POST, PLATFORM + "/payouts/" + second + "/reject", finance, map("reasonCode", "NOT_TRANSFERRED"), 200);
		assertThat(available(tutor)).isEqualTo(500);
		// approving still checks the balance: a reversal before the approval makes it refuse
		UUID third = id(request(tutor, account, 500, 201));
		UUID gone = released(tutor, 1);
		reversed(tutor, gone, 101);
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/payouts/" + third + "/approve", finance, null, 409))).isEqualTo("tutoring.payout_exceeds_balance");
	}

	@Test
	void payoutsAreInTheCountrysCurrencyTheTutorSeesNoStaffAndAWrongAccountIsCheckedAgain() throws Exception {
		set("tutoring.payout_min_minor", 100);
		Tutor tutor = tutor("payout-currency-tutor");
		released(tutor, 20_000);
		UUID account = verifiedAccount(tutor);
		assertThat(code(call(HttpMethod.POST, TUTOR_WALLET + "/payouts", tutor.persona(), map("accountId", account, "amountMinor", 1_000, "currencyCode", "USD"),
				422))).isEqualTo("tutoring.payout_currency_invalid");
		UUID payout = id(request(tutor, account, 10_000, 201));
		Persona finance = admin("payout-currency-finance");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/approve", finance, null, 200);
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/paid", finance, map("transferReference", "TRX-9"), 200);
		// the tutor sees states and times, never who in finance acted
		JsonNode mine = call(HttpMethod.GET, TUTOR_WALLET + "/payouts/" + payout, tutor.persona(), null, 200);
		assertThat(mine.get("status").asString()).isEqualTo("PAID");
		assertThat(absent(mine, "approvedBy")).isTrue();
		assertThat(absent(mine, "paidBy")).isTrue();
		assertThat(call(HttpMethod.GET, TUTOR_WALLET + "/payouts", tutor.persona(), null, 200).get("items").get(0).has("paidBy")).isFalse();
		assertThat(call(HttpMethod.GET, PLATFORM + "/payouts/" + payout, finance, null, 200).get("paidBy").asString()).isEqualTo(finance.userId().toString());
		// the money came back because the account was wrong: the account must be checked again
		call(HttpMethod.POST, PLATFORM + "/payouts/" + payout + "/failed", finance, map("reasonCode", "WRONG_ACCOUNT"), 200);
		assertThat(this.jdbc.queryForObject("select status from tutor_payout_accounts where id = ?", String.class, account)).isEqualTo("UNVERIFIED");
		assertThat(code(request(tutor, account, 1_000, 409))).isEqualTo("tutoring.payout_account_unverified");
	}

	@Test
	void financeCannotSaveAPatternThatBacktracksAndNumbersAreLettersAndDigits() throws Exception {
		Persona finance = admin("payout-pattern-finance");
		assertThat(code(call(HttpMethod.PUT, PLATFORM + "/payout-methods/M49_EVIL", finance,
				map("countryCode", COUNTRY, "kind", "BANK", "name", "Evil bank", "accountPattern", "^((0+)*)*1$"), 400))).isEqualTo("tutoring.payout_method_invalid");
		assertThat(code(call(HttpMethod.PUT, PLATFORM + "/payout-methods/M49_BROKEN", finance,
				map("countryCode", COUNTRY, "kind", "BANK", "name", "Broken bank", "accountPattern", "^[0-9"), 400))).isEqualTo("tutoring.payout_method_invalid");
		call(HttpMethod.PUT, PLATFORM + "/payout-methods/M49_LOOSE", finance, map("countryCode", COUNTRY, "kind", "MOBILE_WALLET", "name", "Loose wallet",
				"accountPattern", ".*"), 200);
		Tutor tutor = tutor("payout-pattern-tutor");
		// a pattern that lets anything through still never stores more than letters and digits (lower case is made upper case)
		assertThat(code(call(HttpMethod.POST, TUTOR_WALLET + "/payout-accounts", tutor.persona(),
				map("methodCode", "M49_LOOSE", "holderName", "Abebe", "accountNumber", "1234#5678"), 400))).isEqualTo("tutoring.payout_account_number_invalid");
		assertThat(call(HttpMethod.POST, TUTOR_WALLET + "/payout-accounts", tutor.persona(),
				map("methodCode", "M49_LOOSE", "holderName", "Abebe", "accountNumber", "ab12cd34"), 201).get("accountMasked").asString()).isEqualTo("****CD34");
	}

	@Test
	void anErasureLeavesAnApprovedPayoutForFinanceAndRejectsOnlyThoseNotApproved() throws Exception {
		set("tutoring.payout_min_minor", 100);
		Tutor tutor = tutor("payout-erased-tutor");
		released(tutor, 20_000);
		UUID account = verifiedAccount(tutor);
		UUID approved = id(request(tutor, account, 5_000, 201));
		Persona finance = admin("payout-erased-finance");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + approved + "/approve", finance, null, 200);
		com.nemaz.school.governance.PersonalDataHook hook = this.hooks.stream().filter((h) -> h.module().equals("tutoring")).findFirst().orElseThrow();
		this.tx.executeWithoutResult((s) -> hook.erase(new com.nemaz.school.governance.ErasureContext(Ids.newId(), tutor.id(), tutor.id(), java.util.Set.of())));
		// the approved one may have been transferred: it waits for finance, and can still be recorded
		assertThat(this.jdbc.queryForObject("select status from tutor_payout_requests where id = ?", String.class, approved)).isEqualTo("APPROVED");
		call(HttpMethod.POST, PLATFORM + "/payouts/" + approved + "/paid", finance, map("transferReference", "TRX-E"), 200);
		// the account kept only what accounting needs
		assertThat(this.jdbc.queryForObject("select holder_name is null and account_envelope is null from tutor_payout_accounts where id = ?", Boolean.class,
				account)).isTrue();
		// a request that was not approved is rejected by the system at the erasure
		Tutor other = tutor("payout-erased-other");
		released(other, 20_000);
		UUID requested = id(request(other, verifiedAccount(other), 5_000, 201));
		this.tx.executeWithoutResult((s) -> hook.erase(new com.nemaz.school.governance.ErasureContext(Ids.newId(), other.id(), other.id(), java.util.Set.of())));
		assertThat(this.jdbc.queryForObject("select status || ' ' || reject_reason_code from tutor_payout_requests where id = ?", String.class, requested))
			.isEqualTo("REJECTED ACCOUNT_ERASED");
	}

}
