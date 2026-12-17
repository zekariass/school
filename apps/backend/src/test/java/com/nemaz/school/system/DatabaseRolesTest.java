package com.nemaz.school.system;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.TestcontainersConfiguration;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.DatabaseAdmin;
import com.nemaz.school.support.Personas;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * U-52: the application connects as a runtime login (a member of {@code school_runtime}) that reads and writes rows and does nothing
 * else, and the migration role (the owner) is the only one that can step past the append-only triggers. Every statement here that
 * claims something of the application runs on the autowired {@code JdbcTemplate}, which is the application's own connection.
 */
@IntegrationTest
class DatabaseRolesTest {

	/** Tables the runtime role reads but never changes or deletes from: their trigger refuses every change (the *_append_only ones). */
	static final List<String> NO_UPDATE_NO_DELETE = List.of("account_lock_actions", "attendance_checkin_removals", "attendance_checkins",
			"audit_logs", "classroom_presence", "consent_records", "lesson_plan_reviews", "lesson_plan_revisions", "moderation_actions",
			"payment_allocations", "payment_reversals", "payment_settlement_reports", "payment_transactions", "point_transactions",
			"portfolio_approvals", "portfolio_collection_approvals", "result_amendments", "safeguarding_incident_notes",
			"school_settlement_entries", "sms_delivery_attempts", "staff_attendance_corrections", "student_fee_credits",
			"tutor_wallet_entries");

	/** Tables whose guard trigger allows some updates but no delete outside a purge. */
	static final List<String> NO_DELETE = List.of("cash_session_counts", "cash_sessions", "fee_credit_applications", "fee_credit_returns",
			"manual_payments", "payment_discrepancies", "payment_settlement_lines", "plan_price_tiers", "plan_prices",
			"platform_invoice_payments", "platform_invoices", "receipts", "school_billing_discounts", "school_documents",
			"school_payout_lines", "support_access_sessions");

	/** The SECURITY DEFINER functions of the schema; a new one is reviewed here (search_path, grants, what it lets through). */
	static final List<String> DEFINER_FUNCTIONS = List.of("audit_logs_ensure_partition", "purge_attendance_checkins",
			"purge_classroom_presence", "purge_lesson_plan", "purge_moderation_actions", "purge_point_transactions",
			"purge_portfolio_approvals", "purge_portfolio_collection_approvals", "purge_result_amendments",
			"purge_safeguarding_incident_notes", "purge_school_documents", "purge_sms_delivery_attempts", "retention_purge_active");

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	DatabaseAdmin databaseAdmin;

	@Autowired
	Personas personas;

	@Test
	void theApplicationConnectsAsALimitedRuntimeLogin() {
		Map<String, Object> me = this.jdbc.queryForMap("""
				select current_user as name, r.rolsuper, r.rolcreaterole, r.rolcreatedb, r.rolreplication, r.rolbypassrls,
				       pg_has_role(current_user, 'school_runtime', 'MEMBER') as runtime,
				       pg_has_role(current_user, (select relowner from pg_class where oid = 'public.audit_logs'::regclass), 'MEMBER') as owner
				from pg_roles r where r.rolname = current_user""");
		assertThat(me).containsEntry("name", TestcontainersConfiguration.RUNTIME_USER)
			.containsEntry("rolsuper", false)
			.containsEntry("rolcreaterole", false)
			.containsEntry("rolcreatedb", false)
			.containsEntry("rolreplication", false)
			.containsEntry("rolbypassrls", false)
			.containsEntry("runtime", true)
			.containsEntry("owner", false);
		// it owns nothing in the schema
		assertThat(this.jdbc.queryForObject("""
				select (select count(*) from pg_class where relowner = r.oid) + (select count(*) from pg_proc where proowner = r.oid)
				from pg_roles r where r.rolname = current_user""", Long.class)).isZero();
		// the deployed profiles' start-up check finds nothing wrong with it, and refuses the owner
		assertThat(com.nemaz.school.system.startup.DatabaseRoleConfigAccess.problems(this.jdbc)).isEmpty();
		assertThat(com.nemaz.school.system.startup.DatabaseRoleConfigAccess.problems(this.databaseAdmin.jdbc()))
			.contains("is a superuser", "is not a member of school_runtime");
	}

	@Test
	void theRuntimeRoleCanNeitherChangeTheSchemaNorSwitchTheGuardsOff() {
		String marker = "test.roles." + UUID.randomUUID();
		this.jdbc.update("insert into audit_logs (action, outcome) values (?, 'SUCCESS')", marker);
		try {
			assertThatThrownBy(() -> this.jdbc.update("delete from audit_logs where action = ?", marker))
				.hasStackTraceContaining("permission denied for table audit_logs");
			assertThatThrownBy(() -> this.jdbc.update("update audit_logs set outcome = 'DENIED' where action = ?", marker))
				.hasStackTraceContaining("permission denied for table audit_logs");
			// triggers cannot be switched off: not by replication role, not by ALTER, not by DROP
			assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> this.jdbc.execute("set local session_replication_role = replica")))
				.hasStackTraceContaining("permission denied to set parameter");
			assertThatThrownBy(() -> this.jdbc.execute("alter table audit_logs disable trigger all")).hasStackTraceContaining("must be owner");
			assertThatThrownBy(() -> this.jdbc.execute("drop trigger tr_audit_logs_append_only on audit_logs"))
				.hasStackTraceContaining("must be owner");
			// no DDL at all, no TRUNCATE of an ordinary table, no new role
			assertThatThrownBy(() -> this.jdbc.execute("create table u52_probe (id int)")).hasStackTraceContaining("permission denied for schema public");
			assertThatThrownBy(() -> this.jdbc.execute("alter table users add column u52_probe int")).hasStackTraceContaining("must be owner");
			assertThatThrownBy(() -> this.jdbc.execute("drop table sms_alerts")).hasStackTraceContaining("must be owner");
			assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> {
				status.setRollbackOnly();
				this.jdbc.execute("truncate sms_alerts");
			})).hasStackTraceContaining("permission denied for table sms_alerts");
			assertThatThrownBy(() -> this.jdbc.execute("create role u52_probe")).hasStackTraceContaining("permission denied");
			// Flyway's history is read only
			assertThatThrownBy(() -> this.jdbc.update("delete from flyway_schema_history where false"))
				.hasStackTraceContaining("permission denied for table flyway_schema_history");
			assertThat(this.jdbc.queryForObject("select count(*) from flyway_schema_history", Long.class)).isPositive();
		}
		finally {
			assertThat(this.databaseAdmin.purge("delete from audit_logs where action = ?", marker)).isEqualTo(1);
		}
	}

	@Test
	void theRetentionHatchCannotBeOpenedByTheRuntimeRole() {
		// the old custom setting: any role may set it, and it opens nothing
		assertThat(this.tx.<String>execute((status) -> this.jdbc.queryForObject("select set_config('school.retention_purge', 'on', true)",
				String.class))).isEqualTo("on");
		// the hatch helpers and the marks belong to the owner
		assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> this.jdbc.execute("select retention_purge_begin('test.attack')")))
			.hasStackTraceContaining("permission denied for function retention_purge_begin");
		assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> this.jdbc.update(
				"insert into retention_purge_marks (xid, job) values (pg_current_xact_id(), 'test.attack')")))
			.hasStackTraceContaining("permission denied for table retention_purge_marks");
		assertThatThrownBy(() -> this.jdbc.queryForObject("select count(*) from retention_purge_marks", Long.class))
			.hasStackTraceContaining("permission denied for table retention_purge_marks");
		// the test the triggers make is open to it, and false
		assertThat(this.tx.<Boolean>execute((status) -> this.jdbc.queryForObject("select retention_purge_active()", Boolean.class))).isFalse();
		// the marks table is empty outside a purge function: a purge closes what it opened
		assertThat(this.databaseAdmin.jdbc().queryForObject("select count(*) from retention_purge_marks", Long.class)).isZero();
		// no function of the schema still honours the old setting
		assertThat(this.jdbc.queryForList("""
				select p.oid::regprocedure::text from pg_proc p
				where p.pronamespace = 'public'::regnamespace and p.prosrc like '%school.retention_purge%'""", String.class)).isEmpty();
	}

	@Test
	void privilegesFollowTheRulesForEveryTable() {
		// every table and partition of the schema: rows for the runtime role, never TRUNCATE, REFERENCES or TRIGGER
		List<Map<String, Object>> tables = this.jdbc.queryForList("""
				select c.relname as name,
				       has_table_privilege('school_runtime', c.oid, 'SELECT') as s, has_table_privilege('school_runtime', c.oid, 'INSERT') as i,
				       has_table_privilege('school_runtime', c.oid, 'UPDATE') as u, has_table_privilege('school_runtime', c.oid, 'DELETE') as d,
				       has_table_privilege('school_runtime', c.oid, 'TRUNCATE') or has_table_privilege('school_runtime', c.oid, 'REFERENCES')
				         or has_table_privilege('school_runtime', c.oid, 'TRIGGER') as other,
				       c.relispartition as partition, (select p.relname from pg_inherits i join pg_class p on p.oid = i.inhparent
				                                       where i.inhrelid = c.oid) as parent
				from pg_class c where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'p')""");
		assertThat(tables).hasSizeGreaterThan(100);
		for (Map<String, Object> t : tables) {
			String name = (String) t.get("name");
			String table = (Boolean.TRUE.equals(t.get("partition"))) ? (String) t.get("parent") : name;
			assertThat(t.get("other")).as("%s: TRUNCATE, REFERENCES or TRIGGER", name).isEqualTo(false);
			if (name.equals("retention_purge_marks")) {
				assertThat(List.of(t.get("s"), t.get("i"), t.get("u"), t.get("d"))).as(name).containsOnly(false);
				continue;
			}
			assertThat(t.get("s")).as("%s: SELECT", name).isEqualTo(true);
			if (name.equals("flyway_schema_history")) {
				assertThat(List.of(t.get("i"), t.get("u"), t.get("d"))).as(name).containsOnly(false);
				continue;
			}
			assertThat(t.get("i")).as("%s: INSERT", name).isEqualTo(true);
			assertThat(t.get("u")).as("%s: UPDATE", name).isEqualTo(!NO_UPDATE_NO_DELETE.contains(table));
			assertThat(t.get("d")).as("%s: DELETE", name).isEqualTo(!NO_UPDATE_NO_DELETE.contains(table) && !NO_DELETE.contains(table));
		}
		// sequences (identity and serial columns): usage
		assertThat(this.jdbc.queryForList("""
				select c.relname from pg_class c where c.relnamespace = 'public'::regnamespace and c.relkind = 'S'
				  and case when c.relkind = 'S' then not has_sequence_privilege('school_runtime', c.oid, 'USAGE') else false end""",
				String.class)).isEmpty();
	}

	/**
	 * The guard for tables added later: a table whose trigger honours the retention hatch has no DELETE for the runtime role, and a
	 * table whose trigger refuses every change (a {@code *_append_only} function on UPDATE) has no UPDATE either. A new append-only
	 * table that forgets its {@code revoke} fails here.
	 */
	@Test
	void everyAppendOnlyTableIsOutOfTheRuntimeRolesReach() {
		List<String> deletable = this.jdbc.queryForList("""
				select distinct c.relname from pg_trigger t join pg_class c on c.oid = t.tgrelid join pg_proc p on p.oid = t.tgfoid
				where not t.tgisinternal and c.relnamespace = 'public'::regnamespace and not c.relispartition
				  and p.prosrc like '%retention_purge_active()%' and has_table_privilege('school_runtime', c.oid, 'DELETE')""", String.class);
		assertThat(deletable).as("tables behind the retention hatch that the runtime role may still delete from").isEmpty();
		List<String> updatable = this.jdbc.queryForList("""
				select distinct c.relname from pg_trigger t join pg_class c on c.oid = t.tgrelid join pg_proc p on p.oid = t.tgfoid
				where not t.tgisinternal and c.relnamespace = 'public'::regnamespace and not c.relispartition
				  and p.proname like '%\\_append\\_only' and (t.tgtype & 16) = 16
				  and has_table_privilege('school_runtime', c.oid, 'UPDATE')""", String.class);
		assertThat(updatable).as("append-only tables that the runtime role may still update").isEmpty();
		// and the lists above name only real tables
		for (String table : NO_UPDATE_NO_DELETE) {
			assertThat(this.jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, table)).as(table).isTrue();
		}
		for (String table : NO_DELETE) {
			assertThat(this.jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, table)).as(table).isTrue();
		}
	}

	@Test
	void securityDefinerFunctionsPinTheirSearchPathAndAreGrantedOnlyToTheRuntimeRole() {
		List<Map<String, Object>> functions = this.jdbc.queryForList("""
				select p.proname as name, array_to_string(p.proconfig, ',') as config,
				       has_function_privilege('public', p.oid, 'EXECUTE') as public_execute,
				       has_function_privilege('school_runtime', p.oid, 'EXECUTE') as runtime_execute
				from pg_proc p where p.pronamespace = 'public'::regnamespace and p.prosecdef order by 1""");
		assertThat(functions).extracting((f) -> f.get("name")).containsExactlyElementsOf(DEFINER_FUNCTIONS);
		for (Map<String, Object> f : functions) {
			assertThat((String) f.get("config")).as("%s pins its search path, pg_temp last", f.get("name"))
				.isEqualTo("search_path=pg_catalog, public, pg_temp");
			assertThat(f.get("public_execute")).as("%s is not executable by PUBLIC", f.get("name")).isEqualTo(false);
			assertThat(f.get("runtime_execute")).as("%s is executable by the runtime role", f.get("name")).isEqualTo(true);
		}
		// the owner's helpers are not the runtime role's
		for (String helper : List.of("retention_purge_begin(text)", "retention_purge_end()", "retention_purge_record(text,text,integer)")) {
			assertThat(this.jdbc.queryForObject("select has_function_privilege('school_runtime', ?, 'EXECUTE')", Boolean.class, helper))
				.as(helper).isFalse();
		}
	}

	@Test
	void aPurgeFunctionDeletesOnlyItsOwnRowsAndLeavesAnAuditRow() {
		UUID schoolId = this.personas.newSchool("Purge function school");
		UUID other = this.personas.newSchool("Purge function held school");
		UUID student = this.personas.newStudent(schoolId, "Purge Kid");
		UUID category = Ids.newId();
		UUID otherCategory = Ids.newId();
		this.jdbc.update("insert into point_categories (id, school_id, name_i18n) values (?, ?, '{\"en\": \"Purge\"}')", category, schoolId);
		this.jdbc.update("insert into point_categories (id, school_id, name_i18n) values (?, ?, '{\"en\": \"Purge\"}')", otherCategory, other);
		UUID kept = Ids.newId();
		UUID gone = Ids.newId();
		this.jdbc.update("""
				insert into point_transactions (id, school_id, student_id, context, academic_year_id, category_id, polarity, points, awarder_role)
				values (?, ?, ?, 'SCHOOL', ?, ?, 'POSITIVE', 1, 'SYSTEM')""", gone, schoolId, student, this.personas.currentYear(schoolId), category);
		this.jdbc.update("""
				insert into point_transactions (id, school_id, student_id, context, academic_year_id, category_id, polarity, points, awarder_role)
				values (?, ?, ?, 'SCHOOL', ?, ?, 'POSITIVE', 1, 'SYSTEM')""", kept, other, student, this.personas.currentYear(other), otherCategory);
		try {
			// the arguments are required: a missing list of held schools is refused, not read as "none"
			assertThatThrownBy(() -> this.jdbc.queryForObject("select purge_point_transactions(?, null)", Integer.class, student))
				.hasMessageContaining("arguments are required");
			long auditBefore = this.jdbc.queryForObject("select count(*) from audit_logs where action = 'retention.purge' and target_type = 'point_transactions'", Long.class);
			Integer purged = this.tx.execute((status) -> this.jdbc.queryForObject("select purge_point_transactions(?, ?)", Integer.class, student,
					new UUID[] { other }));
			assertThat(purged).isEqualTo(1);
			assertThat(this.jdbc.queryForList("select id from point_transactions where student_id = ?", UUID.class, student)).containsExactly(kept);
			// the purge left its audit row (function and count only), which the runtime role cannot remove
			Map<String, Object> audit = this.jdbc.queryForMap("""
					select metadata->>'function' as function, (metadata->>'rows')::int as rows, actor_user_id, target_id from audit_logs
					where action = 'retention.purge' and target_type = 'point_transactions' order by id desc limit 1""");
			assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'retention.purge' and target_type = 'point_transactions'", Long.class))
				.isEqualTo(auditBefore + 1);
			assertThat(audit).containsEntry("function", "purge_point_transactions").containsEntry("rows", 1);
			assertThat(audit.get("actor_user_id")).isNull();
			assertThat(audit.get("target_id")).isNull();
			// and after the function returned, the hatch is shut again in the same transaction
			assertThat(this.tx.<Boolean>execute((status) -> {
				this.jdbc.queryForObject("select purge_point_transactions(?, ?)", Integer.class, student, new UUID[] { other });
				return this.jdbc.queryForObject("select retention_purge_active()", Boolean.class);
			})).isFalse();
		}
		finally {
			this.databaseAdmin.purge("delete from point_transactions where student_id = ?", student);
			this.jdbc.update("delete from point_categories where id in (?, ?)", category, otherCategory);
		}
	}

	@Test
	void theAuditPartitionFunctionCreatesOneMonthAndRefusesNonsense() {
		assertThatThrownBy(() -> this.jdbc.queryForObject("select audit_logs_ensure_partition(null)", String.class))
			.hasMessageContaining("a month between 2000 and 2999");
		assertThatThrownBy(() -> this.jdbc.queryForObject("select audit_logs_ensure_partition(date '1999-12-01')", String.class))
			.hasMessageContaining("a month between 2000 and 2999");
		String name = this.jdbc.queryForObject("select audit_logs_ensure_partition(date '2098-07-31')", String.class);
		try {
			assertThat(name).isEqualTo("audit_logs_y2098m07");
			// idempotent
			assertThat(this.jdbc.queryForObject("select audit_logs_ensure_partition(date '2098-07-01')", String.class)).isEqualTo(name);
			assertThat(this.tx.<String>execute((status) -> {
				this.jdbc.execute("set local timezone = 'UTC'");
				return this.jdbc.queryForObject("select pg_get_expr(c.relpartbound, c.oid) from pg_class c where c.relname = ?", String.class,
						name);
			})).contains("2098-07-01 00:00:00+00", "2098-08-01 00:00:00+00");
			assertThat(this.jdbc.queryForObject("select exists (select 1 from pg_trigger t where t.tgrelid = cast(? as regclass) "
					+ "and t.tgname = 'tr_audit_logs_append_only')", Boolean.class, name)).isTrue();
		}
		finally {
			this.databaseAdmin.jdbc().execute("drop table if exists " + name);
		}
	}

	@Test
	void theRuntimeLoginIsPreparedAndItsPasswordRotated() throws Exception {
		String url = this.databaseAdmin.jdbcUrl();
		String owner = this.databaseAdmin.ownerName();
		String password = this.databaseAdmin.ownerPassword();
		String login = "school_test_rotation";
		try (Connection admin = DriverManager.getConnection(url, owner, password)) {
			RuntimeLogin.Result first = RuntimeLogin.ensure(admin, url, login, "first-test-password-1");
			assertThat(first.created()).isTrue();
			assertThat(first.passwordSet()).isTrue();
			assertThat(first.granted()).isTrue();
			// nothing to do the second time
			assertThat(RuntimeLogin.ensure(admin, url, login, "first-test-password-1").describe()).endsWith("unchanged");
			// a new password: set, and the old one no longer signs in
			RuntimeLogin.Result rotated = RuntimeLogin.ensure(admin, url, login, "second-test-password-2");
			assertThat(rotated.passwordSet()).isTrue();
			assertThat(rotated.created()).isFalse();
			try (Connection runtime = DriverManager.getConnection(url, login, "second-test-password-2")) {
				assertThat(runtime.isValid(5)).isTrue();
			}
			assertThatThrownBy(() -> DriverManager.getConnection(url, login, "first-test-password-1").close())
				.hasMessageContaining("password authentication failed");
			// never the migration role itself, never a role that is more than a login
			assertThatThrownBy(() -> RuntimeLogin.ensure(admin, url, owner, "whatever-password-1"))
				.hasMessageContaining("must not be the migration role");
			this.databaseAdmin.jdbc().execute("alter role " + login + " createdb");
			assertThatThrownBy(() -> RuntimeLogin.ensure(admin, url, login, "second-test-password-2"))
				.hasMessageContaining("CREATEROLE, CREATEDB, REPLICATION or BYPASSRLS");
			assertThatThrownBy(() -> RuntimeLogin.ensure(admin, url, "Bad Name", "whatever-password-1"))
				.hasMessageContaining("lower-case letters");
		}
		finally {
			this.databaseAdmin.jdbc().execute("drop role if exists " + login);
		}
	}

}
