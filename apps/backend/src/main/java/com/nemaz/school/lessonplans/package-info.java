/**
 * Lesson planning (Implementation Plan M39, Database_Design 4.31, spec section 134.2, Spec_Review D28, D42, D45): staff-only
 * annual, term, weekly and daily plans, written against a template that is data, made from the published timetable when asked,
 * submitted, reviewed and kept in revisions. Shipped switched off (feature {@code lesson_planning}).
 * <p>
 * The rules are in {@code README.md}. Other modules use nothing of this module; it uses {@code timetable.PublishedLessons},
 * {@code curriculum.CurriculumTagging} (its policy bean answers for LESSON_PLAN) and {@code library.LibraryLookup}; the PDF of a
 * plan is made on demand on the shared print engine ({@code common.pdf}). Plan titles,
 * contents and review comments are never in audit rows, events, logs or notifications.
 */
@ApplicationModule(displayName = "Lesson planning")
package com.nemaz.school.lessonplans;

import org.springframework.modulith.ApplicationModule;
