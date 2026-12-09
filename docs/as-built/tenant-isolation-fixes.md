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
  their `platform.roles.manage` covers (anybody else is `user.not_found`, like an unknown person). The roles counted are those at
  schools of the scope and, for a country administrator, also the organization-level roles of organizations that have a school in
  that country. Every answer is audited (`user.lookup`, ids only; a miss and an out-of-scope person are audited too, as `FAILURE`
  with a `result` of `NOT_FOUND` or `OUT_OF_SCOPE`, in their own transaction) and rate limited per administrator (30 lookups and 300
  reads by id per 15 minutes, fail closed).
- `POST /platform/users` for an administrator below the platform: when the phone or email already belongs to an account, the answer
  has the same status and shape as for a new account (the existing id, the typed name, the typed contact masked) and is charged to the
  lookup limit; `user.phone_taken` and `user.email_taken` are answered to platform administrators only. An account that is not active
  is `409 user.contact_unavailable` (below).
- Adding a staff member (`POST .../staff`), a guardian (`POST .../students/{id}/guardians`) or a roster-import staff row answers with
  the name typed by the caller and only the contact details the caller typed (masked; when an account was found by e-mail and a phone
  was typed, the typed phone is shown), whether the account is new or already existed. No avatar and no other contact is returned.
- An existing account that is not active (locked, suspended, pending, deactivated) is never attached as staff or guardian, with or
  without an administrative role: the answer is the neutral `409 user.contact_unavailable` ("contact support"). Each refusal is audited
  (`user.attach_refused`, ids only, with the school and the administrator, in its own transaction; the roster import names its
  initiator explicitly) and counted per administrator: 10 per 15 minutes, then 429 `auth.rate_limited` (fail closed).
- A refused username (`user.username_taken`, from creating or changing a student, also in the roster import) is audited
  (`user.username_conflict`, with the school and the administrator, no username in the row, written in its own transaction) and
  counted: 20 refusals per 15 minutes per administrator. Whenever a username is present (on a change, when it differs) the limit is
  checked before the name is looked up, so once it is reached the answer is 429 for free and taken names alike. Usernames stay unique
  across schools.

## Class memberships

`ClassMemberships.teachesStudent`, `shareActiveClass`, `activeStudentIdsOfTeacher` and `activeClassesOf` take the school and read only
that school's `class_teachers` and `class_students` rows. A teacher of one school has no rights over a child's record, attendance,
points, badges, portfolio, feed tags, ID card or attendance card in another school where the child is also enrolled. Every caller
passes the school of the request or of the row it serves.

## Attendance cards

One live card per student **and school** (`ux_attendance_credential_active_student` over `(school_id, student_id)`); the lookup of a
live card and the advisory lock taken while issuing are per school.

## Moderation: the school of a reported person

When a person is reported from shared contexts in more than one school, the school is the one with the lowest id among the contexts
(each of the four lookups orders by school id), so the same report always lands in the same school.

## Reports and quizzes

- The receipts register shows a campus the years of its own students' receipts only, and the school's counter is read from the
  database only for the whole school.
- `QuizLocator.find` reads and locks a quiz only within the school of the class being asked about (`QuizRows.quiz(schoolId, ...)`).
