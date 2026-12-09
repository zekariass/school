package com.nemaz.school.tutors.application;

import java.util.UUID;

import com.nemaz.school.tutors.TutorListingStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link TutorListingStatus} from the directory's own definition of a visible listing ({@link TutorDirectoryAccess#VISIBLE}), so
 * that a tutor can be contacted exactly when they can be found. The listing subscription (M27 item 2) adds the live subscription to
 * that fragment; this bean then answers with it, unchanged.
 */
@Component
@Transactional(readOnly = true)
class DirectoryListingStatus implements TutorListingStatus {

	private final JdbcClient jdbc;

	DirectoryListingStatus(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean isLive(UUID tutorId) {
		if (tutorId == null) {
			return false;
		}
		return this.jdbc.sql("select exists (select 1 from tutor_profiles p join users u on u.id = p.user_id where p.user_id = :t and "
				+ TutorDirectoryAccess.VISIBLE + ")")
			.param("t", tutorId)
			.query(Boolean.class)
			.single();
	}

}
