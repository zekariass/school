package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizPaperModels.PaperOption;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Question banks (M42): the enumerations, the requests and what <b>staff</b> read. <b>Nothing of this class is ever returned to a
 * student or a guardian</b>: {@link BankQuestionDetail} carries a solution. Lists and the answers to a create carry none, so a
 * stored idempotent response never holds one.
 */
public final class BankModels {

	private BankModels() {
	}

	@Schema(name = "QuestionBankVisibility", description = "PRIVATE (the owner), SUBJECT_TEAM (the teachers of the bank's subject) or SCHOOL (all teachers). Never students or guardians, never another school")
	public enum Visibility {

		PRIVATE, SUBJECT_TEAM, SCHOOL

	}

	@Schema(name = "QuestionBankStatus")
	public enum BankStatus {

		ACTIVE, ARCHIVED

	}

	@Schema(name = "BankQuestionStatus", description = "DRAFT (being written or changed), APPROVED (may be used in quizzes and exams) or RETIRED")
	public enum QuestionStatus {

		DRAFT, APPROVED, RETIRED

	}

	@Schema(name = "QuestionBankRequest", description = "A new bank, owned by the caller. SUBJECT_TEAM needs subjectId. A platform bank has no subject, grade or visibility; "
			+ "it may name the country and/or education system it is meant for (schools elsewhere do not see it), and a school's bank ignores both")
	public record BankRequest(@NotBlank(message = "validation.required") @Size(max = 200, message = "validation.tooLong") String name, UUID subjectId,
			UUID gradeLevelId, Visibility visibility, @Pattern(regexp = "^[A-Z]{2}$", message = "validation.invalid") String countryCode, UUID educationSystemId) {
	}

	@Schema(name = "QuestionBankUpdateRequest", description = "Absent fields stay. Only a platform bank takes a country or education system "
			+ "(clearCountry / clearEducationSystem make it open to every school again)")
	public record BankUpdateRequest(@Size(max = 200, message = "validation.tooLong") String name, Visibility visibility, BankStatus status,
			@Pattern(regexp = "^[A-Z]{2}$", message = "validation.invalid") String countryCode, UUID educationSystemId, Boolean clearCountry,
			Boolean clearEducationSystem) {
	}

	@Schema(name = "QuestionBankEducationSystem", description = "An active education system a platform bank may be meant for (countryCode null = international)")
	public record EducationSystemChoice(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name, String countryCode) {
	}

	@Schema(name = "QuestionBankCopyRequest")
	public record BankCopyRequest(@Size(max = 200, message = "validation.tooLong") String name) {
	}

	@Schema(name = "QuestionBank", description = "A bank as the caller may use it. platform: a read-only bank curated by the platform")
	public record Bank(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean platform,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name, UUID subjectId, UUID gradeLevelId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Visibility visibility,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BankStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean owned,
			@Schema(description = "The caller may add and approve questions", requiredMode = Schema.RequiredMode.REQUIRED) boolean canContribute,
			@Schema(description = "The caller may rename, share or archive the bank", requiredMode = Schema.RequiredMode.REQUIRED) boolean canManage,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int approvedCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
			@Schema(description = "A platform bank: the country it is meant for (null = every country)") String countryCode,
			@Schema(description = "A platform bank: the education system it is meant for (null = every system)") UUID educationSystemId) {
	}

	@Schema(name = "BankQuestionRequest", description = """
			A question, with the shapes of a quiz question (options, targets, key, points). difficulty 1 to 5; language is a language \
			code of the platform.""")
	public record QuestionRequest(@NotNull(message = "validation.required") QuestionType type,
			@NotBlank(message = "validation.required") @Size(max = 4000, message = "validation.tooLong") String prompt,
			@Size(max = 10) List<@Valid PaperOption> options, @Size(max = 10) List<@Valid PaperOption> targets, @Valid QuizAnswerKey key,
			@NotNull(message = "validation.required") @DecimalMin("0.01") @DecimalMax("1000") @Digits(integer = 4, fraction = 2) BigDecimal points,
			@Size(max = 4000, message = "validation.tooLong") String explanation, @Min(1) @Max(5) Integer difficulty,
			@Size(max = 20, message = "validation.tooLong") String language) {
		@Override
		public String toString() {
			return "QuestionRequest[redacted]";
		}
	}

	@Schema(name = "BankQuestionUpdateRequest", description = "The whole question as it should be. expectedVersion is the questionVersion that was read. The change makes a new version, which is a DRAFT until approved")
	public record QuestionUpdateRequest(@NotNull(message = "validation.required") Integer expectedVersion,
			@NotNull(message = "validation.required") @Valid QuestionRequest question) {
		@Override
		public String toString() {
			return "QuestionUpdateRequest[redacted]";
		}
	}

	@Schema(name = "BankQuestionRef", description = "A question that was written: its id, version and status (never its content)")
	public record QuestionRef(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionVersion,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuestionStatus status) {
	}

	@Schema(name = "BankQuestionSummary", description = "A question in the list of a bank, without options or solution")
	public record QuestionSummary(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuestionType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String prompt, Integer difficulty, String language,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal points,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuestionStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionVersion,
			@Schema(description = "The caller may change or retire this question", requiredMode = Schema.RequiredMode.REQUIRED) boolean canEdit,
			@Schema(description = "The caller may approve this version", requiredMode = Schema.RequiredMode.REQUIRED) boolean canApprove) {
		@Override
		public String toString() {
			return "QuestionSummary[redacted]";
		}
	}

	@Schema(name = "BankQuestionDetail", description = "A question with its options and solution. STAFF ONLY")
	public record QuestionDetail(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID bankId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuestionType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String prompt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> options,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> targets, QuizAnswerKey key,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal points, String explanation, Integer difficulty, String language,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuestionStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionVersion,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canEdit,
			@Schema(description = "The caller may approve this version", requiredMode = Schema.RequiredMode.REQUIRED) boolean canApprove) {
		@Override
		public String toString() {
			return "QuestionDetail[redacted]";
		}
	}

	@Schema(name = "BankApproveItem")
	public record ApproveItem(@NotNull(message = "validation.required") UUID questionId, @NotNull(message = "validation.required") Integer expectedVersion) {
	}

	@Schema(name = "BankApproveRequest", description = "Approves questions, each at the version that was read")
	public record ApproveRequest(@NotEmpty(message = "validation.required") @Size(max = 100) List<@Valid @NotNull ApproveItem> questions) {
	}

	@Schema(name = "BankApproved")
	public record Approved(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int approved) {
	}

	@Schema(name = "BankImportRequest", description = """
			Questions as CSV text with a header line: type, prompt, options, targets, answer, points, difficulty, language, explanation \
			(type and prompt required). Lists are separated by |. answer: SINGLE_CHOICE the number of the right option (1 is the first); \
			MULTI_CHOICE numbers separated by |; TRUE_FALSE true or false; SHORT_TEXT the accepted texts; NUMERIC a number, optionally \
			~tolerance; MATCHING for each option the number of its target; ORDERING the numbers in the right order, or empty when the \
			options are already written in it; ESSAY empty. At most 500 questions. Imported questions are DRAFT. All or nothing.""")
	public record ImportRequest(@NotBlank(message = "validation.required") @Size(max = 200_000, message = "validation.tooLong") String csv) {
		@Override
		public String toString() {
			return "ImportRequest[redacted]";
		}
	}

	@Schema(name = "BankImportProblem", description = "A problem of one line, as a code (never the text of the cell)")
	public record ImportProblem(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int line,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code) {
	}

	@Schema(name = "BankImportResult", description = "imported is 0 when there is any problem")
	public record ImportResult(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int imported,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ImportProblem> problems) {
	}

	@Schema(name = "ExamQuestionDraw", description = "count approved questions drawn at random from one bank, optionally only of some difficulties, types, a language or a learning objective")
	public record Draw(@NotNull(message = "validation.required") UUID bankId, @NotNull(message = "validation.required") @Min(1) @Max(100) Integer count,
			@Size(max = 5) List<@NotNull @Min(1) @Max(5) Integer> difficulties, @Size(max = 8) List<@NotNull QuestionType> types,
			@Size(max = 20) String language, UUID objectiveId,
			@DecimalMin("0.01") @DecimalMax("1000") @Digits(integer = 4, fraction = 2) BigDecimal points) {
	}

	@Schema(name = "ExamComposeRequest", description = """
			Copies bank questions into a DRAFT quiz: the picked ones, then the draws. The copy keeps the question's id and version, so a \
			later change of the bank never changes the quiz. A question already in the quiz is skipped. The same seed over the same banks \
			draws the same questions.""")
	public record ComposeRequest(@Size(max = 100) List<@NotNull UUID> questionIds, @Size(max = 20) List<@Valid @NotNull Draw> draws, Integer seed) {
	}

	@Schema(name = "ExamComposeResult", description = "What was added (read the questions through the quiz). seed repeats the draw")
	public record ComposeResult(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID quizId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int added,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int skipped,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int seed,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal totalPoints) {
	}

}
