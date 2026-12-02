package com.nemaz.school.library.application;

import java.sql.Timestamp;
import java.time.Clock;

import com.nemaz.school.media.MediaDeleted;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Clears the reference of a resource whose file the media module deleted (an administrator, a retention job): a published resource
 * with nothing left to open is archived instead of staying broken. Idempotent (delivery is at least once).
 */
@Component
class LibraryMediaEvents {

	private final JdbcClient jdbc;

	private final Clock clock;

	LibraryMediaEvents(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(MediaDeleted event) {
		this.jdbc.sql("""
				update library_resources set media_id = null, is_downloadable = false, updated_at = :now, version = version + 1,
				       status = case when status in ('PUBLISHED', 'PENDING_REVIEW') then 'ARCHIVED' else status end
				where media_id = :media""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("media", event.mediaId())
			.update();
	}

}
