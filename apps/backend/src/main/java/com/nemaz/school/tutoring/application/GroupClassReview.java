package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutors.ReviewedListingContent;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The group classes in the listing review (M47, docs 2: "group class titles and descriptions join the reviewed text"): the reviewers' queue
 * shows the title, description and image of every class of the tutor that waits (PENDING_REVIEW); the approval of the listing publishes
 * them (PUBLISHED), a rejection returns them to the tutor's drafts. Runs in the reviewer's transaction; nothing is logged or audited here
 * (the decision is audited by the tutors module with ids and codes).
 */
@Component
class GroupClassReview implements ReviewedListingContent {

	static final String KIND = "GROUP_CLASS";

	private final JdbcClient jdbc;

	GroupClassReview(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public List<Item> pending(UUID tutorId) {
		return this.jdbc.sql("""
				select id, title, description, image_media_id from tutoring_group_classes
				 where tutor_id = :t and status = 'PENDING_REVIEW' and erased_at is null order by submitted_at, id""")
			.param("t", tutorId)
			.query((rs, i) -> new Item(KIND, Rows.uuid(rs, "id"), rs.getString("title"), rs.getString("description"), Rows.uuid(rs, "image_media_id")))
			.list();
	}

	@Override
	public void approved(UUID tutorId, Instant at) {
		this.jdbc.sql("""
				update tutoring_group_classes set status = 'PUBLISHED', published_at = coalesce(published_at, :at), approved_image_media_id = image_media_id,
				       updated_at = :at, version = version + 1
				 where tutor_id = :t and status = 'PENDING_REVIEW'""")
			.param("t", tutorId)
			.param("at", BookingStore.ts(at))
			.update();
	}

	@Override
	public void rejected(UUID tutorId, Instant at) {
		this.jdbc.sql("""
				update tutoring_group_classes set status = 'DRAFT', updated_at = :at, version = version + 1 where tutor_id = :t and status = 'PENDING_REVIEW'""")
			.param("t", tutorId)
			.param("at", BookingStore.ts(at))
			.update();
	}

}
