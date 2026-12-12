package com.nemaz.school.tutors;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The port through which the home tutorial requests of the tutoring module (M48) read a tutor's HOME service, live on every call (nothing
 * is cached, so a paused service, a tightened rule or a switched-off country applies at once). It says only what a request needs:
 * the delivery rules of the service and which areas it covers. Never an address, a coordinate or anything about a family.
 */
public interface HomeServiceOffers {

	/**
	 * A HOME service as it stands now. {@code timeZone} is the tutor's own zone (the zone of their first weekly window, else the country's),
	 * the zone the preferred and proposed times are shown in; {@code bufferMinutes} is the time the tutor keeps free on both sides of a
	 * lesson. {@code acceptsMinors} / {@code acceptsAdults} follow the service's age groups (none given: both).
	 */
	record HomeOffer(UUID tutorId, UUID serviceId, String countryCode, String timeZone, int minNoticeHours, int bookingHorizonDays, int bufferMinutes,
			boolean acceptsMinors, boolean acceptsAdults) {
	}

	/**
	 * The tutor's HOME service when it is the tutor's own, ACTIVE, and home tutorials are switched on in the tutor's country
	 * ({@code tutoring.home_enabled}); empty otherwise (a service of another tutor, an online service and an unknown id included).
	 */
	Optional<HomeOffer> activeOffer(UUID tutorId, UUID serviceId);

	/**
	 * Whether the family's area (an administrative area of the tutor's country) is one of the places of the service or lies inside one of
	 * them (a woreda inside a sub-city the tutor covers). An area of another country never matches.
	 */
	boolean servesArea(UUID serviceId, UUID areaId);

	/**
	 * The names of administrative areas by language code (the names the reference data carries), one read for any number of areas; an unknown area is left out. The caller
	 * picks the language, so a request view shows the place in the reader's own language (a plain read of public reference data).
	 */
	Map<UUID, Map<String, String>> areaNames(Collection<UUID> areaIds);

	/** The country of the tutor's profile; empty for an account without one. */
	Optional<String> tutorCountry(UUID tutorId);

	/** Whether home tutorials are switched on in the tutor's country now. */
	boolean homeOpen(UUID tutorId);

}
