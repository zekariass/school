-- M42 follow-up 2 (provisional number: renumbered at merge): the day-before reminder to the guardians of the students who sit an online exam.
-- guardian_reminded_for holds the opening time the guardians were last reminded of. A sitting is due while it differs from opens_at, so a
-- reschedule re-arms the reminder (the new time differs) and a cancelled sitting is never due. The notification itself stays idempotent per
-- guardian and (sitting, opening time) through alreadyNotified; the column only keeps the minute job from re-reading every upcoming exam's
-- guardians on every pass. The existing partial index ix_exam_sittings_open_notice (opens_at, SCHEDULED, not yet opened) serves the scan.
alter table exam_sittings
  add column guardian_reminded_for timestamptz;
