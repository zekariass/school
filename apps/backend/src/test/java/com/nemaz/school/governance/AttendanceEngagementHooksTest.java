package com.nemaz.school.governance;

import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * M21b hooks of attendance and engagement: a student's marks, reports, cards, QR check-ins and points go (the append-only ledgers
 * through their transaction-local hatch, never from an ordinary transaction), a classmate's stay, a staff member's attendance is kept
 * with its notes cleared and its cards ended, and a held school keeps everything.
 */
@IntegrationTest
class AttendanceEngagementHooksTest extends HookTestSupport {

	private record World(UUID school, UUID classId, UUID teacher, UUID staffId, UUID abel, UUID bethlehem, UUID guardian, UUID session,
			UUID abelCheckin, UUID bethCheckin) {
	}

	private World world(String label) {
		UUID school = this.personas.newSchool(label);
		UUID classId = this.personas.newClass(school, "1A");
		UUID teacher = this.personas.newTeacher(school, label + "-teacher");
		this.personas.addTeacherToClass(school, classId, teacher, "LEAD", null);
		UUID staffId = this.jdbc.queryForObject("select id from school_staff where user_id = ?", UUID.class, teacher);
		UUID abel = this.personas.newStudent(school, "Abel");
		UUID bethlehem = this.personas.newStudent(school, "Bethlehem");
		this.personas.addStudentToClass(school, classId, abel);
		this.personas.addStudentToClass(school, classId, bethlehem);
		UUID guardian = this.personas.newUser(label + "-guardian").userId();
		UUID session = Ids.newId();
		this.jdbc.update("""
				insert into attendance_sessions (id, school_id, class_id, attendance_date, slot, taken_by, taken_at, status)
				values (?, ?, ?, current_date, 'DAY', ?, now(), 'SUBMITTED')""", session, school, classId, teacher);
		for (UUID student : new UUID[] { abel, bethlehem }) {
			this.jdbc.update("""
					insert into attendance_records (id, attendance_session_id, school_id, class_id, attendance_date, student_id, status, note,
					                                recorded_by, recorded_at)
					values (?, ?, ?, ?, current_date, ?, 'ABSENT', 'Teacher note about the child', ?, now())""", Ids.newId(), session, school, classId,
					student, teacher);
		}
		this.jdbc.update("""
				insert into absence_reports (id, school_id, student_id, reported_by, from_date, to_date, reason_code, note)
				values (?, ?, ?, ?, current_date, current_date, 'ILLNESS', 'Fever since Monday'), (?, ?, ?, ?, current_date, current_date, 'FAMILY', 'Wedding of the cousin')""",
				Ids.newId(), school, abel, guardian, Ids.newId(), school, bethlehem, guardian);
		UUID abelCard = credential(school, abel, null, teacher);
		UUID bethCard = credential(school, bethlehem, null, teacher);
		UUID abelCheckin = checkin(school, classId, abel, abelCard);
		UUID bethCheckin = checkin(school, classId, bethlehem, bethCard);
		this.jdbc.update("insert into attendance_checkin_removals (id, school_id, checkin_id, removed_by, removed_at) values (?, ?, ?, ?, now())",
				Ids.newId(), school, abelCheckin, teacher);
		return new World(school, classId, teacher, staffId, abel, bethlehem, guardian, session, abelCheckin, bethCheckin);
	}

	private UUID credential(UUID school, UUID student, UUID staff, UUID issuedBy) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into attendance_credentials (id, school_id, student_id, staff_id, token_hash, key_id, issued_by, issued_at, expires_at)
				values (?, ?, ?, ?, ?, 'k1', ?, now(), now() + interval '1 year')""", id, school, student, staff, "hash-" + Ids.newId(), issuedBy);
		return id;
	}

	private UUID checkin(UUID school, UUID classId, UUID student, UUID credential) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into attendance_checkins (id, school_id, subject_type, student_id, class_id, attendance_date, slot, method, credential_id,
				                                 scanner_user_id, result, marked_status, checked_in_at, client_op_id)
				values (?, ?, 'STUDENT', ?, ?, current_date, 'DAY', 'QR_STATIC', ?, ?, 'ACCEPTED', 'PRESENT', now(), ?)""", id, school, student,
				classId, credential, student, Ids.newId());
		return id;
	}

	@Test
	void attendanceExportsOnlyThePersonsOwnRowsAndErasureDeletesAStudentsLedgerThroughTheHatch() {
		World w = world("m21b-attendance");
		String abel = exportJson("attendance", w.abel());
		assertThat(abel).contains("ABSENT", "Fever since Monday", "QR_STATIC", "ACCEPTED")
			.doesNotContain("Teacher note about the child", "Wedding of the cousin", w.bethlehem().toString(), "hash-", w.teacher().toString());
		String guardian = exportJson("attendance", w.guardian());
		assertThat(guardian).contains("Fever since Monday", "Wedding of the cousin");
		String teacher = exportJson("attendance", w.teacher());
		assertThat(teacher).contains("rollsTaken").doesNotContain(w.abel().toString(), "Fever");

		// an ordinary transaction can never delete the ledger, only the erasure's own transaction opens the hatch
		assertThatThrownBy(() -> this.tx.executeWithoutResult((s) -> this.databaseAdmin.jdbc().update("delete from attendance_checkins where id = ?", w.abelCheckin())))
			.hasMessageContaining("attendance_checkins is append-only");

		assertThat(erase("attendance", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from attendance_records where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from absence_reports where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from attendance_checkins where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from attendance_checkin_removals where checkin_id = ?", w.abelCheckin())).isZero();
		assertThat(count("select count(*) from attendance_credentials where student_id = ?", w.abel())).isZero();
		// the classmate and the roll itself are untouched
		assertThat(count("select count(*) from attendance_records where student_id = ?", w.bethlehem())).isEqualTo(1);
		assertThat(count("select count(*) from attendance_checkins where student_id = ?", w.bethlehem())).isEqualTo(1);
		assertThat(count("select count(*) from attendance_credentials where student_id = ?", w.bethlehem())).isEqualTo(1);
		assertThat(count("select count(*) from absence_reports where student_id = ?", w.bethlehem())).isEqualTo(1);
		assertThat(count("select count(*) from attendance_sessions where id = ?", w.session())).isEqualTo(1);
		// the hatch closed with the transaction: the ledger is guarded again
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("delete from attendance_checkins where id = ?", w.bethCheckin()))
			.hasMessageContaining("attendance_checkins is append-only");
		assertThat(erase("attendance", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);

		// the reporter loses only the words
		assertThat(erase("attendance", w.guardian()).outcome()).isIn(ErasureResult.Outcome.ERASED, ErasureResult.Outcome.PARTLY_RETAINED);
		assertThat(this.jdbc.queryForObject("select note from absence_reports where student_id = ?", String.class, w.bethlehem())).isNull();
		assertThat(this.jdbc.queryForObject("select reason_code from absence_reports where student_id = ?", String.class, w.bethlehem()))
			.isEqualTo("FAMILY");
	}

	@Test
	void aStaffMembersAttendanceIsKeptWithNotesClearedAndCardsEnded() {
		World w = world("m21b-staff-attendance");
		this.jdbc.update("""
				insert into staff_attendance_records (id, school_id, staff_id, attendance_date, status, recorded_by, note)
				values (?, ?, ?, current_date, 'LATE', ?, 'Bus broke down')""", Ids.newId(), w.school(), w.staffId(), w.teacher());
		UUID staffCard = credential(w.school(), null, w.staffId(), w.teacher());
		String export = exportJson("attendance", w.teacher());
		assertThat(export).contains("LATE", "staffAttendance").doesNotContain("Bus broke down");

		ErasureResult result = erase("attendance", w.teacher());
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from staff_attendance_records where staff_id = ?", w.staffId())).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select note from staff_attendance_records where staff_id = ?", String.class, w.staffId())).isNull();
		assertThat(this.jdbc.queryForObject("select revoked_reason from attendance_credentials where id = ?", String.class, staffCard))
			.isEqualTo("LEFT_SCHOOL");
		assertThat(erase("attendance", w.teacher()).outcome()).isEqualTo(ErasureResult.Outcome.RETAINED);
	}

	@Test
	void aHeldSchoolKeepsTheStudentsAttendance() {
		World w = world("m21b-attendance-hold");
		ErasureResult result = erase("attendance", w.abel(), Set.of(w.school()));
		assertThat(result.retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(count("select count(*) from attendance_records where student_id = ?", w.abel())).isEqualTo(1);
		assertThat(count("select count(*) from attendance_checkins where student_id = ?", w.abel())).isEqualTo(1);
		assertThat(count("select count(*) from absence_reports where student_id = ?", w.abel())).isEqualTo(1);
	}

	// --- engagement -------------------------------------------------------------------------------

	private UUID category(UUID school) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into point_categories (id, school_id, name_i18n, default_points) values (?, ?, '{\"en\":\"Helping others\"}'::jsonb, 1)", id,
				school);
		return id;
	}

	private void points(UUID school, UUID classId, UUID category, UUID student, UUID teacher, String reason) {
		UUID year = this.personas.currentYear(school);
		this.jdbc.update("""
				insert into point_transactions (id, school_id, student_id, context, class_id, academic_year_id, category_id, polarity, points,
				                                transaction_type, reason, awarded_by, awarder_role)
				values (?, ?, ?, 'CLASS', ?, ?, ?, 'POSITIVE', 2, 'AWARD', ?, ?, 'TEACHER')""", Ids.newId(), school, student, classId, year,
				category, reason, teacher);
		this.jdbc.update("""
				insert into point_balances (student_id, school_id, academic_year_id, context, class_id, positive_total, needs_work_total)
				values (?, ?, ?, 'CLASS', ?, 2, 0) on conflict do nothing""", student, school, year, classId);
	}

	@Test
	void engagementExportsASeparateSchoolAndHomeSectionAndErasureDeletesTheStudentsLedger() {
		World w = world("m21b-engagement");
		UUID category = category(w.school());
		points(w.school(), w.classId(), category, w.abel(), w.teacher(), "Shared his lunch");
		points(w.school(), w.classId(), category, w.bethlehem(), w.teacher(), "Led the line");
		UUID year = this.personas.currentYear(w.school());
		UUID homeCategory = Ids.newId();
		this.jdbc.update("insert into point_categories (id, school_id, name_i18n, default_points, context) values (?, ?, '{\"en\":\"Chores\"}'::jsonb, 1, 'HOME')",
				homeCategory, w.school());
		this.jdbc.update("""
				insert into point_transactions (id, school_id, student_id, context, academic_year_id, category_id, polarity, points, transaction_type,
				                                reason, awarded_by, awarder_role)
				values (?, ?, ?, 'HOME', ?, ?, 'POSITIVE', 1, 'AWARD', 'Washed the dishes', ?, 'GUARDIAN')""", Ids.newId(), w.school(), w.abel(), year,
				homeCategory, w.guardian());
		UUID badge = Ids.newId();
		this.jdbc.update("insert into badges (id, school_id, code, name_i18n, criteria_type) values (?, ?, 'star_helper', '{\"en\":\"Star helper\"}'::jsonb, 'MANUAL')",
				badge, w.school());
		this.jdbc.update("insert into student_badges (id, badge_id, student_id, school_id, awarded_by) values (?, ?, ?, ?, ?)", Ids.newId(), badge,
				w.abel(), w.school(), w.teacher());
		this.jdbc.update("""
				insert into classroom_activity_templates (id, school_id, owner_id, template_type, title, visibility)
				values (?, ?, ?, 'ROUTINE', 'Morning routine', 'PRIVATE'), (?, ?, ?, 'ROUTINE', 'Shared checklist', 'SCHOOL')""", Ids.newId(), w.school(),
				w.teacher(), Ids.newId(), w.school(), w.teacher());

		var section = export("engagement", w.abel()).data();
		assertThat(section).containsKeys("schoolPoints", "homePoints", "balances", "badges");
		String json = this.mapper.writeValueAsString(section);
		assertThat(json).contains("Shared his lunch", "Washed the dishes", "Star helper").doesNotContain("Led the line", w.bethlehem().toString(), w.teacher().toString());
		assertThat(this.mapper.writeValueAsString(export("engagement", w.teacher()).data())).contains("pointTransactions", "Morning routine")
			.doesNotContain("Shared his lunch", w.abel().toString());

		assertThat(erase("engagement", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from point_transactions where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from point_balances where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from student_badges where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from point_transactions where student_id = ?", w.bethlehem())).isEqualTo(1);
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("delete from point_transactions where student_id = ?", w.bethlehem()))
			.hasMessageContaining("point_transactions is append-only");
		assertThat(erase("engagement", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);

		// the awarder keeps the points they gave (they are the child's), loses the private template, keeps the shared one
		ErasureResult teacher = erase("engagement", w.teacher());
		assertThat(teacher.retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from classroom_activity_templates where owner_id = ?", w.teacher())).isEqualTo(1);
		assertThat(count("select count(*) from point_transactions where awarded_by = ?", w.teacher())).isEqualTo(1);

		ErasureResult held = erase("engagement", w.bethlehem(), Set.of(w.school()));
		assertThat(held.retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(count("select count(*) from point_transactions where student_id = ?", w.bethlehem())).isEqualTo(1);
	}

}
