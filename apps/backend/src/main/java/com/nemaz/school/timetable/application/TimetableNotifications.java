package com.nemaz.school.timetable.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.timetable.TimetableLessonChanged;
import com.nemaz.school.timetable.TimetablePublished;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The events the timetable reacts to: notifications with <b>generic</b> text (the school's name only: never a subject, a class,
 * a child, the substitute, the date's reason or a room). Delivery is at least once, so every handler is idempotent
 * ({@code alreadyNotified}); what is true is re-read when the handler runs.
 * <ul>
 * <li>{@code TIMETABLE_PUBLISHED} to the ACTIVE teachers who have a lesson in the version (the people who must look at it);</li>
 * <li>{@code TIMETABLE_LESSON_CHANGED} to the substitute and, unless the school turned {@code timetable.notify_guardians} off, to
 * the guardians of the class's ACTIVE students whose link is ACTIVE, not custody-restricted and allows notifications and academics.
 * Students are not pushed (they find the change in the calendar). Taking an override back tells the same people again.</li>
 * </ul>
 */
@Component
class TimetableNotifications {

	static final String PUBLISHED = "TIMETABLE_PUBLISHED";

	static final String LESSON_CHANGED = "TIMETABLE_LESSON_CHANGED";

	static final String NOTIFY_GUARDIANS = "timetable.notify_guardians";

	private final NotificationService notifications;

	private final JdbcClient jdbc;

	private final SettingsService settings;

	TimetableNotifications(NotificationService notifications, JdbcClient jdbc, SettingsService settings) {
		this.notifications = notifications;
		this.jdbc = jdbc;
		this.settings = settings;
	}

	@ApplicationModuleListener
	void on(TimetablePublished event) {
		boolean live = this.jdbc.sql("select exists (select 1 from timetable_versions where id = :id and status in ('PUBLISHED', 'SUPERSEDED'))")
			.param("id", event.versionId())
			.query(Boolean.class)
			.single();
		if (!live) {
			return;
		}
		List<UUID> teachers = this.jdbc.sql("""
				select distinct et.teacher_id from timetable_entry_teachers et
				join school_staff st on st.user_id = et.teacher_id and st.school_id = et.school_id and st.status = 'ACTIVE'
				where et.timetable_version_id = :version""")
			.param("version", event.versionId())
			.query(UUID.class)
			.list();
		send(teachers, PUBLISHED, "timetable_version", event.versionId(), event.schoolId(), "/timetable");
	}

	@ApplicationModuleListener
	void on(TimetableLessonChanged event) {
		UUID classId = this.jdbc.sql("select class_id from timetable_entries where id = :id")
			.param("id", event.entryId())
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (classId == null) {
			return;
		}
		if (!event.removed()) {
			boolean stillThere = this.jdbc.sql("select exists (select 1 from timetable_overrides where id = :id)")
				.param("id", event.overrideId())
				.query(Boolean.class)
				.single();
			if (!stillThere) {
				return;
			}
		}
		String source = event.removed() ? "timetable_override_removed" : "timetable_override";
		String date = event.onDate().toString();
		if (event.substituteTeacherId() != null) {
			send(List.of(event.substituteTeacherId()), LESSON_CHANGED, source, event.overrideId(), event.schoolId(), "/timetable?date=" + date);
		}
		if (this.settings.getBoolean(NOTIFY_GUARDIANS, SettingScope.school(event.schoolId()))) {
			send(guardians(event.schoolId(), classId), LESSON_CHANGED, source, event.overrideId(), event.schoolId(),
					"/timetable/classes/" + classId + "?date=" + date);
		}
	}

	private List<UUID> guardians(UUID schoolId, UUID classId) {
		return this.jdbc.sql("""
				select distinct sg.guardian_id from student_guardians sg
				join class_students cs on cs.student_id = sg.student_id and cs.class_id = :class and cs.status = 'ACTIVE'
				join school_students ss on ss.student_id = sg.student_id and ss.school_id = :school and ss.status = 'ACTIVE'
				where sg.status = 'ACTIVE' and not sg.custody_restricted and sg.can_receive_notifications and sg.can_view_academics""")
			.param("class", classId)
			.param("school", schoolId)
			.query(UUID.class)
			.list();
	}

	/** One notification per person once per source; the text carries the school's name only. */
	private void send(List<UUID> people, String type, String sourceType, UUID sourceId, UUID schoolId, String path) {
		Set<UUID> fresh = new LinkedHashSet<>();
		for (UUID person : people) {
			if (!this.notifications.alreadyNotified(person, type, sourceType, sourceId)) {
				fresh.add(person);
			}
		}
		if (fresh.isEmpty()) {
			return;
		}
		String school = this.jdbc.sql("select name from schools where id = :id").param("id", schoolId).query(String.class).single();
		this.notifications.notify(NotificationRequest.to(type, fresh)
			.args(school)
			.path(path)
			.school(schoolId)
			.source(sourceType, sourceId)
			.build());
	}

}
