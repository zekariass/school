package com.nemaz.school.payments;

import java.sql.Timestamp;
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
import java.util.concurrent.TimeUnit;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.payments.application.PaymentReconciler;
import com.nemaz.school.support.FakePayableReversal;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * M29 reconciliation of the payment core with stubbed (simulated) providers: a success we missed is applied once through the verified path,
 * a verified payment the provider now reports otherwise (another amount, failed, unknown) is an OPEN discrepancy and never changed, a provider
 * error changes nothing and backs off, a mismatch stays in the queue until a person returns the money, the reversal is one transaction with
 * its owner (refusal rolls everything back, never twice, concurrent attempts give one), the job runs only when switched on, once a day.
 */
@IntegrationTest
class PaymentReconciliationTest extends PaymentTestSupport {

	static final String API = "/api/v1/platform/payments";

	@Autowired
	PaymentReconciler reconciler;

	@Autowired
	SettingsService settings;

	@Autowired
	FakePayableReversal owner;

	@AfterEach
	void switchOffAndCloseRuns() {
		try {
			this.settings.clear("payments.reconciliation.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// nothing to clear
		}
		this.jdbc.update("update payment_reconciliation_runs set status = 'FAILED', failure_code = 'TEST', started_at = coalesce(started_at, now()), "
				+ "finished_at = now() where status in ('REQUESTED', 'RUNNING')");
	}

	void on() {
		this.settings.set("payments.reconciliation.enabled", SettingScope.platform(), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
	}

	Persona finance(String label) {
		return this.personas.withRole(label, "PLATFORM_ADMIN", AccessScope.platform());
	}

	/** A payment the provider confirmed and the core verified (SUCCEEDED). */
	UUID succeeded(Persona payer, long amount) throws Exception {
		UUID id = open(payer, amount);
		this.provider.succeed(reference(id));
		confirm(payer, id, 200);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		return id;
	}

	/** One run of the reconciliation over these payments only (the database is shared with other tests). */
	int reconcile(UUID... payments) {
		this.jdbc.update("update payments set next_reconcile_at = null where id in (" + "?,".repeat(payments.length - 1) + "?)", (Object[]) payments);
		UUID run = this.jdbc.queryForObject("""
				insert into payment_reconciliation_runs (run_trigger, window_from, window_to, requested_at) values ('SCHEDULED', ?, ?, ?) returning id""",
				UUID.class, Timestamp.from(this.clock.instant().minus(Duration.ofDays(14))), Timestamp.from(this.clock.instant().plusSeconds(1)),
				Timestamp.from(this.clock.instant()));
		this.lastRun = run;
		return this.reconciler.execute(run, List.of(payments));
	}

	/** The run {@link #reconcile} started last. */
	private UUID lastRun;

	Map<String, Object> lastRun() {
		return this.jdbc.queryForMap("select * from payment_reconciliation_runs where id = ?", this.lastRun);
	}

	List<Map<String, Object>> discrepancies(UUID payment) {
		return this.jdbc.queryForList("select * from payment_discrepancies where payment_id = ? order by detected_at", payment);
	}

	JsonNode call(HttpMethod method, String url, Persona as, Object body, int expected) throws Exception {
		MockHttpServletRequestBuilder builder = request(method, url).with(as.bearer());
		if (body != null) {
			builder = builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body));
		}
		MvcResult result = perform(builder);
		assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(expected);
		String text = result.getResponse().getContentAsString();
		return text.isEmpty() ? null : this.json.readTree(text);
	}

	static String code(JsonNode problem) {
		return problem.get("code").asString();
	}

	// --- the reconciliation run -----------------------------------------------------------------------

	@Test
	void aSuccessTheProviderConfirmedAfterTheCheckoutEndedIsAppliedOnceThroughTheVerifiedPath() throws Exception {
		Persona payer = payer("recon-missed-payer");
		UUID id = open(payer, 12_500);
		// the checkout ran out unpaid; later the provider confirms the money arrived (a webhook that never came)
		this.clock.advance(Duration.ofMinutes(50));
		this.poller.poll();
		pollUntilChanged(id);
		assertThat(status(id)).isEqualTo("CANCELLED");
		this.provider.succeed(reference(id));

		assertThat(reconcile(id)).isEqualTo(1);
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(verification(id)).isEqualTo("VERIFIED");
		assertThat(successes(id)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select triggered_by from payment_transactions where payment_id = ? and outcome = 'SUCCEEDED'", String.class,
				id)).isEqualTo("RECONCILE");
		List<Map<String, Object>> found = discrepancies(id);
		assertThat(found).hasSize(1);
		assertThat(found.get(0)).containsEntry("kind", "MISSED_SUCCESS").containsEntry("status", "RESOLVED").containsEntry("resolution_code", "AUTO_APPLIED")
			.containsEntry("our_status", "CANCELLED").containsEntry("provider_status", "SUCCEEDED");
		assertThat(found.get(0).get("resolved_by")).isNull();

		// asked again: the provider agrees, nothing more happens (never a second success)
		assertThat(reconcile(id)).isEqualTo(1);
		assertThat(successes(id)).isEqualTo(1);
		assertThat(discrepancies(id)).hasSize(1);
	}

	@Test
	void aReconciliationRacingWebhooksAndTheConfirmGivesOneSuccess() throws Exception {
		Persona payer = payer("recon-race-payer");
		UUID id = open(payer, 9_900);
		this.provider.fail(reference(id));
		confirm(payer, id, 200);
		assertThat(status(id)).isEqualTo("FAILED");
		this.provider.succeed(reference(id));
		ExecutorService pool = Executors.newFixedThreadPool(5);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<?>> all = new ArrayList<>();
			all.add(pool.submit(() -> {
				go.await();
				return reconcile(id);
			}));
			for (int i = 0; i < 3; i++) {
				all.add(pool.submit((Callable<Integer>) () -> {
					go.await();
					return signedWebhook(newEventId(), id);
				}));
			}
			all.add(pool.submit((Callable<JsonNode>) () -> {
				go.await();
				return confirm(payer, id, 200);
			}));
			go.countDown();
			for (Future<?> f : all) {
				f.get(60, TimeUnit.SECONDS);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(successes(id)).isEqualTo(1);
		assertThat(count("select count(*) from payment_transactions where payment_id = ? and outcome = 'SUCCEEDED'", id)).isEqualTo(1);
		assertThat(count("select count(*) from audit_logs where action = 'payment.succeeded' and target_id = ?", id)).isEqualTo(1);
	}

	@Test
	void aVerifiedPaymentTheProviderNowReportsOtherwiseIsAnOpenDiscrepancyAndIsNeverChanged() throws Exception {
		Persona payer = payer("recon-disagree-payer");
		UUID amount = succeeded(payer, 30_000);
		UUID failed = succeeded(payer, 31_000);
		UUID unknown = succeeded(payer, 32_000);
		this.provider.report(reference(amount), 29_000L, null);
		this.provider.fail(reference(failed));
		this.provider.forget(reference(unknown));

		assertThat(reconcile(amount, failed, unknown)).isEqualTo(3);
		assertThat(discrepancies(amount)).singleElement().satisfies((d) -> assertThat(d).containsEntry("kind", "AMOUNT_MISMATCH")
			.containsEntry("status", "OPEN").containsEntry("our_amount_minor", 30_000L).containsEntry("provider_amount_minor", 29_000L));
		assertThat(discrepancies(failed)).singleElement().satisfies((d) -> assertThat(d).containsEntry("kind", "STATUS_MISMATCH")
			.containsEntry("provider_status", "FAILED"));
		assertThat(discrepancies(unknown)).singleElement().satisfies((d) -> assertThat(d).containsEntry("kind", "UNKNOWN_AT_PROVIDER")
			.containsEntry("provider_status", "NOT_FOUND"));
		for (UUID id : List.of(amount, failed, unknown)) {
			assertThat(status(id)).isEqualTo("SUCCEEDED");
			assertThat(verification(id)).isEqualTo("VERIFIED");
			assertThat(successes(id)).isEqualTo(1);
		}
		// seen again: still one OPEN row, counted
		reconcile(amount);
		assertThat(discrepancies(amount)).singleElement().satisfies((d) -> assertThat(d).containsEntry("seen_count", 2));

		// ignored by a person: the same answer is not raised again; a different answer is
		Persona finance = finance("recon-disagree-finance");
		UUID d = (UUID) discrepancies(amount).get(0).get("id");
		call(HttpMethod.POST, API + "/discrepancies/" + d + "/ignore", finance, Map.of("reasonCode", "KNOWN_PROVIDER_ISSUE"), 200);
		assertThat(code(call(HttpMethod.POST, API + "/discrepancies/" + d + "/ignore", finance, Map.of("reasonCode", "OTHER"), 409)))
			.isEqualTo("payment.discrepancy_decided");
		reconcile(amount);
		assertThat(discrepancies(amount)).hasSize(1);
		this.provider.report(reference(amount), 28_000L, null);
		reconcile(amount);
		assertThat(discrepancies(amount)).hasSize(2);
		assertThat(this.jdbc.queryForMap("select resolved_by, resolution_code from payment_discrepancies where id = ?", d))
			.containsEntry("resolved_by", finance.userId()).containsEntry("resolution_code", "KNOWN_PROVIDER_ISSUE");
		// what was found never changes (trigger)
		org.assertj.core.api.Assertions
			.assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update payment_discrepancies set provider_amount_minor = 1 where id = ?", d))
			.hasMessageContaining("append-only");
	}

	@Test
	void aProviderErrorChangesNothingBacksOffAndStopsAskingThatProviderForTheRun() throws Exception {
		Persona payer = payer("recon-error-payer");
		List<UUID> ids = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			ids.add(succeeded(payer, 1_000 + i));
		}
		this.provider.outage(true);
		int before = this.provider.statusQueries();
		assertThat(reconcile(ids.toArray(UUID[]::new))).isZero();
		// three errors in a row: the fourth payment is not asked in this run
		assertThat(this.provider.statusQueries() - before).isEqualTo(3);
		Map<String, Object> run = lastRun();
		assertThat(run).containsEntry("status", "COMPLETED").containsEntry("provider_errors", 3).containsEntry("deferred", 1).containsEntry("checked", 0);
		for (UUID id : ids) {
			assertThat(status(id)).isEqualTo("SUCCEEDED");
			assertThat(discrepancies(id)).isEmpty();
		}
		Map<String, Object> backedOff = this.jdbc.queryForMap("select reconcile_failures, next_reconcile_at from payments where id = ?", ids.get(0));
		assertThat(backedOff.get("reconcile_failures")).isEqualTo(1);
		assertThat(((Timestamp) backedOff.get("next_reconcile_at")).toInstant()).isAfter(this.clock.instant().plus(Duration.ofMinutes(59)));
		this.provider.outage(false);
		assertThat(reconcile(ids.get(0))).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select reconcile_failures from payments where id = ?", Integer.class, ids.get(0))).isZero();
	}

	@Test
	void theRateLimiterDownStopsTheRunClosed() throws Exception {
		UUID id = succeeded(payer("recon-redis-payer"), 2_000);
		this.rateLimits.set(State.DOWN);
		int before = this.provider.statusQueries();
		assertThat(reconcile(id)).isZero();
		assertThat(this.provider.statusQueries()).isEqualTo(before);
		assertThat(lastRun())
			.containsEntry("status", "FAILED").containsEntry("failure_code", "RATE_LIMIT_UNAVAILABLE");
	}

	@Test
	void aMismatchStaysInTheQueueUntilAPersonReturnsTheMoneyThenThePayableCanBePaidAgain() throws Exception {
		Persona payer = payer("recon-mismatch-payer");
		UUID payable = payable(payer, 15_000);
		UUID id = UUID.fromString(initiate(payer, payable, 201).get("id").asString());
		this.provider.succeed(reference(id));
		this.provider.report(reference(id), 14_000L, null);
		assertThat(confirm(payer, id, 200).get("needsReview").asBoolean()).isTrue();
		assertThat(verification(id)).isEqualTo("MISMATCH");
		// the payable's live attempt is held by the mismatch
		initiate(payer, payable, 200);

		reconcile(id);
		Map<String, Object> d = discrepancies(id).get(0);
		assertThat(d).containsEntry("kind", "AMOUNT_MISMATCH").containsEntry("status", "OPEN");
		UUID did = (UUID) d.get("id");
		Persona finance = finance("recon-mismatch-finance");
		// never a success, never without the return's reference
		assertThat(code(call(HttpMethod.POST, API + "/discrepancies/" + did + "/resolve", finance, Map.of("resolutionCode", "RETURNED_TO_PAYER"), 400)))
			.isEqualTo("payment.discrepancy_reference_required");
		JsonNode resolved = call(HttpMethod.POST, API + "/discrepancies/" + did + "/resolve", finance,
				Map.of("resolutionCode", "RETURNED_TO_PAYER", "reference", "RET-77/12"), 200);
		assertThat(resolved.get("status").asString()).isEqualTo("RESOLVED");
		assertThat(status(id)).isEqualTo("FAILED");
		assertThat(verification(id)).isEqualTo("MISMATCH");
		assertThat(this.jdbc.queryForObject("select failure_reason from payments where id = ?", String.class, id)).isEqualTo("MISMATCH_RETURNED");
		assertThat(this.events.of(PaymentFailed.class).stream().filter((e) -> e.paymentId().equals(id) && "MISMATCH_RETURNED".equals(e.reason())))
			.hasSize(1);
		assertThat(successes(id)).isZero();
		// the payable can be paid again, and the closed mismatch is not asked about any more
		assertThat(initiate(payer, payable, 201).get("id").asString()).isNotEqualTo(id.toString());
		assertThat(reconcile(id)).isZero();
	}

	@Test
	void returnedToPayerFitsOnlyAMismatchedPayment() throws Exception {
		UUID id = succeeded(payer("recon-wrongfit-payer"), 3_300);
		this.provider.forget(reference(id));
		reconcile(id);
		UUID did = (UUID) discrepancies(id).get(0).get("id");
		assertThat(code(call(HttpMethod.POST, API + "/discrepancies/" + did + "/resolve", finance("recon-wrongfit-finance"),
				Map.of("resolutionCode", "RETURNED_TO_PAYER", "reference", "RET-1"), 409))).isEqualTo("payment.discrepancy_resolution_invalid");
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(discrepancies(id).get(0)).containsEntry("status", "OPEN");
	}

	// --- reversal ------------------------------------------------------------------------------------

	@Test
	void aReversalIsOneTransactionWithItsOwnerAndHappensOnce() throws Exception {
		Persona payer = payer("recon-rev-payer");
		UUID id = succeeded(payer, 44_000);
		this.provider.forget(reference(id));
		reconcile(id);
		UUID did = (UUID) discrepancies(id).get(0).get("id");
		Persona finance = finance("recon-rev-finance");
		Map<String, Object> body = Map.of("reasonCode", "CHARGEBACK", "providerReference", "CB-2026-0042", "discrepancyId", did.toString());

		// off by default
		assertThat(code(call(HttpMethod.POST, API + "/" + id + "/reversal", finance, body, 403))).isEqualTo("payment.reconciliation_disabled");
		on();
		JsonNode preview = call(HttpMethod.GET, API + "/" + id + "/reversal", finance, null, 200);
		assertThat(preview.get("allowed").asBoolean()).isTrue();
		assertThat(preview.get("effects").toString()).contains("TEST_EFFECT");
		assertThat(code(call(HttpMethod.POST, API + "/" + id + "/reversal", finance,
				Map.of("reasonCode", "CHARGEBACK", "providerReference", "<script>"), 400))).isEqualTo("payment.reversal_reference_invalid");

		// the owner refuses: nothing at all happens
		this.owner.refuse(id, "fee.credit_in_use");
		assertThat(call(HttpMethod.GET, API + "/" + id + "/reversal", finance, null, 200).get("refusalCode").asString()).isEqualTo("fee.credit_in_use");
		assertThat(code(call(HttpMethod.POST, API + "/" + id + "/reversal", finance, body, 409))).isEqualTo("fee.credit_in_use");
		assertThat(status(id)).isEqualTo("SUCCEEDED");
		assertThat(count("select count(*) from payment_reversals where payment_id = ?", id)).isZero();
		assertThat(this.events.of(PaymentReversed.class).stream().filter((e) -> e.paymentId().equals(id))).isEmpty();
		this.owner.allow(id);

		JsonNode reversal = call(HttpMethod.POST, API + "/" + id + "/reversal", finance, body, 201);
		assertThat(reversal.get("reasonCode").asString()).isEqualTo("CHARGEBACK");
		assertThat(reversal.get("amountMinor").asLong()).isEqualTo(44_000L);
		assertThat(status(id)).isEqualTo("REVERSED");
		assertThat(verification(id)).isEqualTo("VERIFIED");
		assertThat(this.owner.reversals(id)).isEqualTo(1);
		assertThat(this.events.of(PaymentReversed.class).stream().filter((e) -> e.paymentId().equals(id))).singleElement()
			.satisfies((e) -> assertThat(e.reasonCode()).isEqualTo("CHARGEBACK"));
		assertThat(this.jdbc.queryForMap("select transaction_type, triggered_by, provider_status, provider_transaction_ref from payment_transactions "
				+ "where payment_id = ? and transaction_type = 'REVERSAL'", id)).containsEntry("triggered_by", "FINANCE")
			.containsEntry("provider_status", "REVERSED").containsEntry("provider_transaction_ref", "CB-2026-0042");
		assertThat(this.jdbc.queryForMap("select status, resolution_code, resolved_by from payment_discrepancies where id = ?", did))
			.containsEntry("status", "RESOLVED").containsEntry("resolution_code", "REVERSAL_RECORDED").containsEntry("resolved_by", finance.userId());
		// the audit row: ids and codes, never the amount or the reference
		String metadata = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'payment.reversed' and target_id = ?",
				String.class, id);
		assertThat(metadata).contains("CHARGEBACK").doesNotContain("44000").doesNotContain("CB-2026-0042");

		// never twice; a reversed payment is not asked about any more
		assertThat(code(call(HttpMethod.POST, API + "/" + id + "/reversal", finance, body, 409))).isEqualTo("payment.already_reversed");
		assertThat(this.owner.reversals(id)).isEqualTo(1);
		assertThat(reconcile(id)).isZero();
		// the reversal row never changes
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update payment_reversals set reason_code = 'OTHER' where payment_id = ?", id))
			.hasMessageContaining("append-only");
	}

	@Test
	void onlyAVerifiedSuccessOfAnOwnedTypeCanBeReversedAndParallelAttemptsGiveOne() throws Exception {
		on();
		Persona payer = payer("recon-rev2-payer");
		Persona finance = finance("recon-rev2-finance");
		Map<String, Object> body = Map.of("reasonCode", "REFUND_OUTSIDE", "providerReference", "RF-1");
		UUID open = open(payer, 5_000);
		assertThat(code(call(HttpMethod.POST, API + "/" + open + "/reversal", finance, body, 409))).isEqualTo("payment.reversal_state");
		assertThat(code(call(HttpMethod.POST, API + "/" + Ids.newId() + "/reversal", finance, body, 404))).isEqualTo("payment.not_found");
		// a payable type no module can reverse
		UUID unowned = Ids.newId();
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'UNOWNED_CHARGE', ?, ?, ?, 'SIMULATED', 100, ?, 'SUCCEEDED', 'VERIFIED', ?, ?, now(), now() + interval '1 hour', now())""",
				unowned, Ids.newId(), COUNTRY, payer.userId(), CURRENCY, "unowned_" + unowned.toString().replace("-", ""), "unowned-" + unowned);
		assertThat(call(HttpMethod.GET, API + "/" + unowned + "/reversal", finance, null, 200).get("refusalCode").asString())
			.isEqualTo("payment.reversal_unsupported");
		assertThat(code(call(HttpMethod.POST, API + "/" + unowned + "/reversal", finance, body, 409))).isEqualTo("payment.reversal_unsupported");

		UUID id = succeeded(payer, 6_000);
		ExecutorService pool = Executors.newFixedThreadPool(4);
		List<Integer> statuses = new ArrayList<>();
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<Integer>> all = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				Persona someone = finance("recon-rev2-par-" + i);
				all.add(pool.submit(() -> {
					go.await();
					return perform(request(HttpMethod.POST, API + "/" + id + "/reversal").with(someone.bearer())
						.contentType(MediaType.APPLICATION_JSON)
						.content(this.json.writeValueAsString(body))).getResponse().getStatus();
				}));
			}
			go.countDown();
			for (Future<Integer> f : all) {
				statuses.add(f.get(60, TimeUnit.SECONDS));
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(statuses).filteredOn((s) -> s == 201).hasSize(1);
		assertThat(statuses).filteredOn((s) -> s != 201).allMatch((s) -> s == 409);
		assertThat(this.owner.reversals(id)).isEqualTo(1);
		assertThat(count("select count(*) from payment_reversals where payment_id = ?", id)).isEqualTo(1);
		assertThat(this.events.of(PaymentReversed.class).stream().filter((e) -> e.paymentId().equals(id))).hasSize(1);
	}

	@Test
	void aReversedPaymentNeedsItsReversalRow() throws Exception {
		UUID id = succeeded(payer("recon-guard-payer"), 1_100);
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update payments set status = 'REVERSED' where id = ?", id))
			.hasMessageContaining("payment_reversals");
		assertThat(status(id)).isEqualTo("SUCCEEDED");
	}

	// --- runs ----------------------------------------------------------------------------------------

	@Test
	void runsWaitForTheSwitchOneAtATimeAndTheNightlyOneOncePerDay() throws Exception {
		Persona finance = finance("recon-runs-finance");
		assertThat(code(call(HttpMethod.POST, API + "/reconciliation/runs", finance, null, 403))).isEqualTo("payment.reconciliation_disabled");
		assertThat(call(HttpMethod.GET, API + "/reconciliation", finance, null, 200).get("enabled").asBoolean()).isFalse();
		int runs = count("select count(*) from payment_reconciliation_runs");
		assertThat(this.reconciler.runDue()).isZero();
		assertThat(count("select count(*) from payment_reconciliation_runs")).isEqualTo(runs);

		on();
		// far in the future so that the window holds no payment of another test
		this.clock.advance(Duration.ofDays(3650));
		JsonNode requested = call(HttpMethod.POST, API + "/reconciliation/runs", finance, null, 201);
		assertThat(requested.get("status").asString()).isEqualTo("REQUESTED");
		assertThat(code(call(HttpMethod.POST, API + "/reconciliation/runs", finance("recon-runs-finance2"), null, 409)))
			.isEqualTo("payment.reconciliation_running");
		JsonNode overview = call(HttpMethod.GET, API + "/reconciliation", finance, null, 200);
		assertThat(overview.get("enabled").asBoolean()).isTrue();
		assertThat(overview.get("openRun").get("id").asString()).isEqualTo(requested.get("id").asString());
		this.reconciler.runDue();
		assertThat(this.jdbc.queryForObject("select status from payment_reconciliation_runs where id = ?", String.class,
				UUID.fromString(requested.get("id").asString()))).isEqualTo("COMPLETED");
		assertThat(call(HttpMethod.GET, API + "/reconciliation/runs", finance, null, 200).get("items").get(0).get("trigger").asString())
			.isEqualTo("MANUAL");

		// the nightly run: after its time, once a day
		java.time.Instant midnight = java.time.LocalDate.ofInstant(this.clock.instant(), java.time.ZoneOffset.UTC).plusDays(1)
			.atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
		this.clock.moveTo(midnight.plus(Duration.ofHours(1)));
		this.reconciler.runDue();
		assertThat(count("select count(*) from payment_reconciliation_runs where run_trigger = 'SCHEDULED' and requested_at >= ?",
				Timestamp.from(midnight))).isZero();
		this.clock.moveTo(midnight.plus(Duration.ofHours(3)));
		this.reconciler.runDue();
		this.reconciler.runDue();
		assertThat(count("select count(*) from payment_reconciliation_runs where run_trigger = 'SCHEDULED' and requested_at >= ?",
				Timestamp.from(midnight))).isEqualTo(1);
		assertThat(count("select count(*) from audit_logs where action = 'payment.reconciliation.request' and actor_user_id = ?", finance.userId()))
			.isEqualTo(1);
	}

	@Test
	void financeFindsAPaymentByAReferenceInTheBodyAndSeesNoPayer() throws Exception {
		Persona payer = payer("recon-lookup-payer");
		UUID id = succeeded(payer, 8_800);
		Persona finance = finance("recon-lookup-finance");
		JsonNode found = call(HttpMethod.POST, API + "/lookup", finance, Map.of("reference", reference(id)), 200);
		assertThat(found.get("id").asString()).isEqualTo(id.toString());
		assertThat(found.has("payerId")).isFalse();
		assertThat(found.toString()).doesNotContain(payer.userId().toString());
		assertThat(code(call(HttpMethod.POST, API + "/lookup", finance, Map.of("reference", "nothing-like-it-" + Ids.newId()), 404)))
			.isEqualTo("payment.not_found");
		String metadata = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'payment.lookup' and actor_user_id = ? "
				+ "order by occurred_at desc limit 1", String.class, finance.userId());
		assertThat(metadata == null ? "" : metadata).doesNotContain(reference(id));
	}

}
