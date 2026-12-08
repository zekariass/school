# Assignments module (`com.nemaz.school.assignments`, M17a)

Work a teacher sets for a class, what students hand in, and the teacher's review. Shipped **switched off**.
Rule sources: `docs/Database_Design.md` §4.22 (assignments part, "As built (M17a)"), spec §24, `docs/Spec_Review.md` R-15 and R-17,
`docs/as-built/M17a.md`. Not here: assessments, grading and quizzes (M18), screens, the phone's offline drafts.

## Switches

| What | Where |
|---|---|
| Feature flag `assignments` (default **off**; entitled from `SCHOOL_BASIC`, so a school needs a plan and a flag; it also names the assessment part of M18) | `R__20_definitions.sql`, `R__30_subscription_plans.sql` (both existed before this module) |
| No permission: access follows class membership (`ClassAccess`, `GuardianAccess`), not a role code | `AssignmentAudience`, `AssignmentAccess` |
| Notification types `NEW_ASSIGNMENT`, `ASSIGNMENT_RETURNED`, `ASSIGNMENT_DUE_SOON` | `R__50_notification_types.sql` (`-- t1 assignments`), both message bundles |
| Calendar source `ASSIGNMENT` | `application.AssignmentCalendarSource` |
| Learning-objective tags (the M16a port): `AssignmentTagPolicy` is the `CurriculumTargetPolicy` for ASSIGNMENT, `AssignmentTags` calls `CurriculumTagging` | `GET|PUT /assignments/{id}/objectives` |
| Media purposes `ASSIGNMENT`, `SUBMISSION` (images and PDFs, context SCHOOL) | `application.AssignmentMediaPolicies`, `media.application.PurposeRules` |
| Jobs `assignments.publish-scheduled` (every minute), `assignments.due-soon` (every ten minutes) | `application.AssignmentMaintenance` |
| Data-subject hook and retention purge (`ASSIGNMENT_SUBMISSIONS`, job `assignments.retention`; the platform default is seeded in the migration) | `application.AssignmentDataSubject`, `application.AssignmentRetention` |

A school without the flag answers 403 `assignments.feature_disabled` (after the visibility check, so the flag is not revealed to
strangers), contributes nothing to the calendar, offers no uploads of the two purposes and sends no notification.

## Rules every change must keep

1. **One visibility predicate** (`AssignmentAudience`), used by every list, every single read, the calendar source and both media
   policies, so they cannot disagree. Nothing is cached (links, memberships, the school's status are read on each request).
   - *An assignment:* its **reviewers** (ACTIVE LEAD, CO_TEACHER, the SUBJECT_TEACHER of its subject) in every status; the class's other
     teachers (ASSISTANT) and its managers (`class.manage` covering the class) in every status but DRAFT; while the school is ACTIVE and
     only once PUBLISHED or CLOSED, the addressed ACTIVE students and their guardians (ACTIVE link, not custody-restricted,
     `can_view_academics`). A classmate who is not addressed sees nothing. A student who left the class loses it.
   - *A submission:* the student and their guardians (every attempt, a DRAFT too, while the assignment is PUBLISHED or CLOSED and the
     student is ACTIVE in the class and school), and the assignment's reviewers once it is no longer a DRAFT. **Never classmates, other
     teachers or managers** (children's work).
2. **Who sets and manages:** LEAD and CO_TEACHER for any subject of the class (or none); a SUBJECT_TEACHER only for their own subject
   (`AssignmentAccess.mayCreate`); the same people manage (edit, publish, close, reopen, archive, delete) and review. A subject must be one
   of the class's `class_subjects`. A missing right is 403 `assignments.not_allowed` for a caller who sees the assignment, 404 otherwise.
3. **Status:** DRAFT, SCHEDULED, PUBLISHED, CLOSED, ARCHIVED. Only a DRAFT or SCHEDULED assignment is deleted (nobody saw it); a
   published one is closed or archived. After publishing, type, subject, submission types, targets and publish time are locked (409
   `assignments.published_locked`); title, instructions, dates, late policy, files and the number of attempts (never lower) change.
   SCHEDULED assignments are published by the job (`publishDue`, idempotent).
4. **Late policy:** `dueAt`, `allowLate` (default true), `lateUntil`. Decided by the **server's clock** (device time never decides): an
   attempt handed in after `dueAt` is marked late; after `dueAt` with late work off, or after `lateUntil`, it is 409 `assignments.past_due`;
   CLOSED is 409 `assignments.closed`. A draft started in time and handed in late is late.
5. **Attempts:** the first attempt is free; another attempt starts only after the teacher **asked for a resubmission** and attempts are
   left (`max_attempts`, default 1; asking with none left is 409 `assignments.no_attempts_left`: raise the number first). A RETURNED
   attempt is final. A teacher's MISSING or EXCUSED mark blocks the student until it is taken back; marking over an unsubmitted draft
   discards the draft.
6. **Idempotent by `clientOpId`:** creating an attempt twice with the same id (per assignment and student) returns the attempt that
   exists, **before any other rule** (a retry of an offline submission always gets its answer, even after the deadline or a close). The
   writers of one (assignment, student) pair are serialized by an advisory lock. No `Idempotency-Key` on submissions; assignment creation
   takes one.
7. **A guardian helping a child:** an ACTIVE, unrestricted link with `can_view_academics` (`AssignmentAccess.relationTo`); the attempt
   records `created_by` and `submitted_by`, the view says `submittedByRole` (STUDENT or GUARDIAN). The child's school must be ACTIVE.
8. **Files:** uploaded first (media purposes ASSIGNMENT for teachers, SUBMISSION for students and their guardians, context SCHOOL),
   attached by id. Only the **caller's own READY upload** attaches (`MediaService.requireAttachable`: a document being scanned is 409
   `media.scan_pending`, a quarantined one 409 `media.quarantined`; neither is read or served, the scan state of a file is never
   described). A file belongs to one object. Images and PDFs only (no video or audio). Kinds follow the assignment's submission types
   (TEXT, PHOTO = images, FILE = PDFs). Reads follow the owning object (`AssignmentMediaPolicies`); once attached, the uploader is not
   special any more. A file removed from a draft, or of a deleted draft, is discarded; a deleted media is detached (`MediaDeleted`).
9. **Text is plain text** (`PlainText`) and children's work: titles, instructions, submissions and feedback exist only in the assignment
   tables. **Never in logs, events, audit metadata or notifications** (`AssignmentNoTextLeakTest` is the canary; request records
   override `toString`). Audit rows carry ids, status, attempt numbers, booleans and counts. Events carry ids only.
10. **Notifications** carry the school's name only, `data.path` is `/assignments/{id}`: `NEW_ASSIGNMENT` to the addressed active students
    and their guardians (ACTIVE link, not restricted, notifications and academics allowed) once per assignment; `ASSIGNMENT_RETURNED`
    to the student and guardians once per returned attempt (a return and a resubmission request read the same); `ASSIGNMENT_DUE_SOON`
    within a day of the deadline to those who still owe work, once per assignment (recorded on the row; an assignment published less
    than a day before its deadline is not reminded). Listeners are idempotent (`alreadyNotified`) and re-read what is true.
11. **Calendar:** one due moment (`startAt` = `endAt`) per PUBLISHED or CLOSED assignment with a due date, placed in the class's campus
    (else the school's) zone, for the people the audience predicate lets see it; with a child filter, that child's addressed assignments
    when the link allows academics.
12. **Objectives:** whoever may read an assignment reads its tags, only its reviewers (not ARCHIVED) change them (`AssignmentTagPolicy`: the same
    predicates as the assignment's own rules, never a second copy); while the school's `curriculum` feature is off nothing is shown or written;
    a deleted assignment removes its tags (`removeAllTags`).
13. **Data governance (M21a):** `AssignmentDataSubject` (export: the person's own attempts and authored assignments, never a classmate's or
    a child's work handed in by a guardian; erasure: the person's attempts and files, their id from helpers' columns, a held school's rows
    untouched) and `AssignmentRetention` (`ASSIGNMENT_SUBMISSIONS`, DELETE, job `assignments.retention`); a new table with a person's data
    extends both.
14. **Rate limits** (`RateLimiter`, OPEN: a retry must not fail because Redis is down): `assignment-create` (100 a day) and
    `assignment-submit` (200 a day) per user.

## Group work and individual deadlines (M17c; `docs/as-built/M17c.md`)

Switches: the same feature flag and no new permission; setting `assignments.group.max_size` (default 6, school scope); notification
type `ASSIGNMENT_DEADLINE_CHANGED`; rate-limit buckets `assignment-group`, `assignment-extension` (OPEN).

15. **Groups** (`assignments.group_work`, fixed once published): formed by the assignment's reviewing teachers only (never by
    students), members are ACTIVE students of the class that the assignment addresses, one group per student per assignment (also a
    database constraint), at most the school's size, a label of at most 40 characters. Every change is a row of
    `assignment_group_history` (ids and actions only), after a hand-in too; a group with a hand-in is never deleted.
16. **One shared hand-in per group:** the submission is owned by `group_id` (never a `student_id`). The members themselves write
    it; an edit names the version it was made against; who did what is in `submission_contributions` (shown to reviewers and the
    group's students, never to guardians). A request may carry `groupId` (an offline hand-in carries the id, never a name); the
    server's own membership decides, also before a replay.
    **A member's guardian sees the state only** (restrictive default, the owner may widen it): status, dates, late flag, group label
    and their child's deadline; no text, files, feedback, contributors or marks, and no writing. Two predicates of
    `AssignmentAudience`, one inside the other: `submissionReadable` (the row and its state: lists, single reads) and
    `submissionContentReadable` (the work: the media policy, and what the views leave in). **A new field or file of a hand-in is
    shown only to who passes the content rule; never add a rule elsewhere.**
17. **Reading groups:** reviewers everything; a student their own group with names; a guardian their own child only; everybody else
    nothing.
18. **One mark per group, adjustable per member**, for reviewers only; `AssignmentMarks.studentMarks` gives the gradebook link one
    result per ACTIVE member. A group has no MISSING or EXCUSED state (marking a single student of a group assignment is refused).
19. **The effective deadline has one definition:** the SQL functions `assignment_effective_due` and
    `assignment_effective_late_until` (over `assignment_due_with` and `assignment_late_until_with`), reached from Java through
    `EffectiveDeadlines`. The late rule, the views (`myDeadlines`), the student's list, the calendar source and both reminder
    passes use it. **A new reader of a deadline asks these, never `assignments.due_at` of a child.** An extension only widens.
20. **Extensions:** one live per student (individual work) or per group (group work); set, changed and removed by reviewers, in any
    status but ARCHIVED; the new due date is in the future and later than the assignment's; reason codes only, read by teachers;
    each change is a history row and tells the student or group and their guardians once (school's name only), after publishing.
21. **Never** a group label, a member's name, a mark or a reason in logs, events, audit metadata or notifications
    (`GroupNoTextLeakTest`).

22. **The gradebook** (`GradebookFlow`, the `AssignmentGradebook` SPI): every write that changes a student's group mark (mark, unmark,
    members, group deletion) or MISSING / EXCUSED mark tells the gradebook in the same transaction, and a refusal there (409,
    published or finalised marks) rolls the write back. **A new write that changes a grade goes through `GradebookFlow`.** An
    assignment that counts cannot change its subject. This module never reads the assessment tables.

## Not built here (see `docs/as-built/M17a.md` and `M17c.md`)

Tags inside the assignment views and lists, library resources as attachments (M19), offline drafts on
the phone, screens.
