package com.nemaz.school.attendance.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The attendance module's data-subject hook (M21b; U-18, U-38 (1)). The module holds, for a student: the roll marks, the absence
 * reports a guardian filed (health data: a reason code and a note), the QR card credentials and the append-only ledger of QR
 * check-ins and their removals; for a staff member: the staff attendance records, their append-only corrections, their QR
 * credentials and check-ins; and for a teacher or manager the rolls and QR sessions they opened.
 * <ul>
 * <li><b>Export</b>, the person's own data only: a student's marks (date, status, minutes late, source; <b>not the teacher's
 * note</b>), the absence reports about them (dates, reason code, status and the guardian's note), their cards (dates and why a
 * card ended; never the token or its hash) and check-ins; as the reporter, the reports they filed; as a staff member, their
 * attendance records (day, status, times, method), their check-ins and the status changes of their corrections (never the
 * manager's reason text); as a teacher, the rolls they took (class, date, slot, time). Never another child's mark, the roll of
 * the class, or a classmate's check-in.</li>
 * <li><b>Erasure of a student:</b> the marks, the absence reports, the card credentials, the check-ins and their removals are
 * deleted (the check-in ledger through the database purge function that {@link AttendanceLedgerErasure} calls); rows of a school under a
 * legal hold stay ({@code LEGAL_HOLD}). The roll itself (who took it, when) is the class's record and stays.</li>
 * <li><b>Erasure of a reporter:</b> the notes of the absence reports they filed are cleared; the report (dates, code, status)
 * stays as the child's record.</li>
 * <li><b>Erasure of a staff member:</b> the notes of their attendance records are cleared and their QR credentials revoked; the
 * records, corrections and check-ins stay as the school's attendance record of an employee ({@link RetainedReason#LEGAL_RECORD}:
 * they hold a day, a status and times against an id whose account is anonymized; counsel decides their period, U-18). The
 * rolls a teacher took and the check-ins they scanned stay for the same reason. Idempotent. Runs after the ID card hook (which
 * ends cards and their credentials) because of {@link #order()}.</li>
 * </ul>
 */
@Component
class AttendanceDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final AttendanceLedgerErasure ledger;

	private final Clock clock;

	AttendanceDataSubject(JdbcClient jdbc, AttendanceLedgerErasure ledger, Clock clock) {
		this.jdbc = jdbc;
		this.ledger = ledger;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "attendance";
	}

	@Override
	public int order() {
		return 100;
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID u = subject.userId();
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "marks", ExportRows.list(this.jdbc, """
				select r.class_id, r.school_id, r.attendance_date, s.slot, r.status, r.minutes_late, r.source, r.recorded_at
				from attendance_records r join attendance_sessions s on s.id = r.attendance_session_id and s.school_id = r.school_id
				where r.student_id = :u order by r.attendance_date, r.recorded_at, r.id""", "u", u));
		ExportRows.putIfAny(data, "absenceReportsAboutYou", ExportRows.list(this.jdbc, """
				select id, school_id, from_date, to_date, reason_code, note, status, created_at from absence_reports
				where student_id = :u order by created_at, id""", "u", u));
		ExportRows.putIfAny(data, "absenceReportsYouFiled", ExportRows.list(this.jdbc, """
				select id, school_id, from_date, to_date, reason_code, note, status, created_at from absence_reports
				where reported_by = :u and student_id <> :u order by created_at, id""", "u", u));
		ExportRows.putIfAny(data, "cards", ExportRows.list(this.jdbc, """
				select id, school_id, issued_at, expires_at, revoked_at, revoked_reason, last_used_at from attendance_credentials
				where student_id = :u or staff_id in (select id from school_staff where user_id = :u) order by issued_at, id""", "u", u));
		ExportRows.putIfAny(data, "checkIns", ExportRows.list(this.jdbc, """
				select school_id, subject_type, class_id, attendance_date, slot, method, result, marked_status, minutes_late, checked_in_at
				from attendance_checkins
				where student_id = :u or staff_id in (select id from school_staff where user_id = :u) order by checked_in_at, id""", "u", u));
		ExportRows.putIfAny(data, "staffAttendance", ExportRows.list(this.jdbc, """
				select r.school_id, r.attendance_date, r.status, r.check_in_at, r.check_out_at, r.minutes_late, r.method
				from staff_attendance_records r join school_staff st on st.id = r.staff_id and st.school_id = r.school_id
				where st.user_id = :u order by r.attendance_date, r.id""", "u", u));
		ExportRows.putIfAny(data, "staffAttendanceCorrections", ExportRows.list(this.jdbc, """
				select c.school_id, c.old_status, c.new_status, c.old_minutes_late, c.new_minutes_late, c.corrected_at
				from staff_attendance_corrections c join staff_attendance_records r on r.id = c.record_id and r.school_id = c.school_id
				join school_staff st on st.id = r.staff_id and st.school_id = r.school_id
				where st.user_id = :u order by c.corrected_at, c.id""", "u", u));
		ExportRows.putIfAny(data, "rollsTaken", ExportRows.list(this.jdbc, """
				select class_id, school_id, attendance_date, slot, taken_at, status from attendance_sessions
				where taken_by = :u order by attendance_date, taken_at, id limit 5000""", "u", u));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID u = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = false;
		Timestamp now = Timestamp.from(this.clock.instant());

		// a student: marks, then the ledger of check-ins (marks point at them), the cards, the reports
		any |= this.jdbc.sql("delete from attendance_records where student_id = :u and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.ledger.deleteStudentCheckins(u, held) > 0;
		any |= this.jdbc.sql("""
				delete from attendance_credentials c where c.student_id = :u and not (c.school_id = any(:held))
				  and not exists (select 1 from attendance_checkins k where k.credential_id = c.id)
				  and not exists (select 1 from id_cards i where i.credential_id = c.id)""")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		// a credential an ID card still points at is ended instead (a kept card must be refused at the scanner)
		any |= this.jdbc.sql("""
				update attendance_credentials set revoked_at = :now, revoked_by = :by, revoked_reason = 'LEFT_SCHOOL'
				where student_id = :u and revoked_at is null and not (school_id = any(:held))""")
			.param("u", u)
			.param("now", now)
			.param("by", context.requestedBy())
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from absence_reports where student_id = :u and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;

		// a reporter: the words they wrote
		any |= this.jdbc.sql("update absence_reports set note = null where reported_by = :u and note is not null and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;

		// a staff member: notes cleared, cards ended, the record kept
		any |= this.jdbc.sql("""
				update staff_attendance_records set note = null where note is not null and not (school_id = any(:held))
				  and staff_id in (select id from school_staff where user_id = :u)""")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				update attendance_credentials set revoked_at = :now, revoked_by = :by, revoked_reason = 'LEFT_SCHOOL'
				where staff_id in (select id from school_staff where user_id = :u) and revoked_at is null and not (school_id = any(:held))""")
			.param("u", u)
			.param("now", now)
			.param("by", context.requestedBy())
			.param("held", held)
			.update() > 0;

		if (this.jdbc.sql("""
				select exists (select 1 from staff_attendance_records r join school_staff st on st.id = r.staff_id and st.school_id = r.school_id where st.user_id = :u)
				    or exists (select 1 from attendance_checkins where staff_id in (select id from school_staff where user_id = :u))
				    or exists (select 1 from attendance_sessions where taken_by = :u)
				    or exists (select 1 from attendance_records where recorded_by = :u)
				    or exists (select 1 from attendance_checkins where scanner_user_id = :u)
				    or exists (select 1 from attendance_qr_sessions where opened_by = :u or closed_by = :u)""")
			.param("u", u)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_RECORD);
		}
		if (held.length > 0 && this.jdbc.sql("""
				select exists (select 1 from attendance_records where student_id = :u and school_id = any(:held))
				    or exists (select 1 from attendance_checkins where student_id = :u and school_id = any(:held))
				    or exists (select 1 from attendance_credentials where student_id = :u and school_id = any(:held))
				    or exists (select 1 from absence_reports where student_id = :u and school_id = any(:held))""")
			.param("u", u)
			.param("held", held)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		if (!any && !kept.isEmpty()) {
			return ErasureResult.retained(kept);
		}
		return ErasureResult.of(any, kept);
	}

}
