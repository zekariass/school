package com.nemaz.school.governance;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;

/**
 * Reads rows of a module's own tables into the plain JSON values of an {@link ExportSection} (M21b). The column names of the query
 * become the keys, snake_case turned into camelCase ({@code left_reason} becomes {@code leftReason}); instants and dates become ISO
 * strings, ids become strings, null columns are left out. The query decides what is exported: select only the person's own
 * columns and filter by the person; this class adds no data of its own.
 */
public final class ExportRows {

	private ExportRows() {
	}

	/** Runs {@code sql} with named parameters given as name, value, name, value... and returns one map per row. */
	public static List<Map<String, Object>> list(JdbcClient jdbc, String sql, Object... params) {
		StatementSpec spec = jdbc.sql(sql);
		for (int i = 0; i + 1 < params.length; i += 2) {
			spec = spec.param((String) params[i], params[i + 1]);
		}
		List<Map<String, Object>> rows = spec.query().listOfRows();
		List<Map<String, Object>> result = new ArrayList<>(rows.size());
		for (Map<String, Object> row : rows) {
			Map<String, Object> out = new LinkedHashMap<>();
			row.forEach((column, value) -> {
				Object converted = convert(value);
				if (converted != null) {
					out.put(camel(column), converted);
				}
			});
			result.add(out);
		}
		return result;
	}

	/** Puts {@code key} into {@code data} only when the list is not empty (an empty section is shown as nothing held). */
	public static void putIfAny(Map<String, Object> data, String key, List<?> rows) {
		if (!rows.isEmpty()) {
			data.put(key, rows);
		}
	}

	/** The section for a module: empty when {@code data} holds nothing. */
	public static ExportSection section(String module, Map<String, Object> data) {
		return data.isEmpty() ? ExportSection.empty(module) : new ExportSection(module, data);
	}

	static Object convert(Object value) {
		if (value == null) {
			return null;
		}
		if (value instanceof Timestamp ts) {
			return ts.toInstant().toString();
		}
		if (value instanceof java.sql.Date date) {
			return date.toLocalDate().toString();
		}
		if (value instanceof UUID id) {
			return id.toString();
		}
		if (value instanceof java.time.temporal.TemporalAccessor || value instanceof java.sql.Time) {
			return value.toString();
		}
		if (value instanceof java.math.BigDecimal number) {
			return number.stripTrailingZeros().toPlainString();
		}
		if (value instanceof Boolean || value instanceof Number || value instanceof String) {
			return value;
		}
		return value.toString();
	}

	static String camel(String column) {
		StringBuilder out = new StringBuilder(column.length());
		boolean up = false;
		for (char c : column.toCharArray()) {
			if (c == '_') {
				up = true;
			}
			else {
				out.append(up ? Character.toUpperCase(c) : c);
				up = false;
			}
		}
		return out.toString();
	}

}
