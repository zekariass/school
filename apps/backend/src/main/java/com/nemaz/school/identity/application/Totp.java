package com.nemaz.school.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Time-based one-time passwords (RFC 6238 over RFC 4226): HMAC-SHA1, 30-second steps, 6 digits, the secret 160 random bits
 * shown to the person as base32 (RFC 4648, no padding) inside an {@code otpauth://} URI. A code is accepted for the current step
 * and one step either side (clock drift), and only for a step newer than the last one accepted ({@link #match}), so a code is
 * used at most once. Pure and stateless: the caller keeps the secret sealed and stores the accepted step.
 */
public final class Totp {

	/** Seconds per step. */
	public static final int PERIOD = 30;

	/** Digits per code. */
	public static final int DIGITS = 6;

	/** Steps accepted either side of the current one. */
	public static final int WINDOW = 1;

	static final int SECRET_BYTES = 20;

	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

	private static final Pattern CODE = Pattern.compile("^\\d{6}$");

	private static final SecureRandom RANDOM = new SecureRandom();

	private Totp() {
	}

	/** A new random secret. */
	public static byte[] newSecret() {
		byte[] secret = new byte[SECRET_BYTES];
		RANDOM.nextBytes(secret);
		return secret;
	}

	/** The time step of an instant. */
	public static long stepAt(Instant instant) {
		return Math.floorDiv(instant.getEpochSecond(), PERIOD);
	}

	/** The code of {@code step} (leading zeros kept). */
	public static String codeAt(byte[] secret, long step) {
		byte[] counter = new byte[8];
		long value = step;
		for (int i = 7; i >= 0; i--) {
			counter[i] = (byte) (value & 0xff);
			value >>>= 8;
		}
		byte[] hash;
		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(secret, "HmacSHA1"));
			hash = mac.doFinal(counter);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA1 is not available", ex);
		}
		int offset = hash[hash.length - 1] & 0x0f;
		int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16) | ((hash[offset + 2] & 0xff) << 8)
				| (hash[offset + 3] & 0xff);
		return String.format(Locale.ROOT, "%06d", binary % 1_000_000);
	}

	/**
	 * The step {@code code} belongs to within the window around {@code now}, newer than {@code lastUsedStep} (null: none yet), or
	 * -1. Every candidate step is computed and compared in constant time, so the answer time does not depend on which one matched.
	 */
	public static long match(byte[] secret, String code, Instant now, Long lastUsedStep) {
		if (code == null || !CODE.matcher(code).matches()) {
			return -1;
		}
		byte[] given = code.getBytes(StandardCharsets.US_ASCII);
		long current = stepAt(now);
		long found = -1;
		for (long step = current - WINDOW; step <= current + WINDOW; step++) {
			boolean equal = MessageDigest.isEqual(given, codeAt(secret, step).getBytes(StandardCharsets.US_ASCII));
			if (equal && (lastUsedStep == null || step > lastUsedStep) && found < 0) {
				found = step;
			}
		}
		return found;
	}

	/** True when {@code code} looks like a TOTP code (six digits). */
	public static boolean looksLikeCode(String code) {
		return code != null && CODE.matcher(code).matches();
	}

	/** Base32 without padding (RFC 4648), as authenticator apps expect it. */
	public static String base32(byte[] bytes) {
		StringBuilder out = new StringBuilder((bytes.length * 8 + 4) / 5);
		int buffer = 0;
		int bits = 0;
		for (byte b : bytes) {
			buffer = (buffer << 8) | (b & 0xff);
			bits += 8;
			while (bits >= 5) {
				out.append(ALPHABET.charAt((buffer >> (bits - 5)) & 0x1f));
				bits -= 5;
			}
		}
		if (bits > 0) {
			out.append(ALPHABET.charAt((buffer << (5 - bits)) & 0x1f));
		}
		return out.toString();
	}

	/** Decodes base32 (case and spaces ignored); throws for anything else. */
	public static byte[] fromBase32(String text) {
		String clean = text.replace(" ", "").replace("=", "").toUpperCase(Locale.ROOT);
		byte[] out = new byte[clean.length() * 5 / 8];
		int buffer = 0;
		int bits = 0;
		int index = 0;
		for (char c : clean.toCharArray()) {
			int value = ALPHABET.indexOf(c);
			if (value < 0) {
				throw new IllegalArgumentException("Not base32");
			}
			buffer = (buffer << 5) | value;
			bits += 5;
			if (bits >= 8) {
				out[index++] = (byte) ((buffer >> (bits - 8)) & 0xff);
				bits -= 8;
			}
		}
		return Arrays.copyOf(out, index);
	}

	/**
	 * The {@code otpauth://totp/...} URI an authenticator app reads (from a QR code drawn by the client, or typed). {@code issuer} and
	 * {@code account} are percent-encoded; the label is {@code issuer:account}.
	 */
	public static String uri(String issuer, String account, String base32Secret) {
		String i = encode(issuer);
		return "otpauth://totp/" + i + ":" + encode(account) + "?secret=" + base32Secret + "&issuer=" + i
				+ "&algorithm=SHA1&digits=" + DIGITS + "&period=" + PERIOD;
	}

	private static String encode(String value) {
		return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}

}
