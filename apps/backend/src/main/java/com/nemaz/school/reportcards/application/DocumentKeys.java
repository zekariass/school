package com.nemaz.school.reportcards.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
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
 * The verification token of a document: 128 random bits as 22 base64url characters, printed once in the document's QR code and
 * stored only as {@code HMAC-SHA256(key, "school-document:" + token)}. A copy of the database alone reveals no usable token.
 * The keys never leave this class; nothing here logs a token or a hash.
 */
@Component
public class DocumentKeys {

	private static final String PURPOSE = "school-document:";

	private static final String HMAC = "HmacSHA256";

	private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_-]{22}$");

	private static final Pattern KEY_ID = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");

	private final Map<String, SecretKeySpec> keys = new LinkedHashMap<>();

	private final String activeKeyId;

	private final String baseUrl;

	private final SecureRandom random = new SecureRandom();

	DocumentKeys(DocumentsProperties properties) {
		properties.secrets().keys().forEach((id, value) -> {
			if (value != null && !value.isBlank() && !value.contains("${")) {
				this.keys.put(id, parse(id, value));
			}
		});
		String active = (properties.secrets().activeKeyId() == null) ? null : properties.secrets().activeKeyId().trim();
		this.activeKeyId = (active != null && this.keys.containsKey(active)) ? active : null;
		String base = (properties.verifyBaseUrl() == null) ? "" : properties.verifyBaseUrl().trim();
		if (base.contains("${") || !(base.startsWith("https://") || base.startsWith("http://"))) {
			this.baseUrl = null;
		}
		else {
			this.baseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
		}
	}

	private static SecretKeySpec parse(String id, String value) {
		if (!KEY_ID.matcher(id).matches()) {
			throw new IllegalStateException("A document key id is not valid (letters, digits, _ and -, 1-32)");
		}
		byte[] raw;
		try {
			raw = Base64.getDecoder().decode(value.trim());
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalStateException("The document key '" + id + "' is not valid base64");
		}
		if (raw.length != 32) {
			throw new IllegalStateException("The document key '" + id + "' must be 32 bytes");
		}
		return new SecretKeySpec(raw, HMAC);
	}

	/** True when documents can be issued: a key to hash with and an address to print. */
	public boolean ready() {
		return this.activeKeyId != null && this.baseUrl != null;
	}

	void requireReady() {
		if (!ready()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "reportcards.secrets_unavailable");
		}
	}

	/** A token, its stored form and the link printed in the QR code. */
	record Issued(String url, String hash, String keyId) {

		@Override
		public String toString() {
			return "Issued[redacted]";
		}

	}

	Issued issue(String language) {
		requireReady();
		byte[] bytes = new byte[16];
		this.random.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		return new Issued(this.baseUrl + "/" + language + "/verify/" + token, hash(this.keys.get(this.activeKeyId), token), this.activeKeyId);
	}

	static boolean wellFormed(String token) {
		return token != null && TOKEN.matcher(token).matches();
	}

	/** The hashes a stored value of this token may equal, one per configured key. */
	Map<String, String> candidates(String token) {
		Map<String, String> hashes = new LinkedHashMap<>();
		this.keys.forEach((id, key) -> hashes.put(hash(key, token), id));
		return hashes;
	}

	/** Constant-time comparison of two hashes. */
	static boolean same(String a, String b) {
		return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII), b.getBytes(StandardCharsets.US_ASCII));
	}

	private static String hash(SecretKeySpec key, String token) {
		try {
			Mac mac = Mac.getInstance(HMAC);
			mac.init(key);
			return HexFormat.of().formatHex(mac.doFinal((PURPOSE + token).getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
