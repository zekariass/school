/**
 * ID cards of students and staff (Implementation Plan M35, Database_Design §4.35, spec §134.6, Spec_Review D21 and D39). Templates
 * (layout from design tokens, the school's logo, validity), cards with the school-record photo (media purpose {@code ID_PHOTO}) and
 * the QR printed on the card, which <b>is</b> the person's M7e attendance credential: a random 128-bit token, never the student
 * number, returned once at issue and never stored in the clear ({@code attendance.AttendanceCredentials}). A reissue revokes the old
 * card and its credential in one transaction; a withdrawn or transferred student's cards are revoked in the same transaction as the
 * status change ({@code people.StudentDeparture}). Ships switched off (feature {@code idcards}, permission
 * {@code school.idcards.manage}). Student numbers and the transferred status live in the {@code people} module.
 */
@ApplicationModule(displayName = "ID cards")
package com.nemaz.school.idcards;

import org.springframework.modulith.ApplicationModule;
