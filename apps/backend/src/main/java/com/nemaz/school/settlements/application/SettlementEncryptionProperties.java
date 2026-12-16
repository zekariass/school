package com.nemaz.school.settlements.application;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.settlements.encryption.*} (D46): the keys that seal a school's payout account number ({@link AccountNumberCipher}).
 * {@code keys} maps a key id (letters, digits, {@code _}, {@code -}; lower case from the environment:
 * {@code SCHOOL_SETTLEMENTS_ENCRYPTION_KEYS_K1}) to a base64 AES-256 key (32 random bytes); {@code activeKeyId} is the key new numbers
 * use, every listed key still opens what it sealed (rotation). Nothing is configured by default: school payouts ship switched off, so a
 * deployed profile does not demand a key until they are used; without one, registering or reading an account number is refused (503
 * {@code settlement.encryption_unavailable}), never stored in the clear. A configured key must be valid and not one of the repository's
 * ({@code DeploymentConfigValidator}). The development key lives in {@code application-local.yaml}. Never logged.
 */
@ConfigurationProperties("school.settlements.encryption")
public record SettlementEncryptionProperties(String activeKeyId, @DefaultValue Map<String, String> keys) {

	@Override
	public String toString() {
		return "SettlementEncryptionProperties[redacted]";
	}

}
