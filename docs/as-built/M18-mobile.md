**As built: M18-mobile grading and quizzes on the phone (3 Dec 2026, mobile only; track T1, branch `m18-mobile/grading`).** The phone half of M18a, M18b and the family part of M40 on top of the merged backends: (1) students and guardians read published results, period grades and period results; (2) a student sees, takes and reviews a quiz; (3) a teacher reads a class's assessments, enters and corrects marks and publishes an assessment. No backend, API, migration, dependency or native change. Everything stays **off**: no card or tile appears until the API said grading is there for the person. **No simulator or device run was done**; verification is below.

**Not in this slice:** creating, changing, deleting or taking back assessments; period grades, assessment plans, marklists, amendments and the class results (web); schemes and rubrics; objective tags; everything of the teacher's side of quizzes (authoring, opening, marking answers, sending scores to the gradebook); a guardian's quiz screens (the API lets a guardian read published quizzes and the released review).

## Screens and entry points

Two stacks above the tabs, no new tab, fixed header titles, ids only in routes.

| Route | Who | Entry point, and what turns it on |
|---|---|---|
| `/grading/results[?studentId=&schoolId=]` | a student (own), a guardian (one child, chips) | student home card: `GET .../grading/capabilities` of a school of theirs says `enabled` and `student`; guardian child page tile: the link allows academics and a school of the child says `enabled` and `guardian`; notification path `/grades` (`RESULTS_PUBLISHED`, `RESULT_AMENDED`), with `data.schoolId` when present |
| `/quizzes/mine`, `/quizzes/attempt/{attemptId}?schoolId=&quizId=`, `/quizzes/review/{quizId}?schoolId=` | a student | student home card, same capability answer as results |
| `/grading/class/{classId}?schoolId=`, `/grading/assessment/{assessmentId}?schoolId=&classId=` | whoever the API lets grade the class | a "Marks" tile on the class page, only after a one-item `GET .../classes/{c}/assessments` answered (grading off, an assistant or another class answer 403 or 404: no tile) |

## What each screen follows

- **Results:** exactly the three family reads, in the API's order. Grouping by subject is layout only (a test checks nothing is dropped). An average, total, rank or group size appears only when sent. A later 403 or 404 on any of the three removes what was shown (access that ended); a lost connection keeps what the open screen already loaded.
- **Quizzes:** card buttons come from `canStart`, `inProgressAttemptId`, `reviewAvailable`, `resultsPublished`. Starting asks first and keeps one `clientOpId` while the same start is retried. The eight question types use native-feeling controls (radio and checkbox rows, text fields with suggestions and autofill off, a picker sheet per left item of a matching question, up and down buttons for ordering).
- **Saving answers:** to the API only, after a short pause, one request at a time, the same `clientOpId` while a request is retried, `Retry-After` honoured; sent again when the app leaves the front and when the phone is back online. Nothing is queued on the phone: offline, the screen says that answers are not saved and asks before it is left. The countdown is the server's `serverTime` and `deadlineAt` plus the monotonic clock (the phone's date is never read); the attempt is read again when the app returns to the front, and polled once time is up until the API has ended it (half as often with the data saver).
- **Review:** the one released read, asked only on its own screen, once per visit (the API records each), `gcTime: 0`, never refetched on focus or reconnect. The phone calls no teacher-side quiz endpoint.
- **Marks:** the roster in the API's order; `canWrite` alone makes a row editable and offers "Publish results", except for an assessment of an assessment plan (published with its marklist, which the API enforces). One student per write, with `expectedVersion`; SAVED and UNCHANGED close the sheet, CONFLICT offers "Keep theirs" or "Use mine", REJECTED shows the sentence for the code. "Save and go to the next student" walks the roster. Rubric assessments take levels, never a typed score; the notes already on the criteria are sent back unchanged; where the rubric cannot be read the stored levels are kept and a new score is not offered. Saving and publishing need a connection (nothing is queued).

## Data rules

Marks, grades, ranks, comments, names, papers, answers and reviews are memory only: query roots `grading` (`gcTime` three minutes) and `quizzes` (lists three minutes, the paper and the review dropped with their screens), both wired into `lib/query/persistence.ts` and tested, `networkMode: 'online'`, no mutations in the cache. Typed answers and marks live in component state. `lib/grading/privacy.test.ts` and `lib/quizzes/privacy.test.ts` scan for storage, files, logs, non-id route params, links in teachers' or children's text, `Idempotency-Key`, teacher-side quiz paths and released fields outside the review.

## One change to a shared component

`components/ui/sheet.tsx` has a new opt-in `avoidKeyboard` (iOS moves the sheet above the keyboard); other sheets are unchanged.

## Catalog

`mobile.grading.*` and `mobile.quizzes.*` (plural-free) in English and Amharic. The screens also read `family.grading.*`, `family.quizzes.*` and parts of `school.grading.*` (types, statuses, the mark and publish wording) that the web uses: keep those plural-free (the two `catalog.test.ts` files fail on an ICU plural in any key the phone reads). The Amharic is a draft and needs a native speaker.

## Decisions (added by the implementer)

1. The phone writes one mark at a time from a sheet, not a grid: a conflict or a refusal is then settled where it was typed.
2. Quiz entry follows the grading capability: the API has no separate answer for quizzes.
3. Taking published results back is not offered on the phone (a manager's task, web).
4. The autosave, countdown and answer logic are copied from the web's `lib/quizzes/student` into `apps/mobile/src/lib/quizzes` (the web files were not moved into a shared package, to keep this slice inside the phone app). A change to one needs the same change in the other.

## Verification

`npm run typecheck`, `npm run lint` and `npm run test` of `school-mobile` (174 files, 1660 tests; 20 live-API tests skipped as usual), `lint`, `typecheck` and `test` of `@school/i18n`, and `npx expo export --platform ios` (the JavaScript bundle builds). No dependency changed, so `expo-doctor` was not needed. Component behaviour (screens, sheets, timers on a device, leaving a screen) is **not** covered by tests: vitest here runs pure TypeScript only. No run against a live API.

## Not done / follow-ups

1. A pass on an iOS and an Android device or simulator against a seeded school with grading on: both languages, large font sizes, screen readers, the keyboard over the mark sheet and the paper, a timed attempt with the app sent to the background and the phone asleep, airplane mode during a quiz and while saving a mark, a notification opening results.
2. A guardian's quiz list and released review.
3. Period grades, marklists and amendments on the phone, if wanted (a product decision).
4. Move the quiz student logic shared with the web into a package.
5. Native review of the new Amharic texts.

## Conventions for `CLAUDE.md` (proposed)

*Grading and quizzes on the phone (M18-mobile, `lib/{grading,quizzes}`, `components/{grading,quizzes}`, `app/{grading,quizzes}`):* entry points appear only from an API answer (grading capabilities; a one-item assessment read for the class tile). Roots `grading` and `quizzes` are memory only (`lib/query/persistence.ts`); the quiz paper and review have `gcTime: 0`; routes carry ids only and titles are fixed. The phone never computes, sorts or filters marks, shows a rank only as sent and drops shown data on a later 403 or 404. Marks are written one per request with `expectedVersion`; controls follow `canWrite`; a planned assessment is not published alone. Quiz answers are saved to the API only (never an outbox), one request at a time with the same `clientOpId` on retry; the countdown is the server's values on the monotonic clock; no teacher-side quiz endpoint is called and released fields are named only by the review. No `Idempotency-Key` on any of these calls.
