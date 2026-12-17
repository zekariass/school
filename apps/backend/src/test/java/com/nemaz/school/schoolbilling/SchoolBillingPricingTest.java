package com.nemaz.school.schoolbilling;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prices by size and the discounts (M31): the platform's price versions with bands and per-student tiers, the quotes a school sees,
 * per-school discounts, who may do what, the switch, and two invoice requests at once.
 */
@IntegrationTest
class SchoolBillingPricingTest extends SchoolBillingTestSupport {

	@Test
	void aSchoolSeesWhatAYearOfEachPricedPlanCostsForItsSizeWithEveryDiscount() throws Exception {
		bandPrice();
		perStudentPrice();
		addStudents(this.school, 300);
		JsonNode quotes = quotes(this.admin);
		assertThat(quotes.get("studentCount").asInt()).isEqualTo(300);
		// plans without a sellable price (the 0 placeholders, the free and enterprise plans) are not offered
		assertThat(quotes.get("plans")).extracting((q) -> q.get("planCode").asString()).containsExactlyInAnyOrder(BAND_PLAN, PER_STUDENT_PLAN);

		JsonNode band = quoteOf(BAND_PLAN);
		assertThat(band.get("pricingMode").asString()).isEqualTo("BAND");
		assertThat(band.get("listAmountMinor").asLong()).isEqualTo(15_000_000L);
		assertThat(band.get("sizeDiscountMinor").asLong()).isEqualTo(750_000L);
		assertThat(band.get("amountMinor").asLong()).isEqualTo(14_250_000L);
		assertThat(band.get("billingPeriod").asString()).isEqualTo("YEARLY");
		assertThat(band.get("currencyCode").asString()).isEqualTo(CURRENCY);
		assertThat(band.get("maxStudents").asLong()).isEqualTo(500);
		assertThat(band.get("fits").asBoolean()).isTrue();

		JsonNode perStudent = quoteOf(PER_STUDENT_PLAN);
		// 200 x 250.00 + 100 x 250.00 x 0.9
		assertThat(perStudent.get("listAmountMinor").asLong()).isEqualTo(7_500_000L);
		assertThat(perStudent.get("sizeDiscountMinor").asLong()).isEqualTo(250_000L);
		assertThat(perStudent.get("amountMinor").asLong()).isEqualTo(7_250_000L);
		assertThat(perStudent.get("lines")).hasSize(2);

		// the platform gives the school 15 % off: every quote and the next invoice show it, the invoice keeps it
		JsonNode discount = call(HttpMethod.POST, PLATFORM_BILLING + "/schools/" + this.school + "/discounts", platformAdmin(),
				Map.of("percentBasisPoints", 1500, "reasonCode", "PILOT", "note", "Pilot school of the first term"), 201);
		assertThat(discount.get("state").asString()).isEqualTo("ACTIVE");
		JsonNode discounted = quoteOf(BAND_PLAN);
		assertThat(discounted.get("schoolDiscountBasisPoints").asInt()).isEqualTo(1500);
		assertThat(discounted.get("schoolDiscountMinor").asLong()).isEqualTo(2_137_500L);
		assertThat(discounted.get("amountMinor").asLong()).isEqualTo(12_112_500L);
		assertThat(view(this.admin).get("discount").get("percentBasisPoints").asInt()).isEqualTo(1500);
		JsonNode invoice = invoice(BAND_PLAN, 201);
		assertThat(invoice.get("schoolDiscountMinor").asLong()).isEqualTo(2_137_500L);
		assertThat(invoice.get("schoolDiscountBasisPoints").asInt()).isEqualTo(1500);
		assertThat(invoice.get("amountMinor").asLong()).isEqualTo(12_112_500L);

		// revoked: the next quote has no discount, the open invoice keeps it
		call(HttpMethod.POST, PLATFORM_BILLING + "/schools/" + this.school + "/discounts/" + discount.get("id").asString() + "/revoke", platformAdmin(), null,
				200);
		assertThat(quoteOf(BAND_PLAN).get("schoolDiscountMinor").asLong()).isZero();
		assertThat(invoice(BAND_PLAN, 200).get("amountMinor").asLong()).isEqualTo(12_112_500L);
		// the note never reached an audit row
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where cast(metadata as text) like '%Pilot school%'", Integer.class)).isZero();
	}

	@Test
	void aSchoolLargerThanAPlanCannotBuyIt() throws Exception {
		bandPrice();
		addStudents(this.school, 3);
		this.jdbc.update("""
				update plan_entitlements set limit_value = 2 where feature_key = 'max_students' and plan_id = (select id from subscription_plans where code = ?)""",
				BAND_PLAN);
		try {
			assertThat(quoteOf(BAND_PLAN).get("fits").asBoolean()).isFalse();
			assertThat(errorCode(invoice(BAND_PLAN, 409))).isEqualTo("school_billing.plan_too_small");
			assertThat(errorCode(trial(BAND_PLAN, 409))).isEqualTo("school_billing.plan_too_small");
		}
		finally {
			this.jdbc.update("""
					update plan_entitlements set limit_value = 500 where feature_key = 'max_students' and plan_id = (select id from subscription_plans where code = ?)""",
					BAND_PLAN);
		}
	}

	@Test
	void aFullDiscountLeavesNothingToPay() throws Exception {
		bandPrice();
		call(HttpMethod.POST, PLATFORM_BILLING + "/schools/" + this.school + "/discounts", platformAdmin(),
				Map.of("percentBasisPoints", 10_000, "reasonCode", "NON_PROFIT"), 201);
		assertThat(quoteOf(BAND_PLAN).get("amountMinor").asLong()).isZero();
		assertThat(errorCode(invoice(BAND_PLAN, 409))).isEqualTo("school_billing.nothing_to_pay");
	}

	@Test
	void discountsAreValidatedNeverOverlapAndAreThePlatformsOnly() throws Exception {
		ZoneId zone = ZoneId.of(this.jdbc.queryForObject("select timezone from schools where id = ?", String.class, this.school));
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), zone);
		String url = PLATFORM_BILLING + "/schools/" + this.school + "/discounts";
		call(HttpMethod.POST, url, this.admin, Map.of("percentBasisPoints", 1000, "reasonCode", "PILOT"), 403);
		call(HttpMethod.POST, url, platformAdmin(), Map.of("percentBasisPoints", 0, "reasonCode", "PILOT"), 400);
		call(HttpMethod.POST, url, platformAdmin(), Map.of("percentBasisPoints", 10_001, "reasonCode", "PILOT"), 400);
		assertThat(errorCode(call(HttpMethod.POST, url, platformAdmin(), Map.of("percentBasisPoints", 1000, "reasonCode", "PILOT", "startsOn",
				today.minusDays(1).toString()), 400))).isEqualTo("school_billing.discount_in_past");
		assertThat(errorCode(call(HttpMethod.POST, url, platformAdmin(), Map.of("percentBasisPoints", 1000, "reasonCode", "PILOT", "startsOn",
				today.plusDays(5).toString(), "endsOn", today.plusDays(4).toString()), 400))).isEqualTo("school_billing.discount_window_invalid");
		JsonNode first = call(HttpMethod.POST, url, platformAdmin(), Map.of("percentBasisPoints", 1000, "reasonCode", "PILOT", "endsOn",
				today.plusDays(30).toString()), 201);
		assertThat(errorCode(call(HttpMethod.POST, url, platformAdmin(), Map.of("percentBasisPoints", 2000, "reasonCode", "OTHER", "startsOn",
				today.plusDays(30).toString()), 409))).isEqualTo("school_billing.discount_overlaps");
		JsonNode later = call(HttpMethod.POST, url, platformAdmin(), Map.of("percentBasisPoints", 2000, "reasonCode", "LOYALTY", "startsOn",
				today.plusDays(31).toString()), 201);
		assertThat(later.get("state").asString()).isEqualTo("SCHEDULED");
		assertThat(call(HttpMethod.GET, url, platformAdmin(), null, 200)).hasSize(2);
		assertThat(call(HttpMethod.GET, PLATFORM_BILLING + "/school-discounts", platformAdmin(), null, 200).get("items"))
			.extracting((d) -> d.get("id").asString())
			.contains(first.get("id").asString(), later.get("id").asString());
		String revoke = url + "/" + first.get("id").asString() + "/revoke";
		call(HttpMethod.POST, revoke, this.admin, null, 403);
		call(HttpMethod.POST, revoke, platformAdmin(), null, 200);
		assertThat(errorCode(call(HttpMethod.POST, revoke, platformAdmin(), null, 409))).isEqualTo("school_billing.discount_revoked");
		call(HttpMethod.POST, url + "/" + UUID.randomUUID() + "/revoke", platformAdmin(), null, 404);
		call(HttpMethod.GET, PLATFORM_BILLING + "/schools/" + UUID.randomUUID() + "/discounts", platformAdmin(), null, 404);
		// a revoked discount no longer blocks its days
		call(HttpMethod.POST, url, platformAdmin(), Map.of("percentBasisPoints", 500, "reasonCode", "HARDSHIP", "endsOn", today.plusDays(10).toString()), 201);
		// what a discount said is never edited (the trigger), only revoked
		this.tx.executeWithoutResult((s) -> assertThat(org.assertj.core.api.Assertions.catchThrowable(
				() -> this.jdbc.update("update school_billing_discounts set percent_bp = 9000 where id = ?", UUID.fromString(first.get("id").asString()))))
			.isNotNull());
	}

	@Test
	void pricesByBandOrPerStudentAreForTheStandardPriceOfASchoolPlanAndMustCoverEverySize() throws Exception {
		String school = PLATFORM_BILLING + "/plans/" + BAND_PLAN + "/prices";
		String tutor = PLATFORM_BILLING + "/plans/TUTOR_PRO/prices";
		// gaps, a closed last band, a band without an amount, an amount on a per-student tier
		for (List<Map<String, Object>> bad : List.of(List.of(tier(0, 100, 10L, 0), tier(102, null, 10L, 0)), List.of(tier(0, 100, 10L, 0)),
				List.of(tier(0, null, null, 0)), List.of(tier(1, null, 10L, 0)))) {
			assertThat(errorCode(call(HttpMethod.POST, school, platformAdmin(), Map.of("countryCode", COUNTRY, "currencyCode", CURRENCY, "kind", "STANDARD",
					"pricingMode", "BAND", "tiers", bad), 400))).isEqualTo("billing.tiers_invalid");
		}
		assertThat(errorCode(call(HttpMethod.POST, school, platformAdmin(), Map.of("countryCode", COUNTRY, "currencyCode", CURRENCY, "kind", "STANDARD",
				"pricingMode", "PER_STUDENT", "amountMinor", 100, "tiers", List.of(tier(0, null, 10L, 0))), 400))).isEqualTo("billing.tiers_invalid");
		assertThat(errorCode(call(HttpMethod.POST, school, platformAdmin(), Map.of("countryCode", COUNTRY, "currencyCode", CURRENCY, "kind", "STANDARD",
				"pricingMode", "PER_STUDENT", "tiers", List.of(tier(0, null, null, 0))), 400))).isEqualTo("billing.amount_invalid");
		assertThat(errorCode(call(HttpMethod.POST, school, platformAdmin(), Map.of("countryCode", COUNTRY, "currencyCode", CURRENCY, "kind", "STANDARD",
				"pricingMode", "BAND", "amountMinor", 5, "tiers", List.of(tier(0, null, 10L, 0))), 400))).isEqualTo("billing.amount_invalid");
		// a tutor plan is priced flat; a school plan has no promotions
		assertThat(errorCode(call(HttpMethod.POST, tutor, platformAdmin(), Map.of("countryCode", COUNTRY, "currencyCode", CURRENCY, "kind", "STANDARD",
				"pricingMode", "PER_STUDENT", "amountMinor", 100, "tiers", List.of(tier(0, null, null, 0))), 400))).isEqualTo("billing.pricing_mode_not_supported");
		assertThat(errorCode(call(HttpMethod.POST, school, platformAdmin(), Map.of("countryCode", COUNTRY, "currencyCode", CURRENCY, "kind", "PROMOTION",
				"amountMinor", 100, "effectiveUntil", this.clock.instant().plusSeconds(86_400).toString()), 409))).isEqualTo("billing.promotion_not_supported");
		// schools pay yearly
		assertThat(errorCode(call(HttpMethod.PATCH, PLATFORM_BILLING + "/plans/" + BAND_PLAN, platformAdmin(), Map.of("billingPeriod", "TERMLY"), 400)))
			.isEqualTo("billing.period_not_supported");
		// a version with its tiers, as the console reads it back; a school administrator never reaches the price list
		JsonNode created = bandPrice();
		assertThat(created.get("pricingMode").asString()).isEqualTo("BAND");
		assertThat(created.get("amountMinor").asLong()).isZero();
		assertThat(created.get("tiers")).hasSize(3);
		assertThat(created.get("tiers").get(1).get("discountBasisPoints").asInt()).isEqualTo(500);
		JsonNode list = call(HttpMethod.GET, school + "?countryCode=" + COUNTRY, platformAdmin(), null, 200);
		assertThat(list.get("prices")).anySatisfy((p) -> assertThat(p.get("tiers")).hasSize(3));
		call(HttpMethod.POST, school, this.admin, Map.of("countryCode", COUNTRY, "currencyCode", CURRENCY, "kind", "STANDARD", "amountMinor", 1), 403);
		// a version's tiers are part of it: never edited
		UUID priceId = uuid(created, "id");
		this.tx.executeWithoutResult((s) -> assertThat(org.assertj.core.api.Assertions.catchThrowable(
				() -> this.jdbc.update("update plan_price_tiers set amount_minor = 1 where price_id = ?", priceId))).isNotNull());
	}

	@Test
	void onlyThePlanManagersOfTheSchoolReachItAndOnlyWhileBillingIsOn() throws Exception {
		bandPrice();
		Persona teacher = this.personas.personaFor("m31-teacher", this.personas.newTeacher(this.school, "m31-teacher"));
		UUID other = this.personas.newSchool("m31-other");
		Persona otherAdmin = this.personas.schoolAdmin(other, "m31-other-admin");
		call(HttpMethod.GET, billing(this.school), teacher, null, 403);
		call(HttpMethod.GET, billing(this.school), otherAdmin, null, 404);
		call(HttpMethod.GET, billing(this.school), this.personas.plainUser(), null, 404);
		call(HttpMethod.GET, billing(this.school), null, null, 401);
		call(HttpMethod.POST, billing(this.school) + "/invoices", teacher, Map.of("planCode", BAND_PLAN), 403);

		// paying: only a plan manager of the school; anybody else is "not found" to the payment core
		UUID invoiceId = uuid(invoice(BAND_PLAN, 201), "id");
		startPayment(teacher, invoiceId, 404);
		startPayment(otherAdmin, invoiceId, 404);
		call(HttpMethod.GET, billing(other) + "/invoices/" + invoiceId, otherAdmin, null, 404);

		// switched off for the school (or never switched on): the same 403 for everybody who may see it
		this.settings.set("school_billing.enabled", SettingScope.school(this.school), this.json.valueToTree(false), platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
		assertThat(errorCode(call(HttpMethod.GET, billing(this.school), this.admin, null, 403))).isEqualTo("school_billing.disabled");
		startPayment(this.admin, invoiceId, 404);
		this.settings.clear("school_billing.enabled", SettingScope.school(this.school), platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
		view(this.admin);
	}

	@Test
	void aSchoolAdministratorCannotSwitchItsOwnBillingOrGiveItselfATrial() throws Exception {
		assertThat(errorCode(call(HttpMethod.PUT, "/api/v1/platform/settings", this.admin,
				Map.of("key", "school_billing.enabled", "scope", Map.of("type", "SCHOOL", "schoolId", this.school), "value", false), 403)))
			.isEqualTo("school_billing.settings_forbidden");
		assertThat(errorCode(call(HttpMethod.PUT, "/api/v1/platform/settings", this.personas.get(com.nemaz.school.support.Personas.Name.COUNTRY_ADMIN_ET),
				Map.of("key", "school_billing.trial_days", "scope", Map.of("type", "COUNTRY", "countryCode", COUNTRY), "value", 365), 403)))
			.isEqualTo("school_billing.settings_forbidden");
		// a platform administrator may (the setting is the platform's money)
		call(HttpMethod.PUT, "/api/v1/platform/settings", platformAdmin(),
				Map.of("key", "school_billing.trial_days", "scope", Map.of("type", "COUNTRY", "countryCode", COUNTRY), "value", 60), 200);
		assertThat(view(this.admin).get("trialDays").asInt()).isEqualTo(60);
	}

	@Test
	void twoInvoiceRequestsAtOnceMakeOneInvoice() throws Exception {
		bandPrice();
		addStudents(this.school, 50);
		int n = 4;
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(n);
		try {
			List<Future<Integer>> results = new ArrayList<>();
			for (int i = 0; i < n; i++) {
				results.add(pool.submit(() -> {
					start.await();
					return perform(HttpMethod.POST, billing(this.school) + "/invoices", this.admin, Map.of("planCode", BAND_PLAN)).andReturn()
						.getResponse()
						.getStatus();
				}));
			}
			start.countDown();
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> f : results) {
				statuses.add(f.get(60, TimeUnit.SECONDS));
			}
			assertThat(statuses).containsOnly(200, 201);
			assertThat(statuses.stream().filter((s) -> s == 201)).hasSize(1);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from platform_invoices where school_id = ?", Integer.class, this.school)).isEqualTo(1);
	}

}
