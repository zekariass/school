package com.nemaz.school.payments.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Small helpers shared by the provider adapters (M22b): a JSON reader that keeps decimals exact and never lets a parser's
 * message (which can quote the body) escape, field readers that treat anything but a plain value as missing, and HMAC.
 */
final class ProviderJson {

	/** References the adapters accept from a provider or put in a URL path: no separators, no escapes, bounded. */
	static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_.:-]{1,200}$");

	private static final JsonMapper MAPPER = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private ProviderJson() {
	}

	/** The parsed body, or {@code null} when it is not JSON (the parser's exception is dropped: it can quote the body). */
	static JsonNode parse(byte[] body) {
		if (body == null || body.length == 0) {
			return null;
		}
		try {
			return MAPPER.readTree(body);
		}
		catch (RuntimeException ex) {
			return null;
		}
	}

	/** Serializes a request body the adapter built itself. */
	static byte[] write(Object value) {
		return MAPPER.writeValueAsBytes(value);
	}

	/** A field that is a JSON string, else {@code null}. */
	static String text(JsonNode node, String field) {
		if (node == null || !node.isObject()) {
			return null;
		}
		JsonNode value = node.get(field);
		return (value != null && value.isString()) ? value.asString() : null;
	}

	/** A field that is a string matching {@link #TOKEN}, else {@code null}. */
	static String token(JsonNode node, String field) {
		String value = text(node, field);
		return (value != null && TOKEN.matcher(value).matches()) ? value : null;
	}

	/** A field that is an object, else {@code null}. */
	static JsonNode object(JsonNode node, String field) {
		if (node == null || !node.isObject()) {
			return null;
		}
		JsonNode value = node.get(field);
		return (value != null && value.isObject()) ? value : null;
	}

	static byte[] hmacSha256(byte[] key, byte[] data) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			return mac.doFinal((data != null) ? data : new byte[0]);
		}
		catch (NoSuchAlgorithmException | InvalidKeyException ex) {
			throw new IllegalStateException("HMAC-SHA256 is not available");
		}
	}

	static String sha256Hex(byte[] data) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((data != null) ? data : new byte[0]));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available");
		}
	}

	static byte[] utf8(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

}
