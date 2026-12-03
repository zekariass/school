package com.nemaz.school.lessonplans.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.lessonplans.domain.TemplateField.FieldType;

/**
 * What a template may look like and what a plan's content may hold under it. Pure rules: a format is data, so everything a
 * format can ask for is checked here and nowhere else. Failures carry the section's key (never the text) in the problem's
 * {@code field} or {@code fields} member.
 */
public final class TemplateRules {

	public static final int MAX_FIELDS = 30;

	public static final int MAX_LENGTH = 10_000;

	public static final int MAX_ACTIVITIES = 30;

	public static final int MAX_ACTIVITY_MINUTES = 600;

	public static final int MAX_LABEL = 200;

	private static final Pattern KEY = Pattern.compile("^[a-z][a-z0-9_]{0,39}$");

	private TemplateRules() {
	}

	/** Checks and cleans the sections of a new template; {@code languages} are the language codes that exist. */
	public static List<TemplateField> fields(List<TemplateField> fields, Set<String> languages) {
		if (fields == null || fields.isEmpty() || fields.size() > MAX_FIELDS) {
			throw ApiException.badRequest("lesson_plan.template_fields_invalid");
		}
		Set<String> seen = new HashSet<>();
		List<TemplateField> out = new ArrayList<>();
		for (TemplateField field : fields) {
			if (field == null || field.key() == null || !KEY.matcher(field.key()).matches() || !seen.add(field.key())
					|| field.type() == null) {
				throw ApiException.badRequest("lesson_plan.template_fields_invalid");
			}
			int max = field.maxLength();
			if (max < 1 || max > MAX_LENGTH) {
				throw ApiException.badRequest("lesson_plan.template_fields_invalid").with("field", field.key());
			}
			out.add(new TemplateField(field.key(), field.type(), field.required(), max, labels(field.label(), languages)));
		}
		return List.copyOf(out);
	}

	/** A non-empty map of known language codes to short texts. */
	public static Map<String, String> labels(Map<String, String> labels, Set<String> languages) {
		if (labels == null || labels.isEmpty()) {
			throw ApiException.badRequest("lesson_plan.labels_invalid");
		}
		Map<String, String> out = new LinkedHashMap<>();
		labels.forEach((language, text) -> {
			String clean = PlainText.clean(text);
			if (!languages.contains(language) || clean.isEmpty() || PlainText.length(clean) > MAX_LABEL) {
				throw ApiException.badRequest("lesson_plan.labels_invalid");
			}
			out.put(language, clean);
		});
		return out;
	}

	/**
	 * Checks and cleans content against a template: only its sections, each of the section's type and within its length. Empty
	 * sections are dropped, so a draft may be saved partly filled in; {@link #missingRequired} is the test of a submission.
	 * The result keeps the template's order.
	 */
	public static Map<String, Object> content(List<TemplateField> template, Map<String, ?> content) {
		Map<String, ?> given = (content != null) ? content : Map.of();
		Set<String> known = new HashSet<>();
		template.forEach((f) -> known.add(f.key()));
		for (String key : given.keySet()) {
			if (!known.contains(key)) {
				throw ApiException.badRequest("lesson_plan.content_unknown_field");
			}
		}
		Map<String, Object> out = new LinkedHashMap<>();
		for (TemplateField field : template) {
			Object value = given.get(field.key());
			if (value == null) {
				continue;
			}
			if (field.type() == FieldType.ACTIVITIES) {
				List<Map<String, Object>> rows = activities(field, value);
				if (!rows.isEmpty()) {
					out.put(field.key(), rows);
				}
			}
			else {
				String text = text(field, value);
				if (!text.isEmpty()) {
					out.put(field.key(), text);
				}
			}
		}
		return out;
	}

	/** The keys of the required sections that the (already cleaned) content leaves empty. */
	public static List<String> missingRequired(List<TemplateField> template, Map<String, ?> content) {
		return template.stream().filter((f) -> f.required() && !content.containsKey(f.key())).map(TemplateField::key).toList();
	}

	private static String text(TemplateField field, Object value) {
		if (!(value instanceof String raw)) {
			throw invalid(field);
		}
		String clean = PlainText.clean(raw);
		if (field.type() == FieldType.TEXT && clean.indexOf('\n') >= 0) {
			throw invalid(field);
		}
		if (PlainText.length(clean) > field.maxLength()) {
			throw tooLong(field);
		}
		return clean;
	}

	private static List<Map<String, Object>> activities(TemplateField field, Object value) {
		if (!(value instanceof List<?> list) || list.size() > MAX_ACTIVITIES) {
			throw invalid(field);
		}
		List<Map<String, Object>> out = new ArrayList<>();
		for (Object item : list) {
			if (!(item instanceof Map<?, ?> row) || !Set.of("description", "minutes").containsAll(row.keySet())
					|| !(row.get("description") instanceof String raw)) {
				throw invalid(field);
			}
			String description = PlainText.clean(raw);
			if (description.isEmpty()) {
				throw invalid(field);
			}
			if (PlainText.length(description) > field.maxLength()) {
				throw tooLong(field);
			}
			Map<String, Object> clean = new LinkedHashMap<>();
			clean.put("description", description);
			Object minutes = row.get("minutes");
			if (minutes != null) {
				if (!(minutes instanceof Integer || minutes instanceof Long) || ((Number) minutes).longValue() < 1
						|| ((Number) minutes).longValue() > MAX_ACTIVITY_MINUTES) {
					throw invalid(field);
				}
				clean.put("minutes", ((Number) minutes).intValue());
			}
			out.add(clean);
		}
		return out;
	}

	private static ApiException invalid(TemplateField field) {
		return ApiException.badRequest("lesson_plan.content_invalid").with("field", field.key());
	}

	private static ApiException tooLong(TemplateField field) {
		return ApiException.badRequest("lesson_plan.content_too_long").with("field", field.key());
	}

}
