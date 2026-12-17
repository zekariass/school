package com.nemaz.school.reports;

import java.util.List;

/**
 * Where a {@link ReportSource} writes its rows: the same calls fill the file of a background job and the in-memory answer of a
 * synchronous CSV endpoint, so the two cannot disagree. Cells are written as given (the source neutralizes text that a spreadsheet
 * could read as a formula, {@code CsvCells.safe}).
 */
public interface ReportWriter {

	/** The header row (once, first). Not counted as a data row. */
	void header(List<String> columns);

	/** One data row. In a background job this also checks for a cancellation and for the row limit. */
	void row(Object... cells);

	/** The data rows written so far. */
	long rows();

}
