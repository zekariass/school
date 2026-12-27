package com.nemaz.school.assignments.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.assignments.application.AssignmentModels.AssignmentStatus;
import com.nemaz.school.assignments.application.AssignmentRows.AssignmentRow;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.translation.ContentTranslator;
import com.nemaz.school.translation.ContentTranslator.Field;
import com.nemaz.school.translation.ContentTranslator.SourceType;
import com.nemaz.school.translation.ContentTranslator.TranslationJob;
import com.nemaz.school.translation.ItemTranslationView;
import com.nemaz.school.translation.TranslationArea;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * "Translate" of an assignment's title and instructions (proposed decision D76), switch {@code assignments.translation.enabled}
 * (per school, default off). The read rule is {@code GET .../assignments/{id}}'s (the one {@code AssignmentAudience} predicate:
 * addressed students and their guardians once PUBLISHED or CLOSED, the class's teachers), and only a PUBLISHED or CLOSED
 * assignment is translated (never a draft or a scheduled one). The names of the class's students are masked. Submissions and
 * feedback (children's work and a teacher's words about it) are never translated.
 */
@Service
public class AssignmentTranslations {

	private final AssignmentAccess access;

	private final AssignmentQueries queries;

	private final ContentTranslator translator;

	private final JdbcClient jdbc;

	AssignmentTranslations(AssignmentAccess access, AssignmentQueries queries, ContentTranslator translator, JdbcClient jdbc) {
		this.access = access;
		this.queries = queries;
		this.translator = translator;
		this.jdbc = jdbc;
	}

	public ItemTranslationView translate(CurrentUser user, UUID schoolId, UUID assignmentId, String language) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow row = this.queries.require(user, schoolId, assignmentId);
		if (row.status() != AssignmentStatus.PUBLISHED && row.status() != AssignmentStatus.CLOSED) {
			throw ApiException.conflict("assignments.translation_not_published");
		}
		List<UUID> students = this.jdbc.sql("select student_id from class_students where class_id = :c and status = 'ACTIVE'")
			.param("c", row.classId())
			.query(UUID.class)
			.list();
		return ItemTranslationView.of(this.translator.translate(user,
				new TranslationJob(TranslationArea.ASSIGNMENTS, schoolId, SourceType.ASSIGNMENT, row.id(), null,
						List.of(new Field("title", row.title()), new Field("instructions", row.instructions())), students,
						language)));
	}

}
