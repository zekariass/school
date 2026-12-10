package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M44, the directory's two modes and the half-yearly period: with {@code tutor_listing.mode} FREE (a country's value wins over the
 * platform's) the one visibility definition does not ask for a live run, no trial or invoice can be started and the tutor's preview
 * says so; PAID behaves as before. HALF_YEARLY is a billing period of a plan, a price and an invoice, six calendar months in the
 * tutor's country zone.
 */
@IntegrationTest
class TutorListingModeTest extends TutorListingTestSupport {

	private static final String MODE = "tutor_listing.mode";

	@AfterEach
	void modeBack() {
		for (SettingScope scope : List.of(SettingScope.platform(), SettingScope.country(COUNTRY))) {
			try {
				this.settings.clear(MODE, scope, this.personas.platformAdmin().userId());
			}
			catch (com.nemaz.school.common.error.ApiException ex) {
				// nothing to clear
			}
		}
	}

	private void mode(String value, SettingScope scope) {
		this.settings.set(MODE, scope, this.json.valueToTree(value), this.personas.platformAdmin().userId());
	}

	private static Instant instant(JsonNode node, String field) {
		return Instant.parse(node.get(field).asString());
	}

	// --- FREE ----------------------------------------------------------------------------------------------------

	@Test
	void inAFreeDirectoryAVerifiedApprovedTutorIsVisibleWithoutARunAndPaidStaysAsBefore() throws Exception {
		Persona family = family("mode-family");
		Persona tutor = approved("mode-tutor"); // verified and approved, no subscription
		String subject = "Modemaths" + Long.toHexString(System.nanoTime());
		call(HttpMethod.PUT, TUTORS + "/me/subjects", tutor, map("subjects", List.of(subject)), 200);
		approveListing(tutor); // new subject words are reviewed
		assertThat(visible(family, tutor)).isFalse();
		assertThat(this.listingStatus.isContactable(tutor.userId())).isFalse();
		assertThat(call(HttpMethod.GET, TUTORS + "/me/directory-preview", tutor, null, 200).get("listingMode").asString()).isEqualTo("PAID");
		assertThat(call(HttpMethod.GET, TUTORS + "/me/directory-preview", tutor, null, 200).get("hiddenReasons").valueStream().map(JsonNode::asString).toList())
			.contains("NO_SUBSCRIPTION");
		mode("FREE", SettingScope.platform());
		assertThat(visible(family, tutor)).isTrue();
		assertThat(this.listingStatus.isContactable(tutor.userId())).isTrue();
		assertThat(call(HttpMethod.GET, DIR() + "/search?q=" + subject, family, null, 200).get("items").valueStream()
			.anyMatch((c) -> c.get("tutorId").asString().equals(tutor.userId().toString()))).isTrue();
		JsonNode preview = call(HttpMethod.GET, TUTORS + "/me/directory-preview", tutor, null, 200);
		assertThat(preview.get("listingMode").asString()).isEqualTo("FREE");
		assertThat(preview.get("visible").asBoolean()).isTrue();
		assertThat(preview.get("hiddenReasons")).isEmpty();
		// FREE does not weaken anything else: verification, approval and the account still decide
		this.jdbc.update("update tutor_profiles set listing_status = 'PENDING_REVIEW' where user_id = ?", tutor.userId());
		assertThat(visible(family, tutor)).isFalse();
		this.jdbc.update("update tutor_profiles set listing_status = 'LISTED', verification_status = 'SUSPENDED' where user_id = ?", tutor.userId());
		assertThat(visible(family, tutor)).isFalse();
		this.jdbc.update("update tutor_profiles set verification_status = 'VERIFIED' where user_id = ?", tutor.userId());
		assertThat(visible(family, tutor)).isTrue();
		// back to PAID: hidden again
		mode("PAID", SettingScope.platform());
		assertThat(visible(family, tutor)).isFalse();
	}

	@Test
	void aCountrysModeWinsOverThePlatformsInBothDirections() throws Exception {
		Persona family = family("mode-country-family");
		Persona tutor = approved("mode-country-tutor");
		mode("PAID", SettingScope.platform());
		mode("FREE", SettingScope.country(COUNTRY));
		assertThat(visible(family, tutor)).isTrue();
		mode("FREE", SettingScope.platform());
		mode("PAID", SettingScope.country(COUNTRY));
		assertThat(visible(family, tutor)).isFalse();
		// removing the country's value makes the platform's apply again
		this.settings.clear(MODE, SettingScope.country(COUNTRY), this.personas.platformAdmin().userId());
		assertThat(visible(family, tutor)).isTrue();
		// only FREE and PAID are values
		call(HttpMethod.PUT, "/api/v1/platform/settings", admin(), map("key", MODE, "scope", map("type", "PLATFORM"), "value", "SOMETIMES"), 400);
	}

	@Test
	void inAFreeDirectoryNoTrialAndNoInvoiceCanBeStartedAndTheViewSaysWhy() throws Exception {
		price(100_000);
		Persona tutor = approved("mode-block-tutor");
		assertThat(subscription(tutor).get("trialAvailable").asBoolean()).isTrue();
		mode("FREE", SettingScope.platform());
		JsonNode view = subscription(tutor);
		assertThat(view.get("trialAvailable").asBoolean()).isFalse();
		assertThat(view.get("canSubscribe").asBoolean()).isFalse();
		assertThat(view.get("blocked").asString()).isEqualTo("LISTING_FREE");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", tutor, null, 409))).isEqualTo("tutor.listing_free");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/invoices", tutor, null, 409))).isEqualTo("tutor.listing_free");
		assertThat(count("select count(*) from platform_invoices where tutor_id = ?", tutor.userId())).isZero();
		assertThat(count("select count(*) from subscriptions where tutor_id = ?", tutor.userId())).isZero();
		// the other mode lets the same tutor start as before
		mode("PAID", SettingScope.platform());
		assertThat(subscription(tutor).get("trialAvailable").asBoolean()).isTrue();
		startTrial(tutor);
	}

	@Test
	void aTutorWithARunKeepsItsLifecycleWhenTheModeIsPaid() throws Exception {
		price(100_000);
		Persona family = family("mode-paid-family");
		Persona tutor = approved("mode-lifecycle-tutor");
		pay(tutor);
		assertThat(visible(family, tutor)).isTrue();
		// early and late renewal are unchanged: the next period follows the end of the one in force
		JsonNode first = subscription(tutor);
		pay(tutor);
		JsonNode renewed = subscription(tutor);
		assertThat(instant(renewed, "periodEnd")).isAfter(instant(first, "periodEnd"));
		// a lapsed run is hidden again in PAID
		this.clock.moveTo(instant(renewed, "graceEndsAt").plus(Duration.ofHours(1)));
		assertThat(visible(family, tutor)).isFalse();
	}

	// --- HALF_YEARLY -----------------------------------------------------------------------------------------------

	@Test
	void aHalfYearlyPlanIsSixCalendarMonthsInTheTutorsCountryZone() throws Exception {
		price(100_000);
		Persona tutor = approved("half-tutor");
		assertThat(call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, admin(), map("billingPeriod", "HALF_YEARLY"), 200).get("billingPeriod").asString()).isEqualTo("HALF_YEARLY");
		// the monthly price is not a half-yearly one
		assertThat(subscription(tutor).get("blocked").asString()).isEqualTo("NO_PRICE");
		this.clock.advance(Duration.ofSeconds(2));
		JsonNode version = price(550_000);
		assertThat(version.get("billingPeriod").asString()).isEqualTo("HALF_YEARLY");
		JsonNode view = subscription(tutor);
		assertThat(view.get("price").get("billingPeriod").asString()).isEqualTo("HALF_YEARLY");
		assertThat(view.get("price").get("periodMonths").asInt()).isEqualTo(6);
		UUID invoiceId = id(invoice(tutor, 201), "id");
		assertThat(this.jdbc.queryForObject("select billing_period from platform_invoices where id = ?", String.class, invoiceId)).isEqualTo("HALF_YEARLY");
		payInvoice(tutor, invoiceId);
		JsonNode paid = subscription(tutor);
		ZoneId zone = ZoneId.of("Africa/Addis_Ababa");
		assertThat(instant(paid, "periodEnd")).isEqualTo(instant(paid, "periodStart").atZone(zone).plusMonths(6).toInstant());
		// a reversal of the paid invoice takes the six months back (the run ends: nothing else was bought)
		call(HttpMethod.POST, BILLING + "/invoices/" + invoiceId + "/void", admin(), map("reasonCode", "OTHER"), 200);
		assertThat(this.jdbc.queryForObject("select status from subscriptions where tutor_id = ? order by created_at desc limit 1", String.class, tutor.userId()))
			.isIn("CANCELLED", "EXPIRED");
		// other periods stay refused for a tutor plan; an unknown one is not a value
		assertThat(code(call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, admin(), map("billingPeriod", "TERMLY"), 400))).isEqualTo("billing.period_not_supported");
		call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, admin(), map("billingPeriod", "WEEKLY"), 400);
	}

	private static String DIR() {
		return TutorDirectoryAccessTest.DIR;
	}

}
