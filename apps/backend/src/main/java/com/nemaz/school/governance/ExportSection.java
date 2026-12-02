package com.nemaz.school.governance;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One module's part of an export: plain JSON values (strings, numbers, booleans, ISO dates and instants as strings, lists and
 * maps of them, records of them). Built from the person's own data only (see {@link PersonalDataHook}).
 */
public record ExportSection(String module, Map<String, Object> data) {

	public ExportSection {
		data = (data == null) ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(data));
	}

	public static ExportSection empty(String module) {
		return new ExportSection(module, Map.of());
	}

	public boolean isEmpty() {
		return this.data.isEmpty();
	}

}
