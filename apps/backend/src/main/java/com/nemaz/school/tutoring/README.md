# Tutoring module (`com.nemaz.school.tutoring`, M44)

The tutor marketplace from the **family's** side (`docs/Tutor_Marketplace.md`, Spec_Review D55 to D63, `docs/as-built/M44.md`). What a tutor offers, the directory
and the listing subscription are the `tutors` module; this module holds what belongs to the **booking adult**. It ships switched off (`tutoring.enabled`).
Later milestones add to it: bookings, holds and money (M46), group classes (M47), home requests (M48), wallet and payouts (M49), reviews (M50).

## Learners (M44)

A learner is somebody a verified adult books for. Endpoints `/api/v1/tutoring/learners` (list, create, one, patch, delete).

| Kind | Holds | Read how |
|---|---|---|
| `SELF` | nothing (one per adult) | the adult's own given name from `identity.UserDirectory` |
| `LINKED` | the child's `student_id` only | **live, on every read and use**, through `guardians.LinkedChildren` (an ACTIVE, not custody-restricted guardian link): first name, grade (the school's own grade-level name) and age; **never copied** |
| `OWN` | `first_name` (at most 40, `PlainText`), `birth_year`, `birth_month`, optional `grade_level_id` (a curriculum level offered in the adult's country) | the row; the adult edits it |

Rules every change must keep:

1. **Who.** `LearnerService.requireAdult`: a student's or managed account is 404 `tutoring.not_found` first (whatever the setting: a child learns nothing about the
   marketplace); then the marketplace must be on in the caller's country (`tutoring.enabled`, 403 `tutoring.disabled`); then a **verified adult**
   (`identity.AdultConfirmation`, the directory's rule, 403 `tutoring.not_available`). Another adult's learner is 404 `tutoring.learner_not_found`.
2. **A linked child is never copied.** The row holds the child's id. A learner whose link ended (revoked, rejected, custody-restricted, not active) is not listed and is 404;
   the row is kept (the link may come back) and goes only with the owner's erasure or the child's. Adding a linked child needs the live link too (any other id is the same 404).
3. **No more than a name, an age and a grade.** There is no surname, photo, school, phone, address, document or gender column, a linked child's view has no date of birth,
   and a learner **never becomes a `student_profiles` row** or a user (a marketplace child is not a school student). A tutor will see a learner only through their own
   booking, as first name, age band and grade (M46).
4. **Limits.** At most 10 learners per adult; one SELF; one learner per adult and linked child; reads (600 an hour) and writes (60 an hour) are limited per person (`tutoring-learner-read`, `tutoring-learner-write`, fail closed).
5. **Delete** is refused with 409 `tutoring.learner_has_bookings` while the learner is part of a lesson that has not happened (`LearnerBookings`; `NoBookingsYet` until M46
   replaces it with the real check).
6. **Text and logs.** The first name is plain text, never in a log, audit row, event, notification or error (audit carries ids and the kind only; the canary is
   `TutoringNoTextLeakTest`).
7. **Governance.** `TutoringDataSubject` (module `tutoring`, not in `NO_PERSONAL_DATA`) exports the person's own learners and erases them, **and** the learners that point at
   an erased child. Later milestones that keep records (bookings, money) say what they retain in their result.
8. A new endpoint needs cases in `AuthorizationMatrixTest.tutoringCases()` (personas: the owner, other verified adults, a student, everybody else).

## Not here

Saved tutors, the services of a tutor, the price floor, the slots and discovery are in `tutors` (the list returns directory cards, so it lives with the directory); see its
README. The classroom is the `classroom` module.
