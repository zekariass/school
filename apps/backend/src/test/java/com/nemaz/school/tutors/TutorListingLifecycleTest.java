package com.nemaz.school.tutors;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M27 part B: the lifecycle of a tutor's listing subscription (D35) with its dates read from the clock and its numbers from settings:
 * a trial once per tutor, a paid period, the grace after a missed payment, then hidden with the data kept, and relisted on payment
 * without a new review. What shows in the directory follows the clock, never only the status a job last wrote.
 */
@IntegrationTest
class TutorListingLifecycleTest extends TutorListingTestSupport {

	private Instant instant(JsonNode node, String field) {
		return Instant.parse(node.get(field).asString());
	}

	private String runStatus(Persona tutor) {
		return this.jdbc.queryForObject("select status from subscriptions where tutor_id = ? order by created_at desc, id desc limit 1", String.class,
				tutor.userId());
	}

	@Test
	void aTrialStartsOnceShowsTheListingAndEndsWithoutAGrace() throws Exception {
		price(150_000);
		Persona tutor = approved("trial-tutor");
		Persona family = family("trial-family");
		// approved by a reviewer but not subscribed: not in the directory
		assertThat(visible(family, tutor)).isFalse();
		JsonNode before = subscription(tutor);
		assertThat(before.get("state").asString()).isEqualTo("NONE");
		assertThat(before.get("visible").asBoolean()).isFalse();
		assertThat(before.get("trialAvailable").asBoolean()).isTrue();
		assertThat(before.get("trialDays").asInt()).isEqualTo(14);
		assertThat(before.get("canSubscribe").asBoolean()).isTrue();
		assertThat(before.get("price").get("amountMinor").asLong()).isEqualTo(150_000);
		assertThat(before.get("price").get("currencyCode").asString()).isEqualTo(CURRENCY);
		assertThat(before.get("price").get("billingPeriod").asString()).isEqualTo("MONTHLY");

		JsonNode started = startTrial(tutor);
		assertThat(started.get("state").asString()).isEqualTo("TRIALING");
		assertThat(started.get("visible").asBoolean()).isTrue();
		assertThat(Duration.between(instant(started, "periodStart"), instant(started, "periodEnd"))).isEqualTo(Duration.ofDays(14));
		assertThat(started.has("graceEndsAt")).isFalse();
		assertThat(visible(family, tutor)).isTrue();
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", tutor, null, 409))).isEqualTo("tutor.trial_used");
		assertThat(subscription(tutor).get("trialAvailable").asBoolean()).isFalse();

		// the reminder: the nearest offset reached (7 and 1 days by default), once
		this.clock.advance(Duration.ofDays(13).plusHours(2));
		this.job.run();
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_ENDING")).isEqualTo(1);
		assertThat(visible(family, tutor)).isTrue();

		// the trial is over: hidden at once, before any job ran (the listing follows the clock), and no grace after a trial
		this.clock.advance(Duration.ofDays(1));
		assertThat(runStatus(tutor)).isEqualTo("TRIALING");
		assertThat(visible(family, tutor)).isFalse();
		assertThat(state(tutor)).isEqualTo("EXPIRED");
		this.job.run();
		assertThat(runStatus(tutor)).isEqualTo("EXPIRED");
		assertThat(notices(tutor, "TUTOR_LISTING_EXPIRED")).isEqualTo(1);
		assertThat(notices(tutor, "TUTOR_LISTING_GRACE")).isZero();
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_EXPIRED")).isEqualTo(1);
		// once per tutor, whatever happened to it; the data is kept
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", tutor, null, 409))).isEqualTo("tutor.trial_used");
		assertThat(call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200).get("headline").asString()).isEqualTo("Maths for everyone");
	}

	@Test
	void theTrialLengthIsASettingWithinItsFloorsAndZeroMeansNoTrial() throws Exception {
		price(100_000);
		setting("tutor_listing.trial_days", 3);
		Persona tutor = approved("trial-days");
		JsonNode started = startTrial(tutor);
		assertThat(Duration.between(instant(started, "periodStart"), instant(started, "periodEnd"))).isEqualTo(Duration.ofDays(3));

		setting("tutor_listing.trial_days", 0);
		Persona other = approved("trial-none");
		assertThat(subscription(other).get("trialAvailable").asBoolean()).isFalse();
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", other, null, 409))).isEqualTo("tutor.trial_unavailable");

		// the ceiling and the floors are the definition's, enforced by the platform settings API for every administrator
		for (Object[] bad : new Object[][] { { "tutor_listing.trial_days", 91 }, { "tutor_listing.trial_days", -1 }, { "tutor_listing.grace_days", 0 },
				{ "tutor_listing.grace_days", 31 }, { "tutor_listing.invoice_valid_days", 0 }, { "tutor_directory.search_per_hour", 4 },
				{ "tutor_directory.search_per_hour", 601 }, { "tutor_listing.renewal_reminder_days", List.of(0) },
				{ "tutor_listing.renewal_reminder_days", List.of(1, 2, 3, 4, 5, 6) }, { "tutor_listing.grace_reminder_days", List.of(31) } }) {
			call(HttpMethod.PUT, "/api/v1/platform/settings", admin(), map("key", bad[0], "scope", map("type", "PLATFORM"), "value", bad[1]), 400);
		}
		// a country's own value wins over the platform's
		call(HttpMethod.PUT, "/api/v1/platform/settings", admin(), map("key", "tutor_listing.trial_days", "scope", map("type", "COUNTRY", "countryCode", COUNTRY), "value", 5), 200);
		this.caches.getCache("school-configuration").clear();
		assertThat(subscription(other).get("trialDays").asInt()).isEqualTo(5);
	}

	@Test
	void aCountryWithoutAPriceCannotBeSubscribedATrialIncluded() throws Exception {
		Persona tutor = approved("no-price");
		JsonNode view = subscription(tutor);
		assertThat(view.has("price")).isFalse();
		assertThat(view.get("canSubscribe").asBoolean()).isFalse();
		assertThat(view.get("blocked").asString()).isEqualTo("NO_PRICE");
		assertThat(view.get("trialAvailable").asBoolean()).isFalse();
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", tutor, null, 422))).isEqualTo("tutor.subscription_no_price");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/invoices", tutor, null, 422))).isEqualTo("tutor.subscription_no_price");
		JsonNode created = price(120_000);
		assertThat(subscription(tutor).get("canSubscribe").asBoolean()).isTrue();
		// the platform retires the price: the country cannot be subscribed again
		call(HttpMethod.POST, BILLING + "/plans/" + PLAN + "/prices/" + created.get("id").asString() + "/retire", admin(), null, 200);
		assertThat(subscription(tutor).get("blocked").asString()).isEqualTo("NO_PRICE");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", tutor, null, 422))).isEqualTo("tutor.subscription_no_price");
	}

	@Test
	void onlyAVerifiedTutorWithAnApprovedListingMayStartAndASuspendedOneNever() throws Exception {
		price(100_000);
		Persona unverified = tutor("start-unverified");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", unverified, null, 409))).isEqualTo("tutor.not_verified");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/invoices", unverified, null, 409))).isEqualTo("tutor.not_verified");
		Persona verifiedOnly = verified("start-verified").tutor();
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", verifiedOnly, null, 409))).isEqualTo("tutor.subscription_listing_not_approved");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/invoices", verifiedOnly, null, 409))).isEqualTo("tutor.subscription_listing_not_approved");
		Persona suspended = approved("start-suspended");
		call(HttpMethod.POST, REVIEW + "/" + suspended.userId() + "/suspend", reviewer("start-r"), map("reasonCode", "OTHER"), 204);
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/trial", suspended, null, 403))).isEqualTo("tutor.suspended");
		assertThat(subscription(suspended).get("blocked").asString()).isEqualTo("SUSPENDED");
		// a person who is not a tutor, a student's account included, meets "no profile"
		assertThat(code(call(HttpMethod.GET, SUBSCRIPTION, adult("start-nobody"), null, 404))).isEqualTo("tutor.profile_not_found");
	}

	@Test
	void aMissedPaymentHasAGraceThenHidesTheListingAndPayingListsItAgainWithoutAReview() throws Exception {
		price(200_000);
		Persona tutor = approved("grace-tutor");
		Persona family = family("grace-family");
		pay(tutor);
		JsonNode paid = subscription(tutor);
		assertThat(paid.get("state").asString()).isEqualTo("ACTIVE");
		assertThat(visible(family, tutor)).isTrue();
		Instant end = instant(paid, "periodEnd");
		Instant graceEnds = instant(paid, "graceEndsAt");
		assertThat(Duration.between(end, graceEnds)).isEqualTo(Duration.ofDays(7));
		int reviewsBefore = count("select count(*) from audit_logs where action = 'tutor.listing.decision' and target_id = ?", tutor.userId());

		// the paid period is over: the grace starts (the listing still shows, even before the job notices)
		this.clock.moveTo(end.plus(Duration.ofHours(1)));
		assertThat(state(tutor)).isEqualTo("GRACE");
		assertThat(visible(family, tutor)).isTrue();
		assertThat(runStatus(tutor)).isEqualTo("ACTIVE");
		this.job.run();
		assertThat(runStatus(tutor)).isEqualTo("PAST_DUE");
		assertThat(notices(tutor, "TUTOR_LISTING_GRACE")).isEqualTo(1);
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_GRACE")).isEqualTo(1);
		assertThat(visible(family, tutor)).isTrue();

		// the grace is over: hidden (before and after the job), the data and the approval kept
		this.clock.moveTo(graceEnds.plus(Duration.ofHours(1)));
		assertThat(visible(family, tutor)).isFalse();
		assertThat(state(tutor)).isEqualTo("EXPIRED");
		this.job.run();
		assertThat(runStatus(tutor)).isEqualTo("EXPIRED");
		assertThat(notices(tutor, "TUTOR_LISTING_EXPIRED")).isEqualTo(1);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("LISTED");
		assertThat(call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200).get("headline").asString()).isEqualTo("Maths for everyone");

		// paying again lists the tutor at once: no new review, the period starts now
		Instant paidAt = this.clock.instant();
		pay(tutor);
		assertThat(visible(family, tutor)).isTrue();
		assertThat(state(tutor)).isEqualTo("ACTIVE");
		JsonNode again = subscription(tutor);
		assertThat(Duration.between(paidAt, instant(again, "periodStart")).abs()).isLessThan(Duration.ofMinutes(1));
		assertThat(count("select count(*) from audit_logs where action = 'tutor.listing.decision' and target_id = ?", tutor.userId())).isEqualTo(reviewsBefore);
		assertThat(count("select count(*) from subscriptions where tutor_id = ? and status in ('TRIALING', 'ACTIVE', 'PAST_DUE')", tutor.userId())).isEqualTo(1);
		assertThat(count("select count(*) from subscriptions where tutor_id = ?", tutor.userId())).isEqualTo(2);
	}

	@Test
	void ifTheTextChangedWhileHiddenPayingStillNeedsTheReviewersApproval() throws Exception {
		price(200_000);
		Persona tutor = approved("changed-tutor");
		Persona family = family("changed-family");
		pay(tutor);
		Instant graceEnds = instant(subscription(tutor), "graceEndsAt");
		this.clock.moveTo(graceEnds.plus(Duration.ofHours(1)));
		this.job.run();
		assertThat(visible(family, tutor)).isFalse();
		// the tutor edits the headline while hidden: the new words need a review
		call(HttpMethod.PATCH, TUTORS + "/me", tutor, map("headline", "A new headline"), 200);
		assertThat(profileColumn(tutor, "listing_status")).isEqualTo("PENDING_REVIEW");
		// a renewal while the edit waits is allowed (they had subscribed before) but the listing stays hidden until it is approved
		pay(tutor);
		assertThat(state(tutor)).isEqualTo("ACTIVE");
		assertThat(visible(family, tutor)).isFalse();
		approveListing(tutor);
		assertThat(visible(family, tutor)).isTrue();
	}

	@Test
	void theGraceLengthIsASettingAndTheRunKeepsTheGraceItWasGiven() throws Exception {
		price(100_000);
		setting("tutor_listing.grace_days", 2);
		Persona tutor = approved("grace-days");
		pay(tutor);
		JsonNode view = subscription(tutor);
		assertThat(view.get("graceDays").asInt()).isEqualTo(2);
		assertThat(Duration.between(instant(view, "periodEnd"), instant(view, "graceEndsAt"))).isEqualTo(Duration.ofDays(2));
		// the platform lengthens it later: this run keeps what it was given, the next period gets the new value
		setting("tutor_listing.grace_days", 10);
		assertThat(Duration.between(instant(subscription(tutor), "periodEnd"), instant(subscription(tutor), "graceEndsAt"))).isEqualTo(Duration.ofDays(2));
		pay(tutor);
		JsonNode renewed = subscription(tutor);
		assertThat(Duration.between(instant(renewed, "periodEnd"), instant(renewed, "graceEndsAt"))).isEqualTo(Duration.ofDays(10));
	}

	@Test
	void renewingEarlyFollowsThePaidPeriodAndOnePeriodAheadIsTheMostATutorCanPay() throws Exception {
		price(100_000);
		Persona tutor = approved("ahead-tutor");
		pay(tutor);
		Instant firstEnd = instant(subscription(tutor), "periodEnd");
		// one period ahead is allowed (renewing early)
		pay(tutor);
		JsonNode renewed = subscription(tutor);
		// the run began once; the new period follows the end of the paid one, so nothing paid is lost
		assertThat(instant(renewed, "periodStart")).isBefore(firstEnd);
		assertThat(instant(renewed, "periodEnd")).isAfter(firstEnd.plus(Duration.ofDays(27)));
		// the paid invoice says the period that was really bought, one calendar month long
		assertThat(this.jdbc.queryForObject("select period_end - period_start from platform_invoices where status = 'PAID' order by issued_at desc limit 1",
				Integer.class)).isBetween(28, 31);
		// a third would be two ahead
		assertThat(renewed.get("canSubscribe").asBoolean()).isFalse();
		assertThat(renewed.get("blocked").asString()).isEqualTo("PAID_AHEAD");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/invoices", tutor, null, 409))).isEqualTo("tutor.subscription_paid_ahead");
	}

	@Test
	void aYearlyPlanIsBilledInCalendarYearsInTheTutorsCountryZone() throws Exception {
		price(100_000);
		Persona tutor = approved("yearly-tutor");
		assertThat(subscription(tutor).get("price").get("billingPeriod").asString()).isEqualTo("MONTHLY");
		call(HttpMethod.PATCH, BILLING + "/plans/" + PLAN, admin(), map("billingPeriod", "YEARLY"), 200);
		// the monthly price does not become a yearly one: until a price is set for the yearly period nobody can subscribe
		JsonNode unpriced = subscription(tutor);
		assertThat(unpriced.has("price")).isFalse();
		assertThat(unpriced.get("blocked").asString()).isEqualTo("NO_PRICE");
		assertThat(code(call(HttpMethod.POST, SUBSCRIPTION + "/invoices", tutor, null, 422))).isEqualTo("tutor.subscription_no_price");
		this.clock.advance(Duration.ofSeconds(2));
		price(900_000);
		pay(tutor);
		JsonNode view = subscription(tutor);
		long days = Duration.between(instant(view, "periodStart"), instant(view, "periodEnd")).toDays();
		assertThat(days).isBetween(364L, 367L);
		assertThat(view.get("price").get("billingPeriod").asString()).isEqualTo("YEARLY");
	}

	@Test
	void remindersFollowTheConfiguredOffsetsOncePerOffsetAndTheGraceHasItsOwn() throws Exception {
		price(100_000);
		setting("tutor_listing.renewal_reminder_days", List.of(10, 3));
		setting("tutor_listing.grace_reminder_days", List.of(2));
		Persona tutor = approved("remind-tutor");
		pay(tutor);
		JsonNode paid = subscription(tutor);
		Instant end = instant(paid, "periodEnd");
		this.clock.moveTo(end.minus(Duration.ofDays(20)));
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_ENDING")).isZero();
		this.clock.moveTo(end.minus(Duration.ofDays(9)));
		this.job.run();
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_ENDING")).isEqualTo(1);
		this.clock.moveTo(end.minus(Duration.ofDays(2)));
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_ENDING")).isEqualTo(2);
		// during the grace: the first notice at the lapse, a reminder two days before the grace ends
		this.clock.moveTo(end.plus(Duration.ofHours(2)));
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_GRACE")).isEqualTo(1);
		this.clock.moveTo(instant(paid, "graceEndsAt").minus(Duration.ofHours(20)));
		this.job.run();
		this.job.run();
		assertThat(notices(tutor, "TUTOR_LISTING_GRACE")).isEqualTo(2);
		// the notices carry no amount, plan or price
		assertThat(this.jdbc.queryForList("select title || ' ' || body from notifications where user_id = ?", String.class, tutor.userId()).toString())
			.doesNotContain("100000").doesNotContain("1000").doesNotContain(PLAN);
	}

	@Test
	void theTutorLifecycleEventsTellTheInquiryModuleWhenTheListingStopsOrReturns() throws Exception {
		price(100_000);
		Persona tutor = approved("event-tutor");
		TutorListingStatus status = this.listingStatus;
		assertThat(status.isContactable(tutor.userId())).isFalse();
		assertThat(status.contactable(List.of(tutor.userId(), UUID.randomUUID()))).isEmpty();
		pay(tutor);
		assertThat(status.isContactable(tutor.userId())).isTrue();
		assertThat(status.contactable(List.of(tutor.userId(), UUID.randomUUID()))).containsExactly(tutor.userId());
		List<TutorListingChanged> seen = this.events.of(TutorListingChanged.class).stream().filter((e) -> e.tutorId().equals(tutor.userId())).toList();
		assertThat(seen).extracting(TutorListingChanged::reason).contains(TutorListingChanged.Reason.SUBSCRIPTION_STARTED);
		assertThat(seen.getLast().contactable()).isTrue();
		Instant graceEnds = instant(subscription(tutor), "graceEndsAt");
		this.clock.moveTo(graceEnds.plus(Duration.ofHours(1)));
		this.job.run();
		assertThat(status.isContactable(tutor.userId())).isFalse();
		List<TutorListingChanged> later = this.events.of(TutorListingChanged.class).stream().filter((e) -> e.tutorId().equals(tutor.userId())).toList();
		assertThat(later.getLast().reason()).isEqualTo(TutorListingChanged.Reason.SUBSCRIPTION_EXPIRED);
		assertThat(later.getLast().contactable()).isFalse();
		// a suspension hides at once and says so
		pay(tutor);
		assertThat(status.isContactable(tutor.userId())).isTrue();
		call(HttpMethod.POST, REVIEW + "/" + tutor.userId() + "/suspend", reviewer("event-r"), map("reasonCode", "OTHER"), 204);
		assertThat(status.isContactable(tutor.userId())).isFalse();
		assertThat(this.events.of(TutorListingChanged.class).stream().anyMatch((e) -> e.tutorId().equals(tutor.userId())
				&& e.reason() == TutorListingChanged.Reason.SUSPENDED && !e.contactable())).isTrue();
	}

}
