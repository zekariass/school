package com.nemaz.school.support;

import java.util.function.Consumer;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.flyway.autoconfigure.FlywayConnectionDetails;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The migration role (the owner of the schema; the container's superuser in the tests) for what a test may do and the application
 * may not (U-52): the application, and the {@code JdbcTemplate} a test autowires, connect as the runtime login, which has no DDL, no
 * TRUNCATE, no {@code session_replication_role} and no way into the retention hatch.
 *
 * <ul>
 * <li>{@link #withoutTriggers} for clean-ups and set-ups that must step past a guard trigger (an append-only ledger, a status that
 * only moves forward): one owner transaction with {@code session_replication_role = replica}, which also skips foreign keys, so
 * delete children first.</li>
 * <li>{@link #purge} for a delete through the retention hatch, as the purge functions do (triggers stay on, only DELETE passes).</li>
 * <li>{@link #jdbc} for DDL or a statement on {@code retention_purge_marks}; {@link #tx} for an owner transaction.</li>
 * </ul>
 * Never use it to arrange what the test then claims the application can do: assertions about the application's own privileges go
 * through the autowired (runtime) {@code JdbcTemplate}.
 */
public class DatabaseAdmin implements DisposableBean {

	private final HikariDataSource dataSource;

	private final JdbcTemplate jdbc;

	private final TransactionTemplate tx;

	private final FlywayConnectionDetails owner;

	public DatabaseAdmin(FlywayConnectionDetails owner) {
		this.owner = owner;
		HikariConfig config = new HikariConfig();
		config.setJdbcUrl(owner.getJdbcUrl());
		config.setUsername(owner.getUsername());
		config.setPassword(owner.getPassword());
		config.setMaximumPoolSize(4);
		config.setMinimumIdle(0);
		config.setPoolName("database-admin");
		this.dataSource = new HikariDataSource(config);
		this.jdbc = new JdbcTemplate(this.dataSource);
		this.tx = new TransactionTemplate(new DataSourceTransactionManager(this.dataSource));
	}

	/** The JDBC URL of the database (the same for both roles). */
	public String jdbcUrl() {
		return this.owner.getJdbcUrl();
	}

	/** The migration role's name. */
	public String ownerName() {
		return this.owner.getUsername();
	}

	/** The migration role's password (test-only credentials). */
	public String ownerPassword() {
		return this.owner.getPassword();
	}

	/** The owner's connection (auto-commit). */
	public JdbcTemplate jdbc() {
		return this.jdbc;
	}

	/** Transactions on the owner's connection. */
	public TransactionTemplate tx() {
		return this.tx;
	}

	/** Runs {@code work} in one owner transaction with triggers (and foreign-key checks) off. */
	public void withoutTriggers(Consumer<JdbcTemplate> work) {
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			work.accept(this.jdbc);
		});
	}

	/** One delete with the retention hatch open for this owner transaction only; returns the rows deleted. */
	public int purge(String sql, Object... args) {
		Integer deleted = this.tx.execute((status) -> {
			this.jdbc.execute("select retention_purge_begin('test.cleanup')");
			int n = this.jdbc.update(sql, args);
			this.jdbc.execute("select retention_purge_end()");
			return n;
		});
		return (deleted != null) ? deleted : 0;
	}

	@Override
	public void destroy() {
		this.dataSource.close();
	}

}
