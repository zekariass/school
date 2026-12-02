package com.nemaz.school.curriculum.domain;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import com.nemaz.school.curriculum.domain.ImportRows.CsvRow;
import com.nemaz.school.curriculum.domain.ImportRows.ParsedFile;
import com.nemaz.school.curriculum.domain.ImportRows.RowProblem;
import com.nemaz.school.curriculum.domain.ImportRows.RowType;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Reads the CSV file of a curriculum version (pure: bytes in, rows and problems out; nothing is looked up). The format, one
 * file for the whole version:
 * <pre>
 * type,code,parent_code,subject_code,level_code,sequence,label_en,label_am,objective_type,standard_reference,age_min,age_max
 * </pre>
 * UTF-8 (a byte order mark is removed), delimiter comma, semicolon or tab (detected from the header line), a header line, any
 * column order, names in lower case with underscores. {@code type} is LEVEL, SUBJECT, TOPIC or OBJECTIVE. Every label language
 * is a column {@code label_<code>} (the language must exist in the platform's languages: the list is data, never code here).
 * The label is the name of a level or subject, the title of a topic, the description of an objective. A TOPIC names its
 * {@code subject_code}, {@code level_code} and optionally a {@code parent_code} (a topic); an OBJECTIVE names its topic in
 * {@code parent_code}. {@code sequence} is optional (default: the row's position among its siblings in the file).
 * Row problems are codes, rendered from {@code curriculum.import.row.<code>} when they are read.
 */
public final class CsvReader {

	public static final int MAX_ROWS = 100_000;

	public static final int MAX_PROBLEMS = 200;

	private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9._-]{1,60}$");

	private static final Pattern LABEL_COLUMN = Pattern.compile("^label_([a-z]{2,3})$");

	private static final Set<String> OBJECTIVE_TYPES = Set.of("OBJECTIVE", "COMPETENCY", "STANDARD");

	private static final Set<String> PLAIN_COLUMNS = Set.of("type", "code", "parent_code", "subject_code", "level_code", "sequence",
			"objective_type", "standard_reference", "age_min", "age_max");

	private CsvReader() {
	}

	public static ParsedFile parse(byte[] bytes, Predicate<String> knownLanguage) {
		Problems problems = new Problems();
		String text;
		try {
			text = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(ByteBuffer.wrap(bytes))
				.toString();
		}
		catch (CharacterCodingException ex) {
			problems.add(new RowProblem(0, null, "encoding_unreadable"));
			return new ParsedFile(List.of(), problems.list(), problems.count());
		}
		if (!text.isEmpty() && text.charAt(0) == '﻿') {
			text = text.substring(1);
		}
		if (text.isBlank()) {
			problems.add(new RowProblem(0, null, "file_empty"));
			return new ParsedFile(List.of(), problems.list(), problems.count());
		}
		CSVFormat format = CSVFormat.DEFAULT.builder()
			.setDelimiter(delimiter(text))
			.setQuote('"')
			.setIgnoreEmptyLines(false)
			.setTrim(false)
			.get();
		List<CsvRow> rows = new ArrayList<>();
		try (CSVParser parser = format.parse(new StringReader(text))) {
			Header header = null;
			Map<String, Integer> firstLine = new HashMap<>();
			for (CSVRecord record : parser) {
				if (isBlank(record)) {
					continue;
				}
				int line = (int) record.getRecordNumber();
				if (header == null) {
					header = header(record, knownLanguage, problems);
					if (header == null) {
						break;
					}
					continue;
				}
				if (rows.size() >= MAX_ROWS) {
					problems.add(new RowProblem(line, null, "too_many_rows", List.of(String.valueOf(MAX_ROWS))));
					break;
				}
				CsvRow row = row(record, line, header, knownLanguage, problems);
				if (row != null) {
					String key = row.type() + ":" + row.code();
					Integer earlier = firstLine.putIfAbsent(key, line);
					if (earlier != null) {
						problems.add(new RowProblem(line, "code", "code_duplicate", List.of(String.valueOf(earlier))));
					}
					rows.add(row);
				}
			}
			if (header == null && problems.count() == 0) {
				problems.add(new RowProblem(0, null, "file_empty"));
			}
		}
		catch (IOException | RuntimeException ex) {
			// a quote that never closes, an unreadable record: the file is not a CSV we can read
			problems.add(new RowProblem(0, null, "file_malformed"));
			return new ParsedFile(List.of(), problems.list(), problems.count());
		}
		return new ParsedFile(rows, problems.list(), problems.count());
	}

	/** The column positions of the header and the label languages, or null when the header is not usable. */
	private record Header(Map<String, Integer> plain, Map<String, Integer> labels) {
	}

	private static Header header(CSVRecord record, Predicate<String> knownLanguage, Problems problems) {
		Map<String, Integer> plain = new HashMap<>();
		Map<String, Integer> labels = new LinkedHashMap<>();
		for (int i = 0; i < record.size(); i++) {
			String name = record.get(i).strip().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
			if (name.isEmpty()) {
				continue;
			}
			var label = LABEL_COLUMN.matcher(name);
			if (label.matches()) {
				String language = label.group(1);
				if (!knownLanguage.test(language)) {
					problems.add(new RowProblem(1, name, "language_unknown", List.of(language)));
				}
				else if (labels.putIfAbsent(language, i) != null) {
					problems.add(new RowProblem(1, name, "column_duplicate", List.of(name)));
				}
			}
			else if (PLAIN_COLUMNS.contains(name)) {
				if (plain.putIfAbsent(name, i) != null) {
					problems.add(new RowProblem(1, name, "column_duplicate", List.of(name)));
				}
			}
			else {
				problems.add(new RowProblem(1, name, "column_unknown", List.of(name)));
			}
		}
		boolean usable = true;
		for (String required : List.of("type", "code")) {
			if (!plain.containsKey(required)) {
				problems.add(new RowProblem(1, required, "column_missing", List.of(required)));
				usable = false;
			}
		}
		if (labels.isEmpty()) {
			problems.add(new RowProblem(1, null, "label_column_missing"));
			usable = false;
		}
		return (usable && problems.count() == 0) ? new Header(plain, labels) : null;
	}

	private static CsvRow row(CSVRecord record, int line, Header header, Predicate<String> knownLanguage, Problems problems) {
		int before = problems.count();
		String typeText = cell(record, header.plain().get("type")).toUpperCase(Locale.ROOT);
		RowType type = null;
		for (RowType candidate : RowType.values()) {
			if (candidate.name().equals(typeText)) {
				type = candidate;
			}
		}
		if (type == null) {
			problems.add(new RowProblem(line, "type", "type_invalid", List.of(typeText)));
			return null;
		}
		String code = cell(record, header.plain().get("code"));
		int maxCode = (type == RowType.LEVEL || type == RowType.SUBJECT) ? 40 : 60;
		if (code.isEmpty()) {
			problems.add(new RowProblem(line, "code", "code_required"));
		}
		else if (!CODE.matcher(code).matches() || code.length() > maxCode) {
			problems.add(new RowProblem(line, "code", "code_invalid", List.of(String.valueOf(maxCode))));
		}
		String parent = cell(record, header.plain().get("parent_code"));
		String subject = cell(record, header.plain().get("subject_code"));
		String level = cell(record, header.plain().get("level_code"));
		if (type == RowType.TOPIC) {
			if (subject.isEmpty()) {
				problems.add(new RowProblem(line, "subject_code", "subject_required"));
			}
			if (level.isEmpty()) {
				problems.add(new RowProblem(line, "level_code", "level_required"));
			}
		}
		if (type == RowType.OBJECTIVE && parent.isEmpty()) {
			problems.add(new RowProblem(line, "parent_code", "parent_required"));
		}
		Integer sequence = integer(cell(record, header.plain().get("sequence")), 0, 32767, line, "sequence", "sequence_invalid", problems);
		Map<String, String> labels = new LinkedHashMap<>();
		int maxLabel = (type == RowType.LEVEL || type == RowType.SUBJECT) ? 200 : 2000;
		for (Map.Entry<String, Integer> e : header.labels().entrySet()) {
			String value = Normalizer.normalize(cell(record, e.getValue()), Normalizer.Form.NFC);
			if (value.isEmpty()) {
				continue;
			}
			if (value.codePointCount(0, value.length()) > maxLabel) {
				problems.add(new RowProblem(line, "label_" + e.getKey(), "label_too_long", List.of(String.valueOf(maxLabel))));
			}
			else {
				labels.put(e.getKey(), value);
			}
		}
		if (labels.isEmpty() && problems.count() == before) {
			problems.add(new RowProblem(line, null, "label_required"));
		}
		String objectiveType = cell(record, header.plain().get("objective_type")).toUpperCase(Locale.ROOT);
		if (objectiveType.isEmpty()) {
			objectiveType = "OBJECTIVE";
		}
		else if (!OBJECTIVE_TYPES.contains(objectiveType)) {
			problems.add(new RowProblem(line, "objective_type", "objective_type_invalid", List.of(objectiveType)));
		}
		String reference = Normalizer.normalize(cell(record, header.plain().get("standard_reference")), Normalizer.Form.NFC);
		if (reference.length() > 200) {
			problems.add(new RowProblem(line, "standard_reference", "standard_reference_too_long"));
		}
		Integer ageMin = integer(cell(record, header.plain().get("age_min")), 0, 30, line, "age_min", "age_invalid", problems);
		Integer ageMax = integer(cell(record, header.plain().get("age_max")), 0, 30, line, "age_max", "age_invalid", problems);
		if (ageMin != null && ageMax != null && ageMin > ageMax) {
			problems.add(new RowProblem(line, "age_min", "age_invalid"));
		}
		if (problems.count() != before) {
			return null;
		}
		return new CsvRow(line, type, code, emptyToNull(parent), emptyToNull(subject), emptyToNull(level), sequence, labels, objectiveType,
				emptyToNull(reference), ageMin, ageMax);
	}

	private static Integer integer(String text, int min, int max, int line, String column, String problem, Problems problems) {
		if (text.isEmpty()) {
			return null;
		}
		try {
			int value = Integer.parseInt(text);
			if (value >= min && value <= max) {
				return value;
			}
		}
		catch (NumberFormatException ex) {
			// falls through to the problem
		}
		problems.add(new RowProblem(line, column, problem));
		return null;
	}

	private static String cell(CSVRecord record, Integer index) {
		if (index == null || index >= record.size()) {
			return "";
		}
		return record.get(index).strip();
	}

	private static String emptyToNull(String value) {
		return value.isEmpty() ? null : value;
	}

	private static boolean isBlank(CSVRecord record) {
		for (String value : record) {
			if (!value.isBlank()) {
				return false;
			}
		}
		return true;
	}

	private static char delimiter(String text) {
		int end = text.indexOf('\n');
		String first = (end < 0) ? text : text.substring(0, end);
		int commas = 0;
		int semicolons = 0;
		int tabs = 0;
		boolean quoted = false;
		for (int i = 0; i < first.length(); i++) {
			char c = first.charAt(i);
			if (c == '"') {
				quoted = !quoted;
			}
			else if (!quoted) {
				if (c == ',') {
					commas++;
				}
				else if (c == ';') {
					semicolons++;
				}
				else if (c == '\t') {
					tabs++;
				}
			}
		}
		if (tabs > commas && tabs >= semicolons) {
			return '\t';
		}
		return (semicolons > commas) ? ';' : ',';
	}

	/** Collects problems, keeping the first {@link #MAX_PROBLEMS} and counting all of them. */
	private static final class Problems {

		private final List<RowProblem> kept = new ArrayList<>();

		private int count;

		void add(RowProblem problem) {
			this.count++;
			if (this.kept.size() < MAX_PROBLEMS) {
				this.kept.add(problem);
			}
		}

		int count() {
			return this.count;
		}

		List<RowProblem> list() {
			return List.copyOf(this.kept);
		}

	}

}
