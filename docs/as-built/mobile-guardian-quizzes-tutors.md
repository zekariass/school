**As built: phone parity B2b items 5 and 6, a guardian's quiz view and the tutor directory for parents (mobile only; branch `mobile/guardian-quizzes-tutors`).** Screens only: no backend, API, migration, dependency or native change. Everything stays **off** until the API says otherwise. **No simulator or device run was done.**

## Guardian quiz view

| Route | Entry point |
|---|---|
| `/quizzes/child/{studentId}` | A tile on the child page: the link allows academics and a school of the child answered that grading is on for a guardian |
| `/quizzes/review/{quizId}?schoolId=&studentId=` | The "See answers" button of a card, only when the card says `reviewAvailable` |

- The list is `GET .../quizzes?studentId=` (the API sends a guardian only quizzes with published marks). A card has no start or continue button, whatever it carries; the only actions are the published results and the released review.
- The review is the same screen and rules as the student's (one read per visit, `gcTime: 0`), worded for a parent. The paper is never asked.
- A later 403 or 404 removes the cards. The data is under the existing memory-only `quizzes` root, one key per child.

## Tutor directory

| Route | Entry point |
|---|---|
| `/tutor-directory`, `/tutor-directory/{tutorId}` | A card on the guardian home screen, only when `GET /tutor-directory/capabilities` says `enabled` and `mayUse` |

- Guardians only (the stack is protected by the guardian role); a student never asks.
- Search with the API's filters, 20 a page and at most five pages; a search is sent only by the button. Searches and profile reads are counted by the API: no retry and no refetch on focus or reconnect, an answer is reused for two minutes.
- Read only: no inquiry, contact, link or report (M27). Tutor text is plain text.
- Photos: THUMB in the list, SMALL on a profile, memory only.
- Memory only: root `tutorDirectory`, wired into `lib/query/persistence.ts` and tested. The route holds the tutor id only; what is typed stays in component state.
- Rate currency and decimals come from the reference data for the country of the capabilities (D42).
- The pure rules are a copy of the web's `lib/tutor-directory/view.ts`: change both together.

## API gaps (reported, not built)

1. No "quiz given" notification (nor one for published quiz answers): it needs a backend change.
2. Objective tags per question (B2b item 5) are staff-side endpoints; the family reads carry none.
3. Grading capabilities are the only answer that turns the quiz tile on; there is no quiz-specific flag.
4. The tutor directory gaps of the M26-web note still apply (areas capped at 200 without paging).

## Not checked

A simulator or device pass on the preview school in both languages (large fonts, screen readers, the choice sheets, offline, a listing photo, a second page of results, a 429). Component behaviour is not covered by tests: vitest here runs pure TypeScript and source scans. The new Amharic texts need a native speaker.

## Conventions for `CLAUDE.md` (proposed)

*Guardian quizzes and tutor directory on the phone:* a guardian's quiz screens are read only (list and released review, `studentId` in the key and route). The tutor directory is for guardians, offered only for `enabled && mayUse`, memory only (`tutorDirectory` root), counted reads never repeat on their own, no way to contact anybody until M27.
