package com.nemaz.school.library.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.library.application.LibraryModels.Capabilities;
import com.nemaz.school.library.application.LibraryRows.ResourceRow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may ask for, contribute to and manage a school's library. The 404-or-403 rule of school-scoped endpoints: a school the
 * caller does not belong to (and does not manage the library of) is 404 {@code school.not_found}, exactly as for an unknown id; a
 * member without the right gets 403; a school without the {@code library} feature gets 403 {@code library.feature_disabled}
 * (after the membership check, so the flag is not revealed to strangers).
 *
 * <p>
 * <b>Contribute</b>: ACTIVE school staff (teachers and the like) and library managers. <b>Manage</b>:
 * {@code school.library.manage}. <b>Edit one resource</b>: its creator while still staff of the school or a manager, never while a
 * moderation case holds it back. Students and guardians read only.
 */
@Component
@Transactional(readOnly = true)
public class LibraryAccess {

	private final SchoolGate gate;

	private final LibraryVisibility visibility;

	private final JdbcClient jdbc;

	LibraryAccess(SchoolGate gate, LibraryVisibility visibility, JdbcClient jdbc) {
		this.gate = gate;
		this.visibility = visibility;
		this.jdbc = jdbc;
	}

	public boolean featureEnabled(UUID schoolId) {
		return this.visibility.featureEnabled(schoolId);
	}

	public void requireFeature(UUID schoolId) {
		if (!featureEnabled(schoolId)) {
			throw ApiException.forbidden("library.feature_disabled");
		}
	}

	public boolean manager(CurrentUser user, UUID schoolId) {
		return this.gate.can(user, schoolId, Permissions.SCHOOL_LIBRARY_MANAGE);
	}

	public boolean staff(CurrentUser user, UUID schoolId) {
		return this.jdbc.sql("select exists (select 1 from school_staff where school_id = :school and user_id = :user and status = 'ACTIVE')")
			.param("school", schoolId)
			.param("user", user.userId())
			.query(Boolean.class)
			.single();
	}

	public boolean canContribute(CurrentUser user, UUID schoolId) {
		return manager(user, schoolId) || staff(user, schoolId);
	}

	/** Reading the library of a school: members (student, staff, guardian) and managers. */
	public void requireMember(CurrentUser user, UUID schoolId) {
		if (!this.visibility.isMember(user, schoolId)) {
			throw ApiException.notFound("school.not_found");
		}
		requireFeature(schoolId);
	}

	/** Creating resources, collections and so on: staff and managers. */
	public void requireContributor(CurrentUser user, UUID schoolId) {
		requireMember(user, schoolId);
		if (!canContribute(user, schoolId)) {
			throw ApiException.forbidden("library.contribute_denied");
		}
	}

	/** Categories and the other manager-only actions: the permission (404 for a stranger, 403 for a member), then the flag. */
	public void requireManager(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_LIBRARY_MANAGE);
		requireFeature(schoolId);
	}

	/** Whether the user may change this resource (they can read it): the creator who still may contribute, or a manager. */
	boolean canEdit(CurrentUser user, ResourceRow row) {
		if (row.deleted() || row.hidden()) {
			return false;
		}
		return manager(user, row.schoolId()) || (row.createdBy().equals(user.userId()) && staff(user, row.schoolId()));
	}

	/** What the signed-in person may do in this school's library (404 for a stranger, 403 while the library is off). */
	public Capabilities capabilities(CurrentUser user, UUID schoolId) {
		requireMember(user, schoolId);
		boolean manager = manager(user, schoolId);
		boolean contribute = manager || staff(user, schoolId);
		return new Capabilities(contribute, manager, manager, LibraryModels.RESOURCE_TYPES.stream().sorted().toList(),
				LibraryModels.LICENSE_TYPES.stream().sorted().toList(), List.copyOf(LibraryModels.OPEN_LICENSES.stream().sorted().toList()));
	}

}
