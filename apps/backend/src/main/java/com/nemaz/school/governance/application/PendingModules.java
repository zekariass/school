package com.nemaz.school.governance.application;

import java.util.Map;
import java.util.TreeMap;

/**
 * The modules that hold personal data but have no {@code PersonalDataHook} yet (M21a): M21b registers their hooks and removes them
 * from here. An erasure reports them as NOT_SUPPORTED (so a request that touches them ends PARTIALLY_COMPLETED and the operator
 * finishes it by hand, Runbook section 13) and an export lists them under {@code notYetIncluded}.
 * <p>
 * <b>Never add a module that is built after M21a</b>: a new module registers its hook in its own milestone
 * ({@code PersonalDataHooksGuardTest} refuses a pending entry that is not in its frozen M21a baseline). Each entry says what the
 * module holds and what its hook will have to keep.
 */
public final class PendingModules {

	private PendingModules() {
	}

	public static final Map<String, String> PENDING = java.util.Collections.unmodifiableMap(new TreeMap<>(Map.ofEntries(
			Map.entry("academic", "class rosters, student groups and login-code rows of students and teachers"),
			Map.entry("attendance", "attendance records, absence reports (health data), staff attendance and its append-only corrections, "
					+ "QR credentials and the append-only check-in ledger (U-38 (1))"),
			Map.entry("audit", "the append-only audit log (actor ids, addresses); a legal record: counsel decides its period (U-59)"),
			Map.entry("authorization", "role assignments of staff; an erased administrator's roles must be revoked first"),
			Map.entry("calendar", "events, participants and answers; personal events"),
			Map.entry("curriculum", "learning evidence of students (a result or an attempt against an objective) and who tagged what (M16a)"),
			Map.entry("communications", "announcements written, recipients, acknowledgements, SMS opt-outs"),
			Map.entry("engagement", "the append-only points ledger, balances and badges of students"),
			Map.entry("fees", "fee assignments, discounts, invoices and statements of students (financial records with a child's data, M31a; "
					+ "counsel decides their period)"),
			Map.entry("feed", "posts, comments, reactions, views, stories and tags (moderation evidence holds, U-27)"),
			Map.entry("imports", "staged roster rows with children's data (already purged by imports.purge-rows)"),
			Map.entry("media", "uploads and their uploader; files are erased through their owning module's hook"),
			Map.entry("messaging", "conversations, messages and their edits, reads, reactions, blocks (moderation evidence holds)"),
			Map.entry("moderation", "reports a person filed and warnings; kept for the case's retention period by rule"),
			Map.entry("payments", "payments and their append-only transactions (payer ids, references, amounts): financial records, "
					+ "counsel decides their period (M22a)"),
			Map.entry("people", "student and staff profiles and school memberships: school records, never erased without the school"),
			Map.entry("platformadmin", "support access sessions (reason text) and the lock history (U-45 (6))"),
			Map.entry("safeguarding", "incidents and notes: kept for their retention period by rule, never exported (S4)"),
			Map.entry("timetable", "lessons, their teachers and substitutions (staff ids); no children's data (M37a)"),
			Map.entry("sync", "the offline operation ledger (purged after 30 days by sync.operations-retention)"),
			Map.entry("system", "idempotency records (24 hours, response bodies) and the event outbox"))));

}
