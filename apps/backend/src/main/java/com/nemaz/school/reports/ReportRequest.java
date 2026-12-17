package com.nemaz.school.reports;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongConsumer;

import com.nemaz.school.common.security.CurrentUser;

/**
 * What a worker hands a {@link ReportSource}: the person who asked, <b>with their current grants</b> (read when the job runs, so a
 * permission lost in the meantime is lost for the job too), the school (null for a platform report), the normalized parameters
 * and a way to say how many rows to expect. The language is already set for the thread ({@code LocaleContextHolder}).
 */
public record ReportRequest(UUID jobId, UUID schoolId, CurrentUser requester, Locale locale, Map<String, String> parameters,
		LongConsumer expectRows) {

	/** A request for a synchronous call (no job: the progress hint is ignored). */
	public static ReportRequest direct(UUID schoolId, CurrentUser requester, Locale locale, Map<String, String> parameters) {
		return new ReportRequest(null, schoolId, requester, locale, parameters, (rows) -> {
		});
	}

	/** Tells the progress display how many rows the report will have, when the source knows (an upper bound is fine). */
	public void expect(long rows) {
		this.expectRows.accept(rows);
	}

	@Override
	public String toString() {
		return "ReportRequest[job=" + this.jobId + "]";
	}

}
