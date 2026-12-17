package com.nemaz.school.tutoring.application;

import java.nio.charset.StandardCharsets;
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
 * Application-level AEAD of the address a family gives a home tutor (M48), the same envelope as the safeguarding incidents
 * ({@code safeguarding.infrastructure.IncidentCipher}, which another module may not use, so this is its twin with its own keys): AES-256-GCM,
 * a fresh random 96-bit nonce for every address, the key id stored with the ciphertext so keys can rotate, and the request's own context
 * ({@code home-request:<id>:address}) as additional authenticated data, so a ciphertext cannot be moved to another request. Envelope:
 * {@code v1.<keyId>.<nonce>.<ciphertext+tag>} (base64url, no padding). Fails closed: without an active key nothing is sealed and nothing
 * is opened (503), and a plaintext address is never stored. The address exists in memory only while it is sealed or read.
 */
@Component
class HomeAddressCipher {

	static final String VERSION = "v1";

	private static final Pattern KEY_ID = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");

	private static final int NONCE_BYTES = 12;

	private static final int TAG_BITS = 128;

	private final SecureRandom random = new SecureRandom();

	private final Map<String, SecretKeySpec> keys;

	private final String activeKeyId;

	HomeAddressCipher(HomeAddressProperties properties) {
		this.keys = parse(properties.keys());
		String active = (properties.activeKeyId() == null) ? null : properties.activeKeyId().trim();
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
				throw new IllegalStateException("A tutoring encryption key id is not valid (letters, digits, _ and -, 1-32)");
			}
			byte[] raw;
			try {
				raw = Base64.getDecoder().decode(value.trim());
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalStateException("Tutoring encryption key '" + id + "' is not valid base64");
			}
			if (raw.length != 32) {
				throw new IllegalStateException("Tutoring encryption key '" + id + "' must be 32 bytes (AES-256)");
			}
			keys.put(id, new SecretKeySpec(raw, "AES"));
		});
		return keys;
	}

	/** True when a new address can be sealed (an active key is configured and listed). */
	boolean available() {
		return this.activeKeyId != null;
	}

	/** The context an address is bound to. */
	static String contextOf(UUID requestId) {
		return "home-request:" + requestId + ":address";
	}

	/** The context the venue of a HOME group class's weekly time (M47d) is bound to: a venue cannot be moved to another time. */
	static String venueContextOf(UUID sectionId) {
		return "group-section:" + sectionId + ":venue";
	}

	/** Seals {@code plain} for the context {@code aad}; fails closed (503) without an active key. */
	String encrypt(String plain, String aad) {
		if (this.activeKeyId == null) {
			throw unavailable();
		}
		byte[] nonce = new byte[NONCE_BYTES];
		this.random.nextBytes(nonce);
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, this.keys.get(this.activeKeyId), new GCMParameterSpec(TAG_BITS, nonce));
			cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
			byte[] ciphertext = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
			Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
			return VERSION + "." + this.activeKeyId + "." + enc.encodeToString(nonce) + "." + enc.encodeToString(ciphertext);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Encryption failed");
		}
	}

	/** Opens an envelope with the key it names (an old key still works); null stays null. A key that is gone is 503, a damaged envelope an error without detail. */
	String decrypt(String envelope, String aad) {
		if (envelope == null) {
			return null;
		}
		String[] parts = envelope.split("\\.");
		if (parts.length != 4 || !VERSION.equals(parts[0])) {
			throw new IllegalStateException("Unknown tutoring ciphertext format");
		}
		SecretKeySpec key = this.keys.get(parts[1]);
		if (key == null) {
			throw unavailable();
		}
		try {
			Base64.Decoder dec = Base64.getUrlDecoder();
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, dec.decode(parts[2])));
			cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
			return new String(cipher.doFinal(dec.decode(parts[3])), StandardCharsets.UTF_8);
		}
		catch (GeneralSecurityException | IllegalArgumentException ex) {
			throw new IllegalStateException("Tutoring ciphertext could not be authenticated");
		}
	}

	/** The key id an envelope names (for tests and rotation reports); null for null. */
	static String keyIdOf(String envelope) {
		if (envelope == null) {
			return null;
		}
		String[] parts = envelope.split("\\.");
		return (parts.length == 4) ? parts[1] : null;
	}

	private static ApiException unavailable() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "tutoring.encryption_unavailable");
	}

}
