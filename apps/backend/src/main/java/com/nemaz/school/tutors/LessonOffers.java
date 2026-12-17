package com.nemaz.school.tutors;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * What a tutor offers to be booked, for the booking module (M46): the ACTIVE service with its price for one length, and whether a start
 * is one that the slot computation offers. Read live on every call; nothing is cached or reserved here. It says nothing about who asks
 * (the booking module checks the family itself), about whether the tutor is in the directory ({@link TutorListingStatus}) or may teach
 * children ({@link TutorSafeguardingChecks}).
 */
public interface LessonOffers {

	/**
	 * One length of one ACTIVE service of a tutor.
	 *
	 * @param deliveryMode {@code ONLINE} or {@code HOME}
	 * @param mediaFormat {@code VIDEO} or {@code AUDIO} (online only, else null)
	 * @param bufferMinutes the service's buffer on both sides of a lesson
	 * @param openToChildren whether the service's age groups admit a learner under 18 (no age groups: everybody)
	 * @param openToAdults whether the service's age groups admit an adult learner (no age groups: everybody)
	 * @param countryCode the tutor's country (whose providers collect, whose settings apply)
	 * @param timeZone the tutor's zone (of their weekly windows, else the country's)
	 */
	record Offer(UUID tutorId, UUID serviceId, String deliveryMode, String mediaFormat, int durationMinutes, long priceMinor, String currencyCode,
			int bufferMinutes, boolean openToChildren, boolean openToAdults, String countryCode, String timeZone) {
	}

	/** The service's offer at that length, while the service is ACTIVE and priced at it; empty for anything else. */
	Optional<Offer> offer(UUID tutorId, UUID serviceId, int durationMinutes);

	/**
	 * Whether {@code startsAt} is a start the bookable-slot computation offers for that service and length now (weekly windows, days off,
	 * minimum notice, booking horizon). The tutor's commitments are <b>not</b> asked: whether the time is still free is the bookings'
	 * exclusion constraint's answer, never a check that could race.
	 */
	boolean offersStart(UUID tutorId, UUID serviceId, int durationMinutes, Instant startsAt);

	/**
	 * Whether the service (whatever its status: a paused service keeps its lessons) admits a learner under 18 now: its age groups are
	 * not limited to ADULT. False for an unknown or deleted service.
	 */
	boolean openToChildren(UUID serviceId);

}
