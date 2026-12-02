package com.nemaz.school.curriculum.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Builds an {@code update <table> set ... where id = :id} that touches only the columns that were given (an update request leaves
 * a field out to keep it). The table and column names are fixed in code, never taken from a request.
 */
final class UpdateSet {

	private final String table;

	private final List<String> assignments = new ArrayList<>();

	private final Map<String, Object> params = new LinkedHashMap<>();

	private String extraWhere = "";

	UpdateSet(String table) {
		this.table = table;
	}

	UpdateSet set(String column, Object value) {
		this.assignments.add(column + " = :" + column);
		this.params.put(column, value);
		return this;
	}

	/** A jsonb column set from JSON text. */
	UpdateSet setJson(String column, String json) {
		this.assignments.add(column + " = cast(:" + column + " as jsonb)");
		this.params.put(column, json);
		return this;
	}

	UpdateSet setNull(String column) {
		this.assignments.add(column + " = null");
		return this;
	}

	UpdateSet where(String condition, String name, Object value) {
		this.extraWhere += " and " + condition;
		this.params.put(name, value);
		return this;
	}

	boolean isEmpty() {
		return this.assignments.isEmpty();
	}

	/** Runs the update (raising {@code updated_at} and {@code version} when asked); returns the rows changed. */
	int run(JdbcClient jdbc, UUID id, boolean standardColumns) {
		String sql = "update " + this.table + " set " + String.join(", ", this.assignments)
				+ (standardColumns ? ", updated_at = now(), version = version + 1" : "") + " where id = :id" + this.extraWhere;
		JdbcClient.StatementSpec spec = jdbc.sql(sql).param("id", id);
		for (Map.Entry<String, Object> e : this.params.entrySet()) {
			spec = spec.param(e.getKey(), e.getValue());
		}
		return spec.update();
	}

}
