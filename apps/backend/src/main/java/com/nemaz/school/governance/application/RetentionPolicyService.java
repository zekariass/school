package com.nemaz.school.governance.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.SchoolMemberships;
import com.nemaz.school.governance.RetentionAction;
import com.nemaz.school.governance.RetentionPolicies;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Retention policies as data (M21a): resolution for the purge jobs ({@link RetentionPolicies}) and the platform's editing of the
 * rows. A school's own policy wins over its country's, which wins over the platform's; there is no fallback period in code (a
 * category without a policy is never purged). Categories are the codes the modules' {@link RetentionPurge} beans register.
 */
@Service
public class RetentionPolicyService implements RetentionPolicies {

	static final String ENABLED = "governance.retention.enabled";

	private final JdbcClient jdbc;

	private final SettingsService settings;

	private final CountryResolver countries;

	private final SchoolMemberships schools;

	private final ObjectProvider<RetentionPurge> purges;

	private final AuditLog audit;

	private final Clock clock;

	RetentionPolicyService(JdbcClient jdbc, SettingsService settings, CountryResolver countries, SchoolMemberships schools,
			ObjectProvider<RetentionPurge> purges, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.countries = countries;
		this.schools = schools;
		this.purges = purges;
		this.audit = audit;
		this.clock = clock;
	}

	// --- the port of the purge jobs ------------------------------------------------------------------------------------------

	@Override
	public boolean enabled(UUID schoolId) {
		return this.settings.getBoolean(ENABLED, (schoolId != null) ? SettingScope.school(schoolId) : SettingScope.platform());
	}

	@Override
	public Optional<RetentionRule> rule(String category, UUID schoolId) {
		String country = (schoolId != null) ? countryOf(schoolId) : null;
		return this.jdbc.sql("""
				select data_category, retention_days, action, legally_reviewed from retention_policies
				where data_category = :category
				  and (scope_type = 'PLATFORM'
				       or (scope_type = 'COUNTRY' and country_code = :country)
				       or (scope_type = 'SCHOOL' and school_id = :school))
				order by case scope_type when 'SCHOOL' then 0 when 'COUNTRY' then 1 else 2 end
				limit 1""")
			.param("category", category)
			.param("country", country)
			.param("school", schoolId)
			.query((rs, i) -> new RetentionRule(rs.getString(1), rs.getInt(2), RetentionAction.valueOf(rs.getString(3)), rs.getBoolean(4)))
			.optional();
	}

	@Override
	public Optional<RetentionRule> shortest(String category) {
		return this.jdbc.sql("""
				select data_category, retention_days, action, legally_reviewed from retention_policies
				where data_category = :category order by retention_days limit 1""")
			.param("category", category)
			.query((rs, i) -> new RetentionRule(rs.getString(1), rs.getInt(2), RetentionAction.valueOf(rs.getString(3)), rs.getBoolean(4)))
			.optional();
	}

	private String countryOf(UUID schoolId) {
		try {
			return this.countries.forSchool(schoolId).code();
		}
		catch (RuntimeException ex) {
			// an unknown school has no country policy: the platform's applies
			return null;
		}
	}

	// --- the categories the modules registered -------------------------------------------------------------------------------

	/** Every registered category with its module and action, sorted by code. */
	public Map<String, Category> categories() {
		Map<String, Category> all = new TreeMap<>();
		this.purges.orderedStream()
			.forEach((p) -> p.categories().forEach((code, action) -> all.put(code, new Category(code, p.module(), action))));
		return all;
	}

	@Schema(name = "RetentionCategory")
	public record Category(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String module,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) RetentionAction action) {
	}

	// --- the platform's administration -------------------------------------------------------------------------------------

	public enum ScopeType {

		PLATFORM, COUNTRY, SCHOOL

	}

	@Schema(name = "RetentionPolicy")
	public record Policy(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ScopeType scopeType, String countryCode, UUID schoolId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String category,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int retentionDays,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) RetentionAction action,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean legallyReviewed,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant updatedAt) {
	}

	@Schema(name = "RetentionPolicyList")
	public record PolicyList(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Policy> policies,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Category> categories,
			@Schema(description = "governance.retention.enabled at platform scope", requiredMode = Schema.RequiredMode.REQUIRED) boolean platformEnabled) {
	}

	/** A policy to set; the scope keys must match the scope type. */
	public record PolicyRequest(ScopeType scopeType, String countryCode, UUID schoolId, String category, Integer retentionDays,
			RetentionAction action, Boolean legallyReviewed) {
	}

	@Transactional(readOnly = true)
	public PolicyList list() {
		List<Policy> rows = this.jdbc.sql("""
				select id, scope_type, country_code, school_id, data_category, retention_days, action, legally_reviewed, updated_at
				from retention_policies order by data_category, case scope_type when 'PLATFORM' then 0 when 'COUNTRY' then 1 else 2 end,
				         country_code nulls first, school_id nulls first""")
			.query((rs, i) -> policy(rs))
			.list();
		return new PolicyList(rows, List.copyOf(categories().values()),
				this.settings.getBoolean(ENABLED, SettingScope.platform()));
	}

	private static Policy policy(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new Policy(rs.getObject("id", UUID.class), ScopeType.valueOf(rs.getString("scope_type")), rs.getString("country_code"),
				rs.getObject("school_id", UUID.class), rs.getString("data_category"), rs.getInt("retention_days"),
				RetentionAction.valueOf(rs.getString("action")), rs.getBoolean("legally_reviewed"),
				rs.getTimestamp("updated_at").toInstant());
	}

	/** Creates or replaces the policy of (category, scope). */
	@Transactional
	public Policy set(CurrentUser actor, PolicyRequest request) {
		if (request == null || request.scopeType() == null || request.category() == null || request.retentionDays() == null
				|| request.action() == null) {
			throw ApiException.badRequest("governance.policy_invalid");
		}
		Category category = categories().get(request.category());
		if (category == null) {
			throw ApiException.unprocessable("governance.unknown_category");
		}
		if (category.action() != request.action()) {
			throw ApiException.unprocessable("governance.action_not_supported");
		}
		int days = request.retentionDays();
		if (days < 1 || days > 36500) {
			throw ApiException.badRequest("governance.retention_days_invalid");
		}
		String country = null;
		UUID school = null;
		switch (request.scopeType()) {
			case PLATFORM -> {
				if (request.countryCode() != null || request.schoolId() != null) {
					throw ApiException.badRequest("governance.policy_invalid");
				}
			}
			case COUNTRY -> {
				if (request.countryCode() == null || request.schoolId() != null || !request.countryCode().matches("^[A-Z]{2}$")) {
					throw ApiException.badRequest("governance.policy_invalid");
				}
				country = knownCountry(request.countryCode());
			}
			case SCHOOL -> {
				if (request.schoolId() == null || request.countryCode() != null) {
					throw ApiException.badRequest("governance.policy_invalid");
				}
				if (!this.schools.schoolExists(request.schoolId())) {
					throw ApiException.notFound("school.not_found");
				}
				school = request.schoolId();
			}
		}
		boolean reviewed = Boolean.TRUE.equals(request.legallyReviewed());
		Timestamp now = Timestamp.from(this.clock.instant());
		UUID id = this.jdbc.sql("""
				select id from retention_policies where data_category = :category and scope_type = :scope
				  and country_code is not distinct from :country and school_id is not distinct from :school for update""")
			.param("category", category.code())
			.param("scope", request.scopeType().name())
			.param("country", country)
			.param("school", school)
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (id == null) {
			try {
				id = this.jdbc.sql("""
						insert into retention_policies (scope_type, country_code, school_id, data_category, retention_days, action,
						                                legally_reviewed, updated_by, created_at, updated_at)
						values (:scope, :country, :school, :category, :days, :action, :reviewed, :actor, :now, :now) returning id""")
					.param("scope", request.scopeType().name())
					.param("country", country)
					.param("school", school)
					.param("category", category.code())
					.param("days", days)
					.param("action", request.action().name())
					.param("reviewed", reviewed)
					.param("actor", actor.userId())
					.param("now", now)
					.query(UUID.class)
					.single();
			}
			catch (DuplicateKeyException ex) {
				throw ApiException.conflict("governance.policy_changed");
			}
		}
		else {
			this.jdbc.sql("""
					update retention_policies set retention_days = :days, action = :action, legally_reviewed = :reviewed,
					  updated_by = :actor, updated_at = :now, version = version + 1 where id = :id""")
				.param("days", days)
				.param("action", request.action().name())
				.param("reviewed", reviewed)
				.param("actor", actor.userId())
				.param("now", now)
				.param("id", id)
				.update();
		}
		this.audit.record(AuditEntry.of("governance.retention_policy.set", AuditOutcome.SUCCESS)
			.target("retention_policy", id)
			.school(school)
			.metadata("category", category.code())
			.metadata("scopeType", request.scopeType().name())
			.metadata("countryCode", country)
			.metadata("retentionDays", days)
			.metadata("action", request.action().name())
			.metadata("legallyReviewed", reviewed));
		return get(id);
	}

	/** Removes a country or school policy (the platform policy of a category can be changed, not removed). */
	@Transactional
	public void delete(CurrentUser actor, UUID id) {
		Policy policy = this.jdbc.sql("""
				select id, scope_type, country_code, school_id, data_category, retention_days, action, legally_reviewed, updated_at
				from retention_policies where id = :id for update""")
			.param("id", id)
			.query((rs, i) -> policy(rs))
			.optional()
			.orElseThrow(() -> ApiException.notFound("governance.policy_not_found"));
		if (policy.scopeType() == ScopeType.PLATFORM) {
			throw ApiException.conflict("governance.platform_policy_required");
		}
		this.jdbc.sql("delete from retention_policies where id = :id").param("id", id).update();
		this.audit.record(AuditEntry.of("governance.retention_policy.delete", AuditOutcome.SUCCESS)
			.target("retention_policy", id)
			.school(policy.schoolId())
			.metadata("category", policy.category())
			.metadata("scopeType", policy.scopeType().name())
			.metadata("countryCode", policy.countryCode()));
	}

	private Policy get(UUID id) {
		return this.jdbc.sql("""
				select id, scope_type, country_code, school_id, data_category, retention_days, action, legally_reviewed, updated_at
				from retention_policies where id = :id""")
			.param("id", id)
			.query((rs, i) -> policy(rs))
			.single();
	}

	private String knownCountry(String code) {
		try {
			return this.countries.forCountry(code).code();
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.unprocessable("governance.unknown_country");
		}
	}

	// --- the school's read-only view --------------------------------------------------------------------------------------

	@Schema(name = "SchoolRetentionPolicy")
	public record EffectivePolicy(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String category,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String module,
			@Schema(description = "absent when the category has no policy (its data is never purged)") Integer retentionDays,
			RetentionAction action,
			@Schema(description = "which policy applies: SCHOOL, COUNTRY or PLATFORM; absent without a policy") ScopeType source,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean legallyReviewed) {
	}

	@Schema(name = "SchoolRetentionPolicies")
	public record SchoolPolicies(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<EffectivePolicy> policies,
			@Schema(description = "whether purges run for the school's data (governance.retention.enabled)", requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled) {
	}

	@Transactional(readOnly = true)
	public SchoolPolicies forSchool(UUID schoolId) {
		String country = countryOf(schoolId);
		List<EffectivePolicy> rows = new ArrayList<>();
		for (Category category : categories().values()) {
			EffectivePolicy row = this.jdbc.sql("""
					select retention_days, action, legally_reviewed, scope_type from retention_policies
					where data_category = :category
					  and (scope_type = 'PLATFORM' or (scope_type = 'COUNTRY' and country_code = :country)
					       or (scope_type = 'SCHOOL' and school_id = :school))
					order by case scope_type when 'SCHOOL' then 0 when 'COUNTRY' then 1 else 2 end limit 1""")
				.param("category", category.code())
				.param("country", country)
				.param("school", schoolId)
				.query((rs, i) -> new EffectivePolicy(category.code(), category.module(), rs.getInt(1),
						RetentionAction.valueOf(rs.getString(2)), ScopeType.valueOf(rs.getString(4)), rs.getBoolean(3)))
				.optional()
				.orElse(new EffectivePolicy(category.code(), category.module(), null, null, null, false));
			rows.add(row);
		}
		return new SchoolPolicies(rows, enabled(schoolId));
	}

}
