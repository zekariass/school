# Lesson planning (`lessonplans` module, M39)

Staff-only lesson plans (annual, term, weekly, daily), written against a template that is data, made from the published
timetable on request, submitted, reviewed and kept in revisions (spec §134.2, Database_Design §4.31, D28, D42). Ships
**switched off**: feature `lesson_planning` (entitled from SCHOOL_BASIC). When a rule is silent, choose the most restrictive
option and write it down here with its test.

## Who

| Who | May |
|---|---|
| Student, guardian, anybody without a staff row or a permission, another school | nothing: 404 `school.not_found` on every endpoint |
| Author (ACTIVE staff) | write plans of a class and subject they teach (LEAD, CO_TEACHER, or SUBJECT_TEACHER of that subject; never ASSISTANT) or of a timetable lesson they lead; read, change, submit, archive, delete (never submitted) their own |
| ACTIVE LEAD teacher of the plan's class | read it (drafts too) and decide it, never their own |
| Appointed reviewer (head of department), one subject or all, while ACTIVE staff | the same for the plans of that subject |
| `school.lesson_plans.review` | read and decide every plan of the school, never their own |
| `school.lesson_plans.read` | read plans that were submitted at least once (their later edits too); never a never-submitted draft; never decide |
| `school.lesson_plans.manage` | the school's own templates and the reviewer appointments (gives no reading of plans) |
| `platform.lesson_plans.manage` | platform, country and education-system templates |

The read rule is one SQL predicate, `LessonPlanAccess.visible` (single reads, lists, the curriculum policy and review use it).
The decide rule is `LessonPlanAccess.reviewable`. Only the author changes a plan; a leaving staff member loses access at once and
their plans stay readable to reviewers.

## Templates: a format is data

- A template is an ordered list of sections `{key, type TEXT|LONG_TEXT|ACTIVITIES, required, maxLength, label{language}}` with a
  name per language, a `code`, a version, a source (`MOE|PLATFORM|SCHOOL`) and an `is_sample` mark. Its content is immutable
  (database trigger); a new version is a new row and retires the earlier ones. Plans keep the template they were written against.
- **The seeded templates are samples** (`SAMPLE_ANNUAL`, `SAMPLE_TERM`, `SAMPLE_WEEKLY`, `SAMPLE_DAILY`). Their names say that
  they are not an official format and the API returns `sample: true`; clients must show that. Nothing in the platform claims an
  official format.
- **Adding an official format needs no code change:** `POST /platform/lesson-plan-templates` with source `MOE` and a country or
  education system. The default for a school is the most specific active template: its own, else its education system's, else its
  country's, else a general one; at equal reach a real format before a sample, MOE before PLATFORM, then the newest. Retire the
  samples with `PUT .../{id}/active` when they are no longer wanted.
- Content is validated against the template on every save (known sections, type, length, up to 30 activity rows of 1 to 600
  minutes). Required sections are checked at submission only, so drafts may be partial.

## Plans, revisions and review

- Chain ANNUAL, TERM, WEEKLY, DAILY; a parent is optional, one level up, the author's own, same class, subject and year, not
  archived. TERM needs an academic period, WEEKLY a Monday, DAILY a date, inside the class's academic year. Dates are Gregorian
  `date`s of the school.
- DRAFT, SUBMITTED, CHANGES_REQUESTED or APPROVED, ARCHIVED. Submitting stores the revision (title, content, objective ids,
  resource ids). Any change after a submission (content, title, parent, objectives, links) starts the next revision as a DRAFT, so
  an approval never covers something the reviewer did not see. The reflection section follows the same rule.
- A decision names the revision it is about (409 `lesson_plan.revision_changed` otherwise); asking for changes needs a comment; one
  decision per revision. **The reviewer is never the author**: service rule and the CHECK `ck_lesson_plan_review_not_author`.
- Revisions and reviews are append-only (trigger). Only a never-submitted plan can be deleted; others are archived.
- `POST /lesson-plans/week` makes one empty DAILY draft per lesson of the week that the caller **leads** in the published timetable
  (through `timetable.PublishedLessons`; cancelled lessons left out), under their weekly plan of that class and subject when there
  is one. Idempotent by the partial unique index on lesson and date. A substitute gets no draft.

## Links

- **Objectives:** `curriculum.CurriculumTagging` with this module's policy bean for `LESSON_PLAN` (read = the read predicate, tag =
  the author while not archived). No `lesson_plan_objectives` table. Needs the school's `curriculum` feature.
- **Library resources:** at most 20, each readable by the author when linked, shown to a reader only if they may read it now
  (`library.LibraryLookup`, the library's own predicate).

## Text and notifications

Titles, contents, review comments and template names are plain text (cleaned with `PlainText`) and live only in this module's
tables: never in audit rows (ids, level, revision, decision, counts), events (there are none), logs or notifications
(`LessonPlanNoTextLeakTest`; request and view records redact `toString`). `LESSON_PLAN_REVIEWED` goes to the author only while
`lesson_plans.notify_on_review` is on (default **off**), with the school's name only.

**There is no student reference in the model.** Clients should tell authors that notes about a learner belong in portfolio
feedback, not in a plan.

## Settings, retention, data requests

- Setting `lesson_plans.notify_on_review` (boolean, default false).
- Retention category `LESSON_PLANS` (DELETE, placeholder 1825 days since the last change), job `lessonplans.retention`; off while
  `governance.retention.enabled` is off; holds skip the school and the author.
- Data subject: export of the person's own plans, submissions, the reviews they wrote and their appointments; erasure removes
  their plans and appointments; a review they wrote on a colleague's plan stays with that plan (`LEGAL_RECORD`).

## Not built

PDF or print files (`report_jobs` does not exist yet; a client prints from the plan and its template), web and phone screens,
a substitute's access to the plan of the lesson they take over, copying a plan.
