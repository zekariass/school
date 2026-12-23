package com.nemaz.school.governance;

import java.util.Map;

/**
 * One module's retention purge (M21a): each owning module purges its own data, in its own job, for the categories it registers
 * here. The job is {@code @Scheduled} plus {@code @SchedulerLock(name = "<module>.retention")}, returns {@code Integer} (ShedLock
 * refuses primitives) and calls {@link #purgeExpired()}. A purge:
 * <ul>
 * <li>does nothing while {@link RetentionPolicies#enabled} is off for the data's school (or the platform for data without one)
 * and nothing for a category without a policy;</li>
 * <li>works in short transactions, each of which first calls {@link LegalHolds#inForce()} (the shared hold lock) and skips
 * every row of a held person or school, and media under {@code media.legal_hold};</li>
 * <li>is idempotent (a second run finds nothing), logs counts only, and deletes from an append-only table only through that
 * table's SECURITY DEFINER purge function in the database ({@code purge_*}, U-52: the runtime role may not delete from it; the
 * class must be listed in {@code AppendOnlyTablesTest}).</li>
 * </ul>
 */
public interface RetentionPurge {

	/** The Spring Modulith module name. */
	String module();

	/** The data categories this purge applies, with the action it performs on them (a policy must name the same action). */
	Map<String, RetentionAction> categories();

	/** One pass; returns how many rows (or objects) were purged or anonymized. */
	Integer purgeExpired();

}
