package com.nemaz.school.translation.infrastructure;

import java.net.URI;
import java.time.Duration;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The machine-translation provider ({@code school.translation.*}). {@code provider} is {@code none} (the default: nothing is
 * sent anywhere and every "Translate" answers 503), {@code google} or {@code openai}. Keys come only from the environment
 * ({@code SCHOOL_TRANSLATION_GOOGLE_API_KEY}, {@code SCHOOL_TRANSLATION_OPENAI_API_KEY}); the OpenAI model has no default
 * ({@code SCHOOL_TRANSLATION_OPENAI_MODEL}). {@code DeploymentConfigValidator} refuses a deployed start with a named provider
 * whose key (or model) is missing. {@code toString} never shows a key.
 */
@ConfigurationProperties("school.translation")
public record TranslationProperties(@DefaultValue("none") String provider, @DefaultValue("PT5S") Duration connectTimeout,
		@DefaultValue("PT20S") Duration timeout, @DefaultValue("P90D") Duration cacheRetention, @DefaultValue Google google,
		@DefaultValue OpenAi openai) {

	/** The supported values of {@code provider}. */
	public static final Set<String> PROVIDERS = Set.of("none", "google", "openai");

	public TranslationProperties {
		if (provider == null || provider.isBlank()) {
			provider = "none";
		}
		if (!PROVIDERS.contains(provider)) {
			throw new IllegalStateException(
					"school.translation.provider (SCHOOL_TRANSLATION_PROVIDER) must be one of none, google, openai (lower case)");
		}
	}

	/** Cloud Translation - Basic (v2). */
	public record Google(@DefaultValue("https://translation.googleapis.com") URI baseUrl, @DefaultValue("") String apiKey) {

		@Override
		public String toString() {
			return "Google[" + this.baseUrl + ", key " + (isBlank(this.apiKey) ? "unset" : "set") + "]";
		}

	}

	/**
	 * OpenAI Chat Completions (or a compatible endpoint at {@code baseUrl}). {@code temperature} is sent as a number unless
	 * blank (some reasoning models accept only their default and refuse the field).
	 */
	public record OpenAi(@DefaultValue("https://api.openai.com/v1") URI baseUrl, @DefaultValue("") String apiKey,
			@DefaultValue("") String model, @DefaultValue("0") String temperature,
			@DefaultValue("4000") int maxCompletionTokens) {

		@Override
		public String toString() {
			return "OpenAi[" + this.baseUrl + ", " + this.model + ", key " + (isBlank(this.apiKey) ? "unset" : "set") + "]";
		}

	}

	static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

}
