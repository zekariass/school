package com.nemaz.school.lessonplans.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.lessonplans.domain.TemplateField.FieldType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateRulesTest {

	private static final Set<String> LANGUAGES = Set.of("en", "am");

	private static final Map<String, String> LABEL = Map.of("en", "Label");

	private static final List<TemplateField> TEMPLATE = List.of(new TemplateField("goal", FieldType.TEXT, true, 10, LABEL),
			new TemplateField("notes", FieldType.LONG_TEXT, false, 20, LABEL), new TemplateField("steps", FieldType.ACTIVITIES, true, 15, LABEL));

	@Test
	void contentKeepsTheTemplatesOrderDropsEmptySectionsAndCleansText() {
		Map<String, Object> out = TemplateRules.content(TEMPLATE,
				Map.of("steps", List.of(Map.of("description", " Read ")), "notes", "a\r\nb‮", "goal", "   "));
		assertThat(out.keySet()).containsExactly("notes", "steps");
		assertThat(out.get("notes")).isEqualTo("a\nb");
		assertThat(out.get("steps")).isEqualTo(List.of(Map.of("description", "Read")));
		assertThat(TemplateRules.missingRequired(TEMPLATE, out)).containsExactly("goal");
		assertThat(TemplateRules.content(TEMPLATE, null)).isEmpty();
	}

	@Test
	void contentThatDoesNotFitIsRefused() {
		refused(Map.of("other", "x"), "lesson_plan.content_unknown_field");
		refused(Map.of("goal", 5), "lesson_plan.content_invalid");
		refused(Map.of("goal", "two\nlines"), "lesson_plan.content_invalid");
		refused(Map.of("goal", "eleven chars"), "lesson_plan.content_too_long");
		refused(Map.of("steps", List.of("x")), "lesson_plan.content_invalid");
		refused(Map.of("steps", List.of(Map.of("description", ""))), "lesson_plan.content_invalid");
		refused(Map.of("steps", List.of(Map.of("description", "x", "student", "y"))), "lesson_plan.content_invalid");
		refused(Map.of("steps", List.of(Map.of("description", "a description too long"))), "lesson_plan.content_too_long");
		refused(Map.of("steps", java.util.Collections.nCopies(31, Map.of("description", "x"))), "lesson_plan.content_invalid");
	}

	@Test
	void aTemplateNeedsKnownLanguagesUniqueKeysAndBounds() {
		assertThat(TemplateRules.fields(TEMPLATE, LANGUAGES)).hasSize(3);
		invalid(List.of());
		invalid(List.of(new TemplateField("Bad Key", FieldType.TEXT, false, 10, LABEL)));
		invalid(List.of(new TemplateField("a", FieldType.TEXT, false, 0, LABEL)));
		invalid(List.of(new TemplateField("a", FieldType.TEXT, false, 10_001, LABEL)));
		invalid(List.of(new TemplateField("a", null, false, 10, LABEL)));
		assertThatThrownBy(() -> TemplateRules.fields(List.of(new TemplateField("a", FieldType.TEXT, false, 10, Map.of("xx", "y"))), LANGUAGES))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("lesson_plan.labels_invalid"));
		assertThatThrownBy(() -> TemplateRules.labels(Map.of(), LANGUAGES)).isInstanceOf(ApiException.class);
	}

	private static void refused(Map<String, Object> content, String code) {
		assertThatThrownBy(() -> TemplateRules.content(TEMPLATE, content))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo(code));
	}

	private static void invalid(List<TemplateField> fields) {
		assertThatThrownBy(() -> TemplateRules.fields(fields, LANGUAGES))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("lesson_plan.template_fields_invalid"));
	}

}
