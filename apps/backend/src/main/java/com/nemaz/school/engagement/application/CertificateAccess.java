package com.nemaz.school.engagement.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.tenancy.FeatureService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who may manage certificate templates and art and who may print a certificate (rule book C2, C3). The answers come from
 * {@link EngagementAccess} (the same people who may see a student's school points, narrowed); no rule of another module is restated.
 * <ul>
 * <li><b>Manage</b> ({@code school.points.manage}, then the feature {@code certificates}): 404 for those who cannot see the school, 403 for
 * members without the permission, 403 {@code certificate.feature_disabled} when the school does not have the feature.</li>
 * <li><b>Print a student's certificate:</b> holders of {@code school.points.read} or {@code school.points.manage}; a teacher who teaches the
 * student (or may teach a class the student earned points in); the student and their ACTIVE, not custody-restricted guardians with
 * {@code VIEW_ACADEMICS} only while {@code engagement.certificates.families_enabled} is on. Everybody else gets what
 * {@link EngagementAccess#studentDenied} answers.</li>
 * </ul>
 */
@Component
@Transactional(readOnly = true)
class CertificateAccess {

	static final String FEATURE = "certificates";

	private final EngagementAccess access;

	private final EngagementSettings settings;

	private final FeatureService features;

	private final JdbcClient jdbc;

	CertificateAccess(EngagementAccess access, EngagementSettings settings, FeatureService features, JdbcClient jdbc) {
		this.access = access;
		this.settings = settings;
		this.features = features;
		this.jdbc = jdbc;
	}

	boolean enabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

	/** 403 {@code certificate.feature_disabled} (asked after the access check). */
	void requireFeature(UUID schoolId) {
		if (!enabled(schoolId)) {
			throw ApiException.forbidden("certificate.feature_disabled");
		}
	}

	/** 404/403 unless the caller holds {@code school.points.manage} at the school; then the feature must be on. */
	void requireManage(CurrentUser user, UUID schoolId) {
		this.access.gate().require(user, schoolId, Permissions.SCHOOL_POINTS_MANAGE);
		requireFeature(schoolId);
	}

	boolean canManage(CurrentUser user, UUID schoolId) {
		return this.access.pointsManager(user, schoolId);
	}

	/** 404/403 unless the caller may print this student's certificates (C3). */
	void requireMayPrint(CurrentUser user, UUID schoolId, UUID studentId) {
		if (!mayPrint(user, schoolId, studentId)) {
			throw this.access.studentDenied(user, schoolId, studentId);
		}
	}

	/** C3 for one student, without throwing. */
	boolean mayPrint(CurrentUser user, UUID schoolId, UUID studentId) {
		if (!this.access.knownStudent(schoolId, studentId)) {
			return false;
		}
		if (this.access.pointsReader(user, schoolId)) {
			return true;
		}
		boolean family = user.userId().equals(studentId)
				|| this.access.guardians().can(user.userId(), studentId, GuardianPermission.VIEW_ACADEMICS);
		if (family && this.settings.certificatesForFamilies(schoolId)) {
			return true;
		}
		if (this.access.memberships().teachesStudent(schoolId, user.userId(), studentId)) {
			return true;
		}
		// a teacher of a class in which the student earned points (the points view lets them see those points)
		List<UUID> classes = this.jdbc.sql("select distinct class_id from point_transactions where student_id = :st and school_id = :s and class_id is not null")
			.param("st", studentId)
			.param("s", schoolId)
			.query(UUID.class)
			.list();
		for (UUID classId : classes) {
			if (this.access.classes().canTeach(user, classId)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * May the caller print certificates of this school at all (the question behind reading the school's art, C5.3): the school's points
	 * managers and readers, its active teachers, and, while families may print, its students and the guardians of its students.
	 */
	boolean mayPrintInSchool(CurrentUser user, UUID schoolId) {
		if (this.access.pointsReader(user, schoolId) || this.access.activeTeacher(user, schoolId)) {
			return true;
		}
		if (!this.settings.certificatesForFamilies(schoolId)) {
			return false;
		}
		if (this.access.activeStudentOfSchool(schoolId, user.userId())) {
			return true;
		}
		Set<UUID> children = new LinkedHashSet<>();
		for (GuardianGrant grant : this.access.guardians().childrenOf(user.userId())) {
			if (grant.allows(GuardianPermission.VIEW_ACADEMICS)) {
				children.add(grant.studentId());
			}
		}
		return !children.isEmpty() && !this.access.people().activeStudents(schoolId, children).isEmpty();
	}

	/** The flag clients use: the feature and badges are on and the caller may print this student's certificates. */
	boolean available(CurrentUser user, UUID schoolId, UUID studentId) {
		return enabled(schoolId) && this.settings.badges(schoolId) && mayPrint(user, schoolId, studentId);
	}

	/** The flag of the class overview: the feature and badges are on (the caller already teaches the class). */
	boolean sheetAvailable(UUID schoolId) {
		return enabled(schoolId) && this.settings.badges(schoolId);
	}

	boolean badgesEnabled(UUID schoolId) {
		return this.settings.badges(schoolId);
	}

}
