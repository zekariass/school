package com.nemaz.school.reports.application;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.reports.CsvReportWriter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The writer of a job: the CSV rules, the row limit, and the heartbeat that can stop it. */
class JobWriterTest {

	@Test
	void writesTheSharedCsvRulesAndBeatsAtTheFirstRowAndEveryFiveHundred() {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		List<Long> beats = new ArrayList<>();
		try (JobWriter writer = new JobWriter(out, 10_000, beats::add)) {
			writer.header(List.of("a", "b"));
			for (int i = 1; i <= 1_001; i++) {
				writer.row(i, "x,\"y\"");
			}
			assertThat(writer.rows()).isEqualTo(1_001);
		}
		assertThat(beats).containsExactly(1L, 500L, 1_000L);
		String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
		assertThat(text).startsWith("﻿a,b\r\n1,\"x,\"\"y\"\"\"\r\n");
	}

	@Test
	void refusesTheRowAfterTheLimitWithAStableCode() {
		JobWriter writer = new JobWriter(new ByteArrayOutputStream(), 3, (rows) -> {
		});
		writer.header(List.of("a"));
		writer.row(1);
		writer.row(2);
		writer.row(3);
		assertThatThrownBy(() -> writer.row(4)).isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("report.too_large"));
		assertThat(writer.rows()).isEqualTo(3);
	}

	@Test
	void aBeatCanStopTheJob() {
		JobWriter writer = new JobWriter(new ByteArrayOutputStream(), 100, (rows) -> {
			if (rows >= 1) {
				throw new JobWriter.Cancelled();
			}
		});
		assertThatThrownBy(() -> writer.row(1)).isInstanceOf(JobWriter.Cancelled.class);
	}

	@Test
	void theSharedWriterCountsDataRowsOnly() {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (CsvReportWriter writer = new CsvReportWriter(out)) {
			writer.header(List.of("h"));
			assertThat(writer.rows()).isZero();
			writer.row("v");
			assertThat(writer.rows()).isEqualTo(1);
		}
	}

}
