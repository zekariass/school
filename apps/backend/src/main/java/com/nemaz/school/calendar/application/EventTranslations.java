package com.nemaz.school.calendar.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.calendar.application.CalendarModels.EventScope;
import com.nemaz.school.calendar.application.CalendarModels.EventType;
import com.nemaz.school.calendar.application.EventRows.EventRow;
import com.nemaz.school.translation.ContentTranslator;
import com.nemaz.school.translation.ContentTranslator.Field;
import com.nemaz.school.translation.ContentTranslator.SourceType;
import com.nemaz.school.translation.ContentTranslator.TranslationJob;
import com.nemaz.school.translation.ItemTranslationView;
import com.nemaz.school.translation.TranslationArea;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * "Translate" of an event's title and description (proposed decision D76), switch {@code calendar.translation.enabled} (per
 * school, default off). The read rule is {@code GET /events/{id}}'s ({@link EventViews#requireVisible}, the same SQL predicate
 * as the calendar union). Only events of a school's calendar (scope SCHOOL, CAMPUS, GRADE_LEVEL, CLASS): <b>never a parent
 * meeting</b> (its title may name a child and its audience is the invitees), a personal event, or an occurrence's own changed
 * text (the series' title and description are translated). For a class event the names of the class's students are masked.
 */
@Service
public class EventTranslations {

	private final EventViews views;

	private final ContentTranslator translator;

	private final JdbcClient jdbc;

	EventTranslations(EventViews views, ContentTranslator translator, JdbcClient jdbc) {
		this.views = views;
		this.translator = translator;
		this.jdbc = jdbc;
	}

	/** An event of a school's calendar: never a parent meeting (its title may name a child) or a personal event. */
	static boolean translatable(EventRow row) {
		return row.schoolId() != null && row.type() != EventType.PARENT_MEETING && row.scope() != EventScope.INVITEES
				&& row.scope() != EventScope.PERSONAL && row.regardingStudentId() == null;
	}

	public ItemTranslationView translate(CurrentUser user, UUID eventId, String language) {
		EventRow row = this.views.requireVisible(user, eventId, false);
		if (!translatable(row)) {
			throw ApiException.forbidden("event.translation_not_allowed");
		}
		List<UUID> students = (row.classId() == null) ? List.of()
				: this.jdbc.sql("select student_id from class_students where class_id = :c and status = 'ACTIVE'")
					.param("c", row.classId())
					.query(UUID.class)
					.list();
		return ItemTranslationView.of(this.translator.translate(user,
				new TranslationJob(TranslationArea.CALENDAR, row.schoolId(), SourceType.CALENDAR_EVENT, row.id(), null,
						List.of(new Field("title", row.title()), new Field("description", row.description())), students,
						language)));
	}

}
