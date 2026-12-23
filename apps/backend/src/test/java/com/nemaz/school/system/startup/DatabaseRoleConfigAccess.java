package com.nemaz.school.system.startup;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

/** Opens the package-private start-up check of {@link DatabaseRoleConfig} to tests in other packages. */
public final class DatabaseRoleConfigAccess {

	private DatabaseRoleConfigAccess() {
	}

	public static List<String> problems(JdbcTemplate jdbc) {
		return DatabaseRoleConfig.privilegedRuntimeProblems(jdbc);
	}

}
