package com.nemaz.school.grading.application;

import java.io.IOException;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.nemaz.school.grading.api.ExamAttemptController;
import com.nemaz.school.grading.api.ExamFamilyController;
import com.nemaz.school.grading.api.QuizAttemptController;
import com.nemaz.school.grading.api.QuizController;
import org.junit.jupiter.api.Test;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * <b>Answer secrecy (M18b, D24), enforced on the code itself.</b> The student-facing controller ({@link QuizAttemptController}) may
 * not return, anywhere in the graph of types it can serialize, a property whose name says correct, explanation, solution, key,
 * accepted, tolerance or the like, and no opaque property ({@code Object}, {@code Map}, a JSON node: a key could hide in one).
 * The one reviewed exception is the endpoint {@code review}, whose types are {@link QuizReleasedModels} and which nothing else may
 * return. The staff controller is the converse: it is the only one allowed to return {@link QuizModels} types with keys.
 * A second guard reads the sources: only {@link QuizKeyedQueries} reads the key and explanation columns, only
 * {@link QuizAuthoringService} writes them, and no class on the student's path names them (or a verdict, points awarded or feedback).
 * An API test ({@code QuizAnswerSecrecyTest}) proves the same on the running application with canary strings.
 */
class QuizSecrecyArchitectureTest {

	/** A property of a student-facing record that says "key" in any of its guises. */
	private static final Pattern FORBIDDEN = Pattern.compile(
			"(?i).*(correct|explanation|solution|answerkey|accepted|tolerance|expected(?!version)|rightanswer|rationale|markscheme|isright|casesensitive).*");

	/** The only student-facing endpoint allowed to return {@link QuizReleasedModels}, with the reason. */
	private static final String RELEASED_ENDPOINT = "review";

	private static final String BASE = "src/main/java/com/nemaz/school/grading/";

	private static boolean forbidden(String property) {
		return FORBIDDEN.matcher(property).matches() || property.equalsIgnoreCase("key");
	}

	private static boolean isEndpoint(Method m) {
		return m.isAnnotationPresent(GetMapping.class) || m.isAnnotationPresent(PostMapping.class) || m.isAnnotationPresent(PutMapping.class)
				|| m.isAnnotationPresent(PatchMapping.class) || m.isAnnotationPresent(DeleteMapping.class);
	}

	private static List<Method> endpoints(Class<?> controller) {
		return Stream.of(controller.getDeclaredMethods()).filter(QuizSecrecyArchitectureTest::isEndpoint).toList();
	}

	/** Every record or class reachable from a type: through generics, arrays, record components and fields. */
	private static void reach(Type type, Set<Class<?>> out) {
		if (type instanceof Class<?> c) {
			if (c.isArray()) {
				reach(c.getComponentType(), out);
				return;
			}
			if (c.getName().startsWith("java.") || c.isPrimitive() || !out.add(c)) {
				return;
			}
			if (c.isRecord()) {
				for (RecordComponent rc : c.getRecordComponents()) {
					reach(rc.getGenericType(), out);
				}
			}
			else if (!c.isEnum() && c.getName().startsWith("com.nemaz")) {
				for (java.lang.reflect.Field f : c.getDeclaredFields()) {
					if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
						reach(f.getGenericType(), out);
					}
				}
			}
		}
		else if (type instanceof ParameterizedType p) {
			reach(p.getRawType(), out);
			for (Type a : p.getActualTypeArguments()) {
				reach(a, out);
			}
		}
		else if (type instanceof GenericArrayType g) {
			reach(g.getGenericComponentType(), out);
		}
		else if (type instanceof WildcardType w) {
			for (Type b : w.getUpperBounds()) {
				reach(b, out);
			}
		}
	}

	private static Set<Class<?>> returned(Method m) {
		Set<Class<?>> out = new LinkedHashSet<>();
		reach(m.getGenericReturnType(), out);
		return out;
	}

	private static List<String> propertiesOf(Class<?> c) {
		List<String> names = new ArrayList<>();
		if (c.isRecord()) {
			for (RecordComponent rc : c.getRecordComponents()) {
				names.add(rc.getName());
			}
		}
		else if (!c.isEnum()) {
			for (java.lang.reflect.Field f : c.getDeclaredFields()) {
				if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
					names.add(f.getName());
				}
			}
		}
		return names;
	}

	private static boolean opaque(Type t) {
		String raw = (t instanceof ParameterizedType p) ? p.getRawType().getTypeName() : t.getTypeName();
		return raw.equals("java.lang.Object") || raw.startsWith("java.util.Map") || raw.contains("JsonNode") || raw.contains("ObjectNode")
				|| raw.contains("ArrayNode");
	}

	private static boolean inModels(Class<?> c, Class<?> holder) {
		return c.getEnclosingClass() == holder || c == holder;
	}

	/** The one staff-side type a student may see: the kind of a question (its constants name no answer). */
	private static boolean sharedEnum(Class<?> c) {
		return c == QuizModels.QuestionType.class;
	}

	@Test
	void theStudentControllerHasEndpointsAndTheReleasedOneIsTheOnlyOfItsKind() {
		List<String> names = endpoints(QuizAttemptController.class).stream().map(Method::getName).toList();
		assertThat(names).containsExactlyInAnyOrder("list", "start", "get", "save", "submit", RELEASED_ENDPOINT);
	}

	@Test
	void noStudentFacingEndpointExceptTheReleasedReviewReturnsAnythingThatCouldCarryAKey() {
		List<String> problems = new ArrayList<>();
		for (Method m : endpoints(QuizAttemptController.class)) {
			if (m.getName().equals(RELEASED_ENDPOINT)) {
				continue;
			}
			for (Class<?> c : returned(m)) {
				if (!c.getName().startsWith("com.nemaz")) {
					continue;
				}
				if (!inModels(c, QuizPaperModels.class) && !sharedEnum(c) && !c.getName().startsWith("com.nemaz.school.common")) {
					problems.add(m.getName() + " returns " + c.getName() + ", which is not a QuizPaperModels type");
				}
				for (String p : propertiesOf(c)) {
					if (forbidden(p)) {
						problems.add(m.getName() + ": " + c.getSimpleName() + "." + p + " looks like part of an answer key");
					}
				}
				if (c.isRecord()) {
					for (RecordComponent rc : c.getRecordComponents()) {
						if (opaque(rc.getGenericType())) {
							problems.add(m.getName() + ": " + c.getSimpleName() + "." + rc.getName() + " is an opaque type, in which a key could hide");
						}
					}
				}
			}
		}
		assertThat(problems).as("student-facing endpoints must be free of answer-key properties").isEmpty();
	}

	@Test
	void everyTypeOfQuizPaperModelsIsFreeOfKeysWhetherOrNotAControllerReachesItToday() {
		List<String> problems = new ArrayList<>();
		for (Class<?> c : QuizPaperModels.class.getDeclaredClasses()) {
			for (String p : propertiesOf(c)) {
				if (forbidden(p)) {
					problems.add(c.getSimpleName() + "." + p);
				}
			}
			if (c.isRecord()) {
				for (RecordComponent rc : c.getRecordComponents()) {
					if (opaque(rc.getGenericType())) {
						problems.add(c.getSimpleName() + "." + rc.getName() + " (opaque)");
					}
				}
			}
		}
		assertThat(problems).isEmpty();
	}

	@Test
	void theReleasedTypesAreReachableFromTheReviewEndpointOnlyAndNeverFromAnyOtherController() {
		Set<Class<?>> released = new LinkedHashSet<>();
		for (Class<?> c : QuizReleasedModels.class.getDeclaredClasses()) {
			released.add(c);
		}
		assertThat(released).isNotEmpty();
		for (Method m : endpoints(QuizAttemptController.class)) {
			if (m.getName().equals(RELEASED_ENDPOINT)) {
				continue;
			}
			assertThat(returned(m)).as(m.getName()).doesNotContainAnyElementsOf(released);
		}
		Method review = endpoints(QuizAttemptController.class).stream().filter((m) -> m.getName().equals(RELEASED_ENDPOINT)).findFirst().orElseThrow();
		assertThat(returned(review)).as("review returns released types").containsAnyElementsOf(released);
		for (Class<?> c : returned(review)) {
			if (c.getName().startsWith("com.nemaz")) {
				assertThat(inModels(c, QuizReleasedModels.class) || inModels(c, QuizPaperModels.class) || sharedEnum(c))
					.as("review may use released and paper types only, not the staff's: " + c.getName()).isTrue();
			}
		}
		for (Method m : endpoints(QuizController.class)) {
			assertThat(returned(m)).as("staff endpoint " + m.getName() + " must not use the student's released types").doesNotContainAnyElementsOf(released);
		}
	}

	@Test
	void theStaffTypesWithKeysAreNotReachableFromTheStudentController() {
		Set<Class<?>> staffOnly = new LinkedHashSet<>();
		for (Class<?> c : QuizModels.class.getDeclaredClasses()) {
			if (c.isRecord()) {
				staffOnly.add(c);
			}
		}
		for (Method m : endpoints(QuizAttemptController.class)) {
			Set<Class<?>> reached = returned(m);
			for (Class<?> c : reached) {
				assertThat(staffOnly).as(m.getName() + " reaches the staff type " + c.getName()).doesNotContain(c);
			}
		}
	}

	// --- the exam door (M42) --------------------------------------------------------------------------------------------------

	@Test
	void theStudentExamControllerReturnsOnlyPaperRecords() {
		assertThat(endpoints(ExamAttemptController.class).stream().map(Method::getName).toList())
			.containsExactlyInAnyOrder("list", "start", "page", "save", "submit", "signals");
		List<String> problems = new ArrayList<>();
		Set<Class<?>> seen = new LinkedHashSet<>();
		for (Method m : endpoints(ExamAttemptController.class)) {
			for (Class<?> c : returned(m)) {
				if (!c.getName().startsWith("com.nemaz")) {
					continue;
				}
				seen.add(c);
				if (!inModels(c, QuizPaperModels.class) && !inModels(c, ExamPaperModels.class) && !sharedEnum(c)
						&& !c.getName().startsWith("com.nemaz.school.common")) {
					problems.add(m.getName() + " returns " + c.getName() + ", which is not a paper record");
				}
				for (String p : propertiesOf(c)) {
					if (forbidden(p)) {
						problems.add(m.getName() + ": " + c.getSimpleName() + "." + p + " looks like part of an answer key");
					}
				}
				if (c.isRecord()) {
					for (RecordComponent rc : c.getRecordComponents()) {
						if (opaque(rc.getGenericType())) {
							problems.add(m.getName() + ": " + c.getSimpleName() + "." + rc.getName() + " is an opaque type, in which a key could hide");
						}
					}
				}
			}
		}
		assertThat(seen).contains(ExamPaperModels.ExamPage.class, ExamPaperModels.ExamSession.class, QuizPaperModels.PaperQuestion.class);
		assertThat(problems).isEmpty();
	}

	@Test
	void everyTypeOfExamPaperModelsIsFreeOfKeys() {
		List<String> problems = new ArrayList<>();
		for (Class<?> c : ExamPaperModels.class.getDeclaredClasses()) {
			for (String p : propertiesOf(c)) {
				if (forbidden(p)) {
					problems.add(c.getSimpleName() + "." + p);
				}
			}
			if (c.isRecord()) {
				for (RecordComponent rc : c.getRecordComponents()) {
					if (opaque(rc.getGenericType())) {
						problems.add(c.getSimpleName() + "." + rc.getName() + " (opaque)");
					}
				}
			}
		}
		assertThat(problems).isEmpty();
	}

	@Test
	void theExamStudentsPathNeverNamesTheKeyAVerdictOrAGradeNorAStaffClass() throws IOException {
		String controller = code("api/ExamAttemptController.java");
		assertThat(controller).doesNotContain("KeyedQueries").doesNotContain("QuizAnswerKey").doesNotContain("QuizModels")
			.doesNotContain("BankModels").doesNotContain("ExamModels").doesNotContain("QuizGrader");
		for (String file : List.of("application/ExamAttemptService.java", "application/ExamPaperModels.java", "application/ExamSittings.java",
				"application/QuizAnswerWriter.java")) {
			String text = code(file);
			assertThat(KEY_COLUMNS.matcher(text).find()).as(file + " must not name the key, a verdict or a grade").isFalse();
			assertThat(text).as(file).doesNotContain("KeyedQueries").doesNotContain("QuizAnswerKey").doesNotContain("QuizGrader.grade")
				.doesNotContain("BankModels").doesNotContain("bank_questions");
		}
	}

	/** The guardian's view of a child's exams (M42 follow-up): facts and two flags, built from {@link ExamFamilyModels} only. */
	@Test
	void theGuardianExamControllerReturnsOnlyFamilyRecordsWithNothingThatCouldCarryAKey() {
		assertThat(endpoints(ExamFamilyController.class).stream().map(Method::getName).toList()).containsExactly("list");
		List<String> problems = new ArrayList<>();
		Set<Class<?>> seen = new LinkedHashSet<>();
		for (Method m : endpoints(ExamFamilyController.class)) {
			for (Class<?> c : returned(m)) {
				if (!c.getName().startsWith("com.nemaz")) {
					continue;
				}
				seen.add(c);
				if (!inModels(c, ExamFamilyModels.class) && !c.getName().equals("com.nemaz.school.grading.application.ExamPaperModels$ExamState")
						&& !c.getName().startsWith("com.nemaz.school.common")) {
					problems.add(m.getName() + " returns " + c.getName() + ", which is not a family exam record");
				}
				for (String p : propertiesOf(c)) {
					if (forbidden(p) || p.matches("(?i).*(accesscode|devicekey|signal|extratime|accommodation|score|points|network|question|answer).*")) {
						problems.add(m.getName() + ": " + c.getSimpleName() + "." + p + " must not be part of a guardian's exam list");
					}
				}
				if (c.isRecord()) {
					for (RecordComponent rc : c.getRecordComponents()) {
						if (opaque(rc.getGenericType())) {
							problems.add(m.getName() + ": " + c.getSimpleName() + "." + rc.getName() + " is an opaque type");
						}
					}
				}
			}
		}
		assertThat(seen).contains(ExamFamilyModels.FamilyExamCard.class);
		assertThat(problems).isEmpty();
	}

	@Test
	void theGuardianExamPathNeverNamesTheKeyAVerdictAGradeOrAStaffClass() throws IOException {
		assertThat(code("api/ExamFamilyController.java")).doesNotContain("KeyedQueries").doesNotContain("QuizModels").doesNotContain("ExamModels")
			.doesNotContain("BankModels").doesNotContain("QuizGrader");
		for (String file : List.of("application/ExamFamilyViews.java", "application/ExamFamilyModels.java")) {
			String text = code(file);
			assertThat(KEY_COLUMNS.matcher(text).find()).as(file + " must not name the key, a verdict or a grade").isFalse();
			assertThat(text).as(file).doesNotContain("KeyedQueries").doesNotContain("QuizAnswerKey").doesNotContain("QuizGrader.grade")
				.doesNotContain("BankModels").doesNotContain("bank_questions").doesNotContain("quiz_questions").doesNotContain("quiz_attempt_answers")
				.doesNotContain("quiz_attempt_events").doesNotContain("exam_accommodations").doesNotContain("access_code_hash").doesNotContain("device");
		}
	}

	/** The guardian's reminder (follow-up 2) says a title and a time: it reads no question, key, answer, bank, code, device, signal or mark. */
	@Test
	void theGuardianReminderReadsNothingButTheExamsTitleAndTime() throws IOException {
		String text = code("application/ExamReminders.java");
		assertThat(KEY_COLUMNS.matcher(text).find()).as("ExamReminders must not name the key, a verdict or a grade").isFalse();
		assertThat(text).doesNotContain("KeyedQueries").doesNotContain("QuizAnswerKey").doesNotContain("BankModels").doesNotContain("bank_questions")
			.doesNotContain("quiz_questions").doesNotContain("quiz_attempt_answers").doesNotContain("quiz_attempt_events").doesNotContain("exam_accommodations")
			.doesNotContain("access_code_hash").doesNotContain("ip_allowlist").doesNotContain("device").doesNotContain("assessment_results");
	}

	/** Signals are evidence for a conversation, never a penalty: nothing that gives points or marks reads them. */
	@Test
	void noScoringClassReadsTheIntegritySignals() throws IOException {
		for (String file : List.of("application/QuizAttemptFinalizer.java", "application/QuizGrader.java", "application/QuizAttemptGrading.java",
				"application/ResultService.java", "application/PeriodGradeService.java", "application/PeriodResultService.java")) {
			assertThat(code(file)).as(file).doesNotContain("quiz_attempt_events").doesNotContain("ExamSittings").doesNotContain("SignalType");
		}
	}

	/** Bank tables are read by the bank classes, the composer and data governance only. */
	@Test
	void bankQuestionsAreReadByTheBankClassesOnly() throws IOException {
		List<String> readers = new ArrayList<>();
		try (Stream<Path> files = Files.walk(Path.of(BASE))) {
			for (Path p : files.filter((f) -> f.toString().endsWith(".java")).toList()) {
				String text = Files.readString(p).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
				if (Pattern.compile("(from|into|update|join)\\s+bank_questions").matcher(text).find()) {
					readers.add(p.getFileName().toString());
				}
			}
		}
		assertThat(readers).containsExactlyInAnyOrder("BankKeyedQueries.java", "QuestionBankService.java", "ExamComposer.java", "BankQuestionTargetPolicy.java",
				"BankTags.java", "GradingDataSubject.java");
	}

	// --- the sources ------------------------------------------------------------------------------------------------------------

	private static String code(String file) throws IOException {
		String text = Files.readString(Path.of(BASE + file));
		return text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
	}

	private static final Pattern KEY_COLUMNS = Pattern.compile("(?i)correct_answer|explanation|is_correct|points_awarded|feedback|graded_by");

	@Test
	void onlyTheKeyedQueriesReadTheKeyAndTheExplanation() throws IOException {
		List<String> readers = new ArrayList<>();
		Map<String, Pattern> tokens = new LinkedHashMap<>();
		tokens.put("correct_answer", Pattern.compile("(?i)correct_answer"));
		tokens.put("explanation", Pattern.compile("(?i)\\bexplanation\\b"));
		try (Stream<Path> files = Files.walk(Path.of(BASE))) {
			for (Path p : files.filter((f) -> f.toString().endsWith(".java")).toList()) {
				String text = Files.readString(p).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
				boolean touches = tokens.values().stream().anyMatch((t) -> t.matcher(text).find());
				if (touches) {
					readers.add(p.getFileName().toString());
				}
			}
		}
		// the keyed queries read both; the authoring service writes them; the staff models, the released models, the staff attempt view and the
		// review carry them in their records (the review only after its gates, see the test below); no other class names either
		// M42 adds the bank's own staff classes: its keyed queries, its service, the staff records, the CSV reader and the composer (which copies)
		assertThat(readers).as("classes of the grading module that name the key or the explanation").containsExactlyInAnyOrder("QuizKeyedQueries.java",
				"QuizAuthoringService.java", "QuizModels.java", "QuizReleasedModels.java", "QuizReviewService.java", "QuizAttemptGrading.java",
				"BankKeyedQueries.java", "QuestionBankService.java", "BankModels.java", "BankImport.java", "ExamComposer.java");
	}

	@Test
	void theClassesOnAStudentsPathNeverNameTheKeyAVerdictOrAGrade() throws IOException {
		String controller = code("api/QuizAttemptController.java");
		assertThat(controller).doesNotContain("QuizKeyedQueries").doesNotContain("QuizAnswerKey").doesNotContain("QuizModels").doesNotContain("QuizGrader");
		for (String file : List.of("application/QuizPaperQueries.java", "application/QuizAttemptService.java", "application/QuizPaperModels.java")) {
			String text = code(file);
			assertThat(KEY_COLUMNS.matcher(text).find()).as(file + " must not name the key, a verdict or a grade").isFalse();
			assertThat(text).as(file).doesNotContain("QuizKeyedQueries").doesNotContain("QuizAnswerKey").doesNotContain("QuizGrader.grade");
		}
		assertThat(code("application/QuizAttemptService.java")).doesNotContain("QuizModels.QuizAnswerKey").doesNotContain("keyed");
	}

	@Test
	void theReviewReadsNoKeyBeforeItsGatesHold() throws IOException {
		String review = code("application/QuizReviewService.java");
		int gate = review.indexOf("answersReleased(");
		int firstKeyRead = review.indexOf("this.keyed.");
		assertThat(gate).isPositive();
		assertThat(firstKeyRead).as("the release gate comes before the first read of a key").isGreaterThan(gate);
		assertThat(review).contains("familyStudent(").contains("a.status = 'PUBLISHED'");
	}

}
