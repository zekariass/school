package com.nemaz.school.tutors.application;

import com.nemaz.school.media.MediaDeleted;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * A deleted photo leaves the listing (the tutor removed it in the media API). Idempotent: clearing a reference that is already
 * gone changes nothing. Documents are not touched: a document that belongs to a review cannot be deleted by its tutor
 * ({@link TutorMediaPolicy#canManage}), and what retention removes stays on its row as history.
 */
@Component
class TutorMediaEvents {

	private final JdbcClient jdbc;

	TutorMediaEvents(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@ApplicationModuleListener
	void on(MediaDeleted event) {
		this.jdbc.sql("update tutor_profiles set photo_media_id = null, updated_at = now(), version = version + 1 where photo_media_id = :id")
			.param("id", event.mediaId())
			.update();
	}

}
