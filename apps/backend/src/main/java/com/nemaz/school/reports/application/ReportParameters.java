package com.nemaz.school.reports.application;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.ReportSource.Param;

/**
 * The parameters of a job as the facility accepts them: only the names the report declared, and only ids, ISO dates, years and short
 * codes, so that a name, a note or any free text can never be stored in {@code report_jobs.parameters} (they are copied into audit
 * rows and shown to the person). The report's own {@code normalize} checks what they mean afterwards.
 */
final class ReportParameters {

	private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9_-]{1,40}$");

	private static final Pattern YEAR = Pattern.compile("^[0-9]{4}$");

	private ReportParameters() {
	}

	/** 400 {@code report.parameters_invalid} unless every given parameter is declared and well formed and every required one given. */
	static Map<String, String> check(ReportSource source, Map<String, String> given) {
		Map<String, String> clean = new LinkedHashMap<>();
		Map<String, String> input = (given != null) ? given : Map.of();
		for (Map.Entry<String, String> entry : input.entrySet()) {
			Param declared = source.parameters().stream().filter((p) -> p.name().equals(entry.getKey())).findFirst().orElse(null);
			String value = entry.getValue();
			if (declared == null || value == null || value.isBlank()) {
				if (declared != null && (value == null || value.isBlank())) {
					continue;
				}
				throw ApiException.badRequest("report.parameters_invalid");
			}
			if (!valid(declared.kind(), value.strip())) {
				throw ApiException.badRequest("report.parameters_invalid");
			}
			clean.put(declared.name(), value.strip());
		}
		return clean;
	}

	/** After the report completed them: every required parameter must be there. */
	static void requireComplete(ReportSource source, Map<String, String> normalized) {
		for (Param p : source.parameters()) {
			if (p.required() && !normalized.containsKey(p.name())) {
				throw ApiException.badRequest("report.parameters_invalid");
			}
		}
		for (Map.Entry<String, String> entry : normalized.entrySet()) {
			Param declared = source.parameters().stream().filter((p) -> p.name().equals(entry.getKey())).findFirst().orElse(null);
			if (declared == null || entry.getValue() == null || !valid(declared.kind(), entry.getValue())) {
				throw ApiException.badRequest("report.parameters_invalid");
			}
		}
	}

	private static boolean valid(Param.Kind kind, String value) {
		try {
			return switch (kind) {
				case DATE -> LocalDate.parse(value).toString().equals(value);
				case YEAR -> YEAR.matcher(value).matches();
				case ID -> UUID.fromString(value).toString().equals(value.toLowerCase(java.util.Locale.ROOT));
				case CODE -> CODE.matcher(value).matches();
			};
		}
		catch (DateTimeParseException | IllegalArgumentException ex) {
			return false;
		}
	}

}
