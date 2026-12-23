package com.nemaz.school.curriculum.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Answers of the curriculum read endpoints. Curriculum content is reference data, not personal data: labels are maps from a
 * language code to the text, and the client picks the language.
 */
public final class CurriculumModels {

	private CurriculumModels() {
	}

	@Schema(name = "CurriculumEducationSystem")
	public record EducationSystemView(@NotNull UUID id, @NotNull String code, @NotNull String name,
			@Schema(description = "ISO 3166-1 alpha-2; absent for an international system") String countryCode) {
	}

	@Schema(name = "CurriculumVersion")
	public record VersionView(@NotNull UUID id, @NotNull EducationSystemView educationSystem, @NotNull String name,
			@NotNull String versionLabel, @NotNull LocalDate effectiveFrom, LocalDate effectiveTo,
			@NotNull @Schema(allowableValues = { "DRAFT", "ACTIVE", "RETIRED" }) String status,
			@NotNull @Schema(description = "ACTIVE and in force today (the school's date): only these accept new tags") boolean effectiveToday) {
	}

	@Schema(name = "CurriculumLevel")
	public record LevelView(@NotNull UUID id, @NotNull String code, @NotNull Map<String, String> name, @NotNull int sequence,
			Integer typicalAgeMin, Integer typicalAgeMax) {
	}

	@Schema(name = "CurriculumSubject")
	public record SubjectView(@NotNull UUID id, @NotNull String code, @NotNull Map<String, String> name) {
	}

	@Schema(name = "CurriculumTopic")
	public record TopicView(@NotNull UUID id, @NotNull UUID subjectId, @NotNull UUID levelId, UUID parentTopicId, String code,
			@NotNull Map<String, String> title, @NotNull int sequence,
			@NotNull @Schema(description = "Has child topics (browse them with parentTopicId)") boolean hasChildren,
			@NotNull @Schema(description = "Objectives directly under this topic") long objectiveCount) {
	}

	@Schema(name = "CurriculumCapabilities", description = """
			What the signed-in person may do with the curriculum of a school: enabled is false while the school has the feature off \
			(then nothing else is true); canBrowse for school staff and school.curriculum.manage holders""")
	public record Capabilities(@NotNull boolean enabled, @NotNull boolean canBrowse, @NotNull boolean canManage,
			@NotNull @Schema(description = "True when the caller may record mastery for students of at least one class: an active, non-assistant teacher (the list below is not empty)") boolean canRecordMastery,
			@NotNull @Schema(description = "Per active class, the school subjects the caller may record mastery for: all of the class's subjects for a lead or co-teacher, their own for a subject teacher; never an assistant, an administrator, a student or a guardian. Whether the student is in the class and the objective's subject is mapped is still decided per record") List<MasteryScope> masteryScopes) {
	}

	@Schema(name = "CurriculumMasteryScope", description = "A class the caller may record mastery in, and for which of the class's subjects")
	public record MasteryScope(@NotNull UUID classId, @NotNull List<UUID> subjectIds) {
	}

	@Schema(name = "CurriculumPlatformVersion", description = "A version as the platform administrator sees it, whatever its status")
	public record PlatformVersionView(@NotNull UUID id, @NotNull EducationSystemView educationSystem, @NotNull String name,
			@NotNull String versionLabel, @NotNull LocalDate effectiveFrom, LocalDate effectiveTo,
			@NotNull @Schema(allowableValues = { "DRAFT", "ACTIVE", "RETIRED" }) String status, String source, String owner,
			String license, @NotNull long levelCount, @NotNull long subjectCount, @NotNull long topicCount,
			@NotNull long objectiveCount, @NotNull @Schema(description = "Row version, for expectedVersion on an update") int rowVersion,
			Instant activatedAt, Instant retiredAt) {
	}

}
