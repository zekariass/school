package com.nemaz.school.communications.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.communications.application.AnnouncementModels.AnnouncementStatus;
import com.nemaz.school.communications.application.AnnouncementModels.AnnouncementTranslation;
import com.nemaz.school.communications.application.AnnouncementModels.AnnouncementView;
import com.nemaz.school.translation.ContentTranslator;
import com.nemaz.school.translation.ContentTranslator.Field;
import com.nemaz.school.translation.ContentTranslator.SourceType;
import com.nemaz.school.translation.ContentTranslator.TranslationJob;
import com.nemaz.school.translation.ItemTranslationView;
import com.nemaz.school.translation.TranslationArea;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * "Translate" of an announcement (proposed decision D76, which narrows D5): a translation a person wrote always wins; a machine
 * translation is offered only when the announcement has none in the reader's language, and is always labelled. The read rule is
 * the one of {@code GET .../announcements/{id}} ({@link AnnouncementViews#view}: recipients and late joiners of a live
 * announcement, its author and managers; a taken-down one only to its author), and only a PUBLISHED announcement is translated
 * (never a draft, a scheduled or a withdrawn one). The title and the body leave the platform with the names of the people a USER
 * audience addresses, and of the children of the guardians it addresses, masked; switch {@code announcements.translation.enabled}
 * (per school, default off).
 */
@Service
public class AnnouncementTranslations {

	private final AnnouncementViews views;

	private final ContentTranslator translator;

	private final JdbcClient jdbc;

	AnnouncementTranslations(AnnouncementViews views, ContentTranslator translator, JdbcClient jdbc) {
		this.views = views;
		this.translator = translator;
		this.jdbc = jdbc;
	}

	public ItemTranslationView translate(CurrentUser user, UUID schoolId, UUID announcementId, String language) {
		AnnouncementView view = this.views.view(user, schoolId, announcementId);
		if (view.status() != AnnouncementStatus.PUBLISHED) {
			throw ApiException.conflict("announcement.translation_not_published");
		}
		String target = this.translator.target(user, schoolId, language);
		AnnouncementTranslation human = view.translations().get(target);
		if (human != null) {
			return new ItemTranslationView(human.title(), human.body(), view.bodyLanguageCode(), target, false, null, true);
		}
		return ItemTranslationView.of(this.translator.translate(user,
				new TranslationJob(TranslationArea.ANNOUNCEMENTS, schoolId, SourceType.ANNOUNCEMENT, announcementId,
						view.bodyLanguageCode(), List.of(new Field("title", view.title()), new Field("body", view.body())),
						addressed(announcementId, schoolId), target)));
	}

	/** The people a USER audience names, and the school's students who are children of the guardians it names. */
	private List<UUID> addressed(UUID announcementId, UUID schoolId) {
		return this.jdbc.sql("""
				select a.user_id from announcement_audiences a where a.announcement_id = :id and a.audience_type = 'USER'
				union
				select g.student_id from announcement_audiences a
				join student_guardians g on g.guardian_id = a.user_id
				join school_students s on s.student_id = g.student_id and s.school_id = :school
				where a.announcement_id = :id and a.audience_type = 'USER'""")
			.param("id", announcementId)
			.param("school", schoolId)
			.query(UUID.class)
			.list();
	}

}
