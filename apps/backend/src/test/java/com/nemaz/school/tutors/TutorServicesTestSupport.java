package com.nemaz.school.tutors;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.support.ControllableBusyTimes;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * The tutor services tests (M44): the marketplace settings of the platform put back to their shipped values around every test (the
 * shared database and settings are used by every test class), tutors made through the real API with subjects, and helpers for the
 * services endpoints. The marketplace is switched on for the platform in {@link #marketplaceOn()} when a test asks.
 */
abstract class TutorServicesTestSupport extends TutorTestSupport {

	static final String SERVICES = TUTORS + "/me/services";

	static final String DIR = TutorDirectoryAccessTest.DIR;

	/** Every marketplace setting a test may change (platform scope; the country scope of the tutor country too). */
	static final List<String> KEYS = List.of("tutoring.enabled", "tutoring.home_enabled", "tutoring.commission_enabled", "tutoring.commission_bps",
			"tutoring.durations", "tutoring.group_classes_enabled", "tutor_listing.mode", "tutor_listing.trial_days", "tutor_listing.grace_days",
			"classroom.cost.fx.ETB", "classroom.cost.currency", "classroom.cost.safety_factor_pct", "classroom.cost.video_per_minute_micro_usd",
			"classroom.cost.audio_per_minute_micro_usd",
			"tutoring.payments_enabled", "tutoring.cancel_free_hours", "tutoring.reviews_enabled");

	@Autowired
	protected ControllableBusyTimes busy;

	@BeforeEach
	void marketplaceDefaults() {
		resetMarketplace();
	}

	@AfterEach
	void marketplaceCleanUp() throws InterruptedException {
		resetMarketplace();
		this.busy.reset();
		this.clock.reset();
		awaitSwitchEvents();
	}

	/**
	 * A change of {@code tutoring.home_enabled} (a test's own, and the clearing above) is delivered to an asynchronous listener that recomputes the
	 * tutors' summaries: a test must not end while a delivery is still on its way, or it could write into the next test's tutors.
	 */
	protected void awaitSwitchEvents() throws InterruptedException {
		for (int i = 0; i < 100; i++) {
			Integer open = this.jdbc.queryForObject(
					"select count(*) from event_publication where completion_date is null and serialized_event like '%tutoring.home_enabled%'", Integer.class);
			if (open == null || open == 0) {
				return;
			}
			Thread.sleep(100);
		}
	}

	protected void resetMarketplace() {
		for (String key : KEYS) {
			for (SettingScope scope : List.of(SettingScope.platform(), SettingScope.country(COUNTRY))) {
				try {
					this.settings.clear(key, scope, this.personas.platformAdmin().userId());
				}
				catch (com.nemaz.school.common.error.ApiException ex) {
					// nothing to clear
				}
			}
		}
	}

	protected void set(String key, Object value) {
		this.settings.set(key, SettingScope.platform(), this.json.valueToTree(value), this.personas.platformAdmin().userId());
	}

	/** Online prices need no floor: the platform takes no commission. The tests of the floor itself switch it back on. */
	protected void noCommission() {
		set("tutoring.commission_enabled", false);
	}

	protected void marketplaceOn() {
		set("tutoring.enabled", true);
	}

	protected void homeOn() {
		set("tutoring.home_enabled", true);
	}

	// --- tutors -------------------------------------------------------------------------------------------------------

	/** A tutor in the directory (verified, approved, subscribed) who lists the given subjects. */
	protected Persona listedTutor(String label, String... subjects) throws Exception {
		Persona tutor = listed(label);
		call(HttpMethod.PUT, TUTORS + "/me/subjects", tutor, map("subjects", List.of(subjects)), 200);
		// a change of subject names is reviewed words: approve the listing again
		approveListing(tutor);
		return tutor;
	}

	protected List<UUID> subjectIds(Persona tutor) throws Exception {
		List<UUID> ids = new ArrayList<>();
		call(HttpMethod.GET, TUTORS + "/me", tutor, null, 200).get("subjects").forEach((s) -> ids.add(UUID.fromString(s.get("id").asString())));
		return ids;
	}

	/** Whether a verified adult finds the tutor's profile in the directory (the profile read is the same rule as the search). */
	protected boolean visible(Persona family, Persona tutor) throws Exception {
		int status = perform(HttpMethod.GET, DIR + "/tutors/" + tutor.userId(), family, null).andReturn().getResponse().getStatus();
		org.assertj.core.api.Assertions.assertThat(status).isIn(200, 404);
		return status == 200;
	}

	protected static Map<String, Object> price(int minutes, long minor) {
		return map("durationMinutes", minutes, "priceMinor", minor);
	}

	@SafeVarargs
	protected static Map<String, Object> online(List<UUID> subjects, String media, Map<String, Object>... prices) {
		return map("deliveryMode", "ONLINE", "mediaFormat", media, "subjectIds", subjects, "prices", List.of(prices));
	}

	@SafeVarargs
	protected static Map<String, Object> home(List<UUID> subjects, List<UUID> places, Map<String, Object>... prices) {
		return map("deliveryMode", "HOME", "subjectIds", subjects, "locationIds", places, "prices", List.of(prices));
	}

	protected JsonNode createService(Persona tutor, Map<String, Object> body, int status) throws Exception {
		return call(HttpMethod.POST, SERVICES, tutor, body, status);
	}

	/** The ids of the tutor's places (areas created by the test). */
	protected List<UUID> places(Persona tutor, UUID... areas) throws Exception {
		List<Object> locations = new ArrayList<>();
		for (UUID area : areas) {
			locations.add(map("areaId", area));
		}
		JsonNode view = call(HttpMethod.PUT, TUTORS + "/me/locations", tutor, map("locations", locations), 200);
		List<UUID> ids = new ArrayList<>();
		view.get("locations").forEach((l) -> ids.add(UUID.fromString(l.get("id").asString())));
		return ids;
	}

}
