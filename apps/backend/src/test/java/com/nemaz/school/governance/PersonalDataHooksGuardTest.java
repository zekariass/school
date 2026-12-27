package com.nemaz.school.governance;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.SchoolBackendApplication;
import com.nemaz.school.governance.application.PendingModules;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.core.ApplicationModules;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The architecture guard of M21a and M21b: <b>every module that holds personal data registers a {@link PersonalDataHook}</b> (export
 * and erasure), or is classified here as holding none, with the reason; the pending list ({@link PendingModules}) is empty and stays
 * empty (a module built later registers its hook in its own milestone). A hook or a retention purge must also name its own module,
 * data categories are unique, and every table that references a person is named by a hook or listed with its reason.
 */
@IntegrationTest
class PersonalDataHooksGuardTest {

	/** Modules that hold no personal data, with the reason (reviewed: a change here needs the same care as a new hook). */
	static final Map<String, String> NO_PERSONAL_DATA = joined(Map.of(
			"analytics", "daily per-school aggregates and per-country marketplace counts only (no person, no text: AnalyticsSchemaTest)",
			"common", "the shared kernel: no tables",
			"meta", "public platform metadata: no tables",
			"realtime", "socket sessions in memory and Redis pub/sub doorbells (ids only, never stored)",
			"reference", "countries, languages, calendars, administrative areas; addresses of organizations, schools and campuses only",
			"billing", "platform invoices: ids, amounts, dates and codes, no name or text (TutorListingNoTextLeakTest); the only link to a person is "
					+ "the tutor id, which the tutors hook exports and, on erasure, sets to null (paid invoices stay as accounting records)",
			"subscriptions", "plans, prices and the subscription runs of schools, organizations and tutors (ids, dates, statuses; a tutor's runs are exported and "
					+ "ended by the tutors hook)",
			"sms", "delivery ledger: provider, country, status and error codes, a masked number (country and last digits only, never the full number, code or text: SmsHardeningTest) "
					+ "and no user id; rows are purged by sms.retention",
			"tenancy", "organizations, schools, campuses, holidays and settings (actor ids only, no personal values)",
			"schoolbilling", "what a school pays the platform: per-school discounts (percentage, reason code, the platform's note about the school), ids, amounts and dates; the only links to people are the platform billing staff who created or revoked a discount, kept as accounting records like the billing module's invoices (M31)"),
			Map.of(
					"translation", "the machine-translation cache (content_translations) holds copies of other modules' items, keyed by the item, never by a "
					+ "person: it goes with its item, deleted by the owner's hook (feed and messaging delete their rows; announcements, school events "
					+ "and assignments are school records a person's erasure keeps; parent meetings and personal events are never translated) and "
					+ "purged after 90 days (TranslationCacheRetention)"));

	@SafeVarargs
	private static Map<String, String> joined(Map<String, String>... parts) {
		Map<String, String> all = new java.util.TreeMap<>();
		for (Map<String, String> part : parts) {
			all.putAll(part);
		}
		return Map.copyOf(all);
	}

	/**
	 * Tables that reference a person (an account, a student, a teacher or a guardian profile) and are not named by the source of a
	 * hook or a retention purge, each with the reason it needs nothing more (M21b): where the person's data in it is exported and
	 * erased, or why it holds none. A table that is in neither place fails
	 * {@link #everyTableThatReferencesAPersonIsNamedByAHookOrClassified}: that is how a new table with a person in it is noticed.
	 */
	static final Map<String, String> PERSON_TABLES_COVERED_ELSEWHERE = new java.util.TreeMap<>(Map.ofEntries(
			Map.entry("assessment_plans", "grading: the school's plan of an assessment series; ids of the staff who made it (school record)"),
			Map.entry("subject_marklists", "grading: the school's marklist of a class and subject; ids of the teachers who opened and signed it (school record)"),
			Map.entry("grading_schemes", "grading: the school's grading scheme; the id of who changed it (school record)"),
			Map.entry("curriculum_import_runs", "curriculum: who ran a curriculum import (an id; the curriculum is public reference content)"),
			Map.entry("school_curriculum_adoptions", "curriculum: which curriculum a school adopted and who decided (an id; school record)"),
			Map.entry("feature_overrides", "tenancy: who changed a feature switch (an id of platform staff; tenancy holds no personal data)"),
			Map.entry("system_settings", "tenancy: who changed a platform setting (an id of platform staff)"),
			Map.entry("plan_prices", "subscriptions: who set a price (an id of platform staff)"),
			Map.entry("sms_providers", "sms: who changed a provider setting (an id of platform staff)"),
			Map.entry("sms_country_config", "sms: who changed a country's SMS setting (an id of platform staff)"),
			Map.entry("student_number_formats", "people: who changed the school's student number format (an id of school staff)"),
			Map.entry("import_mapping_profiles", "imports: a saved column mapping with the id of who saved it (no personal value)"),
			Map.entry("fee_billing_schedules", "fees: the school's billing schedule with the ids of who made and approved it (financial record, LEGAL_RECORD)"),
			Map.entry("invoice_runs", "fees: a billing run with the ids of who requested and approved it (financial record, LEGAL_RECORD)"),
			Map.entry("rollover_jobs", "academic: the year-end rollover with the ids of who planned and committed it (school record)"),
			Map.entry("lesson_plan_templates", "lessonplans: a school's template with the id of its author (school content; the lesson plan hook handles the person's own plans)"),
			Map.entry("legal_holds", "governance: who placed or lifted a hold and the target; never exported or erased (a hold is never named to anybody but its placer, S6.3)"),
			Map.entry("tutor_listing_case_suspensions", "tutors: the platform's suspension of a listing by a moderation case; kept with the suspension (LEGAL_RECORD), never exported"),
			Map.entry("payment_reconciliation_runs", "payments: a reconciliation run with the id of the platform finance person who started it (null for the nightly job; financial record, LEGAL_RECORD)"),
			Map.entry("payment_discrepancies", "payments: a provider/platform mismatch with the id of the platform finance person who resolved it (financial record, LEGAL_RECORD)"),
			Map.entry("payment_reversals", "payments: a reversed payment with the id of the platform finance person who recorded it (financial record, LEGAL_RECORD; the payer's own payments are the payments hook's)"),
			Map.entry("payment_settlement_reports", "payments: an imported provider settlement report with the id of the platform finance person who imported it (financial record)"),
			Map.entry("school_billing_discounts", "schoolbilling: a school's discount with the ids of the platform billing staff who created or revoked it (accounting record, like billing's invoices)"),
			Map.entry("timetable_generation_jobs", "timetable: a generator run with the id of the manager who asked for it (school record; ids and counts only)"),
			Map.entry("certificate_art", "engagement: the school's own certificate art with the id of the manager who registered it (school content, D75); the image is a school asset, not a person's data"),
			Map.entry("certificate_templates", "engagement: the school's certificate template with the id of its author (school content, D75; no person is named in it)"),
			Map.entry("tutor_time_blocks", "tutoring: a tutor's committed time range of a booking or group session (ids and a range, no text); released when the lesson is cancelled and kept with the booking record (LEGAL_RECORD)")));

	/**
	 * Hooks that live in the governance module for a module that cannot host them without a dependency cycle ({@code governance}
	 * depends on {@code audit}), each with the reason; they read the module's table directly.
	 */
	static final Map<String, String> HOOKS_HOSTED_BY_GOVERNANCE = Map.of(
			"audit", "governance records its own audit rows, so audit may not depend on governance (a cycle)",
			"media", "governance depends on tenancy, which depends on media: a hook in media would close the cycle governance -> tenancy -> media",
			"system", "media depends on system, so governance -> tenancy -> media -> system: a hook in system would close the cycle");

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	List<RetentionPurge> purges;

	@Autowired
	JdbcTemplate jdbc;

	private static String moduleOf(Class<?> type) {
		String[] parts = type.getName().split("\\.");
		return (parts.length > 3) ? parts[3] : "";
	}

	private static Set<String> modules() {
		Set<String> names = new TreeSet<>();
		ApplicationModules.of(SchoolBackendApplication.class)
			.forEach((m) -> names.add(m.getBasePackage().getName().substring("com.nemaz.school.".length())));
		names.add("common");
		return names;
	}

	@Test
	void everyModuleIsHookedPendingOrHoldsNoPersonalData() {
		Set<String> modules = modules();
		Map<String, Long> hooked = new HashMap<>();
		this.hooks.forEach((h) -> hooked.merge(h.module(), 1L, Long::sum));
		List<String> problems = new ArrayList<>();
		for (String module : modules) {
			boolean hasHook = hooked.containsKey(module);
			boolean pending = PendingModules.PENDING.containsKey(module);
			boolean none = NO_PERSONAL_DATA.containsKey(module);
			int classifications = (hasHook ? 1 : 0) + (pending ? 1 : 0) + (none ? 1 : 0);
			if (classifications == 0) {
				problems.add(module + ": holds personal data? register a PersonalDataHook (or, if it truly holds none, add it to "
						+ "NO_PERSONAL_DATA with the reason)");
			}
			else if (classifications > 1) {
				problems.add(module + ": classified twice (hook " + hasHook + ", pending " + pending + ", none " + none + ")");
			}
		}
		hooked.forEach((module, count) -> {
			if (count > 1) {
				problems.add(module + ": " + count + " hooks (one per module)");
			}
			if (!modules.contains(module)) {
				problems.add(module + ": a hook names a module that does not exist");
			}
		});
		// M21b: every module is hooked or holds no personal data; nothing may be pending any more
		PendingModules.PENDING.forEach((module, reason) -> problems.add(module + ": on the pending list; register its hook instead"));
		NO_PERSONAL_DATA.keySet().stream().filter((m) -> !modules.contains(m)).forEach((m) -> problems.add(m + ": stale entry"));
		assertThat(problems).as("personal-data hooks (M21a guard)").isEmpty();
	}

	@Test
	void hooksAndPurgesNameTheirOwnModuleAndCategoriesAreUnique() {
		for (PersonalDataHook hook : this.hooks) {
			if (HOOKS_HOSTED_BY_GOVERNANCE.containsKey(hook.module())) {
				assertThat(moduleOf(hook.getClass())).as(hook.getClass().getName()).isEqualTo("governance");
				continue;
			}
			assertThat(hook.module()).as(hook.getClass().getName()).isEqualTo(moduleOf(hook.getClass()));
		}
		Map<String, String> categories = new HashMap<>();
		for (RetentionPurge purge : this.purges) {
			assertThat(purge.module()).as(purge.getClass().getName()).isEqualTo(moduleOf(purge.getClass()));
			purge.categories().forEach((code, action) -> {
				assertThat(code).matches("^[A-Z][A-Z0-9_]{1,63}$");
				assertThat(categories.put(code, purge.module())).as("category " + code + " registered twice").isNull();
			});
		}
		// every registered category has a seeded platform policy, and no policy row names an unknown category
		List<String> seeded = this.jdbc.queryForList("select distinct data_category from retention_policies where scope_type = 'PLATFORM'",
				String.class);
		assertThat(seeded).containsExactlyInAnyOrderElementsOf(categories.keySet());
	}

	/** The accounts and the profiles that a table refers to when it holds a person. */
	private static final List<String> PERSON_TABLES = List.of("users", "student_profiles", "teacher_profiles", "guardian_profiles");

	/**
	 * The table-level guard of M21b: <b>every table with a column that references a person</b> is named by the source of some code
	 * that takes part in governance (a hook, a retention purge, an erasure helper, a records class they use: any file of the
	 * backend that mentions {@code PersonalDataHook}, {@code RetentionPurge}, {@code ErasureContext}, an {@code erase(...)} or
	 * {@code purge...(...)} method or the retention hatch), or is
	 * listed in {@link #PERSON_TABLES_COVERED_ELSEWHERE} with the reason. A module that gets a new table with a person in it fails
	 * here until its hook (or this list, reviewed) says what happens to the person's rows.
	 */
	@Test
	void everyTableThatReferencesAPersonIsNamedByAHookOrClassified() throws IOException {
		List<String> tables = this.jdbc.queryForList("""
				select distinct c.conrelid::regclass::text from pg_constraint c join pg_class t on t.oid = c.confrelid
				where c.contype = 'f' and c.connamespace = 'public'::regnamespace and t.relname = any(?)
				  and c.conrelid::regclass::text not like '%\\_default' order by 1""", String.class,
				(Object) PERSON_TABLES.toArray(String[]::new));
		Pattern governed = Pattern.compile("PersonalDataHook|RetentionPurge|ErasureContext|ErasureResult|select purge_\\w+\\(|\\berase\\(|\\bpurge[A-Z]\\w*\\(");
		StringBuilder governanceSource = new StringBuilder();
		try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
			for (Path file : files.filter((f) -> f.toString().endsWith(".java")).toList()) {
				String source = Files.readString(file);
				if (governed.matcher(source).find()) {
					governanceSource.append(source).append('\n');
				}
			}
		}
		String haystack = governanceSource.toString();
		List<String> unclassified = new ArrayList<>();
		for (String table : tables) {
			String name = table.replace("public.", "").replace("\"", "");
			boolean named = Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(haystack).find();
			if (!named && !PERSON_TABLES_COVERED_ELSEWHERE.containsKey(name)) {
				unclassified.add(name);
			}
		}
		PERSON_TABLES_COVERED_ELSEWHERE.forEach((name, reason) -> {
			assertThat(reason).as(name + " needs a reason").isNotBlank();
			assertThat(tables.stream().map((t) -> t.replace("public.", "")).toList()).as(name + " is a stale entry").contains(name);
		});
		assertThat(unclassified).as("tables that reference a person but no hook names (M21b guard): extend the module's hook, or "
				+ "list the table in PERSON_TABLES_COVERED_ELSEWHERE with the reason").isEmpty();
	}

	@Test
	void theFirstBatchOfHooksIsRegistered() {
		assertThat(this.hooks).extracting(PersonalDataHook::module)
			.contains("identity", "notifications", "portfolio", "guardians", "consent", "governance");
		assertThat(this.hooks.stream().filter((h) -> h.module().equals("identity")).findFirst().orElseThrow().order())
			.as("identity runs last").isEqualTo(Integer.MAX_VALUE);
	}

}
