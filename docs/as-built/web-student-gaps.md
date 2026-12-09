**As built: web gaps for students and families found in the browser walk (9 Dec 2026, branch `web/student-gaps-polish`, no API change).** The walk of the learning features (`e2e-learning.md`) found places a student or a guardian could not reach on the web, and some wording and layout slips. One commit each. Everything shows or hides only from the API's answers; nothing here adds a rule on the client.

## What was built

1. **Timetable for a student** (`/timetable`, `components/timetable/student-timetable.tsx`, `use-timetable-available.ts`). The student's own week from `GET /schools/{id}/timetable/my` through the staff `MyLessons` and `WeekPanel` (substitutes, cancelled lessons and room changes show as in the family view); the week starts on today in the school's zone (from the capabilities) or on `?date=`. The pill appears only where a school's `GET .../timetable/capabilities` says `enabled`; a school picker shows when more than one school has it on.
2. **Progress for a student.** The pill "Progress" links `/progress` (it existed with no link) and appears only where `GET .../curriculum/capabilities` answers `enabled` (`components/curriculum/use-progress-available.ts`).
3. **Library for students and guardians** (`/library`, `/library/{schoolId}/{resourceId}`, `/family/library`, `/family/library/{schoolId}/{resourceId}`; `components/library/family-library.tsx`, `lib/library/family.ts`). Browse (search, kind, category; subject for a student) and open the published resources the API lists, with the staff `ResourceCard` and `ResourceViewer` (THUMB in lists, the data-saver-aware viewer with the "Load full quality" rule, original links signed only where `canDownload`), curriculum tags read-only, and "Report" from the resource's own `capabilities.canReport`. No edit, access or collection controls exist on these pages. The pills (student and family navigation) appear only where a school's `GET .../library/capabilities` answers 200 (403 `library.feature_disabled` and 404 offer nothing). A guardian's schools are those of the children whose link allows academics and that the child has not left. Only ids are in the path; the tab title is the fixed word "Library"; nothing is stored.
4. **Child pickers** (`lib/family/child-label.ts`). The chips and selects of assignments, results, report cards, progress, portfolio (and its collections), fees and messages showed `givenName`, so two children called Abel read alike. They now show the `displayName` the API returns for the guardian ("Abel Tesfaye"); only if two children carry the very same display name is the later one numbered "(2)". The family home's "{name}'s points" link uses the display name too.
5. **School settings.** Sections of modules without their own texts (messaging, guardians, fees, classes, students, notifications, timetable) get translated titles (`school.settings.modules.*`) and icons; a setting that offers a list of choices shows translated options in the editor and in the "Default" badge (`school.settings.options.<key with dots as underscores>.<OPTION>`; `ValueEditor` has an optional `optionLabel`, the platform console still shows the raw codes). Covered: `grading.rank.visibility`, `portfolio.max_visibility`, `messaging.student.group_create`, `messaging.student.teacher_direct.initiator`, `calendar.reminder.audience`. Three descriptions that quoted the codes now speak in words. A new enum setting adds its options to both catalogs; one without words still shows its code.
6. **Student home text** says the points, portfolio and everything else the school switched on are in the bar at the top, and that the phone app works with the same class code.
7. **Small items.** Header with many pills: one row that scrolls on a phone, wrapping inside the bar from 1280 px (it overflowed the page by 131 px at 1440 px before; the controls had dropped under the pills); mastery dialog labels "Grade level" and "Mastery level"; amendment "Changed from 4 to 9 (A)"; curriculum import report "Created / Updated" after the commit; plan-this-week result dialog has only "Done" (`FormDialog` `hideCancel`); "Close now" on a quiz is hidden while its online exam's own `state` is `SCHEDULED` (the API answers 409 `exam.not_open_yet`).

## Conventions

- A student navigation entry for a feature is added to `TABS` in `student-nav.tsx` with its availability in `shown`, from that feature's capabilities read; family pills do the same in `family-nav.tsx`.
- Family pickers use `childLabel(child, siblings)`, never `givenName`.
- Student and guardian library pages reuse `ResourceCard` and `ResourceViewer`; the staff `ResourceDetail` is not reused (it carries staff controls and `useSchool`).

## API gaps (not guessed around)

- **A guardian cannot read a school's grade levels and subjects** (`GET /schools/{id}/grade-levels` and `/subjects` answer 404 `school.not_found`), so the family library cards show the kind and category but not "Grade 5 · Mathematics", and the subject filter is offered to students only. A resource's grade and subject ids are in the answer; their names are not. A small read of names for guardians (or names inside the resource) would close it.
- The child list answers both `givenName` and `displayName`; there is no further field to tell two children with identical full names apart (the picker numbers them). A class name or a date of birth on `GET /me/children` would be better.
- Students have no web notification path to their timetable (`TIMETABLE_LESSON_CHANGED` goes to teachers and guardians); `/timetable?date=` is ready if the API starts notifying them.

## Checked

Browser (dev server on a test API, English, Amharic spot checks, 1440 px and 390 px): student pills and pages for timetable, library (list and resource), progress; guardian library (list and resource); guardian pickers of the six family pages (two children named Abel read "Abel Tesfaye" and "Abel Haile"); school settings (module titles, enum options and default badge in both languages); the plan-this-week result dialog; no horizontal overflow of the student header at 1440 px.

## Not checked

- The mastery dialog, the amendment line, the import report after a commit and "Close now" on a scheduled exam were changed from the code and the messages and not walked in the browser (no record button on the seeded class page, no pending exam in the data).
- Dark theme and right-to-left; the library with an audio or link resource; the family header at widths between 1280 and 1440 px with the tutor directory and fees pills all on.
- Amharic wording is not reviewed by a native speaker.
