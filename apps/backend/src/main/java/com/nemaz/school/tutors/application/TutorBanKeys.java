package com.nemaz.school.tutors.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.nemaz.school.common.error.ApiException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The keys of the tutor ban markers (M27a): {@code HMAC-SHA256(key, "tutor-ban-" + kind + ":" + value)} as hex, with the key named by
 * its id (stored next to the hash). A dedicated map of keys ({@code school.tutors.ban-markers.keys}, base64 of 32 random bytes each)
 * with an active id: the active key hashes new markers, every listed key still matches, so a rotation voids no ban. Not the sign-in
 * pepper. While no key is configured the markers cannot be checked, so profile creation and verification are refused (503
 * {@code tutor.ban_keys_unavailable}); the directory ships switched off. The key material never leaves this class.
 */
@Component
class TutorBanKeys {

	private static final Pattern KEY_ID = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");

	private static final String HMAC = "HmacSHA256";

	private final Map<String, SecretKeySpec> keys = new LinkedHashMap<>();

	private final String activeKeyId;

	TutorBanKeys(TutorBanKeysProperties properties) {
		properties.keys().forEach((id, value) -> {
			if (value != null && !value.isBlank() && !value.contains("${")) {
				if (!KEY_ID.matcher(id).matches()) {
					throw new IllegalStateException("A tutor ban marker key id is not valid (letters, digits, _ and -, 1-32)");
				}
				byte[] raw;
				try {
					raw = Base64.getDecoder().decode(value.trim());
				}
				catch (IllegalArgumentException ex) {
					throw new IllegalStateException("The tutor ban marker key '" + id + "' is not valid base64");
				}
				if (raw.length != 32) {
					throw new IllegalStateException("The tutor ban marker key '" + id + "' must be 32 bytes");
				}
				this.keys.put(id, new SecretKeySpec(raw, HMAC));
			}
		});
		String active = (properties.activeKeyId() == null) ? null : properties.activeKeyId().trim();
		this.activeKeyId = (active != null && this.keys.containsKey(active)) ? active : null;
	}

	boolean ready() {
		return this.activeKeyId != null;
	}

	void requireReady() {
		if (!ready()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "tutor.ban_keys_unavailable");
		}
	}

	String activeKeyId() {
		return this.activeKeyId;
	}

	String hash(String keyId, String kind, String value) {
		return HexFormat.of().formatHex(mac(this.keys.get(keyId), "tutor-ban-" + kind + ":" + value));
	}

	/** The hash of the value under every configured key, by key id. */
	Map<String, String> candidates(String kind, String value) {
		Map<String, String> hashes = new LinkedHashMap<>();
		this.keys.forEach((id, key) -> hashes.put(id, HexFormat.of().formatHex(mac(key, "tutor-ban-" + kind + ":" + value))));
		return hashes;
	}

	private static byte[] mac(SecretKeySpec key, String message) {
		try {
			Mac mac = Mac.getInstance(HMAC);
			mac.init(key);
			return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
