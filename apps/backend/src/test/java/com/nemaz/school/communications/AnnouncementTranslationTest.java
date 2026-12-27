package com.nemaz.school.communications;

import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.RecordingTranslationProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * "Translate" of announcements (proposed decision D76): a person's translation wins, a machine translation is offered only
 * without one, only for a published announcement its reader may read, off by default, names of the addressed people masked.
 */
@IntegrationTest
class AnnouncementTranslationTest extends CommunicationsTestSupport {

	@Autowired
	RecordingTranslationProvider translator;

	@AfterEach
	void resetTranslator() {
		this.translator.reset();
	}

	private static String url(Comms c, UUID id, String language) {
		return c.api() + "/" + id + "/translation" + ((language != null) ? "?language=" + language : "");
	}

	private UUID publish(Comms c, Map<String, Object> request) throws Exception {
		return UUID.fromString(call(HttpMethod.POST, c.api(), c.admin(), with(request, "mode", "PUBLISH"), 201).get("id").asString());
	}

	@Test
	void offByDefaultThenOnlyThroughAProviderAndOnlyForReaders() throws Exception {
		Comms c = comms("ann-tr-access");
		UUID id = publish(c, with(announcement("Sports day", "Bring water and a hat", classAudience(c.class1A())),
				"bodyLanguageCode", "en"));
		assertThat(code(post(url(c, id, "om"), c.gA1(), null, 403))).isEqualTo("announcement.translation_disabled");
		setting(c.schoolId(), "announcements.translation.enabled", true);
		assertThat(code(post(url(c, id, "om"), c.gA1(), null, 503))).isEqualTo("translation.unavailable");
		this.translator.available(true);
		// who may not read it learns nothing
		for (var outsider : new com.nemaz.school.support.Persona[] { c.gB1(), c.gX(), c.gRevoked() }) {
			assertThat(statusOf(HttpMethod.POST, url(c, id, "om"), outsider, null)).as(outsider.name()).isEqualTo(404);
		}
		assertThat(this.translator.received()).isEmpty();
		JsonNode translated = post(url(c, id, "om"), c.gA1(), null, 200);
		assertThat(translated.get("title").asString()).isEqualTo("[om] Sports day");
		assertThat(translated.get("body").asString()).isEqualTo("[om] Bring water and a hat");
		assertThat(translated.get("machineTranslated").asBoolean()).isTrue();
		assertThat(translated.get("provider").asString()).isEqualTo("fake");
		assertThat(translated.get("sourceLanguage").asString()).isEqualTo("en");
		assertThat(this.translator.received()).hasSize(2);
		// cached for every reader; the original is untouched
		assertThat(post(url(c, id, "om"), c.gSib(), null, 200).get("cached").asBoolean()).isTrue();
		assertThat(this.translator.received()).hasSize(2);
		assertThat(get(c.api() + "/" + id, c.gA1()).get("body").asString()).isEqualTo("Bring water and a hat");
		// a language outside the school's country
		assertThat(code(post(url(c, id, "sw"), c.gA1(), null, 422))).isEqualTo("translation.language_not_offered");
	}

	@Test
	void aPersonsTranslationWinsAndDraftsAreNeverTranslated() throws Exception {
		Comms c = comms("ann-tr-human");
		setting(c.schoolId(), "announcements.translation.enabled", true);
		this.translator.available(true);
		UUID id = publish(c, with(announcement("Sports day", "Bring water", classAudience(c.class1A())), "bodyLanguageCode", "en",
				"translations", Map.of("am", Map.of("title", "የስፖርት ቀን", "body", "ውሃ ይዘው ይምጡ"))));
		JsonNode human = post(url(c, id, "am"), c.gA1(), null, 200);
		assertThat(human.get("title").asString()).isEqualTo("የስፖርት ቀን");
		assertThat(human.get("body").asString()).isEqualTo("ውሃ ይዘው ይምጡ");
		assertThat(human.get("machineTranslated").asBoolean()).isFalse();
		assertThat(human.path("provider").isNull() || human.path("provider").isMissingNode()).isTrue();
		assertThat(this.translator.received()).isEmpty();
		// a draft is not translated, not even for its author
		JsonNode draft = call(HttpMethod.POST, c.api(), c.admin(), announcement("Draft", "Not yet", classAudience(c.class1A())), 201);
		UUID draftId = UUID.fromString(draft.get("id").asString());
		assertThat(code(post(url(c, draftId, "om"), c.admin(), null, 409))).isEqualTo("announcement.translation_not_published");
		assertThat(this.translator.received()).isEmpty();
	}

	@Test
	void theNamesOfTheAddressedPeopleAndTheirChildrenAreMasked() throws Exception {
		Comms c = comms("ann-tr-mask");
		setting(c.schoolId(), "announcements.translation.enabled", true);
		this.translator.available(true);
		UUID id = publish(c, with(announcement("About Abel", "Abel was brave today. Call 0911 123 456.", userAudience(c.gA1().userId())),
				"bodyLanguageCode", "en"));
		JsonNode translated = post(url(c, id, "om"), c.gA1(), null, 200);
		assertThat(translated.get("body").asString()).contains("Abel").contains("0911 123 456");
		assertThat(this.translator.received()).hasSize(2);
		this.translator.received().forEach((r) -> assertThat(r.text()).doesNotContain("Abel").doesNotContain("0911"));
	}

}
