package com.nemaz.school.timetable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the database guarantees on its own, below the services: the three unique indexes bind two writers that race, and a version
 * that is not a draft cannot be changed by any statement.
 */
@IntegrationTest
class TimetableDatabaseTest extends TimetableTestSupport {

	@Autowired
	DataSource dataSource;

	private void insertLesson(Connection c, Tt t, UUID version, UUID classId, UUID period, UUID room, UUID teacher) throws SQLException {
		UUID entry = UUID.randomUUID();
		try (PreparedStatement s = c.prepareStatement("""
				insert into timetable_entries (id, timetable_version_id, school_id, class_id, subject_id, room_id, weekday, period_id)
				values (?, ?, ?, ?, ?, ?, 2, ?)""")) {
			s.setObject(1, entry);
			s.setObject(2, version);
			s.setObject(3, t.schoolId());
			s.setObject(4, classId);
			s.setObject(5, t.maths());
			s.setObject(6, room);
			s.setObject(7, period);
			s.executeUpdate();
		}
		if (teacher != null) {
			try (PreparedStatement s = c.prepareStatement("""
					insert into timetable_entry_teachers (entry_id, school_id, timetable_version_id, teacher_id, weekday, period_id, role)
					values (?, ?, ?, ?, 2, ?, 'LEAD')""")) {
				s.setObject(1, entry);
				s.setObject(2, t.schoolId());
				s.setObject(3, version);
				s.setObject(4, teacher);
				s.setObject(5, period);
				s.executeUpdate();
			}
		}
	}

	/**
	 * Two writers insert a lesson for the same weekday and period; the first has not committed when the second tries, so the
	 * second waits on the unique index and fails once the first commits. Exactly one lesson exists afterwards.
	 */
	private void race(String constraint, UUID classA, UUID classB, UUID roomA, UUID roomB, UUID teacherA, UUID teacherB, Tt t, UUID version)
			throws Exception {
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection a = this.dataSource.getConnection(); Connection b = this.dataSource.getConnection()) {
			a.setAutoCommit(false);
			b.setAutoCommit(false);
			insertLesson(a, t, version, classA, t.p(2), roomA, teacherA);
			Future<SQLException> second = pool.submit(() -> {
				try {
					insertLesson(b, t, version, classB, t.p(2), roomB, teacherB);
					b.commit();
					return null;
				}
				catch (SQLException ex) {
					b.rollback();
					return ex;
				}
			});
			// the second writer is stuck behind the first writer's uncommitted row
			Thread.sleep(500);
			assertThat(second.isDone()).as("the second writer waits for the first").isFalse();
			a.commit();
			SQLException failure = second.get(20, TimeUnit.SECONDS);
			assertThat((Object) failure).as("the second writer fails").isNotNull();
			assertThat(failure.getMessage()).contains(constraint);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from timetable_entries where timetable_version_id = ? and weekday = 2 and period_id = ?",
				Integer.class, version, t.p(2))).isEqualTo(1);
	}

	@Test
	void twoWritersRacingForOneTeacherSlotCannotBothWin() throws Exception {
		Tt t = tt("db-race-teacher");
		UUID version = draft(t, "Race");
		race("ux_timetable_entry_teacher_slot", t.class1A(), t.class1B(), null, null, t.t1(), t.t1(), t, version);
	}

	@Test
	void twoWritersRacingForOneClassSlotCannotBothWin() throws Exception {
		Tt t = tt("db-race-class");
		UUID version = draft(t, "Race");
		race("ux_timetable_entry_class_slot", t.class1A(), t.class1A(), null, null, t.t1(), t.t2(), t, version);
	}

	@Test
	void twoWritersRacingForOneRoomSlotCannotBothWin() throws Exception {
		Tt t = tt("db-race-room");
		UUID version = draft(t, "Race");
		race("ux_timetable_entry_room_slot", t.class1A(), t.class1B(), t.room1(), t.room1(), t.t1(), t.t2(), t, version);
	}

	@Test
	void roomsThatAreNullNeverClashAndTheSameTeacherMayBeInAnotherVersion() throws Exception {
		Tt t = tt("db-nulls");
		UUID v1 = draft(t, "One");
		UUID v2 = draft(t, "Two");
		try (Connection c = this.dataSource.getConnection()) {
			c.setAutoCommit(false);
			insertLesson(c, t, v1, t.class1A(), t.p(1), null, t.t1());
			insertLesson(c, t, v1, t.class1B(), t.p(1), null, t.t2());
			insertLesson(c, t, v2, t.class1A(), t.p(1), null, t.t1());
			c.commit();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from timetable_entries where period_id = ?", Integer.class, t.p(1))).isEqualTo(3);
	}

	@Test
	void aVersionThatIsNotADraftCannotBeChangedByAnyStatement() throws Exception {
		Tt t = tt("db-immutable");
		clockAt(MONDAY);
		UUID version = published(t, "2027-01-11");
		UUID entry = this.jdbc.queryForObject("select id from timetable_entries where timetable_version_id = ?", UUID.class, version);
		String immutable = "timetable.published_immutable";
		assertThatThrownBy(() -> this.jdbc.update("update timetable_entries set weekday = 3 where id = ?", entry)).hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("delete from timetable_entries where id = ?", entry)).hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into timetable_entries (id, timetable_version_id, school_id, class_id, subject_id, weekday, period_id)
				values (gen_random_uuid(), ?, ?, ?, ?, 5, ?)""", version, t.schoolId(), t.class1B(), t.maths(), t.p(3))).hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("update timetable_entry_teachers set role = 'CO' where entry_id = ?", entry)).hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("delete from timetable_entry_teachers where entry_id = ?", entry)).hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into timetable_entry_teachers (entry_id, school_id, timetable_version_id, teacher_id, weekday, period_id, role)
				select id, school_id, timetable_version_id, ?, weekday, period_id, 'CO' from timetable_entries where id = ?""", t.t3(), entry))
			.hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("update timetable_versions set name = 'x' where id = ?", version)).hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("update timetable_versions set effective_from = date '2027-01-12' where id = ?", version))
			.hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("update timetable_versions set bell_schedule_id = bell_schedule_id, version_no = 9 where id = ?", version))
			.hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("update timetable_versions set status = 'DRAFT' where id = ?", version)).hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("delete from timetable_versions where id = ?", version)).hasMessageContaining(immutable);
		// the periods of the schedule it uses are frozen too
		assertThatThrownBy(() -> this.jdbc.update("update bell_periods set ends_at = '08:30' where id = ?", t.p(1))).hasMessageContaining("timetable.bell_schedule_in_use");
		assertThatThrownBy(() -> this.jdbc.update("delete from bell_periods where id = ?", t.p(4))).hasMessageContaining("timetable.bell_schedule_in_use");
		// what publishing itself does stays possible: supersede it and end it
		assertThat(this.jdbc.update("update timetable_versions set status = 'SUPERSEDED', effective_to = date '2027-02-01' where id = ?", version)).isEqualTo(1);
		assertThatThrownBy(() -> this.jdbc.update("update timetable_versions set status = 'PUBLISHED' where id = ?", version)).hasMessageContaining(immutable);
		assertThatThrownBy(() -> this.jdbc.update("delete from timetable_entries where id = ?", entry)).hasMessageContaining(immutable);
		// nothing changed
		assertThat(this.jdbc.queryForObject("select weekday from timetable_entries where id = ?", Integer.class, entry)).isEqualTo(1);
	}

	@Test
	void onlyOneVersionIsPublishedPerSchoolYearAndCampusAndEveryRowCarriesItsSchool() throws Exception {
		Tt t = tt("db-one-published");
		clockAt(MONDAY);
		published(t, "2027-01-11");
		UUID second = draft(t, "Second");
		lesson(t, second, t.class1B(), t.maths(), 1, t.p(1), null);
		// publishing by hand, behind the service's back: the partial unique index refuses a second PUBLISHED row
		assertThatThrownBy(() -> this.jdbc.update("""
				update timetable_versions set status = 'PUBLISHED', effective_from = date '2027-02-01', effective_to = date '2027-07-31',
				       published_at = now() where id = ?""", second)).isInstanceOf(DataIntegrityViolationException.class)
			.hasMessageContaining("ux_timetable_one_published");
		// a lesson cannot point to a class of another school (composite foreign keys)
		UUID alienClass = this.personas.newClass(t.otherSchool(), "9Z");
		UUID draft = draft(t, "Third");
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into timetable_entries (id, timetable_version_id, school_id, class_id, subject_id, weekday, period_id)
				values (gen_random_uuid(), ?, ?, ?, ?, 5, ?)""", draft, t.schoolId(), alienClass, t.maths(), t.p(3))).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void anOverrideNeedsItsSubstituteOrRoomAndIsUniquePerLessonAndDate() throws Exception {
		Tt t = tt("db-overrides");
		clockAt(MONDAY);
		UUID version = published(t, "2027-01-11");
		UUID entry = this.jdbc.queryForObject("select id from timetable_entries where timetable_version_id = ?", UUID.class, version);
		String insert = "insert into timetable_overrides (school_id, entry_id, on_date, override_type, substitute_teacher_id, room_id, created_by) values (?, ?, date '2027-01-18', ?, ?, ?, ?)";
		assertThatThrownBy(() -> this.jdbc.update(insert, t.schoolId(), entry, "SUBSTITUTE", null, null, t.t1())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(insert, t.schoolId(), entry, "ROOM_CHANGE", null, null, t.t1())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(insert, t.schoolId(), entry, "CANCELLED", t.t2(), null, t.t1())).isInstanceOf(DataIntegrityViolationException.class);
		assertThat(this.jdbc.update(insert, t.schoolId(), entry, "CANCELLED", null, null, t.t1())).isEqualTo(1);
		assertThatThrownBy(() -> this.jdbc.update(insert, t.schoolId(), entry, "CANCELLED", null, null, t.t1())).hasMessageContaining("ux_timetable_override_entry_date");
	}

}
