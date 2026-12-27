# Academic structure, classes and the year-end rollover (`academic` module)

The module owns academic years and periods, grade levels, subjects, classes and their rosters. This file holds the rules of the
**year-end rollover** (U-13); the older rules (`ClassAccess`, 404 versus 403, the privacy split of students) are in the package
documentation and in the plan's M3 note.

## Year-end rollover

A school moves its classes and students from one academic year to the next in two steps. Only `school.academic.manage` (school wide:
a campus administrator, a teacher or a student gets 403, another school's administrator 404).

| Call | What it does |
|---|---|
| `POST /schools/{id}/rollovers/preview` | Dry run. Stores a job (the request, the planned totals, a fingerprint of the plan) and answers with the plan. A newer preview of the same two years cancels an older, uncommitted one. |
| `POST /schools/{id}/rollovers/{jobId}/commit` | Carries the job out. Safe to repeat. |
| `GET /schools/{id}/rollovers/{jobId}`, `GET /schools/{id}/rollovers` | Status, planned totals and what has been done (the latest 20 jobs). |

### The plan (`RolloverPlanner`, reads only)

- **Source classes:** the HOMEROOM classes of the old year. Clubs, subject classes and other types are not planned; their live
  memberships end with the student's homeroom move (below). An archived class, a class the request skips and a class without a grade
  level are left alone; the last is a conflict (`CLASS_NO_GRADE_LEVEL`).
- **Students:** ACTIVE members whose school enrollment is ACTIVE. Withdrawn, transferred and graduated students are skipped
  (`NOT_ENROLLED`) and keep whatever they have. A student on two source rosters is skipped everywhere and reported
  (`MULTIPLE_CLASSES`). Held-back students are named in the request (`heldBackStudentIds`; an id nobody holds is `HELD_BACK_NOT_FOUND`).
- **Where they go:** held back -> the same grade level; otherwise the next ACTIVE grade level by `sequence`; none -> graduates. A
  class override can name another target grade level for the class's promoted students.
- **Classes of the new year** are one per (target grade level, name, campus), shared by every source that feeds it (the promoted 7A and
  the repeaters of 8A are the same 8A). An ACTIVE HOMEROOM class of the new year with that grade level, name (case-insensitive) and campus
  is **reused**, never duplicated. The name of a promoted class: the request's override, else the source name with its grade code
  replaced by the target's (`8A` with codes `8` -> `9` becomes `9A`; a code that ends in a digit is not matched inside a longer number),
  else the source name. Icon, colour and campus are copied. Subjects, groups, co-teachers and login codes are not.
- **Teachers** are not carried over, unless the request sets `copyLeadTeacher`: then the source class's ACTIVE LEAD is added as LEAD of each
  target class it feeds, only when that class has no ACTIVE lead and the teacher is still ACTIVE teaching staff.
- **The fingerprint** is a SHA-256 over the planned moves (classes, targets, students, skipped students) and the copy flag.

### The commit (`RolloverService`)

1. The first commit recomputes the plan and refuses (409 `rollover.plan_changed`) when its fingerprint is not the preview's: what was
   confirmed is what runs. Preview again.
2. The job becomes COMMITTING. **Every source class is its own transaction** (under a per-school advisory lock, so two commits cannot
   both create a class): find or create the target classes, end the memberships, start the new ones, write the `rollover_steps` row.
   Nothing is half done per class; a failure stops the commit and leaves the job COMMITTING with `lastErrorCode`; committing the same
   job again resumes (finished classes are skipped by their step row, and a moved student is no longer on the old roll). A new preview of
   the same years is refused while a job is COMMITTING (409 `rollover.in_progress`).
3. A membership ends as `PROMOTED` (moved up), `HELD_BACK` (repeats the grade) or `GRADUATED` (final grade); `class_students` rows are never
   deleted. A student's other live memberships in classes of the old year (clubs, subject classes) end with the same reason.
4. **Graduates** also end every other live membership of the school and their school enrollment (`school_students.status = GRADUATED`,
   `left_on`), through the `StudentGraduations` port that `people` implements: login codes are revoked (reason GRADUATED), the account is
   signed out when no other enrollment is live, `people.StudentGraduated` is published (attendance revokes their card). Promoted and held-back
   students keep their login codes (a code belongs to the student, not to a class).
5. COMPLETED: a repeated commit answers with the stored result. The held-back ids are cleared from the job. The school's current year is
   not changed and the old year is not closed: that stays the administrator's decision.

A class made by a job carries `classes.rollover_job_id`; the result counts `classesCreated` (those) and `classesReused` (distinct target classes
that were already there).

### Not touched

Rolls, points, feed posts, portfolio items, fees assignments, the timetable and every other record of the old year stay as they are: they
point at the old class and year. A new year's timetable is a new version (M37).

### Data

`rollover_jobs` (options, planned totals, fingerprint, ids and counts) and `rollover_steps` (counts and target class ids) hold no names and no
text. The held-back student ids live in `rollover_jobs.options` until the job completes (personal-data hook: M21b, with the module).

## Bulk login codes

`POST /schools/{id}/login-codes/bulk` (`people` module, `LoginCodeService.issueForClasses`): a list of at most 40 classes, all-or-none
(404 for a class the caller cannot see, 403 for one they cannot teach, before anything is written); every ACTIVE student gets one code (a student on
several named classes is on the first), earlier live codes are revoked, the plaintext is in the response only, `Cache-Control: no-store`, no
`Idempotency-Key`, never in audit or logs (one `login_code.issue_bulk` row with counts).

## `must_change`

`GET /me` carries `mustChangePassword`. While `school.auth.password.enforce-must-change` is true (default **true**; off in the local and test
profiles, and production refuses it off), a signed-in request of such an account answers 403 `auth.password_change_required` except `GET /me`,
`PUT /me/password` and `POST /auth/logout-all` (`identity.application.MustChangePasswordInterceptor`, reading the cached
`UserSnapshotCache`, evicted when the password changes).

## Data governance (M21b)

`application/AcademicDataSubject` is the module's `PersonalDataHook`. Export: the classes a person is or was in as a student or
teacher, the saved groups they belong to (ids only: the group's name is the teacher's label), the classes and groups they created.
Erasure: a student's group memberships are deleted and their open class memberships end as `LEFT_SCHOOL`; a teacher's open
assignments end; the history rows stay (ids and dates only) and a held school keeps everything. It runs at order 900, after the hooks
that still need the rosters. The login-code rows of students belong to `people` (`PeopleDataSubject`).
