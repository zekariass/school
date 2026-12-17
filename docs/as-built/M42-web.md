**As built: M42-web, question banks and secure online exams on the web (8 Dec 2026, web only; branch `m42-web/exams`).** The web screens on top of the merged exam backend: teachers keep question banks, compose a quiz from them, schedule and run an exam sitting; students take an exam in the browser. One small backend addition (an optional `attemptId` on the exam requests, below); no migration or dependency change. Everything stays **off** with the existing `grading` and `exams` features. **No run against a live API and no browser run was done.**

**Not in this slice:** platform question banks in the platform console (writing them), objective tags on bank questions, guardian views, exam notifications and calendar entries.

## API addition

`start`, `answers`, `submit` and `signals` of the student's exam door take an optional `attemptId` (`ExamSession.attemptId`). When it is sent and is not the caller's attempt at that sitting, the answer is 409 `exam.attempt_changed` and nothing is written (grading README rule 25; `ExamSittingTest`). The web sends it on every write, and on the start of a take-back (not on a start from the introduction).

## Teachers

| Where | What | What turns it on |
|---|---|---|
| `/s/{slug}/question-banks` (menu item "Question banks") | banks list, new bank, copy of a platform bank, one bank: questions (filters by status and difficulty), add, edit, approve (one or the ticked drafts at the versions listed), retire, CSV import (file or pasted text, problems by line), settings, archive | teachers and `school.exams.manage`, and only where `GET .../question-banks` answers 200; buttons follow `canContribute`, `canManage`, `platform`, `status`, `canEdit`, `canApprove` |
| quiz page (class, Grades, Quizzes), draft quiz | "Add from question bank": pick approved questions or draw at random (count, difficulty, type, language) | the bank list answered; disabled while the editor has unsaved questions |
| quiz page, draft quiz | "Run as a secure online exam": window and duration in the school's zone, pages, release, devices, shuffles, grace, allowed networks | `GET .../sitting` answered (404 `exam.sitting_not_found`) and the quiz may be given |
| quiz page, scheduled quiz | the sitting: facts, change and cancel (before it opens), access code (shown once), extra time with a reason code, where every student stands with signal counts, one attempt's timeline, answers waiting for marking | the sitting's `canManage` and `state`; close early and release answers stay the quiz's buttons and are hidden from those who may not manage the sitting |

The live list is asked every 15 s while the exam is open (every minute before it opens, doubled with the data saver). The sitting, compose and grading screens are loaded lazily. The settings page has a label for `quizzes.bank.review_required`.

## Students

Routes `/exams` and `/exams/{schoolId}/{sittingId}` (ids only, fixed title "Exams"). The "Exams" pill appears only after a one-item `GET /exams` answered with an exam. The page of one exam has no site header, so nothing but its own buttons leads away.

- **Logic** is `lib/exams/student` without React: `SequencedAutosave`, `ExamRun` (paper, clock, take-over, hand in, signals), `SignalOutbox`, the device key. The components draw `ExamRun`'s state.
- **One run per exam:** a running attempt is held outside the screens (`live.ts`), one per account and sitting in the tab. A screen that returns to the exam, the same one or a new one, takes up that run with its answers; the run is let go when the attempt ends or the student leaves.
- **Start:** from the card's `canStart` and `attempt`; asks first; the access code is component state and goes in the body only; a 429 disables the button for `Retry-After`; no definitive answer is reported as "could not confirm".
- **Paper:** one API page at a time, read once; what was typed here wins over what the school sent.
- **Saving:** one request at a time, a growing sequence, an unchanged retry with the same number, queued in memory only. Typing is saved after a pause, at least every 10 s, and at once in the last 5 s. Near the end a pending backoff or `Retry-After` is cut so that a retry goes out at least 2 s before the deadline, with at least half a second between retries (every 2 s once the time is over, in case the exam allows a grace); a save that hangs is given up 2 s before the deadline (never sooner than 2 s after it was sent). A `replayed` answer is never "saved": the school's answers of the affected pages are read first, an answer changed on the school's side is left alone (and shown), the rest goes under the next number, at most three times in a row.- **Take-over:** `exam.device_changed` locks the inputs and keeps the typed answers; "Continue here" starts again, reads the pages holding unsent answers and sends only those the school has not changed since.
- **Clock:** the server's `serverTime` and `deadlineAt` on the monotonic clock; the estimate of the server's time only moves forward, and the deadline is the one told last; read again on return to the page and on reconnection. At zero what waits is sent and the page is read every 3 s until the API says the attempt is over. A hand in without a definitive answer is asked again before "time is over" is ever said.
- **Signals:** focus (window blur, tab hidden) and connection changes, with the server's estimated time; shown to nobody in the student screens beyond the sentence in the introduction.
- **Leaving:** the leave button asks first. While a run holds unsent answers, closing or reloading the tab asks (the browser's dialog), whether or not a screen shows the exam. A move inside the app (the browser's back button) keeps the run: what waits is sent at once and retried while the exam lasts, and returning to the exam continues it. Sign-out first sends what waits (at most 5 s); if something still cannot be sent, the app asks before the session is ended, and the runs are given up only then. A hidden run more than 60 s (the longest grace) past its deadline is dropped, so it no longer asks on close.
- **Signed out (401):** the answers stay in memory, the screen says so and offers sign-in in a new tab, and the same requests are tried again slowly (from 5 s up to 30 s, cut near the deadline as above; at once when the student returns to the tab). Signals wait the same way.
- **Somebody else signed in:** `exam.attempt_changed`, `exam.attempt_not_found` for a page, or a page or answer of another `attemptId` ends the run: nothing more is sent, nothing of that answer is shown, the device key is dropped and the screen asks to sign in again (a full page load).
- **Starting:** before a start or continue from the introduction, `GET /me` is asked afresh; if it is not the user the page was built for (or nobody), nothing is started and the page is loaded again.
- **After:** results and answers links only from the quiz engine's card flags.

## Secrecy and storage

- Solutions are on staff screens only. A single bank question, extra time and a timeline are read with `gcTime: 0`; mutations have `gcTime: 0`; the access code goes from the response straight into component state.
- The student side imports nothing of the staff side. The paper, the answers and the access code are never a query, storage, a URL, a title or a log. The `exams` query root holds the exam list only.
- **Device key** (a decision, please check): held in memory. The key of an attempt that is running, or was left and has not ended, is written to `sessionStorage` only when the page goes away, and taken out again as soon as the exam's page opens. So a reload resumes without counting as a new device, while a second or duplicated tab gets its own key and is a take-over. The key is deleted when the attempt ends, and sign-out removes every key from memory and from the tab. Nothing else is ever stored.
- `components/exams/privacy.test.ts` scans the sources for these rules.

## Decisions (added by the implementer)

1. The question-bank menu item needs the API's own answer (no capability endpoint exists).
2. "Schedule exam" is offered to whoever may give the quiz; the API refuses those who may not manage a sitting and its sentence is shown.
3. The exam's runner is its own page, without the site header.

## API gaps found (no backend change)

1. No capability read for exams or question banks: the menu probes the bank list, the student pill probes the exam list, and the quiz page probes the sitting.
2. Whether the caller may schedule a sitting is known only after trying (there is `canManage` only once it exists).
3. The question list has no `canApprove` or `canEdit`, so bulk approval is offered by the bank's `canContribute` and the API may refuse (for example the author under review).
4. The live status has no total per page and no `canManage`; the accommodation list gives no flag for "may remove" (refused with `exam.accommodation_in_use`).
5. A bank's subject and grade cannot be changed after creation.
6. The compose answer says how many were added and skipped, not which.

## Verification

`lint`, `typecheck` and `test` of `school-web` and `@school/i18n` (turbo, filtered); targeted backend tests of the exam classes, messages, the OpenAPI export and the authorization matrix. Unit tests: `lib/exams/student/{autosave,run,device-key,sign-out,start}.test.ts`, `lib/exams/staff/staff.test.ts`, server renders in both languages (`components/exams/exams.test.tsx`), the source canary. `npm run build`, the CSP shell check and the payload budget were **not** run.

**Not checked in a browser:** the whole flow against a seeded school; timers in a background tab and after sleep; a second tab and a duplicated tab (the device-key handover relies on `pagehide`); the back button during an exam; keyboard only and a screen reader; 390 px and 1440 px, both themes and languages; an exam with a network allowlist through the web server (needs the forwarded client address).

## Follow-ups

1. The browser pass above, then `npm run build` and `npm run sizes -- --check`.
2. Native review of the new Amharic texts.
3. Exam notifications and calendar entries; platform-bank authoring in the console; objective tags.

## Conventions for `CLAUDE.md` (proposed)

*Question banks and exams on the web (`components/exams`, `lib/exams`, M42-web):* staff and student folders never import each other's way round (the student side never imports `staff`); anything with a solution, extra time or signals is read with `gcTime: 0`; the access code is component state only, with no `Idempotency-Key`; the paper and answers live in `ExamRun`, never in a query, storage, URL, title or log; the only browser storage is the device key handover in `lib/exams/student/device-keys.ts`; a replayed save is never "saved" and nothing is sent over an answer that was not looked at; the server's clock decides.
