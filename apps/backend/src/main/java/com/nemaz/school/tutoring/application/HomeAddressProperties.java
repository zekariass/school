package com.nemaz.school.tutoring.application;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.tutoring.encryption.*} (M48): the keys that seal the address a family gives a home tutor ({@link HomeAddressCipher}).
 * {@code keys} maps a key id (letters, digits, {@code _}, {@code -}; lower case from the environment:
 * {@code SCHOOL_TUTORING_ENCRYPTION_KEYS_K1}) to a base64 AES-256 key (32 random bytes); {@code activeKeyId} is the key new addresses use,
 * every listed key still opens what it sealed (rotation). Nothing is configured by default. The marketplace ships switched off, so a
 * deployed profile does not demand a key until home tutorials are used: without one, giving or reading an address is refused (503
 * {@code tutoring.encryption_unavailable}), never stored in the clear. A key that is configured must be valid and not one of the
 * repository's ({@code DeploymentConfigValidator}). The development key lives in {@code application-local.yaml}. Never logged.
 */
@ConfigurationProperties("school.tutoring.encryption")
public record HomeAddressProperties(String activeKeyId, @DefaultValue Map<String, String> keys) {

	@Override
	public String toString() {
		return "HomeAddressProperties[redacted]";
	}

}
