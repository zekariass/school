package com.nemaz.school.people.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.UUID;

import com.nemaz.school.academic.StudentGraduations;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.identity.UserAccounts;
import com.nemaz.school.people.StudentGraduated;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends the enrollment of students who finished the final grade (the year-end rollover of the academic module, via its
 * {@code SchoolPeople} port): ACTIVE becomes GRADUATED with {@code left_on}, their login codes are revoked and, when they have no
 * other live enrollment, the account is signed out everywhere. Class memberships are ended by the caller (academic owns them).
 * Idempotent: a student who is not ACTIVE is left alone.
 */
@Service
@Transactional
class StudentGraduation implements StudentGraduations {

	private final JdbcClient jdbc;

	private final LoginCodeService loginCodes;

	private final UserAccounts accounts;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	StudentGraduation(JdbcClient jdbc, LoginCodeService loginCodes, UserAccounts accounts, AuditLog audit,
			ApplicationEventPublisher events, Clock clock) {
		this.jdbc = jdbc;
		this.loginCodes = loginCodes;
		this.accounts = accounts;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
	}

	@Override
	public int graduate(UUID schoolId, Collection<UUID> studentIds, UUID actorId) {
		int graduated = 0;
		for (UUID studentId : studentIds) {
			UUID enrollmentId = this.jdbc.sql("""
					update school_students set status = 'GRADUATED', left_on = :today, left_reason = 'GRADUATED', updated_at = now(),
					       version = version + 1
					where school_id = :s and student_id = :st and status = 'ACTIVE' returning id""")
				.param("today", LocalDate.now(this.clock))
				.param("s", schoolId)
				.param("st", studentId)
				.query(UUID.class)
				.optional()
				.orElse(null);
			if (enrollmentId == null) {
				continue;
			}
			graduated++;
			int codes = this.loginCodes.revokeAllForGraduation(schoolId, studentId, actorId);
			boolean otherEnrollment = this.jdbc
				.sql("select exists (select 1 from school_students where student_id = :st and status in ('PENDING', 'ACTIVE'))")
				.param("st", studentId)
				.query(Boolean.class)
				.single();
			if (!otherEnrollment) {
				this.accounts.signOutEverywhere(studentId);
			}
			this.events.publishEvent(new StudentGraduated(schoolId, studentId, enrollmentId, actorId));
			this.audit.record(AuditEntry.of("student.graduate", AuditOutcome.SUCCESS)
				.target("student", studentId)
				.school(schoolId)
				.metadata("loginCodesRevoked", codes));
		}
		return graduated;
	}

}
