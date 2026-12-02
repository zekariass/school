package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.grading.application.GradingModels.BandRequest;
import com.nemaz.school.grading.application.GradingModels.BandView;
import com.nemaz.school.grading.application.GradingModels.SchemeCopyRequest;
import com.nemaz.school.grading.application.GradingModels.SchemeRequest;
import com.nemaz.school.grading.application.GradingModels.SchemeType;
import com.nemaz.school.grading.application.GradingModels.SchemeView;
import com.nemaz.school.tenancy.CountryResolver;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grading schemes (Database_Design §4.22): the country's templates (written by the seed only, read-only here) and the school's own
 * (a copy of a template, or written from scratch). Callers authorize ({@code school.grading.manage} to write, members read). A
 * scheme's bands never overlap (also a database constraint) and lie on the scale 0 to its {@code maxValue}. Changing a scheme
 * changes nothing already published: results keep the label they were given. A scheme that an assessment uses cannot be deleted.
 */
@Service
@Transactional
public class SchemeService {

	private static final BigDecimal DEFAULT_SCALE = BigDecimal.valueOf(100);

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final CountryResolver countries;

	SchemeService(JdbcClient jdbc, AuditLog audit, CountryResolver countries) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.countries = countries;
	}

	private record Header(UUID id, UUID schoolId, String countryCode, String name, SchemeType type, BigDecimal maxValue, boolean isDefault,
			UUID copiedFromId) {
	}

	/** The school's schemes (default first) and the templates of the school's country. */
	@Transactional(readOnly = true)
	public List<SchemeView> list(UUID schoolId) {
		String country = this.countries.forSchool(schoolId).code();
		List<Header> headers = this.jdbc.sql("""
				select id, school_id, country_code, name, scheme_type, max_value, is_default, copied_from_id from grading_schemes
				where school_id = :school or (school_id is null and country_code = :country)
				order by (school_id is null), is_default desc, lower(name), id""")
			.param("school", schoolId)
			.param("country", country)
			.query(SchemeService::header)
			.list();
		return views(headers);
	}

	@Transactional(readOnly = true)
	public SchemeView get(UUID schoolId, UUID schemeId) {
		String country = this.countries.forSchool(schoolId).code();
		Header header = this.jdbc.sql("""
				select id, school_id, country_code, name, scheme_type, max_value, is_default, copied_from_id from grading_schemes
				where id = :id and (school_id = :school or (school_id is null and country_code = :country))""")
			.param("id", schemeId)
			.param("school", schoolId)
			.param("country", country)
			.query(SchemeService::header)
			.optional()
			.orElseThrow(() -> ApiException.notFound("grading.scheme_not_found"));
		return views(List.of(header)).getFirst();
	}

	public SchemeView create(UUID schoolId, SchemeRequest r) {
		BigDecimal scale = (r.maxValue() != null) ? r.maxValue() : DEFAULT_SCALE;
		List<BandRequest> bands = checked(r.bands(), scale);
		UUID id = Ids.newId();
		insertScheme(schoolId, id, PlainText.clean(r.name()), r.schemeType(), scale, null);
		setRounding(id, r);
		insertBands(id, bands);
		if (Boolean.TRUE.equals(r.makeDefault())) {
			makeDefault(schoolId, id);
		}
		this.audit.record(AuditEntry.of("grading.scheme.create", AuditOutcome.SUCCESS)
			.target("grading_scheme", id)
			.school(schoolId)
			.metadata("type", r.schemeType().name())
			.metadata("bands", bands.size()));
		return get(schoolId, id);
	}

	/** Copies a template of the school's country (its bands too) into a scheme of the school. */
	public SchemeView copyTemplate(UUID schoolId, UUID templateId, SchemeCopyRequest r) {
		String country = this.countries.forSchool(schoolId).code();
		Header template = this.jdbc.sql("""
				select id, school_id, country_code, name, scheme_type, max_value, is_default, copied_from_id from grading_schemes
				where id = :id and school_id is null and country_code = :country""")
			.param("id", templateId)
			.param("country", country)
			.query(SchemeService::header)
			.optional()
			.orElseThrow(() -> ApiException.notFound("grading.scheme_not_found"));
		String name = (r != null && r.name() != null && !PlainText.clean(r.name()).isEmpty()) ? PlainText.clean(r.name()) : template.name();
		UUID id = Ids.newId();
		insertScheme(schoolId, id, name, template.type(), template.maxValue(), templateId);
		this.jdbc.sql("""
				update grading_schemes set rounding_places = t.rounding_places, rounding_mode = t.rounding_mode
				from grading_schemes t where t.id = :template and grading_schemes.id = :scheme""")
			.param("scheme", id)
			.param("template", templateId)
			.update();
		this.jdbc.sql("""
				insert into grading_scheme_bands (grading_scheme_id, label, min_value, max_value, gpa_value, sort_order)
				select :scheme, label, min_value, max_value, gpa_value, sort_order from grading_scheme_bands where grading_scheme_id = :template""")
			.param("scheme", id)
			.param("template", templateId)
			.update();
		this.audit.record(AuditEntry.of("grading.scheme.copy", AuditOutcome.SUCCESS)
			.target("grading_scheme", id)
			.school(schoolId)
			.metadata("templateId", templateId.toString()));
		return get(schoolId, id);
	}

	/** Replaces the name, type, scale and bands of one of the school's schemes. */
	public SchemeView update(UUID schoolId, UUID schemeId, SchemeRequest r) {
		lockOwn(schoolId, schemeId);
		BigDecimal scale = (r.maxValue() != null) ? r.maxValue() : DEFAULT_SCALE;
		List<BandRequest> bands = checked(r.bands(), scale);
		try {
			this.jdbc.sql("""
					update grading_schemes set name = :name, scheme_type = :type, max_value = :scale, updated_at = now(), version = version + 1
					where id = :id""")
				.param("name", PlainText.clean(r.name()))
				.param("type", r.schemeType().name())
				.param("scale", scale)
				.param("id", schemeId)
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw nameTaken(ex);
		}
		this.jdbc.sql("delete from grading_scheme_bands where grading_scheme_id = :id").param("id", schemeId).update();
		setRounding(schemeId, r);
		insertBands(schemeId, bands);
		if (Boolean.TRUE.equals(r.makeDefault())) {
			makeDefault(schoolId, schemeId);
		}
		this.audit.record(AuditEntry.of("grading.scheme.update", AuditOutcome.SUCCESS)
			.target("grading_scheme", schemeId)
			.school(schoolId)
			.metadata("type", r.schemeType().name())
			.metadata("bands", bands.size()));
		return get(schoolId, schemeId);
	}

	public SchemeView setDefault(UUID schoolId, UUID schemeId) {
		lockOwn(schoolId, schemeId);
		makeDefault(schoolId, schemeId);
		this.audit.record(AuditEntry.of("grading.scheme.default", AuditOutcome.SUCCESS).target("grading_scheme", schemeId).school(schoolId));
		return get(schoolId, schemeId);
	}

	public void delete(UUID schoolId, UUID schemeId) {
		lockOwn(schoolId, schemeId);
		boolean used = this.jdbc.sql("""
				select exists (select 1 from assessments where grading_scheme_id = :id)
				    or exists (select 1 from assessment_plans where grading_scheme_id = :id)""")
			.param("id", schemeId)
			.query(Boolean.class)
			.single();
		if (used) {
			throw ApiException.conflict("grading.scheme_in_use");
		}
		this.jdbc.sql("delete from grading_schemes where id = :id").param("id", schemeId).update();
		this.audit.record(AuditEntry.of("grading.scheme.delete", AuditOutcome.SUCCESS).target("grading_scheme", schemeId).school(schoolId));
	}

	// --- internals -------------------------------------------------------------------------------------

	/** The school's own scheme, locked; a template is 409, another school's or an unknown id 404. */
	private void lockOwn(UUID schoolId, UUID schemeId) {
		Boolean own = this.jdbc.sql("select school_id is not null and school_id = :school from grading_schemes where id = :id for update")
			.param("id", schemeId)
			.param("school", schoolId)
			.query(Boolean.class)
			.optional()
			.orElse(null);
		if (own == null) {
			throw ApiException.notFound("grading.scheme_not_found");
		}
		if (!own) {
			boolean template = this.jdbc.sql("select school_id is null from grading_schemes where id = :id").param("id", schemeId).query(Boolean.class).single();
			throw template ? ApiException.conflict("grading.template_read_only") : ApiException.notFound("grading.scheme_not_found");
		}
	}

	/** The rounding rule of a computed period score (M40); a request that names none leaves the stored rule (default 2 decimals, half up). */
	private void setRounding(UUID schemeId, SchemeRequest r) {
		if (r.roundingPlaces() == null && r.roundingMode() == null) {
			return;
		}
		this.jdbc.sql("""
				update grading_schemes set rounding_places = coalesce(cast(:places as smallint), rounding_places), rounding_mode = coalesce(cast(:mode as text), rounding_mode)
				where id = :id""")
			.param("places", r.roundingPlaces())
			.param("mode", (r.roundingMode() != null) ? r.roundingMode().name() : null)
			.param("id", schemeId)
			.update();
	}

	private void makeDefault(UUID schoolId, UUID schemeId) {
		this.jdbc.sql("update grading_schemes set is_default = false, updated_at = now(), version = version + 1 where school_id = :school and is_default and id <> :id")
			.param("school", schoolId)
			.param("id", schemeId)
			.update();
		this.jdbc.sql("update grading_schemes set is_default = true, updated_at = now(), version = version + 1 where id = :id and not is_default")
			.param("id", schemeId)
			.update();
	}

	private void insertScheme(UUID schoolId, UUID id, String name, SchemeType type, BigDecimal scale, UUID copiedFrom) {
		try {
			this.jdbc.sql("""
					insert into grading_schemes (id, school_id, name, scheme_type, max_value, copied_from_id, created_by)
					values (:id, :school, :name, :type, :scale, :copied, :by)""")
				.param("id", id)
				.param("school", schoolId)
				.param("name", name)
				.param("type", type.name())
				.param("scale", scale)
				.param("copied", copiedFrom)
				.param("by", CurrentUser.currentId())
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw nameTaken(ex);
		}
	}

	private static RuntimeException nameTaken(DataIntegrityViolationException ex) {
		if (Constraints.violated(ex, "ux_grading_scheme_name")) {
			return ApiException.conflict("grading.scheme_name_taken");
		}
		return ex;
	}

	/** The bands, checked: inside the scale, minimum not above maximum, no two overlapping, no two with the same minimum. */
	private static List<BandRequest> checked(List<BandRequest> bands, BigDecimal scale) {
		List<BandRequest> sorted = new ArrayList<>((bands != null) ? bands : List.of());
		sorted.sort(Comparator.comparing(BandRequest::minValue).thenComparing(BandRequest::maxValue));
		BandRequest previous = null;
		for (BandRequest b : sorted) {
			if (b.maxValue().compareTo(b.minValue()) < 0 || b.maxValue().compareTo(scale) > 0 || b.minValue().compareTo(scale) > 0) {
				throw ApiException.badRequest("grading.band_invalid");
			}
			if (PlainText.clean(b.label()).isEmpty()) {
				throw ApiException.badRequest("grading.band_invalid");
			}
			if (previous != null && b.minValue().compareTo(previous.maxValue()) <= 0) {
				throw ApiException.badRequest("grading.bands_overlap");
			}
			previous = b;
		}
		return sorted;
	}

	/** Highest band first (A before B): sort order 1 is the top. */
	private void insertBands(UUID schemeId, List<BandRequest> ascending) {
		int order = 1;
		for (int i = ascending.size() - 1; i >= 0; i--) {
			BandRequest b = ascending.get(i);
			this.jdbc.sql("""
					insert into grading_scheme_bands (grading_scheme_id, label, min_value, max_value, gpa_value, sort_order)
					values (:scheme, :label, :min, :max, :gpa, :order)""")
				.param("scheme", schemeId)
				.param("label", PlainText.clean(b.label()))
				.param("min", b.minValue())
				.param("max", b.maxValue())
				.param("gpa", b.gpaValue())
				.param("order", order++)
				.update();
		}
	}

	private static Header header(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Header(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), rs.getString("country_code"), rs.getString("name"),
				SchemeType.valueOf(rs.getString("scheme_type")), rs.getBigDecimal("max_value"), rs.getBoolean("is_default"),
				Rows.uuid(rs, "copied_from_id"));
	}

	private List<SchemeView> views(List<Header> headers) {
		if (headers.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<BandView>> bands = new LinkedHashMap<>();
		this.jdbc.sql("""
				select grading_scheme_id, id, label, min_value, max_value, gpa_value, sort_order from grading_scheme_bands
				where grading_scheme_id in (:ids) order by grading_scheme_id, sort_order""")
			.param("ids", headers.stream().map(Header::id).toList())
			.query((rs, i) -> {
				bands.computeIfAbsent(Rows.uuid(rs, "grading_scheme_id"), (k) -> new ArrayList<>())
					.add(new BandView(Rows.uuid(rs, "id"), rs.getString("label"), rs.getBigDecimal("min_value"), rs.getBigDecimal("max_value"),
							rs.getBigDecimal("gpa_value"), rs.getInt("sort_order")));
				return 0;
			})
			.list();
		Map<UUID, String[]> rounding = new java.util.HashMap<>();
		this.jdbc.sql("select id, rounding_places, rounding_mode from grading_schemes where id in (:ids)")
			.param("ids", headers.stream().map(Header::id).toList())
			.query((rs, i) -> {
				rounding.put(Rows.uuid(rs, "id"), new String[] { String.valueOf(rs.getInt("rounding_places")), rs.getString("rounding_mode") });
				return 0;
			})
			.list();
		return headers.stream()
			.map((h) -> new SchemeView(h.id(), h.name(), h.type(), h.maxValue(), h.isDefault(), h.schoolId() == null, h.countryCode(),
					h.copiedFromId(), bands.getOrDefault(h.id(), List.of()), Integer.parseInt(rounding.get(h.id())[0]),
					MarklistModels.SchemeRounding.valueOf(rounding.get(h.id())[1])))
			.toList();
	}

}
