package com.nemaz.school.timetable.application;

import java.time.LocalDate;
import java.util.Collection;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.timetable.application.TimetableModels.VersionStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads of the rows the timetable services check before they write: versions, and the school's own campuses, classes, teachers and rooms. */
@Component
class TimetableLookups {

	/** A version as the rules need it. */
	record VersionRow(UUID id, UUID schoolId, UUID campusId, UUID academicYearId, UUID bellScheduleId, int versionNo, String name,
			VersionStatus status, LocalDate effectiveFrom, LocalDate effectiveTo) {
	}

	private final JdbcClient jdbc;

	TimetableLookups(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** The version of the school, locked for update when asked; 404 {@code timetable.version_not_found} otherwise. */
	VersionRow version(UUID schoolId, UUID versionId, boolean lock) {
		return this.jdbc.sql("""
				select id, school_id, campus_id, academic_year_id, bell_schedule_id, version_no, name, status, effective_from, effective_to
				from timetable_versions where id = :id and school_id = :school""" + (lock ? " for update" : ""))
			.param("id", versionId)
			.param("school", schoolId)
			.query((rs, i) -> new VersionRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "campus_id"),
					Rows.uuid(rs, "academic_year_id"), Rows.uuid(rs, "bell_schedule_id"), rs.getInt("version_no"), rs.getString("name"),
					VersionStatus.valueOf(rs.getString("status")), Rows.date(rs, "effective_from"), Rows.date(rs, "effective_to")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("timetable.version_not_found"));
	}

	/** The version, locked, which must still be a DRAFT (409 {@code timetable.version_not_draft}). */
	VersionRow draft(UUID schoolId, UUID versionId) {
		VersionRow version = version(schoolId, versionId, true);
		if (version.status() != VersionStatus.DRAFT) {
			throw ApiException.conflict("timetable.version_not_draft");
		}
		return version;
	}

	void requireCampus(UUID schoolId, UUID campusId) {
		if (campusId != null && !exists("campuses", schoolId, campusId, "status = 'ACTIVE'")) {
			throw ApiException.badRequest("timetable.campus_invalid");
		}
	}

	void requireYear(UUID schoolId, UUID yearId) {
		if (yearId != null && !exists("academic_years", schoolId, yearId, "true")) {
			throw ApiException.badRequest("timetable.academic_year_invalid");
		}
	}

	private boolean exists(String table, UUID schoolId, UUID id, String extra) {
		return this.jdbc.sql("select exists (select 1 from " + table + " where id = :id and school_id = :school and " + extra + ")")
			.param("id", id)
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	/** True when every user is an ACTIVE teacher (staff of type TEACHER) of the school. */
	boolean allActiveTeachers(UUID schoolId, Collection<UUID> userIds) {
		if (userIds.isEmpty()) {
			return true;
		}
		long found = this.jdbc.sql("""
				select count(distinct user_id) from school_staff
				where school_id = :school and user_id in (:users) and staff_type = 'TEACHER' and status = 'ACTIVE'""")
			.param("school", schoolId)
			.param("users", userIds)
			.query(Long.class)
			.single();
		return found == userIds.stream().distinct().count();
	}

}
