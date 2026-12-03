package com.nemaz.school.grading.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.grading.GradesPublished;
import com.nemaz.school.grading.ResultAmended;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The event grading reacts to: results were released. The notification is <b>generic</b>: the school's name only, never a mark,
 * a title, a subject or a child. It goes, once per publication ({@code alreadyNotified}: delivery is at least once), to the
 * students who have a published result in it and to their guardians (ACTIVE link, not custody-restricted, allowing notifications
 * and academics), unless the school turned {@code grading.notify_on_publish} off. What is true is re-read when the handler runs.
 */
@Component
class GradingNotifications {

	static final String TYPE = "RESULTS_PUBLISHED";

	static final String SETTING = "grading.notify_on_publish";

	static final String AMENDED = "RESULT_AMENDED";

	private final NotificationService notifications;

	private final JdbcClient jdbc;

	private final SettingsService settings;

	GradingNotifications(NotificationService notifications, JdbcClient jdbc, SettingsService settings) {
		this.notifications = notifications;
		this.jdbc = jdbc;
		this.settings = settings;
	}

	@ApplicationModuleListener
	void on(GradesPublished event) {
		if (event.kind() == GradesPublished.Kind.MARKLIST_ASSESSMENT) {
			// the marklist's one PERIOD event tells the families (once); this one only feeds the evidence
			return;
		}
		if (!this.settings.getBoolean(SETTING, SettingScope.school(event.schoolId()))) {
			return;
		}
		List<UUID> students = (event.kind() == GradesPublished.Kind.ASSESSMENT) ? assessmentStudents(event) : periodStudents(event);
		if (students.isEmpty()) {
			return;
		}
		Set<UUID> people = new LinkedHashSet<>(students);
		people.addAll(this.jdbc.sql("""
				select distinct sg.guardian_id from student_guardians sg
				where sg.student_id in (:students) and sg.status = 'ACTIVE' and not sg.custody_restricted
				  and sg.can_receive_notifications and sg.can_view_academics""")
			.param("students", students)
			.query(UUID.class)
			.list());
		Set<UUID> fresh = new LinkedHashSet<>();
		for (UUID person : people) {
			if (!this.notifications.alreadyNotified(person, TYPE, "grading_publication", event.batchId())) {
				fresh.add(person);
			}
		}
		if (fresh.isEmpty()) {
			return;
		}
		String school = this.jdbc.sql("select name from schools where id = :id").param("id", event.schoolId()).query(String.class).single();
		this.notifications.notify(NotificationRequest.to(TYPE, fresh)
			.args(school)
			.path("/grades")
			.school(event.schoolId())
			.source("grading_publication", event.batchId())
			.build());
	}

	/**
	 * A published result was amended (M40): the student and their guardians (ACTIVE, not custody-restricted, notifications and academics
	 * allowed) are told, once, that a result in a subject changed on a date. Never the marks, a rank or the reason. Not switched off by
	 * {@code grading.notify_on_publish}: a family must learn that what it was told changed (a person may still mute the type).
	 */
	@ApplicationModuleListener
	void on(ResultAmended event) {
		boolean active = this.jdbc.sql("select exists (select 1 from school_students where school_id = :school and student_id = :student and status = 'ACTIVE')")
			.param("school", event.schoolId())
			.param("student", event.studentId())
			.query(Boolean.class)
			.single();
		if (!active) {
			return;
		}
		Set<UUID> people = new LinkedHashSet<>();
		people.add(event.studentId());
		people.addAll(this.jdbc.sql("""
				select distinct sg.guardian_id from student_guardians sg
				where sg.student_id = :student and sg.status = 'ACTIVE' and not sg.custody_restricted
				  and sg.can_receive_notifications and sg.can_view_academics""")
			.param("student", event.studentId())
			.query(UUID.class)
			.list());
		Set<UUID> fresh = new LinkedHashSet<>();
		for (UUID person : people) {
			if (!this.notifications.alreadyNotified(person, AMENDED, "grading_amendment", event.eventId())) {
				fresh.add(person);
			}
		}
		if (fresh.isEmpty()) {
			return;
		}
		String subject = this.jdbc.sql("select name from subjects where id = :id").param("id", event.subjectId()).query(String.class).optional().orElse("");
		this.notifications.notify(NotificationRequest.to(AMENDED, fresh)
			.args(subject, event.amendedOn().toString())
			.path("/grades")
			.school(event.schoolId())
			.source("grading_amendment", event.eventId())
			.build());
	}

	private List<UUID> assessmentStudents(GradesPublished event) {
		return this.jdbc.sql("""
				select distinct r.student_id from assessment_results r
				join assessments a on a.id = r.assessment_id and a.status = 'PUBLISHED'
				join school_students ss on ss.student_id = r.student_id and ss.school_id = r.school_id and ss.status = 'ACTIVE'
				where r.assessment_id = :id and r.status = 'PUBLISHED'""")
			.param("id", event.assessmentId())
			.query(UUID.class)
			.list();
	}

	private List<UUID> periodStudents(GradesPublished event) {
		return this.jdbc.sql("""
				select distinct pg.student_id from period_grades pg
				join school_students ss on ss.student_id = pg.student_id and ss.school_id = pg.school_id and ss.status = 'ACTIVE'
				where pg.class_id = :class and pg.subject_id = :subject and pg.academic_period_id = :period and pg.status = 'PUBLISHED'""")
			.param("class", event.classId())
			.param("subject", event.subjectId())
			.param("period", event.academicPeriodId())
			.query(UUID.class)
			.list();
	}

}
