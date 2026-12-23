package com.nemaz.school.identity.application;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.nemaz.school.common.error.ApiException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Seals the TOTP secret of an account (U-51) with the envelope the platform uses for its other sealed values
 * ({@code safeguarding.infrastructure.IncidentCipher}, which another module may not use, so this is its twin with its own keys):
 * AES-256-GCM, a fresh random 96-bit nonce per secret, the key id stored with the ciphertext so keys can rotate, and the account
 * ({@code mfa:<userId>:totp}) as additional authenticated data, so a sealed secret cannot be moved to another account. Envelope:
 * {@code v1.<keyId>.<nonce>.<ciphertext+tag>} (base64url, no padding). Fails closed: without an active key nothing is sealed (503
 * {@code mfa.encryption_unavailable}) and a secret is never stored in the clear. The plain secret exists in memory only while it is
 * sealed, shown once or checked.
 */
@Component
class MfaSecretCipher {

	static final String VERSION = "v1";

	private static final Pattern KEY_ID = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");

	private static final int NONCE_BYTES = 12;

	private static final int TAG_BITS = 128;

	private final SecureRandom random = new SecureRandom();

	private final Map<String, SecretKeySpec> keys;

	private final String activeKeyId;

	MfaSecretCipher(MfaProperties properties) {
		this.keys = parse(properties.encryption().keys());
		String active = (properties.encryption().activeKeyId() == null) ? null : properties.encryption().activeKeyId().trim();
		this.activeKeyId = (active != null && this.keys.containsKey(active)) ? active : null;
	}

	/** Parses the configured keys: blank values (an unset slot) are ignored, a malformed key is a startup error. */
	static Map<String, SecretKeySpec> parse(Map<String, String> configured) {
		Map<String, SecretKeySpec> keys = new LinkedHashMap<>();
		if (configured == null) {
			return keys;
		}
		configured.forEach((id, value) -> {
			if (value == null || value.isBlank() || value.contains("${")) {
				return;
			}
			if (!KEY_ID.matcher(id).matches()) {
				throw new IllegalStateException("A second-factor encryption key id is not valid (letters, digits, _ and -, 1-32)");
			}
			byte[] raw;
			try {
				raw = Base64.getDecoder().decode(value.trim());
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalStateException("Second-factor encryption key '" + id + "' is not valid base64");
			}
			if (raw.length != 32) {
				throw new IllegalStateException("Second-factor encryption key '" + id + "' must be 32 bytes (AES-256)");
			}
			keys.put(id, new SecretKeySpec(raw, "AES"));
		});
		return keys;
	}

	/** True when a new secret can be sealed. */
	boolean available() {
		return this.activeKeyId != null;
	}

	static String contextOf(UUID userId) {
		return "mfa:" + userId + ":totp";
	}

	/** Seals {@code secret} for the account; fails closed (503) without an active key. */
	String seal(byte[] secret, UUID userId) {
		if (this.activeKeyId == null) {
			throw unavailable();
		}
		byte[] nonce = new byte[NONCE_BYTES];
		this.random.nextBytes(nonce);
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, this.keys.get(this.activeKeyId), new GCMParameterSpec(TAG_BITS, nonce));
			cipher.updateAAD(contextOf(userId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
			byte[] ciphertext = cipher.doFinal(secret);
			Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
			return VERSION + "." + this.activeKeyId + "." + enc.encodeToString(nonce) + "." + enc.encodeToString(ciphertext);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Encryption failed");
		}
	}

	/** Opens an envelope with the key it names (an old key still works). A key that is gone is 503, a damaged envelope an error. */
	byte[] open(String envelope, UUID userId) {
		String[] parts = envelope.split("\\.");
		if (parts.length != 4 || !VERSION.equals(parts[0])) {
			throw new IllegalStateException("Unknown second-factor ciphertext format");
		}
		SecretKeySpec key = this.keys.get(parts[1]);
		if (key == null) {
			throw unavailable();
		}
		try {
			Base64.Decoder dec = Base64.getUrlDecoder();
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, dec.decode(parts[2])));
			cipher.updateAAD(contextOf(userId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
			return cipher.doFinal(dec.decode(parts[3]));
		}
		catch (GeneralSecurityException | IllegalArgumentException ex) {
			throw new IllegalStateException("Second-factor ciphertext could not be authenticated");
		}
	}

	/** The key id an envelope names (rotation reports and tests). */
	static String keyIdOf(String envelope) {
		String[] parts = envelope.split("\\.");
		return (parts.length == 4) ? parts[1] : null;
	}

	private static ApiException unavailable() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "mfa.encryption_unavailable");
	}

	@Override
	public String toString() {
		return "MfaSecretCipher[redacted]";
	}

}
