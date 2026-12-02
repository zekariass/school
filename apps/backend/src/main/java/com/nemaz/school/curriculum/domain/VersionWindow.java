package com.nemaz.school.curriculum.domain;

import java.time.LocalDate;

/**
 * When a curriculum version counts as in force (spec section 127: versions have effective dates, so a school keeps its
 * historical alignment when a syllabus changes). Pure logic, tested without a database.
 * <p>
 * A version is <b>effective on a date</b> when it is ACTIVE and the date lies in {@code [effectiveFrom, effectiveTo]} (both
 * ends inclusive, an empty end is open). A DRAFT is never effective; a RETIRED version is not effective for new tags but its
 * existing tags and evidence stay valid. The date is the school's own date (its time zone), never the server's.
 */
public final class VersionWindow {

	public static final String DRAFT = "DRAFT";

	public static final String ACTIVE = "ACTIVE";

	public static final String RETIRED = "RETIRED";

	private VersionWindow() {
	}

	public static boolean effectiveOn(String status, LocalDate effectiveFrom, LocalDate effectiveTo, LocalDate date) {
		return ACTIVE.equals(status) && !date.isBefore(effectiveFrom) && (effectiveTo == null || !date.isAfter(effectiveTo));
	}

}
