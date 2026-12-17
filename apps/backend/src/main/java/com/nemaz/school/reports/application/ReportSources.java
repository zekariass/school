package com.nemaz.school.reports.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.nemaz.school.reports.ReportSource;

import org.springframework.stereotype.Component;

/** The reports the owning modules registered, by code. Two beans with one code stop the application at startup. */
@Component
public class ReportSources {

	private final Map<String, ReportSource> sources = new LinkedHashMap<>();

	ReportSources(List<ReportSource> registered) {
		for (ReportSource source : registered) {
			if (!source.type().matches("^[A-Z][A-Z0-9_]{1,63}$")) {
				throw new IllegalStateException("A report code is upper case letters, digits and underscores: " + source.type());
			}
			if (this.sources.put(source.type(), source) != null) {
				throw new IllegalStateException("Two reports with the code " + source.type());
			}
		}
	}

	public Optional<ReportSource> find(String type) {
		return Optional.ofNullable(this.sources.get(type));
	}

	public List<ReportSource> all() {
		return List.copyOf(this.sources.values());
	}

}
