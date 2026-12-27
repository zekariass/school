package com.nemaz.school.translation;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.feed.FeedTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The canary of the translation module: the text that is translated, and its translation, exist in the item's own table and in
 * {@code content_translations} only: never in logs, audit rows, stored events or notifications, also when the provider fails.
 * The provider gets the text with the tagged child's name masked, and nothing else.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class TranslationNoTextLeakTest extends FeedTestSupport {

	@Test
	void translatedTextIsNeverInLogsAuditEventsOrNotifications(CapturedOutput output) throws Exception {
		Feed f = feed("translate-leak");
		setting(f.schoolId(), "feed.translation.enabled", true);
		this.translator.available(true);
		grant(f.guardian1(), f.s1());
		UUID photo = photo(f.lead(), f.classId());
		String id = classPost(f.lead(), f, "Abel CANARY-POST-TEXT", 201, Map.of("media", refs(photo), "studentIds",
				List.of(f.s1().toString()), "bodyLanguageCode", "en")).get("id").asString();
		String comment = post(f.api() + "/posts/" + id + "/comments", f.guardian1(), Map.of("body", "CANARY-COMMENT-TEXT"), 201)
			.get("id").asString();
		post(f.api() + "/posts/" + id + "/translation?language=am", f.guardian1(), null, 200);
		post(f.api() + "/posts/" + id + "/translation?language=om", f.guardian2(), null, 200);
		post(f.api() + "/posts/" + id + "/comments/" + comment + "/translation?language=am", f.guardian2(), null, 200);
		// a failing provider logs its name and a failure class only
		this.translator.failing(true);
		post(f.api() + "/posts/" + id + "/translation?language=ti", f.guardian1(), null, 503);

		// what the provider got: masked text and two codes, nothing else
		assertThat(this.translator.received()).hasSize(4);
		this.translator.received().forEach((r) -> {
			assertThat(r.text()).doesNotContain("Abel");
			assertThat(r.toString()).doesNotContain("CANARY");
		});
		// the translations are where they belong
		assertThat(this.jdbc.queryForObject("select count(*) from content_translations where translated_text like '%CANARY%'",
				Integer.class)).isGreaterThanOrEqualTo(3);

		List<String> audit = this.jdbc.queryForList(
				"select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?", String.class,
				f.schoolId());
		assertThat(String.join("\n", audit)).doesNotContain("CANARY").doesNotContain("[am]");
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication", String.class);
		assertThat(String.join("\n", events)).doesNotContain("[am] ").doesNotContain("[om] ");
		List<String> notes = this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, f.schoolId());
		assertThat(String.join("\n", notes)).doesNotContain("CANARY");
		assertThat(output.getAll()).doesNotContain("CANARY").doesNotContain("[am] ").contains("Translation provider fake failed");
	}

}
