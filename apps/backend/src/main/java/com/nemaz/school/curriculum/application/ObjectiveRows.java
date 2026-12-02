package com.nemaz.school.curriculum.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.curriculum.ObjectiveRef;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;

/** The one SQL select and row mapper of an objective with its place in the curriculum (picker, search and tags). */
@Component
class ObjectiveRows {

	/** Columns of {@link #map}; the caller adds {@code from learning_objectives o join curriculum_topics t on t.id = o.curriculum_topic_id}. */
	static final String COLUMNS = """
			o.id, o.curriculum_version_id, o.curriculum_topic_id, t.curriculum_subject_id, t.academic_level_id, o.code,
			o.description_i18n::text as description, o.objective_type, o.standard_reference, t.title_i18n::text as topic_title,
			o.sequence""";

	static final String FROM = """
			learning_objectives o join curriculum_topics t on t.id = o.curriculum_topic_id
			and t.curriculum_version_id = o.curriculum_version_id""";

	private static final TypeReference<Map<String, String>> LABELS = new TypeReference<>() {
	};

	private final JsonMapper json;

	ObjectiveRows(JsonMapper json) {
		this.json = json;
	}

	ObjectiveRef map(ResultSet rs) throws SQLException {
		return new ObjectiveRef(rs.getObject("id", UUID.class), rs.getObject("curriculum_version_id", UUID.class),
				rs.getObject("curriculum_topic_id", UUID.class), rs.getObject("curriculum_subject_id", UUID.class),
				rs.getObject("academic_level_id", UUID.class), rs.getString("code"), labels(rs.getString("description")),
				rs.getString("objective_type"), rs.getString("standard_reference"), labels(rs.getString("topic_title")));
	}

	Map<String, String> labels(String jsonText) {
		return (jsonText == null) ? Map.of() : this.json.readValue(jsonText, LABELS);
	}

}
