package com.nemaz.school.reportcards.application;

import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.tenancy.FeatureService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * The access rules of report cards and transcripts, in one place. A school the caller cannot see is 404, a member without the
 * permission 403, then the flag (403 {@code reportcards.feature_disabled}, after the permission checks so that strangers do not
 * learn it).
 * <ul>
 * <li><b>Prepare, replace, revoke, print:</b> {@code school.reportcards.issue}. <b>Sign:</b> {@code school.reportcards.sign}, never
 * one's own preparation. <b>Read the registry and issued PDFs as staff:</b> {@code school.grading.read} or {@code .manage}, or one
 * of the two above. A teacher has none of these.</li>
 * <li><b>Families</b> read the issued documents of one student: the student themself, or a guardian whose link is ACTIVE, not
 * custody-restricted and allows academics, read on every request; the student ACTIVE, TRANSFERRED or GRADUATED in the school.</li>
 * </ul>
 */
@Component
public class DocumentAccess {

	static final String FEATURE = "reportcards";

	private static final String FAMILY_STATUSES = "('ACTIVE', 'TRANSFERRED', 'GRADUATED')";

	private final SchoolGate gate;

	private final FeatureService features;

	private final GuardianAccess guardians;

	private final JdbcClient jdbc;

	DocumentAccess(SchoolGate gate, FeatureService features, GuardianAccess guardians, JdbcClient jdbc) {
		this.gate = gate;
		this.features = features;
		this.guardians = guardians;
		this.jdbc = jdbc;
	}

	boolean enabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

	void requireEnabled(UUID schoolId) {
		if (!enabled(schoolId)) {
			throw ApiException.forbidden("reportcards.feature_disabled");
		}
	}

	boolean canIssue(CurrentUser user, UUID schoolId) {
		return this.gate.can(user, schoolId, Permissions.SCHOOL_REPORTCARDS_ISSUE);
	}

	boolean canSign(CurrentUser user, UUID schoolId) {
		return this.gate.can(user, schoolId, Permissions.SCHOOL_REPORTCARDS_SIGN);
	}

	boolean canReadAll(CurrentUser user, UUID schoolId) {
		return canIssue(user, schoolId) || canSign(user, schoolId) || this.gate.can(user, schoolId, Permissions.SCHOOL_GRADING_READ)
				|| this.gate.can(user, schoolId, Permissions.SCHOOL_GRADING_MANAGE);
	}

	void requireIssue(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_REPORTCARDS_ISSUE);
		requireEnabled(schoolId);
	}

	void requireSign(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_REPORTCARDS_SIGN);
		requireEnabled(schoolId);
	}

	/** Preparing or approving: either permission. */
	void requireIssueOrSign(CurrentUser user, UUID schoolId) {
		if (!canSign(user, schoolId)) {
			this.gate.require(user, schoolId, Permissions.SCHOOL_REPORTCARDS_ISSUE);
		}
		else {
			this.gate.require(user, schoolId, Permissions.SCHOOL_REPORTCARDS_SIGN);
		}
		requireEnabled(schoolId);
	}

	void requireReadAll(CurrentUser user, UUID schoolId) {
		requireStaffReader(user, schoolId);
		requireEnabled(schoolId);
	}

	/** Like {@link #requireReadAll} without the flag, for the capabilities that tell a menu the flag is off. */
	void requireStaffReader(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
		if (!canReadAll(user, schoolId)) {
			throw new AccessDeniedException("Missing " + Permissions.SCHOOL_GRADING_READ);
		}
	}

	/** True when the user may read the issued documents of this student of this school as the student or their guardian. */
	boolean isFamilyOf(UUID userId, UUID schoolId, UUID studentId) {
		if (!userId.equals(studentId) && !this.guardians.can(userId, studentId, GuardianPermission.VIEW_ACADEMICS)) {
			return false;
		}
		return this.jdbc.sql("select exists (select 1 from school_students where school_id = :school and student_id = :student and status in "
				+ FAMILY_STATUSES + ")")
			.param("school", schoolId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
	}

	/**
	 * The student whose documents the caller reads or asks for: themself ({@code studentId} absent or their own) or a child they
	 * guard. Anything else is 404 {@code reportcards.student_not_found}, as for an unknown id. Then the flag.
	 */
	UUID familyStudent(CurrentUser user, UUID schoolId, UUID studentId) {
		UUID student = (studentId != null) ? studentId : user.userId();
		if (!isFamilyOf(user.userId(), schoolId, student)) {
			throw ApiException.notFound("reportcards.student_not_found");
		}
		requireEnabled(schoolId);
		return student;
	}

}
