/**
 * Assignments and submissions (Implementation Plan M17a, Database_Design §4.22 assignments part, spec §24, Spec_Review R-15 and
 * R-17). Work a teacher sets for a class, what students hand in, and the teacher's review. Shipped switched off (feature
 * {@code assignments}). The full rules are in {@code README.md} of this package.
 * <ul>
 * <li><b>Assignments</b> belong to one class (LEAD, CO_TEACHER and the SUBJECT_TEACHER of its subject set and manage them), may
 * address a subset of the class, and have a publish time, a due date, a late policy and a number of attempts.</li>
 * <li><b>Submissions</b>: text, photos and documents (media purposes {@code ASSIGNMENT} and {@code SUBMISSION}, malware-scanned
 * documents attach only when READY); a guardian may hand in for a child; creating one is idempotent by {@code clientOpId}.</li>
 * <li><b>Visibility</b> is one SQL predicate ({@code AssignmentAudience}): the student, their own guardians and the class's
 * reviewing teachers; never classmates.</li>
 * <li><b>Group work and individual deadlines</b> (M17c): teacher-made groups with one shared hand-in, one mark per group adjustable
 * per member (the {@link com.nemaz.school.assignments.AssignmentMarks} port gives one result per student), and extensions for one
 * student or one group; the effective deadline has one definition (SQL functions of the migration).</li>
 * <li><b>Calendar</b>: due dates are a {@link com.nemaz.school.calendar.CalendarSource} ({@code ASSIGNMENT}).</li>
 * <li><b>Objectives</b>: the module is the authority over the learning-objective tags of its assignments
 * ({@link com.nemaz.school.curriculum.CurriculumTargetPolicy}); the tagging itself is the curriculum module's port.</li>
 * <li><b>Notifications</b> are generic ({@code NEW_ASSIGNMENT}, {@code ASSIGNMENT_RETURNED}, {@code ASSIGNMENT_DUE_SOON}): the
 * school's name only, never a title, a child or the feedback.</li>
 * </ul>
 * Other modules use the events of this package ({@link com.nemaz.school.assignments.AssignmentPublished},
 * {@link com.nemaz.school.assignments.AssignmentReturned}, {@link com.nemaz.school.assignments.AssignmentDueSoon}), which carry ids only.
 */
@ApplicationModule(displayName = "Assignments")
package com.nemaz.school.assignments;

import org.springframework.modulith.ApplicationModule;
