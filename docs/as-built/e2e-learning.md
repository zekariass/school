**As built: browser walk of the learning features (9 Dec 2026, branch `e2e/learning`, no new feature).** A seeded school (`npm run seed:local`) with a Premium plan and every learning feature switched on was used end to end in a headless browser (desktop 1440 px and phone 390 px, English with an Amharic spot check), with the API log, the server log and the browser console watched. The point was to find what automated tests do not: steps that cannot be completed, wrong data, dead buttons and broken layout. Fixes are one commit each.

## What was walked

- **Platform admin:** plan assignment and the feature flags of a school; the curriculum console (education system, version, levels, subjects, CSV import with a dry run, activation).
- **School admin:** school settings (marklist approval, bank review), curriculum adoption and the grade and subject mapping, academic terms, bell schedule, rooms, weekly period requirements, timetable draft, grid builder, coverage, publication, a one-day substitute, grading scheme from a template, rubric, assessment plan (create, activate, link, lock), marklist approval and publication, statistics and CSV, class results, question bank approval, report cards (prepare, preview, second signature, issue, revoke), transcript request and transcript, public verify page (valid, revoked, unknown code, Amharic, phone).
- **Teacher:** lesson plans (new, edit, objectives, submit, changes asked, resubmit, "plan this week"), library (upload, access rules, publish, collection, link to a plan), individual and group assignments (extension, review and return, ask for another try, gradebook link, scores, group mark), gradebook with a rubric, period grades (comment, override, publish), marklist with an amendment, quizzes with all eight question types (give, mark an essay, close, send scores, publish, release answers), question bank import, an online exam with an access code, mastery levels.
- **Student (class code):** assignments (draft, hand in, more time), quizzes (all question types, resume), an online exam with an access code (resume after reload, hand in), published results, quiz review, documents, own progress.
- **Guardian:** the child's timetable with a substitute, assignments (individual and group, feedback), results (assessment, period grade, class result), documents and a transcript request, progress, notifications that open the right page.
- Cross-role checks through the API: students and guardians are refused every staff endpoint of these features, a guardian is refused another family's child.

## Fixed

1. **A new timetable could not be published until the page was reloaded** (`lib/timetable/queries.ts`, `entry-dialog.tsx`, `grid-editor.tsx`): placing or removing a lesson refreshed the lessons and the coverage but not the timetable itself, so its lesson count stayed 0, Publish stayed disabled and the page kept saying the draft had no lessons. A changed weekly requirement now also refreshes the coverage of opened timetables.
2. **A quiz given to the class could not be closed, marked or sent to the gradebook on the web.** The teacher's screen took its rights from the gradebook column's `canWrite`, which the API answers false while the quiz is being taken. The quiz detail now carries its own `canWrite` (API change, `QuizDetail.canWrite`; spec and generated types regenerated).
3. **Period grades families already saw were rewritten before approval** (`PeriodGradeService`, `AssessmentPlanService`): where a subject's period grades were published without a plan and a plan was added later, entering the plan's marks or submitting its marklist recomputed the published lines in place. A plan can no longer be activated while the period grades of its subject are published (409 `grading.plan_period_published`, a manager takes them back first), and a recomputation never rewrites a published line except for an approved amendment.
4. The late-work rule on a student's assignment read only "Accepted, marked late" and now has its "Late work" label.
5. "1 points", "1 levels" and "1 criteria" on the quiz, rubric and curriculum screens (English plurals).
6. The demo seed gave classes icon names ("book") where the class icon is an emoji; the class banner printed the word over the class name.

## Not checked

- Production build (`next build`) and the CSP shell check: the dev server was used. Typecheck, lint and the touched test files pass.
- Mobile apps and the push, e-mail and SMS paths of the notifications (only the in-app notification list and its links were followed).
- Dark theme, right-to-left and every page at 390 px: the main learning screens were looked at on a phone, most others were only checked for horizontal overflow.
- Amharic wording (native review is a separate step); only missing or untranslated texts were looked for.
- Library, lesson-plan templates and reviewers, and the annual academic plan have no web screens for every role (see the milestone notes); the API was used where a step needed them.
- Ranking across classes, the Ethiopian national transcript layouts other than the default, bulk transcripts, retention jobs, data-subject exports of these features.
