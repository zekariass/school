package com.nemaz.school.translation.infrastructure;

import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the provider named by {@code school.translation.provider}: {@code google} or {@code openai}; {@code none} (the
 * default) registers nothing. A named provider without its key (or OpenAI without a model) does not start: the constructors
 * refuse, and in deployed profiles {@code DeploymentConfigValidator} says so before any bean exists.
 */
@Configuration(proxyBeanMethods = false)
class TranslationConfig {

	@Bean
	@ConditionalOnProperty(name = "school.translation.provider", havingValue = "google")
	GoogleTranslationProvider googleTranslationProvider(TranslationProperties props, JsonMapper json) {
		return new GoogleTranslationProvider(props, json);
	}

	@Bean
	@ConditionalOnProperty(name = "school.translation.provider", havingValue = "openai")
	OpenAiTranslationProvider openAiTranslationProvider(TranslationProperties props, JsonMapper json) {
		return new OpenAiTranslationProvider(props, json);
	}

}
