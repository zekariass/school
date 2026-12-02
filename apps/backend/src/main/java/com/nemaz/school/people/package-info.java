/**
 * People of a school (Implementation Plan M3, Database_Design §4.4, R-01..R-03, R-31): student and teacher
 * profiles (shared primary key with the user), staff (school_staff), student enrollment (school_students),
 * school-managed student accounts and their sign-in (QR or text login codes, optional username and password).
 * <p>
 * Accounts themselves belong to the identity module; this module creates them through
 * {@code identity.UserAccounts} and plugs into identity through its ports ({@code LoginCodeRedeemer},
 * {@code ManagedAccountPolicy}, {@code AccountMemberships}). It implements the academic module's
 * {@code SchoolPeople} port and uses {@code academic.ClassMemberships} and {@code ClassAccess}: the dependency
 * between the two is one-way (people depends on academic). Guardians and invitations are the guardians module (M5);
 * people asks it ({@code guardians.GuardianAccess}) for a guardian's full view of their own child and their child's avatar.
 * <p>
 * <b>Student numbers and the transferred status (M35, D21, D39).</b> {@link com.nemaz.school.people.StudentNumbers#allocate} gives the next
 * number of the school's active format inside the admission transaction (a locked counter row; typed numbers are kept and skipped over; the
 * unique index is the final guard; nothing happens without the feature {@code idcards} and a format); bulk numbering, formats and the card
 * rules are in {@code idcards}' README. {@code mark-transferred} and {@code reinstate} are a status and nothing more (no destination): one
 * transaction ends memberships, login codes and, through every {@link com.nemaz.school.people.StudentDeparture} bean (attendance credential,
 * ID cards), what a card carries; guardian links are untouched, the guardians get one generic notification (the school's name only).
 */
@ApplicationModule(displayName = "People")
package com.nemaz.school.people;

import org.springframework.modulith.ApplicationModule;
