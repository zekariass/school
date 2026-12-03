package com.nemaz.school.grading.application;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.grading.application.BankModels.ImportProblem;
import com.nemaz.school.grading.application.BankModels.QuestionRequest;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizPaperModels.PaperOption;
import com.nemaz.school.grading.application.QuizPaperModels.PaperPair;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Reads the CSV of bank questions (pure: text in, questions and row problems out; the format is described on
 * {@link BankModels.ImportRequest}). A problem is a line number and a code, never the content of a cell. Whether a question is
 * complete for its type is decided by the quiz engine's own rules afterwards.
 */
final class BankImport {

	static final int MAX_QUESTIONS = 500;

	private static final int MAX_PROBLEMS = 100;

	private static final Set<String> COLUMNS = Set.of("type", "prompt", "options", "targets", "answer", "points", "difficulty", "language", "explanation");

	/** A question with the line it came from. */
	record Line(int number, QuestionRequest question) {
	}

	record Parsed(List<Line> questions, List<ImportProblem> problems) {
	}

	private BankImport() {
	}

	static Parsed parse(String csv) {
		List<Line> questions = new ArrayList<>();
		List<ImportProblem> problems = new ArrayList<>();
		String text = csv.startsWith("﻿") ? csv.substring(1) : csv;
		CSVFormat format = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(true).setTrim(false).get();
		try (CSVParser parser = format.parse(new StringReader(text))) {
			Map<String, Integer> header = null;
			for (CSVRecord record : parser) {
				if (record.stream().allMatch(String::isBlank)) {
					continue;
				}
				int line = (int) record.getRecordNumber();
				if (header == null) {
					header = header(record);
					if (header == null) {
						return new Parsed(List.of(), List.of(new ImportProblem(line, "header_invalid")));
					}
					continue;
				}
				if (questions.size() + problems.size() >= MAX_QUESTIONS) {
					problems.add(new ImportProblem(line, "too_many_rows"));
					break;
				}
				try {
					questions.add(new Line(line, question(record, header)));
				}
				catch (RowProblem problem) {
					if (problems.size() < MAX_PROBLEMS) {
						problems.add(new ImportProblem(line, problem.getMessage()));
					}
				}
			}
		}
		catch (IOException | RuntimeException ex) {
			return new Parsed(List.of(), List.of(new ImportProblem(0, "file_malformed")));
		}
		if (questions.isEmpty() && problems.isEmpty()) {
			problems.add(new ImportProblem(0, "file_empty"));
		}
		return new Parsed(questions, problems);
	}

	private static Map<String, Integer> header(CSVRecord record) {
		Map<String, Integer> out = new HashMap<>();
		for (int i = 0; i < record.size(); i++) {
			String name = record.get(i).strip().toLowerCase(Locale.ROOT);
			if (!name.isEmpty() && (!COLUMNS.contains(name) || out.put(name, i) != null)) {
				return null;
			}
		}
		return (out.containsKey("type") && out.containsKey("prompt")) ? out : null;
	}

	/** A row's problem; the message is the code. */
	private static final class RowProblem extends RuntimeException {

		RowProblem(String code) {
			super(code, null, false, false);
		}

	}

	private static String cell(CSVRecord record, Map<String, Integer> header, String column) {
		Integer index = header.get(column);
		return (index == null || index >= record.size()) ? "" : record.get(index).strip();
	}

	private static List<String> list(String cell) {
		if (cell.isEmpty()) {
			return List.of();
		}
		List<String> out = new ArrayList<>();
		for (String part : cell.split("\\|", -1)) {
			out.add(part.strip());
		}
		return out;
	}

	private static List<PaperOption> options(List<String> texts, String prefix, String code) {
		if (texts.size() > QuizGrader.MAX_OPTIONS || texts.stream().anyMatch((t) -> t.isEmpty() || t.length() > 500)) {
			throw new RowProblem(code);
		}
		List<PaperOption> out = new ArrayList<>();
		for (int i = 0; i < texts.size(); i++) {
			out.add(new PaperOption(prefix + (i + 1), texts.get(i)));
		}
		return out;
	}

	/** The id of the option with this number (1 is the first). */
	private static String pick(String number, List<PaperOption> options) {
		int n;
		try {
			n = Integer.parseInt(number);
		}
		catch (NumberFormatException ex) {
			throw new RowProblem("answer_invalid");
		}
		if (n < 1 || n > options.size()) {
			throw new RowProblem("answer_invalid");
		}
		return options.get(n - 1).id();
	}

	private static BigDecimal number(String text, String code) {
		try {
			BigDecimal value = new BigDecimal(text);
			if (value.precision() - value.scale() > 12 || value.scale() > 6) {
				throw new RowProblem(code);
			}
			return value;
		}
		catch (NumberFormatException ex) {
			throw new RowProblem(code);
		}
	}

	private static QuestionRequest question(CSVRecord record, Map<String, Integer> header) {
		QuestionType type;
		try {
			type = QuestionType.valueOf(cell(record, header, "type").toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw new RowProblem("type_invalid");
		}
		String prompt = cell(record, header, "prompt");
		if (prompt.isEmpty() || prompt.length() > 4000) {
			throw new RowProblem("prompt_invalid");
		}
		List<PaperOption> options = options(list(cell(record, header, "options")), "o", "options_invalid");
		List<PaperOption> targets = options(list(cell(record, header, "targets")), "t", "options_invalid");
		QuizAnswerKey key = key(type, cell(record, header, "answer"), options, targets);
		String pointsText = cell(record, header, "points");
		BigDecimal points = pointsText.isEmpty() ? BigDecimal.ONE : number(pointsText, "points_invalid");
		if (points.compareTo(new BigDecimal("0.01")) < 0 || points.compareTo(new BigDecimal("1000")) > 0 || points.stripTrailingZeros().scale() > 2) {
			throw new RowProblem("points_invalid");
		}
		String difficultyText = cell(record, header, "difficulty");
		Integer difficulty = null;
		if (!difficultyText.isEmpty()) {
			if (!difficultyText.matches("[1-5]")) {
				throw new RowProblem("difficulty_invalid");
			}
			difficulty = Integer.valueOf(difficultyText);
		}
		String explanation = cell(record, header, "explanation");
		if (explanation.length() > 4000) {
			throw new RowProblem("explanation_invalid");
		}
		String language = cell(record, header, "language");
		return new QuestionRequest(type, prompt, options, targets, key, points, explanation.isEmpty() ? null : explanation, difficulty,
				language.isEmpty() ? null : language);
	}

	private static QuizAnswerKey key(QuestionType type, String answer, List<PaperOption> options, List<PaperOption> targets) {
		List<String> parts = list(answer);
		if (type == QuestionType.ESSAY) {
			if (!parts.isEmpty()) {
				throw new RowProblem("answer_invalid");
			}
			return null;
		}
		if (type == QuestionType.ORDERING && parts.isEmpty()) {
			return new QuizAnswerKey(null, null, null, null, null, null, null, null, options.stream().map(PaperOption::id).toList());
		}
		if (parts.isEmpty()) {
			throw new RowProblem("answer_invalid");
		}
		return switch (type) {
			case SINGLE_CHOICE -> new QuizAnswerKey(pick(answer, options), null, null, null, null, null, null, null, null);
			case MULTI_CHOICE -> new QuizAnswerKey(null, parts.stream().map((p) -> pick(p, options)).toList(), null, null, null, null, null, null, null);
			case TRUE_FALSE -> {
				if (!answer.equalsIgnoreCase("true") && !answer.equalsIgnoreCase("false")) {
					throw new RowProblem("answer_invalid");
				}
				yield new QuizAnswerKey(null, null, Boolean.valueOf(answer.equalsIgnoreCase("true")), null, null, null, null, null, null);
			}
			case SHORT_TEXT -> {
				if (parts.size() > 20 || parts.stream().anyMatch((p) -> p.isEmpty() || p.length() > 200)) {
					throw new RowProblem("answer_invalid");
				}
				yield new QuizAnswerKey(null, null, null, parts, null, null, null, null, null);
			}
			case NUMERIC -> {
				String[] value = answer.split("~", -1);
				if (value.length > 2) {
					throw new RowProblem("answer_invalid");
				}
				yield new QuizAnswerKey(null, null, null, null, null, number(value[0].strip(), "answer_invalid"),
						(value.length == 2) ? number(value[1].strip(), "answer_invalid") : null, null, null);
			}
			case MATCHING -> {
				if (parts.size() != options.size()) {
					throw new RowProblem("answer_invalid");
				}
				List<PaperPair> pairs = new ArrayList<>();
				for (int i = 0; i < parts.size(); i++) {
					pairs.add(new PaperPair(options.get(i).id(), pick(parts.get(i), targets)));
				}
				yield new QuizAnswerKey(null, null, null, null, null, null, null, pairs, null);
			}
			case ORDERING -> new QuizAnswerKey(null, null, null, null, null, null, null, null, parts.stream().map((p) -> pick(p, options)).toList());
			case ESSAY -> null;
		};
	}

}
