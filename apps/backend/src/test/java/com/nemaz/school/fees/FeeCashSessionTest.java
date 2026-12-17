package com.nemaz.school.fees;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Cashier sessions (M31b, D30, D37): the cashier opens with a float, their cash joins the session, they count it, the server
 * computes the difference, and a different person signs it off or sends it back. The school's cash threshold is off by default;
 * only when set does small cash inside an open session count at once.
 */
@IntegrationTest
class FeeCashSessionTest extends FeePaymentsTestSupport {

	private static final String THRESHOLD = "fees.cash.approval_threshold_minor";

	private static final String LIMIT = "fees.cash.session_at_once_limit_minor";

	@Test
	void aSessionIsOpenedCountedAndSignedOffByADifferentPerson() throws Exception {
		Px p = payments("cash-flow");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 90_000);
		Persona dual = dual(p, "cash-flow-dual");

		JsonNode opened = open(p, dual, 5_000, 201);
		UUID session = id(opened);
		assertThat(opened.get("status").asString()).isEqualTo("OPEN");
		assertThat(opened.get("currencyCode").asString()).isEqualTo(p.currency());
		assertThat(opened.get("expectedMinor").asLong()).isEqualTo(5_000);
		assertThat(open(p, dual, 0, 409).get("code").asString()).isEqualTo("fee.cash_session_open");
		assertThat(open(p, p.bursar(), -1, 400).get("code").asString()).isEqualTo("fee.cash_amount_invalid");

		// no threshold: cash joins the session and still waits for a second person, exactly as without a session
		JsonNode first = record(p, dual, abel, invoice, 20_000, null, 201);
		assertThat(first.get("status").asString()).isEqualTo("PENDING");
		assertThat(first.get("cashSessionId").asString()).isEqualTo(session.toString());
		UUID second = id(record(p, dual, abel, invoice, 10_000, null, 201));
		// a cheque, and another cashier's cash, do not join it
		JsonNode cheque = call(HttpMethod.POST, p.api() + "/manual-payments", dual,
				body("studentId", abel, "method", "CHEQUE", "amountMinor", 1_000, "receivedOn", today(p.fx()).toString()), 201);
		assertThat(cheque.has("cashSessionId")).isFalse();
		assertThat(record(p, p.bursar(), abel, invoice, 2_000, null, 201).has("cashSessionId")).isFalse();
		assertThat(items(get(p.api() + "/manual-payments?cashSessionId=" + session, p.manager()))).hasSize(2);

		// only the cashier counts, and nobody signs off an open session
		Persona otherDual = dual(p, "cash-flow-other");
		assertThat(close(p, otherDual, session, 35_000, null, 403).get("code").asString()).isEqualTo("fee.cash_session_not_yours");
		assertThat(signOff(p, p.manager(), session, Ids.newId(), 409).get("code").asString()).isEqualTo("fee.cash_session_state");
		// the difference is the server's, and needs a reason code
		assertThat(close(p, dual, session, 34_000, null, 409).get("code").asString()).isEqualTo("fee.cash_difference_reason_required");
		assertThat(status(session)).isEqualTo("OPEN");
		JsonNode closed = close(p, dual, session, 34_000, "WRONG_CHANGE", 200);
		assertThat(closed.get("status").asString()).isEqualTo("CLOSED");
		JsonNode count = closed.get("counts").get(0);
		assertThat(count.get("expectedMinor").asLong()).isEqualTo(35_000);
		assertThat(count.get("countedMinor").asLong()).isEqualTo(34_000);
		assertThat(count.get("differenceMinor").asLong()).isEqualTo(-1_000);
		assertThat(count.get("differenceReasonCode").asString()).isEqualTo("WRONG_CHANGE");
		UUID countId = id(count);
		assertThat(close(p, dual, session, 35_000, null, 409).get("code").asString()).isEqualTo("fee.cash_session_state");
		// cash recorded now belongs to no session
		assertThat(record(p, dual, abel, invoice, 500, null, 201).has("cashSessionId")).isFalse();
		assertThat(items(get(p.api() + "/cash-sessions?status=CLOSED", p.manager()))).hasSize(1);
		assertThat(items(get(p.api() + "/cash-sessions?mine=true", p.bursar()))).isEmpty();

		// the cashier never signs off their own count, whatever permissions they hold
		assertThat(signOff(p, dual, session, countId, 403).get("code").asString()).isEqualTo("fee.second_person_required");
		setting(p.schoolId(), "fees.second_approval", false);
		assertThat(signOff(p, dual, session, countId, 403).get("code").asString()).isEqualTo("fee.second_person_required");
		assertThat(statusOf(HttpMethod.POST, p.api() + "/cash-sessions/" + session + "/sign-off", p.bursar(), body("countId", countId)))
			.isEqualTo(403);
		// and not before the session's payments are decided
		assertThat(signOff(p, p.manager(), session, countId, 409).get("code").asString()).isEqualTo("fee.cash_session_pending_entries");
		verify(p, p.manager(), id(first), 200);
		verify(p, p.manager(), second, 200);
		JsonNode signed = signOff(p, p.manager(), session, countId, 200);
		assertThat(signed.get("status").asString()).isEqualTo("SIGNED_OFF");
		assertThat(signed.get("singlePerson").asBoolean()).isFalse();
		assertThat(signed.get("counts").get(0).get("decision").asString()).isEqualTo("SIGNED_OFF");
		assertThat(signed.get("counts").get(0).get("decidedBy").asString()).isEqualTo(p.manager().userId().toString());
		assertThat(signOff(p, p.manager2(), session, countId, 409).get("code").asString()).isEqualTo("fee.cash_session_state");
		assertThat(close(p, dual, session, 1, "OTHER", 409).get("code").asString()).isEqualTo("fee.cash_session_state");
		// a signed-off session lets the cashier open the next one
		open(p, dual, 0, 201);

		// the audit names ids and codes, never an amount
		List<String> audit = this.jdbc.queryForList("select action || ' ' || coalesce(metadata::text, '') from audit_logs "
				+ "where target_type = 'cash_session' and target_id = ? order by action", String.class, session);
		assertThat(audit).hasSize(3);
		assertThat(String.join(" ", audit)).contains("fees.cash_session.close", "WRONG_CHANGE", "\"flagged\": false")
			.doesNotContain("34000", "35000", "5000", "1000");

		// the database refuses what the service would never do
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update cash_sessions set opening_float_minor = 1 where id = ?", session))
			.hasMessageContaining("append-only");
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update cash_session_counts set counted_minor = 1 where id = ?", countId))
			.hasMessageContaining("append-only");
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update manual_payments set cash_session_id = null where id = ?", second))
			.hasMessageContaining("append-only");
	}

	@Test
	void aRejectedCountIsCountedAgainAndAChangedSessionCannotBeSignedOff() throws Exception {
		Px p = payments("cash-reject");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 50_000);
		UUID session = id(open(p, p.bursar(), 0, 201));
		UUID cash = id(record(p, p.bursar(), abel, invoice, 10_000, null, 201));
		UUID extra = id(record(p, p.bursar(), abel, invoice, 3_000, null, 201));
		verify(p, p.manager(), cash, 200);
		verify(p, p.manager(), extra, 200);
		UUID firstCount = id(close(p, p.bursar(), session, 13_000, null, 200).get("counts").get(0));

		voidIt(p, p.manager(), extra, "ERROR", 200);
		JsonNode changed = get(p.api() + "/cash-sessions/" + session, p.manager());
		assertThat(changed.get("changedSinceCount").asBoolean()).isTrue();
		assertThat(changed.get("expectedMinor").asLong()).isEqualTo(10_000);
		assertThat(changed.get("counts").get(0).get("expectedMinor").asLong()).isEqualTo(13_000);
		assertThat(signOff(p, p.manager(), session, firstCount, 409).get("code").asString()).isEqualTo("fee.cash_session_changed");

		JsonNode rejected = call(HttpMethod.POST, p.api() + "/cash-sessions/" + session + "/reject", p.manager(),
				body("countId", firstCount, "reasonCode", "ENTRY_WRONG"), 200);
		assertThat(rejected.get("status").asString()).isEqualTo("REJECTED");
		// while it waits for a recount, the cashier may already work in a new session
		UUID next = id(open(p, p.bursar(), 0, 201));
		assertThat(record(p, p.bursar(), abel, invoice, 100, null, 201).get("cashSessionId").asString()).isEqualTo(next.toString());

		JsonNode recounted = close(p, p.bursar(), session, 10_000, null, 200);
		assertThat(recounted.get("counts").size()).isEqualTo(2);
		assertThat(recounted.get("counts").get(0).get("rejectionCode").asString()).isEqualTo("ENTRY_WRONG");
		assertThat(recounted.get("counts").get(0).get("countedMinor").asLong()).isEqualTo(13_000);
		assertThat(recounted.get("counts").get(1).get("differenceMinor").asLong()).isZero();
		// the first count can no longer be decided: the signer must look at the new one
		assertThat(signOff(p, p.manager2(), session, firstCount, 409).get("code").asString()).isEqualTo("fee.cash_session_state");
		assertThat(signOff(p, p.manager2(), session, id(recounted.get("counts").get(1)), 200).get("status").asString())
			.isEqualTo("SIGNED_OFF");
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update cash_sessions set status = 'OPEN' where id = ?", session))
			.hasMessageContaining("append-only");

		// another school's finance manager does not find the school, and a session is not found under another school
		Px other = payments("cash-reject-other");
		assertThat(statusOf(HttpMethod.GET, p.api() + "/cash-sessions/" + session, other.manager(), null)).isEqualTo(404);
		assertThat(codeOf(HttpMethod.GET, other.api() + "/cash-sessions/" + session, other.manager(), null, 404))
			.isEqualTo("fee.cash_session_not_found");
		assertThat(codeOf(HttpMethod.POST, other.api() + "/cash-sessions/" + session + "/close", other.bursar(), body("countedMinor", 0),
				404)).isEqualTo("fee.cash_session_not_found");
	}

	@Test
	void smallCashCountsAtOnceOnlyWithAThresholdAndAnOpenSession() throws Exception {
		Px p = payments("cash-threshold");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 100_000);
		Persona mother = guardian(abel, "cash-threshold-mother");
		setting(p.schoolId(), THRESHOLD, 5_000);
		setting(p.schoolId(), LIMIT, 50_000);

		// no open session: nothing covers it, so it waits
		assertThat(record(p, p.bursar(), abel, invoice, 1_000, null, 201).get("status").asString()).isEqualTo("PENDING");
		UUID session = id(open(p, p.bursar(), 2_000, 201));
		JsonNode small = record(p, p.bursar(), abel, invoice, 4_999, null, 201);
		assertThat(small.get("status").asString()).isEqualTo("VERIFIED");
		assertThat(small.get("verificationMode").asString()).isEqualTo("CASH_SESSION");
		assertThat(small.get("singlePerson").asBoolean()).isFalse();
		assertThat(small.get("receiptId").asString()).isNotBlank();
		assertThat(allocated(invoice)).isEqualTo(4_999);
		org.awaitility.Awaitility.await().until(() -> notices(mother.userId(), "FEE_RECEIPT_ISSUED") == 1);
		// at the threshold, and anything that is not cash, still needs a second person
		JsonNode atThreshold = record(p, p.bursar(), abel, invoice, 5_000, null, 201);
		assertThat(atThreshold.get("status").asString()).isEqualTo("PENDING");
		assertThat(call(HttpMethod.POST, p.api() + "/manual-payments", p.bursar(), body("studentId", abel, "method", "BANK_DEPOSIT_SLIP",
				"amountMinor", 100, "receivedOn", today(p.fx()).toString()), 201).get("status").asString()).isEqualTo("PENDING");
		assertThat(this.jdbc.queryForObject("select metadata->>'verificationMode' from audit_logs where action = 'fees.manual_payment.verify' "
				+ "and target_id = ?", String.class, id(small))).isEqualTo("CASH_SESSION");

		// the cash book counts it as verified cash like any other
		JsonNode book = get(p.api() + "/reports/cash-book", p.manager());
		assertThat(book.get("totals").get(0).get("receivedMinor").asLong()).isEqualTo(4_999);
		assertThat(book.get("items").get(0).get("singlePerson").asBoolean()).isFalse();

		// a void of it is still a second person's, and the cashier's own session still has to be signed off by somebody else
		assertThat(get(p.api() + "/cash-sessions/" + session, p.manager()).get("acceptedAtOnceCount").asInt()).isEqualTo(1);
		UUID countId = id(close(p, p.bursar(), session, 2_000 + 4_999 + 5_000, null, 200).get("counts").get(0));
		verify(p, p.manager(), id(atThreshold), 200);
		assertThat(signOff(p, p.manager(), session, countId, 200).get("status").asString()).isEqualTo("SIGNED_OFF");
		voidIt(p, p.manager(), id(small), "ERROR", 200);
		assertThat(allocated(invoice)).isEqualTo(5_000);
		// a signed-off session whose payment was voided afterwards says so
		JsonNode after = get(p.api() + "/cash-sessions/" + session, p.manager());
		assertThat(after.get("status").asString()).isEqualTo("SIGNED_OFF");
		assertThat(after.get("changedSinceCount").asBoolean()).isTrue();

		// switched off again: as before
		setting(p.schoolId(), THRESHOLD, 0);
		open(p, p.bursar(), 0, 201);
		assertThat(record(p, p.bursar(), abel, invoice, 1, null, 201).get("status").asString()).isEqualTo("PENDING");

		// the database lets nothing but cash of a session skip the second person
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into manual_payments (id, school_id, student_id, method, amount_minor, currency_code, received_on, recorded_by,
				                             recorded_at, requires_second_approval)
				values (?, ?, ?, 'CASH', 5, ?, current_date, ?, now(), false)""", Ids.newId(), p.schoolId(), abel, p.currency(),
				p.bursar().userId())).hasMessageContaining("ck_manual_payments_second_approval");
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into manual_payments (id, school_id, student_id, method, amount_minor, currency_code, received_on, recorded_by,
				                             recorded_at, cash_session_id)
				values (?, ?, ?, 'CASH', 5, ?, current_date, ?, now(), ?)""", Ids.newId(), p.schoolId(), abel, p.currency(),
				p.bursar().userId(), session)).hasMessageContaining("open session");
	}

	@Test
	void cashCountsAtOnceOnlyInASessionOfTodayAndWithinItsLimit() throws Exception {
		Px p = payments("cash-limit");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 100_000);
		// a threshold alone counts nothing at once: the limit per session is 0 by default
		setting(p.schoolId(), THRESHOLD, 5_000);
		UUID session = id(open(p, p.bursar(), 0, 201));
		assertThat(record(p, p.bursar(), abel, invoice, 1_000, null, 201).get("status").asString()).isEqualTo("PENDING");

		setting(p.schoolId(), LIMIT, 6_000);
		// cash dated an earlier day waits for a second person, even with room in the session
		assertThat(call(HttpMethod.POST, p.api() + "/manual-payments", p.bursar(), body("studentId", abel, "invoiceId", invoice,
				"method", "CASH", "amountMinor", 10, "receivedOn", today(p.fx()).minusDays(1).toString()), 201).get("status").asString())
			.isEqualTo("PENDING");
		assertThat(record(p, p.bursar(), abel, invoice, 4_000, null, 201).get("status").asString()).isEqualTo("VERIFIED");
		// 4,000 + 2,001 would pass the session's limit: recorded, in the session, waiting
		JsonNode over = record(p, p.bursar(), abel, invoice, 2_001, null, 201);
		assertThat(over.get("status").asString()).isEqualTo("PENDING");
		assertThat(over.get("cashSessionId").asString()).isEqualTo(session.toString());
		UUID last = id(record(p, p.bursar(), abel, invoice, 2_000, null, 201));
		assertThat(this.jdbc.queryForObject("select status from manual_payments where id = ?", String.class, last)).isEqualTo("VERIFIED");
		assertThat(record(p, p.bursar(), abel, invoice, 1, null, 201).get("status").asString()).isEqualTo("PENDING");
		// a void does not give the room back
		voidIt(p, p.manager(), last, "ERROR", 200);
		assertThat(record(p, p.bursar(), abel, invoice, 1, null, 201).get("status").asString()).isEqualTo("PENDING");

		// a session of an earlier day counts nothing at once, however much room it has
		setting(p.schoolId(), LIMIT, 1_000_000);
		this.clock.moveTo(this.clock.instant().plus(Duration.ofDays(1)));
		JsonNode nextDay = record(p, p.bursar(), abel, invoice, 10, null, 201);
		assertThat(nextDay.get("status").asString()).isEqualTo("PENDING");
		assertThat(nextDay.get("cashSessionId").asString()).isEqualTo(session.toString());
		// and the database refuses it once the session is no longer open
		close(p, p.bursar(), session, 0, "OTHER", 200);
		UUID waiting = id(nextDay);
		assertThatThrownBy(() -> this.jdbc.update("""
				update manual_payments set status = 'VERIFIED', verified_by = recorded_by, verified_at = now(),
				       verification_mode = 'CASH_SESSION' where id = ?""", waiting)).hasMessageContaining("only into an open session");
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into cash_session_counts (id, school_id, session_id, cashier_id, counted_by, attempt, expected_minor, counted_minor,
				                                 counted_at)
				select uuidv7(), school_id, id, cashier_id, cashier_id, 2, 0, 0, now() from cash_sessions where id = ?""", session))
			.hasMessageContaining("only an open or sent-back session is counted");
	}

	@Test
	void parallelSmallPaymentsNeverCountMoreThanTheSessionsLimit() throws Exception {
		Px p = payments("cash-limit-race");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 1_000_000);
		setting(p.schoolId(), THRESHOLD, 1_000);
		setting(p.schoolId(), LIMIT, 1_500);
		UUID session = id(open(p, p.bursar(), 0, 201));
		List<Callable<Integer>> tasks = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			tasks.add(() -> statusOf(HttpMethod.POST, p.api() + "/manual-payments", p.bursar(), body("studentId", abel, "invoiceId", invoice,
					"method", "CASH", "amountMinor", 500, "receivedOn", today(p.fx()).toString())));
		}
		assertThat(together(tasks)).containsOnly(201);
		assertThat(count("select count(*) from manual_payments where cash_session_id = ? and status = 'VERIFIED'", session)).isEqualTo(3);
		assertThat(count("select count(*) from manual_payments where cash_session_id = ? and status = 'PENDING'", session)).isEqualTo(3);
	}

	@Test
	void anAbsentCashiersSessionIsCountedBySomebodyElseAndSignedOffByAThirdPerson() throws Exception {
		Px p = payments("cash-absent");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 50_000);
		Persona dual = dual(p, "cash-absent-dual");
		UUID session = id(open(p, dual, 100, 201));
		UUID cash = id(record(p, dual, abel, invoice, 900, null, 201));
		verify(p, p.manager(), cash, 200);
		String url = p.api() + "/cash-sessions/" + session;

		// not the cashier, not without a reason, not without the verify permission
		assertThat(codeOf(HttpMethod.POST, url + "/close-for-cashier", dual,
				body("countedMinor", 1_000, "absenceReasonCode", "CASHIER_UNAVAILABLE"), 403)).isEqualTo("fee.cash_session_own");
		assertThat(statusOf(HttpMethod.POST, url + "/close-for-cashier", p.manager(), body("countedMinor", 1_000))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, url + "/close-for-cashier", p.bursar(),
				body("countedMinor", 1_000, "absenceReasonCode", "CASHIER_UNAVAILABLE"))).isEqualTo(403);
		assertThat(codeOf(HttpMethod.POST, url + "/close-for-cashier", p.manager(),
				body("countedMinor", 999, "absenceReasonCode", "CASHIER_LEFT"), 409)).isEqualTo("fee.cash_difference_reason_required");
		JsonNode closed = call(HttpMethod.POST, url + "/close-for-cashier", p.manager(),
				body("countedMinor", 1_000, "absenceReasonCode", "CASHIER_LEFT"), 200);
		assertThat(closed.get("status").asString()).isEqualTo("CLOSED");
		JsonNode count = closed.get("counts").get(0);
		assertThat(count.get("countedBy").asString()).isEqualTo(p.manager().userId().toString());
		assertThat(count.get("absenceReasonCode").asString()).isEqualTo("CASHIER_LEFT");
		UUID countId = id(count);

		// neither the counter nor the cashier decides it
		for (Persona maker : List.of(p.manager(), dual)) {
			assertThat(signOff(p, maker, session, countId, 403).get("code").asString()).isEqualTo("fee.second_person_required");
			assertThat(codeOf(HttpMethod.POST, url + "/reject", maker, body("countId", countId, "reasonCode", "OTHER"), 403))
				.isEqualTo("fee.second_person_required");
		}
		assertThatThrownBy(() -> this.jdbc.update("""
				update cash_session_counts set decision = 'SIGNED_OFF', decided_by = counted_by, decided_at = now(),
				       decision_mode = 'SECOND_PERSON' where id = ?""", countId)).hasMessageContaining("ck_cash_session_counts_signer");
		assertThat(signOff(p, p.manager2(), session, countId, 200).get("status").asString()).isEqualTo("SIGNED_OFF");
		assertThat(this.jdbc.queryForObject("select metadata->>'absenceReasonCode' from audit_logs "
				+ "where action = 'fees.cash_session.close_for_cashier' and target_id = ?", String.class, session)).isEqualTo("CASHIER_LEFT");

		// in a one-person school the counter may decide, flagged
		UUID again = id(open(p, dual, 0, 201));
		setting(p.schoolId(), "fees.single_person_mode", true);
		UUID second = id(call(HttpMethod.POST, p.api() + "/cash-sessions/" + again + "/close-for-cashier", p.manager(),
				body("countedMinor", 0, "absenceReasonCode", "CASHIER_UNAVAILABLE"), 200).get("counts").get(0));
		assertThat(signOff(p, p.manager(), again, second, 200).get("singlePerson").asBoolean()).isTrue();
	}

	@Test
	void singlePersonModeLetsTheCashierSignOffAndFlagsIt() throws Exception {
		Px p = payments("cash-single");
		Persona dual = dual(p, "cash-single-dual");
		setting(p.schoolId(), "fees.single_person_mode", true);
		UUID session = id(open(p, dual, 700, 201));
		UUID countId = id(close(p, dual, session, 700, null, 200).get("counts").get(0));
		JsonNode signed = signOff(p, dual, session, countId, 200);
		assertThat(signed.get("singlePerson").asBoolean()).isTrue();
		assertThat(signed.get("counts").get(0).get("decisionMode").asString()).isEqualTo("SINGLE_PERSON");
		assertThat(this.jdbc.queryForObject("select metadata->>'flagged' from audit_logs where action = 'fees.cash_session.sign_off' "
				+ "and target_id = ?", String.class, session)).isEqualTo("true");
		// the database refuses a self sign-off that is not flagged
		UUID again = id(open(p, dual, 0, 201));
		UUID other = id(close(p, dual, again, 0, null, 200).get("counts").get(0));
		assertThatThrownBy(() -> this.jdbc.update("""
				update cash_session_counts set decision = 'SIGNED_OFF', decided_by = cashier_id, decided_at = now(),
				       decision_mode = 'SECOND_PERSON' where id = ?""", other)).hasMessageContaining("ck_cash_session_counts_signer");
	}

	@Test
	void openingAndClosingAreSafeToRetry() throws Exception {
		Px p = payments("cash-retry");
		String openKey = UUID.randomUUID().toString();
		String first = keyed(p.api() + "/cash-sessions", p.bursar(), openKey, "{\"openingFloatMinor\":100}", 201);
		// the stored answer is replayed (the same JSON, the keys possibly in another order)
		assertThat(this.json.readTree(keyed(p.api() + "/cash-sessions", p.bursar(), openKey, "{\"openingFloatMinor\":100}", 201)))
			.isEqualTo(this.json.readTree(first));
		UUID session = id(this.json.readTree(first));
		assertThat(count("select count(*) from cash_sessions where school_id = ?", p.schoolId())).isEqualTo(1);
		String closeKey = UUID.randomUUID().toString();
		String url = p.api() + "/cash-sessions/" + session + "/close";
		String closed = keyed(url, p.bursar(), closeKey, "{\"countedMinor\":100}", 200);
		assertThat(this.json.readTree(keyed(url, p.bursar(), closeKey, "{\"countedMinor\":100}", 200))).isEqualTo(this.json.readTree(closed));
		assertThat(count("select count(*) from cash_session_counts where session_id = ?", session)).isEqualTo(1);
	}

	@Test
	void aClosingRacingNewCashCountsExactlyWhatJoinedTheSession() throws Exception {
		Px p = payments("cash-race");
		UUID abel = student(p.fx(), "Abel");
		UUID invoice = invoice(p, abel, 1_000_000);
		setting(p.schoolId(), THRESHOLD, 1_000);
		setting(p.schoolId(), LIMIT, 1_000_000);
		for (int round = 0; round < 3; round++) {
			UUID session = id(open(p, p.bursar(), 0, 201));
			List<Callable<Integer>> tasks = new ArrayList<>();
			for (int i = 0; i < 6; i++) {
				// half below the threshold (counted at once), half above it (waiting)
				long amount = (i % 2 == 0) ? 100 : 2_000;
				tasks.add(() -> statusOf(HttpMethod.POST, p.api() + "/manual-payments", p.bursar(), body("studentId", abel,
						"invoiceId", invoice, "method", "CASH", "amountMinor", amount, "receivedOn", today(p.fx()).toString())));
			}
			// the count is a guess; a difference is explained either way
			tasks.add(3, () -> statusOf(HttpMethod.POST, p.api() + "/cash-sessions/" + session + "/close", p.bursar(),
					body("countedMinor", 1, "differenceReasonCode", "OTHER")));
			List<Integer> statuses = together(tasks);
			assertThat(statuses).containsOnly(200, 201);
			long expected = this.jdbc.queryForObject("select expected_minor from cash_session_counts where session_id = ?", Long.class,
					session);
			long joined = this.jdbc.queryForObject("select coalesce(sum(amount_minor), 0) from manual_payments where cash_session_id = ?",
					Long.class, session);
			assertThat(expected).isEqualTo(joined);
		}
		// whatever joined no session was never accepted at once
		assertThat(count("select count(*) from manual_payments where school_id = ? and cash_session_id is null "
				+ "and (status <> 'PENDING' or not requires_second_approval)", p.schoolId())).isZero();
	}

	@Test
	void twoSignOffsAtOnceDecideOnceAndTwoOpeningsGiveOneSession() throws Exception {
		Px p = payments("cash-double");
		for (int round = 0; round < 3; round++) {
			List<Callable<Integer>> openings = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				openings.add(() -> statusOf(HttpMethod.POST, p.api() + "/cash-sessions", p.bursar(), body("openingFloatMinor", 0)));
			}
			assertThat(together(openings)).containsExactlyInAnyOrder(201, 409, 409, 409);
			UUID session = this.jdbc.queryForObject("select id from cash_sessions where school_id = ? and status = 'OPEN'", UUID.class,
					p.schoolId());
			UUID countId = id(close(p, p.bursar(), session, 0, null, 200).get("counts").get(0));
			String url = p.api() + "/cash-sessions/" + session;
			List<Integer> statuses = together(List.of(
					() -> statusOf(HttpMethod.POST, url + "/sign-off", p.manager(), body("countId", countId)),
					() -> statusOf(HttpMethod.POST, url + "/sign-off", p.manager2(), body("countId", countId)),
					() -> statusOf(HttpMethod.POST, url + "/reject", p.manager2(), body("countId", countId, "reasonCode", "OTHER"))));
			assertThat(statuses).containsExactlyInAnyOrder(200, 409, 409);
			assertThat(count("select count(*) from audit_logs where target_id = ? and action in "
					+ "('fees.cash_session.sign_off', 'fees.cash_session.reject')", session)).isEqualTo(1);
		}
	}

	@Test
	void aCampusOfTheSchoolMayBeNamed() throws Exception {
		Px p = payments("cash-campus");
		Px other = payments("cash-campus-other");
		UUID campus = Ids.newId();
		this.jdbc.update("insert into campuses (id, school_id, name) values (?, ?, 'North')", campus, p.schoolId());
		UUID foreign = Ids.newId();
		this.jdbc.update("insert into campuses (id, school_id, name) values (?, ?, 'Away')", foreign, other.schoolId());
		assertThat(codeOf(HttpMethod.POST, p.api() + "/cash-sessions", p.bursar(), body("openingFloatMinor", 0, "campusId", foreign), 400))
			.isEqualTo("fee.campus_invalid");
		JsonNode opened = call(HttpMethod.POST, p.api() + "/cash-sessions", p.bursar(),
				body("openingFloatMinor", 0, "campusId", campus), 201);
		assertThat(opened.get("campusName").asString()).isEqualTo("North");
		Persona campusAdmin = this.personas.withRole("cash-campus-admin", "CAMPUS_ADMIN", AccessScope.campus(p.schoolId(), campus));
		assertThat(statusOf(HttpMethod.GET, p.api() + "/cash-sessions", campusAdmin, null)).isEqualTo(403);
	}

	// --- calls ------------------------------------------------------------------------------------------

	private JsonNode open(Px p, Persona as, long openingFloat, int status) throws Exception {
		return call(HttpMethod.POST, p.api() + "/cash-sessions", as, body("openingFloatMinor", openingFloat), status);
	}

	private JsonNode close(Px p, Persona as, UUID session, long counted, String reason, int status) throws Exception {
		Map<String, Object> request = body("countedMinor", counted);
		if (reason != null) {
			request.put("differenceReasonCode", reason);
		}
		return call(HttpMethod.POST, p.api() + "/cash-sessions/" + session + "/close", as, request, status);
	}

	private JsonNode signOff(Px p, Persona as, UUID session, UUID countId, int status) throws Exception {
		return call(HttpMethod.POST, p.api() + "/cash-sessions/" + session + "/sign-off", as, body("countId", countId), status);
	}

	private String status(UUID session) {
		return this.jdbc.queryForObject("select status from cash_sessions where id = ?", String.class, session);
	}

	private String keyed(String url, Persona as, String key, String content, int status) throws Exception {
		var response = this.mvc.perform(post(url).with(as.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.header("Idempotency-Key", key)
			.content(content)).andReturn().getResponse();
		assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
		return response.getContentAsString();
	}

	private static List<Integer> together(List<Callable<Integer>> tasks) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<Integer>> futures = new ArrayList<>();
			for (Callable<Integer> task : tasks) {
				futures.add(pool.submit(() -> {
					start.await();
					return task.call();
				}));
			}
			start.countDown();
			List<Integer> results = new ArrayList<>();
			for (Future<Integer> future : futures) {
				results.add(future.get());
			}
			return results;
		}
		finally {
			pool.shutdown();
		}
	}

}
