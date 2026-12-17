package com.nemaz.school.schoolbilling;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The life of a school's plan (M31): the trial, the yearly invoice priced for the size it had when issued, the payment through the
 * payment core and its settlement, the renewal, the grace after a missed payment, the fall back to the free plan, the reversal and
 * the notices.
 */
@IntegrationTest
class SchoolBillingFlowTest extends SchoolBillingTestSupport {

	private ZoneId zone() {
		return ZoneId.of(this.jdbc.queryForObject("select timezone from schools where id = ?", String.class, this.school));
	}

	private static Instant instant(JsonNode node, String field) {
		return Instant.parse(node.get(field).asString());
	}

	@Test
	void aNewSchoolTriesAPlanOnceThenItsEntitlementsEndWithTheTrial() throws Exception {
		bandPrice();
		addStudents(this.school, 40);
		JsonNode before = view(this.admin);
		assertThat(before.get("state").asString()).isEqualTo("NONE");
		assertThat(before.get("trialAvailable").asBoolean()).isTrue();
		assertThat(before.get("trialDays").asInt()).isEqualTo(90);
		assertThat(before.get("studentCount").asInt()).isEqualTo(40);
		assertThat(entitledPlan()).isEqualTo("SCHOOL_FREE");

		JsonNode trial = trial(BAND_PLAN, 200);
		assertThat(trial.get("state").asString()).isEqualTo("TRIALING");
		assertThat(trial.get("planCode").asString()).isEqualTo(BAND_PLAN);
		assertThat(Duration.between(instant(trial, "periodStart"), instant(trial, "trialEndsAt"))).isEqualTo(Duration.ofDays(90));
		assertThat(trial.get("trialAvailable").asBoolean()).isFalse();
		assertThat(entitledPlan()).isEqualTo(BAND_PLAN);
		assertThat(errorCode(trial(BAND_PLAN, 409))).isEqualTo("school_billing.trial_used");

		// the trial has no grace: the day it ends the school is on the free plan again, whether or not the job ran
		this.clock.moveTo(instant(trial, "trialEndsAt").plus(Duration.ofMinutes(1)));
		assertThat(entitledPlan()).isEqualTo("SCHOOL_FREE");
		this.job.run();
		assertThat(state()).isEqualTo("EXPIRED");
		assertThat(notices(this.admin, "SCHOOL_PLAN_EXPIRED")).isEqualTo(1);
		this.job.run();
		assertThat(notices(this.admin, "SCHOOL_PLAN_EXPIRED")).isEqualTo(1);
		// nothing of the school was touched
		assertThat(view(this.admin).get("studentCount").asInt()).isEqualTo(40);
	}

	@Test
	void theTrialNeedsADayCountAPriceAndASchoolThatNeverHadAPlan() throws Exception {
		assertThat(errorCode(trial(BAND_PLAN, 422))).isEqualTo("school_billing.no_price");
		bandPrice();
		setting("school_billing.trial_days", 0);
		assertThat(view(this.admin).get("trialAvailable").asBoolean()).isFalse();
		assertThat(errorCode(trial(BAND_PLAN, 409))).isEqualTo("school_billing.trial_unavailable");
		setting("school_billing.trial_days", 30);
		// a school a platform administrator once gave a plan by hand is not new
		call(HttpMethod.PUT, "/api/v1/platform/schools/" + this.school + "/subscription", platformAdmin(),
				java.util.Map.of("planCode", "SCHOOL_PREMIUM", "status", "ACTIVE", "currentPeriodEnd", this.clock.instant().plus(Duration.ofDays(1)).toString()), 200);
		assertThat(errorCode(trial(BAND_PLAN, 409))).isEqualTo("school_billing.trial_used");
		JsonNode manual = view(this.admin);
		assertThat(manual.get("state").asString()).isEqualTo("MANUAL");
		assertThat(manual.get("blocked").asString()).isEqualTo("MANAGED_BY_PLATFORM");
		assertThat(errorCode(invoice(BAND_PLAN, 409))).isEqualTo("school_billing.managed_by_platform");
	}

	@Test
	void theInvoiceIsPricedForTheStudentsCountedWhenItIsIssuedAndKeepsThatPrice() throws Exception {
		bandPrice();
		addStudents(this.school, 120);
		// two students who do not count: one pending, one withdrawn
		this.jdbc.update("update school_students set status = 'PENDING' where id = (select id from school_students where school_id = ? limit 1)", this.school);
		this.jdbc.update("update school_students set status = 'WITHDRAWN' where id = (select id from school_students where school_id = ? and status = 'ACTIVE' limit 1)",
				this.school);
		JsonNode issued = invoice(BAND_PLAN, 201);
		assertThat(issued.get("subscriberType").asString()).isEqualTo("SCHOOL");
		assertThat(issued.get("subscriberId").asString()).isEqualTo(this.school.toString());
		assertThat(issued.get("studentCount").asInt()).isEqualTo(118);
		assertThat(issued.get("pricingMode").asString()).isEqualTo("BAND");
		assertThat(issued.get("billingPeriod").asString()).isEqualTo("YEARLY");
		assertThat(issued.get("currencyCode").asString()).isEqualTo(CURRENCY);
		assertThat(issued.get("standardAmountMinor").asLong()).isEqualTo(15_000_000L);
		assertThat(issued.get("sizeDiscountMinor").asLong()).isEqualTo(750_000L);
		assertThat(issued.get("schoolDiscountMinor").asLong()).isZero();
		assertThat(issued.get("amountMinor").asLong()).isEqualTo(14_250_000L);
		assertThat(issued.get("status").asString()).isEqualTo("ISSUED");

		// the school grows past the band: the open invoice keeps the size and the price it was issued with
		addStudents(this.school, 400);
		JsonNode again = invoice(BAND_PLAN, 200);
		assertThat(again.get("id").asString()).isEqualTo(issued.get("id").asString());
		assertThat(again.get("amountMinor").asLong()).isEqualTo(14_250_000L);
		assertThat(view(this.admin).get("openInvoice").get("id").asString()).isEqualTo(issued.get("id").asString());

		// asking for another plan replaces the open one (nobody was paying it)
		perStudentPrice();
		JsonNode other = invoice(PER_STUDENT_PLAN, 201);
		assertThat(invoiceStatus(uuid(issued, "id"))).isEqualTo("VOID");
		assertThat(other.get("studentCount").asInt()).isEqualTo(518);
		// 200 x 250 + 318 x 250 x 0.9
		assertThat(other.get("amountMinor").asLong()).isEqualTo(5_000_000L + 7_155_000L);
		assertThat(this.jdbc.queryForObject("select void_reason_code from platform_invoices where id = ?", String.class, uuid(issued, "id")))
			.isEqualTo("REPLACED");
	}

	@Test
	void payingBuysAYearInTheSchoolsZoneAndTheEntitlementsAtOnceAndTheReceiptSaysWhat() throws Exception {
		bandPrice();
		addStudents(this.school, 10);
		Instant paidAt = this.clock.instant();
		JsonNode paid = buy(BAND_PLAN);
		assertThat(paid.get("status").asString()).isEqualTo("PAID");
		assertThat(paid.get("providerCode").asString()).isEqualTo("SIMULATED");
		assertThat(paid.get("studentCount").asInt()).isEqualTo(10);
		assertThat(paid.get("amountMinor").asLong()).isEqualTo(5_000_000L);
		LocalDate start = LocalDate.ofInstant(paidAt, zone());
		assertThat(LocalDate.parse(paid.get("periodStart").asString())).isBetween(start, start.plusDays(1));
		assertThat(LocalDate.parse(paid.get("periodEnd").asString())).isEqualTo(LocalDate.parse(paid.get("periodStart").asString()).plusYears(1));

		JsonNode v = view(this.admin);
		assertThat(v.get("state").asString()).isEqualTo("ACTIVE");
		assertThat(v.get("planCode").asString()).isEqualTo(BAND_PLAN);
		assertThat(ZonedDateTime.ofInstant(instant(v, "periodEnd"), zone()).toLocalDate())
			.isEqualTo(ZonedDateTime.ofInstant(instant(v, "periodStart"), zone()).toLocalDate().plusYears(1));
		assertThat(Duration.between(instant(v, "periodEnd"), instant(v, "graceEndsAt"))).isEqualTo(Duration.ofDays(30));
		assertThat(entitledPlan()).isEqualTo(BAND_PLAN);
		assertThat(notices(this.admin, "SCHOOL_PLAN_PAID")).isEqualTo(1);
		// the notice names the school and nothing about money
		String body = this.jdbc.queryForObject("select body from notifications where user_id = ? and type_code = 'SCHOOL_PLAN_PAID'", String.class,
				this.admin.userId());
		assertThat(body).doesNotContain("50").doesNotContain(CURRENCY).doesNotContain(BAND_PLAN);
		// the payment went to the platform, never to the school
		assertThat(this.jdbc.queryForObject("select count(*) from payments where platform_invoice_id = ? and school_id is null", Integer.class, uuid(paid, "id")))
			.isEqualTo(1);
		assertThat(call(HttpMethod.GET, billing(this.school) + "/invoices", this.admin, null, 200).get("items")).hasSize(1);
	}

	@Test
	void payingDuringTheTrialStartsTheYearWhenTheTrialEndsAndARenewalFollowsTheYearInForce() throws Exception {
		bandPrice();
		JsonNode trial = trial(BAND_PLAN, 200);
		Instant trialEnd = instant(trial, "trialEndsAt");
		this.clock.advance(Duration.ofDays(10));
		buy(BAND_PLAN);
		JsonNode v = view(this.admin);
		assertThat(v.get("state").asString()).isEqualTo("ACTIVE");
		assertThat(instant(v, "periodEnd")).isEqualTo(ZonedDateTime.ofInstant(trialEnd, zone()).plusYears(1).toInstant());

		// the next year may be paid any time during this one, and starts where it ends; then nothing more ahead
		this.clock.advance(Duration.ofDays(100));
		Instant end = instant(v, "periodEnd");
		buy(BAND_PLAN);
		JsonNode renewed = view(this.admin);
		assertThat(instant(renewed, "periodEnd")).isEqualTo(ZonedDateTime.ofInstant(end, zone()).plusYears(1).toInstant());
		assertThat(renewed.get("blocked").asString()).isEqualTo("PAID_AHEAD");
		assertThat(errorCode(invoice(BAND_PLAN, 409))).isEqualTo("school_billing.paid_ahead");
	}

	@Test
	void theSchoolKeepsItsPlanThroughTheGraceThenFallsBackToTheFreePlanWithItsDataKept() throws Exception {
		bandPrice();
		addStudents(this.school, 5);
		buy(BAND_PLAN);
		JsonNode v = view(this.admin);
		Instant end = instant(v, "periodEnd");
		Instant graceEnds = instant(v, "graceEndsAt");

		// reminders before the end: 30, 7 and 1 days (the nearest offset reached, once each)
		this.clock.moveTo(end.minus(Duration.ofDays(40)));
		this.job.run();
		assertThat(notices(this.admin, "SCHOOL_PLAN_ENDING")).isZero();
		this.clock.moveTo(end.minus(Duration.ofDays(29)));
		this.job.run();
		this.job.run();
		assertThat(notices(this.admin, "SCHOOL_PLAN_ENDING")).isEqualTo(1);
		this.clock.moveTo(end.minus(Duration.ofDays(6)));
		this.job.run();
		assertThat(notices(this.admin, "SCHOOL_PLAN_ENDING")).isEqualTo(2);

		// the year ended without a payment: the plan is kept (job or not) and the state says GRACE
		this.clock.moveTo(end.plus(Duration.ofHours(1)));
		assertThat(entitledPlan()).isEqualTo(BAND_PLAN);
		assertThat(state()).isEqualTo("GRACE");
		this.job.run();
		assertThat(this.jdbc.queryForObject("select status from subscriptions where school_id = ? and billing_managed", String.class, this.school))
			.isEqualTo("PAST_DUE");
		assertThat(notices(this.admin, "SCHOOL_PLAN_GRACE")).isEqualTo(1);
		assertThat(entitledPlan()).isEqualTo(BAND_PLAN);

		// the grace ended: the free plan, even before the job, and nothing deleted
		this.clock.moveTo(graceEnds.plus(Duration.ofMinutes(5)));
		assertThat(entitledPlan()).isEqualTo("SCHOOL_FREE");
		this.job.run();
		assertThat(state()).isEqualTo("EXPIRED");
		assertThat(notices(this.admin, "SCHOOL_PLAN_EXPIRED")).isEqualTo(1);
		assertThat(view(this.admin).get("studentCount").asInt()).isEqualTo(5);

		// paying again starts a new year now
		Instant now = this.clock.instant();
		buy(BAND_PLAN);
		JsonNode again = view(this.admin);
		assertThat(again.get("state").asString()).isEqualTo("ACTIVE");
		assertThat(instant(again, "periodStart")).isAfterOrEqualTo(now.minusSeconds(1));
		assertThat(entitledPlan()).isEqualTo(BAND_PLAN);
	}

	@Test
	void payingDuringTheGracePaysForTheGraceDaysAndKeepsTheYearsInStep() throws Exception {
		bandPrice();
		buy(BAND_PLAN);
		Instant end = instant(view(this.admin), "periodEnd");
		this.clock.moveTo(end.plus(Duration.ofDays(10)));
		this.job.run();
		buy(BAND_PLAN);
		JsonNode v = view(this.admin);
		assertThat(v.get("state").asString()).isEqualTo("ACTIVE");
		assertThat(instant(v, "periodEnd")).isEqualTo(ZonedDateTime.ofInstant(end, zone()).plusYears(1).toInstant());
	}

	@Test
	void aPaidYearKeepsItsPlanUntilItEnds() throws Exception {
		bandPrice();
		perStudentPrice();
		addStudents(this.school, 10);
		buy(BAND_PLAN);
		assertThat(errorCode(invoice(PER_STUDENT_PLAN, 409))).isEqualTo("school_billing.plan_change_unsupported");
		// in the grace a school may choose another plan for the next year
		this.clock.moveTo(instant(view(this.admin), "periodEnd").plus(Duration.ofDays(1)));
		buy(PER_STUDENT_PLAN);
		assertThat(view(this.admin).get("planCode").asString()).isEqualTo(PER_STUDENT_PLAN);
		assertThat(entitledPlan()).isEqualTo(PER_STUDENT_PLAN);
	}

	@Test
	void aReversalTakesBackTheYearItBoughtAndTheSchoolIsOnTheFreePlanAgain() throws Exception {
		bandPrice();
		JsonNode paid = buy(BAND_PLAN);
		call(HttpMethod.POST, PLATFORM_BILLING + "/invoices/" + paid.get("id").asString() + "/void", this.admin, java.util.Map.of("reasonCode", "REFUNDED"), 403);
		call(HttpMethod.POST, PLATFORM_BILLING + "/invoices/" + paid.get("id").asString() + "/void", platformAdmin(), java.util.Map.of("reasonCode", "REFUNDED"),
				200);
		assertThat(invoiceStatus(uuid(paid, "id"))).isEqualTo("VOID");
		assertThat(entitledPlan()).isEqualTo("SCHOOL_FREE");
		assertThat(state()).isEqualTo("EXPIRED");
		assertThat(notices(this.admin, "SCHOOL_PLAN_EXPIRED")).isEqualTo(1);
	}

	@Test
	void aSuccessDeliveredTwiceIsAppliedOnceAndAnUnpaidInvoiceExpires() throws Exception {
		bandPrice();
		JsonNode issued = invoice(BAND_PLAN, 201);
		UUID invoiceId = uuid(issued, "id");
		UUID payment = uuid(startPayment(this.admin, invoiceId, 201), "id");
		// a second click resumes the same payment
		assertThat(uuid(startPayment(this.admin, invoiceId, 200), "id")).isEqualTo(payment);
		this.provider.succeed(reference(payment));
		call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", this.admin, null, 200);
		call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", this.admin, null, 200);
		awaitInvoice(invoiceId, "PAID");
		assertThat(this.jdbc.queryForObject("select count(*) from platform_invoice_payments where invoice_id = ?", Integer.class, invoiceId)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from subscriptions where school_id = ? and billing_managed", Integer.class, this.school))
			.isEqualTo(1);

		// another invoice left unpaid past its last valid day is void
		this.clock.moveTo(instant(view(this.admin), "periodEnd").minus(Duration.ofDays(20)));
		JsonNode next = invoice(BAND_PLAN, 201);
		this.clock.advance(Duration.ofDays(31));
		JsonNode fresh = invoice(BAND_PLAN, 201);
		assertThat(fresh.get("id").asString()).isNotEqualTo(next.get("id").asString());
		assertThat(invoiceStatus(uuid(next, "id"))).isEqualTo("VOID");
	}

}
