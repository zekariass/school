package com.nemaz.school.curriculum.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.curriculum.ObjectiveRef;
import com.nemaz.school.curriculum.application.CurriculumModels.VersionView;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Requests and answers of a school's curriculum adoption, mapping and mastery (M16b). */
public final class SchoolModels {

	private SchoolModels() {
	}

	// ---- adoption --------------------------------------------------------------------------------------------------

	@Schema(name = "CurriculumAdoption", description = "A curriculum version the school follows (or followed): current is true while today (the school's date) lies in the period")
	public record AdoptionView(@NotNull UUID id, @NotNull VersionView version, @NotNull LocalDate adoptedFrom, LocalDate adoptedTo,
			@NotNull boolean current) {
	}

	@Schema(name = "AdoptCurriculumVersionRequest")
	public record AdoptRequest(@NotNull UUID versionId,
			@Schema(description = "Default: today, in the school's time zone") LocalDate adoptedFrom) {
	}

	@Schema(name = "EndCurriculumAdoptionRequest")
	public record EndAdoptionRequest(@Schema(description = "The last day the school follows the version; default today, in the school's time zone")
	LocalDate adoptedTo) {
	}

	@Schema(name = "CurriculumEducationSystemChoice", description = "An education system the school may follow; selected is true for the one the school has chosen")
	public record SystemChoice(@NotNull UUID id, @NotNull String code, @NotNull String name, String countryCode, @NotNull boolean selected) {
	}

	@Schema(name = "SetSchoolEducationSystemRequest", description = "educationSystemId absent: the school follows no system of its own (an international one or one of its country is offered)")
	public record SetSystemRequest(UUID educationSystemId) {
	}

	// ---- mapping ---------------------------------------------------------------------------------------------------

	@Schema(name = "CurriculumGradeLevelMapping")
	public record GradeLevelMapping(@NotNull UUID id, @NotNull String name, String code, @NotNull int sequence, UUID academicLevelId,
			UUID versionId, String levelCode, Map<String, String> levelName) {
	}

	@Schema(name = "CurriculumSubjectMapping")
	public record SubjectMapping(@NotNull UUID id, @NotNull String name, String code, UUID curriculumSubjectId, UUID versionId,
			String curriculumSubjectCode, Map<String, String> curriculumSubjectName) {
	}

	@Schema(name = "CurriculumMappings", description = "The school's grades and subjects with the curriculum level and subject each one is mapped to")
	public record Mappings(@NotNull List<GradeLevelMapping> gradeLevels, @NotNull List<SubjectMapping> subjects) {
	}

	@Schema(name = "SetGradeLevelMappingRequest", description = "academicLevelId absent: remove the mapping")
	public record SetGradeLevel(UUID academicLevelId) {
	}

	@Schema(name = "SetSubjectMappingRequest", description = "curriculumSubjectId absent: remove the mapping")
	public record SetSubject(UUID curriculumSubjectId) {
	}

	// ---- mastery and evidence --------------------------------------------------------------------------------------

	@Schema(name = "RecordMasteryRequest", description = """
			A teacher's decision: where the student stands on an objective. The basis note is the teacher's reason (at most 500 \
			characters); it is read by staff only""")
	public record RecordMastery(@NotNull UUID studentId, @NotNull UUID objectiveId,
			@NotNull @Pattern(regexp = "^(NOT_STARTED|EMERGING|DEVELOPING|PROFICIENT|MASTERED)$") @Schema(allowableValues = { "NOT_STARTED",
					"EMERGING", "DEVELOPING", "PROFICIENT", "MASTERED" }) String level,
			@Size(max = 500) String basisNote) {
	}

	@Schema(name = "CurriculumProgressAvailability", description = """
			Whether the child's school shows curriculum progress: true while the school has the curriculum feature on. Only that \
			on/off fact, nothing about the child's levels""")
	public record ProgressAvailability(@NotNull boolean progressAvailable) {
	}

	@Schema(name = "CurriculumMastery", description = """
			The student's current level on an objective (the newest decision). basisNote and decidedBy are given to staff only; a \
			student and a guardian see the level and the date""")
	public record MasteryView(@NotNull UUID id, @NotNull ObjectiveRef objective, @NotNull String level, @NotNull Instant decidedAt,
			String basisNote, UUID decidedBy) {
	}

	@Schema(name = "CurriculumEvidence", description = "A result, a quiz attempt or a portfolio item that touched an objective. Evidence is not mastery")
	public record EvidenceView(@NotNull UUID id, @NotNull ObjectiveRef objective,
			@NotNull @Schema(allowableValues = { "ASSESSMENT_RESULT", "QUIZ_ATTEMPT", "PORTFOLIO_ITEM" }) String source,
			@NotNull UUID sourceId, @Schema(description = "0 to 1; absent when the source has no score") BigDecimal scoreNormalized,
			@NotNull Instant observedAt) {
	}

}
