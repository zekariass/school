package com.nemaz.school.tutors.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.i18n.SupportedLocales;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutors.application.TutorModels.RequirementCreateRequest;
import com.nemaz.school.tutors.application.TutorModels.RequirementPolicyUpdate;
import com.nemaz.school.tutors.application.TutorModels.RequirementPolicyView;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a country asks of a tutor (owner decision of 3 December 2026): whether each verification requirement, a police clearance
 * included, is mandatory is the platform's configuration, and in which order the requirements are shown. The controller checks
 * {@code platform.tutor_requirements.manage}.
 *
 * <p>
 * An edit changes the rule only. It touches no request, document or profile and notifies nobody: a VERIFIED tutor stays verified. The
 * new rule is read the next time a tutor submits ({@code tutor.documents_missing}) and the next time a reviewer verifies a request,
 * one already waiting included ({@code tutor.documents_not_accepted}).
 *
 * <p>
 * A requirement can be <b>added</b> to a country and <b>retired</b>, never deleted: a retired requirement is no longer asked of anybody
 * (it is not listed for tutors, not missing, not mandatory, not required for minors) and the documents already accepted for it stay on
 * record; it can be restored. A requirement may carry a <b>validity period</b> in months: a document accepted from then on gets an
 * expiry date (the reviewer's recorded issue date plus the period, see {@link TutorDocumentExpiry}); none already accepted is changed.
 *
 * <p>
 * A country always keeps at least one ACTIVE mandatory requirement with a document ({@code tutor.requirement_last_mandatory}), so a
 * tutor can never be asked for nothing.
 */
@Service
@Transactional
public class TutorRequirementService {

	private static final TypeReference<Map<String, String>> NAMES = new TypeReference<>() {
	};

	private static final int SORT_STEP = 10;

	private static final int MAX_SORT = 32767;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final Clock clock;

	private final SupportedLocales locales;

	private final JsonMapper json;

	TutorRequirementService(JdbcClient jdbc, AuditLog audit, Clock clock, SupportedLocales locales, JsonMapper json) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.clock = clock;
		this.locales = locales;
		this.json = json;
	}

	private record Row(UUID id, String code, String name, Map<String, String> names, boolean mandatory, boolean requiresDocument, int sortOrder,
			boolean forMinors, Integer validityMonths, boolean active, Instant retiredAt) {

		RequirementPolicyView view() {
			return new RequirementPolicyView(this.code, this.name, this.mandatory, this.requiresDocument, this.sortOrder, this.forMinors, this.validityMonths,
					this.active, this.retiredAt, this.names);
		}

		/** Counts toward "a country keeps a mandatory document". */
		boolean mandatoryDocument() {
			return this.active && this.mandatory && this.requiresDocument;
		}

	}

	private Row row(ResultSet rs, int n) throws SQLException {
		return new Row(Rows.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), this.json.readValue(rs.getString("names"), NAMES),
				rs.getBoolean("is_mandatory"), rs.getBoolean("requires_document"), rs.getInt("sort_order"), rs.getBoolean("required_for_minors"),
				Rows.integer(rs, "validity_months"), rs.getBoolean("active"), Rows.instant(rs, "retired_at"));
	}

	/** The requirements of a country in the order tutors see them, retired ones last; empty for a country without any. */
	@Transactional(readOnly = true)
	public List<RequirementPolicyView> list(CurrentUser user, String countryCode) {
		return rows(countryCode, "").stream().map(Row::view).toList();
	}

	/** Changes whether one requirement is mandatory, where it is listed and its validity period; a value left out stays. */
	public RequirementPolicyView update(CurrentUser user, String countryCode, String code, RequirementPolicyUpdate r) {
		// every row of the country is locked, so two edits cannot together leave it without a mandatory document
		List<Row> all = rows(countryCode, " for update");
		Row before = find(all, code);
		if (!before.active()) {
			throw ApiException.conflict("tutor.requirement_retired");
		}
		boolean mandatory = (r.mandatory() != null) ? r.mandatory() : before.mandatory();
		int sortOrder = (r.sortOrder() != null) ? r.sortOrder() : before.sortOrder();
		boolean forMinors = (r.requiredForMinors() != null) ? r.requiredForMinors() : before.forMinors();
		Integer validity = before.validityMonths();
		if (Boolean.TRUE.equals(r.clearValidity())) {
			validity = null;
		}
		if (r.validityMonths() != null) {
			validity = r.validityMonths();
		}
		if ((forMinors && !before.requiresDocument()) || (validity != null && !before.requiresDocument())) {
			// without a document nothing can be accepted, so the requirement could never be met (nor expire)
			throw ApiException.badRequest("tutor.requirement_needs_document");
		}
		Row after = new Row(before.id(), before.code(), before.name(), before.names(), mandatory, before.requiresDocument(), sortOrder, forMinors, validity,
				true, null);
		if (before.mandatoryDocument() && !after.mandatoryDocument() && keepsNoOther(all, before)) {
			throw ApiException.conflict("tutor.requirement_last_mandatory");
		}
		if (!after.equals(before)) {
			this.jdbc.sql("""
					update verification_requirements set is_mandatory = :mandatory, sort_order = :sort, required_for_minors = :minors,
					       validity_months = :validity where id = :id""")
				.param("mandatory", mandatory)
				.param("sort", sortOrder)
				.param("minors", forMinors)
				.param("validity", validity)
				.param("id", before.id())
				.update();
			this.audit.record(AuditEntry.of("tutor.requirement.update", AuditOutcome.SUCCESS)
				.target("verification_requirement", before.id())
				.metadata("country", countryCode)
				.metadata("requirement", code)
				.metadata("mandatory", mandatory)
				.metadata("previousMandatory", before.mandatory())
				.metadata("sortOrder", sortOrder)
				.metadata("previousSortOrder", before.sortOrder())
				.metadata("requiredForMinors", forMinors)
				.metadata("previousRequiredForMinors", before.forMinors())
				.metadata("validityMonths", validity)
				.metadata("previousValidityMonths", before.validityMonths()));
		}
		return after.view();
	}

	/** Adds a requirement to a country (a country that has none yet included: it must then be a mandatory one with a document). */
	public RequirementPolicyView create(CurrentUser user, String countryCode, RequirementCreateRequest r) {
		if (!this.jdbc.sql("select exists (select 1 from countries where code = :c)").param("c", countryCode).query(Boolean.class).single()) {
			throw ApiException.badRequest("tutor.country_not_available");
		}
		Map<String, String> names = names(r.names());
		boolean requiresDocument = !Boolean.FALSE.equals(r.requiresDocument());
		boolean mandatory = Boolean.TRUE.equals(r.mandatory());
		boolean forMinors = Boolean.TRUE.equals(r.requiredForMinors());
		if (!requiresDocument && (forMinors || r.validityMonths() != null)) {
			throw ApiException.badRequest("tutor.requirement_needs_document");
		}
		// the country's rows are locked (a new country has none: the unique key then decides two creations of one code)
		List<Row> all = rows(countryCode, " for update");
		if (all.stream().anyMatch((x) -> x.code().equals(r.code()))) {
			throw ApiException.conflict("tutor.requirement_exists");
		}
		if (all.stream().noneMatch(Row::mandatoryDocument) && !(mandatory && requiresDocument)) {
			// the country would have tutors asked for nothing
			throw ApiException.conflict("tutor.requirement_last_mandatory");
		}
		int sortOrder = (r.sortOrder() != null) ? r.sortOrder()
				: Math.min(MAX_SORT, all.stream().filter(Row::active).mapToInt(Row::sortOrder).max().orElse(0) + SORT_STEP);
		UUID id = com.nemaz.school.common.id.Ids.newId();
		try {
			this.jdbc.sql("""
					insert into verification_requirements (id, country_code, code, name_i18n, is_mandatory, requires_document, sort_order, required_for_minors,
					                                       validity_months, created_at)
					values (:id, :country, :code, cast(:names as jsonb), :mandatory, :document, :sort, :minors, :validity, :now)""")
				.param("id", id)
				.param("country", countryCode)
				.param("code", r.code())
				.param("names", this.json.writeValueAsString(names))
				.param("mandatory", mandatory)
				.param("document", requiresDocument)
				.param("sort", sortOrder)
				.param("minors", forMinors)
				.param("validity", r.validityMonths())
				.param("now", Timestamp.from(this.clock.instant()))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.conflict("tutor.requirement_exists");
		}
		this.audit.record(AuditEntry.of("tutor.requirement.create", AuditOutcome.SUCCESS)
			.target("verification_requirement", id)
			.metadata("country", countryCode)
			.metadata("requirement", r.code())
			.metadata("mandatory", mandatory)
			.metadata("requiresDocument", requiresDocument)
			.metadata("requiredForMinors", forMinors)
			.metadata("validityMonths", r.validityMonths())
			.metadata("sortOrder", sortOrder));
		return new Row(id, r.code(), name(names), names, mandatory, requiresDocument, sortOrder, forMinors, r.validityMonths(), true, null).view();
	}

	/**
	 * Retires a requirement: it applies to no new submission (nor to a request already open: it is not asked, not missing, not required for
	 * minors), and the documents already accepted stay on record. Verified tutors stay verified. A country keeps its last mandatory document.
	 * Retiring a retired requirement changes nothing.
	 */
	public RequirementPolicyView retire(CurrentUser user, String countryCode, String code) {
		List<Row> all = rows(countryCode, " for update");
		Row before = find(all, code);
		if (!before.active()) {
			return before.view();
		}
		if (before.mandatoryDocument() && keepsNoOther(all, before)) {
			throw ApiException.conflict("tutor.requirement_last_mandatory");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("update verification_requirements set active = false, retired_at = :now where id = :id")
			.param("now", Timestamp.from(now))
			.param("id", before.id())
			.update();
		this.audit.record(AuditEntry.of("tutor.requirement.retire", AuditOutcome.SUCCESS)
			.target("verification_requirement", before.id())
			.metadata("country", countryCode)
			.metadata("requirement", code)
			.metadata("mandatory", before.mandatory())
			.metadata("requiredForMinors", before.forMinors()));
		return new Row(before.id(), before.code(), before.name(), before.names(), before.mandatory(), before.requiresDocument(), before.sortOrder(),
				before.forMinors(), before.validityMonths(), false, now).view();
	}

	/** Brings a retired requirement back with the settings it had; restoring an active one changes nothing. */
	public RequirementPolicyView restore(CurrentUser user, String countryCode, String code) {
		List<Row> all = rows(countryCode, " for update");
		Row before = find(all, code);
		if (before.active()) {
			return before.view();
		}
		this.jdbc.sql("update verification_requirements set active = true, retired_at = null where id = :id").param("id", before.id()).update();
		this.audit.record(AuditEntry.of("tutor.requirement.restore", AuditOutcome.SUCCESS)
			.target("verification_requirement", before.id())
			.metadata("country", countryCode)
			.metadata("requirement", code));
		return new Row(before.id(), before.code(), before.name(), before.names(), before.mandatory(), before.requiresDocument(), before.sortOrder(),
				before.forMinors(), before.validityMonths(), true, null).view();
	}

	// --- helpers -----------------------------------------------------------------------------------

	private static Row find(List<Row> all, String code) {
		return all.stream().filter((x) -> x.code().equals(code)).findFirst().orElseThrow(() -> ApiException.notFound("tutor.requirement_not_found"));
	}

	/** True when no other active requirement of the country is mandatory with a document. */
	private static boolean keepsNoOther(List<Row> all, Row except) {
		return all.stream().noneMatch((x) -> !x.id().equals(except.id()) && x.mandatoryDocument());
	}

	/** The names as stored: known languages only, English always present. */
	private Map<String, String> names(Map<String, String> given) {
		Map<String, String> names = new LinkedHashMap<>();
		for (Map.Entry<String, String> e : given.entrySet()) {
			String language = e.getKey().toLowerCase(Locale.ROOT);
			String text = com.nemaz.school.common.text.PlainText.clean(e.getValue());
			if (!this.locales.codes().contains(language) || text == null || text.isBlank()) {
				throw ApiException.badRequest("validation.invalid");
			}
			names.put(language, text);
		}
		if (!names.containsKey(SupportedLocales.FALLBACK)) {
			throw ApiException.badRequest("validation.required");
		}
		return names;
	}

	/** The name in the language of the request (the app's), English otherwise. */
	private String name(Map<String, String> names) {
		String language = LocaleContextHolder.getLocale().getLanguage().toLowerCase(Locale.ROOT);
		return names.getOrDefault(language, names.getOrDefault(SupportedLocales.FALLBACK, names.values().stream().findFirst().orElse("")));
	}

	private List<Row> rows(String countryCode, String lock) {
		// the language of the request (the app's), like every other text of the server
		String language = LocaleContextHolder.getLocale().getLanguage().toLowerCase(Locale.ROOT);
		return this.jdbc.sql("""
				select id, code, coalesce(name_i18n ->> :lang, name_i18n ->> 'en', code) as name, name_i18n::text as names, is_mandatory, requires_document,
				       sort_order, required_for_minors, validity_months, active, retired_at
				  from verification_requirements where country_code = :country order by active desc, sort_order, code""" + lock)
			.param("lang", language)
			.param("country", countryCode)
			.query(this::row)
			.list();
	}

}
