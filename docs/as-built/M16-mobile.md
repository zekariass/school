**As built: M16-mobile curriculum progress on the phone (15 Dec 2026, mobile only; track T1, branch `m16-mobile/curriculum`).** The phone half of M16b on top of the merged backend (`M16a.md`, `M16b.md`) and the web slice (`M16b-web.md`): (1) a student reads their own levels, (2) a guardian reads a child's levels, (3) a teacher reads a class student's levels and evidence and records a level. No backend, API, migration, dependency or native change. Everything stays **off**: no card or tile appears until the API said the curriculum is there for the person. **No simulator or device run was done**; verification is below.

**Not in this slice (stays on the web):** the platform editor and CSV import, a school's adoption and mapping, the browse tree of the objective picker, the history of one objective's decisions (the API sends only the current level), a class-wide markbook of one objective, per-subject grouping.

## Screens and entry points

One stack above the tabs (no new tab; the student bar has five), fixed header titles, ids only in routes.

| Route | Who | Entry point, and what turns it on |
|---|---|---|
| `/progress` | a student (own levels, a school chip when they study in several) | "My progress" card on the student home: `GET .../curriculum/capabilities` of a school of theirs answered `enabled` |
| `/progress?studentId=` | a guardian (one child, chips for several) | "{name}'s learning progress" tile on the child page: the link allows academics and a read of the child's levels in one of the child's schools answered 200 (see gap 1) |
| `/progress/class/{classId}` | a teacher of an active class | "Learning progress" tile on the class page: the school's capabilities say `enabled` and `canBrowse`; a roster wall picks a student (kept in state, never in the route), then the student's levels and evidence; **Record a level** only for LEAD, CO_TEACHER and SUBJECT_TEACHER (`canOfferMastery`, never an assistant) |

## What the screens follow

- **Levels** are listed as the API sent them (by objective): code, description and topic in the person's language (`pickText`: the language, else English, else the first sent; no list of languages in code), the level as four steps **and in words**, the date in the school's zone. The teacher's note is shown only when the API sent it (staff). A row of tags counts the levels of the rows on screen (labelled as such, not a claim about the whole record). "Show more" asks the next page, at most five pages kept.
- **Evidence** (results, quizzes, portfolio items: source, objective, date, score as a whole percentage when sent) is a separate tab and is **read only after the tab is opened**, because the API audits every read of somebody else's progress. Evidence is never presented as a level.
- **Failures:** 404 and a plain 403 show "nothing to show here" (never "not allowed": the API answers 404 to everybody who may not read, a missing student included), 403 `curriculum.feature_disabled` shows "not turned on", no answer at all shows "needs a connection". A later refusal removes what was already shown (access that ended); a lost connection keeps what the open screen loaded.
- **Recording** (`RecordSheet`): a search of objectives (`GET .../objectives/search`, two characters at least, debounced 350 ms, 20 results; the browse tree of the web is not built), one of five levels, an optional reason (500 characters, "only teachers see this"). One `Idempotency-Key` per decision, kept while the same decision is retried and renewed when the objective, level or note changes or after a success. **Every 403 `curriculum.mastery_denied` is one fixed sentence**; other failures show the API's `problem.detail`. A success refreshes that student's levels and shows "Level recorded." There is no queue: recording needs a connection and the sheet says so on failure. 422 `curriculum.subject_not_mapped` (the school has not mapped that subject, a web task) is shown with the API's own words.

## Data rules

Levels, reasons, evidence, names and searches are memory only: query root `curriculum` (`gcTime` three minutes, `networkMode: 'online'`), wired into `lib/query/persistence.ts` and tested; reads of a child never refetch on focus or reconnect (`AUDITED`); the mutation has `gcTime: 0`; the typed search, the note and the chosen level live in the sheet's state, which is mounted only while it is open. Routes carry `studentId` and `classId` only; every header title is fixed; the student's name appears in the sheet title only. `lib/curriculum/privacy.test.ts` scans for storage, files, outbox, logs, non-id route params, link rendering, the `Idempotency-Key` count (one), the endpoint list (five) and that evidence is read only on demand. Texts of teachers are plain text (no `LinkedText`). No image, no polling (the data saver changes nothing here); every list passes a `limit`.

## Catalog

`mobile.curriculum.*` (plural-free) in English and Amharic, including the level and evidence-source words (own copies: the web's `school.curriculum.*` keys are not read, because they may carry plurals). `catalog.test.ts` checks that every key used exists in both languages, that none is dead, equal placeholders, no ICU plural. **The Amharic is a draft and needs a native speaker.**

## Shared files touched (one or two lines each, for merging with other parallel branches)

`app/_layout.tsx` (`<Stack.Screen name="progress" />` after `documents`), `app/(student)/home.tsx` (`<MyProgressEntry />`), `app/child/[studentId].tsx` (one tile), `app/class/[classId]/index.tsx` (one tile and one hook), `lib/query/persistence.ts` (one predicate), `packages/i18n/messages/{en,am}.json` (the `mobile.curriculum` block after `mobile.reportcards`).

## Decisions (added by the implementer)

1. The guardian's entry follows a one-row read of the child's levels (cached ten minutes), the pattern of report cards, because the API has no switch a guardian may read (gap 1).
2. A teacher's tile follows the school's capabilities (`enabled` and `canBrowse`), and the record button follows the class's `teacherRole`; the API decides again.
3. Objective choice is a search only. The web's browse tree is a larger component and a teacher who knows a code or a word is served; a browse is a follow-up.
4. The student's own page lists every school the student studies in as chips even when only one has the feature on; a school without it says "not turned on".

## Verification

`npm run typecheck`, `npm run lint` and `npm run test` of `school-mobile` (288 files passed, 2928 tests, 48 of them new in `lib/curriculum`; 20 live-API tests skipped as usual), `lint`, `typecheck` and `test` of `@school/i18n`, and `npx expo export --platform ios` (the JavaScript bundle builds). The existing a11y source scan and low-data scan pass on the new files. No dependency changed. Component behaviour (the sheet, the keyboard over it, the roster wall, tab switching) is **not** covered by tests: vitest here runs pure TypeScript only. No run against a live API and no simulator or device.

## Not done / follow-ups

1. **API gap 1: no availability answer for a guardian.** `GET .../curriculum/capabilities` answers 404 to every guardian persona (see `docs/security/authorization_matrix.csv`), so the child tile depends on a read of the levels, which the API audits (`curriculum.progress.read`, one row per probe, at most one per child and school per ten minutes). A guardian-readable switch (the capabilities answer for a guardian of a student of the school, or a field on `GET /me/children`) would remove both the probe and the audit noise. The web has the same gap.
2. **API gap 2: no capability for recording.** Whether a teacher may decide depends on the class role and the subject mapping, so the phone offers the button to non-assistant teachers and lets the API refuse (one fixed sentence). A `canRecordMastery` per class or subject would remove the guess.
3. A mastery row carries no subject at its top level, so there is no grouping by subject.
4. The objective browse tree on the phone, and showing a student's most recent decision's history when the API sends it.
5. A pass on an iOS and an Android device or simulator against a seeded school with the curriculum on: both languages, large font sizes, screen readers, the keyboard over the record sheet, a teacher with each role, a guardian with several children and schools, the student with two schools, airplane mode while recording.
6. Native review of the new Amharic texts.
7. A notification path for progress does not exist (no notification type); nothing was added to `lib/notifications/routes.ts`.

## Conventions for `CLAUDE.md` (proposed)

*Curriculum progress on the phone (M16-mobile, `lib/curriculum`, `components/curriculum`, `app/progress`):* entries appear only from an API answer (the student card from the school's curriculum capabilities, the class tile from `enabled` and `canBrowse`, the guardian tile from a one-row read of the child's levels because the API has no guardian-readable switch). A child's levels, the teacher's reasons and the evidence behind them are children's data: root `curriculum` is memory only (`lib/query/persistence.ts`), reads of a child do not refetch on focus or reconnect (the API audits each), evidence is read only after its tab is opened, routes carry `studentId` and `classId` only and titles are fixed. A level is a teacher's decision: recorded only through `RecordSheet` (one `Idempotency-Key` per decision, every 403 `curriculum.mastery_denied` is one fixed sentence, no queue), shown exactly as the API answers (the teacher's note only when sent), never derived from evidence. Catalog keys are `mobile.curriculum.*`, plural-free.
