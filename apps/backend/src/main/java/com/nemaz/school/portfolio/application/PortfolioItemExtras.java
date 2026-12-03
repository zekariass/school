package com.nemaz.school.portfolio.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;

import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What hangs on an item since M20 and must go with it: its formal feedback, its learning-objective tags and its places in
 * collections. {@link #retract} is the text-erasing half of a delete or an erasure (the row stays as a tombstone); {@link #purge}
 * is the final removal by the retention job and the erasure of a data-subject request. Neither writes a log line, an audit row or
 * an event with a text in it.
 */
@Component
class PortfolioItemExtras {

	private final JdbcClient jdbc;

	private final CurriculumTagging tagging;

	private final Clock clock;

	PortfolioItemExtras(JdbcClient jdbc, CurriculumTagging tagging, Clock clock) {
		this.jdbc = jdbc;
		this.tagging = tagging;
		this.clock = clock;
	}

	/** Erases the feedback text and rubric scores of the item (rows stay as RETRACTED), drops its objective tags and its places in collections. */
	void retract(UUID itemId) {
		this.jdbc.sql("""
				update portfolio_feedback set status = 'RETRACTED', body = null, rubric_id = null, rubric_title = null, score = null,
				  max_score = null, retracted_at = :now, updated_at = :now where item_id = :id and status = 'PUBLISHED'""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", itemId)
			.update();
		this.jdbc.sql("delete from portfolio_feedback_scores where feedback_id in (select id from portfolio_feedback where item_id = :id)")
			.param("id", itemId)
			.update();
		this.jdbc.sql("delete from portfolio_collection_items where item_id = :id").param("id", itemId).update();
		this.tagging.removeAllTags(CurriculumTargetType.PORTFOLIO_ITEM, itemId);
	}

	/** Removes the rows of the item for good (before the item's own row goes). */
	void purge(UUID itemId) {
		this.jdbc.sql("delete from portfolio_feedback where item_id = :id").param("id", itemId).update();
		this.jdbc.sql("delete from portfolio_collection_items where item_id = :id").param("id", itemId).update();
		this.tagging.removeAllTags(CurriculumTargetType.PORTFOLIO_ITEM, itemId);
	}

}
