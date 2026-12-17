-- M42 follow-up 2 (provisional number: renumbered at merge): the day-before reminder to the guardians of the students who sit an online exam.
-- guardian_reminded_for holds the opening time the guardians were last reminded of. A sitting is due while it differs from opens_at, so a
-- reschedule re-arms the reminder (the new time differs) and a cancelled sitting is never due. The notification itself stays idempotent per
-- guardian and (sitting, opening time) through alreadyNotified; the column only keeps the minute job from re-reading every upcoming exam's
-- guardians on every pass. The existing partial index ix_exam_sittings_open_notice (opens_at, SCHEDULED, not yet opened) serves the scan.
alter table exam_sittings
  add column guardian_reminded_for timestamptz;

-- M42 follow-up 6: a platform-curated bank may be meant for one country and/or one education system. Both are null for a bank that every school
-- may browse; a school sees a platform bank only when each non-null value equals the school's own country_code / education_system_id. School banks
-- never carry either (they are the school's own).
alter table question_banks
  add column country_code char(2) references countries,
  add column education_system_id uuid references education_systems,
  add constraint ck_question_banks_scope check (school_id is null or (country_code is null and education_system_id is null));
create index ix_question_banks_platform_scope on question_banks (country_code, education_system_id) where school_id is null;
