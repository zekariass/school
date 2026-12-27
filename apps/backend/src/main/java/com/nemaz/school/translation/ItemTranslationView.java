package com.nemaz.school.translation;

import com.nemaz.school.translation.ContentTranslator.Translation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** The answer of the translate endpoints of announcements, story captions, calendar events and assignments. */
@Schema(description = "A translation of an item's texts, always labelled: machineTranslated is false only when the text was already in the target language or a person wrote this translation")
public record ItemTranslationView(
		@Schema(description = "The translated title (announcements, events, assignments); null for a story caption or a missing field") String title,
		@Schema(description = "The translated body, caption, description or instructions; null when the item has none") String body,
		@Schema(description = "The language of the original: stated by the author, else detected by the provider; null when unknown") String sourceLanguage,
		@NotNull String targetLanguage, @NotNull boolean machineTranslated,
		@Schema(description = "Who translated it (google, openai) for the label; null for a person's translation or the original") String provider,
		@NotNull boolean cached) {

	/** From a two-field translation (title, body). */
	public static ItemTranslationView of(Translation t) {
		return new ItemTranslationView(t.texts().get(0), (t.texts().size() > 1) ? t.texts().get(1) : null, t.sourceLanguage(),
				t.targetLanguage(), t.machineTranslated(), t.provider(), t.cached());
	}

	/** From a one-field translation (a story caption). */
	public static ItemTranslationView body(Translation t) {
		return new ItemTranslationView(null, t.text(), t.sourceLanguage(), t.targetLanguage(), t.machineTranslated(),
				t.provider(), t.cached());
	}

	@Override
	public String toString() {
		return "ItemTranslationView[" + this.sourceLanguage + "->" + this.targetLanguage + ", redacted]";
	}

}
