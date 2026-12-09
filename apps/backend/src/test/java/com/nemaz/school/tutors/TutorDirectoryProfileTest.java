package com.nemaz.school.tutors;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M26, the tutor's side of the directory profile: delivery, rate and learners, the places they teach (areas, never an address), the
 * weekly pattern, the curriculum link of each subject, the preview, and what reaches the reviewers (a neighbourhood name is public
 * text: changing it sends a listed listing back to review).
 */
@IntegrationTest
class TutorDirectoryProfileTest extends TutorTestSupport {

	private static final String ME = TUTORS + "/me";

	private static final String DIR = TutorDirectoryAccessTest.DIR;

	private JsonNode me(Persona tutor) throws Exception {
		return call(HttpMethod.GET, ME, tutor, null, 200);
	}

	private String listingStatus(Persona tutor) {
		return profileColumn(tutor, "listing_status");
	}

	// --- who may edit -----------------------------------------------------------------------------------------------

	@Test
	void onlyATutorEditsAndEverybodyElseMeetsNoProfile() throws Exception {
		Persona plain = adult("edit-plain");
		Persona student = this.personas.get(Name.STUDENT_A1);
		for (Persona who : List.of(plain, student)) {
			assertThat(code(call(HttpMethod.PATCH, ME + "/directory", who, map("teachesOnline", true), 404))).isEqualTo("tutor.profile_not_found");
			assertThat(code(call(HttpMethod.PUT, ME + "/locations", who, map("locations", List.of()), 404))).isEqualTo("tutor.profile_not_found");
			assertThat(code(call(HttpMethod.PUT, ME + "/availability", who, map("slots", List.of()), 404))).isEqualTo("tutor.profile_not_found");
			assertThat(code(call(HttpMethod.PATCH, ME + "/subjects/" + Ids.newId(), who, map("clearCurriculum", true), 404))).isEqualTo("tutor.profile_not_found");
			assertThat(code(call(HttpMethod.GET, ME + "/directory-preview", who, null, 404))).isEqualTo("tutor.profile_not_found");
		}
		Persona tutor = tutor("edit-off-tutor");
		setDirectory(false);
		assertThat(code(call(HttpMethod.PATCH, ME + "/directory", tutor, map("teachesOnline", true), 403))).isEqualTo("tutor.directory_disabled");
		assertThat(code(call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of()), 403))).isEqualTo("tutor.directory_disabled");
		assertThat(code(call(HttpMethod.GET, ME + "/directory-preview", tutor, null, 403))).isEqualTo("tutor.directory_disabled");
	}

	// --- delivery, learners and rate --------------------------------------------------------------------------------

	@Test
	void deliveryRateAndLearnersAreValidatedAndAChangeOnlyMovesTheActivity() throws Exception {
		Persona tutor = tutor("settings-tutor");
		JsonNode start = me(tutor);
		assertThat(start.get("settings").get("teachesInPerson").asBoolean()).isTrue();
		assertThat(start.get("settings").get("teachesOnline").asBoolean()).isFalse();
		assertThat(start.get("settings").get("acceptingLearners").asBoolean()).isTrue();
		assertThat(absent(start.get("settings"), "rate")).isTrue();

		assertThat(code(call(HttpMethod.PATCH, ME + "/directory", tutor, map("teachesOnline", false, "teachesInPerson", false), 400))).isEqualTo("tutor.delivery_required");
		// a rate is an amount, a unit and a currency, all three
		assertThat(code(call(HttpMethod.PATCH, ME + "/directory", tutor, map("rateFromMinor", 100), 400))).isEqualTo("tutor.rate_invalid");
		assertThat(code(call(HttpMethod.PATCH, ME + "/directory", tutor, map("rateFromMinor", 100, "rateUnit", "HOUR", "currencyCode", "ZZZ"), 400))).isEqualTo("tutor.rate_invalid");
		call(HttpMethod.PATCH, ME + "/directory", tutor, map("rateFromMinor", -5, "rateUnit", "HOUR", "currencyCode", "ETB"), 400);
		call(HttpMethod.PATCH, ME + "/directory", tutor, map("serviceRadiusKm", 0), 400);
		call(HttpMethod.PATCH, ME + "/directory", tutor, map("ageGroups", List.of("TODDLER")), 400);
		JsonNode changed = call(HttpMethod.PATCH, ME + "/directory", tutor, map("teachesOnline", true, "serviceRadiusKm", 12, "ageGroups", List.of("ADULT", "PRIMARY", "ADULT"),
				"rateFromMinor", 15000, "rateUnit", "HOUR", "currencyCode", "etb", "acceptingLearners", false), 200);
		JsonNode settings = changed.get("settings");
		assertThat(settings.get("teachesOnline").asBoolean()).isTrue();
		assertThat(settings.get("serviceRadiusKm").asInt()).isEqualTo(12);
		assertThat(settings.get("ageGroups")).hasSize(2);
		assertThat(settings.get("ageGroups").get(0).asString()).isEqualTo("PRIMARY");
		assertThat(settings.get("rate").get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(settings.get("acceptingLearners").asBoolean()).isFalse();
		// the rate alone can change (the others stay), and it can be taken away
		assertThat(call(HttpMethod.PATCH, ME + "/directory", tutor, map("rateFromMinor", 18000), 200).get("settings").get("rate").get("fromMinor").asLong()).isEqualTo(18000);
		assertThat(code(call(HttpMethod.PATCH, ME + "/directory", tutor, map("clearRate", true, "rateFromMinor", 5), 400))).isEqualTo("tutor.rate_invalid");
		assertThat(absent(call(HttpMethod.PATCH, ME + "/directory", tutor, map("clearRate", true, "clearServiceRadius", true, "clearAgeGroups", true), 200).get("settings"), "rate")).isTrue();
		JsonNode cleared = me(tutor).get("settings");
		assertThat(absent(cleared, "serviceRadiusKm")).isTrue();
		assertThat(cleared.get("ageGroups")).isEmpty();
		// a request that changes nothing changes nothing
		Object before = this.jdbc.queryForObject("select last_active_at from tutor_profiles where user_id = ?", java.sql.Timestamp.class, tutor.userId());
		call(HttpMethod.PATCH, ME + "/directory", tutor, map("teachesOnline", true), 200);
		assertThat(this.jdbc.queryForObject("select last_active_at from tutor_profiles where user_id = ?", java.sql.Timestamp.class, tutor.userId())).isEqualTo(before);
		// none of it is words a reviewer must read
		assertThat(listingStatus(tutor)).isEqualTo("DRAFT");
	}

	// --- places -----------------------------------------------------------------------------------------------------

	@Test
	void aTutorTeachesInAreasOfTheirOwnCountryAndNeverGivesAnAddress() throws Exception {
		Persona tutor = tutor("places-tutor");
		UUID region = area("Region");
		UUID a = area("Area A", region);
		UUID b = area("Area B", region);
		UUID abroad = Ids.newId();
		this.jdbc.update("insert into administrative_areas (id, country_code, level, code, name_i18n) values (?, 'KE', 1, ?, '{\"en\": \"Abroad\"}'::jsonb)", abroad,
				"K" + abroad.toString().replace("-", "").substring(20));
		assertThat(code(call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", abroad))), 400))).isEqualTo("tutor.location_invalid");
		assertThat(code(call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", Ids.newId()))), 400))).isEqualTo("tutor.location_invalid");
		assertThat(code(call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", a), map("areaId", a))), 400))).isEqualTo("tutor.location_invalid");
		assertThat(code(call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", a, "primary", true), map("areaId", b, "primary", true))), 400)))
			.isEqualTo("tutor.location_invalid");
		List<Object> six = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			six.add(map("areaId", area("Many " + i)));
		}
		call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", six), 400);
		call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", a, "neighbourhood", "x".repeat(81)))), 400);

		// the first is the primary one when none is marked; an explicit primary wins; the areas come with their parents
		JsonNode first = call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", a), map("areaId", b))), 200);
		assertThat(first.get("locations").get(0).get("area").get("id").asString()).isEqualTo(a.toString());
		assertThat(first.get("locations").get(0).get("primary").asBoolean()).isTrue();
		assertThat(first.get("locations").get(0).get("parents").get(0).get("id").asString()).isEqualTo(region.toString());
		JsonNode second = call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", a), map("areaId", b, "primary", true))), 200);
		assertThat(second.get("locations").get(0).get("area").get("id").asString()).isEqualTo(b.toString());
		assertThat(second.get("locations")).hasSize(2);
		// a neighbourhood name made only of invisible characters is no name
		JsonNode blank = call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", a, "neighbourhood", "​​"))), 200);
		assertThat(absent(blank.get("locations").get(0), "neighbourhood")).isTrue();
		assertThat(call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of()), 200).get("locations")).isEmpty();
		// the table has no column for an address, a street or a coordinate
		assertThat(this.jdbc.queryForList("select column_name from information_schema.columns where table_name = 'tutor_locations'", String.class))
			.noneMatch((column) -> column.matches(".*(address|street|lat|lon|geo|point).*"));
	}

	@Test
	void aNeighbourhoodNameIsListingTextSoChangingItSendsAListedListingBackToReview() throws Exception {
		Persona tutor = listed("places-review-tutor");
		UUID a = area("Review A");
		UUID b = area("Review B");
		int rev = me(tutor).get("contentRev").asInt();
		assertThat(listingStatus(tutor)).isEqualTo("LISTED");
		// areas are a closed list: nothing for a reviewer to read, the listing stays
		call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", a))), 200);
		call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", b))), 200);
		assertThat(listingStatus(tutor)).isEqualTo("LISTED");
		assertThat(me(tutor).get("contentRev").asInt()).isEqualTo(rev);
		// words are not
		call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", b, "neighbourhood", "By the old church"))), 200);
		assertThat(listingStatus(tutor)).isEqualTo("PENDING_REVIEW");
		assertThat(me(tutor).get("contentRev").asInt()).isEqualTo(rev + 1);
		// the reviewer sees them in the queue and the same revision is what they approve
		Persona reviewer = reviewer("places-reviewer");
		JsonNode item = null;
		String cursor = null;
		do {
			JsonNode queue = call(HttpMethod.GET, REVIEW + "/listing-reviews" + ((cursor == null) ? "" : "?cursor=" + cursor), reviewer, null, 200);
			for (JsonNode candidate : queue.get("items")) {
				if (candidate.get("tutorId").asString().equals(tutor.userId().toString())) {
					item = candidate;
				}
			}
			cursor = absent(queue, "nextCursor") ? null : queue.get("nextCursor").asString();
		}
		while (item == null && cursor != null);
		assertThat(item).isNotNull();
		assertThat(item.get("neighbourhoods").get(0).asString()).isEqualTo("By the old church");
		approveListing(tutor);
		// saying the same words again (any case) changes nothing
		call(HttpMethod.PUT, ME + "/locations", tutor, map("locations", List.of(map("areaId", b, "neighbourhood", "by the OLD church"))), 200);
		assertThat(listingStatus(tutor)).isEqualTo("LISTED");
	}

	// --- weekly pattern ---------------------------------------------------------------------------------------------

	@Test
	void theWeeklyPatternIsInformationalAndMustMakeSense() throws Exception {
		Persona tutor = tutor("week-tutor");
		String zone = this.jdbc.queryForObject("select default_timezone from countries where code = ?", String.class, COUNTRY);
		JsonNode saved = call(HttpMethod.PUT, ME + "/availability", tutor, map("slots", List.of(map("dayOfWeek", 3, "startTime", "14:00", "endTime", "16:00"),
				map("dayOfWeek", 1, "startTime", "09:00", "endTime", "10:00"), map("dayOfWeek", 1, "startTime", "10:00", "endTime", "11:30", "active", false))), 200);
		JsonNode week = saved.get("availability");
		assertThat(week).hasSize(3);
		// ordered by day and start, in the country's zone unless the tutor says another, and the tutor sees the windows they paused
		assertThat(week.get(0).get("dayOfWeek").asInt()).isEqualTo(1);
		assertThat(week.get(0).get("timeZone").asString()).isEqualTo(zone);
		assertThat(week.get(1).get("active").asBoolean()).isFalse();
		assertThat(week.get(2).get("dayOfWeek").asInt()).isEqualTo(3);
		assertThat(call(HttpMethod.PUT, ME + "/availability", tutor, map("slots", List.of(map("dayOfWeek", 2, "startTime", "08:00", "endTime", "09:00", "timeZone", "Europe/Paris"))), 200)
			.get("availability").get(0).get("timeZone").asString()).isEqualTo("Europe/Paris");
		for (List<Object> bad : List.<List<Object>>of(
				List.of(map("dayOfWeek", 1, "startTime", "09:00", "endTime", "10:30"), map("dayOfWeek", 1, "startTime", "10:00", "endTime", "11:00")),
				List.of(map("dayOfWeek", 1, "startTime", "10:00", "endTime", "10:00")), List.of(map("dayOfWeek", 1, "startTime", "11:00", "endTime", "10:00")),
				List.of(map("dayOfWeek", 1, "startTime", "09:00", "endTime", "10:00", "timeZone", "Mars/Olympus")),
				List.of(map("dayOfWeek", 1, "startTime", "09:00", "endTime", "10:00", "timeZone", "GMT+3")))) {
			assertThat(code(call(HttpMethod.PUT, ME + "/availability", tutor, map("slots", bad), 400))).isEqualTo("tutor.availability_invalid");
		}
		call(HttpMethod.PUT, ME + "/availability", tutor, map("slots", List.of(map("dayOfWeek", 8, "startTime", "09:00", "endTime", "10:00"))), 400);
		List<Object> many = new ArrayList<>();
		for (int i = 0; i < 29; i++) {
			many.add(map("dayOfWeek", 1 + i % 7, "startTime", String.format("%02d:00", i / 7 * 2), "endTime", String.format("%02d:30", i / 7 * 2)));
		}
		call(HttpMethod.PUT, ME + "/availability", tutor, map("slots", many), 400);
		assertThat(call(HttpMethod.PUT, ME + "/availability", tutor, map("slots", List.of()), 200).get("availability")).isEmpty();
	}

	// --- subjects, curriculum and levels ----------------------------------------------------------------------------

	@Test
	void aSubjectCanLinkToTheCurriculumOfTheCountryAndKeepsItWhenTheListIsEdited() throws Exception {
		Persona tutor = tutor("subject-tutor");
		String tag = "s" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
		UUID version = Ids.newId();
		UUID system = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, ?, ?, ?)", system, COUNTRY, "SYS_" + tag.toUpperCase(), "System");
		this.jdbc.update("insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status) values (?, ?, 'V', ?, '2020-01-01', 'ACTIVE')",
				version, system, tag);
		UUID math = curriculumSubject(version, "MATH-" + tag);
		UUID l1 = level(version, "L1", 1);
		UUID l2 = level(version, "L2", 2);
		UUID l3 = level(version, "L3", 3);
		// a draft version, a version of another country and an unknown id are not on offer
		UUID draftVersion = Ids.newId();
		this.jdbc.update("insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status) values (?, ?, 'D', ?, '2020-01-01', 'DRAFT')",
				draftVersion, system, tag + "d");
		UUID draftSubject = curriculumSubject(draftVersion, "DRAFT-" + tag);
		UUID otherSystem = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, 'KE', ?, 'Other')", otherSystem, "KE_" + tag.toUpperCase());
		UUID otherVersion = Ids.newId();
		this.jdbc.update("insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status) values (?, ?, 'O', ?, '2020-01-01', 'ACTIVE')",
				otherVersion, otherSystem, tag + "o");
		UUID otherSubject = curriculumSubject(otherVersion, "OTHER-" + tag);
		UUID otherLevel = level(otherVersion, "OL1", 1);

		JsonNode subjects = call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths", "Physics")), 200);
		UUID maths = id(subjects.get("subjects").get(0), "id");
		String path = ME + "/subjects/" + maths;
		call(HttpMethod.PATCH, ME + "/subjects/" + Ids.newId(), tutor, map("clearCurriculum", true), 404);
		for (Object bad : List.of(map("curriculumSubjectId", draftSubject), map("curriculumSubjectId", otherSubject), map("curriculumSubjectId", Ids.newId()),
				map("levelFromId", otherLevel), map("levelToId", l2), map("curriculumSubjectId", math, "levelFromId", l3, "levelToId", l1),
				map("curriculumSubjectId", math, "levelFromId", otherLevel), map("clearCurriculum", true, "levelFromId", l1))) {
			assertThat(code(call(HttpMethod.PATCH, path, tutor, bad, 400))).as(bad.toString()).isEqualTo("tutor.curriculum_invalid");
		}
		JsonNode linked = call(HttpMethod.PATCH, path, tutor, map("curriculumSubjectId", math, "levelFromId", l1, "levelToId", l3), 200);
		assertThat(subject(linked, "Maths").get("curriculumSubjectId").asString()).isEqualTo(math.toString());
		assertThat(subject(linked, "Maths").get("levelToId").asString()).isEqualTo(l3.toString());
		// the choices on offer to a tutor of the country
		JsonNode options = call(HttpMethod.GET, DIR + "/curriculum", tutor, null, 200);
		assertThat(options.get("subjects").findValuesAsString("code")).contains("MATH-" + tag).doesNotContain("DRAFT-" + tag, "OTHER-" + tag);
		assertThat(options.get("levels").findValuesAsString("code")).contains("L1", "L2", "L3").doesNotContain("OL1");

		// editing the list keeps the link of a subject that stays (in any letter case) and the words reach the reviewers only when they change
		int rev = me(tutor).get("contentRev").asInt();
		JsonNode kept = call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Maths", "Physics", "Chemistry")), 200);
		assertThat(subject(kept, "Maths").get("curriculumSubjectId").asString()).isEqualTo(math.toString());
		assertThat(kept.get("contentRev").asInt()).isGreaterThan(rev);
		int rev2 = kept.get("contentRev").asInt();
		assertThat(call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("Chemistry", "Maths", "Physics")), 200).get("contentRev").asInt()).isEqualTo(rev2);
		JsonNode recased = call(HttpMethod.PUT, ME + "/subjects", tutor, map("subjects", List.of("maths", "Physics", "Chemistry")), 200);
		assertThat(recased.get("subjects").findValuesAsString("subjectName")).contains("maths");
		assertThat(subject(recased, "maths").get("curriculumSubjectId").asString()).isEqualTo(math.toString());
		assertThat(recased.get("contentRev").asInt()).isGreaterThan(rev2);

		// a version that was retired since stays on the subject, but it is no longer on offer for a new choice
		this.jdbc.update("update curriculum_versions set status = 'RETIRED' where id = ?", version);
		call(HttpMethod.PATCH, path, tutor, map("levelToId", l3), 200);
		assertThat(code(call(HttpMethod.PATCH, path, tutor, map("levelToId", l2), 400))).isEqualTo("tutor.curriculum_invalid");
		assertThat(call(HttpMethod.GET, DIR + "/curriculum", tutor, null, 200).get("subjects").findValuesAsString("code")).doesNotContain("MATH-" + tag);
		JsonNode cleared = call(HttpMethod.PATCH, path, tutor, map("clearCurriculum", true), 200);
		assertThat(absent(subject(cleared, "maths"), "curriculumSubjectId")).isTrue();
		assertThat(absent(subject(cleared, "maths"), "levelFromId")).isTrue();
	}

	private static JsonNode subject(JsonNode view, String name) {
		for (JsonNode subject : view.get("subjects")) {
			if (subject.get("subjectName").asString().equals(name)) {
				return subject;
			}
		}
		throw new AssertionError("no subject " + name);
	}

	private UUID curriculumSubject(UUID version, String code) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, ?, '{\"en\": \"Subject\"}'::jsonb)", id, version, code);
		return id;
	}

	private UUID level(UUID version, String code, int sequence) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, ?, '{\"en\": \"Level\"}'::jsonb, ?)", id, version, code, sequence);
		return id;
	}

	// --- preview and reference lists --------------------------------------------------------------------------------

	@Test
	void thePreviewShowsTheListingAsFamiliesSeeItAndWhyItIsNotInTheDirectoryYet() throws Exception {
		Persona tutor = tutor("preview-tutor");
		JsonNode hidden = call(HttpMethod.GET, ME + "/directory-preview", tutor, null, 200);
		assertThat(hidden.get("visible").asBoolean()).isFalse();
		assertThat(hidden.get("hiddenReasons")).hasSize(3);
		assertThat(hidden.get("hiddenReasons").get(0).asString()).isEqualTo("NOT_VERIFIED");
		assertThat(hidden.get("hiddenReasons").get(1).asString()).isEqualTo("LISTING_NOT_APPROVED");
		// since M27 the listing also needs a trial or a paid period
		assertThat(hidden.get("hiddenReasons").get(2).asString()).isEqualTo("NO_SUBSCRIPTION");
		assertThat(hidden.get("profile").get("headline").asString()).isEqualTo("Maths for everyone");
		Persona listed = listed("preview-listed");
		JsonNode visible = call(HttpMethod.GET, ME + "/directory-preview", listed, null, 200);
		assertThat(visible.get("visible").asBoolean()).isTrue();
		assertThat(visible.get("hiddenReasons")).isEmpty();
		call(HttpMethod.POST, REVIEW + "/" + listed.userId() + "/suspend", reviewer("preview-reviewer"), map("reasonCode", "OTHER"), 204);
		JsonNode suspended = call(HttpMethod.GET, ME + "/directory-preview", listed, null, 200);
		assertThat(suspended.get("visible").asBoolean()).isFalse();
		assertThat(suspended.get("hiddenReasons").get(0).asString()).isEqualTo("SUSPENDED");
	}

	@Test
	void theAreaListsAreTheCallersCountryAndOnlyForTutorsAndVerifiedAdults() throws Exception {
		UUID region = area("Listed region");
		UUID child = area("Listed child", region);
		UUID abroad = Ids.newId();
		this.jdbc.update("insert into administrative_areas (id, country_code, level, code, name_i18n) values (?, 'KE', 1, ?, '{\"en\": \"Abroad\"}'::jsonb)", abroad,
				"K" + abroad.toString().replace("-", "").substring(20));
		Persona family = family("areas-family");
		Persona tutor = tutor("areas-tutor");
		for (Persona who : List.of(family, tutor)) {
			JsonNode top = call(HttpMethod.GET, DIR + "/areas", who, null, 200);
			assertThat(top.get("countryCode").asString()).isEqualTo(COUNTRY);
			assertThat(top.get("areas").findValuesAsString("id")).contains(region.toString()).doesNotContain(abroad.toString());
			assertThat(call(HttpMethod.GET, DIR + "/areas?parentId=" + region, who, null, 200).get("areas").findValuesAsString("id")).containsExactly(child.toString());
			assertThat(call(HttpMethod.GET, DIR + "/areas?parentId=" + abroad, who, null, 200).get("areas")).isEmpty();
		}
		// an adult nobody verified, and a student, have no use for them
		assertThat(code(call(HttpMethod.GET, DIR + "/areas", adult("areas-unknown"), null, 403))).isEqualTo("tutor.directory_not_available");
		assertThat(code(call(HttpMethod.GET, DIR + "/areas", this.personas.get(Name.STUDENT_A1), null, 404))).isEqualTo("tutor.directory_not_found");
	}

}
