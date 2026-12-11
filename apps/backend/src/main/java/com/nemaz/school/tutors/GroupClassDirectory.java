package com.nemaz.school.tutors;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The SPI through which the booking module (M47) tells the directory about group classes: which tutors of a country offer one that a
 * family can enrol in now (the {@code teachingType=GROUP} search filter) and a short summary of them per tutor (the card's count and the
 * profile's upcoming classes). Ids, published titles, numbers and instants only. With no bean nothing is offered.
 */
public interface GroupClassDirectory {

	/**
	 * A group class as a tutor's profile lists it: the published title, the price of a session, its length and the next first session
	 * of a section that still takes enrolments.
	 */
	record Summary(UUID classId, String title, long pricePerSessionMinor, String currencyCode, int sessionMinutes, Instant nextStartsAt) {
	}

	/** The tutors of the country who offer a group class open for enrolment now (empty while group classes are off there). */
	Set<UUID> offeringTutors(String countryCode, Instant now);

	/** Per tutor, the group classes open for enrolment now (at most {@code perTutor} each, soonest first); tutors without one are absent. */
	Map<UUID, List<Summary>> summaries(Collection<UUID> tutorIds, String countryCode, Instant now, int perTutor);

}
