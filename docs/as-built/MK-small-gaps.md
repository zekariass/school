# MK: the small gaps of the tutor marketplace (as built, 12 December 2026)

Branch `mk/small-gaps`, one slice (backend, web, phone). Closes item 7 of `docs/Agent_Handover.md` 4.2 except real payment-fee data and the shared i18n catalog per
route (not touched). Migration `V67_01__small_gaps.sql` (provisional number: renumber in merge order). Ships on: nothing here is a switch; it extends screens and an
operations endpoint behind existing permissions. Rules: `BE/tutoring/README.md` ("Small gaps"), threat rows T-520 to T-522, Runbook 20 item 7.

## What was built

1. **Notification deep links.** Every `TUTORING_*` type the seed holds (32 with the new one) now opens a screen. Paths the backend sends: the family's
   `/tutoring/bookings/{id}`, the tutor's `/tutoring/lessons/{id}`, `/tutoring/wallet[/payouts/{id}]`, the group and home paths as before.
   - Phone: new pure `lib/tutoring/notifications.ts` (`lessonNotificationRoute`) wired into `lib/notifications/routes.ts`: the family's path opens
     `/tutor-directory/lesson/{id}`; the tutor's lesson path opens the **Lessons list** (`/tutor-services/lessons`; the tutor has no page for one lesson, the list has Join and
     Cancel) and every wallet or payout path opens the **Wallet** (`/tutor-services/wallet`). A UUID is checked and only the family's lesson id reaches a route.
     `GROUP_NOTIFICATION_TYPES` gained `_SESSION_DISPUTED` and `_DISPUTE_DECIDED`.
   - Web: `lib/notifications/deep-link.ts` maps `/tutoring/bookings/{id}` to the family's `/tutoring/lessons/{id}` (the old fall-through sent the family to a 404),
     the tutor's lesson path to `/tutor/lessons` and the wallet paths to the new `/tutor/wallet` page (the tutor hub on its Wallet tab).
   - Tests listing **every** `TUTORING_%` type with the path(s) sent and the target, each read from `R__50_notification_types.sql` so a new type fails until it has a row:
     `apps/mobile/src/lib/tutoring/notifications.test.ts`, `apps/web/lib/notifications/tutoring-deep-links.test.ts`.
   - Reviews: no review notification type or screen exists yet (M50 is not built); nothing to map.
2. **Receipt share on the phone.** `lib/tutoring/receipt-share.ts` (`receiptShareText`, pure) builds a plain-text receipt of the receipt number, the reference, the tutor's public
   display name, the date, the amount and the currency code, and **nothing else** (each line is chosen by name; no learner, provider reference, status or refund).
   `components/lessons/share-receipt-button.tsx` hands it to React Native's own `Share` (no native package). The lesson receipt got the button. **The phone had no group
   receipt at all** (the API's `GET /tutoring/group-enrolments/{id}/receipt` was only wired on the web's types), so a small one was built: `GroupReceiptView`, route
   `/tutor-directory/group-receipt/[enrolmentId]`, a "Receipt" button on a paid enrolment (`hasGroupReceipt`), the `GRP-` reference (`groupReferenceOf`) and
   `mobile.groups.receipt.*` (en and am, plural-free). The "none" state (404 `tutoring.receipt_not_found`) is said as such, anybody else's is "nothing here".
3. **`areaName` on home requests.** `FamilyHomeRequest` and `TutorHomeRequest` carry `areaName` (the family's area in the language of the request, `Accept-Language`, else English,
   else the first name by language code, else null) read through the new `HomeServiceOffers.areaNames` port method (public reference data; `AreaNames` picks). The tutor's screens
   (web `tutor-request-detail.tsx`, phone `tutor-request-detail.tsx`) show it instead of "inside an area you cover" (kept only when the API sent none) and no longer read the
   tutor's own places to guess. The family's screens never showed the area, so nothing changed there. **No by-id area read was added**: no client needs one now.
4. **Ops reschedule** (`POST /api/v1/platform/tutoring/bookings/{id}/reschedule`, `platform.tutoring.manage`): see the README. Console: **Move the lesson** on the booking
   detail (`RescheduleDialog`: the new start picked on the display place's clock, the lesson's own length shown and sent, a reason from the closed list; the API's refusal inline),
   "moved N times" beside the time. `reschedule_count` (0 to 5) on `tutoring_bookings`; new notice type `TUTORING_LESSON_RESCHEDULED` (rows in `R__50`, keys in both bundles);
   error keys `error.tutoring.reschedule_*` (en, am). Matrix case "POST reschedule a platform tutoring booking" (operations 422 because the matrix's booking has no service,
   everybody else 403). Families and tutors cannot reschedule (out of scope, documented).
5. **Console tidy.** The separate `tutoringGroups` navigation entry (and its section id, icon, tone and `console.nav`/`console.overview` texts) is gone: **Marketplace > Classes** is
   the one entry. Its Group classes tab got a link to the full list of weekly times (`/platform/tutoring/groups`, still a page, with the detail pages of times and enrolments and a
   back link to Marketplace); those pages now use the marketplace icon and title. `permissions.test.ts` updated.
6. **The flake** (`TranscriptApiTest.aTranscriptTakesTwoPeopleAndPrintsTheRankEvenWhenScreensHideIt`). Cause (measured with 3,000 to 8,000 random links, a scratch probe not kept):
   the verification link carries a random token; the page is rasterised at 150 dpi with anti-aliasing and the code is 72 pt wide in 33 modules, so a module is 4.55 pixels,
   and about one token in a thousand is **found** by ZXing's detector but read with a checksum or format error (the exception of the CI failure; the text under the code and the
   crop were ruled out: 3 in 3,000 with the words where they are, 5 in 3,000 with them lowered). At 165 and 198 dpi (multiples of 33: whole-pixel modules) 0 in 8,000. Fix: the
   test support renders at 198 dpi (then 165 and 264 only if a read ends in a reader error) and `QrReader` (test class) reads the same pixels with other binarizers and scales
   before giving up; a page with no code is still `null`, and nothing is accepted that does not pass the code's own error correction (the token must still match the pattern and
   the public check must still answer VALID). New `QrReaderTest` (300 random tokens at 198 dpi, no code is null). The product's PDF is unchanged.

## Review fixes (PR #268)

- **Join against move.** A move is refused from the moment joining opens (`now >= start - classroom.join_opens_minutes`: 409 `tutoring.reschedule_started`); a join takes its last step in `BookingService.startLesson`, which re-checks under the booking's lock that the start is the one the join began with and otherwise revokes the room it just made and answers 409. Consequence to know: a revoked room is never reopened, so such a lesson (a window of milliseconds) needs operations to cancel and refund it. Test: a move, then a join that began at the old start.
- **Free cancellation never shortens (owner's decision).** `free_cancel_until` is stored when the lesson is paid and a move keeps the later of it and the recomputed value; moving a lesson earlier keeps the original deadline, moving it later extends it. No backfill was written: a row without the value reads as the start less `tutoring.cancel_free_hours`, which is what a backfill would store. Tests for both directions.
- Operations' move expires the tutor's and the learner's ran-out holds first (test), a deadlock (40P01) is 409 `slot_taken` in the move and the hold, the reminder job re-checks its time window under the lock, `areaName` is read once per page (`HomeServiceOffers.areaNames` takes many ids), V67's CHECK is added `NOT VALID` then validated.

## Decisions to confirm

- **No room is revoked on a move.** A room exists only after the first join, which also starts the lesson (CONFIRMED to IN_PROGRESS), and a revoked room can never be reopened (unique
  per owner), so revoking would make the new time unjoinable. A CONFIRMED lesson with a seat in a room is refused instead (409 `tutoring.reschedule_started`).
- The tutor's lesson notification opens the **Lessons list** on both clients (no page of one lesson for a tutor); wallet and payout notices open the **Wallet**.
- A move never shortens the family's free cancellation (see Review fixes).
- Same length only, at most five moves, only the lesson's own ACTIVE service (a paused service's lesson cannot be moved: 422 `tutoring.slot_not_offered`), the tutor's minimum
  notice applies to the new start.
- A group receipt screen was added to the phone (it did not exist); no print, only Share.
- The Marketplace > Classes entry is the one in the navigation; the old list page stays reachable from it.
- The family's home-request screens do not show the area (they never did): add a line if wanted.

## Not done / follow-ups

- Real payment-fee data and the shared i18n catalog per route (item 7 of the handover) are untouched.
- Phone and web screens were not run on a simulator or in a browser: no 390 pt or 1440 px look, no Amharic layout (the new texts are first drafts and need native review: the
  receipt, the move dialog and the new notice).
- A reviews notification (M50) has no type yet.

## Conventions (for CLAUDE.md, folded by the coordinator)

- Backend: operations' changes to a paid lesson's time go through `PlatformLessons.reschedule` only (booking, tutor block and learner block under the booking's lock, the database
  decides a clash); a new `TUTORING_*` notice needs its row in `R__50`, its keys, and a row in both clients' target tests.
- Web and phone: a `TUTORING_*` path is mapped in `deep-link.ts` / `lib/notifications/routes.ts` with the id checked as a UUID and nothing else copied; the shared-receipt text is
  built only by `receiptShareText`.
