package com.nemaz.school.governance;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.support.Personas;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Helpers for the M21b hook tests: call a module's {@link PersonalDataHook} directly (export, and erase in a transaction like the
 * request processor does) and read rows. The tests seed their own school with {@link Personas} and never depend on another test's
 * data (every person and school is new).
 */
abstract class HookTestSupport {

	@Autowired
	protected List<PersonalDataHook> hooks;

	@Autowired
	protected Personas personas;

	@Autowired
	protected JdbcTemplate jdbc;

	/** The owner (U-52): the append-only triggers also stop it, which is what these tests prove. */
	@Autowired
	protected com.nemaz.school.support.DatabaseAdmin databaseAdmin;

	@Autowired
	protected TransactionTemplate tx;

	@Autowired
	protected JsonMapper mapper;

	protected PersonalDataHook hook(String module) {
		return this.hooks.stream().filter((h) -> h.module().equals(module)).findFirst().orElseThrow();
	}

	protected ExportSection export(String module, UUID person) {
		return this.tx.execute((status) -> hook(module).export(new DataSubject(person)));
	}

	/** The export as JSON text, to assert what it holds and what it never holds. */
	protected String exportJson(String module, UUID person) {
		return this.mapper.writeValueAsString(export(module, person).data());
	}

	protected ErasureResult erase(String module, UUID person) {
		return erase(module, person, Set.of());
	}

	protected ErasureResult erase(String module, UUID person, Set<UUID> heldSchools) {
		return this.tx.execute((status) -> hook(module).erase(new ErasureContext(UUID.randomUUID(), person, person, heldSchools)));
	}

	protected int count(String sql, Object... args) {
		Integer n = this.jdbc.queryForObject(sql, Integer.class, args);
		return (n != null) ? n : 0;
	}

	protected static void assertIdempotent(ErasureResult second) {
		org.assertj.core.api.Assertions.assertThat(second.outcome()).isIn(ErasureResult.Outcome.NOTHING_HELD, ErasureResult.Outcome.RETAINED);
	}

}
