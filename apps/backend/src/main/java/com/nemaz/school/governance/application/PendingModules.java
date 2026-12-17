package com.nemaz.school.governance.application;

import java.util.Map;

/**
 * The modules that hold personal data but have no {@code PersonalDataHook} yet. <b>Empty since M21b</b>: every module that holds
 * personal data registers its hook ({@code PersonalDataHooksGuardTest} fails the build for a module that is neither hooked nor
 * classified as holding none, and refuses any entry here). The mechanism stays so that an erasure reports a module that cannot
 * erase as NOT_SUPPORTED and an export lists it under {@code notYetIncluded}: a future module that cannot register its hook in
 * its own milestone would be listed here by a reviewed change, with the reason, and removed again by its hook.
 */
public final class PendingModules {

	private PendingModules() {
	}

	public static final Map<String, String> PENDING = Map.of();

}
