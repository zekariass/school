-- M42 follow-up: the notices of an online exam that opened and of one that closed (provisional number: renumbered at merge).
-- The status of a sitting is derived from the clock, so no event marks those two moments: the minute job of the grading module tells the
-- class's students once per sitting and writes the time here, so a pass looks only at sittings it has not told yet and a sitting that is
-- never announced (nobody in the class) does not occupy the job. The notification itself stays idempotent per person (alreadyNotified).
alter table exam_sittings
  add column opened_notified_at timestamptz,
  add column closed_notified_at timestamptz;

create index ix_exam_sittings_open_notice on exam_sittings (opens_at) where status = 'SCHEDULED' and opened_notified_at is null;
create index ix_exam_sittings_close_notice on exam_sittings (closes_at) where status = 'SCHEDULED' and closed_notified_at is null;
