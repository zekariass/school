package com.nemaz.school.classroom.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON helpers of the RealtimeKit adapter and webhook: a reader whose exceptions never escape (a parser's message can quote the
 * body), field readers that treat anything but a plain value of the expected shape as missing, and RFC 3339 instants.
 */
final class RtkJson {

	/** Provider ids as they may appear in a URL path or be stored: no separators, no escapes, bounded. */
	static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,100}$");

	/** Our seat reference. */
	static final Pattern SEAT_REF = Pattern.compile("^[A-Za-z0-9_-]{16,64}$");

	/** A participant token: a JWT (three base64url parts), bounded. */
	static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+$");

	static final int MAX_TOKEN_LENGTH = 8192;

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private RtkJson() {
	}

	/** The parsed body, or {@code null} when it is not JSON. */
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

	static byte[] write(Object value) {
		return MAPPER.writeValueAsBytes(value);
	}

	static String text(JsonNode node, String field) {
		if (node == null || !node.isObject()) {
			return null;
		}
		JsonNode value = node.get(field);
		return (value != null && value.isString()) ? value.asString() : null;
	}

	static String matching(JsonNode node, String field, Pattern pattern) {
		String value = text(node, field);
		return (value != null && pattern.matcher(value).matches()) ? value : null;
	}

	static JsonNode object(JsonNode node, String field) {
		if (node == null || !node.isObject()) {
			return null;
		}
		JsonNode value = node.get(field);
		return (value != null && value.isObject()) ? value : null;
	}

	static Double number(JsonNode node, String field) {
		if (node == null || !node.isObject()) {
			return null;
		}
		JsonNode value = node.get(field);
		return (value != null && value.isNumber()) ? value.asDouble() : null;
	}

	/** An RFC 3339 instant (with an offset or {@code Z}), else {@code null}. */
	static Instant instant(JsonNode node, String field) {
		String value = text(node, field);
		if (value == null || value.length() > 40) {
			return null;
		}
		try {
			return OffsetDateTime.parse(value).toInstant();
		}
		catch (DateTimeParseException ex) {
			try {
				return Instant.parse(value);
			}
			catch (DateTimeParseException again) {
				return null;
			}
		}
	}

}
