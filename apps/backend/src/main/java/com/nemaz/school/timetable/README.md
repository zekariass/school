# Timetable module (`com.nemaz.school.timetable`, M37a and M37b)

The school timetable, built by hand (D40) or by the optional generator (M38), versioned, clash-free by database constraint and shipped **switched off**, and
the annual academic plan (M37b, below). Rule sources: `docs/Database_Design.md` §4.30, spec §134.1, `docs/Spec_Review.md` D29 and D40,
`docs/as-built/M37a.md` and `docs/as-built/M37b.md`.

## Switches

| What | Where |
|---|---|
| Feature flag `timetable` (default **off**; entitled from `SCHOOL_BASIC`, so a school needs a plan and a flag) | `R__20_definitions.sql` (`-- t2 timetable`), `R__30_subscription_plans.sql` |
| Permission `school.timetable.manage` (platform, country, organization and school administrators) | `Permissions.SCHOOL_TIMETABLE_MANAGE`, `R__40_roles_permissions.sql` |
| Setting `timetable.notify_guardians` (default on) | `R__20_definitions.sql` |
| Notification types `TIMETABLE_PUBLISHED`, `TIMETABLE_LESSON_CHANGED` | `R__50_notification_types.sql`, both message bundles |
| Calendar source `TIMETABLE` | `application.TimetableCalendarSource` |
| Notification type `ACADEMIC_PLAN_PUBLISHED` (only when a plan asks for it) | `R__50_notification_types.sql` (`-- t2 academic plan`), both message bundles |

A school without the flag answers 403 `timetable.feature_disabled` (after the permission check), contributes nothing to the calendar and
gets no notification. `GET /schools/{id}/timetable/capabilities` answers `enabled=false` so that clients can hide menus.

## Rules every change must keep

1. **Clash-freedom is the database's** (the timetable migration, `…__timetable.sql`): per version, a class, a teacher and a room are each in one
   place per weekday and period (`ux_timetable_entry_class_slot`, `ux_timetable_entry_teacher_slot`, `ux_timetable_entry_room_slot`;
   a lesson without a room never clashes on rooms). `EntryService` asks the same question first (`check` and every write) so that the
   user sees the reason (409 `timetable.clash_class|teacher|room` with the clashes in the problem's `clashes` member); a race that
   gets past the check is refused by the index and answered with the same codes. The teacher rows copy weekday, period and version
   from their lesson through a composite foreign key with `ON UPDATE CASCADE`, so the copy can never disagree.
2. **A version that is not a DRAFT is immutable**, by trigger: its lessons and teachers refuse insert, update and delete, the version
   changes only its status (PUBLISHED to SUPERSEDED or ARCHIVED) and `effective_to`, and it cannot be deleted; the periods of a bell
   schedule that such a version uses are frozen too. A change is a new version (`copy`) or an override for one date.
3. **Publishing** (`VersionService.publish`): at least one lesson; `effectiveFrom` is a date in the zone of the version's campus (else the
   school), not before today, inside the academic year, and later than the effective date of the version it replaces (which becomes
   SUPERSEDED and ends the day before); the new one applies until the end of the academic year. One PUBLISHED version per school,
   academic year and campus (partial unique index); school-wide and campus timetables of one year do not mix.
4. **Effective on a date** means status PUBLISHED or SUPERSEDED with `effective_from <= date <= effective_to`. `LessonQueries` is the only
   SQL that turns the timetable into dated lessons (views, "my day" and the calendar source all use it): the period's wall-clock
   times in the campus (else school) zone become instants with `LocalDateTime.atZone`. Drafts never appear in it.
5. **Reading** (`TimetableAccess`, `TimetableViews`): a class's week for whoever `ClassAccess.canView` lets see the class (teachers,
   students, class managers, guardians of its students) or manages the timetable; "my lessons" for members of the school (the lessons
   they teach or substitute, their own classes'); a guardian names the child and gets that child's classes only (ACTIVE link, not
   custody-restricted, academics allowed, else 404 `timetable.student_not_found`); a teacher's lessons for the teacher and managers; a
   room's for managers. A guardian never sees a teacher's other classes. The calendar source returns only the caller's own lessons
   (never the whole school's, even for an administrator).
6. **Overrides** (`OverrideService`): only for a lesson of a PUBLISHED or SUPERSEDED version, on a date that is today or later, inside
   the version's days and on the lesson's weekday; a substitute is an ACTIVE teacher who does not teach the lesson and is free for its
   time that day; a new room is active and free; one override per lesson and date. `reason_code` stays in the table: it is never in a
   notification, an event, the audit entry or any view.
7. **Notifications carry the school's name only**: never a subject, a class, a child, the substitute, a room or why. Listeners
   (`TimetableNotifications`, `@ApplicationModuleListener`) re-read what is true, are idempotent (`alreadyNotified`) and notify only
   the substitute and the class's guardians (ACTIVE link, not restricted, notifications and academics allowed) for a change, and the
   ACTIVE teachers of the version for a publication. Students are not pushed.
8. **Audit** (`timetable.*`): ids, dates, types, codes and counts only.

## The annual academic plan (M37b)

`PlanService`, `AcademicPlanController` (`/schools/{id}/timetable/academic-plans`), `PlanNotifications`; tables `academic_plans` and
`academic_plan_items`. Same switches as the timetable (feature `timetable`, permission `school.timetable.manage`, managers only: everybody
else reads the plan through the calendar).

1. **The plan is the source, the calendar module the only writer of `events`.** Publishing makes one all-day event per item through the
   port `calendar.ManagedCalendarEvents` (`create`, `update`, `remove`, `audience`); never insert into `events` from here. The event's
   zone is the plan's campus's (else the school's); items are inclusive Gregorian dates, never instants. The item's `event_id` is the link.
2. **Idempotent.** Publishing a PUBLISHED plan reconciles: an item whose event exists is updated only when it differs (`Outcome.UNCHANGED`
   writes nothing, no new row version), one without an event gets one. Editing, adding or removing an item of a PUBLISHED plan syncs its
   event in the same transaction; unpublishing removes every event of the plan (soft delete, nobody is told) and clears the links;
   archiving freezes the plan and keeps its events.
3. **Events of a plan cannot be changed through the calendar** (`events.managed_by`, 409 `event.managed_elsewhere`, capabilities false):
   the plan would only overwrite the change. Visibility is the calendar's own (`CalendarAccess.visible`): the school's staff, students and
   guardians (ACTIVE link, not custody-restricted); a campus plan's events are CAMPUS events, a grade-level item's a GRADE_LEVEL event.
4. **One PUBLISHED plan per school, academic year and campus** (`ux_academic_plan_one_published`, 409 `academic_plan.already_published`).
5. **Notification: only when the plan asks** (`notify_on_publish`, default false) and only the first time it is published
   (`AcademicPlanPublished`, ids only; `alreadyNotified` on the plan id, so unpublishing and publishing again tells nobody again):
   `ACADEMIC_PLAN_PUBLISHED` with the school's name only, to the calendar's audience (guardians who allow notifications and active
   staff, never students, never the publisher). The calendar's own `calendar.notify.*` settings are not used for these events.
6. Audit `academic_plan.*` and `event.managed.*`: ids, types, dates and counts, never a title or a description. The plan tables hold no
   personal data beyond the ids of the people who acted: the plan adds nothing to the module's M21b entry (`PersonalDataHooksGuardTest`).

## The generator (M38)

`domain.TimetableSolver` (the algorithm, plain Java, no database), `GenerationProblems` (school data to a `Problem` and the answer
back to lessons), `GenerationService` and `TimetableGeneratorController` (`POST .../versions/{id}/generate`, jobs, cancel, locking,
`teacher-availability`), `GenerationRunner` (the background run), `GenerationEvents`, `GenerationMaintenance`, `GenerationStore`;
tables `teacher_unavailability` and `timetable_generation_jobs`. It ships **off**: feature `timetable` plus the school setting
`timetable.generator.enabled` (default off; starting a run is 403 `timetable.generator_disabled` otherwise). Rule book and limits:
`docs/as-built/M38.md`.

1. **It only writes to a DRAFT, in one transaction at the end.** The search reads a snapshot and writes nothing while it works. The
   write (`GenerationProblems.apply`) locks the version, requires it to still be a DRAFT, compares the digest of the draft's lessons
   with the one read at the start (`draft_changed` when somebody edited meanwhile) and then replaces the lessons that are not kept.
   Clash-freedom stays the unique indexes' (a clash that gets through raises, nothing is kept). A published version is never touched:
   starting on one is 409 `timetable.version_not_draft`; to change a published timetable copy it (the copy keeps the locks).
2. **What stays is the caller's choice** (`existing`): `KEEP_LOCKED` (default; a locked lesson is `is_pinned`), `KEEP_ALL`, `KEEP_NONE`.
   A kept lesson is fixed for the search (it occupies its class, teachers and room and counts toward its requirement).
3. **One live run per school**: a partial unique index on the job table (409 `timetable.generator_running`). The run is an event
   (`TimetableGenerationRequested`, published in the request's transaction, delivered at least once) and the listener takes the job's
   lease first (QUEUED to RUNNING, a compare-and-set). Every step is its own short transaction; the search reports progress, which
   renews the lease and reads the cancel request. `GenerationMaintenance.sweep` (ShedLock, returns `Integer`) fails a RUNNING job
   whose lease passed (`interrupted`; the draft was never written) and queues a stuck QUEUED job again. Leases and ages use the
   database's clock.
4. **What a teacher is**: the requirement's teacher, else the class's ACTIVE `SUBJECT_TEACHER` for that subject (`class_teachers`),
   and only an ACTIVE teacher of the school; otherwise the lesson is placed without a teacher and counted (`lessonsWithoutTeacher`).
   The class's lead teacher is never guessed. Rooms: a lesson with a `room_type` gets a free active room of that type (and campus)
   whose capacity holds the class; a lesson without one gets none.
5. **Reasons for unplaced lessons are codes with two numbers** (`UnplacedReason`), rendered by the clients; names are looked up when
   a job is read, the stored summary holds ids. Audit `timetable.generation.*` carries ids, codes and counts. Rate limit
   `timetable-generate` (CLOSED). The algorithm's change rules: keep it deterministic for a seed and the iteration caps, keep the hard
   constraints in `canPlace`/`conflicts` only, and add a test to `TimetableSolverTest` (it re-checks every hard constraint itself).

## Attendance reads the timetable (M7d link)

`PublishedLessons` is the read port of `attendance` (and of lesson planning): `classDay(school, class, date)` (is the class in a published
timetable on that date, and its lessons of that day with the override applied: a cancelled lesson stays in the list with state
`CANCELLED`, a substituted one names the substitute alone as its teacher) and `taughtOn(school, teacher, date)` (the lessons the person
teaches that day, cancelled ones left out, a lesson handed to a substitute no longer its usual teachers'). Both go through
`LessonQueries`, like every other reader, and answer "not timetabled / nothing" when the feature is off. The port adds no access rule.
What `attendance` does with it (slots, the roll's subject, "my lessons"): `docs/as-built/attendance-timetable.md`.

## Not here (yet)

A home room for a class, preferred (not just unavailable) periods and "no consecutive" rules, and phone screens (timetable
editing is web only).

## The hand-made builder and unavailable teachers (U-66)

`EntryService` also checks `teacher_unavailability` (the periods `AvailabilityService` stores) when a lesson is placed or moved:
a teacher of the lesson whose weekday matches and whose `period_no` equals the lesson's bell period number (or is empty: the whole
day) is **unavailable**. It is a warning, not a database invariant, so it is handled like a clash with one extra step:
`POST .../entries/check` lists the teachers in `unavailable` (and `ok` stays the clash answer), `POST` and `PUT .../entries` answer
409 `timetable.teacher_unavailable` with the slots in the problem's `unavailable` member, and the request's
`acknowledgeUnavailable: true` places the lesson anyway (the school agreed with the teacher). A clash is always checked first and
is never overridden. A teacher who already teaches the lesson being changed in the same weekday and period is not reported again
(changing a room of an acknowledged lesson stays quiet); the generator ignores the flag (it never places such a lesson).

## Data governance (M21b)

`application/TimetableDataSubject` is the module's `PersonalDataHook`. A timetable holds no child's data (a lesson belongs to a class).
Export (staff): the lessons they teach, the period targets given to them, the one-day changes that name them and the versions and plans
they published. Erasure changes nothing and answers `LEGAL_RECORD`: removing a teacher from a published lesson is the school's
decision, not an erasure's; the rows name an id whose account is anonymized and whose staff record is stripped.
The periods a teacher cannot teach (`teacher_unavailability`, M38) are exported and, on erasure, deleted (they are the teacher's own
constraint, not the schedule); a manager's id on another teacher's period is cleared. A generator job keeps only the id of who asked
(`PERSON_TABLES_COVERED_ELSEWHERE`).
