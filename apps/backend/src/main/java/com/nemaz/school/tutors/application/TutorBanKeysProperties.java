package com.nemaz.school.tutors.application;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.tutors.ban-markers.*} (M27a): the keys of the tutor ban markers ({@link TutorBanKeys}). {@code keys} maps a key id
 * (letters, digits, {@code _}, {@code -}; lower case from the environment: {@code SCHOOL_TUTORS_BAN_MARKERS_KEYS_K1}) to a base64 HMAC
 * key of 32 random bytes; {@code activeKeyId} hashes new markers, every listed key still matches. Nothing is configured by default;
 * the development values live in {@code application-local.yaml} and the test profile only. Secrets: never logged.
 */
@ConfigurationProperties("school.tutors.ban-markers")
public record TutorBanKeysProperties(String activeKeyId, @DefaultValue Map<String, String> keys) {

	@Override
	public String toString() {
		return "TutorBanKeysProperties[redacted]";
	}

}
