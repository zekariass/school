package com.nemaz.school.system.events;

import java.util.List;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V23_01: the outbox's once-a-minute resubmission read (Spring Modulith's incomplete-publications query) is served by the partial
 * index {@code event_publication_incomplete_idx}. The migration applying is proven by the context starting; this checks the index is
 * the one meant and that the planner can serve the exact predicate from it (sequential scans are switched off for the check, because
 * on the near-empty table of a test the planner prefers one).
 */
@IntegrationTest
class EventPublicationIndexTest {

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate tx;

	@Test
	void incompletePublicationsHaveAPartialIndexTheResubmissionQueryCanUse() {
		String definition = this.jdbc.queryForObject(
				"select indexdef from pg_indexes where tablename = 'event_publication' and indexname = 'event_publication_incomplete_idx'",
				String.class);
		assertThat(definition).contains("(publication_date)").contains("completion_date IS NULL").contains("status = 'PROCESSING'");

		List<String> plan = this.tx.execute((status) -> {
			this.jdbc.execute("set local enable_seqscan = off");
			return this.jdbc.queryForList("""
					explain select id, completion_date, event_type, listener_id, publication_date, serialized_event, status,
					               completion_attempts, last_resubmission_date
					from event_publication
					where (completion_date is null or status is not null and status = 'PROCESSING') and publication_date < now()
					order by publication_date asc""", String.class);
		});
		assertThat(String.join("\n", plan)).contains("event_publication_incomplete_idx");
	}

}
