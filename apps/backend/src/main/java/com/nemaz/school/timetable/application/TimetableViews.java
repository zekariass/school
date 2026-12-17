package com.nemaz.school.timetable.application;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.timetable.application.LessonQueries.Found;
import com.nemaz.school.timetable.application.LessonQueries.Frag;
import com.nemaz.school.timetable.application.TimetableModels.Capabilities;
import com.nemaz.school.timetable.application.TimetableModels.LessonList;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What people read: the published timetable as the lessons of real dates (after the day's override), for a class (its week), for
 * the caller ("my day": the lessons they teach or substitute, their own classes' lessons as a student, or their child's as a
 * guardian), for one teacher or one room (managers). Drafts are never read here. Access is decided before any lesson is read:
 * <ul>
 * <li>a class: {@code ClassAccess.canView} (404 {@code class.not_found} otherwise) or {@code school.timetable.manage};</li>
 * <li>mine: a member of the school; a guardian names the child ({@code studentId}) and gets that child's classes only: a custody
 * restricted, revoked, pending or academics-less guardian, or the guardian of another child, gets 404
 * {@code timetable.student_not_found};</li>
 * <li>one teacher: that teacher themself, or a manager; one room: a manager.</li>
 * </ul>
 * A window is at most {@value #MAX_WINDOW_DAYS} days and holds at most {@value #CAP} lessons ({@code truncated} says so).
 */
@Service
@Transactional(readOnly = true)
public class TimetableViews {

	static final int MAX_WINDOW_DAYS = 42;

	static final int CAP = 2000;

	private final TimetableAccess access;

	private final LessonQueries queries;

	private final JdbcClient jdbc;

	TimetableViews(TimetableAccess access, LessonQueries queries, JdbcClient jdbc) {
		this.access = access;
		this.queries = queries;
		this.jdbc = jdbc;
	}

	/** What the caller may do in the school's timetable, for menus: 404 unless they belong to the school or guard a child of it. */
	public Capabilities capabilities(CurrentUser user, UUID schoolId) {
		if (this.access.canSee(user, schoolId)) {
			this.access.requireVisible(user, schoolId);
		}
		else if (!this.access.guardsAChildOf(user, schoolId)) {
			throw ApiException.notFound("school.not_found");
		}
		boolean enabled = this.access.enabled(schoolId);
		boolean manage = enabled && this.access.canManage(user, schoolId);
		return new Capabilities(enabled, manage, this.access.zone(schoolId, null).getId(), manage && this.access.generatorEnabled(schoolId));
	}

	/** The week (Monday to Sunday) of {@code date} (default: today in the class's zone) for a class. */
	public LessonList classWeek(CurrentUser user, UUID schoolId, UUID classId, LocalDate date) {
		ClassRef ref = this.access.viewableClass(user, schoolId, classId);
		ZoneId zone = this.access.zone(schoolId, ref.campusId());
		LocalDate day = (date != null) ? date : this.access.today(zone);
		LocalDate from = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		Found found = this.queries.lessons(schoolId, from, from.plusDays(6), Frag.byClass(classId), CAP);
		return new LessonList(from, from.plusDays(6), zone.getId(), classId, ref.name(), found.lessons(), found.truncated());
	}

	/** The caller's own lessons (or, with {@code studentId}, a guardian's child's) between two dates, inclusive. */
	public LessonList mine(CurrentUser user, UUID schoolId, LocalDate from, LocalDate to, UUID studentId) {
		Frag where;
		if (studentId != null) {
			this.access.requireChild(user, schoolId, studentId);
			where = Frag.ofStudents(java.util.List.of(studentId));
		}
		else {
			this.access.requireMember(user, schoolId);
			where = Frag.mine(user.userId(), java.util.List.of());
		}
		return window(schoolId, from, to, where, null);
	}

	/** One teacher's lessons (and substitutions): the teacher themself, or a manager. */
	public LessonList teacher(CurrentUser user, UUID schoolId, UUID teacherId, LocalDate from, LocalDate to) {
		if (teacherId.equals(user.userId())) {
			this.access.requireMember(user, schoolId);
		}
		else {
			this.access.requireManage(user, schoolId);
		}
		return window(schoolId, from, to, Frag.teaching(teacherId), null);
	}

	/** One room's lessons: managers. */
	public LessonList room(CurrentUser user, UUID schoolId, UUID roomId, LocalDate from, LocalDate to) {
		this.access.requireManage(user, schoolId);
		boolean known = this.jdbc.sql("select exists (select 1 from rooms where id = :r and school_id = :s)")
			.param("r", roomId)
			.param("s", schoolId)
			.query(Boolean.class)
			.single();
		if (!known) {
			throw ApiException.notFound("timetable.room_not_found");
		}
		return window(schoolId, from, to, Frag.room(roomId), null);
	}

	private LessonList window(UUID schoolId, LocalDate from, LocalDate to, Frag where, UUID classId) {
		ZoneId zone = this.access.zone(schoolId, null);
		LocalDate start = (from != null) ? from : this.access.today(zone);
		LocalDate end = (to != null) ? to : start.plusDays(6);
		if (end.isBefore(start)) {
			throw ApiException.badRequest("timetable.window_invalid");
		}
		if (start.plusDays(MAX_WINDOW_DAYS).isBefore(end)) {
			throw ApiException.badRequest("timetable.window_too_large");
		}
		Found found = this.queries.lessons(schoolId, start, end, where, CAP);
		return new LessonList(start, end, zone.getId(), classId, null, found.lessons(), found.truncated());
	}

}
