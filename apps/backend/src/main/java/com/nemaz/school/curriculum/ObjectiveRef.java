package com.nemaz.school.curriculum;

import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * A learning objective with the place it has in the curriculum, for pickers and for the tags other modules show. Labels are
 * maps from a language code to the text (the client picks the language).
 */
@Schema(name = "CurriculumObjective")
public record ObjectiveRef(@NotNull UUID id, @NotNull UUID versionId, @NotNull UUID topicId, @NotNull UUID subjectId,
		@NotNull UUID levelId, String code, @NotNull Map<String, String> description,
		@NotNull @Schema(allowableValues = { "OBJECTIVE", "COMPETENCY", "STANDARD" }) String objectiveType,
		String standardReference, @NotNull Map<String, String> topicTitle) {
}
