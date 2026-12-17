package com.nemaz.school.reports;

import com.nemaz.school.reports.application.ReportProperties;

import org.springframework.stereotype.Component;

/**
 * The most rows a synchronous report download holds ({@code school.reports.sync-row-cap}, default 50,000). Above it the endpoint
 * answers 413 with the code of the report that makes the same file in the background ({@link ReportSource#TOO_LARGE_MEMBER}). Every
 * synchronous CSV that has a background twin asks here, so the limit is one number. A test lowers it with {@link #syncRows(int)} and
 * restores it.
 */
@Component
public class ReportCaps {

	private volatile int syncRows;

	ReportCaps(ReportProperties properties) {
		this.syncRows = properties.syncRowCap();
	}

	public int syncRows() {
		return this.syncRows;
	}

	/** Changes the cap while the application runs: for the tests of the 413 answer only. */
	public void syncRows(int rows) {
		if (rows < 1) {
			throw new IllegalArgumentException("The cap is at least one row");
		}
		this.syncRows = rows;
	}

}
