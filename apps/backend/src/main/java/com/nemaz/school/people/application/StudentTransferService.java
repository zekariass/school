package com.nemaz.school.people.application;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.ClassMemberships;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.identity.UserAccounts;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.people.StudentDeparture;
import com.nemaz.school.people.StudentDeparture.Departure;
import com.nemaz.school.people.StudentDeparture.Reason;
import com.nemaz.school.people.StudentReinstated;
import com.nemaz.school.people.StudentTransferred;
import com.nemaz.school.tenancy.FeatureService;
import com.nemaz.school.tenancy.TenantDirectory;
import com.nemaz.school.tenancy.TenantDirectory.SchoolRef;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transferred status (M35 step 6, D39, spec §134.6): <b>a status and nothing more</b>. A school administrator
 * ({@code school.students.manage}) marks a student TRANSFERRED with the date they left; the destination is not recorded and there
 * is no request, consent, records package or prior-school record. In one transaction:
 * <ul>
 * <li>the enrollment becomes TRANSFERRED ({@code left_on}, {@code left_reason = TRANSFERRED_SCHOOL});</li>
 * <li>class memberships end (LEFT_SCHOOL) and every live login code is revoked;</li>
 * <li>every {@link StudentDeparture} (the attendance credential, the ID cards) ends what is live, so a kept card is refused at its
 * next scan; the account is signed out everywhere unless the student has another live enrollment;</li>
 * <li>the guardians (ACTIVE, not custody-restricted links that allow notifications) get one generic notification with the school's
 * name only; the audit row has ids, the date and counts.</li>
 * </ul>
 * The global student identity and the guardian links are untouched (R-01, D13), so a receiving school can add the same child.
 * Unpaid fees never block it. {@link #reinstate} undoes it (audited): the student is ACTIVE again; class memberships, login codes
 * and cards are added again by hand.
 */
@Service
@Transactional
public class StudentTransferService {

	static final String NOTIFICATION = "STUDENT_ENROLMENT_CHANGED";

	private final JdbcClient jdbc;

	private final SchoolGate gate;

	private final ClassMemberships classes;

	private final LoginCodeService loginCodes;

	private final UserAccounts accounts;

	private final ObjectProvider<StudentDeparture> departures;

	private final GuardianAccess guardians;

	private final NotificationService notifications;

	private final TenantDirectory directory;

	private final FeatureService features;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	StudentTransferService(JdbcClient jdbc, SchoolGate gate, ClassMemberships classes, LoginCodeService loginCodes,
			UserAccounts accounts, ObjectProvider<StudentDeparture> departures, GuardianAccess guardians,
			NotificationService notifications, TenantDirectory directory, FeatureService features, AuditLog audit,
			ApplicationEventPublisher events, Clock clock) {
		this.jdbc = jdbc;
		this.gate = gate;
		this.classes = classes;
		this.loginCodes = loginCodes;
		this.accounts = accounts;
		this.departures = departures;
		this.guardians = guardians;
		this.notifications = notifications;
		this.directory = directory;
		this.features = features;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
	}

	/** Ends the enrollment as TRANSFERRED. 404 for an unknown student, 409 {@code student.not_enrolled} for one who is not enrolled. */
	public void markTransferred(CurrentUser actor, UUID schoolId, UUID studentId, LocalDate leftOn) {
		this.gate.require(actor, schoolId, Permissions.SCHOOL_STUDENTS_MANAGE);
		Enrollment enrollment = this.jdbc.sql("""
				select id, admission_on from school_students
				where school_id = :s and student_id = :st and status in ('PENDING', 'ACTIVE') for update""")
			.param("s", schoolId)
			.param("st", studentId)
			.query((rs, i) -> new Enrollment(Rows.uuid(rs, "id"), Rows.date(rs, "admission_on")))
			.optional()
			.orElseThrow(() -> known(schoolId, studentId) ? ApiException.conflict("student.not_enrolled")
					: ApiException.notFound("student.not_found"));
		LocalDate today = LocalDate.now(this.clock.withZone(zoneOf(schoolId)));
		LocalDate left = (leftOn != null) ? leftOn : today;
		if (left.isAfter(today) || (enrollment.admissionOn() != null && left.isBefore(enrollment.admissionOn()))) {
			throw ApiException.badRequest("student.invalid_left_date");
		}
		Set<UUID> recipients = recipients(studentId, actor.userId());
		this.jdbc.sql("""
				update school_students set status = 'TRANSFERRED', left_on = :left, left_reason = 'TRANSFERRED_SCHOOL', updated_at = now(),
				       version = version + 1 where id = :id""")
			.param("left", left)
			.param("id", enrollment.id())
			.update();
		int memberships = this.classes.endStudentMemberships(schoolId, studentId, "LEFT_SCHOOL", actor.userId());
		int codes = this.loginCodes.revokeAllForWithdrawal(schoolId, studentId, actor.userId());
		Departure departure = new Departure(schoolId, studentId, actor.userId(), Reason.TRANSFERRED);
		this.departures.orderedStream().forEach((d) -> d.studentLeft(departure));
		signOutWhenNowhere(studentId);
		notify(schoolId, enrollment.id(), recipients);
		this.events.publishEvent(new StudentTransferred(schoolId, studentId, enrollment.id(), left, actor.userId()));
		this.audit.record(AuditEntry.of("student.transfer", AuditOutcome.SUCCESS)
			.target("student", studentId)
			.school(schoolId)
			.metadata("enrollmentId", enrollment.id().toString())
			.metadata("leftOn", left.toString())
			.metadata("classMembershipsEnded", memberships)
			.metadata("loginCodesRevoked", codes)
			.metadata("guardiansNotified", recipients.size()));
	}

	/** Undoes the transfer: ACTIVE again. 409 {@code student.not_transferred} / {@code student.already_enrolled} / {@code student.limit_reached}. */
	public void reinstate(CurrentUser actor, UUID schoolId, UUID studentId) {
		this.gate.require(actor, schoolId, Permissions.SCHOOL_STUDENTS_MANAGE);
		UUID enrollmentId = this.jdbc.sql("""
				select id from school_students where school_id = :s and student_id = :st and status = 'TRANSFERRED'
				order by created_at desc, id desc limit 1 for update""")
			.param("s", schoolId)
			.param("st", studentId)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> known(schoolId, studentId) ? ApiException.conflict("student.not_transferred")
					: ApiException.notFound("student.not_found"));
		boolean live = this.jdbc.sql("select exists (select 1 from school_students where school_id = :s and student_id = :st and status in ('PENDING', 'ACTIVE'))")
			.param("s", schoolId)
			.param("st", studentId)
			.query(Boolean.class)
			.single();
		if (live) {
			throw ApiException.conflict("student.already_enrolled");
		}
		long active = this.jdbc.sql("select count(*) from school_students where school_id = :s and status in ('PENDING', 'ACTIVE')")
			.param("s", schoolId)
			.query(Long.class)
			.single();
		if (this.features.limit("max_students", schoolId).stream().anyMatch((limit) -> active >= limit)) {
			throw ApiException.conflict("student.limit_reached");
		}
		this.jdbc.sql("""
				update school_students set status = 'ACTIVE', left_on = null, left_reason = null, updated_at = now(),
				       version = version + 1 where id = :id""")
			.param("id", enrollmentId)
			.update();
		notify(schoolId, enrollmentId, recipients(studentId, actor.userId()));
		this.events.publishEvent(new StudentReinstated(schoolId, studentId, enrollmentId, actor.userId()));
		this.audit.record(AuditEntry.of("student.reinstate", AuditOutcome.SUCCESS)
			.target("student", studentId)
			.school(schoolId)
			.metadata("enrollmentId", enrollmentId.toString()));
	}

	/** Ends the departure of a withdrawn student the same way (cards and credentials), called by the withdrawal. */
	void departed(UUID schoolId, UUID studentId, UUID actorId, Reason reason) {
		Departure departure = new Departure(schoolId, studentId, actorId, reason);
		this.departures.orderedStream().forEach((d) -> d.studentLeft(departure));
	}

	private void signOutWhenNowhere(UUID studentId) {
		boolean other = this.jdbc.sql("select exists (select 1 from school_students where student_id = :st and status in ('PENDING', 'ACTIVE'))")
			.param("st", studentId)
			.query(Boolean.class)
			.single();
		if (!other) {
			this.accounts.signOutEverywhere(studentId);
		}
	}

	private Set<UUID> recipients(UUID studentId, UUID actorId) {
		Set<UUID> people = new LinkedHashSet<>();
		for (GuardianGrant grant : this.guardians.guardiansOf(studentId)) {
			if (grant.allows(GuardianPermission.RECEIVE_NOTIFICATIONS) && !grant.guardianId().equals(actorId)) {
				people.add(grant.guardianId());
			}
		}
		return people;
	}

	/** One generic notification: the school's name only, never a date, a destination, a reason or the child's name. */
	private void notify(UUID schoolId, UUID enrollmentId, Set<UUID> recipients) {
		if (recipients.isEmpty()) {
			return;
		}
		int version = this.jdbc.sql("select version from school_students where id = :id").param("id", enrollmentId).query(Integer.class).single();
		UUID source = UUID.nameUUIDFromBytes((enrollmentId + ":" + version).getBytes(StandardCharsets.UTF_8));
		Set<UUID> fresh = new LinkedHashSet<>();
		for (UUID recipient : recipients) {
			if (!this.notifications.alreadyNotified(recipient, NOTIFICATION, "school_student", source)) {
				fresh.add(recipient);
			}
		}
		if (fresh.isEmpty()) {
			return;
		}
		String school = this.directory.school(schoolId).map(SchoolRef::name).orElse("");
		this.notifications.notify(NotificationRequest.to(NOTIFICATION, fresh)
			.args(school)
			.school(schoolId)
			.source("school_student", source)
			.path("/children")
			.build());
	}

	private boolean known(UUID schoolId, UUID studentId) {
		return this.jdbc.sql("select exists (select 1 from school_students where school_id = :s and student_id = :st)")
			.param("s", schoolId)
			.param("st", studentId)
			.query(Boolean.class)
			.single();
	}

	private ZoneId zoneOf(UUID schoolId) {
		try {
			return this.directory.school(schoolId).map(SchoolRef::timezone).map(ZoneId::of).orElse(ZoneId.of("UTC"));
		}
		catch (RuntimeException ex) {
			return ZoneId.of("UTC");
		}
	}

	private record Enrollment(UUID id, LocalDate admissionOn) {
	}

}
