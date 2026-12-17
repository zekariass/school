package com.nemaz.school.reports;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

/**
 * The CSV rules of every report (M7a): UTF-8 with a byte order mark, CRLF line ends, RFC 4180 quoting. The caller owns the stream;
 * {@link #close()} flushes and closes it.
 */
public class CsvReportWriter implements ReportWriter, AutoCloseable {

	private final CSVPrinter printer;

	private long rows;

	public CsvReportWriter(OutputStream out) {
		try {
			OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
			writer.write('﻿');
			this.printer = new CSVPrinter(writer, CSVFormat.DEFAULT);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	@Override
	public void header(List<String> columns) {
		try {
			this.printer.printRecord(columns);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	@Override
	public void row(Object... cells) {
		try {
			this.printer.printRecord(cells);
			this.rows++;
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	@Override
	public long rows() {
		return this.rows;
	}

	@Override
	public void close() {
		try {
			this.printer.close(true);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
