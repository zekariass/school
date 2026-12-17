package com.nemaz.school.tutors;

import java.util.Map;

/**
 * Live counts of the directory for the marketplace reports (M49): how many listings the one visibility definition shows now, per country.
 * Counts only, no ids.
 */
public interface TutorListingFigures {

	/** Visible listings now per country code (one country, or every country when null). */
	Map<String, Long> visibleListings(String countryCode);

}
