package com.nemaz.school.curriculum;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** One objective a target is tagged with. Who tagged it is not part of the answer (an actor id is not for every reader). */
@Schema(name = "CurriculumObjectiveTag")
public record ObjectiveTag(@NotNull ObjectiveRef objective, @NotNull Instant taggedAt) {
}
