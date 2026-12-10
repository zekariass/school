package com.nemaz.school.tutors.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutors.application.TutorModels.RequirementPolicyUpdate;
import com.nemaz.school.tutors.application.TutorModels.RequirementPolicyView;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a country asks of a tutor (owner decision of 3 December 2026): whether each verification requirement, a police clearance
 * included, is mandatory is the platform's configuration, and in which order the requirements are shown. The controller checks
 * {@code platform.tutors.requirements.manage}. Requirements are neither created nor deleted here: they come with the reference data.
 *
 * <p>
 * An edit changes the rule only. It touches no request, document or profile and notifies nobody: a VERIFIED tutor stays verified. The
 * new rule is read the next time a tutor submits ({@code tutor.documents_missing}) and the next time a reviewer verifies a request,
 * one already waiting included ({@code tutor.documents_not_accepted}).
 *
 * <p>
 * A country always keeps at least one mandatory requirement with a document ({@code tutor.requirement_last_mandatory}), so a tutor
 * can never be asked for nothing.
 */
@Service
@Transactional
public class TutorRequirementService {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	TutorRequirementService(JdbcClient jdbc, AuditLog audit) {
		this.jdbc = jdbc;
		this.audit = audit;
	}

	private record Row(UUID id, String code, String name, boolean mandatory, boolean requiresDocument, int sortOrder, boolean forMinors) {

		RequirementPolicyView view() {
			return new RequirementPolicyView(this.code, this.name, this.mandatory, this.requiresDocument, this.sortOrder, this.forMinors);
		}

	}

	private static Row row(ResultSet rs, int n) throws SQLException {
		return new Row(Rows.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getBoolean("is_mandatory"),
				rs.getBoolean("requires_document"), rs.getInt("sort_order"), rs.getBoolean("required_for_minors"));
	}

	/** The requirements of a country in the order tutors see them; empty for a country without any. */
	@Transactional(readOnly = true)
	public List<RequirementPolicyView> list(CurrentUser user, String countryCode) {
		return rows(user, countryCode, "").stream().map(Row::view).toList();
	}

	/** Changes whether one requirement is mandatory and where it is listed; a value left out stays. */
	public RequirementPolicyView update(CurrentUser user, String countryCode, String code, RequirementPolicyUpdate r) {
		// every row of the country is locked, so two edits cannot together leave it without a mandatory document
		List<Row> all = rows(user, countryCode, " for update");
		Row before = all.stream()
			.filter((x) -> x.code().equals(code))
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("tutor.requirement_not_found"));
		boolean mandatory = (r.mandatory() != null) ? r.mandatory() : before.mandatory();
		int sortOrder = (r.sortOrder() != null) ? r.sortOrder() : before.sortOrder();
		if (before.mandatory() && !mandatory && before.requiresDocument()
				&& all.stream().noneMatch((x) -> !x.id().equals(before.id()) && x.mandatory() && x.requiresDocument())) {
			throw ApiException.conflict("tutor.requirement_last_mandatory");
		}
		boolean forMinors = (r.requiredForMinors() != null) ? r.requiredForMinors() : before.forMinors();
		if (forMinors && !before.requiresDocument()) {
			// without a document nothing can be accepted, so the requirement could never be met
			throw ApiException.badRequest("tutor.requirement_needs_document");
		}
		Row after = new Row(before.id(), before.code(), before.name(), mandatory, before.requiresDocument(), sortOrder, forMinors);
		if (!after.equals(before)) {
			this.jdbc.sql("update verification_requirements set is_mandatory = :mandatory, sort_order = :sort, required_for_minors = :minors where id = :id")
				.param("mandatory", mandatory)
				.param("sort", sortOrder)
				.param("minors", forMinors)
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
				.metadata("previousRequiredForMinors", before.forMinors()));
		}
		return after.view();
	}

	private List<Row> rows(CurrentUser user, String countryCode, String lock) {
		// the language of the request (the app's), like every other text of the server
		String language = LocaleContextHolder.getLocale().getLanguage().toLowerCase(Locale.ROOT);
		return this.jdbc.sql("""
				select id, code, coalesce(name_i18n ->> :lang, name_i18n ->> 'en', code) as name, is_mandatory, requires_document, sort_order,
				       required_for_minors
				  from verification_requirements where country_code = :country order by sort_order, code""" + lock)
			.param("lang", language)
			.param("country", countryCode)
			.query(TutorRequirementService::row)
			.list();
	}

}
