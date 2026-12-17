package com.nemaz.school.reports;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;

import org.springframework.security.access.AccessDeniedException;

/**
 * One report that can run in the background (U-34). <b>The module that owns the report registers one bean of this type</b>; the
 * {@code reports} module finds it by {@link #type()} and knows nothing else about it. To plug a report in:
 * <ol>
 * <li>Give it a code ({@code FEE_ARREARS}, {@code ATTENDANCE_SUMMARY}: upper case, digits and underscores) and its
 * {@link ReportScope}.</li>
 * <li>Declare its {@link #parameters()}: ids, dates, years and codes only (the facility refuses anything else, so a name or a free
 * text can never be stored in the job).</li>
 * <li>{@link #requireAccess} must make <b>the same checks as the synchronous endpoint</b>, in the same order, with the same answers
 * (404 for somebody who cannot see the school, 403 for a member without the permission, 403 when the feature is off). Call the
 * module's own access class; never write a second rule. It runs when the job is asked for, when the worker starts it (with the
 * requester's grants read at that moment) and at every download: losing the permission loses the file.</li>
 * <li>{@link #generate} writes the header and the rows to the {@link ReportWriter}. Take the rows in keyset pages (a few thousand at
 * a time), never the whole result at once; a synchronous endpoint can call the same code with an in-memory writer so the two
 * produce the same file. Build the cells exactly as the synchronous export does and neutralize text cells
 * ({@code CsvCells.safe}). Record the audit row of the export (ids, codes and counts only) as the synchronous path does.</li>
 * <li>Keep the synchronous endpoint working below its cap and make it answer 413 with the report's {@code type} as the extension
 * member {@code backgroundReport} above it (see {@link #TOO_LARGE_MEMBER}).</li>
 * </ol>
 * A report's rows and the parameters' values never go into logs, events, notifications or audit metadata other than the report's own
 * export row (ids, dates, codes, counts).
 */
public interface ReportSource {

	/** The extension member of the 413 problem that points to the background report ({@code ApiException.with}). */
	String TOO_LARGE_MEMBER = "backgroundReport";

	/** The report's code: {@code ^[A-Z][A-Z0-9_]{1,63}$}. */
	String type();

	ReportScope scope();

	/** The parameters the report takes (the facility checks names, kinds and lengths before {@link #normalize}). */
	default List<Param> parameters() {
		return List.of();
	}

	/**
	 * Throws the {@link ApiException} the synchronous endpoint throws when {@code user} may not run this report for {@code schoolId}
	 * (null for a platform report). Must not read anything but the caller's rights and the school's feature flags.
	 */
	void requireAccess(CurrentUser user, UUID schoolId, Map<String, String> parameters);

	/**
	 * Checks the parameters' meaning (a range that is too long, an id of another school: 400 or 404 codes of the report) and returns
	 * them complete: defaults filled in with explicit values (a missing {@code from} becomes the date), so that the stored job says
	 * exactly what was asked and a later run cannot differ.
	 */
	default Map<String, String> normalize(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
		return parameters;
	}

	/** Writes the report. Runs in the worker, in a read-only transaction, as {@code request.requester()}. */
	void generate(ReportRequest request, ReportWriter writer);

	/** The download name (never a name of a person or a school); the default is the code. */
	default String fileName(Map<String, String> parameters) {
		return type().toLowerCase(java.util.Locale.ROOT).replace('_', '-') + ".csv";
	}

	/** Whether {@code user} may still run (and so download) this report: {@link #requireAccess} without the exception. */
	default boolean mayAccess(CurrentUser user, UUID schoolId, Map<String, String> parameters) {
		try {
			requireAccess(user, schoolId, parameters);
			return true;
		}
		catch (ApiException | AccessDeniedException ex) {
			return false;
		}
	}

	/** A parameter of a report. {@code name} is a camel-case word; {@code required} ones must be given (after the defaults of {@link #normalize}). */
	record Param(String name, Kind kind, boolean required) {

		public static Param optional(String name, Kind kind) {
			return new Param(name, kind, false);
		}

		public static Param required(String name, Kind kind) {
			return new Param(name, kind, true);
		}

		public enum Kind {

			/** An ISO date, {@code 2026-12-16}. */
			DATE,
			/** A four-digit year. */
			YEAR,
			/** A UUID. */
			ID,
			/** A short code of letters, digits, underscore and hyphen (a slot, a provider). */
			CODE

		}

	}

}
