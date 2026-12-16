package com.nemaz.school.timetable.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The requests and views of the timetable generator (M38). Names are unique across the OpenAPI document. */
public final class GeneratorModels {

	private GeneratorModels() {
	}

	/** What happens to the lessons already in the draft. */
	public enum ExistingLessons {

		/** Locked lessons stay where they are; every other lesson is removed and generated again. The default. */
		KEEP_LOCKED,
		/** Every lesson stays; only the missing lessons of the requirements are added. */
		KEEP_ALL,
		/** The draft is emptied first (locked lessons too). */
		KEEP_NONE

	}

	public enum JobStatus {

		QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED

	}

	/** Why a lesson could not be placed. */
	public enum UnplacedReason {

		/** The class has more lessons than the week has lesson periods (a lessons, b periods). */
		CLASS_OVERLOADED,
		/** The teacher has more lessons than periods they are available (a lessons, b available periods). */
		TEACHER_OVERLOADED,
		/** No room of the needed type holds the class, or the rooms of that type are full all week (a lessons wanted, b room periods). */
		NO_ROOM,
		/** The subject needs more lessons than days times its daily limit allow (a lessons, b days times limit). */
		MAX_PER_DAY,
		/** The class and the teacher are never free in the same period (a periods the class is free, b periods the teacher is free). */
		NO_COMMON_SLOT,
		/** The class and the teacher are free together but every suitable room is taken then (a such periods). */
		ROOM_BUSY,
		/** Nothing provable: no arrangement was found in the time and steps allowed; a longer limit or another seed may help (a periods where class and teacher are free). */
		NOT_FOUND

	}

	// --- requests ---------------------------------------------------------------------------------

	@Schema(name = "TimetableGenerateRequest", description = """
			Starts the generator on a DRAFT version. existing says what happens to the lessons already there (default KEEP_LOCKED). \
			timeLimitSeconds is the longest the search may run (default and maximum are the server's); seed makes a run repeatable (default: \
			derived from the version, so the same draft and the same data give the same result). weekdays are the working days to fill, \
			1 = Monday (default 1 to 5).""")
	public record GenerateRequest(ExistingLessons existing, @Min(1) @Max(600) Integer timeLimitSeconds, Long seed,
			@Size(min = 1, max = 7) List<@Min(1) @Max(7) Integer> weekdays) {
	}

	@Schema(name = "TimetableLockRequest")
	public record LockRequest(@NotNull(message = "validation.required") Boolean locked) {
	}

	@Schema(name = "TimetableUnavailableSlotRequest", description = "A weekday (1 = Monday) and a bell period number; no period number means the whole day")
	public record SlotRequest(@NotNull(message = "validation.required") @Min(1) @Max(7) Integer weekday, @Min(1) @Max(20) Integer periodNo) {
	}

	@Schema(name = "TimetableAvailabilityRequest", description = "Replaces the periods the teacher cannot teach (an empty list clears them)")
	public record AvailabilityRequest(@NotNull(message = "validation.required") @Size(max = 140) List<@Valid SlotRequest> unavailable) {
	}

	// --- views ------------------------------------------------------------------------------------

	@Schema(name = "TimetableUnavailableSlot")
	public record SlotView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int weekday, Integer periodNo) {
	}

	@Schema(name = "TimetableTeacherAvailability")
	public record AvailabilityView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID teacherId, String displayName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<SlotView> unavailable) {
	}

	@Schema(name = "TimetableGenerationPenalty", description = "The soft-constraint score: every part is the excess over the best possible, so 0 is perfect")
	public record PenaltyView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long total,
			@Schema(description = "Free periods inside a class's day", requiredMode = Schema.RequiredMode.REQUIRED) long classGaps,
			@Schema(description = "Free periods inside a teacher's day", requiredMode = Schema.RequiredMode.REQUIRED) long teacherGaps,
			@Schema(description = "Lessons of a subject beyond an even spread over the days", requiredMode = Schema.RequiredMode.REQUIRED) long spread,
			@Schema(description = "Teachers' days that are uneven", requiredMode = Schema.RequiredMode.REQUIRED) long teacherBalance) {
	}

	@Schema(name = "TimetableUnplacedLessons", description = "Lessons of one class and subject (and teacher) that could not be placed, with the reason")
	public record UnplacedView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, String className,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId, String subjectName, UUID teacherId, String teacherName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int lessons,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UnplacedReason reason,
			@Schema(description = "First number of the reason (see UnplacedReason)", requiredMode = Schema.RequiredMode.REQUIRED) int a,
			@Schema(description = "Second number of the reason", requiredMode = Schema.RequiredMode.REQUIRED) int b) {
	}

	@Schema(name = "TimetableGenerationSummary")
	public record SummaryView(@Schema(description = "Lessons the requirements ask for in the classes taken into account", requiredMode = Schema.RequiredMode.REQUIRED) int requiredLessons,
			@Schema(description = "Lessons kept as they were (locked, or all of them)", requiredMode = Schema.RequiredMode.REQUIRED) int keptLessons,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int placedLessons,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int unplacedLessons,
			@Schema(description = "Double periods that had to become two single lessons", requiredMode = Schema.RequiredMode.REQUIRED) int splitDoubles,
			@Schema(description = "Lessons whose requirement names no usable teacher (no teacher was reserved for them)", requiredMode = Schema.RequiredMode.REQUIRED) int lessonsWithoutTeacher,
			@Schema(description = "Requirements ignored: a class that is not active in the version's year or campus, or a subject the class no longer has", requiredMode = Schema.RequiredMode.REQUIRED) int skippedRequirements,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PenaltyView penalty,
			@Schema(description = "The total penalty before the improvement pass", requiredMode = Schema.RequiredMode.REQUIRED) long initialPenalty,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long elapsedMillis,
			@Schema(description = "The time limit ended the search", requiredMode = Schema.RequiredMode.REQUIRED) boolean timeLimitReached,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long seed,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UnplacedView> unplaced) {
	}

	@Schema(name = "TimetableGenerationJob")
	public record JobView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID versionId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) JobStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ExistingLessons existing,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int timeLimitSeconds,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) long seed,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Integer> weekdays,
			@Schema(description = "load, construct, improve or save while running") String phase,
			@Schema(description = "0 to 100", requiredMode = Schema.RequiredMode.REQUIRED) int progress,
			@Schema(description = "Present when COMPLETED") SummaryView summary,
			@Schema(description = "A code when FAILED: no_lesson_periods, no_requirements, draft_changed, version_not_draft, interrupted, internal") String failureCode,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean cancelRequested, UUID requestedBy,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant queuedAt, Instant startedAt, Instant finishedAt) {
	}

}
