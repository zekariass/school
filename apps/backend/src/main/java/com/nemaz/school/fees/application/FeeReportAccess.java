package com.nemaz.school.fees.application;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.fees.application.FeeReportModels.Campus;
import com.nemaz.school.fees.application.FeeReportModels.ReportScope;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Who may ask for a fee report, and about whom (M31d): {@code school.fees.report}, held at the school (or above) for the
 * whole school, or at a campus for the students of that campus only. A campus grant does not cover the school, so a campus
 * administrator can never fall through to the school-wide answer. A student's campus is the one of their current enrolment
 * at the school (else their latest one); a student without a campus appears only in school-wide reports. Everybody else gets
 * the usual 404 (the school is not theirs) or 403 (a member without the permission), then 403 {@code fee.feature_disabled}.
 */
@Component
class FeeReportAccess {

	private final SchoolGate gate;

	private final AccessControl access;

	private final FeeAccess fees;

	private final JdbcClient jdbc;

	FeeReportAccess(SchoolGate gate, AccessControl access, FeeAccess fees, JdbcClient jdbc) {
		this.gate = gate;
		this.access = access;
		this.fees = fees;
		this.jdbc = jdbc;
	}

	/** The caller's reach: the whole school ({@code campuses} empty) or the students of {@code campuses}. */
	record Reach(UUID schoolId, List<Campus> campuses) {

		boolean schoolWide() {
			return this.campuses.isEmpty();
		}

		ReportScope scope() {
			return schoolWide() ? ReportScope.SCHOOL : ReportScope.CAMPUS;
		}

		List<UUID> campusIds() {
			return this.campuses.stream().map(Campus::id).toList();
		}

		/**
		 * The SQL condition (with a leading {@code and}) that keeps a row of {@code studentColumn} inside the caller's campuses;
		 * empty for the whole school. It needs the parameters {@code :s} (the school) and, for a campus, {@code :campuses}.
		 */
		String students(String studentColumn) {
			if (schoolWide()) {
				return "";
			}
			return " and (select ss.campus_id from school_students ss where ss.school_id = :s and ss.student_id = "
					+ studentColumn
					+ " order by (ss.status in ('PENDING', 'ACTIVE')) desc, ss.created_at desc, ss.id desc limit 1) in (:campuses)";
		}

	}

	Reach require(CurrentUser user, UUID schoolId) {
		if (!this.gate.can(user, schoolId, Permissions.SCHOOL_FEES_REPORT)) {
			List<Campus> campuses = campusesOf(user, schoolId);
			if (!campuses.isEmpty()) {
				this.fees.requireFeature(schoolId);
				return new Reach(schoolId, campuses);
			}
		}
		this.gate.require(user, schoolId, Permissions.SCHOOL_FEES_REPORT);
		this.fees.requireFeature(schoolId);
		return new Reach(schoolId, List.of());
	}

	/** 404 {@code fee.student_not_found} unless the student is or was a student of the school within the caller's reach. */
	void requireStudent(Reach reach, UUID studentId) {
		this.fees.requireSchoolStudent(reach.schoolId(), studentId);
		if (reach.schoolWide()) {
			return;
		}
		boolean inside = this.jdbc.sql("select exists (select 1 from users u where u.id = :st" + reach.students("u.id") + ")")
			.param("st", studentId)
			.param("s", reach.schoolId())
			.param("campuses", reach.campusIds())
			.query(Boolean.class)
			.single();
		if (!inside) {
			throw ApiException.notFound("fee.student_not_found");
		}
	}

	private List<Campus> campusesOf(CurrentUser user, UUID schoolId) {
		Set<UUID> held = this.access.accessible(user, Permissions.SCHOOL_FEES_REPORT).campusIds();
		if (held.isEmpty()) {
			return List.of();
		}
		return this.jdbc.sql("select id, name from campuses where school_id = :s and id in (:ids) order by name, id")
			.param("s", schoolId)
			.param("ids", held)
			.query((rs, i) -> new Campus(Rows.uuid(rs, "id"), rs.getString("name")))
			.list();
	}

}
