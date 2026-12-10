package com.nemaz.school.sms.infrastructure;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * The small JSON path of the gateway configuration: {@code $.a.b[0].c} (dot names and array indexes; nothing else). A path
 * that does not exist, or ends on an object or an array, has no value.
 */
final class JsonPaths {

	/** The accepted shape of a path (checked when a provider is saved). */
	static final Pattern VALID = Pattern.compile("^\\$(\\.[A-Za-z_][A-Za-z0-9_-]{0,39}|\\[\\d{1,3}\\]){1,8}$");

	private static final Pattern STEP = Pattern.compile("\\.([A-Za-z_][A-Za-z0-9_-]*)|\\[(\\d+)\\]");

	private JsonPaths() {
	}

	static boolean valid(String path) {
		return path != null && VALID.matcher(path).matches();
	}

	/** The scalar at {@code path} as text. */
	static Optional<String> text(JsonNode root, String path) {
		if (root == null || !valid(path)) {
			return Optional.empty();
		}
		JsonNode node = root;
		Matcher m = STEP.matcher(path.substring(1));
		while (m.find()) {
			node = (m.group(1) != null) ? node.path(m.group(1)) : node.path(Integer.parseInt(m.group(2)));
			if (node.isMissingNode() || node.isNull()) {
				return Optional.empty();
			}
		}
		if ((node.isArray() || node.isObject())) {
			return Optional.empty();
		}
		return Optional.of(node.asString());
	}

}
