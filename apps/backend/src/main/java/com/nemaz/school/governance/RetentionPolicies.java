package com.nemaz.school.governance;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * The retention periods of {@code retention_policies} as data (M21a, D42: no country literal anywhere): a school's own policy,
 * else its country's, else the platform's. A category without any policy is never purged. Read per call (no cache).
 */
public interface RetentionPolicies {

	/**
	 * True when purges may run for data of this school ({@code governance.retention.enabled} at the school's country or the
	 * platform), or for data without a school when {@code schoolId} is null. Off by default.
	 */
	boolean enabled(UUID schoolId);

	/** The policy that applies to the category for data of this school (null: data without a school, the platform policy). */
	Optional<RetentionRule> rule(String category, UUID schoolId);

	/**
	 * The shortest period of the category at any scope: a job looks only at rows older than this, then applies each row's own
	 * policy. Empty when the category has no policy at all.
	 */
	Optional<RetentionRule> shortest(String category);

	/** One applicable policy. */
	record RetentionRule(String category, int retentionDays, RetentionAction action, boolean legallyReviewed) {

		/** Data older than this instant is past retention. */
		public Instant cutoff(Instant now) {
			return now.minus(java.time.Duration.ofDays(this.retentionDays));
		}

	}

}
