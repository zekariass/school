package com.nemaz.school.system;

import java.io.PrintStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.output.MigrateResult;

/**
 * One-shot migrate mode of the backend image: applies the Flyway migrations and exits with a status
 * code, without starting Spring, a web server, Redis or storage. A deploy runs it once, before the
 * new version takes traffic ({@code docker run ... school-backend --migrate}); the application itself
 * then only <em>validates</em> the schema in {@code staging} and {@code prod}
 * ({@code school.migrations.mode=validate}).
 *
 * <p>
 * Triggered by the argument {@code --migrate} or {@code SCHOOL_MIGRATE_ONLY=true}. Reads {@code DB_URL},
 * {@code DB_USERNAME} and {@code DB_PASSWORD}: the <em>migration</em> role, which owns the schema (U-52). With
 * {@code DB_RUNTIME_USERNAME} and {@code DB_RUNTIME_PASSWORD} it then also prepares the API's own login, a member of the
 * runtime role ({@link RuntimeLogin}): created when missing, its password set when it changed. Concurrent runs are safe: Flyway
 * takes a database lock on its history table, so a second runner waits and then finds nothing to do, and the login is prepared
 * under an advisory lock.
 *
 * <p>
 * Exit codes: {@code 0} migrated (or already up to date), {@code 1} the migration (or preparing the runtime login) failed,
 * {@code 2} the connection settings are missing or invalid.
 */
public final class DatabaseMigrator {

	public static final int EXIT_OK = 0;

	public static final int EXIT_FAILED = 1;

	public static final int EXIT_BAD_CONFIG = 2;

	static final String LOCATION = "classpath:db/migration";

	private DatabaseMigrator() {
	}

	/** Whether the process was asked to migrate and exit. */
	public static boolean requested(String[] args, Map<String, String> environment) {
		for (String arg : args) {
			if ("--migrate".equals(arg)) {
				return true;
			}
		}
		return "true".equalsIgnoreCase(environment.get("SCHOOL_MIGRATE_ONLY"));
	}

	/** Runs the migrations configured by {@code environment}; returns the process exit code. */
	public static int run(Map<String, String> environment, PrintStream out) {
		List<String> problems = new ArrayList<>();
		String url = value(environment, "DB_URL");
		String user = value(environment, "DB_USERNAME");
		String password = value(environment, "DB_PASSWORD");
		if (url == null) {
			problems.add("DB_URL is not set");
		}
		else if (!url.startsWith("jdbc:postgresql://")) {
			problems.add("DB_URL must be a PostgreSQL JDBC URL starting with jdbc:postgresql://");
		}
		if (user == null) {
			problems.add("DB_USERNAME is not set");
		}
		if (password == null) {
			problems.add("DB_PASSWORD is not set");
		}
		String runtimeUser = value(environment, "DB_RUNTIME_USERNAME");
		String runtimePassword = value(environment, "DB_RUNTIME_PASSWORD");
		if (runtimeUser != null && runtimePassword == null) {
			problems.add("DB_RUNTIME_PASSWORD is not set (DB_RUNTIME_USERNAME is)");
		}
		if (runtimeUser != null && runtimeUser.equals(user)) {
			problems.add("DB_RUNTIME_USERNAME must differ from DB_USERNAME (the migration role): the API gets its own login");
		}
		if (!problems.isEmpty()) {
			out.println(summary(problems));
			return EXIT_BAD_CONFIG;
		}
		try {
			Flyway flyway = Flyway.configure()
				.dataSource(url, user, password)
				.locations(LOCATION)
				.connectRetries(3)
				.load();
			MigrateResult result = flyway.migrate();
			out.println("Migration finished: " + result.migrationsExecuted + " migration(s) applied, schema version "
					+ ((result.targetSchemaVersion != null) ? result.targetSchemaVersion : "unchanged"));
		}
		catch (FlywayException ex) {
			// The message names the failing migration; connection passwords are not part of Flyway messages.
			out.println("Migration FAILED: " + ex.getMessage());
			return EXIT_FAILED;
		}
		if (runtimeUser == null) {
			out.println("DB_RUNTIME_USERNAME is not set: the API's runtime login is not managed by this job "
					+ "(docs/ops/Runbook.md section 6.1)");
			return EXIT_OK;
		}
		try (Connection connection = DriverManager.getConnection(url, user, password)) {
			out.println(RuntimeLogin.ensure(connection, url, runtimeUser, runtimePassword).describe());
			return EXIT_OK;
		}
		catch (SQLException | RuntimeLogin.RuntimeLoginException ex) {
			// RuntimeLogin's messages name roles and problems, never a password
			out.println("Runtime login FAILED: " + ex.getMessage());
			return EXIT_FAILED;
		}
	}

	private static String summary(List<String> problems) {
		StringBuilder text = new StringBuilder("Invalid configuration for the migrate job: ").append(problems.size())
			.append(" problem(s)");
		problems.forEach((problem) -> text.append("\n  - ").append(problem));
		return text.toString();
	}

	private static String value(Map<String, String> environment, String name) {
		String value = environment.get(name);
		return (value == null || value.isBlank()) ? null : value.trim();
	}

}
