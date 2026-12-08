**As built: M42-mobile, a student takes a secure online exam on the phone (8 Dec 2026, mobile only; track T7 lane 3, branch `m42-mobile/exams`).** The phone half of M42 on top of the merged exam backend and the phone quiz screens (#176): a student sees the exams of their classes, starts one with the access code and a device key, answers it one page at a time with autosave, watches the server's clock, hands it in, and reads the released review where the quiz engine allows it. No backend, API, migration, dependency or native change. Everything stays **off**: the home card appears only when the exam list of one of the student's schools answered with an exam. **No simulator or device run was done**; verification is below.

**Not in this slice:** anything on the teacher's side (sitting settings, access codes, extra time, the signal timeline, grading queue: web), a guardian's view, question media (the API has none yet), notifications and calendar entries for an exam (M42 follow-up 2).

## Screens and entry points

Routes live under `app/exams`, ids only (`schoolId`, `sittingId`), fixed titles.

| Route | What | Entry point, and what turns it on |
|---|---|---|
| `/exams/mine` | the student's exams, per school (chips when there are several) | student home card "Exams" (`MyExamsEntry`), shown only after `GET /exams?limit=1` of a school answered with an exam (exams off, none scheduled, 403 or 404: no card) |
| `/exams/sitting/{sittingId}?schoolId=` | introduction, the paper, the closing note | the cards of the list |

The sitting screen is one state machine (`components/exams/exam-screen.tsx`): **intro** (card facts, what to know, the access code, start), **running** (`exam-runner.tsx`, the header is hidden and the screen has its own calm bar: leave button, "Page n of N" with one segment per page, a time chip), **ended** (handed in or time over, no confetti, no score). The exam card comes from the list (`useExamCards`, looked up by `sittingId`, further pages fetched until found).

## What each part follows

- **Starting:** buttons follow the card's `canStart` and `attempt` (`examActions`). Starting asks first (the time begins), then makes or finds the device key and calls `POST .../start` with `{ deviceKey, accessCode? }`; a continue of a running attempt on the same phone sends no code. The API's own sentence is shown for every refusal (not open yet, closed, network not allowed, wrong code, attempt closed). A 429 on the code disables the button for the `Retry-After` and shows the API's sentence.
- **Device key** (`lib/exams/device-key.ts`, bound in `device-keys.ts`): 32 random bytes as 64 hex characters (the API's shape), generated once per sitting, kept in `expo-secure-store` under `school.exam.<sittingId>` (`WHEN_UNLOCKED_THIS_DEVICE_ONLY`, never synced), deleted when the attempt ends: on a hand in, on the API's "attempt closed", and by the list for any exam whose card says the attempt is over. It travels only in request bodies.
- **The paper:** one page at a time from `POST .../paper` (`pageCount`, `questionsPerPage` from the session). Pages and drafts are the runner's state; a page already read is not asked again; what the student typed on the phone wins over what the school sent. Questions are drawn by the quiz screens' `QuestionInput` (shared, unchanged); answer helpers, the countdown (`clock.ts`) and the keyboard rules are the quiz ones.
- **Autosave** (`lib/exams/autosave.ts`, `SequencedAutosave`): one request at a time, a pause after the last change, a **sequence** that starts above the session's `lastSequence` and grows with each new request. A request without a definitive answer is sent again **unchanged with the same sequence** (the API applies a sequence once, so a retry of a request that had arrived is harmless) and newer answers wait for the next number. A `replayed` answer whose `lastSequence` is above ours means nothing was written: the same answers go again above it. Offline, answers wait in memory and go when the connection returns (and when the app returns to the front, at five seconds left, and on hand in); they are never written to disk and are lost only if the app is closed first, which the offline strip says. `closed` ends the saving; `exam.device_changed` stops it without losing anything; a refusal (for example the network) keeps the answers and offers "Try saving again".
- **The clock:** `serverTime` and `deadlineAt` of the last answer (session, page, save) plus the monotonic clock. The monotonic clock may stand still while the phone sleeps, so a return to the front and a reconnection read the server's time afresh with a page read. When time is up the runner sends what waits, then asks the API with a page read every three seconds (it ends the attempt there and answers 409) and shows the closing note; it does not send a submit after the deadline. A screen reader hears the minute, not every second.
- **Hand in:** asks first (names the unanswered count), flushes first (offers "hand in what was saved" when it cannot), `POST .../submit`; idempotent.
- **Signals:** `FOCUS_LOST`/`FOCUS_RETURNED` from the app leaving and returning to the front, `OFFLINE`/`RECONNECTED` from the connection, reported in batches of at most 50 with the server's estimated time as `clientTime` (the phone's date is never read), kept in memory, retried quietly, dropped when the attempt is over. They change nothing on the screen and are never judged; the introduction tells the student that the teacher can see them.
- **Another device:** a card on the paper says so in the API's sentence, locks the inputs, keeps the typed answers in memory and offers "Continue on this phone" (a new start with this phone's key, with the access code when the exam has one); the pages are read again (what the other device answered shows, what was not sent from here stays) and saving resumes from the sequence the API reports.
- **Leaving:** the back button, the close button and the swipe ask first (the clock keeps running, unsent answers are lost); the paper is dropped with the screen. Coming back is "Continue" (a start that resumes).
- **Review and results:** nothing of the answers is asked by the exam code. A finished exam shows "See my results" and "See the answers" only when the quiz engine's own quiz card for the exam's quiz says `resultsPublished` / `reviewAvailable` (the exam's quiz appears in the student's quiz list only once its marks are published); the buttons open the existing `/grading/results` and `/quizzes/review/{quizId}` screens (one read per visit, `gcTime` 0). Only the first page of the quiz list is read for this (low data); an older exam is found in the quizzes list.
- **Calm:** no sounds, haptics, confetti, scores or streaks; the screen stays awake while the exam runs (`expo-keep-awake`); colours only from the theme (the time chip turns destructive in the last minute).

## Data rules

Query root `exams` (the list of exams and the one-item probe: titles, times, flags, no question), `gcTime` three minutes, `networkMode: 'online'`, wired into `lib/query/persistence.ts` and tested (`keys.test.ts`). **The paper, the answers, the access code and the device key in use are never a query**: they are state of the exam screen (dropped when it closes) and the key sits in secure storage only. `lib/exams/privacy.test.ts` scans the sources for: only the six student endpoints, no class-level path, no solution field names, no review call, no storage module but secure storage (and only in `device-keys.ts`), key deletion calls, no key or code in a path, query or route, no query or mutation around the paper calls, no logs, no phone date, ids-only route params, no `Idempotency-Key`, plain text, no sound or reward modules.

## Catalog

`mobile.exams.*` (plural-free) in English and Amharic; the screens also read `family.quizzes.*` and `mobile.quizzes.*` for the shared wording. `catalog.test.ts` checks every key in both languages, unused keys, matching placeholders and no ICU plural. The Amharic is a draft and needs a native speaker.

## Decisions (added by the implementer)

1. The device key is **not** deleted at sign-out: it identifies the phone for the sitting, not the person, and deleting it would make a student who signs out and in again during an exam look like a new device.
2. The home card needs at least one exam in the list (no capability endpoint exists for exams), so a student with no exam sees no card.
3. Signals use the server's estimated time instead of the phone's date.
4. "Time is up" probes with a page read, not a submit (see above).

## Verification

`npm run lint`, `npm run typecheck` and `npm run test` of `school-mobile`, the same three of `@school/i18n`, and `npx expo export --platform ios` (the JavaScript bundle builds). No run against a live API. No dependency changed. Component behaviour (screens, the runner's timers and effects, `usePreventRemove`, `AppState`, secure storage) is **not** covered by tests: vitest here runs pure TypeScript only.

**Not checked on a simulator or a device:** the whole flow against a seeded school with exams on (list, start with and without a code, a resume after killing the app, a second phone taking the attempt over); both languages; large font sizes and a screen reader (the minute announcements, the progress bar, the radio and checkbox rows); the keyboard over a text question; an exam with a network allowlist from a phone on mobile data; airplane mode in the middle of an exam and the flush on reconnect; the app sent to the background and the phone asleep (the signals, the clock after wake); the swipe-back gesture and the Android back button while the header is hidden; secure storage on a real keychain and keystore (write, read after a restart, delete); the data saver (nothing polls and no image is loaded here, so no rule applies, but it was not exercised); the review and results buttons after marks are published.

## Not done / follow-ups

1. The simulator and device pass above, on the preview school with `exams` switched on.
2. A guardian's view of exams, if wanted (a product decision).
3. Exam notifications and calendar entries (M42 follow-up 2), then deep links into `/exams/sitting/...`.
4. Native review of the new Amharic texts.

## Conventions for `CLAUDE.md` (proposed)

*Online exams on the phone (M42-mobile, `lib/exams`, `components/exams`, `app/exams`):* the entry point appears only after a one-item read of `GET /exams` answered with an exam. Root `exams` is memory only (`lib/query/persistence.ts`) and holds the list only; **the paper, the answers, the access code and the device key in use are state of the exam screen, never a query, a route, a log or a notification**. The device key is generated once per sitting, kept only in `expo-secure-store` (`school.exam.<sittingId>`) and deleted when the attempt ends. Answers are saved only to the API through `SequencedAutosave` (a growing sequence, an unchanged retry with the same number, nothing on disk); the countdown is the server's `serverTime` and `deadlineAt` on the monotonic clock and the phone's date is never read; signals are reported and never judged. The exam code asks no review and no solution; results and answers are the quiz engine's, offered only from the quiz card's flags. No `Idempotency-Key` on any exam call; routes carry ids only.
