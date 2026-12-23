package com.nemaz.school.curriculum.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.curriculum.application.CurriculumModels.Capabilities;
import com.nemaz.school.curriculum.application.CurriculumModels.MasteryScope;
import com.nemaz.school.curriculum.application.CurriculumSchools.SchoolInfo;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Who may browse a school's curriculum: the people who tag things, that is ACTIVE staff of the school (teachers, administrators,
 * support staff) and holders of {@code school.curriculum.manage} over it. Students and guardians never browse it. The order of
 * refusals is the usual one: 404 for somebody who cannot see the school at all, then 403 while the feature is off, then 403
 * for a member who is not staff.
 */
@Component
public class CurriculumAccess {

	private final SchoolGate gate;

	private final CurriculumSettings settings;

	private final CurriculumSchools schools;

	private final JdbcClient jdbc;

	private final Mastery mastery;

	CurriculumAccess(SchoolGate gate, CurriculumSettings settings, CurriculumSchools schools, JdbcClient jdbc, Mastery mastery) {
		this.mastery = mastery;
		this.gate = gate;
		this.settings = settings;
		this.schools = schools;
		this.jdbc = jdbc;
	}

	/** The school the caller may browse the curriculum of. */
	public SchoolInfo requireBrowse(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
		if (!this.settings.featureEnabled(schoolId)) {
			throw ApiException.forbidden("curriculum.feature_disabled");
		}
		if (!canBrowse(user, schoolId)) {
			throw ApiException.forbidden("curriculum.staff_only");
		}
		return this.schools.find(schoolId).orElseThrow(() -> ApiException.notFound("school.not_found"));
	}

	/**
	 * The school the caller may change the curriculum settings of (adoption, mapping): {@code school.curriculum.manage}. The order
	 * of refusals: 404 for somebody who cannot see the school, 403 while the feature is off, 403 without the permission.
	 */
	public SchoolInfo requireManage(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
		if (!this.settings.featureEnabled(schoolId)) {
			throw ApiException.forbidden("curriculum.feature_disabled");
		}
		if (!this.gate.can(user, schoolId, Permissions.SCHOOL_CURRICULUM_MANAGE)) {
			throw new org.springframework.security.access.AccessDeniedException("Missing " + Permissions.SCHOOL_CURRICULUM_MANAGE);
		}
		return this.schools.find(schoolId).orElseThrow(() -> ApiException.notFound("school.not_found"));
	}

	/** What the caller may do; 404 for somebody who cannot see the school. Never throws for a feature that is off. */
	public Capabilities capabilities(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
		if (!this.settings.featureEnabled(schoolId)) {
			return new Capabilities(false, false, false, false, List.of());
		}
		List<MasteryScope> scopes = this.mastery.masteryScopes(user.userId(), schoolId);
		return new Capabilities(true, canBrowse(user, schoolId), this.gate.can(user, schoolId, Permissions.SCHOOL_CURRICULUM_MANAGE),
				!scopes.isEmpty(), scopes);
	}

	private boolean canBrowse(CurrentUser user, UUID schoolId) {
		return this.gate.can(user, schoolId, Permissions.SCHOOL_CURRICULUM_MANAGE) || activeStaff(user.userId(), schoolId);
	}

	private boolean activeStaff(UUID userId, UUID schoolId) {
		return this.jdbc.sql("select exists (select 1 from school_staff where school_id = :school and user_id = :user and status = 'ACTIVE')")
			.param("school", schoolId)
			.param("user", userId)
			.query(Boolean.class)
			.single();
	}

}
