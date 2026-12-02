package com.nemaz.school.governance;

/**
 * The data-subject hook of one module (M21a, spec section 131): what the module holds about a person, for an export, and how it
 * erases it. <b>Every module that holds personal data registers exactly one bean of this type</b> (or is on the reviewed pending
 * list of {@code governance.application.PendingModules} until M21b); {@code PersonalDataHooksGuardTest} fails the build otherwise.
 * <p>
 * Rules every hook keeps:
 * <ul>
 * <li><b>Export: the person's own data only.</b> Never another child's name, id, tags or texts, never another person's comment,
 * never a secret (token, code, hash, push token), never a moderation, safeguarding or review note about the person, and never
 * a hint that a report, case, incident or hold exists. Ids of the person's own objects are fine; other people appear by role
 * label at most.</li>
 * <li><b>Erase: idempotent</b> (a request may be processed again after a failure) and run inside the transaction governance
 * opened, after the legal holds were checked under the shared hold lock; rows of a school in {@link ErasureContext#heldSchools}
 * are left alone. Keep what a rule keeps (a moderation evidence hold, a legal record such as a consent decision, an active
 * administrative role) and say so in the result's reasons. Never write the person's data into a log, an audit row or an event
 * while erasing it.</li>
 * <li>No HTTP, no notification and no realtime message about an erasure from a hook.</li>
 * </ul>
 */
public interface PersonalDataHook {

	/** The Spring Modulith module name (the top-level package under {@code com.nemaz.school}, e.g. {@code portfolio}). */
	String module();

	/**
	 * Erasure order: lower runs first. The identity hook runs last ({@code Integer.MAX_VALUE}) because it ends the account's
	 * sessions and anonymizes the row every other module refers to.
	 */
	default int order() {
		return 0;
	}

	/** The person's own data held by this module (empty when there is none); see the class rules. */
	ExportSection export(DataSubject subject);

	/** Erases the person's data held by this module; see the class rules. */
	ErasureResult erase(ErasureContext context);

}
