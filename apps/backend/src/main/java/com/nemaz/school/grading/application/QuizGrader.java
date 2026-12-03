package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizModels.QuizQuestionRequest;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizPaperModels.PaperOption;
import com.nemaz.school.grading.application.QuizPaperModels.PaperPair;

/**
 * The rules of the question types, pure and without any state (so they are tested without a database): what a question may look
 * like when a teacher writes it ({@link #normalize}), what an answer may look like when a student saves it ({@link #cleanAnswer}) and
 * how an answer is graded against the key ({@link #grade}). <b>This is one of the three places that read an answer key</b> (with
 * the staff views of {@link QuizAuthoringService} and {@link QuizReviewService}); the auto-grading is all-or-nothing per question
 * and a teacher can correct any grade afterwards.
 *
 * <p>
 * Types: SINGLE_CHOICE (one option), MULTI_CHOICE (exactly the right set of options), TRUE_FALSE, SHORT_TEXT (one of the accepted
 * texts after trimming, collapsing spaces, Unicode normalization and, unless the key is case sensitive, ignoring case), NUMERIC (within
 * an absolute tolerance), ESSAY (always graded by a teacher; an empty essay is 0 without one), MATCHING (every left item matched to its
 * target) and ORDERING (every item in its place).
 */
final class QuizGrader {

	static final int MAX_OPTIONS = 10;

	static final int MAX_QUESTIONS = 100;

	static final int ESSAY_MAX = 10000;

	static final int SHORT_MAX = 500;

	private static final Pattern OPTION_ID = Pattern.compile("^[A-Za-z0-9_-]{1,40}$");

	private QuizGrader() {
	}

	/** The options and key of a question as they are stored. */
	record Normalized(List<PaperOption> options, List<PaperOption> targets, QuizAnswerKey key) {
	}

	/** The machine's verdict on one answer: {@code correct} is null for an essay; {@code pending} means a teacher must give the points. */
	record Grade(Boolean correct, BigDecimal points, boolean pending) {
	}

	// --- writing a question -------------------------------------------------------------------------------------------------

	/** Checks a question of a teacher against its type and returns what is stored (option ids assigned where missing). */
	static Normalized normalize(QuizQuestionRequest q) {
		QuestionType type = q.type();
		List<PaperOption> options = cleanOptions(q.options(), "o");
		List<PaperOption> targets = cleanOptions(q.targets(), "t");
		QuizAnswerKey key = q.key();
		switch (type) {
			case SINGLE_CHOICE, MULTI_CHOICE, ORDERING -> {
				requireCount(options, 2);
				requireNone(targets);
			}
			case MATCHING -> {
				requireCount(options, 2);
				requireCount(targets, options.size());
			}
			case TRUE_FALSE, SHORT_TEXT, NUMERIC, ESSAY -> {
				requireNone(options);
				requireNone(targets);
			}
		}
		Set<String> optionIds = ids(options);
		Set<String> targetIds = ids(targets);
		switch (type) {
			case SINGLE_CHOICE -> {
				need(key != null && key.optionId() != null && optionIds.contains(key.optionId()));
				return new Normalized(options, targets, new QuizAnswerKey(key.optionId(), null, null, null, null, null, null, null, null));
			}
			case MULTI_CHOICE -> {
				need(key != null && key.optionIds() != null && !key.optionIds().isEmpty());
				Set<String> chosen = new LinkedHashSet<>(key.optionIds());
				need(chosen.size() == key.optionIds().size() && optionIds.containsAll(chosen));
				return new Normalized(options, targets, new QuizAnswerKey(null, List.copyOf(chosen), null, null, null, null, null, null, null));
			}
			case TRUE_FALSE -> {
				need(key != null && key.value() != null);
				return new Normalized(options, targets, new QuizAnswerKey(null, null, key.value(), null, null, null, null, null, null));
			}
			case SHORT_TEXT -> {
				need(key != null && key.acceptedAnswers() != null && !key.acceptedAnswers().isEmpty());
				List<String> accepted = new ArrayList<>();
				for (String a : key.acceptedAnswers()) {
					String clean = PlainText.clean(a);
					need(!clean.isEmpty() && clean.length() <= 200);
					accepted.add(clean);
				}
				return new Normalized(options, targets, new QuizAnswerKey(null, null, null, List.copyOf(accepted), Boolean.TRUE.equals(key.caseSensitive()), null,
						null, null, null));
			}
			case NUMERIC -> {
				need(key != null && key.number() != null);
				BigDecimal tolerance = (key.tolerance() == null) ? BigDecimal.ZERO : key.tolerance();
				need(tolerance.signum() >= 0);
				return new Normalized(options, targets, new QuizAnswerKey(null, null, null, null, null, key.number(), tolerance, null, null));
			}
			case ESSAY -> {
				if (key != null && !isEmpty(key)) {
					throw ApiException.badRequest("quiz.key_invalid");
				}
				return new Normalized(options, targets, null);
			}
			case MATCHING -> {
				need(key != null && key.pairs() != null && key.pairs().size() == optionIds.size());
				Set<String> lefts = new HashSet<>();
				for (PaperPair p : key.pairs()) {
					need(optionIds.contains(p.leftId()) && targetIds.contains(p.rightId()) && lefts.add(p.leftId()));
				}
				return new Normalized(options, targets, new QuizAnswerKey(null, null, null, null, null, null, null, List.copyOf(key.pairs()), null));
			}
			case ORDERING -> {
				need(key != null && key.order() != null && key.order().size() == optionIds.size() && new HashSet<>(key.order()).equals(optionIds));
				return new Normalized(options, targets, new QuizAnswerKey(null, null, null, null, null, null, null, null, List.copyOf(key.order())));
			}
		}
		throw ApiException.badRequest("quiz.question_invalid");
	}

	private static boolean isEmpty(QuizAnswerKey k) {
		return k.optionId() == null && (k.optionIds() == null || k.optionIds().isEmpty()) && k.value() == null
				&& (k.acceptedAnswers() == null || k.acceptedAnswers().isEmpty()) && k.number() == null && (k.pairs() == null || k.pairs().isEmpty())
				&& (k.order() == null || k.order().isEmpty());
	}

	private static void need(boolean condition) {
		if (!condition) {
			throw ApiException.badRequest("quiz.key_invalid");
		}
	}

	private static void requireCount(List<PaperOption> list, int min) {
		if (list.size() < min || list.size() > MAX_OPTIONS) {
			throw ApiException.badRequest("quiz.question_invalid");
		}
	}

	private static void requireNone(List<PaperOption> list) {
		if (!list.isEmpty()) {
			throw ApiException.badRequest("quiz.question_invalid");
		}
	}

	private static Set<String> ids(List<PaperOption> list) {
		Set<String> out = new HashSet<>();
		list.forEach((o) -> out.add(o.id()));
		return out;
	}

	/** Cleans the texts, assigns ids to options that have none and refuses a duplicate or malformed id. */
	private static List<PaperOption> cleanOptions(List<PaperOption> raw, String prefix) {
		if (raw == null) {
			return List.of();
		}
		List<PaperOption> out = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		int n = 0;
		for (PaperOption o : raw) {
			n++;
			String id = (o.id() == null || o.id().isBlank()) ? prefix + n : o.id();
			String text = PlainText.clean(o.text());
			if (!OPTION_ID.matcher(id).matches() || text.isEmpty() || text.length() > 500 || !seen.add(id)) {
				throw ApiException.badRequest("quiz.question_invalid");
			}
			out.add(new PaperOption(id, text));
		}
		return List.copyOf(out);
	}

	// --- ids at publication -------------------------------------------------------------------------------------------------

	/**
	 * Gives every option and target of a question a new id from {@code ids} and moves the key to them (M42). Used when a quiz is
	 * given to students, so that an id the student sees says nothing about a position, an order or a pairing.
	 */
	static Normalized withFreshIds(List<PaperOption> options, List<PaperOption> targets, QuizAnswerKey key, Supplier<String> ids) {
		Set<String> used = new HashSet<>();
		Map<String, String> left = new HashMap<>();
		Map<String, String> right = new HashMap<>();
		List<PaperOption> newOptions = options.stream().map((o) -> new PaperOption(left.computeIfAbsent(o.id(), (k) -> unused(ids, used)), o.text())).toList();
		List<PaperOption> newTargets = targets.stream().map((o) -> new PaperOption(right.computeIfAbsent(o.id(), (k) -> unused(ids, used)), o.text())).toList();
		if (key == null) {
			return new Normalized(newOptions, newTargets, null);
		}
		QuizAnswerKey moved = new QuizAnswerKey((key.optionId() == null) ? null : left.get(key.optionId()),
				(key.optionIds() == null) ? null : key.optionIds().stream().map(left::get).toList(), key.value(), key.acceptedAnswers(), key.caseSensitive(),
				key.number(), key.tolerance(),
				(key.pairs() == null) ? null : key.pairs().stream().map((p) -> new PaperPair(left.get(p.leftId()), right.get(p.rightId()))).toList(),
				(key.order() == null) ? null : key.order().stream().map(left::get).toList());
		return new Normalized(newOptions, newTargets, moved);
	}

	private static String unused(Supplier<String> ids, Set<String> used) {
		String id = ids.get();
		while (!used.add(id)) {
			id = ids.get();
		}
		return id;
	}

	// --- saving an answer -------------------------------------------------------------------------------------------------

	/**
	 * The answer as it is kept, or {@code null} for an empty answer (clears the question). A field that does not belong to the type,
	 * an option that is not one of the question's, a duplicate and an out-of-range text are 400 {@code quiz.answer_invalid}.
	 */
	static PaperAnswer cleanAnswer(QuestionType type, List<PaperOption> options, List<PaperOption> targets, PaperAnswer a) {
		if (a == null || emptyAnswer(a)) {
			return null;
		}
		Set<String> optionIds = ids(options);
		Set<String> targetIds = ids(targets);
		PaperAnswer clean;
		switch (type) {
			case SINGLE_CHOICE -> {
				onlyOne(a.optionId() != null && a.optionIds() == null && a.value() == null && a.text() == null && a.number() == null && a.pairs() == null
						&& a.order() == null && optionIds.contains(a.optionId()));
				clean = new PaperAnswer(a.optionId(), null, null, null, null, null, null);
			}
			case MULTI_CHOICE -> {
				onlyOne(a.optionIds() != null && a.optionId() == null && a.value() == null && a.text() == null && a.number() == null && a.pairs() == null
						&& a.order() == null);
				Set<String> chosen = new LinkedHashSet<>(a.optionIds());
				onlyOne(chosen.size() == a.optionIds().size() && optionIds.containsAll(chosen));
				clean = new PaperAnswer(null, List.copyOf(chosen), null, null, null, null, null);
			}
			case TRUE_FALSE -> {
				onlyOne(a.value() != null && a.optionId() == null && a.optionIds() == null && a.text() == null && a.number() == null && a.pairs() == null
						&& a.order() == null);
				clean = new PaperAnswer(null, null, a.value(), null, null, null, null);
			}
			case SHORT_TEXT, ESSAY -> {
				onlyOne(a.text() != null && a.optionId() == null && a.optionIds() == null && a.value() == null && a.number() == null && a.pairs() == null
						&& a.order() == null);
				String text = PlainText.clean(a.text());
				onlyOne(text.length() <= (type == QuestionType.ESSAY ? ESSAY_MAX : SHORT_MAX));
				if (text.isEmpty()) {
					return null;
				}
				clean = new PaperAnswer(null, null, null, text, null, null, null);
			}
			case NUMERIC -> {
				onlyOne(a.number() != null && a.optionId() == null && a.optionIds() == null && a.value() == null && a.text() == null && a.pairs() == null
						&& a.order() == null && a.number().precision() - a.number().scale() <= 12 && a.number().scale() <= 6);
				clean = new PaperAnswer(null, null, null, null, a.number(), null, null);
			}
			case MATCHING -> {
				onlyOne(a.pairs() != null && a.optionId() == null && a.optionIds() == null && a.value() == null && a.text() == null && a.number() == null
						&& a.order() == null);
				Set<String> lefts = new HashSet<>();
				for (PaperPair p : a.pairs()) {
					onlyOne(p != null && optionIds.contains(p.leftId()) && targetIds.contains(p.rightId()) && lefts.add(p.leftId()));
				}
				clean = new PaperAnswer(null, null, null, null, null, List.copyOf(a.pairs()), null);
			}
			case ORDERING -> {
				onlyOne(a.order() != null && a.optionId() == null && a.optionIds() == null && a.value() == null && a.text() == null && a.number() == null
						&& a.pairs() == null && new HashSet<>(a.order()).size() == a.order().size() && optionIds.containsAll(a.order()));
				clean = new PaperAnswer(null, null, null, null, null, null, List.copyOf(a.order()));
			}
			default -> throw ApiException.badRequest("quiz.answer_invalid");
		}
		return clean;
	}

	private static void onlyOne(boolean valid) {
		if (!valid) {
			throw ApiException.badRequest("quiz.answer_invalid");
		}
	}

	static boolean emptyAnswer(PaperAnswer a) {
		return a.optionId() == null && (a.optionIds() == null || a.optionIds().isEmpty()) && a.value() == null && a.text() == null && a.number() == null
				&& (a.pairs() == null || a.pairs().isEmpty()) && (a.order() == null || a.order().isEmpty());
	}

	// --- grading --------------------------------------------------------------------------------------------------------------

	/** Grades one answer against the key. An unanswered question is wrong (0); an essay with text waits for a teacher. */
	static Grade grade(QuestionType type, BigDecimal points, QuizAnswerKey key, PaperAnswer answer) {
		if (type == QuestionType.ESSAY) {
			boolean written = answer != null && answer.text() != null && !answer.text().isBlank();
			return written ? new Grade(null, null, true) : new Grade(null, BigDecimal.ZERO, false);
		}
		boolean right = answer != null && key != null && matches(type, key, answer);
		return new Grade(right, right ? points : BigDecimal.ZERO, false);
	}

	private static boolean matches(QuestionType type, QuizAnswerKey key, PaperAnswer a) {
		return switch (type) {
			case SINGLE_CHOICE -> key.optionId() != null && key.optionId().equals(a.optionId());
			case MULTI_CHOICE -> a.optionIds() != null && key.optionIds() != null && new HashSet<>(a.optionIds()).equals(new HashSet<>(key.optionIds()));
			case TRUE_FALSE -> a.value() != null && a.value().equals(key.value());
			case SHORT_TEXT -> a.text() != null && key.acceptedAnswers() != null && acceptedText(a.text(), key);
			case NUMERIC -> a.number() != null && key.number() != null
					&& a.number().subtract(key.number()).abs().compareTo((key.tolerance() == null) ? BigDecimal.ZERO : key.tolerance()) <= 0;
			case MATCHING -> a.pairs() != null && key.pairs() != null && pairMap(a.pairs()).equals(pairMap(key.pairs()));
			case ORDERING -> a.order() != null && a.order().equals(key.order());
			case ESSAY -> false;
		};
	}

	private static Map<String, String> pairMap(List<PaperPair> pairs) {
		Map<String, String> out = new HashMap<>();
		pairs.forEach((p) -> out.put(p.leftId(), p.rightId()));
		return out;
	}

	private static boolean acceptedText(String given, QuizAnswerKey key) {
		boolean sensitive = Boolean.TRUE.equals(key.caseSensitive());
		String candidate = fold(given, sensitive);
		for (String accepted : key.acceptedAnswers()) {
			if (fold(accepted, sensitive).equals(candidate)) {
				return true;
			}
		}
		return false;
	}

	/** Unicode NFC, spaces collapsed and trimmed, lower-cased (locale independent) unless the key is case sensitive. */
	static String fold(String text, boolean caseSensitive) {
		String s = Normalizer.normalize(text, Normalizer.Form.NFC).strip().replaceAll("\\s+", " ");
		return caseSensitive ? s : s.toLowerCase(Locale.ROOT);
	}

}
