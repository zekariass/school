package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.grading.application.QuizGrader.Grade;
import com.nemaz.school.grading.application.QuizGrader.Normalized;
import com.nemaz.school.grading.application.QuizModels.AnswersRelease;
import com.nemaz.school.grading.application.QuizModels.AttemptStatus;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizModels.QuizQuestionRequest;
import com.nemaz.school.grading.application.QuizModels.QuizStatus;
import com.nemaz.school.grading.application.QuizModels.ScoringPolicy;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizPaperModels.PaperOption;
import com.nemaz.school.grading.application.QuizPaperModels.PaperPair;
import com.nemaz.school.grading.application.QuizRows.AttemptRow;
import com.nemaz.school.grading.application.QuizRows.QuizRow;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The rules of the question types and of the quiz's clock, without a database: what is accepted, how each type is graded, which attempt counts. */
class QuizGraderTest {

	private static final BigDecimal TWO = new BigDecimal("2.00");

	private static List<PaperOption> options(String... ids) {
		return java.util.Arrays.stream(ids).map((id) -> new PaperOption(id, "Text " + id)).toList();
	}

	private static QuizQuestionRequest q(QuestionType type, List<PaperOption> options, List<PaperOption> targets, QuizAnswerKey key) {
		return new QuizQuestionRequest(null, type, "Prompt", options, targets, key, TWO, null);
	}

	private static QuizAnswerKey key() {
		return new QuizAnswerKey(null, null, null, null, null, null, null, null, null);
	}

	private static QuizAnswerKey optionKey(String id) {
		return new QuizAnswerKey(id, null, null, null, null, null, null, null, null);
	}

	private static PaperAnswer option(String id) {
		return new PaperAnswer(id, null, null, null, null, null, null);
	}

	private static PaperAnswer text(String text) {
		return new PaperAnswer(null, null, null, text, null, null, null);
	}

	// --- writing a question ------------------------------------------------------------------------------------------------

	@Test
	void aSingleChoiceNeedsTwoOptionsAndAKeyAmongThem() {
		Normalized n = QuizGrader.normalize(q(QuestionType.SINGLE_CHOICE, options("a", "b"), null, optionKey("b")));
		assertThat(n.key().optionId()).isEqualTo("b");
		assertThatThrownBy(() -> QuizGrader.normalize(q(QuestionType.SINGLE_CHOICE, options("a"), null, optionKey("a")))).isInstanceOf(ApiException.class)
			.extracting((e) -> ((ApiException) e).code()).isEqualTo("quiz.question_invalid");
		assertThatThrownBy(() -> QuizGrader.normalize(q(QuestionType.SINGLE_CHOICE, options("a", "b"), null, optionKey("zzz")))).extracting((e) -> ((ApiException) e).code())
			.isEqualTo("quiz.key_invalid");
		assertThatThrownBy(() -> QuizGrader.normalize(q(QuestionType.SINGLE_CHOICE, options("a", "b"), null, null))).extracting((e) -> ((ApiException) e).code())
			.isEqualTo("quiz.key_invalid");
		assertThatThrownBy(() -> QuizGrader.normalize(q(QuestionType.SINGLE_CHOICE, options("a", "a"), null, optionKey("a")))).extracting((e) -> ((ApiException) e).code())
			.isEqualTo("quiz.question_invalid");
	}

	@Test
	void optionIdsAreAssignedWhenMissingAndTextIsCleaned() {
		Normalized n = QuizGrader.normalize(q(QuestionType.SINGLE_CHOICE, List.of(new PaperOption("", "  One​ "), new PaperOption("", "Two")), null, optionKey("o2")));
		assertThat(n.options()).extracting(PaperOption::id).containsExactly("o1", "o2");
		assertThat(n.options().getFirst().text()).isEqualTo("One");
	}

	@Test
	void anEssayHasNoKeyAndOtherTypesCarryNoOptionsUnlessTheyNeedThem() {
		assertThat(QuizGrader.normalize(q(QuestionType.ESSAY, null, null, null)).key()).isNull();
		assertThat(QuizGrader.normalize(q(QuestionType.ESSAY, null, null, key())).key()).isNull();
		assertThatThrownBy(() -> QuizGrader.normalize(q(QuestionType.ESSAY, null, null, optionKey("a")))).extracting((e) -> ((ApiException) e).code()).isEqualTo("quiz.key_invalid");
		assertThatThrownBy(() -> QuizGrader.normalize(q(QuestionType.TRUE_FALSE, options("a", "b"), null, new QuizAnswerKey(null, null, true, null, null, null, null, null, null))))
			.extracting((e) -> ((ApiException) e).code()).isEqualTo("quiz.question_invalid");
	}

	@Test
	void matchingAndOrderingKeysMustCoverEveryItem() {
		List<PaperOption> lefts = options("l1", "l2");
		List<PaperOption> rights = options("r1", "r2", "r3");
		QuizAnswerKey pairs = new QuizAnswerKey(null, null, null, null, null, null, null, List.of(new PaperPair("l1", "r2"), new PaperPair("l2", "r1")), null);
		assertThat(QuizGrader.normalize(q(QuestionType.MATCHING, lefts, rights, pairs)).key().pairs()).hasSize(2);
		QuizAnswerKey partial = new QuizAnswerKey(null, null, null, null, null, null, null, List.of(new PaperPair("l1", "r2")), null);
		assertThatThrownBy(() -> QuizGrader.normalize(q(QuestionType.MATCHING, lefts, rights, partial))).extracting((e) -> ((ApiException) e).code()).isEqualTo("quiz.key_invalid");
		assertThatThrownBy(() -> QuizGrader.normalize(q(QuestionType.MATCHING, lefts, options("r1"), pairs))).extracting((e) -> ((ApiException) e).code())
			.isEqualTo("quiz.question_invalid");
		QuizAnswerKey order = new QuizAnswerKey(null, null, null, null, null, null, null, null, List.of("b", "a", "c"));
		assertThat(QuizGrader.normalize(q(QuestionType.ORDERING, options("a", "b", "c"), null, order)).key().order()).containsExactly("b", "a", "c");
		QuizAnswerKey repeated = new QuizAnswerKey(null, null, null, null, null, null, null, null, List.of("a", "a", "c"));
		assertThatThrownBy(() -> QuizGrader.normalize(q(QuestionType.ORDERING, options("a", "b", "c"), null, repeated))).extracting((e) -> ((ApiException) e).code())
			.isEqualTo("quiz.key_invalid");
	}

	// --- saving an answer ----------------------------------------------------------------------------------------------------

	@Test
	void anAnswerMustFitTheTypeAndTheOptionsOfTheQuestion() {
		List<PaperOption> opts = options("a", "b", "c");
		assertThat(QuizGrader.cleanAnswer(QuestionType.SINGLE_CHOICE, opts, List.of(), option("b")).optionId()).isEqualTo("b");
		assertThat(QuizGrader.cleanAnswer(QuestionType.SINGLE_CHOICE, opts, List.of(), null)).isNull();
		assertThat(QuizGrader.cleanAnswer(QuestionType.SINGLE_CHOICE, opts, List.of(), new PaperAnswer(null, null, null, null, null, null, null))).isNull();
		assertThatThrownBy(() -> QuizGrader.cleanAnswer(QuestionType.SINGLE_CHOICE, opts, List.of(), option("zzz"))).extracting((e) -> ((ApiException) e).code())
			.isEqualTo("quiz.answer_invalid");
		assertThatThrownBy(() -> QuizGrader.cleanAnswer(QuestionType.SINGLE_CHOICE, opts, List.of(), text("b"))).extracting((e) -> ((ApiException) e).code())
			.isEqualTo("quiz.answer_invalid");
		assertThatThrownBy(() -> QuizGrader.cleanAnswer(QuestionType.MULTI_CHOICE, opts, List.of(), new PaperAnswer(null, List.of("a", "a"), null, null, null, null, null)))
			.extracting((e) -> ((ApiException) e).code()).isEqualTo("quiz.answer_invalid");
		assertThat(QuizGrader.cleanAnswer(QuestionType.SHORT_TEXT, List.of(), List.of(), text("   ")))
			.as("a blank text clears the answer").isNull();
		assertThatThrownBy(() -> QuizGrader.cleanAnswer(QuestionType.SHORT_TEXT, List.of(), List.of(), text("x".repeat(QuizGrader.SHORT_MAX + 1)))).extracting((e) -> ((ApiException) e).code())
			.isEqualTo("quiz.answer_invalid");
		assertThat(QuizGrader.cleanAnswer(QuestionType.ESSAY, List.of(), List.of(), text("x".repeat(QuizGrader.ESSAY_MAX))).text()).hasSize(QuizGrader.ESSAY_MAX);
		assertThatThrownBy(() -> QuizGrader.cleanAnswer(QuestionType.NUMERIC, List.of(), List.of(), new PaperAnswer(null, null, null, null, new BigDecimal("1.1234567"), null, null)))
			.extracting((e) -> ((ApiException) e).code()).isEqualTo("quiz.answer_invalid");
	}

	// --- grading --------------------------------------------------------------------------------------------------------------

	@Test
	void choiceQuestionsAreAllOrNothing() {
		QuizAnswerKey single = optionKey("b");
		assertThat(QuizGrader.grade(QuestionType.SINGLE_CHOICE, TWO, single, option("b"))).isEqualTo(new Grade(true, TWO, false));
		assertThat(QuizGrader.grade(QuestionType.SINGLE_CHOICE, TWO, single, option("a")).points()).isEqualByComparingTo("0");
		assertThat(QuizGrader.grade(QuestionType.SINGLE_CHOICE, TWO, single, null)).as("unanswered is wrong, not pending").isEqualTo(new Grade(false, BigDecimal.ZERO, false));
		QuizAnswerKey multi = new QuizAnswerKey(null, List.of("a", "c"), null, null, null, null, null, null, null);
		assertThat(QuizGrader.grade(QuestionType.MULTI_CHOICE, TWO, multi, new PaperAnswer(null, List.of("c", "a"), null, null, null, null, null)).correct()).isTrue();
		assertThat(QuizGrader.grade(QuestionType.MULTI_CHOICE, TWO, multi, new PaperAnswer(null, List.of("a"), null, null, null, null, null)).correct()).isFalse();
		assertThat(QuizGrader.grade(QuestionType.MULTI_CHOICE, TWO, multi, new PaperAnswer(null, List.of("a", "b", "c"), null, null, null, null, null)).correct()).isFalse();
		QuizAnswerKey tf = new QuizAnswerKey(null, null, false, null, null, null, null, null, null);
		assertThat(QuizGrader.grade(QuestionType.TRUE_FALSE, TWO, tf, new PaperAnswer(null, null, false, null, null, null, null)).correct()).isTrue();
		assertThat(QuizGrader.grade(QuestionType.TRUE_FALSE, TWO, tf, new PaperAnswer(null, null, true, null, null, null, null)).correct()).isFalse();
	}

	@Test
	void shortTextIgnoresCaseSpacesAndUnicodeFormsUnlessTheKeyIsCaseSensitive() {
		QuizAnswerKey loose = new QuizAnswerKey(null, null, null, List.of("Addis Ababa", "ADDIS"), false, null, null, null, null);
		assertThat(QuizGrader.grade(QuestionType.SHORT_TEXT, TWO, loose, text("  addis   ababa ")).correct()).isTrue();
		assertThat(QuizGrader.grade(QuestionType.SHORT_TEXT, TWO, loose, text("addis")).correct()).isTrue();
		assertThat(QuizGrader.grade(QuestionType.SHORT_TEXT, TWO, loose, text("Adama")).correct()).isFalse();
		QuizAnswerKey exact = new QuizAnswerKey(null, null, null, List.of("NaCl"), true, null, null, null, null);
		assertThat(QuizGrader.grade(QuestionType.SHORT_TEXT, TWO, exact, text("NaCl")).correct()).isTrue();
		assertThat(QuizGrader.grade(QuestionType.SHORT_TEXT, TWO, exact, text("nacl")).correct()).isFalse();
		QuizAnswerKey composed = new QuizAnswerKey(null, null, null, List.of("café"), false, null, null, null, null);
		assertThat(QuizGrader.grade(QuestionType.SHORT_TEXT, TWO, composed, text("café")).correct()).as("composed and decomposed forms are the same text").isTrue();
		QuizAnswerKey amharic = new QuizAnswerKey(null, null, null, List.of("አዲስ አበባ"), false, null, null, null, null);
		assertThat(QuizGrader.grade(QuestionType.SHORT_TEXT, TWO, amharic, text("አዲስ  አበባ")).correct()).isTrue();
	}

	@Test
	void numericAnswersAreWithinTheAbsoluteTolerance() {
		QuizAnswerKey pi = new QuizAnswerKey(null, null, null, null, null, new BigDecimal("3.14"), new BigDecimal("0.01"), null, null);
		assertThat(QuizGrader.grade(QuestionType.NUMERIC, TWO, pi, new PaperAnswer(null, null, null, null, new BigDecimal("3.15"), null, null)).correct()).isTrue();
		assertThat(QuizGrader.grade(QuestionType.NUMERIC, TWO, pi, new PaperAnswer(null, null, null, null, new BigDecimal("3.131"), null, null)).correct()).isTrue();
		assertThat(QuizGrader.grade(QuestionType.NUMERIC, TWO, pi, new PaperAnswer(null, null, null, null, new BigDecimal("3.2"), null, null)).correct()).isFalse();
		QuizAnswerKey exact = new QuizAnswerKey(null, null, null, null, null, new BigDecimal("12"), BigDecimal.ZERO, null, null);
		assertThat(QuizGrader.grade(QuestionType.NUMERIC, TWO, exact, new PaperAnswer(null, null, null, null, new BigDecimal("12.000"), null, null)).correct()).isTrue();
	}

	@Test
	void matchingAndOrderingNeedEveryItemRight() {
		QuizAnswerKey pairs = new QuizAnswerKey(null, null, null, null, null, null, null, List.of(new PaperPair("l1", "r2"), new PaperPair("l2", "r1")), null);
		assertThat(QuizGrader.grade(QuestionType.MATCHING, TWO, pairs,
				new PaperAnswer(null, null, null, null, null, List.of(new PaperPair("l2", "r1"), new PaperPair("l1", "r2")), null)).correct()).isTrue();
		assertThat(QuizGrader.grade(QuestionType.MATCHING, TWO, pairs,
				new PaperAnswer(null, null, null, null, null, List.of(new PaperPair("l1", "r1"), new PaperPair("l2", "r2")), null)).correct()).isFalse();
		QuizAnswerKey order = new QuizAnswerKey(null, null, null, null, null, null, null, null, List.of("b", "a", "c"));
		assertThat(QuizGrader.grade(QuestionType.ORDERING, TWO, order, new PaperAnswer(null, null, null, null, null, null, List.of("b", "a", "c"))).correct()).isTrue();
		assertThat(QuizGrader.grade(QuestionType.ORDERING, TWO, order, new PaperAnswer(null, null, null, null, null, null, List.of("a", "b", "c"))).correct()).isFalse();
	}

	@Test
	void anEssayWithTextWaitsForATeacherAndAnEmptyOneIsZero() {
		assertThat(QuizGrader.grade(QuestionType.ESSAY, TWO, null, text("My essay"))).isEqualTo(new Grade(null, null, true));
		Grade empty = QuizGrader.grade(QuestionType.ESSAY, TWO, null, null);
		assertThat(empty.pending()).isFalse();
		assertThat(empty.points()).isEqualByComparingTo("0");
		assertThat(QuizGrader.grade(QuestionType.ESSAY, TWO, null, text("   ")).pending()).isFalse();
	}

	// --- the clock and the counted attempt ------------------------------------------------------------------------------

	private static QuizRow quiz(Instant opens, Instant closes, Instant closedAt, AnswersRelease release, Instant released) {
		return new QuizRow(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Q", null, QuizStatus.PUBLISHED, null, 1, false, false, ScoringPolicy.BEST, release,
				opens, closes, closedAt, released, Instant.parse("2026-01-01T00:00:00Z"), 0);
	}

	@Test
	void theWindowAndTheReleaseFollowTheServerClockOnly() {
		Instant t0 = Instant.parse("2026-03-01T10:00:00Z");
		QuizRow q = quiz(t0, t0.plusSeconds(3600), null, AnswersRelease.AT_CLOSE, null);
		assertThat(q.opened(t0.minusSeconds(1))).isFalse();
		assertThat(q.opened(t0)).isTrue();
		assertThat(q.closed(t0.plusSeconds(3599))).isFalse();
		assertThat(q.closed(t0.plusSeconds(3600))).isTrue();
		assertThat(q.answersReleased(t0.plusSeconds(1800))).as("never before the quiz is over").isFalse();
		assertThat(q.answersReleased(t0.plusSeconds(3600))).as("AT_CLOSE releases when it closes").isTrue();
		QuizRow manual = quiz(t0, t0.plusSeconds(3600), null, AnswersRelease.MANUAL, null);
		assertThat(manual.answersReleased(t0.plusSeconds(7200))).as("MANUAL waits for the teacher").isFalse();
		QuizRow released = quiz(t0, t0.plusSeconds(3600), null, AnswersRelease.MANUAL, t0.plusSeconds(4000));
		assertThat(released.answersReleased(t0.plusSeconds(4000))).isTrue();
		assertThat(quiz(t0, t0.plusSeconds(3600), null, AnswersRelease.NEVER, t0.plusSeconds(4000)).answersReleased(t0.plusSeconds(9000))).isFalse();
	}

	private static AttemptRow attempt(UUID student, int number, String score, Instant deadline) {
		return new AttemptRow(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), student, UUID.randomUUID(), number, AttemptStatus.GRADED, null, null, 1,
				Instant.EPOCH, deadline, Instant.EPOCH, false, new BigDecimal(score), new BigDecimal("10"), 0);
	}

	@Test
	void theCountedAttemptFollowsThePolicy() {
		UUID s = UUID.randomUUID();
		List<AttemptRow> attempts = List.of(attempt(s, 1, "6", null), attempt(s, 2, "9", null), attempt(s, 3, "7", null), attempt(s, 4, "9", null));
		assertThat(QuizAttemptGrading.countedScores(attempts, ScoringPolicy.BEST)).containsEntry(s, new BigDecimal("9"));
		assertThat(QuizAttemptGrading.countedScores(attempts, ScoringPolicy.LAST)).containsEntry(s, new BigDecimal("9"));
		assertThat(QuizAttemptGrading.countedScores(attempts.subList(0, 3), ScoringPolicy.LAST)).containsEntry(s, new BigDecimal("7"));
		assertThat(QuizAttemptGrading.countedScores(attempts, ScoringPolicy.FIRST)).containsEntry(s, new BigDecimal("6"));
		Map<UUID, BigDecimal> none = QuizAttemptGrading.countedScores(List.of(), ScoringPolicy.BEST);
		assertThat(none).isEmpty();
	}

	@Test
	void anAttemptsDeadlineIsTheEarlierOfItsOwnAndTheQuizsEarlyClosing() {
		Instant t0 = Instant.parse("2026-03-01T10:00:00Z");
		UUID s = UUID.randomUUID();
		AttemptRow a = attempt(s, 1, "1", t0.plusSeconds(600));
		assertThat(a.effectiveDeadline(quiz(null, null, null, AnswersRelease.MANUAL, null))).isEqualTo(t0.plusSeconds(600));
		assertThat(a.effectiveDeadline(quiz(null, null, t0.plusSeconds(100), AnswersRelease.MANUAL, null))).isEqualTo(t0.plusSeconds(100));
		assertThat(a.effectiveDeadline(quiz(null, null, t0.plusSeconds(900), AnswersRelease.MANUAL, null))).isEqualTo(t0.plusSeconds(600));
		AttemptRow open = attempt(s, 1, "1", null);
		assertThat(open.effectiveDeadline(quiz(null, null, null, AnswersRelease.MANUAL, null))).isNull();
		assertThat(open.effectiveDeadline(quiz(null, null, t0, AnswersRelease.MANUAL, null))).isEqualTo(t0);
	}

}
