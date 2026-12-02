package com.nemaz.school.people;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * The student numbers of a school (M35, Database_Design §4.35, D21). A number is a human identifier (printed, spoken, filed): never
 * a credential and never in a URL. It is allocated from the school's active format with a locked counter row, inside the caller's
 * transaction, and never reused (a rolled-back admission gives its number back because the counter update rolls back with it; a
 * number once assigned stays assigned, also after a withdrawal).
 */
public interface StudentNumbers {

	/**
	 * The next number of the school (and campus) for a student admitted on {@code admissionOn} (null: today in the school's zone),
	 * or empty when the school has not switched numbering on (feature {@code idcards}) or has no active format: the admission then
	 * stays without a number, or with one typed by hand. Must be called inside the transaction that inserts the enrollment.
	 */
	Optional<String> allocate(UUID schoolId, UUID campusId, LocalDate admissionOn);

}
