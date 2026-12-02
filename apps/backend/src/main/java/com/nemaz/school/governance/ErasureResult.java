package com.nemaz.school.governance;

import java.util.EnumSet;
import java.util.Set;

/**
 * What a hook did: everything erased, part kept (with the reasons), all kept, or nothing was held. Counts are not reported: a
 * count of kept items would tell an operator (and through them the person) that a moderation case or a hold exists.
 */
public record ErasureResult(Outcome outcome, Set<RetainedReason> retained) {

	public ErasureResult {
		retained = retained.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(retained));
		if ((outcome == Outcome.ERASED || outcome == Outcome.NOTHING_HELD) != retained.isEmpty()) {
			throw new IllegalArgumentException("Reasons are given exactly when something is kept");
		}
	}

	public static ErasureResult erased() {
		return new ErasureResult(Outcome.ERASED, Set.of());
	}

	public static ErasureResult nothingHeld() {
		return new ErasureResult(Outcome.NOTHING_HELD, Set.of());
	}

	public static ErasureResult partlyRetained(Set<RetainedReason> reasons) {
		return new ErasureResult(Outcome.PARTLY_RETAINED, reasons);
	}

	public static ErasureResult retained(Set<RetainedReason> reasons) {
		return new ErasureResult(Outcome.RETAINED, reasons);
	}

	/** {@code erased} when nothing was kept, else {@code partlyRetained} (or {@code nothingHeld} when nothing existed). */
	public static ErasureResult of(boolean anything, Set<RetainedReason> kept) {
		if (!kept.isEmpty()) {
			return partlyRetained(kept);
		}
		return anything ? erased() : nothingHeld();
	}

	public enum Outcome {

		ERASED, PARTLY_RETAINED, RETAINED, NOTHING_HELD

	}

}
