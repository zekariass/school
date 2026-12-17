package com.nemaz.school.lessonplans;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the database keeps by itself: submissions and decisions are append-only (a delete passes only through the purge function
 * of the retention job, U-52), nobody can be recorded as the reviewer of their own plan, and a timetable lesson has one live plan per date.
 */
@IntegrationTest
class LessonPlanDatabaseTest extends LessonPlanTestSupport {

	@Test
	void submissionsAndDecisionsAreAppendOnly() throws Exception {
		World w = world("lp-db-append");
		UUID plan = submitted(w);
		review(w, w.admin(), plan, 1, "APPROVED", "Good", 200);
		for (String table : List.of("lesson_plan_revisions", "lesson_plan_reviews")) {
			// the application's own role has neither UPDATE, DELETE nor TRUNCATE on the history (U-52)
			assertThatThrownBy(() -> this.jdbc.update("update " + table + " set revision = revision where lesson_plan_id = ?", plan))
				.hasStackTraceContaining("permission denied");
			assertThatThrownBy(() -> this.jdbc.update("delete from " + table + " where lesson_plan_id = ?", plan))
				.hasStackTraceContaining("permission denied");
			assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> {
				status.setRollbackOnly();
				this.jdbc.execute("truncate " + table + " cascade");
			})).hasStackTraceContaining("permission denied");
			// and the trigger stops even the owner of the tables
			assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update " + table + " set revision = revision where lesson_plan_id = ?", plan))
				.hasMessageContaining(table + " is append-only");
			assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("delete from " + table + " where lesson_plan_id = ?", plan))
				.hasMessageContaining(table + " is append-only");
			assertThatThrownBy(() -> this.databaseAdmin.tx().executeWithoutResult((status) -> {
				status.setRollbackOnly();
				this.databaseAdmin.jdbc().execute("truncate " + table + " cascade");
			})).hasMessageContaining("is append-only");
		}
		// deleting the plan itself would take its history with it: refused, also when the application sets the old setting
		assertThatThrownBy(() -> this.jdbc.update("delete from lesson_plans where id = ?", plan)).hasMessageContaining("is append-only");
		assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> {
			this.jdbc.queryForObject("select set_config('school.retention_purge', 'on', true)", String.class);
			this.jdbc.update("delete from lesson_plans where id = ?", plan);
		})).hasMessageContaining("is append-only");
		// the hatch deletes, never updates
		assertThatThrownBy(() -> this.databaseAdmin.tx().executeWithoutResult((status) -> {
			this.databaseAdmin.jdbc().execute("select retention_purge_begin('test.cleanup')");
			this.databaseAdmin.jdbc().update("update lesson_plan_reviews set comment = 'x' where lesson_plan_id = ?", plan);
		})).hasMessageContaining("lesson_plan_reviews is append-only");
		// the retention job's way: the purge function, which the application's role may run
		assertThat(this.jdbc.queryForObject("select purge_lesson_plan(?)", Integer.class, plan)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from lesson_plan_revisions where lesson_plan_id = ?", Integer.class, plan)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from lesson_plan_reviews where lesson_plan_id = ?", Integer.class, plan)).isZero();
	}

	@Test
	void theDatabaseRefusesAnAuthorAsReviewer() throws Exception {
		World w = world("lp-db-self");
		UUID plan = submitted(w);
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into lesson_plan_reviews (lesson_plan_id, school_id, revision, owner_id, reviewer_id, decision)
				values (?, ?, 1, ?, ?, 'APPROVED')""", plan, w.school(), w.lead().userId(), w.lead().userId()))
			.hasMessageContaining("ck_lesson_plan_review_not_author");
		// the owner column cannot be made up to get round it
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into lesson_plan_reviews (lesson_plan_id, school_id, revision, owner_id, reviewer_id, decision)
				values (?, ?, 1, ?, ?, 'APPROVED')""", plan, w.school(), w.other().userId(), w.lead().userId()))
			.hasMessageContaining("foreign key");
	}

	@Test
	void aTimetableLessonHasOneLivePlanPerDate() throws Exception {
		World w = world("lp-db-daily");
		publishedTimetable(w);
		call(HttpMethod.POST, w.plans() + "/week", w.lead(), body("weekStart", MONDAY), 200);
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into lesson_plans (school_id, plan_level, template_id, owner_id, class_id, subject_id, academic_year_id, plan_date,
				                          timetable_entry_id, title)
				select school_id, plan_level, template_id, owner_id, class_id, subject_id, academic_year_id, plan_date, timetable_entry_id, 'copy'
				from lesson_plans where school_id = ? and timetable_entry_id is not null limit 1""", w.school()))
			.hasMessageContaining("ux_lesson_plan_daily_entry");
	}

}
