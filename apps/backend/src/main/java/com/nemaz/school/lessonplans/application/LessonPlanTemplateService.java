package com.nemaz.school.lessonplans.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Level;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlatformTemplateRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.SchoolTemplateRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateFieldRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateSource;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateView;
import com.nemaz.school.lessonplans.domain.TemplateField;
import com.nemaz.school.lessonplans.domain.TemplateRules;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lesson-plan templates: <b>a format is data</b> (D28, D42). A template is an ordered list of sections with names per language;
 * it belongs to everybody, to a country, to an education system or to one school. Its content never changes (a database
 * trigger): a new version is a new row with the same code, and the earlier versions are retired. The platform seeds
 * <em>sample</em> templates only ({@code is_sample}); an official format is added later the same way, with no code change.
 * <p>
 * <b>The default of a level for a school</b> is the most specific active template that applies to it: the school's own, else
 * its education system's, else its country's, else a general one; at equal reach a real format before a sample, a ministry's
 * before the platform's, and the newest.
 */
@Service
@Transactional
public class LessonPlanTemplateService {

	private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,63}$");

	private static final TypeReference<Map<String, String>> LABELS = new TypeReference<>() {
	};

	private static final TypeReference<List<TemplateField>> FIELDS = new TypeReference<>() {
	};

	private static final String SELECT = """
			select t.id, t.school_id, t.country_code, t.education_system_id, t.code, t.plan_level, t.name_i18n::text as name,
			       t.source, t.is_sample, t.template_version, t.is_active, t.fields::text as fields
			from lesson_plan_templates t""";

	/** The templates that apply to the school {@code :school}, most preferred first within each level. */
	private static final String APPLICABLE = SELECT + """

			join schools s on s.id = :school
			where t.is_active and (t.school_id = s.id or (t.school_id is null
			      and (t.country_code is null or t.country_code = s.country_code)
			      and (t.education_system_id is null or t.education_system_id = s.education_system_id)))
			order by t.plan_level,
			         case when t.school_id is not null then 0 when t.education_system_id is not null then 1
			              when t.country_code is not null then 2 else 3 end,
			         t.is_sample, case t.source when 'MOE' then 0 else 1 end, t.created_at desc, t.template_version desc, t.id desc""";

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final AuditLog audit;

	LessonPlanTemplateService(JdbcClient jdbc, JsonMapper json, AuditLog audit) {
		this.jdbc = jdbc;
		this.json = json;
		this.audit = audit;
	}

	// --- reading ------------------------------------------------------------------------------

	/** The active templates the school may use, the default of each level marked. */
	@Transactional(readOnly = true)
	public List<TemplateView> applicable(UUID schoolId, Level level) {
		List<TemplateView> all = this.jdbc.sql(APPLICABLE).param("school", schoolId).query((rs, i) -> view(rs, false)).list();
		Set<Level> seen = EnumSet.noneOf(Level.class);
		List<TemplateView> out = new ArrayList<>();
		for (TemplateView t : all) {
			boolean first = seen.add(t.planLevel());
			if (level == null || t.planLevel() == level) {
				out.add(first ? asDefault(t) : t);
			}
		}
		return out;
	}

	/** The named template if the school may use it for the level, else its default of the level. */
	@Transactional(readOnly = true)
	TemplateView choose(UUID schoolId, Level level, UUID templateId) {
		List<TemplateView> usable = applicable(schoolId, level);
		if (templateId == null) {
			return usable.stream().findFirst().orElseThrow(() -> ApiException.conflict("lesson_plan.no_template"));
		}
		return usable.stream()
			.filter((t) -> t.id().equals(templateId))
			.findFirst()
			.orElseThrow(() -> ApiException.badRequest("lesson_plan.template_invalid"));
	}

	/** A template by id, retired ones included: the layout a plan was written against. */
	@Transactional(readOnly = true)
	public TemplateView get(UUID templateId) {
		return this.jdbc.sql(SELECT + " where t.id = :id").param("id", templateId).query((rs, i) -> view(rs, false)).single();
	}

	@Transactional(readOnly = true)
	public List<TemplateView> platformTemplates() {
		return this.jdbc.sql(SELECT + " where t.school_id is null order by t.plan_level, t.code, t.template_version desc")
			.query((rs, i) -> view(rs, false))
			.list();
	}

	// --- writing ------------------------------------------------------------------------------

	public TemplateView createForSchool(UUID schoolId, SchoolTemplateRequest r) {
		return create(schoolId, null, null, r.code(), r.planLevel(), r.name(), r.fields(), TemplateSource.SCHOOL, false);
	}

	public TemplateView createForPlatform(PlatformTemplateRequest r) {
		if (r.source() == TemplateSource.SCHOOL) {
			throw ApiException.badRequest("lesson_plan.template_source_invalid");
		}
		boolean sample = Boolean.TRUE.equals(r.sample());
		if (sample && r.source() != TemplateSource.PLATFORM) {
			throw ApiException.badRequest("lesson_plan.template_source_invalid");
		}
		if (r.countryCode() != null && !exists("select exists (select 1 from countries where code = :id)", r.countryCode())) {
			throw ApiException.badRequest("lesson_plan.country_unknown");
		}
		if (r.educationSystemId() != null
				&& !exists("select exists (select 1 from education_systems where id = :id)", r.educationSystemId())) {
			throw ApiException.badRequest("lesson_plan.education_system_unknown");
		}
		return create(null, r.countryCode(), r.educationSystemId(), r.code(), r.planLevel(), r.name(), r.fields(), r.source(), sample);
	}

	/** Retires or brings back a template of the school ({@code schoolId} null: a platform one). */
	public TemplateView setActive(UUID schoolId, UUID templateId, boolean active) {
		int changed = this.jdbc.sql("""
				update lesson_plan_templates set is_active = :active, updated_at = now(), version = version + 1
				where id = :id and school_id is not distinct from cast(:school as uuid)""")
			.param("active", active)
			.param("id", templateId)
			.param("school", schoolId)
			.update();
		if (changed == 0) {
			throw ApiException.notFound("lesson_plan.template_not_found");
		}
		this.audit.record(AuditEntry.of(active ? "lesson_plan.template.activate" : "lesson_plan.template.retire", AuditOutcome.SUCCESS)
			.target("lesson_plan_template", templateId)
			.school(schoolId));
		return get(templateId);
	}

	private TemplateView create(UUID schoolId, String countryCode, UUID educationSystemId, String code, Level level, Map<String, String> name,
			List<TemplateFieldRequest> requested, TemplateSource source, boolean sample) {
		if (!CODE.matcher(code).matches()) {
			throw ApiException.badRequest("lesson_plan.template_code_invalid");
		}
		Set<String> languages = new HashSet<>(this.jdbc.sql("select code from languages").query(String.class).list());
		Map<String, String> names = TemplateRules.labels(name, languages);
		List<TemplateField> fields = TemplateRules.fields(requested.stream().map(LessonPlanTemplateService::field).toList(), languages);
		AdvisoryLocks.acquire(this.jdbc, "lesson-plan-template:" + schoolId + ":" + code);
		record Latest(int version, String level) {
		}
		Latest latest = this.jdbc.sql("""
				select template_version, plan_level from lesson_plan_templates
				where school_id is not distinct from cast(:school as uuid) and code = :code order by template_version desc limit 1""")
			.param("school", schoolId)
			.param("code", code)
			.query((rs, i) -> new Latest(rs.getInt(1), rs.getString(2)))
			.optional()
			.orElse(null);
		if (latest != null && !latest.level().equals(level.name())) {
			throw ApiException.conflict("lesson_plan.template_level_conflict");
		}
		int version = (latest == null) ? 1 : latest.version() + 1;
		this.jdbc.sql("""
				update lesson_plan_templates set is_active = false, updated_at = now(), version = version + 1
				where school_id is not distinct from cast(:school as uuid) and code = :code and is_active""")
			.param("school", schoolId)
			.param("code", code)
			.update();
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into lesson_plan_templates (id, school_id, country_code, education_system_id, code, plan_level, name_i18n, source,
				                                   is_sample, template_version, fields, created_by)
				values (:id, :school, :country, :system, :code, :level, cast(:name as jsonb), :source, :sample, :version,
				        cast(:fields as jsonb), :by)""")
			.param("id", id)
			.param("school", schoolId)
			.param("country", countryCode)
			.param("system", educationSystemId)
			.param("code", code)
			.param("level", level.name())
			.param("name", this.json.writeValueAsString(names))
			.param("source", source.name())
			.param("sample", sample)
			.param("version", version)
			.param("fields", this.json.writeValueAsString(fields))
			.param("by", CurrentUser.currentId())
			.update();
		this.audit.record(AuditEntry.of("lesson_plan.template.create", AuditOutcome.SUCCESS)
			.target("lesson_plan_template", id)
			.school(schoolId)
			.metadata("level", level.name())
			.metadata("source", source.name())
			.metadata("version", version)
			.metadata("fields", fields.size()));
		return get(id);
	}

	private static TemplateField field(TemplateFieldRequest r) {
		int max = (r.maxLength() != null) ? r.maxLength() : switch (r.type()) {
			case TEXT -> 300;
			case LONG_TEXT -> 4000;
			case ACTIVITIES -> 500;
		};
		return new TemplateField(r.key(), r.type(), Boolean.TRUE.equals(r.required()), max, r.label());
	}

	private boolean exists(String sql, Object id) {
		return this.jdbc.sql(sql).param("id", id).query(Boolean.class).single();
	}

	private static TemplateView asDefault(TemplateView t) {
		return new TemplateView(t.id(), t.schoolId(), t.countryCode(), t.educationSystemId(), t.code(), t.planLevel(), t.name(), t.source(),
				t.sample(), t.templateVersion(), t.active(), true, t.fields());
	}

	private TemplateView view(ResultSet rs, boolean isDefault) throws SQLException {
		return new TemplateView(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), rs.getString("country_code"),
				Rows.uuid(rs, "education_system_id"), rs.getString("code"), Level.valueOf(rs.getString("plan_level")),
				this.json.readValue(rs.getString("name"), LABELS), TemplateSource.valueOf(rs.getString("source")), rs.getBoolean("is_sample"),
				rs.getInt("template_version"), rs.getBoolean("is_active"), isDefault,
				this.json.readValue(rs.getString("fields"), FIELDS));
	}

}
