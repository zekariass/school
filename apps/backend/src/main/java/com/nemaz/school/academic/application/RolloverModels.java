package com.nemaz.school.academic.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** The records of the year-end rollover (U-13): what an administrator asks for, the plan the preview shows and a job's result. */
public final class RolloverModels {

	private RolloverModels() {
	}

	/** Where a group of students goes: PROMOTE to the next grade, REPEAT the same grade, GRADUATE out of the school. */
	public enum MoveKind {

		PROMOTE, REPEAT, GRADUATE

	}

	public enum JobStatus {

		PREVIEWED, COMMITTING, COMPLETED, CANCELLED

	}

	/** What the administrator decided for one source class (everything else follows the defaults). */
	public record ClassOverride(@NotNull UUID sourceClassId,
			@Schema(description = "Leave this class and its students out of the rollover") Boolean skip,
			@Schema(description = "Name of the class the promoted students go to (default: the source name with its grade prefix moved up)") String name,
			@Schema(description = "Promote to this grade level instead of the next one") UUID targetGradeLevelId) {
	}

	public record RolloverOptions(@NotNull @Schema(description = "Students who repeat their grade (user ids)") List<UUID> heldBackStudentIds,
			@NotNull @Schema(description = "Give the next year's class the source class's ACTIVE lead teacher when it has none") boolean copyLeadTeacher,
			@NotNull List<ClassOverride> classOverrides) {

		public RolloverOptions {
			heldBackStudentIds = (heldBackStudentIds != null) ? List.copyOf(heldBackStudentIds) : List.of();
			classOverrides = (classOverrides != null) ? List.copyOf(classOverrides) : List.of();
		}

	}

	/** One group of students of a source class that goes to one place. {@code studentIds} are user ids, in a stable order. */
	public record PlannedMove(@NotNull MoveKind kind, @Schema(description = "Absent for GRADUATE") UUID targetGradeLevelId,
			String targetGradeLevelName, @Schema(description = "Name of the class in the next year; absent for GRADUATE") String targetClassName,
			@Schema(description = "A class of the next year that already exists and will be reused; absent when the rollover creates it") UUID existingClassId,
			@NotNull List<UUID> studentIds) {
	}

	public record SkippedStudent(@NotNull UUID studentId,
			@NotNull @Schema(description = "NOT_ENROLLED (withdrawn, transferred, graduated) or MULTIPLE_CLASSES (in two classes of the year)") String reason) {
	}

	public record PlannedClass(@NotNull UUID sourceClassId, @NotNull String name, UUID gradeLevelId, String gradeLevelName,
			@NotNull @Schema(description = "PLANNED, EMPTY (no student to move) or SKIPPED") String status,
			@Schema(description = "For SKIPPED: CLASS_ARCHIVED, SKIPPED_BY_REQUEST or NO_GRADE_LEVEL") String skipReason,
			@NotNull List<PlannedMove> moves, @NotNull List<SkippedStudent> skippedStudents) {
	}

	public record Conflict(@NotNull @Schema(description = "CLASS_NO_GRADE_LEVEL, MULTIPLE_CLASSES, HELD_BACK_NOT_FOUND, OVERRIDE_UNKNOWN_CLASS") String code,
			UUID classId, UUID studentId) {
	}

	public record PlanTotals(@NotNull int sourceClasses, @NotNull int classesToCreate, @NotNull int classesToReuse,
			@NotNull int promoted, @NotNull int heldBack, @NotNull int graduating, @NotNull int skippedStudents,
			@NotNull int conflicts) {
	}

	public record RolloverPlan(@NotNull List<PlannedClass> classes, @NotNull List<Conflict> conflicts,
			@NotNull PlanTotals totals, @NotNull @Schema(description = "SHA-256 over the planned moves; the commit refuses to run when the data no longer gives it") String fingerprint) {
	}

	/** The answer of the preview: the plan and the job that a commit will carry out. */
	public record RolloverPreview(@NotNull UUID jobId, @NotNull UUID fromYearId, @NotNull UUID toYearId, @NotNull RolloverPlan plan) {
	}

	/** What a commit did, summed over its steps. Equals the plan's totals for a job that ran to the end on unchanged data. */
	public record RolloverResult(@NotNull int classesCreated, @NotNull int classesReused, @NotNull int promoted,
			@NotNull int heldBack, @NotNull int graduated, @NotNull int sourceClassesDone) {
	}

	public record RolloverJobView(@NotNull UUID id, @NotNull UUID fromYearId, @NotNull UUID toYearId, @NotNull JobStatus status,
			@NotNull PlanTotals planned, @NotNull RolloverResult result, @NotNull boolean copyLeadTeacher,
			@NotNull Instant createdAt, Instant startedAt, Instant completedAt,
			@Schema(description = "Why the last attempt stopped (a code), while the job is COMMITTING; commit again to resume") String lastErrorCode) {
	}

}
