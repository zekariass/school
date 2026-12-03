package com.nemaz.school.reportcards.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.reportcards.application.DocumentModels.DocumentType;
import com.nemaz.school.reportcards.application.DocumentModels.TemplateView;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The templates a school may use: its country's and the generic ones (data, {@code R__85}). Without a choice, the country's
 * template of the kind of document applies, else the generic one.
 */
@Component
class TemplateCatalog {

	private static final String SELECT = """
			select t.id, t.code, t.document_type, t.name, t.template_version, t.layout::text as layout, t.shows_rank from report_card_templates t""";

	// a text block would strip the leading space that joins it to SELECT
	private static final String OF_SCHOOL = " where t.is_active and (t.country_code is null or t.country_code = "
			+ "(select country_code from schools where id = :school))";

	private final JdbcClient jdbc;

	private final JsonMapper json;

	TemplateCatalog(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	SnapshotBuilder.Template resolve(UUID schoolId, DocumentType type, UUID templateId) {
		var query = this.jdbc.sql(SELECT + OF_SCHOOL + " and t.document_type = :type" + ((templateId != null) ? " and t.id = :id" : "")
				+ " order by t.country_code nulls last, t.code limit 1")
			.param("school", schoolId)
			.param("type", type.name());
		if (templateId != null) {
			query = query.param("id", templateId);
		}
		return query.query(this::template).optional().orElseThrow(() -> ApiException.notFound("reportcards.template_not_found"));
	}

	/** The template of an existing document, active or not. */
	SnapshotBuilder.Template byId(UUID id) {
		return this.jdbc.sql(SELECT + " where t.id = :id").param("id", id).query(this::template).single();
	}

	List<TemplateView> views(UUID schoolId) {
		Set<String> seen = new HashSet<>();
		List<TemplateView> views = new ArrayList<>();
		this.jdbc.sql(SELECT + OF_SCHOOL + " order by t.document_type, t.country_code nulls last, t.code")
			.param("school", schoolId)
			.query(this::template)
			.list()
			.forEach((t) -> views.add(new TemplateView(t.id(), t.code(), DocumentType.valueOf(t.documentType()), name(t.id()), t.version(),
					t.showsRank(), seen.add(t.documentType()))));
		return views;
	}

	private String name(UUID id) {
		return this.jdbc.sql("select name from report_card_templates where id = :id").param("id", id).query(String.class).single();
	}

	private SnapshotBuilder.Template template(ResultSet rs, int i) throws SQLException {
		return new SnapshotBuilder.Template(Rows.uuid(rs, "id"), rs.getString("code"), rs.getString("document_type"),
				rs.getInt("template_version"), this.json.readValue(rs.getString("layout"), SnapshotBuilder.Layout.class),
				rs.getBoolean("shows_rank"));
	}

}
