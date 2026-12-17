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
   the service, the family's area, the learner's age or the minors rule is the same 404 `tutoring.home_tutor_not_found`: a family is never told why (no oracle). The marketplace's price, commission and payment settings are not read.
2. **One to five distinct times** (whole minutes, a length from `tutoring.durations`, not before the service's notice and not after its horizon). **One live request per adult, tutor and learner** (partial
   unique index; 409 `tutoring.home_request_exists`; a request whose time ran out but that the job has not yet ended is not live), **five new requests per adult a day**, counted only for a request that is made (`tutoring-home-request-day`), and the write and read limits of
   every person (`tutoring-home-write` 60, `tutoring-home-read` 600 an hour). All limits fail closed. `POST` honours `Idempotency-Key` and answers ids and state only (the answer is kept for 24 hours).
3. **States** (the database refuses any other move): REQUESTED to ACCEPTED, DECLINED, PROPOSED or CANCELLED; PROPOSED to ACCEPTED, DECLINED or CANCELLED; ACCEPTED to COMPLETED or CANCELLED. The tutor
   accepts (all preferred times or an exact subset), declines with a reason code, proposes other times (once, from REQUESTED) and cancels a PROPOSED or ACCEPTED request; the family accepts the proposal
   (all or an exact subset), declines it and cancels; the tutor completes only once the last agreed lesson has taken place (ending earlier is a cancellation). A request not answered within `tutoring.home_request_expiry_hours` (also after a
   proposal) is CANCELLED by `HomeRequestMaintenance.expire` (`reasonCode` EXPIRED, `closedBy` SYSTEM) and both sides get one notice; every answer is refused from the moment of the expiry (409
   `tutoring.home_request_expired`) whether or not the job has run. Accepting needs, read live: the tutor in good standing, the service still ACTIVE, the learner still valid, the minors rule
   again, no agreed time in the past and **no clash with the tutor's other commitments** (`tutors.BusyTimes`, each widened by its buffer, under a per-tutor lock; 409 `tutoring.home_times_busy`).
4. **What the tutor sees** (`TutorHomeRequest`): the learner's first name, an **age band** (never a birthday or a year), the grade, the family's area, the times and the requirements text; never who the
   family is, the learner's id or an address in a list. A request that has ended (declined, cancelled or completed) shows the tutor neither the learner nor the text. A linked child whose
   link no longer holds disappears from the tutor's view.
5. **The address** (`PUT|GET .../address`): given only in ACCEPTED, 5 to 300 characters of plain text, **sealed before it is stored** with `HomeAddressCipher` (AES-256-GCM, a fresh nonce, the key id in
   the envelope, bound to `home-request:<id>:address`; keys `school.tutoring.encryption.*`, the twin of the safeguarding cipher because another module's class cannot be used; without an active key
   503 `tutoring.encryption_unavailable` and nothing is stored). Read by **exactly two people**: the requesting adult and the accepted tutor (in good standing, a linked child's link valid), while the
   request is ACCEPTED and now is not after the last agreed lesson plus `tutoring.home_address_retention_days`; everybody else is 404. `Cache-Control: no-store`; every read is audited
   (`tutoring.home_address.read`, ids and the role only) in the same transaction and limited (`tutoring-home-address-read` 60 an hour, `tutoring-home-address-write` 20; fail closed). It is **never** in
   a list or a request view (only `addressGiven` / `addressShared`), a log, an audit row, an event, a notification, an idempotency record, an error or anybody's export but the requester's.
   It is erased in the transaction that declines, cancels or completes the request, and by `tutoring.home-address-retention` (hourly, ShedLock, `Integer`) for an arrangement nobody ended (the
   job completes it, `closedBy` SYSTEM); the same job erases the requirements text of a request that ended longer ago than the retention period.
6. **The tutor's time** (M46 integration). Each lesson agreed in an ACCEPTED request is a block of `tutor_time_blocks` (`HomeLessonBlocks`, source `HOME_LESSON`, `source_id` the id of the lesson's
   AGREED row in `tutoring_home_request_times`), widened by the service's buffer. **The exclusion constraint decides** whether it clashes with an online lesson, a group session or another home
   lesson, also when two acceptances race (SQLSTATE 23P01 becomes 409 `tutoring.home_times_busy`; a hold of an online booking that ran out is released first, as a new hold does). The M46
   `BusyTimes` bean reports the blocks, so the bookable slots never offer them. Blocks go when a request is declined, cancelled, completed or retained (`close`, `endOne`) and by a trigger
   whenever an AGREED row is deleted (the request, the learner, the tutor or an erasure cascades). Accepting also re-checks the service's age groups and places.
6a. **The tutor's standing** (`HomeRequestTutorEvents`, `endRequestsOfTutor`): on `TutorListingChanged` SUSPENDED, ERASED or VERIFICATION_CHANGED every live request of a tutor who is no longer in good
   standing ends CANCELLED by the system (reason UNAVAILABLE), and so does one for a learner under 18 when the tutor no longer meets the minors requirements; the address is erased, the blocks are
   released and the family gets one generic `TUTORING_HOME_REQUEST_CANCELLED` notice. Idempotent. A tutor who is not in good standing reads no request (404 `tutoring.not_found`) and proposes
   nothing; the tutor's view of a request for a child, and their address read, need `mayTeachMinors` (else 404). The tutor's address window ends at the last agreed lesson plus two hours
   (`HomeRequestService.TUTOR_GRACE`); the family's stays the retention period. With the address (and only there) the tutor reads the given name of the adult who asked, read live.
   `HomeSettingsGuard` refuses switching `tutoring.home_enabled` on while `HomeAddressCipher` has no active key (409 `tutoring.home_key_required`).
7. **Learners.** A learner with a live home request cannot be deleted (409 `tutoring.learner_has_bookings`); a learner that goes by any other way takes its requests with it (cascade), which erases
   their sealed addresses. `TutoringDataSubject` exports the requester's own requests and address (while readable) and a tutor's received requests as ids, state and times only; erasure deletes both
   sides' requests.
8. **Text and logs.** Requirements text, address and a child's first name stay in their own columns; audit rows carry ids, codes, counts and the key id; notifications are the fixed sentences of
   `TUTORING_HOME_REQUEST_*` / `TUTORING_HOME_ADDRESS_SHARED` with the request id in the path (the canary is `HomeRequestsNoTextLeakTest`). Request and address records redact `toString`.
9. A new endpoint needs cases in `AuthorizationMatrixTest.tutoringCases()` (the family, other adults, the tutor, other tutors, a student, a school administrator and a platform administrator).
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
9. **Refunds** are records (D60; the payment core has no refunds; M29: a lesson or enrolment payment can be marked REVERSED in the payment core
   only once its RECORDED refunds add up to the whole payment, `TutoringPaymentReversals`, else 409 `tutoring.reversal_refund_first`; nothing more
   changes here then): REQUESTED → APPROVED (finance) → RECORDED (finance, with the reference of the return made outside the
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
    `tutoring.lesson-reminders`), `TUTORING_LESSON_RESCHEDULED` (operations moved the lesson, both sides), `TUTORING_EARNINGS_RELEASED`. Never a child's name, a price, a time or anything typed.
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

17. **API gaps closed (M46b, `docs/as-built/M46b.md`; additive, every earlier field stays):**
    - **Receipt** `GET /tutoring/bookings/{id}/receipt`: the booking adult only (anybody else, the tutor included, is 404 `tutoring.booking_not_found`), only for a
      booking with a verified successful payment of its own (404 `tutoring.receipt_not_found` for a hold). It is read from the booking and its `payments` row (no table
      of its own): reference, tutor's public name, times and zone, length, amount, paid at, provider code and reference, the booking's status and refund (a receipt is
      never withdrawn). No child's name. Its number `LRC-XXXX-XXXX` is derived from the payment id.
    - **References** (`LessonReferences`): `LSN-XXXX-XXXX` from the booking's id, on the family, tutor and platform views and the hold answer. Derived, never stored, never
      an authority (lookups still go by id); not guaranteed unique.
    - **`canObserve`** on the family's `capabilities`: the join window, a learner who may still take part (the same `LessonBasis` the join asks) and a verified booking
      adult. **Closed reason codes** are published as enums: `TutoringFamilyCancelReason`, `TutoringTutorCancelReason`, `TutoringPlatformCancelReason` (the three cancel
      requests; a code of another role or an unknown one is 400 `tutoring.cancel_reason_invalid`), `TutoringPlatformRefundReason` and `TutoringDisputeDecisionReason`
      (the refund and dispute-decision requests, strict enums now). The role enums must equal `CancelReason.allowedFor` (a test checks it).
    - The dispute note is at most **1,000** characters everywhere (request 400 `validation_failed` above; the column's CHECK already said 1,000). The hold's 409 is
      typed (`TutoringFamilyNoticeRequiredProblem`, `familyNoticeVersionId`). The join answer carries `mediaFormat`; the directory profile (`tutors`) carries `timeZone`.
    - **`TUTORING_LESSON` is a reportable target** (`LessonModeration`, a `ReportTarget` and a `ModerationTarget`): the booking adult or the tutor of a **paid** lesson
      (a hold, a child account, anybody else: the generic 404); the case is a platform case (no school) whose subject is the other party of the first reporter, and a
      second party's report joins the same open case (moderators read both). **There is nothing to hide or remove** (nothing of a lesson is stored): HIDE and REMOVE
      are 400 `moderation.decision_not_applicable`; a case is decided with NO_ACTION, WARN_USER, SUSPEND_USER or ESCALATE, and the tutor's listing is suspended
      through the person's `TUTOR_PROFILE` path. The case-bound read is facts only (reference, state, times, zone, length, format, the two role labels and ids, the
      tutor's public name and the learner's first name; never age, grade, school or contact). Canary: `TutoringLessonReportNoTextLeakTest`.

## Group classes (M47)

`docs/Tutor_Marketplace.md` 1 (rows 6, 8, 10, 11, 13), 4.4, 5, 6, 7.2 and 11; decisions D55 to D61, D66 (HOME classes, item 18); `docs/as-built/M47.md`. Ships off (`tutoring.enabled`, `tutoring.group_classes_enabled`,
`tutoring.payments_enabled`). Endpoints: the tutor's `/tutoring/teaching/group-classes[/{id}[/submit|archive|sections]]` and
`/tutoring/teaching/group-sections/{id}[/publish|cancel]`; families' `GET /tutoring/group-classes[/{id}]`, `POST|GET /tutoring/group-enrolments`,
`GET /tutoring/group-enrolments/{id}`, `POST /tutoring/group-enrolments/{id}/cancel`; both sides' `POST /tutoring/group-sessions/{id}/join`; the platform's
`/platform/tutoring/group-sections[/{id}[/cancel]]` and `POST /platform/tutoring/group-enrolments/{id}/cancel` (refunds are the lessons' finance endpoints).

Rules every change must keep:

1. **A class** is the tutor's own (another's is 404): a reviewed title (3 to 80) and description (at most 2,000, plain text), one of the tutor's subjects, age
   groups, VIDEO or AUDIO, a price per learner and session (at least the floor computed with `min_learners` as the paying learners:
   `tutors.GroupClassOffering.checkFloor`), a length from `tutoring.durations`, 1 ≤ min ≤ max ≤ `tutoring.group_max_learners` (12), an optional image (media
   purpose GROUP_CLASS). DRAFT → PENDING_REVIEW (submitted) → PUBLISHED → ARCHIVED.
2. **Reviewed on its own (D67, MK class review).** A class (and its image) is reviewed apart from the tutor's listing: submitting it, or changing its
   title, description or image while it waits, is published or was returned, raises `content_rev`; a PUBLISHED class goes back to PENDING_REVIEW and every
   class that waits is out of the search, the tutor's profile and the enrolment (`GroupDirectoryService.OFFERED` asks `status = 'PUBLISHED'`; a CHECK keeps
   `approved_rev = content_rev` for a published class). **The tutor's listing is never touched** (no call into `tutors` any more) and weekly times that are
   already open or running go on. `GroupClassReview` (platform, `platform.tutors.review`: `GET /platform/tutoring/group-class-reviews` lists the waiting
   classes oldest first with the words and the new and the last approved image; `POST /platform/tutoring/group-classes/{id}/review` decides) approves
   (PUBLISHED, `approved_image_media_id` set, the tutor must be in good standing: 409 `tutor.not_verified`) or returns the class to DRAFT with a reason
   code (`INCOMPLETE`, `UNREADABLE`, `NOT_ACCEPTED`, `IMAGE_NOT_ACCEPTED`, `OTHER`; never a note). The decision names the `content_rev` the reviewer read
   (409 `tutoring.group_class_changed`), needs the class to wait (409 `tutoring.group_class_not_pending`) and **a reviewer never reviews their own class**
   (403 `tutor.review_own`). The tutor gets one generic `TUTORING_GROUP_CLASS_REVIEWED` notice per decision (path `/tutoring/teaching/group-classes/{id}`,
   never the decision, the reason or the words) and reads the state and the reason code on the class (`TutorClassView.reasonCode`, `reviewedAt`,
   `everApproved`). Audit: `tutoring.group_class.review` with ids and codes only (`GroupClassReviewNoTextLeakTest`).
3. **A weekly time** (a section) is a DRAFT until published (only from a PUBLISHED class, by a tutor in good standing): the class's price, length and seats
   are copied onto it, its sessions are written (one a week at the same wall-clock time in its zone, `GroupMoney.schedule`: daylight saving moves the
   instants, a time in a spring gap moves forward, the earlier instant in an autumn overlap) and **each session takes the tutor's time through
   `tutor_time_blocks`** (GROUP_SESSION; the exclusion constraint refuses a clash with a lesson or another time: 409 `tutoring.slot_taken`). Afterwards only
   the enrolment deadline may move: later, once, before it passed, never after the first session.
4. **Seats are counted under the section's row lock** (the module's lock order: the section, then its enrolments): held (not run out) and paid places below
   `max_learners`, else 409 `tutoring.section_full`. Holds that ran out in the section are expired first. One live place per learner and time (unique index,
   409 `tutoring.already_enrolled`); a learner is never in two things at once: **`tutoring_learner_blocks`** holds individual lessons (a trigger on
   `tutoring_bookings` keeps them) and every session of an enrolment, with a GiST exclusion constraint (409 `tutoring.learner_busy` either way).
5. **A hold** (`Idempotency-Key`; ids and money only): a family as for lessons (the family notice, the learner usable, the minors rule against the class's
   age groups and `mayTeachMinors`, the tutor in the directory of the family's country), before the deadline and the first session (409
   `tutoring.enrolment_closed`); individual and group holds share `tutoring.max_live_holds` and `tutoring.holds_per_hour` (fail closed). The amount is the
   snapshot price × sessions; the whole time is paid at once (D61), payable `GROUP_ENROLMENT` (typed column `payments.group_enrolment_id`).
6. **Settling a payment** (`GroupPayments`, idempotent by payment id, under the section's lock): HELD → CONFIRMED with the commission copied; a late
   payment confirms only while the time takes enrolments and a place is free (never over capacity) and the learner blocks can be reactivated (savepoint),
   else REFUNDED (`LATE_PAYMENT_SEAT_GONE`); a gone basis (`BASIS_GONE`), a second success and a wrong amount are refunded on their own.
7. **Seats move the section:** OPEN below the minimum, MIN_REACHED, FULL at the maximum (the tutor is told once each); after the deadline it never goes
   back to OPEN. **At the deadline** a section still OPEN is CANCELLED (`MIN_NOT_REACHED`) with full refunds, the families and the tutor told
   (`tutoring.group-sections`, every minute, which also warns the tutor a day before and moves a section to RUNNING when its first session starts).
8. **Joining** (no-store, never idempotent): the tutor as HOST only while every paying learner may still be taught by them (the minors rule); the booking
   adult of an enrolment that paid for the session as the LEARNER seat named with the first names of their learners in it (one seat per adult and room),
   or as OBSERVER; `GroupClassroomPolicy` (owner type `GROUP_SESSION`) asks again at every join. **The provider shows each participant's display name to
   the others in the room: first names only** (and the tutor's public name), never a surname, a family or a contact; families never see each other's
   adults, money or anything but those first names in the room.
9. **Settlement per session** (`tutoring.group-settlement`, the lessons' wait for the reconciliation or 26 hours): the tutor present (at least
   `tutoring.min_tutor_presence_pct`) → each paying enrolment's share (amount ÷ sessions, remainder on the last) is earned: `EARNING_PENDING` (share −
   commission) and `COMMISSION`, unique per enrolment, session and type; absent → each share refunded (`TUTOR_ABSENT`, a refund per payment and session) and
   the time goes on; a learner's absence refunds nothing. Released after `tutoring.earnings_hold_days`. The last session settled completes the time.
10. **Cancelling** (the simplest fair rule, the lessons' rule session by session): a family's cancellation refunds the sessions that start at least
    `tutoring.cancel_free_hours` later and keeps the earlier ones paid (`keptSessions`; 409 `tutoring.cancel_window_passed` when nothing would come back);
    the tutor or operations cancelling a time refund every session that has not started (sessions that started are settled from the tutor's presence);
    operations cancelling one enrolment refund its sessions not started. Nobody decides about their own class (409 `tutoring.own_lesson`). A suspended or
    erased tutor's times, an ended link's and an erased person's enrolments are cancelled the same way (`GroupCancellations`, from `LessonCancellations`).
11. **What each side sees:** the family its own learner (first name), the tutor's public name, the time, sessions, money and refunds; the tutor the roster
    as first name, age band and grade with the enrolment's status and the sessions attended, never an adult, a payment or a contact; operations ids, codes
    and money. Families find classes under the directory's rules (`GroupDirectoryService`: verified adults of the country, the directory's limits in
    buckets of their own, at most 20 a page, no total, ordered by relevance and a daily rotation, never by money; `OFFERED` is the one definition used by
    the search, a class, the image's policy and the directory's GROUP filter and profile classes through `tutors.GroupClassDirectory`).
12. **Notifications** (generic, `TUTORING_GROUP_*`, once per recipient and source): enrolment confirmed / new enrolment, minimum reached, full, below the
    minimum, time cancelled, enrolment cancelled, session reminder (24 hours before the first session, 15 minutes before each), session refunded; the
    lessons' payment-failed, refund-recorded and earnings-released types are reused. Never a title, a name, a price or a time.
13. **Governance:** `TutoringDataSubject` exports the person's enrolments (their own money only) and, for a tutor, their classes and times; erasure cancels
    what has not happened quietly (then `GroupEnrolmentsErased` tells the other side), nulls the person's links, erases a tutor's class words and image
    and deletes draft times; accounting rows stay (`LEGAL_RECORD`). The canary is `GroupSessionsTest#aLearnersFirstNameAndAClassTitleStayInTheirOwnRows`.
14. A new endpoint needs its case in `AuthorizationMatrixTest.groupCases()`.
15. **Since the review (D64):**
    - **A class is for adults OR for children**: `age_groups` is required and either exactly `ADULT` or children's groups only (400
      `tutoring.group_age_groups_invalid`; a CHECK on the class and the section). The age groups are **copied onto the section when it is published**
      and every rule reads the section's (hold, payment settlement, join, the minors rule, `tutorMayHost`), so a later edit of the class never
      changes who may take part in a time families paid for.
    - **Group rooms are host-centred** (`GroupClassroomPolicy.hostCentred()`): learners and observers get the group presets (they see and hear
      only the tutor, no participant list, no other names, no chat, polls, files or plugins); a blank group preset is 503. Seat names stay first
      names only.
    - **A payment for a HELD enrolment whose hold ran out** (the job not run yet) takes the late-payment path with its full re-checks.
    - **Images:** families see only the image the last approval of the class saw (`approved_image_media_id`), the enrolled ones included; the
      reviewers refuse an image showing anybody but the tutor.
    - **Home lessons (M48) are learner blocks too:** an AGREED home time writes its `tutoring_learner_blocks` row by trigger (live while the request
      is ACCEPTED, deleted with the time); a clash is 409 `tutoring.learner_busy` in `HomeRequestService`.
    - **A tutor who loses standing or the checks for minors** (`TutorListingChanged` VERIFICATION_CHANGED, `GroupTutorEvents`) loses their live
      times (all of them, or those for children), refunded for the sessions not held, the families told once (`TUTOR_CHECKS_CHANGED` /
      `TUTOR_SUSPENDED`). Sections are locked in id order when several are cancelled at once.
16. **API gaps closed (M47b, `docs/as-built/M47b.md`; additive, every earlier field stays):**
    - **`TUTORING_GROUP_SESSION` reportable target** (`GroupSessionModeration`, the twin of `LessonModeration`): reportable by the tutor and by a
      booking adult whose enrolment **pays for that session** (`Enrolment.pays(seq)`: confirmed, completed, or the kept sessions of a cancelled
      one), never by a student or managed account, a family that only holds or has had the session refunded, another tutor or the platform's
      people (the generic 404). Platform queue. **One open case per session** (the moderation module keys it by target), whoever reports; the
      subject is the tutor when a family reports first and **none** when the tutor does (a session has several families and the case never
      names one). No HIDE or REMOVE (400 `moderation.decision_not_applicable`). The case read is facts only (`GSS-` reference, status, number,
      times and zone, length, format, the weekly time's state, the number of paid places, the tutor's id and name): never a family, a learner
      (not even a first name), an age, a grade or a contact. Own no-text-leak marker test.
    - **Receipt** `GET /tutoring/group-enrolments/{id}/receipt` (`GroupReceiptView`): booking adult only (404 `tutoring.group_enrolment_not_found` for
      anybody else, the tutor included), 404 `tutoring.receipt_not_found` without a verified payment; number `GRC-XXXX-XXXX` derived from the payment id;
      never withdrawn by a cancellation. **References** `GRP-XXXX-XXXX` (`GroupReferences`, derived from ids like the lessons') on the hold answer, the
      family's enrolment, the tutor's roster entry, the platform's enrolment and the platform refund rows (`reference`: a lesson's `LSN-` or an enrolment's `GRP-`).
    - **`canObserve`** on the family's session: the join window, a paid session of a running time, a learner who may still take part (`GroupBasis`) and a verified adult.
    - **Section views carry `ageGroups`** (the copy made at publish, D64) on the public weekly time, the tutor's summary and single time, the family's enrolment and the platform's
      time; the tutor's own class view carries `mayTeachMinors` (a boolean only).
    - **Teaching limits** `GET /tutoring/teaching/group-capabilities` (enabled, country, currency, lengths, 1 to `tutoring.group_max_learners`, `tutoring.group_max_sessions`,
      `floorApplies`, `mayTeachMinors`; answers while group classes are off) and **price floor** `GET /tutoring/teaching/price-floor?minutes&minLearners&mediaFormat`
      (`tutors.GroupClassOffering.floor`, the one `PriceFloor` that creation checks; `floorMinor` absent while the platform takes no commission).
    - **Platform**: `PlatformSectionView.firstSessionAt`, `GET /platform/tutoring/group-enrolments/{id}` (`manage` or `finance`, audited, rate limited, ids and states only).

17. **Disputes of a held session and refunds after settlement (M47c, `GroupDisputes`, `docs/as-built/M47c.md`)** reuse the lessons' machinery:
    the same `tutoring_disputes` table (a row is a booking's, or one enrolment's share of one group session: a CHECK, one per enrolment and
    session by a unique index), the lessons' closed reason lists (`DisputeReason`, `DisputeDecisionReason`, `PlatformRefundReason`), the same
    refund records and finance steps, and the same ledger rows. Rules every change must keep:
    - **Who disputes what, when:** the booking adult (`POST /tutoring/group-enrolments/{id}/sessions/{sessionId}/dispute`) of an enrolment that
      **pays for** a session that took place (COMPLETED), whose share was not refunded, once, from the session's settlement until
      `tutoring.earnings_hold_days` later (`disputeUntil` = `settled_at` + the hold; the boundary instant belongs to the release) and while the
      share was not released. A reason code and an optional note of at most 1,000 characters kept only in `tutoring_disputes` (the family's
      enrolment view shows `canDispute`, `disputeUntil` and the dispute without the note; the tutor sees `openDisputes`, a count). Not
      `@Idempotent`; a repeat is 409 `tutoring.group_session_already_disputed`.
    - **The hold is extended while a dispute is open:** the release job lists due shares without an OPEN dispute and releases each in its own
      transaction **under the enrolment's row lock** (`GroupJobs.releaseOne`, asked again there). A dispute, its decision and a finance refund
      lock the section, then the enrolment (the module's order), so none of them interleaves with a release or with the settlement of the
      session.
    - **Operations decide** (`/platform/tutoring/group-disputes[/{id}[/decision]]`, `platform.tutoring.manage` only; the single read with the
      note is audited and rate limited, fail closed): COMPLETED releases the share at once when the hold has passed (else the job does at its
      time); REFUNDED writes a refund record (`DISPUTE_UPHELD`) and `REVERSAL` + `COMMISSION_REVERSAL` when decided (from the available
      balance under `TutorWallet.lock` when released, else from pending). The tutor, the booking adult and the payer are 409
      `tutoring.own_lesson`.
    - **Finance refunds held sessions after settlement** (`POST /platform/tutoring/group-enrolments/{id}/refund`, `platform.tutoring.finance`
      only): one or more COMPLETED sessions the enrolment pays for, each share at most once (the refunds' unique index per payment and session),
      never more than the payment less everything owed back of it already, never a session with an open dispute (409
      `tutoring.group_session_disputed`); the rows of one decision share `tutoring_refunds.batch_id`, and the second-person rule of the
      refund steps compares **the total of every finance refund of settled sessions of the same payment** (all batches; it only grows) with
      `tutoring.refund_second_approval_minor`, so splitting a refund into several calls changes nothing. The
      reversal is written when decided, under the wallet lock when it debits the available balance, so a payout request cannot race it. The
      single platform enrolment read carries `sessions` (share, paid, refunded, released, dispute, refundable).
    - Notices are generic (`TUTORING_GROUP_SESSION_DISPUTED` to the tutor, `TUTORING_GROUP_DISPUTE_DECIDED` to both sides,
      `TUTORING_GROUP_EARNING_REVERSED` to the tutor after a finance refund). The note never leaves its column (canary
      `GroupDisputeNoTextLeakTest`); it is exported to its author and anonymised by `TutoringRetention` like a lesson's. The analytics count
      `marketplace.disputes.opened`, `marketplace.disputes.refunded` (by teaching type) and `marketplace.session_refunds.platform`.

## HOME group classes (M47d, part of "Group classes")

Item 18 of the group-class rules (`docs/as-built/M47d.md`, D66): a class with `delivery_mode = HOME` is taught at a place and carries **no money**.
It extends the online classes (the same classes, weekly times, sessions, seats, minimum and deadline rules, D64 age groups, review of the words,
tutor-standing listener and jobs) and adds only what differs. Ships off behind `tutoring.group_classes_enabled` **and** `tutoring.home_enabled`
(403 `tutoring.home_disabled`; winding down needs no switch). Endpoints: families `POST|GET /tutoring/group-places`, `GET .../{id}`,
`POST .../{id}/cancel`, `GET .../{id}/venue`; the tutor `POST /tutoring/teaching/group-places/{id}/accept|decline|remove`,
`PUT|GET /tutoring/teaching/group-sections/{id}/venue`. Rules every change must keep:

1. **No money.** No payable, commission, wallet entry, refund, hold or classroom; `tutoring_group_places` has no amount, currency, hold or payment
   column (`GroupHomePlacesTest` walks them). The class's price is optional and informative ("paid directly to the tutor"); no floor applies. A
   HOME class has an **area** (an administrative area one of the tutor's ACTIVE HOME services covers: `GroupClassOffering.servesHomeArea`; public,
   never an address) and no media format. Nobody joins a HOME session (`GroupParticipation` answers nothing: 404), and a HOME time is never held or paid: `GroupEnrolmentService.hold` answers 404
   `tutoring.group_section_not_found` before anything else and a trigger refuses an enrolment of a HOME time. A HOME place is not reviewable (M50) and does not count in
   "recently booked" for now (follow-up).
2. **A place is a request first.** A verified adult asks for a place for one of their own learners (`GroupPlaces.request`: the same checks as a hold
   without payment: the class PUBLISHED and offered in their country with home tutorials on, the tutor contactable, the minors rule, before the
   deadline and the first session; one live request per learner and weekly time, 10 requests a day, all fail closed; `Idempotency-Key`). A request
   counts no seat. The tutor accepts (re-checks standing, the learner and the minors rule, then **counts accepted places under the section's row
   lock**: 409 `tutoring.section_full`; the learner's times are `tutoring_learner_blocks` of source GROUP_PLACE: 409 `tutoring.learner_busy`), declines
   (a tutor's reason code) or later removes an accepted place; the family withdraws or ends its own (a family's reason code). An unanswered request
   ends CANCELLED (EXPIRED, by the system) at `answer_by` = the earlier of `tutoring.home_request_expiry_hours` and the enrolment deadline (job
   `tutoring.group-sections`; answering after it is 409 `tutoring.group_place_expired` whether or not the job ran).
3. **Seats and times.** `GroupStore.seatsTaken` and `confirmed` count ACCEPTED places, so `recount` moves the time OPEN, MIN_REACHED and FULL as for
   online classes; at the deadline a time still below its minimum is CANCELLED (`MIN_NOT_REACHED`) and **every request and place of it ends** with the
   side that did not act told once (`TUTORING_GROUP_PLACE_ENDED`, generic); there is nothing to refund. Sessions of a HOME time complete when they end
   (`GroupLifecycle.settleHomeSession`): the time and its accepted places COMPLETE with the last one.
4. **The venue** (per weekly time, given by the tutor before it is published: 422 `tutoring.group_venue_required`) is 5 to 300 characters of plain text,
   **sealed** with `HomeAddressCipher` (context `group-section:<id>:venue`, the M48 keys), never in a view, list, log, audit row, event, notification,
   idempotency record or export. Read on demand by exactly two kinds of person: the tutor of the time (in good standing, and passing the checks for
   minors for a time for children) and the adult of an ACCEPTED place whose learner they may still act for, while the time is live and until the last
   session plus two hours; everybody else 404 `tutoring.group_venue_not_found`. `Cache-Control: no-store`; every read audited (`tutoring.group_venue.read`,
   ids and role); reads 60 and writes 20 an hour, fail closed. A change after publication tells the accepted families once (generic). It is erased in
   the same UPDATE that completes or cancels the time (a CHECK enforces it), and by `tutoring.group-venue-retention` (hourly) for a time nobody ended: its
   last session plus the two hours of the reading window plus one day (not `tutoring.home_address_retention_days`). The family's read also needs the tutor in good
   standing and, for a child or a time for children, `mayTeachMinors` (404 otherwise). **A country that switches home tutorials off keeps its venue reads until the
   times end** (winding down, like M48's address): requesting, accepting, giving a venue and creating need the switch, reading does not. The area of a class is a
   place of one of the tutor's ACTIVE home services or one that contains it, never a finer one (a class is no more precise in public than the services are).
5. **Standing and links.** A tutor who loses standing or the checks for minors ends the time through the existing `GroupTutorEvents` (places ended,
   families told); a learner whose link ends or narrows, or an erased adult, ends their places (`GroupCancellations` also calls
   `GroupPlaces.endForLearners` / `endForAdult`); a learner with a live request or seat cannot be deleted (409 `tutoring.learner_has_bookings`);
   erasure deletes the adult's place rows; the export lists the adult's own places without the venue.
6. **The directory:** the classes' own search shows HOME classes only when `deliveryMode=HOME` is asked for explicitly (a search without it is the online classes, so a client that
   knows no home classes never sees one) and only where home tutorials are on; the tutor directory's
   `teachingType=GROUP` filter and profile summaries stay online-only (a follow-up). Seats left count accepted places.
7. **Reports:** a session of a HOME time is a `TUTORING_GROUP_SESSION` target for the tutor and for the adult of an ACCEPTED (or completed) place in that time, and after it ended for the sessions that started before it ended
   (`GroupSessionModeration`), same facts-only case read (delivery HOME, accepted places; never the venue, a family or a learner).
8. A new endpoint needs its case in `AuthorizationMatrixTest.homeGroupCases()`; the canary is `GroupHomeNoTextLeakTest`.

## Wallet payouts and reports (M49)

`docs/Tutor_Marketplace.md` 1 row 14, 4.6, 5, 6.5, 10, 11; D60; `docs/as-built/M49.md`. **A payout is a record of a transfer** platform finance made
outside the system; no provider payout API exists. Endpoints: the tutor's `/tutoring/wallet/payout-methods`, `/payout-terms` (currency, minimum, what may be asked for now), `/payout-accounts[/{id}]`, `/payouts[/{id}]`, `POST /payouts/{id}/withdraw`;
finance's `/platform/tutoring/payout-methods[/{code}]`, `/payout-accounts[/{id}/number|verify|reject]`, `/payouts[/{id}/review|approve|second-approve|reject|paid|failed]`,
`/reports[.csv]`; operations' `/platform/tutoring/home-requests`. Rules every change must keep:

1. **Methods are data** (`tutor_payout_methods`: code, country, BANK or MOBILE_WALLET, name, optional number pattern), kept by finance; never a list in code.
2. **The account number is sealed** with `HomeAddressCipher` (the tutoring keys, bound to `payout-account:<id>:number`; 503 `tutoring.encryption_unavailable`
   without an active key) and only its last four characters are in the clear: **every answer is masked** (`****1234`). Finance reads it in full only while the
   account is UNVERIFIED, through `GET .../payout-accounts/{id}/number` (audited in the same transaction, `tutoring-payout-number-read` 60 an hour, fails closed,
   `Cache-Control: no-store`). The create endpoint is **not** `@Idempotent` (the idempotency store hashes the body); request records redact `toString`; the number
   is never in a log, audit row, event, notification or export. Removing an account (refused while a payout to it is open) and the tutor's erasure erase the name
   and the envelope; the last four and the method stay for the payouts made. At most three live accounts; the same number twice is 409.
3. **Nobody acts on their own account or payout** (409 `tutoring.payout_own`; CHECK constraints too). Above `tutoring.payout_second_approval_minor` (copied as
   `second_approval_required` when requested) a **second, different** finance person approves (409 `tutoring.payout_second_person`; CHECK).
4. **No double spending.** What a tutor may ask for is the ledger's available balance **less the open requests**, read under the tutor's wallet lock
   (`TutorWallet.lock`, a transaction-scoped advisory lock) which every debit of the available balance takes too (a `REVERSAL` of a released earning, a `PAYOUT`).
   Nothing is reserved in the ledger: `PAYOUT` is written when finance marks the request PAID (with the transfer reference) and `PAYOUT_RETURNED` when it is
   marked FAILED, once per request and type (unique index). One open request per tutor (partial unique index: the loser of a race is 409
   `tutoring.payout_open_exists`); at least `tutoring.payout_min_minor`; a VERIFIED account; **the currency of the tutor's country** (422
   `tutoring.payout_currency_invalid`: the minimum and the second-approval amount are per country). Approving and the second approval ask again that the
   amount fits (409 `tutoring.payout_exceeds_balance`). **A transfer that was made is always recordable**: PAID from APPROVED has no balance check (a refund
   after the approval makes the available balance negative, which blocks requests until earned back), and an APPROVED request is rejected only with
   `NOT_TRANSFERRED` (400 `tutoring.payout_reject_reason_invalid`). A FAILED payout with `WRONG_ACCOUNT` or `ACCOUNT_CLOSED` sends the account back to
   UNVERIFIED. The tutor's own views carry no finance staff ids. A method's account pattern is checked when saved and matched within a step budget
   (`BoundedRegex`: catastrophic backtracking is refused); an account number is always upper-case letters and digits.
5. **States** (`Payouts`, the trigger refuses anything else): REQUESTED → UNDER_REVIEW | APPROVED | REJECTED | WITHDRAWN; UNDER_REVIEW → APPROVED | REJECTED; APPROVED →
   PAID | REJECTED; PAID → FAILED. **A tutor's withdrawal** (`POST /tutoring/wallet/payouts/{id}/withdraw`) is allowed only while the request is REQUESTED (once
   finance took it into review or approved it, finance rejects it instead: 409 `tutoring.payout_invalid_state`); someone else's request is 404; it takes the
   request's row lock and the tutor's wallet lock, so against finance's first approval exactly one wins; no ledger entry, no notice (the tutor acted), audited
   (`tutoring.payout.withdraw`, ids, amount, currency); repeating it on a withdrawn request answers it unchanged (a lost answer); the amount is available again at once. A first approval of a request that needs two leaves it UNDER_REVIEW. Notices (`TUTORING_PAYOUT_*`) are generic: never an amount,
   a number, a bank or a reference.
6. **Reports** (`MarketplaceReports`, finance; `tutoring-report` 120 and `tutoring-report-export` 20 an hour, fail closed; audited with the filters): counts from
   the `analytics` module's per-country daily aggregates (`analytics.MarketplaceFigures`), visible listings live from `tutors.TutorListingFigures`, money summed
   live in SQL per currency (family payments, commission net of `COMMISSION_REVERSAL`, earnings, balances at the range's end, payouts, refunds, the provider's
   cost from `classroom_usage` converted with `classroom.cost.fx.<CUR>` (null without a rate, never a constant), the processing estimate
   `tutoring.processing_cost_bps`, contribution = commission − provider cost − processing cost). Never a row about a person. At most 366 days.
7. Erasure (`TutoringDataSubject`): accounts erased, a REQUESTED or UNDER_REVIEW request rejected (`ACCOUNT_ERASED`, by the system), an APPROVED one left for
   finance (it may have been transferred), requests and the ledger kept (`LEGAL_RECORD`).
8. New endpoints need their case in `AuthorizationMatrixTest.payoutCases()`.

## Small gaps (`docs/as-built/MK-small-gaps.md`)

1. **Operations move a lesson** (`PlatformLessons.reschedule`, `POST /platform/tutoring/bookings/{id}/reschedule`, `platform.tutoring.manage`; body `startsAt`,
   `durationMinutes`, `reasonCode` from the closed list `RescheduleReason`). Only a **CONFIRMED** individual online lesson that has **not started** (its start is still ahead
   and **joining has not opened yet** (`now < start - classroom.join_opens_minutes`) and no room has a seat: 409 `tutoring.reschedule_started`; any other state 409 `tutoring.invalid_state`), moved **at most five times** (409 `tutoring.reschedule_limit`,
   `tutoring_bookings.reschedule_count` with a CHECK), to **the same length** (422 `tutoring.reschedule_length_differs`: no money changes, the price, the payment, the
   commission and the refund rules stay as they were) at a start the tutor's availability offers for the lesson's own ACTIVE service now (`LessonOffers.offersStart`: weekly
   windows, days off, notice, horizon; 422 `tutoring.slot_not_offered`; the same time 422 `tutoring.reschedule_same_time`). **Under the booking's row lock** the booking, the
   tutor's `tutor_time_blocks` row (widened by the lesson's own buffer) and the learner's `tutoring_learner_blocks` row are rewritten in one transaction (`BookingStore.reschedule`);
   whether the time is free is the exclusion constraints' answer, never a pre-check: a clash is 409 `tutoring.slot_taken` / `tutoring.learner_busy` and nothing moved. The
   holds of the tutor and the learner that ran out are expired first (as a new hold does), so an unswept hold does not block the move; a deadlock between two writers is 409 `tutoring.slot_taken`. The
   own-lesson rule is the cancel's (409 `tutoring.own_lesson`: the tutor, the booking adult and the payer). **No room is revoked:** a room is created at the first join, and the first
   join also starts the lesson, so a CONFIRMED lesson has none; a room is never reopened once revoked, so revoking would make the new time unjoinable; the join window follows
   the booking's own start on every join. A lesson somebody entered (a seat exists) is refused instead. **A join in flight** (it read the old start, made its seat, then takes the last step CONFIRMED to IN_PROGRESS in `BookingService.startLesson`) re-checks under the booking's lock that the start is still the one it began with; if not, the just-made room is revoked and the join answers 409 `tutoring.reschedule_started` (a window of milliseconds, because a move is refused from the moment joining opens; a revoked room is never reopened, so operations then cancel and refund such a lesson).
   **A move never shortens the family's free cancellation** (decision of the owner): `tutoring_bookings.free_cancel_until` is stored at payment (the start less `tutoring.cancel_free_hours`) and a move keeps the LATER of it and the recomputed value, so moving a lesson earlier leaves the family its original deadline and moving it later extends it; `capabilities.cancelFreeUntil` and the family's cancel read it (a lesson paid before the column reads as the start less the setting). Both sides get the generic `TUTORING_LESSON_RESCHEDULED` notice once
   per move (never the time, who or why); the reminders use the move count in their once-only key, so the new time is reminded again. The audit row
   `tutoring.booking.reschedule` has ids, the old and new instants, the length, the code and the count. Families and tutors cannot move a lesson themselves (the endpoint is
   operations' only; asking is a conversation or a cancel and a new booking); that is by design, not a gap.
2. **`areaName` on home requests** (`FamilyHomeRequest`, `TutorHomeRequest`): the family's area named in the language of the request (`Accept-Language`, else English, else the first
   name the area has by language code, else null), read through `HomeServiceOffers.areaNames` (public reference data of `administrative_areas`); `areaId` stays. No by-id area
   read was added: the views carry the name, and the pickers use the country's area list.
3. **Notification paths**: every `TUTORING_*` notification path is mapped on the phone (`lib/tutoring/notifications.ts`, `lib/groups`, `lib/home`) and on the web
   (`lib/notifications/deep-link.ts`); each client has a test that lists every type the seed (`R__50_notification_types.sql`) holds, so a new type needs its row there.

## Reviews and ratings (M50)

Ships off (`tutoring.reviews_enabled`, needs `platform.tutoring.manage`). Spec: `docs/Tutor_Marketplace.md` section 1 row 10, `docs/Spec_Review.md` D65, `docs/as-built/M50.md`.
The reviews live **here** (they hang off bookings and enrolments); the directory reads them only through the `tutors.TutorRatings` SPI (`ReviewDirectory`), so
`tutors` never depends on `tutoring`. Rules every change must keep:

1. **Who and when** (`LessonReviewService`): the verified booking adult (`booked_by`) of a `COMPLETED` booking, or of a `COMPLETED` group enrolment with at least
   one `COMPLETED` session the enrolment paid for (`seq <= sessions_paid`); never the tutor, never a student's or managed account (404 `tutoring.not_found`
   first); once per booking or enrolment (unique indexes; a withdrawn review still uses the place); inside `tutoring.review_window_days` from `completed_at`;
   `tutoring.reviews_enabled` of the booking's country (403 `tutoring.review_disabled`). Edit once (`edited_at`), not after a reply, not unless PUBLISHED;
   withdraw any time unless a case holds it (`moderation_case_id`: neither edit nor withdraw while it does, 409 `tutoring.review_locked`; a restore or a NO_ACTION/WARN_USER decision ends the hold), which removes the words and the reply.
2. **Labels, never names**: the author is `PARENT` (the adult booked for a learner) or `LEARNER` (the SELF learner) with a snapshot of the learner's curriculum
   level (a child the adult added; a school's own grade name is never copied, a linked child shows the age band only) or age band and of the subject, taken when written. A public answer carries **no id of the author, the booking or the child**; the age
   band is shown only when there is no grade. The words are `PlainText.clean`ed, at most 1,000 characters, shown as text.
3. **What is shown** (`ReviewDirectory`): nothing while the switch is off in the country; the rating (average to one decimal, count) and the reviews only when at
   least `tutoring.reviews_min_count` (floor 3) **different adults** have PUBLISHED reviews (a withdrawn or hidden review counts for nothing; **the count is that number of adults and the
   average is the mean of each adult's own mean**, `ReviewStore.figures`); "recently booked" counts the **different families** with a COMPLETED booking or enrolment (a held session whose
   share was not refunded) of the last 90 days from `tutoring.recently_booked_min` (floor 3). Cards and the profile
   get `rating` and `recentlyBooked` (absent, never zero); the profile's reviews are `GET /tutor-directory/tutors/{id}/reviews` (same audience and 404 as the profile).
   **The directory's order never reads any of it** (`TutorReviewsTest#aRatingNeverChangesTheOrderOfTheDirectory`).
4. **The tutor** reads their PUBLISHED reviews with the summary (`GET /tutoring/teaching/reviews`) **only while the reviews are public** (the same minimum; before it the list is empty, the count 0, a reply 404, no notice, no report, no export; the reviews appear together with one generic notice) and gives one public reply (`POST .../{id}/reply`, 409
   `tutoring.review_reply_exists`), which the author is told about generically. Notifications (`TUTORING_REVIEW_RECEIVED`, `TUTORING_REVIEW_REPLIED`) carry
   no rating, words or name; a take-down tells nobody.
5. **Moderation** (`ReviewModeration`, `TUTOR_REVIEW`): reportable by the tutor and by a verified adult of the tutor's country who can read the review now (listing live,
   directory on, minimum met); the author is the subject (409 `moderation.cannot_report_own` for them); platform queue; HIDE and REMOVE set `moderation_hidden_at`
   and move the review to `HIDDEN_BY_MODERATION`, the status that every list, the average, the count, the minimum and the tutor's page honour (read PUBLISHED only);
   the author still reads their own; RESTORE returns a HIDE; the original is never destroyed. The case-bound read shows the words, the reply and the labels.
6. **Governance** (`TutoringDataSubject`): export of the person's reviews (written, and received as a tutor, never who wrote them); erasure deletes the reviews the person
   wrote or received (an open case about a review blocks the author's erasure first).
7. The views of a booking and an enrolment carry `review` (`ReviewState`: `canReview`, `reviewUntil`, the author's own review with `canEdit`/`canWithdraw`), absent while
   reviews are off. New endpoints need cases in `AuthorizationMatrixTest.reviewCases()`; the words never reach an audit row, an event, a notification or a log
   (`TutorReviewNoTextLeakTest`).

## Not here

Saved tutors, the services of a tutor, the price floor, the slots and discovery are in `tutors` (the list returns directory cards, so it lives with the directory); see its
README. The classroom is the `classroom` module.
