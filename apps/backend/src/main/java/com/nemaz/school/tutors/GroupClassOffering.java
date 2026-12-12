package com.nemaz.school.tutors;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What the group classes of the booking module (M47) ask the tutors module about the tutor who offers them, in one place: the tutor's
 * country, currency and zone, the lengths a session may have, whether a subject is the tutor's own, the price floor of a group session
 * (docs/Tutor_Marketplace.md 6.2 with the class's least number of learners as the paying learners) and the listing review of the class's
 * words and image. Read live; nothing is cached.
 */
public interface GroupClassOffering {

	/**
	 * The basics of a tutor's profile.
	 *
	 * @param countryCode the tutor's country (whose settings and payment providers apply)
	 * @param currencyCode the currency of that country (prices are in it)
	 * @param timeZone the tutor's zone (of their weekly windows, else the country's)
	 */
	record TutorBasics(UUID tutorId, String countryCode, String currencyCode, String timeZone) {
	}

	/** The tutor's basics; empty when the account has no tutor profile. */
	Optional<TutorBasics> basics(UUID tutorId);

	/** The session lengths a tutor of the country may offer ({@code tutoring.durations}), ascending. */
	List<Integer> durations(String countryCode);

	/** Whether the subject is one of the tutor's own subjects. */
	boolean ownSubject(UUID tutorId, UUID tutorSubjectId);

	/** The subject's name as the listing shows it (reviewed words), or null. */
	String subjectName(UUID tutorSubjectId);

	/**
	 * Refuses a price per learner and session below the floor of a group session (422 {@code tutoring.price_below_floor} with
	 * {@code floorMinor}, 422 {@code tutoring.fx_rate_missing} without an exchange rate, 422 {@code tutoring.price_floor_unreachable});
	 * nothing while the platform takes no commission in the country.
	 *
	 * @param mediaFormat {@code VIDEO} or {@code AUDIO}
	 * @param payingLearners the class's least number of learners (at least 1)
	 */
	void checkFloor(String countryCode, String mediaFormat, int minutes, int payingLearners, long priceMinor);

	/**
	 * The least price per learner and session of a group session, as {@link #checkFloor} would ask it (M47b, the tutor's preview): the
	 * floor in minor units of the tutor's currency, or empty while the platform takes no commission in the country (no floor). Same
	 * refusals as {@link #checkFloor}: 422 {@code tutoring.fx_rate_missing}, 422 {@code tutoring.price_floor_unreachable}.
	 *
	 * @param mediaFormat {@code VIDEO} or {@code AUDIO}
	 * @param payingLearners the class's least number of learners (at least 1)
	 */
	Optional<Long> floor(String countryCode, String mediaFormat, int minutes, int payingLearners);

	/** Whether a floor applies to a group class's price in the country (the platform takes a commission); never throws, whatever the exchange rate. */
	boolean floorApplies(String countryCode);

	/**
	 * Words or a picture that families will read changed (a group class's title, description or image): the listing's content revision
	 * goes up and a LISTED listing goes back to review, exactly like a change of the bio or a service's description. Locks the profile row.
	 */
	void reviewedContentChanged(UUID tutorId);


	/** An administrative area as a class shows it: its id and its names by language code (never anything finer than an area). */
	record AreaName(UUID id, Map<String, String> name) {
	}

	/** The names of these areas (M47d: where a HOME class is held); an unknown id is absent. */
	Map<UUID, AreaName> areas(Collection<UUID> areaIds);

	/**
	 * Whether the tutor has an ACTIVE HOME service (home tutorials switched on in the tutor's country) whose places are this area or inside it:
	 * the area must be a place of the service or one that contains a place, never a finer one (a class shows no more precisely than the services
	 * already do), in the tutor's country (M47d: a HOME group class is held in an area the tutor already serves). Read live.
	 */
	boolean servesHomeArea(UUID tutorId, UUID areaId);

	/** Whether home tutorials are switched on in the tutor's country now (M47d). */
	boolean homeOpen(UUID tutorId);

}
