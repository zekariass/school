package com.nemaz.school.identity;

import java.util.List;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V22_02: users.email and users.username are citext and the JPA lookups bind the value as text, so the predicate is
 * {@code (email)::text = $1}; the partial expression indexes of V22_02 are on that expression and the planner uses them for it. The
 * planner is told not to scan sequentially because on the near-empty table of a test it would.
 */
@IntegrationTest
class UserLookupIndexTest {

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate tx;

	@Test
	void emailAndUsernameLookupsByTextUseAnIndex() {
		assertThat(plan("select id from users where email::text = ?")).contains("ix_users_email_text");
		assertThat(plan("select id from users where username::text = ?")).contains("ix_users_username_text");
	}

	private String plan(String query) {
		List<String> lines = this.tx.execute((status) -> {
			this.jdbc.execute("set local enable_seqscan = off");
			return this.jdbc.queryForList("explain " + query.replace("?", "'someone@example.com'"), String.class);
		});
		return String.join("\n", lines);
	}

}
