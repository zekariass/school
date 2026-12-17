**As built: U-13 year-end rollover, web screens (15 December 2026, web only; branch `u13-web/rollover`).** Follow-up 1 of [U-13](U-13.md): the
rollover wizard and printing the sign-in codes of several classes at once. No backend, API, migration or generated-client change.
**Not in this slice:** the change-password screen (follow-up 2, web and phone) and switching `school.auth.password.enforce-must-change`
on; a mobile rollover (none planned: it is an administrator's task on the web).

- **Where:** a fourth tab "Next school year" on the academic page `/s/{slug}/academic` (`components/school/rollover-tab.tsx`), shown to
  holders of `school.academic.manage` like the rest of the page (the API checks every call again). Pure rules in `lib/school/rollover.ts`
  (tested in `rollover.test.ts`), a render test with a seeded cache in `rollover-tab.test.tsx`.
- **Step 1, choose the years:** from (the current year until changed) and to (any other year), and "give each new class the old class's
  lead teacher" (`copyLeadTeacher`, off by default). Fewer than two years: a notice that sends the administrator to "Years & periods".
- **Step 2, check the plan** (`POST .../rollovers/preview`): totals as `StatTile`s (move up, repeat, graduate, new classes, existing
  classes used, students left out), the conflicts grouped by code with a count, and every old homeroom class (planned ones first, by name
  with numbers in order). Opening a class shows its roster (names from `GET .../classes/{id}/students`: the plan carries ids only) with
  where each student goes, a "repeats the grade" box per student (`heldBackStudentIds`), "leave this class out" (`skip`), the new class's
  name (blank = the API's default) and "move up to" another grade (blank = the next grade). Unknown codes from a newer API show a generic
  sentence (`OTHER`).
- **Stale plans:** every change makes the shown plan stale (the request's fingerprint differs from the previewed one); the screen says so,
  offers "Update the plan" and disables "Move students" until the plan is fresh. The preview's `Idempotency-Key` follows
  `createAttemptTracker`: kept only while the SAME request is retried after a lost answer or a 5xx, renewed for any change.
- **Step 3, carry it out** (`POST .../rollovers/{jobId}/commit`): a `ConfirmDialog` with the totals; on success a result card with what
  was done and the next steps (teachers, codes, making the new year current, which the rollover does not do). Refusals:
  `rollover.plan_changed`, `rollover.cancelled` (a newer preview replaced it) and `rollover.not_found` each say "update the plan"; any
  other failure shows the API's `problem.detail` and points to "Earlier moves".
- **Earlier moves** (`GET .../rollovers`): finished and stopped jobs (previews and previews a newer one replaced are not listed: they moved nobody) with the date and counts; a job that
  stopped half way (`COMMITTING`) has "Continue", which commits it again (the API resumes it).
- **Printing several classes' codes:** "Print sign-in codes for the new classes" on the result card opens `BulkCodesDialog`: the new year's
  ACTIVE homeroom classes with students (all chosen, at most 40 like the API), the code kind and the lifetime, then
  `POST .../login-codes/bulk`. Like the per-class issue it sends **no `Idempotency-Key`**, keeps the answer in a `gcTime: 0` mutation only
  until it is handed to `IssuedCodesProvider` (new `sheets`/`putMany`/`clearMany`, dropped on `pagehide` like the others), and opens
  `/s/{slug}/classes/login-codes/print` (`BulkPrintView` in `print-sheet.tsx`: each class's cards on their own A4 pages, eight per page,
  the same cut-out card as the single sheet, which is now exported). The codes are never in a URL, storage or a query key.
- **Messages:** `school.academic.tabs.rollover`, `school.academic.rollover.*`, `school.codes.bulk.*`, `school.print.bulk.*` (English and
  an **Amharic draft that needs native-speaker review**, U-09).
- **Checks:** the rollover and code-sheet unit tests, the render test, lint, the web typecheck, the full web suite and the catalog tests.
- **Not done / follow-ups:**
  1. Browser pass (Playwright, 1440 px, English, demo school as its administrator): the tab, a preview to a new planned year, opening a
     class, marking a student as repeating (the plan turns stale, "Move students" is disabled), updating the plan (the student repeats in a
     new 5A). **Not walked:** the commit, a resumed commit, printing (they change the demo's data), 390 px, the dark theme, Amharic.
  2. The change-password screen on web and phone when `/me.mustChangePassword`, then the owner decides to switch enforcement on.
  3. The bulk print is reached only from a finished rollover; a "print several classes" action on the classes list would reuse
     `BulkCodesDialog` with any year.
  4. A large school's commit is synchronous (U-13 follow-up 3): the button shows the request as pending until the API answers.
