package com.nemaz.school.analytics;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.analytics.application.AnalyticsComputation;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.AuthTestSupport;
import org.junit.jupiter.api.AfterEach;

import org.springframework.beans.factory.annotation.Autowired;

/**
 * Builders for analytics tests. Every test makes a school of its own (in a zone far from UTC, so a wrong day boundary shows) and
 * reads only that school's rows: the database is shared with every other integration test.
 */
abstract class AnalyticsTestBase extends AuthTestSupport {

	/** UTC+12 in June: local midnight is noon UTC the day before. */
	static final ZoneId ZONE = ZoneId.of("Pacific/Auckland");

	/** The day the fixtures are about (a Wednesday; its ISO week starts on Monday 8 June). */
	static final LocalDate D = LocalDate.of(2026, 6, 10);

	static final String MARKER = "METRICPLANT-";

	@Autowired
	protected AnalyticsComputation computation;

	/** Schools made by the running test: what the test planted in them is removed afterwards (see {@link #cleanUp()}). */
	private final List<UUID> schools = new ArrayList<>();

	protected UUID school(String label) {
		UUID school = this.personas.newSchool(label);
		this.jdbc.update("update schools set timezone = ? where id = ?", ZONE.getId(), school);
		this.schools.add(school);
		return school;
	}

	/**
	 * The database is shared with every integration test, and others count or scan whole tables (import jobs due for purge,
	 * audit rows, events and notifications for a marker). So nothing the analytics tests plant outlives them: the rows are
	 * deleted by school, with triggers and foreign keys off for the transaction (append-only tables included).
	 */
	@AfterEach
	void cleanUp() {
		List<UUID> mine = List.copyOf(this.schools);
		this.schools.clear();
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			for (UUID s : mine) {
				purge(s);
			}
		});
	}

	static final List<String> PLANTED_BY_SCHOOL = List.of(
			"delete from analytics_daily where school_id = ?",
			"delete from import_job_rows where import_job_id in (select id from import_jobs where school_id = ?)",
			"delete from import_jobs where school_id = ?",
			"delete from media where school_id = ? and object_key like 'analytics/%'",
			"delete from announcement_acknowledgements where school_id = ?",
			"delete from announcement_recipients where school_id = ?",
			"delete from announcements where school_id = ?",
			"delete from attendance_records where school_id = ?",
			"delete from attendance_sessions where school_id = ?",
			"delete from sync_operations where school_id = ?",
			"delete from moderation_actions where case_id in (select id from moderation_cases where school_id = ?)",
			"delete from content_reports where school_id = ?",
			"delete from moderation_cases where school_id = ?",
			"delete from portfolio_approvals where item_id in (select id from portfolio_items where school_id = ?)",
			"delete from portfolio_items where school_id = ?",
			"delete from portfolios where school_id = ?",
			"delete from posts where school_id = ?",
			"delete from student_guardians where student_id in (select student_id from school_students where school_id = ?)");

	/** Removes everything the analytics tests planted for one school (also used by tests that make their own school). */
	protected void purge(UUID school) {
		PLANTED_BY_SCHOOL.forEach((sql) -> this.jdbc.update(sql, school));
	}

	/** Local wall-clock time of the school's zone as an instant. */
	protected static Timestamp at(LocalDate day, int hour, int minute) {
		return at(day, hour, minute, 0);
	}

	protected static Timestamp at(LocalDate day, int hour, int minute, int second) {
		return Timestamp.from(day.atTime(hour, minute, second).atZone(ZONE).toInstant());
	}

	protected int compute(UUID school, LocalDate first, LocalDate last) {
		return this.computation.compute(school, ZONE, first, last);
	}

	/** The stored rows of one school as {@code "2026-06-10|metric|DIMENSION" -> [count, sum or -1]}. */
	protected Map<String, long[]> rows(UUID school) {
		Map<String, long[]> map = new LinkedHashMap<>();
		this.jdbc.query("""
				select day, metric, dimension, count, sum from analytics_daily where school_id = ? order by day, metric, dimension""",
				(rs) -> {
					map.put(rs.getDate("day").toLocalDate() + "|" + rs.getString("metric") + "|" + rs.getString("dimension"),
							new long[] { rs.getLong("count"), (rs.getObject("sum") != null) ? rs.getLong("sum") : -1 });
				}, school);
		return map;
	}

	protected static String key(LocalDate day, String metric) {
		return key(day, metric, "");
	}

	protected static String key(LocalDate day, String metric, String dimension) {
		return day + "|" + metric + "|" + dimension;
	}

	// ---- builders -----------------------------------------------------------------------------------------------------

	protected void classCreatedAt(UUID school, String name, Timestamp at) {
		UUID id = this.personas.newClass(school, name);
		this.jdbc.update("update classes set created_at = ? where id = ?", at, id);
	}

	protected void importJob(UUID school, String type, String status, Timestamp completedAt) {
		UUID owner = this.personas.createUser("analytics-importer", "ACTIVE");
		UUID media = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, school_id, purpose, context_type, context_id, bucket, object_key, mime_type,
				                   media_kind, size_bytes, status, original_filename)
				values (?, ?, ?, 'IMPORT_FILE', 'SCHOOL', ?, 'school-media-test', ?, 'text/csv', 'OTHER', 10, 'READY', ?)""", media, owner,
				school, school, "analytics/" + media, MARKER + "import.csv");
		this.jdbc.update("""
				insert into import_jobs (id, school_id, import_type, source_media_id, source_filename, content_fingerprint,
				                         column_mapping, headers, status, initiated_by, total_rows, progress_total, completed_at)
				values (?, ?, ?, ?, ?, repeat('a', 64), '{}'::jsonb, '[]'::jsonb, ?, ?, 1, 1, ?)""", Ids.newId(), school, type, media,
				MARKER + "import.csv", status, owner, completedAt);
	}

	/** A verified guardian link of a new student of the school, requested at {@code requestedAt} and verified at {@code verifiedAt}. */
	protected void guardianLink(UUID school, Timestamp requestedAt, Timestamp verifiedAt) {
		UUID student = this.personas.newStudent(school, MARKER + "child");
		UUID guardian = this.personas.createUser(MARKER + "guardian", "ACTIVE");
		UUID link = this.personas.linkGuardian(student, guardian, "ACTIVE", false);
		this.jdbc.update("update student_guardians set created_at = ?, verified_at = ? where id = ?", requestedAt, verifiedAt, link);
	}

	/** An announcement published at {@code publishedAt}: two guardians (one notified and read, one notified) and a student (not notified). */
	protected void announcement(UUID school, Timestamp publishedAt) {
		UUID author = this.personas.createUser("analytics-author", "ACTIVE");
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into announcements (id, school_id, author_id, title, body, announcement_type, status, published_at, recipient_count)
				values (?, ?, ?, ?, ?, 'NORMAL', 'PUBLISHED', ?, 3)""", id, school, author, MARKER + "TITLE", MARKER + "BODY", publishedAt);
		UUID reader = recipient(id, school, "GUARDIAN", true);
		recipient(id, school, "GUARDIAN", true);
		recipient(id, school, "STUDENT", false);
		this.jdbc.update("""
				insert into announcement_acknowledgements (announcement_id, user_id, school_id, first_read_at) values (?, ?, ?, ?)""", id,
				reader, school, publishedAt);
	}

	private UUID recipient(UUID announcement, UUID school, String role, boolean notified) {
		UUID user = this.personas.createUser("analytics-recipient", "ACTIVE");
		this.jdbc.update("""
				insert into announcement_recipients (id, announcement_id, school_id, user_id, recipient_role, notified_at)
				values (?, ?, ?, ?, ?, case when ? then now() end)""", Ids.newId(), announcement, school, user, role, notified);
		return user;
	}

	/**
	 * A roll of a class on {@code day}: first mark at 08:00:00, then 08:00:30 and 08:01:00 (so 60 seconds), and a late edit at
	 * 14:00 that the measure ignores.
	 */
	protected void roll(UUID school, UUID teacher, LocalDate day) {
		UUID klass = this.personas.newClass(school, "analytics-roll-" + Ids.newId().toString().substring(0, 8));
		UUID session = Ids.newId();
		this.jdbc.update("""
				insert into attendance_sessions (id, school_id, class_id, attendance_date, slot, taken_by, taken_at, status)
				values (?, ?, ?, ?, 'DAY', ?, ?, 'SUBMITTED')""", session, school, klass, java.sql.Date.valueOf(day), teacher, at(day, 8, 0));
		int[][] times = { { 8, 0, 0 }, { 8, 0, 30 }, { 8, 1, 0 }, { 14, 0, 0 } };
		for (int[] t : times) {
			UUID student = this.personas.newStudent(school, MARKER + "pupil");
			this.jdbc.update("""
					insert into attendance_records (id, attendance_session_id, school_id, class_id, attendance_date, student_id, status,
					                                recorded_by, recorded_at, source)
					values (?, ?, ?, ?, ?, ?, 'PRESENT', ?, ?, 'ONLINE')""", Ids.newId(), session, school, klass, java.sql.Date.valueOf(day),
					student, teacher, at(day, t[0], t[1], t[2]));
		}
	}

	protected void syncOperation(UUID school, String type, String status, Timestamp receivedAt) {
		UUID user = this.personas.createUser("analytics-syncer", "ACTIVE");
		this.jdbc.update("""
				insert into sync_operations (id, user_id, device_id, client_operation_id, school_id, operation_type, entity_type, status,
				                             client_created_at, recorded_at, received_at, payload_purged_at)
				values (?, ?, ?, ?, ?, ?, 'ROLL', ?, ?, ?, ?, ?)""", Ids.newId(), user, Ids.newId(), Ids.newId(), school, type, status, receivedAt,
				receivedAt, receivedAt, receivedAt);
	}

	/**
	 * A report on a case that opened at {@code opened}; when {@code firstResponse} is given, a hold at 08:30 (not a response) and
	 * an ASSIGN at that time (the first human response).
	 */
	protected void report(UUID school, LocalDate day, Timestamp firstResponse) {
		UUID reporter = this.personas.createUser("analytics-reporter", "ACTIVE");
		UUID actor = this.personas.createUser("analytics-moderator", "ACTIVE");
		UUID kase = Ids.newId();
		UUID target = Ids.newId();
		Timestamp opened = at(day, 8, 0);
		this.jdbc.update("""
				insert into moderation_cases (id, school_id, queue, target_type, target_id, source, status, decision, created_at)
				values (?, ?, 'SCHOOL', 'POST', ?, 'USER_REPORT', ?, ?, ?)""", kase, school, target,
				(firstResponse != null) ? "RESOLVED" : "OPEN", (firstResponse != null) ? "NO_ACTION" : null, opened);
		this.jdbc.update("""
				insert into content_reports (id, case_id, reporter_id, reporter_role, school_id, target_type, target_id, reason_code, details, created_at)
				values (?, ?, ?, 'GUARDIAN', ?, 'POST', ?, 'SPAM', ?, ?)""", Ids.newId(), kase, reporter, school, target, MARKER + "REPORT DETAILS",
				opened);
		if (firstResponse != null) {
			this.jdbc.update("insert into moderation_actions (id, case_id, actor_id, action, notes, created_at) values (?, ?, ?, 'HOLD_SET', ?, ?)",
					Ids.newId(), kase, actor, MARKER + "NOTE", at(day, 8, 30));
			this.jdbc.update("insert into moderation_actions (id, case_id, actor_id, action, notes, created_at) values (?, ?, ?, 'ASSIGN', ?, ?)",
					Ids.newId(), kase, actor, MARKER + "NOTE", firstResponse);
			this.jdbc.update("insert into moderation_actions (id, case_id, actor_id, action, notes, created_at) values (?, ?, ?, 'NO_ACTION', ?, ?)",
					Ids.newId(), kase, actor, MARKER + "NOTE", at(day.plusDays(1), 9, 0));
		}
	}

	/** A portfolio item of the student created at {@code createdAt}; returns its id. */
	protected UUID portfolioItem(UUID school, UUID student, Timestamp createdAt) {
		UUID portfolio = this.jdbc.query("select id from portfolios where student_id = ? and school_id = ?", (rs, i) -> rs.getObject("id", UUID.class),
				student, school).stream().findFirst().orElseGet(() -> {
					UUID id = Ids.newId();
					this.jdbc.update("insert into portfolios (id, student_id, school_id) values (?, ?, ?)", id, student, school);
					return id;
				});
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into portfolio_items (id, portfolio_id, school_id, student_id, created_by, item_type, title, status, created_at)
				values (?, ?, ?, ?, ?, 'TEXT', ?, 'SUBMITTED', ?)""", id, portfolio, school, student, student, MARKER + "PORTFOLIO TITLE", createdAt);
		return id;
	}

	protected void portfolioTransition(UUID item, UUID actor, String action, Timestamp at) {
		this.jdbc.update("insert into portfolio_approvals (id, item_id, action, actor_id, note, created_at) values (?, ?, ?, ?, ?, ?)", Ids.newId(),
				item, action, actor, MARKER + "NOTE", at);
	}

	/** A post written by the user (a write for the weekly-active-teachers measure). */
	protected void post(UUID school, UUID author, String role, Timestamp createdAt) {
		this.jdbc.update("""
				insert into posts (id, scope_type, school_id, author_id, author_role, status, body, created_at)
				values (?, 'SCHOOL', ?, ?, ?, 'DRAFT', ?, ?)""", Ids.newId(), school, author, role, MARKER + "POST BODY", createdAt);
	}

}
