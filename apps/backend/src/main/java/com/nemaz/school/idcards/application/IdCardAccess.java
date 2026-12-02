package com.nemaz.school.idcards.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.tenancy.FeatureService;
import com.nemaz.school.tenancy.TenantDirectory;
import com.nemaz.school.tenancy.TenantDirectory.SchoolRef;

import org.springframework.stereotype.Component;

/**
 * The access rules of the ID cards, in one place. The 404-or-403 rule of school-scoped endpoints: a school the caller cannot see is
 * 404 {@code school.not_found}; a member without {@code school.idcards.manage} gets 403; a school without the feature gets 403
 * {@code idcard.feature_disabled} (after the permission check, so the flag is not revealed to strangers). The student and their
 * guardians read their own card through {@code /me} without the permission, while the school has the feature.
 */
@Component
public class IdCardAccess {

	static final String FEATURE = "idcards";

	private final SchoolGate gate;

	private final FeatureService features;

	private final TenantDirectory directory;

	private final Clock clock;

	IdCardAccess(SchoolGate gate, FeatureService features, TenantDirectory directory, Clock clock) {
		this.gate = gate;
		this.features = features;
		this.directory = directory;
		this.clock = clock;
	}

	public boolean enabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

	public boolean canManage(CurrentUser user, UUID schoolId) {
		return this.gate.can(user, schoolId, Permissions.SCHOOL_IDCARDS_MANAGE);
	}

	/** The permission (404 when the school is not visible, 403 for members without it), then the flag. */
	void requireManage(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_IDCARDS_MANAGE);
		if (!enabled(schoolId)) {
			throw ApiException.forbidden("idcard.feature_disabled");
		}
	}

	ZoneId zoneOf(UUID schoolId) {
		try {
			return this.directory.school(schoolId).map(SchoolRef::timezone).map(ZoneId::of).orElse(ZoneId.of("UTC"));
		}
		catch (RuntimeException ex) {
			return ZoneId.of("UTC");
		}
	}

	LocalDate today(UUID schoolId) {
		return LocalDate.now(this.clock.withZone(zoneOf(schoolId)));
	}

	String schoolName(UUID schoolId) {
		return this.directory.school(schoolId).map(SchoolRef::name).orElse("");
	}

}
