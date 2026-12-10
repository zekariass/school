package com.nemaz.school.tutors;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M44, the tutors a family saved: the directory's audience, only visible tutors can be saved and listed (a tutor who stops being
 * visible drops out and the row is kept), idempotent, limited, the person's own list.
 */
@IntegrationTest
class SavedTutorsTest extends TutorServicesTestSupport {

	private static final String SAVED = "/api/v1/tutoring/saved-tutors";

	private List<UUID> saved(Persona who) throws Exception {
		List<UUID> ids = new ArrayList<>();
		call(HttpMethod.GET, SAVED, who, null, 200).get("items").forEach((c) -> ids.add(UUID.fromString(c.get("tutorId").asString())));
		return ids;
	}

	private int rows(Persona who) {
		return this.jdbc.queryForObject("select count(*) from tutor_saves where user_id = ?", Integer.class, who.userId());
	}

	@Test
	void aFamilySavesListsAndUnsavesVisibleTutorsAsCards() throws Exception {
		noCommission();
		Persona family = family("saved-family");
		Persona other = family("saved-other-family");
		Persona one = listedTutor("saved-one", "Maths");
		Persona two = listedTutor("saved-two", "Maths");
		createService(one, online(subjectIds(one), "VIDEO", price(60, 12_000)), 201);
		assertThat(saved(family)).isEmpty();
		call(HttpMethod.PUT, SAVED + "/" + one.userId(), family, null, 204);
		call(HttpMethod.PUT, SAVED + "/" + one.userId(), family, null, 204); // idempotent
		call(HttpMethod.PUT, SAVED + "/" + two.userId(), family, null, 204);
		assertThat(rows(family)).isEqualTo(2);
		// most recently saved first, as the cards of the directory
		JsonNode list = call(HttpMethod.GET, SAVED, family, null, 200);
		assertThat(list.get("items").valueStream().map((c) -> c.get("tutorId").asString()).toList()).containsExactly(two.userId().toString(), one.userId().toString());
		JsonNode card = list.get("items").get(1);
		assertThat(card.get("startingPrice").get("priceMinor").asLong()).isEqualTo(12_000);
		assertThat(card.get("services")).hasSize(1);
		assertThat(card.toString().toLowerCase()).doesNotContain("phone").doesNotContain("rating");
		// the list is the person's own
		assertThat(saved(other)).isEmpty();
		// unsaving is idempotent and works for anybody
		call(HttpMethod.DELETE, SAVED + "/" + two.userId(), family, null, 204);
		call(HttpMethod.DELETE, SAVED + "/" + two.userId(), family, null, 204);
		assertThat(saved(family)).containsExactly(one.userId());
	}

	@Test
	void aTutorWhoStopsBeingVisibleDropsOutOfTheListAndTheRowStays() throws Exception {
		Persona family = family("saved-drop-family");
		Persona tutor = listedTutor("saved-drop-tutor", "Maths");
		call(HttpMethod.PUT, SAVED + "/" + tutor.userId(), family, null, 204);
		assertThat(saved(family)).containsExactly(tutor.userId());
		this.jdbc.update("update tutor_profiles set listing_status = 'SUSPENDED' where user_id = ?", tutor.userId());
		assertThat(saved(family)).isEmpty();
		assertThat(rows(family)).isEqualTo(1);
		// he cannot be saved again while hidden, and may still be removed
		Persona newcomer = family("saved-drop-newcomer");
		assertThat(code(call(HttpMethod.PUT, SAVED + "/" + tutor.userId(), newcomer, null, 404))).isEqualTo("tutor.directory_not_found");
		this.jdbc.update("update tutor_profiles set listing_status = 'LISTED' where user_id = ?", tutor.userId());
		assertThat(saved(family)).containsExactly(tutor.userId());
		// an expired subscription hides too
		this.jdbc.update("""
				update subscriptions set current_period_start = now() - interval '10 days', current_period_end = now() - interval '2 days',
				       grace_ends_at = now() - interval '1 day' where tutor_id = ?""", tutor.userId());
		assertThat(saved(family)).isEmpty();
		call(HttpMethod.DELETE, SAVED + "/" + tutor.userId(), family, null, 204);
		assertThat(rows(family)).isZero();
	}

	@Test
	void onlyAVerifiedAdultOfTheTutorsCountrySavesAndUnknownTutorsAreNotFound() throws Exception {
		Persona tutor = listedTutor("saved-who-tutor", "Maths");
		Persona student = this.personas.get(Name.STUDENT_A1);
		assertThat(code(call(HttpMethod.PUT, SAVED + "/" + tutor.userId(), student, null, 404))).isEqualTo("tutor.directory_not_found");
		assertThat(code(call(HttpMethod.GET, SAVED, student, null, 404))).isEqualTo("tutor.directory_not_found");
		assertThat(code(call(HttpMethod.DELETE, SAVED + "/" + tutor.userId(), student, null, 404))).isEqualTo("tutor.directory_not_found");
		Persona unverified = adult("saved-unverified");
		call(HttpMethod.PUT, SAVED + "/" + tutor.userId(), unverified, null, 403);
		// reading and removing one's own rows needs no verification: nothing saved, nothing shown
		assertThat(call(HttpMethod.GET, SAVED, unverified, null, 200).get("items")).isEmpty();
		call(HttpMethod.GET, SAVED, null, null, 401);
		Persona family = family("saved-who-family");
		assertThat(code(call(HttpMethod.PUT, SAVED + "/" + UUID.randomUUID(), family, null, 404))).isEqualTo("tutor.directory_not_found");
		// a visitor from another country does not see this country's tutors
		this.jdbc.update("update users set home_country_code = 'KE' where id = ?", family.userId());
		assertThat(code(call(HttpMethod.PUT, SAVED + "/" + tutor.userId(), family, null, 404))).isEqualTo("tutor.directory_not_found");
		this.jdbc.update("update users set home_country_code = null where id = ?", family.userId());
		// the directory off in the country is the directory's own refusal
		setDirectory(false);
		assertThat(code(call(HttpMethod.GET, SAVED, family, null, 403))).isEqualTo("tutor.directory_disabled");
	}

	@Test
	void aPersonWhoLostVerificationStillSeesAndRemovesWhatTheySaved() throws Exception {
		Persona family = family("saved-lost-family");
		Persona tutor = listedTutor("saved-lost-tutor", "Maths");
		call(HttpMethod.PUT, SAVED + "/" + tutor.userId(), family, null, 204);
		// the date of birth now shows a minor: no longer a verified adult
		this.jdbc.update("update users set date_of_birth = ? where id = ?", java.sql.Date.valueOf(java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(10)), family.userId());
		call(HttpMethod.PUT, SAVED + "/" + UUID.randomUUID(), family, null, 403);
		assertThat(saved(family)).containsExactly(tutor.userId());
		call(HttpMethod.DELETE, SAVED + "/" + tutor.userId(), family, null, 204);
		assertThat(rows(family)).isZero();
	}

	@Test
	void aPersonSavesAtMostTwoHundredTutors() throws Exception {
		Persona family = family("saved-limit-family");
		Persona tutor = listedTutor("saved-limit-tutor", "Maths");
		// 199 rows already (fixtures: the limit is on the person's rows)
		for (int i = 0; i < 199; i++) {
			UUID filler = this.personas.createUser("saved-filler-" + i, "ACTIVE");
			this.jdbc.update("""
					insert into tutor_profiles (user_id, country_code, headline, bio, adult_confirmed_at, verification_status, listing_status, listing_content_rev)
					values (?, 'ET', 'h', 'b', now(), 'UNVERIFIED', 'DRAFT', 1)""", filler);
			this.jdbc.update("insert into tutor_saves (user_id, tutor_id) values (?, ?)", family.userId(), filler);
		}
		call(HttpMethod.PUT, SAVED + "/" + tutor.userId(), family, null, 204);
		assertThat(rows(family)).isEqualTo(200);
		Persona second = listedTutor("saved-limit-second", "Maths");
		assertThat(code(call(HttpMethod.PUT, SAVED + "/" + second.userId(), family, null, 409))).isEqualTo("tutoring.saved_limit");
		// saving the one already saved is still fine at the limit
		call(HttpMethod.PUT, SAVED + "/" + tutor.userId(), family, null, 204);
		call(HttpMethod.DELETE, SAVED + "/" + tutor.userId(), family, null, 204);
		call(HttpMethod.PUT, SAVED + "/" + second.userId(), family, null, 204);
	}

	@Test
	void theListPagesWithAKeysetCursor() throws Exception {
		Persona family = family("saved-page-family");
		List<UUID> tutors = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			Persona t = listedTutor("saved-page-" + i, "Maths");
			tutors.add(t.userId());
			call(HttpMethod.PUT, SAVED + "/" + t.userId(), family, null, 204);
			// distinct save times, so the order is the order of saving
			this.jdbc.update("update tutor_saves set created_at = now() + make_interval(secs => ?) where user_id = ? and tutor_id = ?", (double) tutors.size(),
					family.userId(), t.userId());
		}
		JsonNode first = call(HttpMethod.GET, SAVED + "?limit=2", family, null, 200);
		assertThat(first.get("items")).hasSize(2);
		assertThat(first.get("nextCursor").asString()).isNotEmpty();
		JsonNode second = call(HttpMethod.GET, SAVED + "?limit=2&cursor=" + first.get("nextCursor").asString(), family, null, 200);
		assertThat(second.get("items")).hasSize(1);
		assertThat(absent(second, "nextCursor")).isTrue();
		List<String> all = new ArrayList<>();
		first.get("items").forEach((c) -> all.add(c.get("tutorId").asString()));
		second.get("items").forEach((c) -> all.add(c.get("tutorId").asString()));
		assertThat(all).containsExactly(tutors.get(2).toString(), tutors.get(1).toString(), tutors.get(0).toString());
		call(HttpMethod.GET, SAVED + "?cursor=garbage", family, null, 400);
	}

}
