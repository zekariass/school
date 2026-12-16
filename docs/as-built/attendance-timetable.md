**As built: attendance and the timetable, the link of per-period rolls (16 Dec 2026; backend, web and phone; no migration; branch `attendance/timetable-link`).** The open follow-up of M7d with M37 (U-18, U-37 item 2). The timetable stays off until a school switches it on (feature `timetable`); a school without a published timetable, or a class that is in none, behaves exactly as before.

**No migration.** A roll is still one row per class, date and slot with an optional `subject_id`. The lesson behind a period roll is not stored (`attendance_sessions.timetable_entry_id` of the plan is **not** added): class, date and slot name the lesson in the immutable published version, and a column would tie an attendance table to a timetable table across the module border. If a report ever needs "which lesson", add it then.

## The slot rule (`attendance.application.AttendanceSlots`, the one place)

For a class and a school-local date, `slots` are:

1. **No published timetable for the class that day** (feature off, no PUBLISHED or SUPERSEDED version applies to the date, or the class has no lesson in it at all, or the class is archived): the school's `attendance.slots`, exactly as before.
2. **A timetabled class:** the school's slots that are not periods (DAY, AM, PM) stay, in their configured order, then the periods `Pn` (n = the bell period's number) of the class's lessons of that day, ascending. The school's own P1..P8 are replaced by the lessons': a school that enabled P1 and P2 but has lessons in P1 and P3 on Monday offers `DAY, P1, P3`. Rules inside it:
   - a **cancelled** lesson (override `CANCELLED`) is not offered; a **substituted** or **room-changed** one is;
   - a bell period beyond the eighth has no slot code and is not offered (the bell schedule allows up to 20; the roll model has P1..P8);
   - a slot that **already has a roll** for the class and date stays offered whatever the timetable says, so a roll taken before the timetable was published, or for a lesson cancelled later, can still be read and corrected;
   - a day without lessons (weekend, a weekday the class has none) offers the whole-day slots only. Holidays are not part of the timetable: a lesson on a holiday is offered until somebody cancels it by an override. If nothing is left (a school that takes attendance **only** per period, on a day without lessons) the configured slots are offered, so a make-up roll can still be taken;
   - the whole-day slots come first, so the default slot of a request without one (`slots.first`) does not change for a school that has DAY.
3. The same list is used by `GET` and `PUT .../classes/{c}/attendance`, the offline `ATTENDANCE_MARK` operation (same `RollService.write`), the QR class code (`POST .../qr-sessions`, opened for today) and the QR check-in (`markFromCheckin`): a slot that is not offered is 400 `attendance.slot_not_enabled` on all of them. The dashboard and the period report still use the school's configured slots (see follow-ups).

## The subject rule

- A **new roll** of a lesson's period takes the lesson's subject. A write that names no subject creates it for the lesson's; naming the lesson's own subject is accepted without asking the class's `class_subjects` (the timetable already checked it when the lesson was placed, and the subject may have been retired since); naming **another** subject for a new roll is 409 `attendance.subject_mismatch` and writes nothing.
- A roll **keeps the subject it was created with** (unchanged: a different subject is 409 `attendance.subject_mismatch`). A roll that exists without a subject (taken before the timetable, or freely) is **never given** the lesson's subject later. A roll taken for another subject keeps it.
- `GET .../attendance` answers, for a period roll that does not exist yet, the lesson's `subjectId` and `subjectName` (so clients show the subject and need not choose one); once the roll exists, its own.
- A class code opened for a period (`qr-sessions`) carries the lesson's subject unless the teacher named one; the check-in creates the roll with it.
- New in the roll view: `periods` (`AttendancePeriod`: `slot`, `periodNo`, `subjectId`, `subjectName`, `startsAt`, `endsAt`, `state` SCHEDULED, SUBSTITUTED or ROOM_CHANGED, `mine` (the caller teaches it that day), `taken` (a roll exists)); empty without a timetable. The roll's `slots` list stays the list of slot codes.

## Who may take a roll: unchanged

The lesson decides **nothing** about access. Reading and taking a roll are still `AttendanceAccess.readableClass` / `takeableClass` (the class's ACTIVE teachers, assistants only while `attendance.assistants_can_take`, class managers, `school.attendance.manage`/`read`). The lesson's teacher takes the period's roll **because** they already teach the class; another teacher of the class (the subject teacher on the lead's period) still may; a teacher of another class still gets 404, a student or guardian 403. In particular **a substitute who is not a teacher of the class cannot see or take the roll** of the lesson they cover (404): widening that needs a `ClassAccess` rule in `academic` (a covering rule by date), which is not ours to add here. "My lessons" lists the covered lesson with `canTake: false` so the phone does not offer a button that would fail.

## "My lessons today" (`AttendanceLessons`, `GET /api/v1/schools/{schoolId}/attendance/my-lessons?date=`)

`MyLessons { date, timeZone, lessons[] }`, each `MyLesson { classId, className, slot, periodNo, subjectId, subjectName, startsAt, endsAt, state, taken, marked, canTake }`. The date defaults to the school's today (school zone, never the server's) and obeys the roll's window (409 `attendance.date_in_future` beyond the one-hour tolerance, 400 `attendance.date_too_old` after 400 days). It answers about the caller only (`PublishedLessons.taughtOn`: teacher of the lesson, or the substitute who takes it over; a lesson handed over is no longer the usual teachers'; cancelled lessons and periods beyond 8 are left out), so any person who can see the school gets 200 (an empty list for whoever teaches nothing, and without a published timetable or with the feature off) and everybody else 404. `taken` and `marked` come from the roll that exists for class, date and slot; `canTake` is the `takeableClass` rule without its errors (`AttendanceAccess.mayTake`). No class list, no student, no name of another teacher. It is in `AuthorizationMatrixTest` ("GET attendance my lessons").

## Port (`timetable.PublishedLessons`, additive)

`classDay(schoolId, classId, date)` returns `ClassDay(timetabled, lessons)` and `taughtOn(schoolId, teacherId, date)` returns `DayLesson`s (`entryId, date, periodNo, classId, className, subjectId, subjectName, startAt, endAt, timeZone, state, teacherIds`); `DayLesson.teacherIds` are the people who teach it that day (the lesson's teachers, or the substitute alone). Both read through `LessonQueries`; "timetabled" is one `exists` over the versions that apply on the date and the class's entries. `ledBy` (M39) is unchanged. Attendance imports only the top-level `com.nemaz.school.timetable` package (`ModularityTest`).

## Web (`apps/web`, school workspace, class page, Attendance tab)

- `lib/attendance/periods.ts`: `lessonOf(periods, slot)`, `formatLessonTimes` (times in the roll's zone, never the browser's), `subjectEditable(roll, lesson)`: with a lesson the subject is **fixed** (no chooser).
- `DateSlotBar`: with `periods` the roll-call choices read "Period 1 · Maths · 08:00 – 08:45" (`school.attendance.slot.withLesson`). `PeriodPickers`: the lesson's subject and times appear as fixed text with the hint `school.attendance.periods.fromTimetable`; `subjectForWrite` names none for a new roll, so the API gives it the lesson's.
- No new screen: "my lessons today" is a phone feature (the web has the timetable's own "my day" screen).

## Phone (`apps/mobile`)

- The roll snapshot carries `periods` (slot, period number, subject id and name, times, state: ids, codes, a catalogue name and instants; **nothing about a child**) and the offline copy of a roll keeps them (`rollToCache`/`rollFromCache`, malformed lessons are dropped, an older copy reads as none). `DateSwitcher` chips show the subject and times in the roll's zone (`lib/attendance/period-time.ts`, `Intl` with an explicit `timeZone`).
- **Offline slots:** the per-class `rollmeta` entry now also remembers the date its slots were read for and whether they came from a timetable (`date`, `timetabled`). With a timetable the slots of a day are that day's lessons, so for **another day** the offline roll built from the class list offers the whole-day slots only (`slotsKnownFor`); an offline period roll of another day is "needs a connection". For the same day the cached slots are used. A queued edit of a period roll carries the roll's subject id (the lesson's) as before; one that carries none is given the lesson's by the server.
- **Teacher home:** the Classes tab shows `TodaysLessons` ("Today's lessons", one row per lesson the teacher may take: period, subject, class, times, "Take attendance" / "Roll taken" / "You are covering"; a tap opens the roll of that class and slot). It reads `GET .../attendance/my-lessons` per school the teacher teaches in, memory only (`attendance` query root, `gcTime` five minutes), and shows nothing without a timetable, a lesson, or a connection. Catalog keys `mobile.attendance.today.*` and `mobile.attendance.slot.withLesson` (plural-free, en and am; the Amharic is for native review).

## Tests

- `AttendanceTimetableApiTest` (11): slots without a published timetable (and with a draft only), slots from the lessons of the day (Monday, Wednesday, Tuesday, Saturday, a date before the version), the lesson's subject on a new roll and the mismatches, a roll taken before the timetable stays on offer, a cancelled lesson and a substituted one (my lessons for the substitute, none for the usual teacher, no widened access), my lessons with the state of the roll and the date windows, the feature switched off, who may take the roll (unchanged), the offline `ATTENDANCE_MARK` operation (P3 applied with the lesson's subject, P2 REJECTED), the class code for a period (lesson subject), school-local dates (01:30 Monday in Addis is still Sunday in UTC). The matrix case for `my-lessons` is in `AuthorizationMatrixTest`.
- Web: `periods.test.ts`, `attendance.test.tsx`. Phone: `roll-model.test.ts`, `roll-load.test.ts`, `cache.test.ts`, `period-time.test.ts`.

## Follow-ups

1. **Substitute teachers cannot take the roll of the lesson they cover** unless they teach the class (see above): a `ClassAccess` rule in `academic` for "the substitute of a lesson of that class on that date" (read the roster and take that slot's roll only), with its own tests, is the next small slice; then `canTake` of my-lessons follows by itself.
2. The **dashboard and the period report** list the school's configured slots; for a timetabled school they do not know "classes expected in P3". A timetable-aware "lessons without a roll" view (per lesson of the day, who has not taken it) is the natural report (U-18).
3. `attendance_sessions.timetable_entry_id` (not stored, see above) if a report needs the lesson.
4. Holidays are not in the timetable: a lesson on a school holiday is offered unless cancelled (an override per lesson). A bulk "no lessons on this date" belongs to the timetable or the academic calendar.
5. The Amharic texts of this slice need a native speaker.
6. Not tried on a device or against a live phone build (U-23 applies): the period chips, the Classes-tab card and the offline period roll were checked by vitest, the type checker and lint only.
