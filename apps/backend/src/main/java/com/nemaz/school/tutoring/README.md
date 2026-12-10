# Tutoring module (`com.nemaz.school.tutoring`, M44)

The tutor marketplace from the **family's** side (`docs/Tutor_Marketplace.md`, Spec_Review D55 to D63, `docs/as-built/M44.md`). What a tutor offers, the directory
and the listing subscription are the `tutors` module; this module holds what belongs to the **booking adult**. It ships switched off (`tutoring.enabled`).
Later milestones add to it: bookings, holds and money (M46), group classes (M47), home requests (M48), wallet and payouts (M49), reviews (M50).

## Learners (M44)

A learner is somebody a verified adult books for. Endpoints `/api/v1/tutoring/learners` (list, create, one, patch, delete).

| Kind | Holds | Read how |
|---|---|---|
| `SELF` | nothing (one per adult) | the adult's own given name from `identity.UserDirectory` |
| `LINKED` | the child's `student_id` only | **live, on every read and use**, through `guardians.LinkedChildren` (an ACTIVE, not custody-restricted link that allows **booking and paying**): first name, grade (the grade level of the child's class in the school that verified the link) and age and the minor flag from the full date of birth; **never copied** |
| `OWN` | `first_name` (at most 40, `PlainText`), `birth_year`, `birth_month`, optional `grade_level_id` (a curriculum level offered in the adult's country) | the row; the adult edits it |

Rules every change must keep:

1. **Who.** `LearnerService.requireAdult`: a student's or managed account is 404 `tutoring.not_found` first (whatever the setting: a child learns nothing about the
   marketplace); then the marketplace must be on in the caller's country (`tutoring.enabled`, 403 `tutoring.disabled`); then a **verified adult**
   (`identity.AdultConfirmation`, the directory's rule, 403 `tutoring.not_available`). Another adult's learner is 404 `tutoring.learner_not_found`.
2. **A linked child is never copied.** The row holds the child's id. A learner whose link does not allow it now (restricted, flag off, not active) is not listed and is 404.
   The row **goes when its basis goes** (`LearnerLinkEvents`): the link is revoked or rejected, or the child has no ACTIVE enrolment left after leaving a school (events,
   idempotent); a custody restriction or a flag only hides it (the row is kept, the restriction can be lifted); a daily sweep deletes one whose link has not been ACTIVE for
   30 days. It also goes with the owner's erasure or the child's. M46 adds the future-bookings check before relying on a row. Adding a linked child needs the live link too (any other id is the same 404).
3. **No more than a name, an age and a grade.** There is no surname, photo, school, phone, address, document or gender column, a linked child's view has no date of birth,
   and a learner **never becomes a `student_profiles` row** or a user (a marketplace child is not a school student). A tutor will see a learner only through their own
   booking, as first name, age band and grade (M46).
4. **Limits.** At most 10 learners per adult; one SELF; one learner per adult and linked child; reads (600 an hour) and writes (60 an hour) are limited per person (`tutoring-learner-read`, `tutoring-learner-write`, fail closed).
4a. **Idempotent create, ids only for a linked child.** `POST /learners` honours `Idempotency-Key`; because the answer is kept for 24 hours, a LINKED learner is answered
   with ids only (`id`, `kind`, `studentId`, `minor`: no name, grade or age; GET reads them live). The same first name and month of birth for one adult is also 409
   `tutoring.learner_exists` (unique index).
4b. **Age.** A linked child's age comes from the full date of birth (no known date: a child). An added child is known by month only: the birthday counts after the birth month
   is over, so a child is a child for the whole month of the 18th birthday.
5. **Delete** is refused with 409 `tutoring.learner_has_bookings` while the learner is part of a lesson that has not happened (`LearnerBookings`; `NoBookingsYet` until M46
   replaces it with the real check).
6. **Text and logs.** The first name is plain text, never in a log, audit row, event, notification or error (audit carries ids and the kind only; the canary is
   `TutoringNoTextLeakTest`).
7. **Governance.** `TutoringDataSubject` (module `tutoring`, not in `NO_PERSONAL_DATA`) exports the person's own learners and erases them, **and** the learners that point at
   an erased child. Later milestones that keep records (bookings, money) say what they retain in their result.
8. A new endpoint needs cases in `AuthorizationMatrixTest.tutoringCases()` (personas: the owner, other verified adults, a student, everybody else).

## Home tutorials (M48)

A family asks a tutor to come to the learner's home (`docs/Tutor_Marketplace.md` 1 row 13, 4.3, 5; `docs/as-built/M48.md`). Ships switched off: both `tutoring.enabled` **and**
`tutoring.home_enabled` must be on in the caller's country (403 `tutoring.disabled` / `tutoring.home_disabled`; cancelling, declining and completing still work with home off, so people can
wind down, and nothing reads an address). **No money, no commission, no payment**: no price, amount or currency column exists (`HomeRequestsTest` walks the columns). Endpoints: the family's
`/api/v1/tutoring/home-requests` (create, list, one, `accept-proposal`, `decline`, `cancel`, `PUT|GET .../address`) and the tutor's `/api/v1/tutors/me/home-requests` (list, one, `accept`,
`decline`, `propose`, `complete`, `cancel`, `GET .../address`). Rules every change must keep:

1. **Who asks** (`HomeRequestService.create`): a verified adult (a student or managed account is 404 `tutoring.not_found`, an adult who is not verified 403) for their **own** learner (another's is
   404 `tutoring.learner_not_found`; a LINKED child needs a live link that allows booking and paying, through `LearnerService.live` and `guardians.LinkedChildren`) of a tutor who is
   contactable now (`tutors.TutorContacts.contactable`) with an ACTIVE HOME service (`tutors.HomeServiceOffers`) that covers the family's area (the area itself or one inside it). A learner under 18
   needs `tutors.TutorSafeguardingChecks.mayTeachMinors` and a service open to children; an adult learner a service open to adults (422 `tutoring.home_age_not_offered`). Any "no" about the tutor,
   the service or the minors rule is the same 404 `tutoring.home_tutor_not_found`: a family is never told why. The marketplace's price, commission and payment settings are not read.
2. **One to five distinct times** (whole minutes, a length from `tutoring.durations`, not before the service's notice and not after its horizon). **One live request per adult and tutor** (partial
   unique index; 409 `tutoring.home_request_exists`), **five new requests per adult a day**, counted only for a request that is made (`tutoring-home-request-day`), and the write and read limits of
   every person (`tutoring-home-write` 60, `tutoring-home-read` 600 an hour). All limits fail closed. `POST` honours `Idempotency-Key` and answers ids and state only (the answer is kept for 24 hours).
3. **States** (the database refuses any other move): REQUESTED to ACCEPTED, DECLINED, PROPOSED or CANCELLED; PROPOSED to ACCEPTED, DECLINED or CANCELLED; ACCEPTED to COMPLETED or CANCELLED. The tutor
   accepts (all preferred times or an exact subset), declines with a reason code, proposes other times (once, from REQUESTED) and cancels a PROPOSED or ACCEPTED request; the family accepts the proposal
   (all or an exact subset), declines it and cancels; the tutor completes only once the first agreed lesson has begun. A request not answered within `tutoring.home_request_expiry_hours` (also after a
   proposal) is CANCELLED by `HomeRequestMaintenance.expire` (`reasonCode` EXPIRED, `closedBy` SYSTEM) and both sides get one notice; every answer is refused from the moment of the expiry (409
   `tutoring.home_request_expired`) whether or not the job has run. Accepting needs, read live: the tutor in good standing, the service still ACTIVE, the learner still valid, the minors rule
   again, no agreed time in the past and **no clash with the tutor's other commitments** (`tutors.BusyTimes`, each widened by its buffer, under a per-tutor lock; 409 `tutoring.home_times_busy`).
4. **What the tutor sees** (`TutorHomeRequest`): the learner's first name, an **age band** (never a birthday or a year), the grade, the family's area, the times and the requirements text; never who the
   family is, the learner's id or an address in a list. A request that ended without an acceptance shows the tutor neither the learner nor the text, and a completed one no text. A linked child whose
   link no longer holds disappears from the tutor's view.
5. **The address** (`PUT|GET .../address`): given only in ACCEPTED, 5 to 300 characters of plain text, **sealed before it is stored** with `HomeAddressCipher` (AES-256-GCM, a fresh nonce, the key id in
   the envelope, bound to `home-request:<id>:address`; keys `school.tutoring.encryption.*`, the twin of the safeguarding cipher because another module's class cannot be used; without an active key
   503 `tutoring.encryption_unavailable` and nothing is stored). Read by **exactly two people**: the requesting adult and the accepted tutor (in good standing, a linked child's link valid), while the
   request is ACCEPTED and now is not after the last agreed lesson plus `tutoring.home_address_retention_days`; everybody else is 404. `Cache-Control: no-store`; every read is audited
   (`tutoring.home_address.read`, ids and the role only) in the same transaction and limited (`tutoring-home-address-read` 60 an hour, `tutoring-home-address-write` 20; fail closed). It is **never** in
   a list or a request view (only `addressGiven` / `addressShared`), a log, an audit row, an event, a notification, an idempotency record, an error or anybody's export but the requester's.
   It is erased in the transaction that declines, cancels or completes the request, and by `tutoring.home-address-retention` (hourly, ShedLock, `Integer`) for an arrangement nobody ended (the
   job completes it, `closedBy` SYSTEM); the same job erases the requirements text of a request that ended longer ago than the retention period.
6. **Busy times.** The lessons agreed in an ACCEPTED request are reported through the `tutors.BusyTimes` port (`HomeRequestBusyTimes`, widened by the buffer kept on the request), so the bookable slots
   of the tutor's services never offer them. M46's exclusion constraint works on its own table (`tutor_time_blocks`), which this milestone does not write: when M46 and M48 are merged the agreement
   should write its lessons there too (see `docs/as-built/M48.md`).
7. **Learners.** A learner with a live home request cannot be deleted (409 `tutoring.learner_has_bookings`); a learner that goes by any other way takes its requests with it (cascade), which erases
   their sealed addresses. `TutoringDataSubject` exports the requester's own requests and address (while readable) and a tutor's received requests as ids, state and times only; erasure deletes both
   sides' requests.
8. **Text and logs.** Requirements text, address and a child's first name stay in their own columns; audit rows carry ids, codes, counts and the key id; notifications are the fixed sentences of
   `HOME_REQUEST_*` / `HOME_ADDRESS_SHARED` with the request id in the path (the canary is `HomeRequestsNoTextLeakTest`). Request and address records redact `toString`.
9. A new endpoint needs cases in `AuthorizationMatrixTest.tutoringCases()` (the family, other adults, the tutor, other tutors, a student, a school administrator and a platform administrator).

## Not here

Saved tutors, the services of a tutor, the price floor, the slots and discovery are in `tutors` (the list returns directory cards, so it lives with the directory); see its
README. The classroom is the `classroom` module.
