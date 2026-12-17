package com.nemaz.school.governance;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.SchoolBackendApplication;
import com.nemaz.school.governance.application.PendingModules;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.core.ApplicationModules;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The architecture guard of M21a: <b>every module that holds personal data registers a {@link PersonalDataHook}</b> (export and
 * erasure), or is on the reviewed pending list of M21b ({@link PendingModules}), or is classified here as holding none, with the
 * reason. A new module fails this test until it is classified; a module built after M21a may not join the pending list (the
 * list is frozen to its M21a baseline): it registers its hook in its own milestone. A hook or a retention purge must also name its
 * own module, and data categories are unique.
 */
@IntegrationTest
class PersonalDataHooksGuardTest {

	/** Modules that hold no personal data, with the reason (reviewed: a change here needs the same care as a new hook). */
	static final Map<String, String> NO_PERSONAL_DATA = Map.of(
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
			"schoolbilling", "what a school pays the platform: per-school discounts (percentage, reason code, the platform's note about the school), ids, amounts and dates; the only links to people are the platform billing staff who created or revoked a discount, kept as accounting records like the billing module's invoices (M31)");

	/**
	 * Modules whose hook covers part of their data while the rest is still pending (reviewed: each says which part). An erasure then
	 * runs the hook and still ends NOT_SUPPORTED for the module, so an operator finishes the rest by hand.
	 */
	static final Map<String, String> PARTLY_HOOKED = Map.of(
			"messaging", "M27a: the tutor inquiries (TutorInquiryDataSubject); the school conversations wait for M21b");

	/** The pending list as M21a left it: it may only shrink (M21b registers hooks), never grow. */
	static final Set<String> PENDING_AT_M21A = Set.of("academic", "attendance", "audit", "authorization", "calendar", "communications",
			"engagement", "feed", "fees", "imports", "media", "messaging", "moderation", "payments", "people", "platformadmin",
			"safeguarding", "sync", "system", "timetable");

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
			if (hasHook && pending && !none && PARTLY_HOOKED.containsKey(module)) {
				classifications = 1;
			}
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
		PendingModules.PENDING.forEach((module, reason) -> {
			if (!PENDING_AT_M21A.contains(module)) {
				problems.add(module + ": joined the pending list after M21a; register its hook instead");
			}
			if (!modules.contains(module)) {
				problems.add(module + ": pending but no such module");
			}
			if (reason == null || reason.isBlank()) {
				problems.add(module + ": pending without a reason");
			}
		});
		NO_PERSONAL_DATA.keySet().stream().filter((m) -> !modules.contains(m)).forEach((m) -> problems.add(m + ": stale entry"));
		assertThat(problems).as("personal-data hooks (M21a guard)").isEmpty();
	}

	@Test
	void hooksAndPurgesNameTheirOwnModuleAndCategoriesAreUnique() {
		for (PersonalDataHook hook : this.hooks) {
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

	@Test
	void theFirstBatchOfHooksIsRegistered() {
		assertThat(this.hooks).extracting(PersonalDataHook::module)
			.contains("identity", "notifications", "portfolio", "guardians", "consent", "governance");
		assertThat(this.hooks.stream().filter((h) -> h.module().equals("identity")).findFirst().orElseThrow().order())
			.as("identity runs last").isEqualTo(Integer.MAX_VALUE);
	}

}
