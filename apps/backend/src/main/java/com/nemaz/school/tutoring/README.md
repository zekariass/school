# Tutoring module (`com.nemaz.school.tutoring`, M44)

The tutor marketplace from the **family's** side (`docs/Tutor_Marketplace.md`, Spec_Review D55 to D63, `docs/as-built/M44.md`). What a tutor offers, the directory
and the listing subscription are the `tutors` module; this module holds what belongs to the **booking adult**. It ships switched off (`tutoring.enabled`).
Later milestones add to it: individual online lessons, holds and money (M46, below), group classes (M47), home requests (M48), wallet and payouts (M49), reviews (M50).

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
5. **Delete** is refused with 409 `tutoring.learner_has_bookings` while the learner is part of a lesson that has not happened (`LearnerBookings`, answered from the
   bookings since M46).
6. **Text and logs.** The first name is plain text, never in a log, audit row, event, notification or error (audit carries ids and the kind only; the canary is
   `TutoringNoTextLeakTest`).
7. **Governance.** `TutoringDataSubject` (module `tutoring`, not in `NO_PERSONAL_DATA`) exports the person's own learners and erases them, **and** the learners that point at
   an erased child. Later milestones that keep records (bookings, money) say what they retain in their result.
8. A new endpoint needs cases in `AuthorizationMatrixTest.tutoringCases()` (personas: the owner, other verified adults, a student, everybody else).

## Individual online lessons (M46)

`docs/Tutor_Marketplace.md` 4.3, 4.6, 5, 6 and 7.2; decisions D55 to D60; `docs/as-built/M46.md`. Ships off (`tutoring.enabled`, `tutoring.payments_enabled`); with the
simulated payment and video providers it works end to end in tests. Endpoints: the family's `POST|GET /tutoring/bookings`, `GET /tutoring/bookings/{id}`,
`POST /tutoring/bookings/{id}/cancel|join|dispute`; the tutor's `GET /tutoring/lessons[/{id}]`, `GET /tutoring/wallet[/entries]` (cancel and join are the same booking
endpoints: the caller's side decides); the platform's `/platform/tutoring/bookings[/{id}[/cancel|refund|dispute-decision]]` (`platform.tutoring.manage`; the two reads
also `platform.tutoring.finance`) and `/platform/tutoring/refunds[/{id}/approve|record]` (`platform.tutoring.finance`).

Rules every change must keep:

1. **The database refuses double booking.** `tutor_time_blocks` holds the tutor's commitments widened by the buffer of their own service; a GiST exclusion constraint
   refuses two ACTIVE blocks of one tutor that overlap, and `tutoring_bookings` refuses two live lessons of one learner. A clash is 409 `tutoring.slot_taken` /
   `tutoring.learner_busy` from the constraint, never from a pre-check. Group sessions (M47) write blocks into the same table. The blocks are `tutors.BusyTimes`
   (`BookingReferences`): already widened, tutor-wide; a hold that ran out counts as free at once (and the next hold of the tutor or learner releases it).
2. **A hold** (`BookingService.hold`, `Idempotency-Key`; the answer carries ids, times and the price only): a verified adult whose marketplace and payments are on, one of
   their own learners (`LearnerService.usable`: a linked child through a live link that allows booking and paying), a tutor in the directory of the adult's country
   (`TutorListingStatus`), an ACTIVE online service priced at the length (`tutors.LessonOffers`), the minors rule (a learner under 18 needs a service open to children and
   `TutorSafeguardingChecks.mayTeachMinors`; an adult needs a service open to adults) and a start the service's slots offer (`LessonOffers.offersStart`, without the
   commitments). Holds last `tutoring.hold_minutes`; limits per adult `tutoring.holds_per_hour` (bucket `tutoring-hold-user`) and `tutoring.max_live_holds` (409
   `tutoring.too_many_holds`, counted under the adult's row lock), both failing closed.
3. **States** (`LessonMoney.mayMove` and the trigger `tutoring_bookings_transition`: the same table): HELD → CONFIRMED | EXPIRED; EXPIRED → CONFIRMED | REFUNDED (a late
   payment); CONFIRMED → IN_PROGRESS | CANCELLED | COMPLETED | REFUNDED; IN_PROGRESS → CANCELLED | COMPLETED | REFUNDED; CANCELLED → REFUNDED (when finance records the
   return); COMPLETED → DISPUTED | REFUNDED; DISPUTED → COMPLETED | REFUNDED. Every move goes through `BookingStore.move` on a locked row; a forbidden one is 409
   `tutoring.invalid_state`. **REFUNDED means the money is owed back or was returned**: the refund row says how far finance is.
4. **Money in** (`LessonPayments`, payable `TUTORING_BOOKING`, typed column `payments.tutoring_booking_id`): only the booking adult, only a HELD booking whose hold has not run
   out, the snapshot price and currency, the providers of the tutor's country, no school. While a success is being settled (`LessonPayments.SETTLING`) 409
   `tutoring.payment_in_progress`. The `PaymentSucceeded` listener is idempotent by payment id (the booking's payment, or a refund of it): HELD becomes CONFIRMED and
   **copies `tutoring.commission_bps`** (0 while `tutoring.commission_enabled` is off); a success after the hold ran out re-confirms when the slot is still free and the start
   ahead (the block is reactivated under a SQL savepoint so the constraint's refusal leaves the transaction usable), else the booking is REFUNDED with a refund
   (`LATE_PAYMENT_SLOT_GONE`); a success while the tutor is no longer in good standing or the learner no longer usable is refunded (`BASIS_GONE`); a second success of a
   paid booking is refunded on its own (`DUPLICATE_PAYMENT`). `PaymentFailed` changes nothing but tells the family once.
5. **Joining** (`POST /tutoring/bookings/{id}/join`, `Cache-Control: no-store`, never `@Idempotent`): the tutor is the HOST (seat named with the tutor's public name), the
   booking adult the LEARNER (the learner's first name) or, with `observe`, an OBSERVER (a fixed label). `BookingClassroomPolicy` (owner type `TUTORING_BOOKING`) is asked
   again at every join: CONFIRMED or IN_PROGRESS, the tutor in good standing, the adult still a verified adult whose learner is usable. The first join moves CONFIRMED to
   IN_PROGRESS. Cancelling, refunding and completing close the room through `TutoringRoomClosing` (an outbox event: `Classroom.revokeAll` / `end` after the commit).
6. **Settlement** (`LessonJobs`, `tutoring.lesson-settlement`, every five minutes): a paid lesson is decided once its end plus 15 minutes has passed **and** the
   classroom's nightly reconciliation covered its room (`Classroom.reconciled`), or `tutoring.settlement_wait_hours` (26) passed since the end, or it has no room (nobody
   joined). The wait exists because a provider notice we answered is never sent again, so the session report is the last word on presence. **The tutor's presence
   decides:** present (whatever the learner did) is COMPLETED; absent (both absent included) is REFUNDED (`TUTOR_ABSENT`).
7. **The wallet** (`tutor_wallet_entries`, append-only by trigger with the retention hatch, unique per booking and entry type): on COMPLETED `EARNING_PENDING` = kept −
   commission and `COMMISSION` = round_half_up(kept × bps / 10000) in integer arithmetic (`LessonMoney`; never a provider cost); `EARNING_RELEASED` after
   `tutoring.earnings_hold_days` unless disputed; a refund of a completed lesson writes `REVERSAL` (from the available balance when released, else from pending) and
   `COMMISSION_REVERSAL`. Balances are sums (`TutorWallet.balances`); payouts are M49.
8. **Cancelling** (D60): the family a CONFIRMED lesson until `tutoring.cancel_free_hours` before the start (instants: daylight saving changes nothing; 409
   `tutoring.cancel_window_passed` later); the tutor a paid lesson at any time (counted: operations see `tutorCancellations`); the platform with a reason code. Each is a
   full refund. A hold is not cancelled: it runs out. The platform also cancels (`LessonCancellations`; quietly during an erasure) when the tutor is suspended or erased
   (`TutorListingChanged`), a linked learner's link ends (`LearnerLinkEvents`, before the learner row goes) or a person is erased.
9. **Refunds** are records (D60; the payment core has no refunds): REQUESTED → APPROVED (finance) → RECORDED (finance, with the reference of the return made outside the
   system). Above `tutoring.refund_second_approval_minor` the person who records it is not the one who approved it (409 `tutoring.refund_second_person`); nobody decides a
   refund of a lesson they booked, paid or taught (409 `tutoring.refund_own`). One refund per payment. Recording one of a CANCELLED booking makes it REFUNDED and tells the
   payer.
10. **Disputes**: the booking adult, a COMPLETED lesson, before its earning is released (`tutoring.earnings_hold_days` after completion); a reason code and a note of at
    most 1,000 characters kept only in `tutoring_disputes` (read by operations in the single, audited, rate-limited booking read; anonymised by `TutoringRetention`,
    category `TUTORING_DISPUTE_NOTES`, after the decision). Not `@Idempotent` (its answer names the learner; a repeat is 409).
11. **What each side sees**: the family the tutor's public name, the learner's first name, times, price, cancellation, refund and dispute states and its capabilities; the
    tutor only paid lessons (never a hold), the learner as first name, age band (`AgeBand`) and grade, never the booking adult; operations ids, codes and money only.
12. **Deleting**: a learner with a lesson to come (held, paid or running) is 409 `tutoring.learner_has_bookings`; later the row goes and the bookings keep their accounting
    rows with the learner set to null. A service any booking points at is 409 `tutor.service_has_bookings` (`tutors.ServiceBookings`): the tutor pauses it instead.
13. **Notifications** (`LessonNotices`, generic texts, once per source): `TUTORING_BOOKING_CONFIRMED`, `TUTORING_LESSON_BOOKED`, `TUTORING_PAYMENT_FAILED`,
    `TUTORING_LESSON_CANCELLED` (to the side that did not cancel), `TUTORING_REFUND_RECORDED`, `TUTORING_LESSON_REMINDER` (24 h when booked earlier, and 15 minutes;
    `tutoring.lesson-reminders`), `TUTORING_EARNINGS_RELEASED`. Never a child's name, a price, a time or anything typed.
14. **Governance**: `TutoringDataSubject` exports the person's bookings (their own dispute notes included), a tutor's lessons without the learner, and the ledger; erasure
    cancels what has not happened (quietly), erases notes and nulls the person's links, deletes learners, and keeps the accounting rows (`LEGAL_RECORD`). The canary is
    `TutoringLessonGovernanceTest` (a learner's first name and a dispute note over logs, audit, events, notifications and the idempotency store).
15. Jobs: `tutoring.hold-expiry` (every minute), `tutoring.lesson-settlement`, `tutoring.lesson-reminders` (every five minutes), `tutoring.retention` (daily); ShedLock,
    `Integer`. A new endpoint needs its case in `AuthorizationMatrixTest.lessonCases()`.
16. **Since the review** (these refine the rules above; `docs/as-built/M46.md`, "Review fixes"):
    - **The minors rule is re-checked whenever a lesson must still be able to happen** (`LessonBasis`: every join, whoever joins, the
      classroom policy, a late payment): a learner under 18 needs the tutor's checks for minors and a service that still admits children.
      A tutor who cannot join is settled as absent. **The tutor counts as present** only with verified presence of at least
      `tutoring.min_tutor_presence_pct` (50) percent of the scheduled minutes. The settlement pages through every due lesson by keyset.
    - **The family notice** `TUTORING_FAMILY_NOTICE` (the video provider) is accepted before a hold (409 `tutoring.family_notice_required` with
      `familyNoticeVersionId`; `GET /tutoring/family-notice`, `POST /tutoring/family-notice/accept`).
    - **The tutor cancels through `POST /tutoring/lessons/{id}/cancel`** (the tutor's view back); the booking's cancel is the family's. A tutor
      never sees an unpaid hold. Reason codes are per role (`CancelReason.allowedFor`); the system's codes are nobody's.
    - **Nobody decides about their own lesson** (operations' cancel, refund and dispute decision: 409 `tutoring.own_lesson`; finance:
      `tutoring.refund_own`). A narrowed guardian link cancels the learner's lessons to come and keeps the row. A late payment for a start the
      service no longer offers is refunded. An erasure cancels quietly and its event (`TutoringLessonsErased`, ids) tells the remaining person.

## Not here

Saved tutors, the services of a tutor, the price floor, the slots and discovery are in `tutors` (the list returns directory cards, so it lives with the directory); see its
README. The classroom is the `classroom` module.
