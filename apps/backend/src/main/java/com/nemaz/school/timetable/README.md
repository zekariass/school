# Timetable module (`com.nemaz.school.timetable`, M37a)

The school timetable, built by hand (D40: no generator), versioned, clash-free by database constraint and shipped **switched off**.
Rule sources: `docs/Database_Design.md` §4.30, spec §134.1, `docs/Spec_Review.md` D29 and D40, `docs/as-built/M37a.md`.

## Switches

| What | Where |
|---|---|
| Feature flag `timetable` (default **off**; entitled from `SCHOOL_BASIC`, so a school needs a plan and a flag) | `R__20_definitions.sql` (`-- t2 timetable`), `R__30_subscription_plans.sql` |
| Permission `school.timetable.manage` (platform, country, organization and school administrators) | `Permissions.SCHOOL_TIMETABLE_MANAGE`, `R__40_roles_permissions.sql` |
| Setting `timetable.notify_guardians` (default on) | `R__20_definitions.sql` |
| Notification types `TIMETABLE_PUBLISHED`, `TIMETABLE_LESSON_CHANGED` | `R__50_notification_types.sql`, both message bundles |
| Calendar source `TIMETABLE` | `application.TimetableCalendarSource` |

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

## Not here (yet)

The annual academic plan (M37b), rolls from timetable entries in `attendance` (`attendance_sessions.timetable_entry_id`), a home room
for a class, teacher and room constraints, a generator (D40), web and phone screens, and retention or erasure hooks (M21).
