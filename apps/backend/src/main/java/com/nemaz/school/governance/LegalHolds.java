package com.nemaz.school.governance;

import java.util.Set;
import java.util.UUID;

/**
 * The legal holds in force (M21a): a hold on a person or a school stops every retention purge and every erasure of that
 * person's or school's data until an authorized person lifts it.
 * <p>
 * <b>Race-free use:</b> call {@link #inForce()} inside the transaction that deletes or anonymizes. It takes a shared
 * transaction-scoped advisory lock that placing a hold takes exclusively, so a hold placed while a purge batch runs waits for the
 * batch, and the batch never deletes what a committed hold covers.
 */
public interface LegalHolds {

	/** The holds in force, read under the shared hold lock (held to the end of the current transaction; needs one). */
	Snapshot inForce();

	/**
	 * True when the person is under any hold right now: a governance hold or another module's own ({@link LegalHoldSource}, e.g. a
	 * held moderation case). No lock: for answers and requests, not for deleting.
	 */
	boolean isUserHeld(UUID userId);

	/** The persons and schools under a hold. */
	record Snapshot(Set<UUID> users, Set<UUID> schools) {

		public Snapshot {
			users = Set.copyOf(users);
			schools = Set.copyOf(schools);
		}

		public boolean userHeld(UUID userId) {
			return userId != null && this.users.contains(userId);
		}

		public boolean schoolHeld(UUID schoolId) {
			return schoolId != null && this.schools.contains(schoolId);
		}

		/** For SQL: {@code not (user_id = any(:users))}. */
		public UUID[] userArray() {
			return this.users.toArray(UUID[]::new);
		}

		/** For SQL: {@code not (school_id = any(:schools))}. */
		public UUID[] schoolArray() {
			return this.schools.toArray(UUID[]::new);
		}

	}

}
