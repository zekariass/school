package com.nemaz.school.translation;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/**
 * Machine translation of one readable item for its reader (decisions D5 and, proposed, D76). The owning module decides with its
 * <b>own read rule</b> that the caller may read the item now (published, visible, not hidden) and then calls
 * {@link #translate}; this service never decides who may read what. It then:
 * <ol>
 * <li>refuses with the area's 403 while the school's switch is off ({@link TranslationArea#settingKey()});</li>
 * <li>picks the target language: the requested one, which must be a language of the school's country ({@code CountryResolver},
 * D42; 400 {@code translation.language_invalid} for an unknown code, 422 {@code translation.language_not_offered} for one the
 * country does not list), else the caller's own UI language when the country lists it, else the country's default language;</li>
 * <li>answers from the cache ({@code content_translations}, keyed by item, field, target and a hash of the text, so an edited
 * text is translated again) without calling anybody;</li>
 * <li>otherwise sends only the text, with the names of {@link TranslationJob#maskUserIds()} and every e-mail address and
 * phone-like number replaced by {@code [[n]]} placeholders, to the configured {@link TranslationProvider}, put the originals back
 * locally and caches the result. Each provider call counts against the caller (60 an hour) and the school (a platform setting
 * per day); both limits fail closed. A provider failure, or an answer that lost a placeholder, is 503
 * {@code translation.unavailable} and nothing is cached.</li>
 * </ol>
 * The result is always labelled: {@code machineTranslated} is true unless the text already was in the target language.
 */
public interface ContentTranslator {

	/** The configured provider's name ({@code google}, {@code openai}), or null when none is usable. */
	String providerName();

	/** Whether the area's module is entitled, its switch is on for the school and a provider is usable. */
	boolean enabled(TranslationArea area, UUID schoolId);

	/**
	 * The target language the rules of {@link #translate} pick for {@code requested} (for a module that first looks for a
	 * translation a person wrote): 400 {@code translation.language_invalid}, 422 {@code translation.language_not_offered}.
	 */
	String target(CurrentUser user, UUID schoolId, String requested);

	/** Translates the fields of one item the caller may read (checked by the caller). */
	Translation translate(CurrentUser user, TranslationJob job);

	/** What is cached for an item: the owning module deletes it with the item (data-subject erasure, hard deletes). */
	void forget(SourceType type, Collection<UUID> sourceIds);

	/** The kinds of item a cached translation belongs to ({@code content_translations.source_type}). */
	enum SourceType {

		POST, POST_COMMENT, STORY, MESSAGE, ANNOUNCEMENT, CALENDAR_EVENT, ASSIGNMENT

	}

	/**
	 * One item to translate.
	 *
	 * @param sourceLanguage the language the author stated, or null (the provider detects it)
	 * @param fields the texts, in order (a blank field stays blank)
	 * @param maskUserIds the students tied to the item, whose names are masked before the text leaves the platform
	 * @param requestedLanguage the {@code language} the client asked for, or null for the default
	 */
	record TranslationJob(TranslationArea area, UUID schoolId, SourceType sourceType, UUID sourceId, String sourceLanguage,
			List<Field> fields, Collection<UUID> maskUserIds, String requestedLanguage) {

		public TranslationJob {
			fields = List.copyOf(fields);
			maskUserIds = (maskUserIds != null) ? List.copyOf(maskUserIds) : List.of();
		}

		/** A single-field job (the text of a post, comment, message or story caption). */
		public static TranslationJob of(TranslationArea area, UUID schoolId, SourceType sourceType, UUID sourceId,
				String sourceLanguage, String field, String text, Collection<UUID> maskUserIds, String requestedLanguage) {
			return new TranslationJob(area, schoolId, sourceType, sourceId, sourceLanguage, List.of(new Field(field, text)),
					maskUserIds, requestedLanguage);
		}

		@Override
		public String toString() {
			return "TranslationJob[" + this.area + ", " + this.sourceType + ", " + this.fields.size() + " fields, redacted]";
		}

	}

	/** A named text of the item ({@code body}, {@code title}, {@code caption}, {@code description}, {@code instructions}). */
	record Field(String name, String text) {

		@Override
		public String toString() {
			return "Field[" + this.name + ", redacted]";
		}

	}

	/**
	 * The translated fields, in the order of the job (null where the field was blank).
	 *
	 * @param sourceLanguage the stated language, else the one the provider detected (when it is a known language), else null
	 * @param provider the provider that made it (also for cached results), null when nothing was translated
	 * @param cached true when no provider was called
	 */
	record Translation(List<String> texts, String sourceLanguage, String targetLanguage, boolean machineTranslated,
			String provider, boolean cached) {

		public String text() {
			return this.texts.getFirst();
		}

		@Override
		public String toString() {
			return "Translation[" + this.sourceLanguage + "->" + this.targetLanguage + ", " + this.provider + ", redacted]";
		}

	}

}
