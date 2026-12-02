package com.nemaz.school.curriculum.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Requests and answers of the platform's curriculum editor and import (M16b). Labels are maps from a language code to the text; a
 * language must exist in the platform's languages (data, not a list in code). In an update every field left out is unchanged.
 */
public final class EditorModels {

	private EditorModels() {
	}

	// ---- education systems -----------------------------------------------------------------------------------------

	@Schema(name = "CurriculumEducationSystemDetail")
	public record SystemDetail(@NotNull UUID id, @NotNull String code, @NotNull String name, String description, String countryCode,
			@NotNull boolean active, @NotNull long versionCount, @NotNull int rowVersion) {
	}

	@Schema(name = "CreateCurriculumEducationSystemRequest")
	public record CreateSystem(@NotBlank @Pattern(regexp = "^[A-Z0-9_]{2,40}$") String code, @NotBlank @Size(max = 200) String name,
			@Size(max = 2000) String description,
			@Schema(description = "ISO 3166-1 alpha-2 of the country the system belongs to; absent for an international system (IGCSE, IB)")
			@Pattern(regexp = "^[A-Z]{2}$") String countryCode) {
	}

	@Schema(name = "UpdateCurriculumEducationSystemRequest", description = "The code and the country cannot change: make a new system")
	public record UpdateSystem(@Size(min = 1, max = 200) String name, @Size(max = 2000) String description, Boolean active,
			Integer expectedVersion) {
	}

	// ---- versions --------------------------------------------------------------------------------------------------

	@Schema(name = "CreateCurriculumVersionRequest")
	public record CreateVersion(@NotNull UUID educationSystemId, @NotBlank @Size(max = 200) String name,
			@NotBlank @Size(max = 60) String versionLabel, @NotNull LocalDate effectiveFrom, LocalDate effectiveTo,
			@Size(max = 500) String source, @Size(max = 300) String owner, @Size(max = 300) String license) {
	}

	@Schema(name = "CloneCurriculumVersionRequest", description = "A new DRAFT with a copy of every level, subject, topic and objective")
	public record CloneVersion(@NotBlank @Size(max = 60) String versionLabel, @Size(max = 200) String name, @NotNull LocalDate effectiveFrom,
			LocalDate effectiveTo) {
	}

	@Schema(name = "UpdateCurriculumVersionRequest", description = """
			A DRAFT may change every field; an ACTIVE version only name, source, owner, licence and effectiveTo (its content and its \
			label and start date are fixed: make a new version); a RETIRED one nothing. openEnded=true removes the end date""")
	public record UpdateVersion(@Size(min = 1, max = 200) String name, @Size(min = 1, max = 60) String versionLabel, LocalDate effectiveFrom,
			LocalDate effectiveTo, Boolean openEnded, @Size(max = 500) String source, @Size(max = 300) String owner,
			@Size(max = 300) String license, Integer expectedVersion) {
	}

	@Schema(name = "RetireCurriculumVersionRequest")
	public record RetireVersion(@Schema(description = "The last day the version counts as in force; default today (UTC), never before its start")
	LocalDate effectiveTo) {
	}

	// ---- content (DRAFT versions only) -----------------------------------------------------------------------------

	@Schema(name = "CreateCurriculumLevelRequest")
	public record CreateLevel(@NotBlank @Pattern(regexp = "^[A-Za-z0-9._-]{1,40}$") String code, @NotEmpty Map<String, String> name,
			@NotNull Integer sequence, Integer typicalAgeMin, Integer typicalAgeMax) {
	}

	@Schema(name = "UpdateCurriculumLevelRequest", description = "The code cannot change. clearAges=true removes both ages")
	public record UpdateLevel(Map<String, String> name, Integer sequence, Integer typicalAgeMin, Integer typicalAgeMax, Boolean clearAges) {
	}

	@Schema(name = "CreateCurriculumSubjectRequest")
	public record CreateSubject(@NotBlank @Pattern(regexp = "^[A-Za-z0-9._-]{1,40}$") String code, @NotEmpty Map<String, String> name) {
	}

	@Schema(name = "UpdateCurriculumSubjectRequest", description = "The code cannot change")
	public record UpdateSubject(Map<String, String> name) {
	}

	@Schema(name = "CreateCurriculumTopicRequest", description = "A topic of a subject at a level, optionally under a parent topic of the same subject and level")
	public record CreateTopic(@NotNull UUID subjectId, @NotNull UUID levelId, UUID parentTopicId,
			@Pattern(regexp = "^[A-Za-z0-9._-]{1,60}$") String code, @NotEmpty Map<String, String> title, @NotNull Integer sequence) {
	}

	@Schema(name = "UpdateCurriculumTopicRequest", description = "Subject, level and parent cannot change: delete and add the topic again")
	public record UpdateTopic(@Pattern(regexp = "^[A-Za-z0-9._-]{1,60}$") String code, Map<String, String> title, Integer sequence) {
	}

	@Schema(name = "CreateCurriculumObjectiveRequest")
	public record CreateObjective(@NotNull UUID topicId, @Pattern(regexp = "^[A-Za-z0-9._-]{1,60}$") String code,
			@NotEmpty Map<String, String> description,
			@Schema(allowableValues = { "OBJECTIVE", "COMPETENCY", "STANDARD" }) @Pattern(regexp = "^(OBJECTIVE|COMPETENCY|STANDARD)$") String objectiveType,
			@Size(max = 200) String standardReference, @NotNull Integer sequence) {
	}

	@Schema(name = "UpdateCurriculumObjectiveRequest", description = "The topic cannot change")
	public record UpdateObjective(@Pattern(regexp = "^[A-Za-z0-9._-]{1,60}$") String code, Map<String, String> description,
			@Pattern(regexp = "^(OBJECTIVE|COMPETENCY|STANDARD)$") String objectiveType, @Size(max = 200) String standardReference,
			Integer sequence) {
	}

	@Schema(name = "CurriculumContentCreated")
	public record Created(@NotNull UUID id) {
	}

	// ---- import ----------------------------------------------------------------------------------------------------

	@Schema(name = "CurriculumImportProblem", description = "What is wrong with one row (line 1 is the header, 0 the file); the message is in the reader's language")
	public record ImportProblem(@NotNull int line, String column, @NotNull String code, @NotNull String message) {
	}

	@Schema(name = "CurriculumImportTally")
	public record ImportTally(@NotNull int created, @NotNull int updated, @NotNull int unchanged) {
	}

	@Schema(name = "CurriculumImportReport", description = """
			The result of a dry run or a commit. committed is true only for a commit without a single problem: one problem and nothing \
			is written. At most 200 problems are listed (problemCount has the total)""")
	public record ImportReport(@NotNull boolean dryRun, @NotNull boolean committed, @NotNull String fileSha256, @NotNull int rowCount,
			@NotNull ImportTally levels, @NotNull ImportTally subjects, @NotNull ImportTally topics, @NotNull ImportTally objectives,
			@NotNull int problemCount, @NotNull List<ImportProblem> problems) {
	}

	@Schema(name = "CurriculumImportRun", description = "A committed import: the file's hash, never the file")
	public record ImportRun(@NotNull UUID id, @NotNull java.time.Instant importedAt, UUID importedBy, @NotNull String fileSha256,
			@NotNull int rowCount, @NotNull Map<String, ImportTally> counts) {
	}

}
