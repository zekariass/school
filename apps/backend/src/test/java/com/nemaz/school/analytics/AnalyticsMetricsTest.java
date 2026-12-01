package com.nemaz.school.analytics;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.analytics.application.AnalyticsJob;
import com.nemaz.school.analytics.domain.AnalyticsMetrics;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every metric of the release gates computed from real rows of a school of its own, in a zone far from UTC (so the local-day
 * boundaries are tested), plus the properties of the job: idempotent by overwrite, stale rows replaced, retention, and nothing
 * stored but codes and numbers.
 */
@IntegrationTest
class AnalyticsMetricsTest extends AnalyticsTestBase {

	private static final Pattern UUID_SHAPE = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

	@Autowired
	AnalyticsJob job;

	@Test
	void classesAreCountedOnTheirSchoolLocalDay() {
		UUID school = school("analytics-classes");
		classCreatedAt(school, "first", at(D, 0, 30));
		classCreatedAt(school, "second", at(D, 23, 30));
		classCreatedAt(school, "next", at(D.plusDays(1), 0, 30));
		compute(school, D.minusDays(1), D.plusDays(2));

		Map<String, long[]> rows = rows(school);
		assertThat(rows.get(key(D, "classes.created"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D.plusDays(1), "classes.created"))[0]).isEqualTo(1);
		// a day without classes has no counter row at all
		assertThat(rows).doesNotContainKey(key(D.minusDays(1), "classes.created"));
	}

	@Test
	void importsCountCompletedAndFailedByType() {
		UUID school = school("analytics-imports");
		importJob(school, "STUDENTS", "COMPLETED", at(D, 10, 0));
		importJob(school, "STUDENTS", "COMPLETED", at(D, 11, 0));
		importJob(school, "STAFF", "FAILED", at(D, 12, 0));
		importJob(school, "CLASSES", "COMPLETED", at(D.plusDays(1), 9, 0));
		importJob(school, "CLASSES", "CANCELLED", at(D, 9, 0));
		compute(school, D, D.plusDays(1));

		Map<String, long[]> rows = rows(school);
		assertThat(rows.get(key(D, "import.completed", "STUDENTS"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D, "import.failed", "STAFF"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D.plusDays(1), "import.completed", "CLASSES"))[0]).isEqualTo(1);
		assertThat(rows.keySet().stream().filter((k) -> k.contains("import."))).hasSize(3);
	}

	@Test
	void guardianLinksAreRequestedAndCompletedOnTheirOwnDays() {
		UUID school = school("analytics-guardians");
		guardianLink(school, at(D, 9, 0), at(D.plusDays(1), 9, 0));
		guardianLink(school, at(D, 10, 0), at(D, 11, 0));
		compute(school, D, D.plusDays(1));

		Map<String, long[]> rows = rows(school);
		assertThat(rows.get(key(D, "guardian.link.requested", "ADMIN"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D, "guardian.link.completed", "ADMIN"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D.plusDays(1), "guardian.link.completed", "ADMIN"))[0]).isEqualTo(1);
	}

	@Test
	void announcementsCountRecipientsDeliveryAndReadsByRole() {
		UUID school = school("analytics-announcements");
		announcement(school, at(D, 9, 0));
		compute(school, D, D);

		Map<String, long[]> rows = rows(school);
		assertThat(rows.get(key(D, "announcement.published", "NORMAL"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D, "announcement.recipients", "GUARDIAN"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D, "announcement.recipients", "STUDENT"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D, "announcement.delivered", "GUARDIAN"))[0]).isEqualTo(2);
		assertThat(rows).doesNotContainKey(key(D, "announcement.delivered", "STUDENT"));
		assertThat(rows.get(key(D, "announcement.read", "GUARDIAN"))[0]).isEqualTo(1);
	}

	@Test
	void attendanceCountsRollsAndTimesTheFirstHourOnly() {
		UUID school = school("analytics-attendance");
		UUID teacher = this.personas.newTeacher(school, "analytics-roll-teacher");
		roll(school, teacher, D);
		roll(school, teacher, D);
		compute(school, D, D.plusDays(1));

		Map<String, long[]> rows = rows(school);
		assertThat(rows.get(key(D, "attendance.rolls.completed"))[0]).isEqualTo(2);
		// two rolls, 60 seconds each: the 14:00 edit is outside the first hour
		assertThat(rows.get(key(D, "attendance.completion_seconds"))).containsExactly(2, 120);
		assertThat(rows).doesNotContainKey(key(D.plusDays(1), "attendance.rolls.completed"));
	}

	@Test
	void syncOperationsAreCountedByStatusAndTypeWithUnknownShapesFolded() {
		UUID school = school("analytics-sync");
		syncOperation(school, "ATTENDANCE_MARK", "APPLIED", at(D, 9, 0));
		syncOperation(school, "ATTENDANCE_MARK", "APPLIED", at(D, 9, 5));
		syncOperation(school, "POINT_AWARD", "REJECTED", at(D, 9, 10));
		syncOperation(school, "ATTENDANCE_MARK", "CONFLICT", at(D, 9, 15));
		syncOperation(school, "POINT_AWARD", "DUPLICATE", at(D, 9, 20));
		syncOperation(school, "not a type", "APPLIED", at(D, 9, 25));
		compute(school, D, D);

		Map<String, long[]> rows = rows(school);
		assertThat(rows.get(key(D, "sync.operations.applied", "ATTENDANCE_MARK"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D, "sync.operations.applied", "OTHER"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D, "sync.operations.rejected", "POINT_AWARD"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D, "sync.operations.conflict", "ATTENDANCE_MARK"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D, "sync.operations.duplicate", "POINT_AWARD"))[0]).isEqualTo(1);
	}

	@Test
	void reportsCountReceivedFirstResponseOnTheDayOfTheResponseAndBacklog() {
		UUID school = school("analytics-reports");
		report(school, D, at(D, 10, 0));
		report(school, D, null);
		compute(school, D, D.plusDays(1));

		Map<String, long[]> rows = rows(school);
		assertThat(rows.get(key(D, "report.received"))[0]).isEqualTo(2);
		// the hold at 08:30 is not a response; the assignment at 10:00 is (two hours after the case opened); the later decision is not the first
		assertThat(rows.get(key(D, "report.first_response_seconds"))).containsExactly(1, 7200);
		// the snapshot is stored for the newest day of the run only
		assertThat(rows.get(key(D.plusDays(1), "report.backlog"))[0]).isEqualTo(1);
		assertThat(rows).doesNotContainKey(key(D, "report.backlog"));
	}

	@Test
	void portfolioCountsTransitionsAndRollingParticipation() {
		UUID school = school("analytics-portfolio");
		UUID s1 = this.personas.newStudent(school, "analytics-p1");
		UUID s2 = this.personas.newStudent(school, "analytics-p2");
		UUID teacher = this.personas.newTeacher(school, "analytics-reviewer");
		UUID first = portfolioItem(school, s1, at(D, 9, 0));
		portfolioItem(school, s1, at(D.plusDays(2), 9, 0));
		portfolioItem(school, s2, at(D.plusDays(2), 10, 0));
		portfolioTransition(first, s1, "SUBMITTED", at(D, 9, 5));
		portfolioTransition(first, teacher, "APPROVED", at(D.plusDays(1), 9, 0));
		compute(school, D, D.plusDays(10));

		Map<String, long[]> rows = rows(school);
		assertThat(rows.get(key(D, "portfolio.items.submitted"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D.plusDays(1), "portfolio.items.approved"))[0]).isEqualTo(1);
		// distinct students in the seven days ending that day: a count, stored even when it falls to zero
		assertThat(rows.get(key(D, "portfolio.participating_students"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D.plusDays(2), "portfolio.participating_students"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D.plusDays(8), "portfolio.participating_students"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D.plusDays(9), "portfolio.participating_students"))[0]).isZero();
	}

	@Test
	void activeTeachersAreDistinctActiveTeachersWithAWriteInTheSevenDays() {
		UUID school = school("analytics-teachers");
		UUID t1 = this.personas.newTeacher(school, "analytics-t1");
		UUID t2 = this.personas.newTeacher(school, "analytics-t2");
		UUID gone = this.personas.newTeacher(school, "analytics-gone");
		this.jdbc.update("update school_staff set status = 'SUSPENDED' where user_id = ? and school_id = ?", gone, school);
		UUID admin = this.personas.newStaff(school, "analytics-admin", "ADMINISTRATOR");
		post(school, t1, "TEACHER", at(D, 10, 0));
		post(school, t1, "TEACHER", at(D, 11, 0));
		post(school, gone, "TEACHER", at(D, 10, 0));
		post(school, admin, "SCHOOL_ADMIN", at(D, 10, 0));
		roll(school, t2, D.plusDays(3));
		compute(school, D.minusDays(1), D.plusDays(10));

		Map<String, long[]> rows = rows(school);
		assertThat(rows.get(key(D.minusDays(1), "teachers.active"))[0]).isZero();
		assertThat(rows.get(key(D, "teachers.active"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D.plusDays(2), "teachers.active"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D.plusDays(3), "teachers.active"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D.plusDays(6), "teachers.active"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D.plusDays(7), "teachers.active"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D.plusDays(9), "teachers.active"))[0]).isEqualTo(1);
		assertThat(rows.get(key(D.plusDays(10), "teachers.active"))[0]).isZero();
		// the snapshots: two active teachers on the staff list (the suspended one and the administrator are not teachers on it) and the four pupils of the roll
		assertThat(rows.get(key(D.plusDays(10), "teachers.enrolled"))[0]).isEqualTo(2);
		assertThat(rows.get(key(D.plusDays(10), "students.enrolled"))[0]).isEqualTo(4);
	}

	@Test
	void runningTheComputationAgainNeverDoubleCountsAndReplacesStaleRows() {
		UUID school = school("analytics-idempotent");
		UUID teacher = this.personas.newTeacher(school, "analytics-idem-teacher");
		classCreatedAt(school, "keep", at(D, 9, 0));
		classCreatedAt(school, "drop", at(D.plusDays(1), 9, 0));
		syncOperation(school, "ATTENDANCE_MARK", "APPLIED", at(D, 9, 0));
		roll(school, teacher, D);
		compute(school, D, D.plusDays(3));
		Map<String, long[]> once = rows(school);

		// redelivery: the same run again, and an overlapping one, change nothing
		compute(school, D, D.plusDays(3));
		compute(school, D.plusDays(1), D.plusDays(3));
		Map<String, long[]> again = rows(school);
		assertThat(again.keySet()).isEqualTo(once.keySet());
		once.forEach((k, v) -> assertThat(again.get(k)).as(k).isEqualTo(v));

		// a source that changed is reflected: the counted class is gone, so its day's row disappears
		this.jdbc.update("delete from classes where school_id = ? and name = 'drop'", school);
		compute(school, D, D.plusDays(3));
		Map<String, long[]> changed = rows(school);
		assertThat(changed).doesNotContainKey(key(D.plusDays(1), "classes.created"));
		assertThat(changed.get(key(D, "classes.created"))[0]).isEqualTo(1);
	}

	@Test
	void theNightlyWindowCoversTheNewestCompleteLocalDaysOfEverySchool() {
		UUID school = school("analytics-window");
		classCreatedAt(school, "today", Timestamp.from(this.clock.instant()));
		// seven days on, the school-local day on which the class was created is complete and inside the eight-day window
		this.clock.advance(Duration.ofDays(3));
		try {
			Integer written = this.job.run();
			assertThat(written).isNotNull();
			LocalDate created = LocalDate.ofInstant(this.clock.instant().minus(Duration.ofDays(3)), ZONE);
			assertThat(rows(school).get(key(created, "classes.created"))).isNotNull();
			assertThat(rows(school).get(key(created, "classes.created"))[0]).isEqualTo(1);
			// running the whole job again leaves the school's rows exactly as they were
			Map<String, long[]> before = rows(school);
			this.job.run();
			Map<String, long[]> after = rows(school);
			assertThat(after.keySet()).isEqualTo(before.keySet());
			before.forEach((k, v) -> assertThat(after.get(k)).as(k).isEqualTo(v));
		}
		finally {
			// the job wrote figures for every school of the shared database: leave none behind
			this.jdbc.update("delete from analytics_daily where day >= current_date - 30");
		}
	}

	@Test
	void rowsOlderThanTheRetentionArePurged() {
		UUID school = school("analytics-retention");
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), java.time.ZoneOffset.UTC);
		this.jdbc.update("insert into analytics_daily (day, school_id, metric, dimension, count) values (?, ?, 'classes.created', '', 1)",
				java.sql.Date.valueOf(today.minusMonths(25).minusDays(1)), school);
		this.jdbc.update("insert into analytics_daily (day, school_id, metric, dimension, count) values (?, ?, 'classes.created', '', 1)",
				java.sql.Date.valueOf(today.minusMonths(24)), school);
		assertThat(this.job.purge()).isGreaterThanOrEqualTo(1);
		Map<String, long[]> rows = rows(school);
		assertThat(rows).hasSize(1).containsKey(key(today.minusMonths(24), "classes.created"));
	}

	@Test
	void nothingButMetricNamesCodesAndNumbersIsStored() {
		UUID school = school("analytics-privacy");
		UUID teacher = this.personas.newTeacher(school, MARKER + "teacher");
		UUID student = this.personas.newStudent(school, MARKER + "student");
		classCreatedAt(school, MARKER + "class", at(D, 9, 0));
		importJob(school, "STUDENTS", "COMPLETED", at(D, 10, 0));
		guardianLink(school, at(D, 9, 0), at(D, 10, 0));
		announcement(school, at(D, 9, 0));
		roll(school, teacher, D);
		syncOperation(school, "ATTENDANCE_MARK", "APPLIED", at(D, 9, 0));
		report(school, D, at(D, 10, 0));
		UUID item = portfolioItem(school, student, at(D, 9, 0));
		portfolioTransition(item, teacher, "APPROVED", at(D, 11, 0));
		post(school, teacher, "TEACHER", at(D, 9, 0));
		compute(school, D, D.plusDays(2));

		assertThat(rows(school).keySet().stream().map((k) -> k.split("\\|")[1]).distinct()).hasSizeGreaterThan(15)
			.allMatch(AnalyticsMetrics::known);
		this.jdbc.query("select day, school_id, metric, dimension, count, sum from analytics_daily where school_id = ?", (rs) -> {
			for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
				String cell = String.valueOf(rs.getObject(i));
				if (rs.getMetaData().getColumnName(i).equals("school_id")) {
					continue;
				}
				assertThat(cell).as(rs.getMetaData().getColumnName(i)).doesNotContain(MARKER).doesNotContain("@");
				assertThat(UUID_SHAPE.matcher(cell).find()).as(rs.getMetaData().getColumnName(i) + " holds no id").isFalse();
			}
			assertThat(rs.getString("dimension")).matches(AnalyticsMetrics.DIMENSION);
		}, school);
	}

}
