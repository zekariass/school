package com.nemaz.school.reports.application;

import java.io.OutputStream;
import java.time.Duration;
import java.util.List;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.reports.CsvReportWriter;
import com.nemaz.school.reports.ReportWriter;

/**
 * The writer of a background job: the shared CSV rules plus the three things a long job needs. At the first row, every few hundred
 * rows and every few seconds it calls {@code beat}, which renews the lease, publishes the progress and says whether to go on;
 * it refuses rows beyond the limit ({@code report.too_large}).
 */
final class JobWriter implements ReportWriter, AutoCloseable {

	/** The job must stop writing: the person cancelled it. */
	static final class Cancelled extends RuntimeException {

		Cancelled() {
			super("cancelled", null, false, false);
		}

	}

	/** Another worker owns the job now, or it was ended elsewhere: stop and write nothing. */
	static final class LeaseLost extends RuntimeException {

		LeaseLost() {
			super("lease lost", null, false, false);
		}

	}

	/** The heartbeat: throws {@link Cancelled} or {@link LeaseLost} to stop the job. */
	interface Beat {

		void beat(long rowsWritten);

	}

	private static final int EVERY_ROWS = 500;

	private static final long EVERY_NANOS = Duration.ofSeconds(5).toNanos();

	private final CsvReportWriter csv;

	private final long maxRows;

	private final Beat beat;

	private long lastBeat = System.nanoTime();

	JobWriter(OutputStream out, long maxRows, Beat beat) {
		this.csv = new CsvReportWriter(out);
		this.maxRows = maxRows;
		this.beat = beat;
	}

	@Override
	public void header(List<String> columns) {
		this.csv.header(columns);
	}

	@Override
	public void row(Object... cells) {
		if (this.csv.rows() >= this.maxRows) {
			throw ApiException.unprocessable("report.too_large");
		}
		this.csv.row(cells);
		long rows = this.csv.rows();
		long now = System.nanoTime();
		if (rows == 1 || rows % EVERY_ROWS == 0 || now - this.lastBeat > EVERY_NANOS) {
			this.lastBeat = now;
			this.beat.beat(rows);
		}
	}

	@Override
	public long rows() {
		return this.csv.rows();
	}

	@Override
	public void close() {
		this.csv.close();
	}

}
