package com.nemaz.school.tutors;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M27 part B: the directory follows the subscription. Only a VERIFIED, approved tutor with a trial, a paid period or the grace after
 * one appears (search, profile and photo use one SQL definition); an expired one does not; paying buys a listing and never rank; and
 * the limits against scraping are platform settings.
 */
@IntegrationTest
class TutorListingDirectoryTest extends TutorListingTestSupport {

	private static final String DIR = TutorDirectoryAccessTest.DIR;

	private static int counter;

	private static synchronized String tag() {
		return "zq" + System.nanoTime() + (counter++);
	}

	/** An approved tutor whose only subject is the tag (so a search for it finds only the tutors of this test). */
	private Persona tagged(String label, String tag) throws Exception {
		Persona tutor = approved(label);
		call(HttpMethod.PUT, TUTORS + "/me/subjects", tutor, map("subjects", List.of(tag)), 200);
		approveListing(tutor);
		return tutor;
	}

	/** Replaces the tutor's runs with one of the given status; the end and the grace are days from now (negative: in the past). */
	private void run(Persona tutor, String status, int endDays, int graceDays) {
		this.jdbc.update("delete from subscriptions where tutor_id = ?", tutor.userId());
		this.jdbc.update("""
				insert into subscriptions (plan_id, subscriber_type, tutor_id, status, current_period_start, current_period_end, grace_ends_at)
				select id, 'TUTOR', ?, ?, now() - interval '60 days', now() + make_interval(days => ?), now() + make_interval(days => ?)
				  from subscription_plans where code = 'TUTOR_PRO'""", tutor.userId(), status, endDays, graceDays);
	}

	private List<String> ids(Persona who, String query) throws Exception {
		JsonNode page = call(HttpMethod.GET, DIR + "/search" + query, who, null, 200);
		List<String> ids = new ArrayList<>();
		page.get("items").forEach((card) -> ids.add(card.get("tutorId").asString()));
		return ids;
	}

	@Test
	void onlyATrialAPaidPeriodOrTheGraceAfterOneShowsTheTutorAndALapsedRunDoesNot() throws Exception {
		String tag = tag();
		Persona tutor = tagged("dir-tutor", tag);
		Persona family = family("dir-family");
		String me = tutor.userId().toString();
		assertThat(ids(family, "?q=" + tag)).as("approved but never subscribed").isEmpty();
		call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null, 404);

		// (status, days until the period ends, days until the listing stops showing) -> shown?
		record Case(String status, int end, int grace, boolean shown) {
		}
		for (Case c : List.of(new Case("TRIALING", 5, 5, true), new Case("TRIALING", -1, -1, false), new Case("ACTIVE", 20, 27, true),
				new Case("ACTIVE", -2, 5, true), new Case("PAST_DUE", -2, 5, true), new Case("PAST_DUE", -9, -2, false), new Case("ACTIVE", -9, -2, false),
				new Case("EXPIRED", -9, 5, false), new Case("CANCELLED", 20, 27, false))) {
			run(tutor, c.status(), c.end(), c.grace());
			assertThat(ids(family, "?q=" + tag).contains(me)).as(c.toString()).isEqualTo(c.shown());
			call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null, c.shown() ? 200 : 404);
		}

		// the subscription never replaces the rest: a suspended or unverified tutor with a paid run is still not shown
		run(tutor, "ACTIVE", 20, 27);
		assertThat(ids(family, "?q=" + tag)).contains(me);
		call(HttpMethod.POST, REVIEW + "/" + tutor.userId() + "/suspend", reviewer("dir-r"), map("reasonCode", "OTHER"), 204);
		assertThat(ids(family, "?q=" + tag)).isEmpty();
		call(HttpMethod.POST, REVIEW + "/" + tutor.userId() + "/reinstate", reviewer("dir-r"), null, 204);
		assertThat(ids(family, "?q=" + tag)).contains(me);
		// a tutor's subscription of another tutor does not count
		Persona other = tagged("dir-other", tag);
		assertThat(ids(family, "?q=" + tag)).containsExactly(me);
		assertThat(other.userId()).isNotEqualTo(tutor.userId());
	}

	@Test
	void payingBuysAListingAndNeverRankSoTheOrderIgnoresTheSubscription() throws Exception {
		String tag = tag();
		Persona recent = tagged("rank-recent", tag);
		Persona middle = tagged("rank-middle", tag);
		Persona old = tagged("rank-old", tag);
		Instant now = Instant.now();
		this.jdbc.update("update tutor_profiles set last_active_at = ? where user_id = ?", Timestamp.from(now), recent.userId());
		this.jdbc.update("update tutor_profiles set last_active_at = ? where user_id = ?", Timestamp.from(now.minus(7, ChronoUnit.DAYS)), middle.userId());
		this.jdbc.update("update tutor_profiles set last_active_at = ? where user_id = ?", Timestamp.from(now.minus(21, ChronoUnit.DAYS)), old.userId());
		Persona family = family("rank-family");
		List<String> expected = List.of(recent.userId().toString(), middle.userId().toString(), old.userId().toString());

		// the most active tutor only in the grace, the least active one with ten years paid: the order is still activity
		run(recent, "PAST_DUE", -2, 5);
		run(middle, "TRIALING", 3, 3);
		run(old, "ACTIVE", 3650, 3657);
		assertThat(ids(family, "?q=" + tag)).containsExactlyElementsOf(expected);
		// and the other way round
		run(recent, "TRIALING", 1, 1);
		run(middle, "ACTIVE", 3650, 3657);
		run(old, "PAST_DUE", -2, 5);
		assertThat(ids(family, "?q=" + tag)).containsExactlyElementsOf(expected);
		JsonNode page = call(HttpMethod.GET, DIR + "/search?q=" + tag, family, null, 200);
		assertThat(page.get("ordering").get("paidPlacement").asBoolean()).isFalse();
		assertThat(page.get("ordering").get("factors").valueStream().map(JsonNode::asString).toList()).containsExactly("RELEVANCE", "RECENT_ACTIVITY", "DAILY_ROTATION");
		// no card carries anything about money or the subscription
		assertThat(page.toString()).doesNotContain("subscription").doesNotContain("trial").doesNotContain("grace").doesNotContain("amountMinor");

		// equal on both factors: the rotation (not the subscription) decides, and it does not change when a tutor pays
		this.jdbc.update("update tutor_profiles set last_active_at = ? where user_id in (?, ?)", Timestamp.from(now), middle.userId(), old.userId());
		run(middle, "ACTIVE", 20, 27);
		run(old, "TRIALING", 2, 2);
		List<String> tie = ids(family, "?q=" + tag + "&limit=20").stream().filter((id) -> !id.equals(recent.userId().toString())).toList();
		run(middle, "TRIALING", 2, 2);
		run(old, "ACTIVE", 3650, 3657);
		assertThat(ids(family, "?q=" + tag + "&limit=20").stream().filter((id) -> !id.equals(recent.userId().toString())).toList()).containsExactlyElementsOf(tie);
	}

	@Test
	void theTutorsOwnPreviewSaysWhyTheListingIsNotInTheDirectoryYet() throws Exception {
		price(100_000);
		Persona tutor = approved("preview-sub");
		JsonNode none = call(HttpMethod.GET, TUTORS + "/me/directory-preview", tutor, null, 200);
		assertThat(none.get("visible").asBoolean()).isFalse();
		assertThat(none.get("hiddenReasons").valueStream().map(JsonNode::asString).toList()).containsExactly("NO_SUBSCRIPTION");
		pay(tutor);
		assertThat(call(HttpMethod.GET, TUTORS + "/me/directory-preview", tutor, null, 200).get("visible").asBoolean()).isTrue();
		this.jdbc.update("""
				update subscriptions set status = 'EXPIRED', current_period_start = now() - interval '80 days', current_period_end = now() - interval '40 days',
				       grace_ends_at = now() - interval '33 days' where tutor_id = ?""", tutor.userId());
		JsonNode ended = call(HttpMethod.GET, TUTORS + "/me/directory-preview", tutor, null, 200);
		assertThat(ended.get("visible").asBoolean()).isFalse();
		assertThat(ended.get("hiddenReasons").valueStream().map(JsonNode::asString).toList()).containsExactly("SUBSCRIPTION_ENDED");
	}

	@Test
	void theSearchLimitsArePlatformSettingsWithTheirDefaults() throws Exception {
		SettingScope country = SettingScope.country(COUNTRY);
		assertThat(this.settings.getInt("tutor_directory.search_per_hour", country)).contains(60);
		assertThat(this.settings.getInt("tutor_directory.search_per_day", country)).contains(300);
		assertThat(this.settings.getInt("tutor_directory.profile_reads_per_hour", country)).contains(200);

		setting("tutor_directory.search_per_hour", 5);
		Persona family = family("limit-hour");
		for (int i = 0; i < 5; i++) {
			call(HttpMethod.GET, DIR + "/search?q=nothing", family, null, 200);
		}
		assertThat(code(call(HttpMethod.GET, DIR + "/search?q=nothing", family, null, 429))).isEqualTo("tutor.rate_limited");
		// a platform administrator raises it and the next search is allowed (the same window, a higher limit)
		setting("tutor_directory.search_per_hour", 600);
		call(HttpMethod.GET, DIR + "/search?q=nothing", family, null, 200);

		setting("tutor_directory.search_per_day", 20);
		Persona busy = family("limit-day");
		for (int i = 0; i < 20; i++) {
			call(HttpMethod.GET, DIR + "/search?q=nothing", busy, null, 200);
		}
		assertThat(code(call(HttpMethod.GET, DIR + "/search?q=nothing", busy, null, 429))).isEqualTo("tutor.rate_limited");

		// profile reads
		setting("tutor_directory.profile_reads_per_hour", 20);
		Persona reader = family("limit-profile");
		UUID nobody = UUID.randomUUID();
		for (int i = 0; i < 20; i++) {
			call(HttpMethod.GET, DIR + "/tutors/" + nobody, reader, null, 404);
		}
		call(HttpMethod.GET, DIR + "/tutors/" + nobody, reader, null, 429);
	}

}
