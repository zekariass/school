package com.nemaz.school.lessonplans.domain;

import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One section of a lesson-plan template, in the template's order.
 *
 * @param key the stable name the content is stored under
 * @param type what the section holds
 * @param required must be filled in before the plan can be submitted
 * @param maxLength most characters of the text, or of one activity's description
 * @param label the section's heading by language code
 */
@Schema(name = "LessonPlanTemplateField")
public record TemplateField(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String key,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) FieldType type,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean required,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int maxLength,
		@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> label) {

	public enum FieldType {

		/** One short line. */
		TEXT,
		/** Paragraphs. */
		LONG_TEXT,
		/** Rows of an activity and the minutes it takes. */
		ACTIVITIES

	}

}
