/**
 * The tutor marketplace from the family's side (Implementation Plan M44 onwards, docs/Tutor_Marketplace.md, Spec_Review D55 to D63).
 * The tutors' own offer, the directory and the listing subscription are the {@code tutors} module; this module holds what belongs to
 * the booking adult.
 * <ul>
 * <li><b>Learners (M44):</b> the people a verified adult books for: the adult themself (SELF), a child the adult is already linked to
 * through a school (LINKED: the link is checked live through {@code guardians.LinkedChildren} on every read and use, the name and
 * grade are read there and never copied) or a child the adult adds (OWN: a first name of at most 40 characters, the month and year of
 * birth and, optionally, a grade level of the curriculum catalog). Never a surname, a photo, a school, a phone number or a
 * document, and never a {@code student_profiles} row (a marketplace child is not a school student).</li>
 * <li><b>Who:</b> verified adults only ({@code identity.AdultConfirmation}, the directory's rule): a student's or managed account
 * meets 404, anyone else who is not a verified adult 403, a country where {@code tutoring.enabled} is off 403.</li>
 * <li><b>Later milestones:</b> bookings, holds and money (M46), group classes (M47), home requests (M48), wallet (M49), reviews (M50).</li>
 * </ul>
 * See the module README for the rules every change must keep.
 */
@ApplicationModule(displayName = "Tutoring")
package com.nemaz.school.tutoring;

import org.springframework.modulith.ApplicationModule;
