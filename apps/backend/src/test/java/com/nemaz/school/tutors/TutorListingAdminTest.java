package com.nemaz.school.tutors;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * M49 listing administration (docs/Tutor_Marketplace.md 3, 5, 11): platform operations extend, suspend and reinstate a tutor's run with a
 * reason code and a note kept only in its own table; a suspended run hides the listing at once, blocks a trial and an invoice and is
 * frozen; the directory visibility is the one definition's; nobody acts on their own listing. Also the console's price-floor sample.
 */
@IntegrationTest
class TutorListingAdminTest extends TutorListingTestSupport {

	static final String RUNS = "/api/v1/platform/tutors/listing-runs";

	static final String NOTE = "Operator note M49 canary";

	@AfterEach
	void wipeActions() {
		this.jdbc.update("delete from tutor_listing_actions");
		try {
			this.settings.clear("classroom.cost.fx.ETB", com.nemaz.school.tenancy.SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// nothing to clear
		}
	}

	private UUID run(Persona tutor) {
		return this.jdbc.queryForObject("select id from subscriptions where subscriber_type = 'TUTOR' and tutor_id = ? order by created_at desc limit 1",
				UUID.class, tutor.userId());
	}

	private JsonNode row(Persona ops, Persona tutor) throws Exception {
		JsonNode page = call(HttpMethod.GET, RUNS + "?tutorId=" + tutor.userId(), ops, null, 200);
		assertThat(page.get("items")).hasSize(1);
		return page.get("items").get(0);
	}

	@Test
	void operationsExtendSuspendAndReinstateARunWithAReason() throws Exception {
		price(150_000);
		Persona tutor = listed("admin-run-tutor");
		Persona family = family("admin-run-family");
		Persona ops = this.personas.withRole("admin-run-ops", "PLATFORM_ADMIN", AccessScope.platform());
		UUID run = run(tutor);
		JsonNode before = row(ops, tutor);
		assertThat(before.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(before.get("visibility").asString()).isEqualTo("VISIBLE");
		Instant end = Instant.parse(before.get("periodEnd").asString());

		// extend: the end and the grace move by the days, no charge
		JsonNode extended = call(HttpMethod.POST, RUNS + "/" + run + "/extend", ops, map("days", 30, "reasonCode", "GOODWILL", "note", NOTE), 200);
		assertThat(Duration.between(end, Instant.parse(extended.get("periodEnd").asString()))).isEqualTo(Duration.ofDays(30));
		assertThat(code(call(HttpMethod.POST, RUNS + "/" + run + "/extend", ops, map("days", 0, "reasonCode", "GOODWILL"), 400))).isNotBlank();
		assertThat(code(call(HttpMethod.POST, RUNS + "/" + run + "/extend", ops, map("days", 3, "reasonCode", "GOODWILL", "note", "x".repeat(501)), 400)))
			.isEqualTo("tutor.listing_note_too_long");

		// suspend: hidden at once, frozen, no invoice beside it; paid lessons are not this module's business
		JsonNode suspended = call(HttpMethod.POST, RUNS + "/" + run + "/suspend", ops, map("reasonCode", "PAYMENT_PROBLEM", "note", NOTE), 200);
		assertThat(suspended.get("status").asString()).isEqualTo("SUSPENDED");
		assertThat(suspended.get("visibility").asString()).isEqualTo("SUSPENDED");
		assertThat(visible(family, tutor)).isFalse();
		assertThat(this.listingStatus.isContactable(tutor.userId())).isFalse();
		assertThat(code(invoice(tutor, 403))).isEqualTo("tutor.suspended");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", tutor, null, 409))).isNotBlank();
		assertThat(code(call(HttpMethod.POST, RUNS + "/" + run + "/suspend", ops, map("reasonCode", "OTHER"), 409))).isEqualTo("tutor.subscription_not_live");
		assertThat(code(call(HttpMethod.POST, RUNS + "/" + run + "/extend", ops, map("days", 3, "reasonCode", "OTHER"), 409))).isEqualTo("tutor.subscription_not_live");
		// the lifecycle job does not move a suspended run, even past its end
		this.clock.advance(Duration.ofDays(4000));
		tutorsListingJob();
		assertThat(this.jdbc.queryForObject("select status from subscriptions where id = ?", String.class, run)).isEqualTo("SUSPENDED");
		this.clock.reset();
		JsonNode filtered = call(HttpMethod.GET, RUNS + "?status=SUSPENDED&countryCode=" + COUNTRY, ops, null, 200);
		assertThat(filtered.get("items").toString()).contains(run.toString());

		// reinstate: the status its dates give, shown again
		JsonNode reinstated = call(HttpMethod.POST, RUNS + "/" + run + "/reinstate", ops, map("reasonCode", "RESOLVED"), 200);
		assertThat(reinstated.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(reinstated.get("visibility").asString()).isEqualTo("VISIBLE");
		assertThat(visible(family, tutor)).isTrue();
		assertThat(code(call(HttpMethod.POST, RUNS + "/" + run + "/reinstate", ops, map("reasonCode", "RESOLVED"), 409))).isEqualTo("tutor.subscription_not_suspended");

		// the history shows the acts with their notes; the audit rows and events carry codes only
		JsonNode history = call(HttpMethod.GET, "/api/v1/platform/tutors/" + tutor.userId() + "/listing-history", ops, null, 200);
		assertThat(history.get("actions")).hasSize(3);
		assertThat(history.get("actions").toString()).contains(NOTE, "EXTEND", "SUSPEND", "REINSTATE");
		assertThat(history.get("runs")).isNotEmpty();
		assertThat(String.join("\n", this.jdbc.queryForList("select coalesce(metadata::text, '') from audit_logs where action like 'tutor.listing.admin_%'", String.class)))
			.contains("PAYMENT_PROBLEM")
			.doesNotContain(NOTE);
		assertThat(String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class))).doesNotContain(NOTE);
		// nobody acts on their own listing; a tutor or anybody without the permission is refused
		assertThat(code(call(HttpMethod.POST, RUNS + "/" + run + "/suspend", tutor, map("reasonCode", "OTHER"), 403))).isNotBlank();
		Persona selfOps = this.personas.withRole("admin-run-self", "PLATFORM_ADMIN", AccessScope.platform());
		this.jdbc.update("""
				insert into tutor_profiles (user_id, country_code, headline, bio, adult_confirmed_at, verification_status, verified_at, listing_status, listing_content_rev)
				values (?, ?, 'Maths', 'Maths lessons', now(), 'VERIFIED', now(), 'LISTED', 1)""", selfOps.userId(), COUNTRY);
		subscribe(selfOps);
		assertThat(code(call(HttpMethod.POST, RUNS + "/" + run(selfOps) + "/suspend", selfOps, map("reasonCode", "OTHER"), 409))).isEqualTo("tutor.listing_own");
	}

	@Test
	void aPaymentForAnInvoiceIssuedBeforeASuspensionExtendsTheSuspendedRun() throws Exception {
		price(150_000);
		Persona tutor = listed("admin-paid-tutor");
		// a run that ends in five days: a period can be bought
		this.jdbc.update("""
				update subscriptions set current_period_end = now() + interval '5 days', grace_ends_at = now() + interval '12 days'
				 where subscriber_type = 'TUTOR' and tutor_id = ?""", tutor.userId());
		UUID invoice = id(invoice(tutor, 201), "id");
		UUID run = run(tutor);
		Instant end = this.jdbc.queryForObject("select current_period_end from subscriptions where id = ?", java.sql.Timestamp.class, run).toInstant();
		Persona ops = this.personas.withRole("admin-paid-ops", "PLATFORM_ADMIN", AccessScope.platform());
		call(HttpMethod.POST, RUNS + "/" + run + "/suspend", ops, map("reasonCode", "UNDER_REVIEW"), 200);
		payInvoice(tutor, invoice);
		// the money is honoured on the same run, which stays suspended (no second run beside it)
		assertThat(this.jdbc.queryForObject("select count(*) from subscriptions where subscriber_type = 'TUTOR' and tutor_id = ?", Integer.class, tutor.userId()))
			.isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select status from subscriptions where id = ?", String.class, run)).isEqualTo("SUSPENDED");
		assertThat(this.jdbc.queryForObject("select current_period_end from subscriptions where id = ?", java.sql.Timestamp.class, run).toInstant()).isAfter(end);
	}

	private Instant instantOf(UUID run, String column) {
		return this.jdbc.queryForObject("select " + column + " from subscriptions where id = ?", java.sql.Timestamp.class, run).toInstant();
	}

	@Test
	void aSuspendedTrialComesBackAsATrialWithoutGraceAndAsAPaidRunOnceItWasPaid() throws Exception {
		price(150_000);
		Persona tutor = approved("admin-trial-tutor");
		startTrial(tutor);
		UUID run = run(tutor);
		Persona ops = this.personas.withRole("admin-trial-ops", "PLATFORM_ADMIN", AccessScope.platform());
		// a trial suspended and reinstated is a trial again: no grace after its end
		call(HttpMethod.POST, RUNS + "/" + run + "/suspend", ops, map("reasonCode", "UNDER_REVIEW"), 200);
		JsonNode back = call(HttpMethod.POST, RUNS + "/" + run + "/reinstate", ops, map("reasonCode", "RESOLVED"), 200);
		assertThat(back.get("status").asString()).isEqualTo("TRIALING");
		assertThat(instantOf(run, "grace_ends_at")).isEqualTo(instantOf(run, "current_period_end"));
		// an invoice issued during the trial and paid while suspended makes it a paid run with its grace
		UUID invoice = id(invoice(tutor, 201), "id");
		call(HttpMethod.POST, RUNS + "/" + run + "/suspend", ops, map("reasonCode", "UNDER_REVIEW"), 200);
		payInvoice(tutor, invoice);
		assertThat(this.jdbc.queryForObject("select status from subscriptions where id = ?", String.class, run)).isEqualTo("SUSPENDED");
		JsonNode paid = call(HttpMethod.POST, RUNS + "/" + run + "/reinstate", ops, map("reasonCode", "RESOLVED"), 200);
		assertThat(paid.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(Duration.between(instantOf(run, "current_period_end"), instantOf(run, "grace_ends_at"))).isEqualTo(Duration.ofDays(7));
		// past the end of the paid period the run is in its grace (shown), past the grace it is expired
		Instant end = instantOf(run, "current_period_end");
		call(HttpMethod.POST, RUNS + "/" + run + "/suspend", ops, map("reasonCode", "UNDER_REVIEW"), 200);
		this.clock.moveTo(end.plus(Duration.ofDays(2)));
		assertThat(call(HttpMethod.POST, RUNS + "/" + run + "/reinstate", ops, map("reasonCode", "RESOLVED"), 200).get("status").asString())
			.isEqualTo("PAST_DUE");
		this.clock.reset();
	}

	@Test
	void aPaidInvoiceVoidedWhileTheRunIsSuspendedShortensItAndItStaysSuspended() throws Exception {
		price(150_000);
		Persona tutor = listed("admin-void-tutor");
		this.jdbc.update("""
				update subscriptions set current_period_end = now() + interval '5 days', grace_ends_at = now() + interval '12 days'
				 where subscriber_type = 'TUTOR' and tutor_id = ?""", tutor.userId());
		UUID invoice = id(invoice(tutor, 201), "id");
		payInvoice(tutor, invoice);
		UUID run = run(tutor);
		Instant paidEnd = instantOf(run, "current_period_end");
		Persona ops = this.personas.withRole("admin-void-ops", "PLATFORM_ADMIN", AccessScope.platform());
		call(HttpMethod.POST, RUNS + "/" + run + "/suspend", ops, map("reasonCode", "PAYMENT_PROBLEM"), 200);
		call(HttpMethod.POST, BILLING + "/invoices/" + invoice + "/void", admin(), map("reasonCode", "MISTAKE"), 200);
		// the period it bought is taken back; the run stays suspended
		assertThat(this.jdbc.queryForObject("select status from subscriptions where id = ?", String.class, run)).isEqualTo("SUSPENDED");
		assertThat(instantOf(run, "current_period_end")).isBefore(paidEnd);
	}

	@Test
	void theConsoleShowsThePriceFloorOfASampleLessonWithTheSettingsInForce() throws Exception {
		Persona ops = admin();
		String url = "/api/v1/platform/tutors/price-floor?countryCode=" + COUNTRY + "&mediaFormat=VIDEO&minutes=30";
		JsonNode missing = call(HttpMethod.GET, url, ops, null, 200);
		assertThat(missing.get("unavailableReason").asString()).isEqualTo("FX_RATE_MISSING");
		assertThat(absent(missing, "floorMinor")).isTrue();
		setting("classroom.cost.fx.ETB", 60);
		// video 2,000 micro USD a minute × 30 × (1 + 1) × 150 % = 0.18 USD; ÷ 15 % = 1.20 USD; × 60 = 72.00 ETB
		JsonNode floor = call(HttpMethod.GET, url, ops, null, 200);
		assertThat(floor.get("costMicro").asLong()).isEqualTo(180_000);
		assertThat(floor.get("floorMinor").asLong()).isEqualTo(7_200);
		assertThat(floor.get("currencyCode").asString()).isEqualTo(CURRENCY);
		assertThat(code(call(HttpMethod.GET, "/api/v1/platform/tutors/price-floor?countryCode=QQ&mediaFormat=VIDEO&minutes=30", ops, null, 400)))
			.isEqualTo("tutoring.country_unknown");
		call(HttpMethod.GET, url, family("floor-family"), null, 403);
	}

}
