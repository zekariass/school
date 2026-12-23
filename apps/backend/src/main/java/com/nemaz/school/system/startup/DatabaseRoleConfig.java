package com.nemaz.school.system.startup;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.nemaz.school.system.RuntimeLogin;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The two database roles of U-52 at application level.
 *
 * <ul>
 * <li><b>Local profile and tests</b> ({@code school.database.runtime.username} set): Spring's Flyway runs as the migration role
 * ({@code spring.flyway.user}) and, after migrating, prepares the runtime login the datasource then connects with
 * ({@link RuntimeLogin}), so a developer's database needs no manual step.</li>
 * <li><b>Deployed profiles</b> ({@code staging}, {@code prod}): the application refuses to start when its own database login is
 * more than a runtime login: a superuser, the owner of the schema (or a member of the owner), a role with CREATEROLE, CREATEDB,
 * REPLICATION or BYPASSRLS, or not a member of {@value RuntimeLogin#GROUP}. {@code staging} may be started anyway with
 * {@code SCHOOL_DATABASE_ALLOW_PRIVILEGED_RUNTIME=true} (a warning is logged); {@code prod} never.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class DatabaseRoleConfig {

	private static final Logger log = LoggerFactory.getLogger(DatabaseRoleConfig.class);

	@Bean
	@ConditionalOnProperty(name = "school.database.runtime.username")
	Callback runtimeLoginAfterMigrate(Environment environment) {
		return new RuntimeLoginCallback(environment);
	}

	@Bean
	@Profile("deployed")
	SmartInitializingSingleton runtimeRoleGuard(JdbcTemplate jdbc, Environment environment) {
		return () -> {
			List<String> problems = privilegedRuntimeProblems(jdbc);
			if (problems.isEmpty()) {
				return;
			}
			String message = "The API connects to the database as a role that " + String.join(", ", problems)
					+ ". Connect it as a runtime login instead: DB_USERNAME a member of " + RuntimeLogin.GROUP
					+ " (the migrate job prepares it from DB_RUNTIME_USERNAME and DB_RUNTIME_PASSWORD; docs/ops/Runbook.md section 6.1)";
			boolean staging = !environment.acceptsProfiles(Profiles.of("prod"));
			if (staging && environment.getProperty("school.database.allow-privileged-runtime", Boolean.class, false)) {
				log.warn("{} (allowed in staging by SCHOOL_DATABASE_ALLOW_PRIVILEGED_RUNTIME)", message);
				return;
			}
			throw new IllegalStateException(message);
		};
	}

	/** Why the application's own login is more than a runtime login; empty when it is one. */
	static List<String> privilegedRuntimeProblems(JdbcTemplate jdbc) {
		Map<String, Object> row = jdbc.queryForMap("""
				select r.rolsuper as superuser,
				       (r.rolcreaterole or r.rolcreatedb or r.rolreplication or r.rolbypassrls) as attributes,
				       pg_has_role(current_user, c.relowner, 'MEMBER') as owner,
				       case when exists (select 1 from pg_roles where rolname = ?)
				            then pg_has_role(current_user, cast(? as name), 'MEMBER') else false end as runtime
				from pg_roles r cross join pg_class c
				where r.rolname = current_user and c.oid = 'public.audit_logs'::regclass""", RuntimeLogin.GROUP,
				RuntimeLogin.GROUP);
		List<String> problems = new ArrayList<>();
		if (Boolean.TRUE.equals(row.get("superuser"))) {
			problems.add("is a superuser");
		}
		else if (Boolean.TRUE.equals(row.get("owner"))) {
			// a superuser is "a member" of every role, so this is only said of the others
			problems.add("owns the schema (or is a member of its owner)");
		}
		if (Boolean.TRUE.equals(row.get("attributes"))) {
			problems.add("holds CREATEROLE, CREATEDB, REPLICATION or BYPASSRLS");
		}
		if (!Boolean.TRUE.equals(row.get("runtime")) || Boolean.TRUE.equals(row.get("superuser"))) {
			problems.add("is not a member of " + RuntimeLogin.GROUP);
		}
		return problems;
	}

	/** After every migrate of Spring's Flyway (local, tests): the runtime login exists, signs in and is in the group. */
	static final class RuntimeLoginCallback implements Callback {

		private final Environment environment;

		RuntimeLoginCallback(Environment environment) {
			this.environment = environment;
		}

		@Override
		public boolean supports(Event event, Context context) {
			return event == Event.AFTER_MIGRATE;
		}

		@Override
		public boolean canHandleInTransaction(Event event, Context context) {
			return true;
		}

		@Override
		public void handle(Event event, Context context) {
			String username = this.environment.getProperty("school.database.runtime.username");
			String password = this.environment.getProperty("school.database.runtime.password");
			try (Connection connection = context.getConfiguration().getDataSource().getConnection()) {
				// the same database as the application's datasource (Flyway migrates the database the application uses)
				String url = connection.getMetaData().getURL();
				String migrationRole = connection.getMetaData().getUserName();
				if (username == null || username.isBlank() || username.equals(migrationRole)) {
					log.warn("The runtime login is the migration role ({}): the application runs with one database role. "
							+ "Only acceptable for a throwaway local database.", migrationRole);
					return;
				}
				log.info(RuntimeLogin.ensure(connection, url, username, password).describe());
			}
			catch (SQLException ex) {
				throw new IllegalStateException("Could not prepare the runtime login: " + ex.getMessage(), ex);
			}
		}

		@Override
		public String getCallbackName() {
			return "runtime-login";
		}

	}

}
