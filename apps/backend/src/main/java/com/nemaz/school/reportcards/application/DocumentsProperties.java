package com.nemaz.school.reportcards.application;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code school.documents.*} (M41): the server secrets and address of document verification.
 * <ul>
 * <li>{@code secrets.keys} maps a key id (lower case from the environment: {@code SCHOOL_DOCUMENTS_SECRETS_KEYS_K1}) to a base64
 * HMAC key (32 random bytes) under which the verification tokens are hashed; {@code secrets.active-key-id} is the key of new
 * documents, every listed key still verifies. A key that verified a document must stay listed as long as that document should.</li>
 * <li>{@code verify-base-url} is the web application's address; the QR code of a document points at
 * {@code {verify-base-url}/{language}/verify/{token}}.</li>
 * <li>{@code verify.per-minute}, {@code verify.failures-per-minute} and {@code verify.per-prefix} limit the public lookup.</li>
 * </ul>
 * Nothing is configured by default: while the keys or the address are missing nothing can be issued (503
 * {@code reportcards.secrets_unavailable}); the module ships switched off, so a deployment that does not use it needs neither.
 */
@ConfigurationProperties("school.documents")
public record DocumentsProperties(@DefaultValue Secrets secrets, String verifyBaseUrl, @DefaultValue Verify verify) {

	public record Secrets(String activeKeyId, @DefaultValue Map<String, String> keys) {

		@Override
		public String toString() {
			return "Secrets[redacted]";
		}

	}

	public record Verify(@DefaultValue("30") int perMinute, @DefaultValue("10") int failuresPerMinute, @DefaultValue("30") int perPrefix) {
	}

}
