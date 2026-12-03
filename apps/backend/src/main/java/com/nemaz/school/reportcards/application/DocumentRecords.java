package com.nemaz.school.reportcards.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.media.MediaService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The one place that removes documents for good (erasure and retention, never a request path). A file under a legal hold keeps
 * its documents. The caller's transaction must already have set the retention hatch.
 */
@Component
class DocumentRecords {

	private final JdbcClient jdbc;

	private final MediaService media;

	DocumentRecords(JdbcClient jdbc, MediaService media) {
		this.jdbc = jdbc;
		this.media = media;
	}

	/** True when a file of the student's documents in the school is under a legal hold. */
	boolean held(UUID studentId, UUID schoolId) {
		return this.jdbc.sql("""
				select exists (select 1 from school_documents d join media m on m.id = d.media_id
				  where d.student_id = :student and d.school_id = :school and m.legal_hold)""")
			.param("student", studentId)
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	/** Removes the student's documents and requests in the school, and discards the files; returns how many documents. */
	int erase(UUID studentId, UUID schoolId) {
		List<UUID> files = this.jdbc.sql("""
				select media_id from school_documents where student_id = :student and school_id = :school and media_id is not null""")
			.param("student", studentId)
			.param("school", schoolId)
			.query(UUID.class)
			.list();
		this.jdbc.sql("delete from transcript_requests where student_id = :student and school_id = :school")
			.param("student", studentId)
			.param("school", schoolId)
			.update();
		// one statement: documents that replace each other go together
		int removed = this.jdbc.sql("delete from school_documents where student_id = :student and school_id = :school")
			.param("student", studentId)
			.param("school", schoolId)
			.update();
		files.forEach(this.media::discard);
		return removed;
	}

}
