# As built: school scoping of cases, lookups, memberships and cards

Behaviour after this change. Not tied to a milestone; folded into the plan by the coordinator.

## Moderation

- A case belongs to one school. The open-case lookup, the lock taken while a report is filed and the unique index
  `ux_open_case_per_target` are all over `(target_type, target_id, school_id)` (`NULLS NOT DISTINCT`: a platform-scope target with no
  school still has one open case). A person who belongs to two schools has one open case in each, and a report only ever joins the
  case of the school it was filed in; each school's leads read only their own school's reports.
- `ux_content_report_open_once` is over `(reporter_id, target_type, target_id, school_id)`: the earlier open report that a repeated
  report answers is the reporter's report in the same school.
- `content_reports (case_id, school_id)` references `moderation_cases (id, school_id)` (added `NOT VALID`: enforced for every new
  and changed row, existing rows are not checked by the migration).

## Identity and people

- `POST /platform/users/lookup` and `GET /platform/users/{id}`: a platform administrator finds anybody; an administrator of a
  country or an organization finds only people who hold an active role, or a school staff or student membership, inside the scope
  their `platform.roles.manage` covers (anybody else is `user.not_found`, like an unknown person). Both are audited
  (`user.lookup`, ids only) and rate limited per administrator (30 lookups and 300 reads by id per 15 minutes, fail closed).
- Adding a staff member (`POST .../staff`) or a guardian (`POST .../students/{id}/guardians`) answers with the name typed by the
  caller and only the contact details the caller typed, whether the account is new or already existed (no avatar, no other contact).
  An account that is locked or otherwise not active is handled like any other existing account (it cannot sign in while it is not
  active); `user.not_active` is no longer an answer of these calls.
- A refused username (`user.username_taken`, from creating or changing a student) is audited (`user.username_conflict`, no
  username in the row, written in its own transaction) and counted against the administrator: 20 refusals per 15 minutes, then
  429 `auth.rate_limited` (fail closed). Usernames stay unique across schools. Calls without a signed-in caller (the roster import
  workers) are not counted.

## Class memberships

`ClassMemberships.teachesStudent`, `shareActiveClass`, `activeStudentIdsOfTeacher` and `activeClassesOf` take the school and read only
that school's `class_teachers` and `class_students` rows. A teacher of one school has no rights over a child's record, attendance,
points, badges, portfolio, feed tags, ID card or attendance card in another school where the child is also enrolled. Every caller
passes the school of the request or of the row it serves.

## Attendance cards

One live card per student **and school** (`ux_attendance_credential_active_student` over `(school_id, student_id)`); the lookup of a
live card and the advisory lock taken while issuing are per school.

## Reports and quizzes

- The receipts register shows a campus the years of its own students' receipts only, and the school's counter is read from the
  database only for the whole school.
- `QuizLocator.find` reads and locks a quiz only within the school of the class being asked about (`QuizRows.quiz(schoolId, ...)`).
