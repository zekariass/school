package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * M27 part B: the platform administrator's price list for the tutor listing. Prices are data per country and currency, versioned (a
 * change is a new version with an effective date, a retirement is a date, a promotion has an end), validated, audited and never
 * edited or deleted; the plan's billing period is editable. Only a platform administrator may touch any of it.
 */
@IntegrationTest
class TutorListingPricesTest extends TutorListingTestSupport {

	/** A country whose SIMULATED provider this test added (removed again after the test: the table is shared by every test class). */
	private String providerAddedFor;

	@org.junit.jupiter.api.AfterEach
	void removeTheProviderThisTestAdded() {
		if (this.providerAddedFor != null) {
			this.jdbc.update("delete from country_payment_providers where country_code = ? and provider_code = 'SIMULATED'", this.providerAddedFor);
			this.providerAddedFor = null;
		}
	}


	private static final String PRICES = BILLING + "/plans/" + PLAN + "/prices";

	private JsonNode create(Object amount, String kind, String from, String until, int status) throws Exception {
		java.util.Map<String, Object> body = map("countryCode", COUNTRY, "currencyCode", CURRENCY, "amountMinor", amount, "kind", kind);
		if (from != null) {
			body.put("effectiveFrom", from);
		}
		if (until != null) {
			body.put("effectiveUntil", until);
		}
		return call(HttpMethod.POST, PRICES, admin(), body, status);
	}

	private String at(Duration after) {
		return this.clock.instant().plus(after).toString();
	}

	private JsonNode versions() throws Exception {
		return call(HttpMethod.GET, PRICES + "?countryCode=" + COUNTRY, admin(), null, 200).get("prices");
	}

	private long quoted(Persona tutor) throws Exception {
		JsonNode price = subscription(tutor).get("price");
		return (price == null) ? -1 : price.get("amountMinor").asLong();
	}

	@Test
	void thePlanIsEditableAndATutorPlanIsBilledMonthlyOrYearlyOnly() throws Exception {
		JsonNode plans = call(HttpMethod.GET, BILLING + "/plans", admin(), null, 200);
		JsonNode tutorPlan = null;
		for (JsonNode plan : plans) {
			if (PLAN.equals(plan.get("code").asString())) {
				tutorPlan = plan;
			}
		}
		assertThat(tutorPlan).isNotNull();
		assertThat(tutorPlan.get("audience").asString()).isEqualTo("TUTOR");
		assertThat(tutorPlan.get("billingPeriod").asString()).isEqualTo("MONTHLY");
		assertThat(code(call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, admin(), map("billingPeriod", "TERMLY"), 400))).isEqualTo("billing.period_not_supported");
		assertThat(call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, admin(), map("billingPeriod", "YEARLY"), 200).get("billingPeriod").asString()).isEqualTo("YEARLY");
		assertThat(code(call(HttpMethod.PATCH, BILLING + "/plans/NOPE", admin(), map("active", false), 404))).isEqualTo("billing.plan_not_found");
		// a plan that is switched off cannot be bought, whatever its prices
		price(100_000);
		Persona tutor = approved("plan-off");
		assertThat(quoted(tutor)).isEqualTo(100_000);
		call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, admin(), map("active", false), 200);
		assertThat(subscription(tutor).get("blocked").asString()).isEqualTo("NO_PRICE");
		assertThat(count("select count(*) from audit_logs where action = 'billing.plan.update'")).isPositive();
	}

	@Test
	void aPriceIsValidatedAndEveryVersionIsKeptAndAudited() throws Exception {
		assertThat(code(create(0, "STANDARD", null, null, 400))).isEqualTo("billing.amount_invalid");
		assertThat(code(create(-5, "STANDARD", null, null, 400))).isEqualTo("billing.amount_invalid");
		assertThat(code(create(2_000_000_000_000L, "STANDARD", null, null, 400))).isEqualTo("billing.amount_invalid");
		call(HttpMethod.POST, PRICES, admin(), map("countryCode", COUNTRY, "currencyCode", "ZZZ", "amountMinor", 100, "kind", "STANDARD"), 400);
		assertThat(code(call(HttpMethod.POST, PRICES, admin(), map("countryCode", "ZZ", "currencyCode", CURRENCY, "amountMinor", 100, "kind", "STANDARD"), 400)))
			.isEqualTo("billing.country_invalid");
		call(HttpMethod.POST, PRICES, admin(), map("countryCode", "ethiopia", "currencyCode", CURRENCY, "amountMinor", 100, "kind", "STANDARD"), 400);
		assertThat(code(create(100, "STANDARD", at(Duration.ofDays(-1)), null, 400))).isEqualTo("billing.effective_in_past");
		assertThat(code(create(100, "STANDARD", at(Duration.ofDays(800)), null, 400))).isEqualTo("billing.effective_too_far");
		assertThat(code(create(100, "STANDARD", null, at(Duration.ofDays(5)), 400))).isEqualTo("billing.window_invalid");

		JsonNode first = create(100_000, "STANDARD", null, null, 201);
		assertThat(first.get("state").asString()).isEqualTo("CURRENT");
		assertThat(first.get("planCode").asString()).isEqualTo(PLAN);
		assertThat(first.get("countryCode").asString()).isEqualTo(COUNTRY);
		assertThat(first.get("currencyCode").asString()).isEqualTo(CURRENCY);
		// a new standard price must start after the latest one
		assertThat(code(create(120_000, "STANDARD", first.get("effectiveFrom").asString(), null, 409))).isEqualTo("billing.price_not_newer");
		assertThat(count("select count(*) from audit_logs where action = 'billing.price.create' and target_id = ?", java.util.UUID.fromString(first.get("id").asString())))
			.isEqualTo(1);

		// a price is never edited or deleted, not even by the database's owner's application user: the history is the list
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update plan_prices set amount_minor = 1 where id = ?", java.util.UUID.fromString(first.get("id").asString())))
			.hasMessageContaining("append-only");
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("delete from plan_prices where id = ?", java.util.UUID.fromString(first.get("id").asString())))
			.hasMessageContaining("append-only");
	}

	@Test
	void aPriceThatStartsNowIsCurrentWhateverTheClocksPrecisionAndTheTimeOfDay() throws Exception {
		// a Linux clock has nanoseconds and the database keeps microseconds (rounding up): the price must still be in force the moment it exists
		Instant almost = this.clock.instant().minusSeconds(60).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusNanos(999_999_999L);
		JsonNode created = create(100_000, "STANDARD", almost.toString(), null, 201);
		assertThat(created.get("state").asString()).isEqualTo("CURRENT");
		assertThat(Instant.parse(created.get("effectiveFrom").asString())).isEqualTo(almost.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
		assertThat(this.jdbc.queryForObject("select effective_from from plan_prices where id = ?", java.sql.Timestamp.class,
				java.util.UUID.fromString(created.get("id").asString())).toInstant()).isEqualTo(almost.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
		assertThat(quoted(approved("micro-tutor"))).isEqualTo(100_000);
	}

	@Test
	void aChangeWithAnEffectiveDateAppliesFromThenOnAndTheHistoryShowsEveryVersion() throws Exception {
		JsonNode first = create(100_000, "STANDARD", null, null, 201);
		Persona tutor = approved("versions-tutor");
		assertThat(quoted(tutor)).isEqualTo(100_000);
		JsonNode scheduled = create(150_000, "STANDARD", at(Duration.ofDays(10)), null, 201);
		assertThat(scheduled.get("state").asString()).isEqualTo("SCHEDULED");
		assertThat(quoted(tutor)).isEqualTo(100_000);
		JsonNode before = versions();
		assertThat(before).hasSize(2);
		this.clock.advance(Duration.ofDays(11));
		assertThat(quoted(tutor)).isEqualTo(150_000);
		JsonNode after = versions();
		assertThat(after).hasSize(2);
		List<String> states = after.valueStream().map((v) -> v.get("state").asString()).toList();
		assertThat(states).containsExactlyInAnyOrder("CURRENT", "SUPERSEDED");
		// retiring the price in force: the country cannot be subscribed until a newer price is added
		call(HttpMethod.POST, PRICES + "/" + scheduled.get("id").asString() + "/retire", admin(), null, 200);
		assertThat(quoted(tutor)).isEqualTo(-1);
		assertThat(code(call(HttpMethod.POST, PRICES + "/" + scheduled.get("id").asString() + "/retire", admin(), null, 409))).isEqualTo("billing.price_retired");
		assertThat(code(call(HttpMethod.POST, PRICES + "/" + java.util.UUID.randomUUID() + "/retire", admin(), null, 404))).isEqualTo("billing.price_not_found");
		// the older version does not come back; a newer one revives the country
		create(170_000, "STANDARD", at(Duration.ofMinutes(1)), null, 201);
		this.clock.advance(Duration.ofMinutes(2));
		assertThat(quoted(tutor)).isEqualTo(170_000);
		assertThat(first.get("id").asString()).isNotBlank();
		assertThat(count("select count(*) from audit_logs where action = 'billing.price.retire'")).isPositive();
	}

	@Test
	void aPromotionIsALowerPriceWithAnEndInTheSameCurrencyAndNeverOverlapsAnother() throws Exception {
		assertThat(code(create(80_000, "PROMOTION", null, at(Duration.ofDays(10)), 409))).isEqualTo("billing.no_standard_price");
		create(100_000, "STANDARD", null, null, 201);
		assertThat(code(create(80_000, "PROMOTION", null, null, 400))).isEqualTo("billing.window_invalid");
		assertThat(code(create(120_000, "PROMOTION", null, at(Duration.ofDays(10)), 400))).isEqualTo("billing.promotion_not_lower");
		assertThat(code(call(HttpMethod.POST, PRICES, admin(),
				map("countryCode", COUNTRY, "currencyCode", "USD", "amountMinor", 80_000, "kind", "PROMOTION", "effectiveUntil", at(Duration.ofDays(10))), 409)))
			.isEqualTo("billing.promotion_currency_mismatch");
		JsonNode promo = create(80_000, "PROMOTION", null, at(Duration.ofDays(10)), 201);
		assertThat(promo.get("kind").asString()).isEqualTo("PROMOTION");
		assertThat(code(create(70_000, "PROMOTION", at(Duration.ofDays(5)), at(Duration.ofDays(20)), 409))).isEqualTo("billing.promotion_overlaps");

		Persona tutor = approved("promo-tutor");
		JsonNode view = subscription(tutor);
		assertThat(view.get("price").get("amountMinor").asLong()).isEqualTo(80_000);
		assertThat(view.get("price").get("standardAmountMinor").asLong()).isEqualTo(100_000);
		assertThat(view.get("price").get("promotional").asBoolean()).isTrue();
		assertThat(view.get("price").has("promotionEndsAt")).isTrue();
		// the invoice keeps the promotion it was issued under, and says what the list price was
		JsonNode invoice = invoice(tutor, 201);
		assertThat(invoice.get("amountMinor").asLong()).isEqualTo(80_000);
		assertThat(invoice.get("standardAmountMinor").asLong()).isEqualTo(100_000);
		assertThat(invoice.get("promotional").asBoolean()).isTrue();
		// after the promotion the list price applies again; the open invoice is still the promotional one
		this.clock.advance(Duration.ofDays(11));
		assertThat(quoted(tutor)).isEqualTo(100_000);
		assertThat(call(HttpMethod.GET, SUBSCRIPTION + "/invoices/" + invoice.get("id").asString(), tutor, null, 200).get("amountMinor").asLong()).isEqualTo(80_000);
		// a promotion that is retired early stops at once
		JsonNode second = create(60_000, "PROMOTION", null, at(Duration.ofDays(10)), 201);
		assertThat(quoted(tutor)).isEqualTo(60_000);
		call(HttpMethod.POST, PRICES + "/" + second.get("id").asString() + "/retire", admin(), null, 200);
		assertThat(quoted(tutor)).isEqualTo(100_000);
	}

	@Test
	void thePricesOfOneCountryAreIndependentOfAnotherCountry() throws Exception {
		create(100_000, "STANDARD", null, null, 201);
		// a price for another country does not make this one cheaper or dearer, and the list can be narrowed to one country
		String other = this.jdbc.queryForObject("select code from countries where code <> ? order by code limit 1", String.class, COUNTRY).trim();
		String currency = this.jdbc.queryForObject("select default_currency_code from countries where code = ?", String.class, other).trim();
		boolean hadProvider = Boolean.TRUE.equals(this.jdbc.queryForObject(
				"select exists (select 1 from country_payment_providers where country_code = ? and provider_code = 'SIMULATED')", Boolean.class, other));
		this.jdbc.update("""
				insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values (?, 'SIMULATED', true, 0)
				on conflict (country_code, provider_code) do update set is_enabled = true""", other);
		if (!hadProvider) {
			// other test classes expect this country to have no provider: this test removes what it added
			this.providerAddedFor = other;
		}
		call(HttpMethod.POST, PRICES, admin(), map("countryCode", other, "currencyCode", currency, "amountMinor", 5_000, "kind", "STANDARD"), 201);
		assertThat(versions()).hasSize(1);
		assertThat(call(HttpMethod.GET, PRICES, admin(), null, 200).get("prices")).hasSize(2);
		Persona tutor = approved("country-tutor");
		assertThat(quoted(tutor)).isEqualTo(100_000);
	}

	@Test
	void aPriceNeedsAnEnabledProviderOfTheCountryThatCollectsItsCurrency() throws Exception {
		String other = this.jdbc.queryForObject("select code from countries where code <> ? order by code limit 1", String.class, COUNTRY).trim();
		String currency = this.jdbc.queryForObject("select default_currency_code from countries where code = ?", String.class, other).trim();
		this.jdbc.update("delete from country_payment_providers where country_code = ?", other);
		assertThat(code(call(HttpMethod.POST, PRICES, admin(), map("countryCode", other, "currencyCode", currency, "amountMinor", 5_000, "kind", "STANDARD"), 422)))
			.isEqualTo("billing.currency_not_collectable");
		// the country's provider switched off: the same refusal; switched on again: the price is accepted
		this.jdbc.update("update country_payment_providers set is_enabled = false where country_code = ? and provider_code = 'SIMULATED'", COUNTRY);
		assertThat(code(create(100_000, "STANDARD", null, null, 422))).isEqualTo("billing.currency_not_collectable");
		this.jdbc.update("update country_payment_providers set is_enabled = true where country_code = ? and provider_code = 'SIMULATED'", COUNTRY);
		create(100_000, "STANDARD", null, null, 201);
		assertThat(versions()).hasSize(1);
	}

	@Test
	void changingThePlansPeriodNeverReinterpretsAPriceThatWasAddedForAnotherPeriod() throws Exception {
		JsonNode monthly = create(100_000, "STANDARD", null, null, 201);
		assertThat(monthly.get("billingPeriod").asString()).isEqualTo("MONTHLY");
		Persona tutor = approved("period-tutor");
		assertThat(quoted(tutor)).isEqualTo(100_000);
		call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, admin(), map("billingPeriod", "YEARLY"), 200);
		// the price still says it is for a month, and is not quoted for a year
		assertThat(quoted(tutor)).isEqualTo(-1);
		assertThat(versions().get(0).get("billingPeriod").asString()).isEqualTo("MONTHLY");
		assertThat(code(create(80_000, "PROMOTION", null, at(Duration.ofDays(10)), 409))).isEqualTo("billing.no_standard_price");
		this.clock.advance(Duration.ofSeconds(2));
		JsonNode yearly = create(900_000, "STANDARD", null, null, 201);
		assertThat(yearly.get("billingPeriod").asString()).isEqualTo("YEARLY");
		assertThat(quoted(tutor)).isEqualTo(900_000);
		// a promotion belongs to the period of the standard price it lowers
		JsonNode promo = create(700_000, "PROMOTION", null, at(Duration.ofDays(10)), 201);
		assertThat(promo.get("billingPeriod").asString()).isEqualTo("YEARLY");
		assertThat(quoted(tutor)).isEqualTo(700_000);
		// back to monthly: neither the old monthly price nor the yearly one is quoted until a price is added for the month
		call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, admin(), map("billingPeriod", "MONTHLY"), 200);
		assertThat(quoted(tutor)).isEqualTo(-1);
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update plan_prices set billing_period = 'YEARLY' where id = ?", java.util.UUID.fromString(monthly.get("id").asString())))
			.hasMessageContaining("append-only");
	}

	@Test
	void onlyAPlatformAdministratorSetsPrices() throws Exception {
		JsonNode price = create(100_000, "STANDARD", null, null, 201);
		String retire = PRICES + "/" + price.get("id").asString() + "/retire";
		Persona tutor = approved("price-tutor");
		for (Persona who : new Persona[] { tutor, this.personas.get(Name.SCHOOL_ADMIN_A), this.personas.get(Name.COUNTRY_ADMIN_ET), this.personas.get(Name.ORG_ADMIN),
				this.personas.get(Name.PLAIN_USER), reviewer("price-reviewer") }) {
			call(HttpMethod.GET, BILLING + "/plans", who, null, 403);
			call(HttpMethod.GET, PRICES, who, null, 403);
			call(HttpMethod.POST, PRICES, who, map("countryCode", COUNTRY, "currencyCode", CURRENCY, "amountMinor", 1, "kind", "STANDARD"), 403);
			call(HttpMethod.POST, retire, who, null, 403);
			call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, who, map("active", false), 403);
		}
		call(HttpMethod.GET, PRICES, null, null, 401);
		call(HttpMethod.POST, PRICES, null, map("countryCode", COUNTRY, "currencyCode", CURRENCY, "amountMinor", 1, "kind", "STANDARD"), 401);
		assertThat(versions()).hasSize(1);
		Instant now = this.clock.instant();
		assertThat(now).isNotNull();
	}

}
