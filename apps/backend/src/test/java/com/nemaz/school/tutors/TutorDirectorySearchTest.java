package com.nemaz.school.tutors;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingConsumer;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M26 search and the public profile: only verified, approved, unsuspended tutors of the caller's country appear, by search and by
 * id; the filters; the order (relevance, then the week of the latest change, then a daily rotation, never payment) and its keyset
 * paging; no contact data in any answer; and the limits against scraping.
 */
@IntegrationTest
class TutorDirectorySearchTest extends TutorTestSupport {

	private static final String DIR = TutorDirectoryAccessTest.DIR;

	@Autowired
	ControllableRateLimitStore store;

	@AfterEach
	void redisBack() {
		this.store.restore();
	}

	/** A word no other test uses, safe in a query. */
	private static String tag() {
		return "q" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
	}

	/** A verified tutor whose listing was set up by {@code setup} (while it is a draft) and then approved by a reviewer. */
	private Persona listedWith(String label, ThrowingConsumer<Persona> setup) throws Throwable {
		Persona tutor = verified(label).tutor();
		setup.accept(tutor);
		call(HttpMethod.POST, TUTORS + "/me/listing/submit", tutor, null, 200);
		approveListing(tutor);
		subscribe(tutor);
		return tutor;
	}

	private void subjects(Persona tutor, String... names) throws Exception {
		call(HttpMethod.PUT, TUTORS + "/me/subjects", tutor, map("subjects", List.of(names)), 200);
	}

	private void settings(Persona tutor, Object... keysAndValues) throws Exception {
		call(HttpMethod.PATCH, TUTORS + "/me/directory", tutor, map(keysAndValues), 200);
	}

	private JsonNode search(Persona who, String query) throws Exception {
		return call(HttpMethod.GET, DIR + "/search" + query, who, null, 200);
	}

	private static List<String> ids(JsonNode page) {
		List<String> ids = new ArrayList<>();
		page.get("items").forEach((card) -> ids.add(card.get("tutorId").asString()));
		return ids;
	}

	private Set<String> found(Persona who, String query) throws Exception {
		return new HashSet<>(ids(search(who, query)));
	}

	private static String id(Persona p) {
		return p.userId().toString();
	}

	// --- who appears ------------------------------------------------------------------------------------------------

	@Test
	void onlyAVerifiedApprovedTutorAppearsBySearchAndByIdAndLosesItWhenSuspendedOrChanged() throws Throwable {
		String tag = tag();
		Persona family = family("vis-family");
		// never verified
		Persona unverified = tutor("vis-unverified");
		subjects(unverified, tag + " one");
		// submitted for verification, not decided
		Persona pending = submitted("vis-pending").tutor();
		subjects(pending, tag + " two");
		// verified, listing still a draft
		Persona draft = verified("vis-draft").tutor();
		subjects(draft, tag + " three");
		// verified, listing waiting for review
		Persona waiting = verified("vis-waiting").tutor();
		subjects(waiting, tag + " four");
		call(HttpMethod.POST, TUTORS + "/me/listing/submit", waiting, null, 200);
		// in the directory
		Persona listed = listedWith("vis-listed", (t) -> subjects(t, tag + " five"));

		assertThat(found(family, "?q=" + tag)).containsExactly(id(listed));
		for (Persona hidden : List.of(unverified, pending, draft, waiting)) {
			assertThat(code(call(HttpMethod.GET, DIR + "/tutors/" + hidden.userId(), family, null, 404))).isEqualTo("tutor.directory_not_found");
		}
		call(HttpMethod.GET, DIR + "/tutors/" + listed.userId(), family, null, 200);

		// suspended by the platform: gone at once, and back when reinstated
		Persona reviewer = reviewer("vis-reviewer");
		call(HttpMethod.POST, REVIEW + "/" + listed.userId() + "/suspend", reviewer, map("reasonCode", "OTHER"), 204);
		assertThat(found(family, "?q=" + tag)).isEmpty();
		call(HttpMethod.GET, DIR + "/tutors/" + listed.userId(), family, null, 404);
		call(HttpMethod.POST, REVIEW + "/" + listed.userId() + "/reinstate", reviewer, null, 204);
		assertThat(found(family, "?q=" + tag)).containsExactly(id(listed));

		// a change of the words the reviewers approved takes the listing out of the directory until they approve the new ones
		call(HttpMethod.PATCH, TUTORS + "/me", listed, map("headline", "A headline nobody has seen yet"), 200);
		assertThat(found(family, "?q=" + tag)).isEmpty();
		call(HttpMethod.GET, DIR + "/tutors/" + listed.userId(), family, null, 404);
		approveListing(listed);
		assertThat(found(family, "?q=" + tag)).containsExactly(id(listed));
		assertThat(call(HttpMethod.GET, DIR + "/tutors/" + listed.userId(), family, null, 200).get("headline").asString()).isEqualTo("A headline nobody has seen yet");

		// any other listing state, an inactive account and a deleted one
		for (String state : List.of("PAUSED", "EXPIRED", "SUSPENDED", "DRAFT")) {
			this.jdbc.update("update tutor_profiles set listing_status = ? where user_id = ?", state, listed.userId());
			assertThat(found(family, "?q=" + tag)).as(state).isEmpty();
		}
		this.jdbc.update("update tutor_profiles set listing_status = 'LISTED' where user_id = ?", listed.userId());
		this.jdbc.update("update users set status = 'SUSPENDED' where id = ?", listed.userId());
		assertThat(found(family, "?q=" + tag)).isEmpty();
		this.jdbc.update("update users set status = 'ACTIVE', deleted_at = now() where id = ?", listed.userId());
		assertThat(found(family, "?q=" + tag)).isEmpty();
		this.jdbc.update("update users set deleted_at = null where id = ?", listed.userId());
		assertThat(found(family, "?q=" + tag)).containsExactly(id(listed));
	}

	// --- the profile ------------------------------------------------------------------------------------------------

	@Test
	void theProfileShowsTheApprovedListingAndNeverContactDataOrReviewData() throws Throwable {
		String tag = tag();
		UUID region = area("Region " + tag);
		UUID woreda = area("Woreda " + tag, region);
		Persona tutor = listedWith("profile-tutor", (t) -> {
			subjects(t, tag + " maths", tag + " physics");
			call(HttpMethod.PUT, TUTORS + "/me/languages", t, map("languages", List.of(map("languageCode", "en", "proficiency", "FLUENT"))), 200);
			call(HttpMethod.PUT, TUTORS + "/me/locations", t, map("locations", List.of(map("areaId", woreda, "neighbourhood", "Near the market"))), 200);
			call(HttpMethod.PUT, TUTORS + "/me/availability", t, map("slots", List.of(map("dayOfWeek", 2, "startTime", "16:00", "endTime", "18:30"),
					map("dayOfWeek", 4, "startTime", "09:00", "endTime", "10:00", "active", false))), 200);
			settings(t, "teachesOnline", true, "serviceRadiusKm", 15, "ageGroups", List.of("PRIMARY", "LOWER_SECONDARY"), "rateFromMinor", 30000, "rateUnit", "HOUR",
					"currencyCode", "ETB");
			call(HttpMethod.PATCH, TUTORS + "/me", t, map("photoMediaId", avatar(t, "READY"), "yearsExperience", 7), 200);
		});
		this.jdbc.update("update users set email = ? where id = ?", "private-" + tag + "@example.test", tutor.userId());
		String phone = this.jdbc.queryForObject("select phone_e164 from users where id = ?", String.class, tutor.userId());
		Persona family = family("profile-family");

		JsonNode profile = call(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null, 200);
		assertThat(profile.get("displayName").asString()).isEqualTo("profile-tutor");
		assertThat(profile.get("verified").asBoolean()).isTrue();
		assertThat(profile.get("headline").asString()).isEqualTo("Maths for everyone");
		assertThat(profile.get("bio").asString()).startsWith("Ten years");
		assertThat(profile.get("yearsExperience").asInt()).isEqualTo(7);
		assertThat(profile.get("photoMediaId").asString()).isNotBlank();
		assertThat(profile.get("subjects").findValuesAsString("name")).containsExactly(tag + " maths", tag + " physics");
		assertThat(profile.get("languages").get(0).get("languageCode").asString()).isEqualTo("en");
		JsonNode place = profile.get("locations").get(0);
		assertThat(place.get("area").get("name").get("en").asString()).isEqualTo("Woreda " + tag);
		assertThat(place.get("parents").get(0).get("name").get("en").asString()).isEqualTo("Region " + tag);
		assertThat(place.get("neighbourhood").asString()).isEqualTo("Near the market");
		assertThat(place.get("primary").asBoolean()).isTrue();
		JsonNode settings = profile.get("settings");
		assertThat(settings.get("teachesOnline").asBoolean()).isTrue();
		assertThat(settings.get("teachesInPerson").asBoolean()).isTrue();
		assertThat(settings.get("serviceRadiusKm").asInt()).isEqualTo(15);
		assertThat(settings.get("ageGroups")).hasSize(2);
		assertThat(settings.get("rate").get("fromMinor").asLong()).isEqualTo(30000);
		assertThat(settings.get("rate").get("unit").asString()).isEqualTo("HOUR");
		// only the windows the tutor keeps active are shown
		assertThat(profile.get("availability")).hasSize(1);
		assertThat(profile.get("availability").get(0).get("dayOfWeek").asInt()).isEqualTo(2);

		// nothing of contact, identity or review in the profile or in the card
		JsonNode card = search(family, "?q=" + tag).get("items").get(0);
		for (JsonNode answer : List.of(profile, card)) {
			String text = answer.toString();
			assertThat(text).doesNotContain(phone).doesNotContain(phone.substring(1)).doesNotContain("private-" + tag).doesNotContain("example.test");
			assertThat(fieldNames(answer)).noneMatch((name) -> name.toLowerCase(java.util.Locale.ROOT).matches(
					".*(phone|email|mail|address|document|note|reason|reviewer|birth|gender|username|latitude|longitude|qualification|country|adult|status|contentrev).*")
					// M44: the profile lists the VERIFIED qualifications (type, title, institution, year); the name is the only one allowed
					&& !name.equals("qualifications") && !name.equals("bookingUnavailableReason"));
		}
		// and what is under it is those four members only: no document, status, reason or note
		assertThat(profile.get("qualifications")).isNotNull();
	}

	private static List<String> fieldNames(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach((e) -> {
			names.add(e.getKey());
			names.addAll(fieldNames(e.getValue()));
		});
		if (node.isArray()) {
			node.forEach((child) -> names.addAll(fieldNames(child)));
		}
		return names;
	}

	// --- filters ----------------------------------------------------------------------------------------------------

	@Test
	void theFiltersEachNarrowTheResultsAndAllMustHold() throws Throwable {
		String tag = tag();
		UUID region = area("Region " + tag);
		UUID inner = area("Inner " + tag, region);
		UUID outer = area("Outer " + tag, region);
		UUID elsewhere = area("Elsewhere " + tag);
		Persona t1 = listedWith("filter-1", (t) -> {
			subjects(t, tag + "-algebra");
			call(HttpMethod.PUT, TUTORS + "/me/languages", t, map("languages", List.of(map("languageCode", "en", "proficiency", "FLUENT"))), 200);
			call(HttpMethod.PUT, TUTORS + "/me/locations", t, map("locations", List.of(map("areaId", inner))), 200);
			call(HttpMethod.PUT, TUTORS + "/me/availability", t, map("slots", List.of(map("dayOfWeek", 1, "startTime", "09:00", "endTime", "11:00"))), 200);
			settings(t, "teachesOnline", true, "teachesInPerson", false, "ageGroups", List.of("PRIMARY"), "rateFromMinor", 20000, "rateUnit", "HOUR", "currencyCode", "ETB");
		});
		Persona t2 = listedWith("filter-2", (t) -> {
			subjects(t, tag + "-biology");
			call(HttpMethod.PUT, TUTORS + "/me/languages", t, map("languages", List.of(map("languageCode", "am", "proficiency", "NATIVE"))), 200);
			call(HttpMethod.PUT, TUTORS + "/me/locations", t, map("locations", List.of(map("areaId", outer))), 200);
			call(HttpMethod.PUT, TUTORS + "/me/availability", t, map("slots", List.of(map("dayOfWeek", 3, "startTime", "15:00", "endTime", "17:00"))), 200);
			settings(t, "teachesOnline", false, "teachesInPerson", true, "ageGroups", List.of("UPPER_SECONDARY", "ADULT"), "rateFromMinor", 50000, "rateUnit", "SESSION",
					"currencyCode", "ETB", "acceptingLearners", false);
		});
		Persona t3 = listedWith("filter-3", (t) -> {
			subjects(t, tag + "-chemistry");
			call(HttpMethod.PUT, TUTORS + "/me/languages", t, map("languages", List.of(map("languageCode", "en", "proficiency", "NATIVE"))), 200);
			call(HttpMethod.PUT, TUTORS + "/me/locations", t, map("locations", List.of(map("areaId", elsewhere))), 200);
			settings(t, "teachesOnline", true, "teachesInPerson", true);
		});
		Persona family = family("filter-family");
		String base = "?q=" + tag;
		assertThat(found(family, base)).containsExactlyInAnyOrder(id(t1), id(t2), id(t3));

		assertThat(found(family, base + "&mode=ONLINE")).containsExactlyInAnyOrder(id(t1), id(t3));
		assertThat(found(family, base + "&mode=IN_PERSON")).containsExactlyInAnyOrder(id(t2), id(t3));
		assertThat(found(family, base + "&language=en")).containsExactlyInAnyOrder(id(t1), id(t3));
		assertThat(found(family, base + "&language=am")).containsExactly(id(t2));
		assertThat(found(family, base + "&ageGroup=PRIMARY")).containsExactly(id(t1));
		assertThat(found(family, base + "&ageGroup=ADULT")).containsExactly(id(t2));
		// a price filter leaves out the tutor who shows no rate
		assertThat(found(family, base + "&minRate=30000")).containsExactly(id(t2));
		assertThat(found(family, base + "&maxRate=30000")).containsExactly(id(t1));
		assertThat(found(family, base + "&minRate=10000&maxRate=60000")).containsExactlyInAnyOrder(id(t1), id(t2));
		assertThat(found(family, base + "&rateUnit=SESSION")).containsExactly(id(t2));
		assertThat(found(family, base + "&maxRate=30000&currencyCode=KES")).isEmpty();
		assertThat(found(family, base + "&day=1")).containsExactly(id(t1));
		assertThat(found(family, base + "&day=3")).containsExactly(id(t2));
		assertThat(found(family, base + "&day=5")).isEmpty();
		assertThat(found(family, base + "&acceptingOnly=true")).containsExactlyInAnyOrder(id(t1), id(t3));
		// an area includes everything inside it
		assertThat(found(family, base + "&areaId=" + inner)).containsExactly(id(t1));
		assertThat(found(family, base + "&areaId=" + region)).containsExactlyInAnyOrder(id(t1), id(t2));
		assertThat(found(family, base + "&areaId=" + elsewhere)).containsExactly(id(t3));
		assertThat(found(family, base + "&areaId=" + Ids.newId())).isEmpty();
		// all filters must hold together
		assertThat(found(family, base + "&mode=ONLINE&language=en&areaId=" + region)).containsExactly(id(t1));
		assertThat(found(family, base + "&mode=ONLINE&language=am")).isEmpty();
		// words: part of a subject, a typo, and a word that is nowhere
		// (the random part is shared by the three subjects, so the others match loosely: what counts is that the exact one leads)
		JsonNode partial = search(family, "?q=" + tag + "-biol");
		assertThat(ids(partial).getFirst()).isEqualTo(id(t2));
		assertThat(partial.get("items").get(0).get("relevance").asInt()).isEqualTo(100);
		assertThat(found(family, "?q=" + tag + "-chemestry")).contains(id(t3));
		assertThat(found(family, "?q=" + tag())).doesNotContain(id(t1), id(t2), id(t3));
		// bad input is a 400, not a guess
		for (String bad : List.of("?q=a", "?q=" + "x".repeat(81), "?minRate=5&maxRate=1", "?minRate=-1", "?day=0", "?day=8", "?language=not%20a%20code")) {
			assertThat(code(call(HttpMethod.GET, DIR + "/search" + bad, family, null, 400))).as(bad).isEqualTo("tutor.search_invalid");
		}
		assertThat(code(call(HttpMethod.GET, DIR + "/search?cursor=garbage", family, null, 400))).isEqualTo("invalid_cursor");
		call(HttpMethod.GET, DIR + "/search?mode=SOMEWHERE", family, null, 400);
	}

	@Test
	void theCurriculumSubjectAndLevelFiltersFindTutorsWhoseRangeCoversTheLevel() throws Throwable {
		String tag = tag();
		Curriculum c = curriculum(tag);
		Persona t1 = listedWith("curr-1", (t) -> {
			subjects(t, tag + " maths");
			link(t, c.subject(), c.l2(), c.l4());
		});
		Persona t2 = listedWith("curr-2", (t) -> {
			subjects(t, tag + " maths");
			link(t, c.subject(), c.l5(), null);
		});
		Persona t3 = listedWith("curr-3", (t) -> subjects(t, tag + " maths"));
		Persona family = family("curr-family");
		String base = "?q=" + tag;
		assertThat(found(family, base)).containsExactlyInAnyOrder(id(t1), id(t2), id(t3));
		assertThat(found(family, base + "&subjectId=" + c.subject())).containsExactlyInAnyOrder(id(t1), id(t2));
		assertThat(found(family, base + "&levelId=" + c.l3())).containsExactly(id(t1));
		assertThat(found(family, base + "&levelId=" + c.l2())).containsExactly(id(t1));
		assertThat(found(family, base + "&levelId=" + c.l4())).containsExactly(id(t1));
		assertThat(found(family, base + "&levelId=" + c.l5())).containsExactly(id(t2));
		assertThat(found(family, base + "&levelId=" + c.l1())).isEmpty();
		assertThat(found(family, base + "&subjectId=" + c.subject() + "&levelId=" + c.l5())).containsExactly(id(t2));
		assertThat(found(family, base + "&levelId=" + Ids.newId())).isEmpty();
		// the profile names the curriculum link
		JsonNode subject = call(HttpMethod.GET, DIR + "/tutors/" + t1.userId(), family, null, 200).get("subjects").get(0);
		assertThat(subject.get("curriculumSubject").get("code").asString()).isEqualTo("MATH-" + tag);
		assertThat(subject.get("levelFrom").get("code").asString()).isEqualTo("L2");
		assertThat(subject.get("levelTo").get("code").asString()).isEqualTo("L4");
	}

	// --- order and paging -------------------------------------------------------------------------------------------

	@Test
	void resultsAreOrderedByRelevanceThenRecentActivityAndPagedByKeyset() throws Throwable {
		String tag = tag();
		Persona recent = listedWith("order-recent", (t) -> subjects(t, tag));
		Persona weekOld = listedWith("order-week", (t) -> subjects(t, tag));
		Persona old = listedWith("order-old", (t) -> subjects(t, tag));
		Persona byName = listedWith(tag + "-by-name", (t) -> subjects(t, "Something else"));
		Persona byHeadline = listedWith("order-headline", (t) -> {
			subjects(t, "Something else");
			call(HttpMethod.PATCH, TUTORS + "/me", t, map("headline", "Teaches " + tag), 200);
		});
		Instant now = Instant.now();
		this.jdbc.update("update tutor_profiles set last_active_at = ? where user_id = ?", Timestamp.from(now), recent.userId());
		this.jdbc.update("update tutor_profiles set last_active_at = ? where user_id = ?", Timestamp.from(now.minus(7, ChronoUnit.DAYS)), weekOld.userId());
		this.jdbc.update("update tutor_profiles set last_active_at = ? where user_id = ?", Timestamp.from(now.minus(21, ChronoUnit.DAYS)), old.userId());
		Persona family = family("order-family");

		JsonNode page = search(family, "?q=" + tag);
		assertThat(ids(page)).containsExactly(id(recent), id(weekOld), id(old), id(byName), id(byHeadline));
		assertThat(page.get("items").findValues("relevance").stream().map(JsonNode::asInt)).containsExactly(100, 100, 100, 80, 70);
		// the factors are shown with every page and money is not one of them
		assertThat(page.get("ordering").get("paidPlacement").asBoolean()).isFalse();
		assertThat(page.get("ordering").get("factors")).hasSize(3);
		assertThat(page.get("ordering").get("factors").get(0).asString()).isEqualTo("RELEVANCE");
		assertThat(page.get("ordering").get("factors").get(1).asString()).isEqualTo("RECENT_ACTIVITY");
		assertThat(page.get("items").get(0).get("activeWeek").asString()).isGreaterThan(page.get("items").get(2).get("activeWeek").asString());

		// paging by two: the same tutors in the same order, once each, and no cursor on the last page
		List<String> collected = new ArrayList<>();
		String cursor = null;
		int pages = 0;
		do {
			JsonNode next = search(family, "?q=" + tag + "&limit=2" + ((cursor == null) ? "" : "&cursor=" + cursor));
			assertThat(next.get("items").size()).isLessThanOrEqualTo(2);
			collected.addAll(ids(next));
			cursor = absent(next, "nextCursor") ? null : next.get("nextCursor").asString();
			pages++;
		}
		while (cursor != null && pages < 10);
		assertThat(pages).isEqualTo(3);
		assertThat(collected).containsExactly(id(recent), id(weekOld), id(old), id(byName), id(byHeadline));
		// a page is never longer than 20, whatever is asked, and has no total
		JsonNode wide = search(family, "?limit=1000");
		assertThat(wide.get("items").size()).isLessThanOrEqualTo(20);
		assertThat(fieldNames(wide)).doesNotContain("total", "totalCount", "count");

		// a change the tutor makes moves only the activity time, and only by a week at a time
		Instant before = this.jdbc.queryForObject("select last_active_at from tutor_profiles where user_id = ?", Instant.class, old.userId());
		settings(old, "acceptingLearners", false);
		Instant after = this.jdbc.queryForObject("select last_active_at from tutor_profiles where user_id = ?", Instant.class, old.userId());
		assertThat(after).isAfter(before);
		// it now shares the newest week with the tutor who was already there: the two lead, the week-old one follows
		assertThat(ids(search(family, "?q=" + tag + "&limit=2"))).containsExactlyInAnyOrder(id(recent), id(old));
	}

	// --- limits -----------------------------------------------------------------------------------------------------

	@Test
	void searchIsLimitedPerPersonAndFailsClosedWhenTheLimiterIsDown() throws Exception {
		Persona family = family("limit-family");
		Persona other = family("limit-other");
		for (int i = 0; i < 60; i++) {
			call(HttpMethod.GET, DIR + "/search?q=zz", family, null, 200);
		}
		assertThat(code(call(HttpMethod.GET, DIR + "/search?q=zz", family, null, 429))).isEqualTo("tutor.rate_limited");
		// another person is not affected, and the person's other reads are not the search budget
		call(HttpMethod.GET, DIR + "/search?q=zz", other, null, 200);
		call(HttpMethod.GET, DIR + "/capabilities", family, null, 200);

		this.store.set(State.DOWN);
		assertThat(code(call(HttpMethod.GET, DIR + "/search", other, null, 503))).isEqualTo("rate_limit.unavailable");
		assertThat(code(call(HttpMethod.GET, DIR + "/tutors/" + UUID.randomUUID(), other, null, 503))).isEqualTo("rate_limit.unavailable");
		assertThat(code(call(HttpMethod.GET, DIR + "/areas", other, null, 503))).isEqualTo("rate_limit.unavailable");
		this.store.restore();
		call(HttpMethod.GET, DIR + "/search?q=zz", other, null, 200);
	}

	// --- curriculum fixture -----------------------------------------------------------------------------------------

	record Curriculum(UUID subject, UUID l1, UUID l2, UUID l3, UUID l4, UUID l5) {
	}

	/** An ACTIVE curriculum version in force today for the tutor country, with a subject and five levels. */
	private Curriculum curriculum(String tag) {
		UUID system = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, ?, ?, ?)", system, COUNTRY, "SYS_" + tag.toUpperCase(), "System " + tag);
		UUID version = Ids.newId();
		this.jdbc.update("insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status) values (?, ?, ?, ?, '2020-01-01', 'ACTIVE')",
				version, system, "Version " + tag, "v1-" + tag);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, ?, ?::jsonb)", subject, version, "MATH-" + tag,
				"{\"en\": \"Mathematics\"}");
		UUID[] levels = new UUID[5];
		for (int i = 0; i < 5; i++) {
			levels[i] = Ids.newId();
			this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, ?, ?::jsonb, ?)", levels[i], version, "L" + (i + 1),
					"{\"en\": \"Level " + (i + 1) + "\"}", i + 1);
		}
		return new Curriculum(subject, levels[0], levels[1], levels[2], levels[3], levels[4]);
	}

	/** Links the tutor's only subject to the curriculum subject and levels. */
	private void link(Persona tutor, UUID subject, UUID from, UUID to) throws Exception {
		UUID listed = id(call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200).get("subjects").get(0), "id");
		call(HttpMethod.PATCH, TUTORS + "/me/subjects/" + listed, tutor, (to == null) ? map("curriculumSubjectId", subject, "levelFromId", from)
				: map("curriculumSubjectId", subject, "levelFromId", from, "levelToId", to), 200);
	}

}
