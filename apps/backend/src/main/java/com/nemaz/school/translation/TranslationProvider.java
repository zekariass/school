package com.nemaz.school.translation;

/**
 * The machine-translation adapter (decisions D5 and, proposed, D76). The platform ships two implementations, chosen by
 * {@code school.translation.provider}: {@code google} (Cloud Translation Basic v2) and {@code openai} (Chat Completions);
 * {@code none} (the default) registers no bean and every "Translate" answers 503 {@code translation.unavailable}. An
 * implementation receives only the text and the two language codes: never ids, names of children, tags or any other context,
 * and {@link ContentTranslator} has already masked student names, e-mail addresses and phone-like numbers as {@code [[n]]}
 * placeholders, which the provider must return unchanged. Implementations never log the text, request or answer bodies.
 */
public interface TranslationProvider {

	/** A short stable name stored with each cached translation and shown in the label ({@code google}, {@code openai}). */
	String name();

	/** Whether the provider is configured and usable right now. */
	default boolean available() {
		return true;
	}

	/**
	 * Translates {@code request.text()} into {@code request.targetLanguage()}.
	 *
	 * @throws TranslationException when the provider fails (the caller answers 503 and caches nothing)
	 */
	String translate(TranslationRequest request) throws TranslationException;

	/**
	 * Like {@link #translate}, also returning the language the provider detected when the request named none (null when the
	 * provider does not say).
	 */
	default Translated translateDetecting(TranslationRequest request) throws TranslationException {
		return new Translated(translate(request), null);
	}

	/** A provider's answer: the translated text and, when the request named no source language, the detected one. */
	record Translated(String text, String detectedSourceLanguage) {

		@Override
		public String toString() {
			return "Translated[" + this.detectedSourceLanguage + ", redacted]";
		}

	}

	/** {@code sourceLanguage} is null when the author did not state one (the provider detects it). */
	record TranslationRequest(String text, String sourceLanguage, String targetLanguage) {

		@Override
		public String toString() {
			return "TranslationRequest[" + this.sourceLanguage + "->" + this.targetLanguage + "]";
		}

	}

	/** A provider failure. The message is a fixed code-like text, never a body or the translated text. */
	class TranslationException extends Exception {

		public TranslationException(String message, Throwable cause) {
			super(message, cause);
		}

	}

}
