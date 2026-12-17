package com.nemaz.school.system;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;

import org.postgresql.PGConnection;

/**
 * The database login the API connects with (U-52): a member of the group role {@value #GROUP}, which the migrations create and
 * grant row privileges to (no DDL, no TRUNCATE, no ownership; {@code V84_01__database_roles.sql}). Run by the migration role
 * after the migrations: by the migrate job ({@link DatabaseMigrator}, {@code DB_RUNTIME_USERNAME}/{@code DB_RUNTIME_PASSWORD}) and
 * by Spring's Flyway in the local profile and the tests ({@code school.database.runtime.*}).
 *
 * <p>
 * It creates the login when it is missing (LOGIN, INHERIT and nothing else), sets the password when the given one does not sign in
 * (so a rotation is: change it in {@code .env}, run the migrate job), and grants {@value #GROUP}. It refuses a login that is the
 * migration role itself, a member of it, a superuser, or holds CREATEROLE, CREATEDB, REPLICATION or BYPASSRLS, or that owns
 * objects of the schema. The password is hashed by the driver (SCRAM-SHA-256) before it is sent, so it never appears in a
 * statement or a server log. Several runs at once are serialized by an advisory lock.
 */
public final class RuntimeLogin {

	/** The NOLOGIN group role that holds the runtime privileges. */
	public static final String GROUP = "school_runtime";

	private static final Pattern NAME = Pattern.compile("^[a-z_][a-z0-9_]{2,62}$");

	private RuntimeLogin() {
	}

	/** What happened, for the migrate job's output (never the password). */
	public record Result(String username, boolean created, boolean passwordSet, boolean granted) {

		public String describe() {
			List<String> done = new ArrayList<>();
			if (this.created) {
				done.add("created");
			}
			if (this.passwordSet) {
				done.add("password set");
			}
			if (this.granted) {
				done.add("granted " + GROUP);
			}
			return "Runtime login " + this.username + ": " + (done.isEmpty() ? "unchanged" : String.join(", ", done));
		}

	}

	/** A configuration or privilege problem the operator must fix (the message names it, never a password). */
	public static final class RuntimeLoginException extends RuntimeException {

		public RuntimeLoginException(String message) {
			super(message);
		}

		public RuntimeLoginException(String message, Throwable cause) {
			super(message, cause);
		}

	}

	/**
	 * Makes {@code username} a working runtime login. {@code migration} is a connection of the migration role to the application
	 * database (its auto-commit state is restored); {@code jdbcUrl} is the same database, used to check the password.
	 */
	public static Result ensure(Connection migration, String jdbcUrl, String username, String password) {
		if (username == null || !NAME.matcher(username).matches()) {
			throw new RuntimeLoginException("The runtime login name must be 3 to 63 lower-case letters, digits or underscores");
		}
		if (password == null || password.isBlank()) {
			throw new RuntimeLoginException("The runtime login " + username + " needs a password");
		}
		try {
			boolean autoCommit = migration.getAutoCommit();
			migration.setAutoCommit(false);
			try {
				Result result = ensureInTransaction(migration, jdbcUrl, username, password);
				migration.commit();
				return result;
			}
			catch (SQLException | RuntimeException ex) {
				migration.rollback();
				throw ex;
			}
			finally {
				migration.setAutoCommit(autoCommit);
			}
		}
		catch (SQLException ex) {
			throw new RuntimeLoginException("Could not prepare the runtime login " + username + ": " + ex.getMessage(), ex);
		}
	}

	private static Result ensureInTransaction(Connection db, String jdbcUrl, String username, String password)
			throws SQLException {
		try (Statement lock = db.createStatement()) {
			lock.execute("select pg_advisory_xact_lock(hashtext('school.runtime-login'))");
		}
		String self = single(db, "select current_user", null);
		if (username.equals(self)) {
			throw new RuntimeLoginException("The runtime login must not be the migration role (" + self
					+ "): give the API its own login (docs/ops/Runbook.md section 6.1)");
		}
		if (single(db, "select rolname from pg_roles where rolname = ?", GROUP) == null) {
			throw new RuntimeLoginException("The role " + GROUP + " does not exist: run the migrations first");
		}
		boolean created = false;
		if (single(db, "select rolname from pg_roles where rolname = ?", username) == null) {
			try (Statement create = db.createStatement()) {
				// the name is checked against NAME above, so it is a plain identifier
				create.execute("create role " + username + " login inherit");
			}
			created = true;
		}
		List<String> problems = problems(db, username, self);
		if (!problems.isEmpty()) {
			throw new RuntimeLoginException("The runtime login " + username + " is not limited: " + String.join("; ", problems)
					+ " (docs/ops/Runbook.md section 6.1)");
		}
		boolean passwordSet = false;
		if (created || !signsIn(jdbcUrl, username, password)) {
			db.unwrap(PGConnection.class).alterUserPassword(username, password.toCharArray(), "scram-sha-256");
			passwordSet = true;
		}
		boolean granted = false;
		if (!Boolean.parseBoolean(single(db, "select pg_has_role(cast(? as name), '" + GROUP + "', 'MEMBER')::text", username))) {
			try (Statement grant = db.createStatement()) {
				grant.execute("grant " + GROUP + " to " + username);
			}
			granted = true;
		}
		return new Result(username, created, passwordSet, granted);
	}

	/** Why a role is more than a runtime login; empty when it is fine. */
	static List<String> problems(Connection db, String username, String migrationRole) throws SQLException {
		List<String> problems = new ArrayList<>();
		try (PreparedStatement query = db.prepareStatement("""
				select r.rolcanlogin, r.rolsuper, r.rolcreaterole, r.rolcreatedb, r.rolreplication, r.rolbypassrls,
				       pg_has_role(r.oid, (select oid from pg_roles where rolname = ?), 'MEMBER') as in_migration_role,
				       (select count(*) from pg_class c where c.relowner = r.oid and c.relnamespace = 'public'::regnamespace)
				         + (select count(*) from pg_proc p where p.proowner = r.oid and p.pronamespace = 'public'::regnamespace) as owned
				from pg_roles r where r.rolname = ?""")) {
			query.setString(1, migrationRole);
			query.setString(2, username);
			try (ResultSet row = query.executeQuery()) {
				if (!row.next()) {
					problems.add("it does not exist");
					return problems;
				}
				if (!row.getBoolean("rolcanlogin")) {
					problems.add("it cannot log in");
				}
				if (row.getBoolean("rolsuper")) {
					problems.add("it is a superuser");
				}
				if (row.getBoolean("rolcreaterole") || row.getBoolean("rolcreatedb") || row.getBoolean("rolreplication")
						|| row.getBoolean("rolbypassrls")) {
					problems.add("it holds CREATEROLE, CREATEDB, REPLICATION or BYPASSRLS");
				}
				if (row.getBoolean("in_migration_role")) {
					problems.add("it is a member of the migration role");
				}
				if (row.getLong("owned") > 0) {
					problems.add("it owns tables or functions of the schema");
				}
			}
		}
		return problems;
	}

	private static boolean signsIn(String jdbcUrl, String username, String password) {
		Properties properties = new Properties();
		properties.setProperty("user", username);
		properties.setProperty("password", password);
		properties.setProperty("connectTimeout", "10");
		try (Connection ignored = DriverManager.getConnection(jdbcUrl, properties)) {
			return true;
		}
		catch (SQLException ex) {
			return false;
		}
	}

	private static String single(Connection db, String sql, String parameter) throws SQLException {
		try (PreparedStatement query = db.prepareStatement(sql)) {
			if (parameter != null) {
				query.setString(1, parameter);
			}
			try (ResultSet row = query.executeQuery()) {
				return row.next() ? row.getString(1) : null;
			}
		}
	}

}
