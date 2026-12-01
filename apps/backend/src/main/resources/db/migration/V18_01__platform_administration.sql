-- M13d-a · platform administration (Database_Design §4.3 and §4.19 "As built (M13d-a)", docs/Safeguarding_Rules.md S7):
-- the history of platform account locks, the time-boxed support access sessions and the last result of every scheduled job.
--
--   * account_lock_actions (identity): one row per lock or unlock of an account, from the platform endpoints or from a
--     moderation case decision. The note is free text of platform staff and lives ONLY here: never in audit metadata, events
--     or logs. Append-only (a trigger refuses UPDATE and DELETE; a future erasure job may delete with the transaction-local
--     setting school.retention_purge = 'on', like moderation_actions).
--   * support_access_sessions (platformadmin): a support agent's read-only, audited window on one account, opened with a
--     reason code and a mandatory reason, closed by the agent or by time (at most 60 minutes, never extended). Only the
--     close time, the read counter and the last read time may change (trigger).
--   * scheduled_job_runs (system): the last start, finish, outcome and exception class (never the message) of each
--     @SchedulerLock job, written by system.scheduling.ScheduledJobRunRecorder.

create table account_lock_actions (
  id                  uuid primary key default uuidv7(),
  user_id             uuid not null references users,
  actor_id            uuid not null references users,
  action              text not null check (action in ('LOCK', 'UNLOCK')),
  reason_code         text not null check (reason_code in ('SAFEGUARDING', 'ABUSE', 'COMPROMISED', 'SCHOOL_REQUEST', 'LEGAL',
                                                           'OTHER', 'MODERATION_CASE')),
  note                text check (note is null or char_length(note) between 1 and 500),
  -- the case whose decision locked or unlocked the account (no foreign key: cases are purged by their own retention job)
  moderation_case_id  uuid,
  occurred_at         timestamptz not null default now(),
  check ((reason_code = 'MODERATION_CASE') = (moderation_case_id is not null))
);
create index ix_account_lock_actions_user on account_lock_actions (user_id, occurred_at desc, id desc);
create index ix_account_lock_actions_actor on account_lock_actions (actor_id);

create function account_lock_actions_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'account_lock_actions is append-only';
end;
$$;
create trigger tr_account_lock_actions_append_only before update or delete on account_lock_actions
  for each row execute function account_lock_actions_append_only();

create table support_access_sessions (
  id                  uuid primary key default uuidv7(),
  agent_id            uuid not null references users,
  target_user_id      uuid not null references users,
  reason_code         text not null check (reason_code in ('SIGN_IN_PROBLEM', 'NOTIFICATIONS', 'SCHOOL_REQUEST',
                                                           'ACCOUNT_STATUS', 'OTHER')),
  reason              text not null check (char_length(reason) between 10 and 500),
  opened_at           timestamptz not null,
  expires_at          timestamptz not null,
  closed_at           timestamptz,
  read_count          int not null default 0 check (read_count >= 0),
  last_read_at        timestamptz,
  check (agent_id <> target_user_id),
  check (expires_at > opened_at and expires_at <= opened_at + interval '60 minutes'),
  check (closed_at is null or closed_at >= opened_at)
);
create index ix_support_sessions_time on support_access_sessions (opened_at desc, id desc);
create index ix_support_sessions_agent on support_access_sessions (agent_id, opened_at desc);
create index ix_support_sessions_target on support_access_sessions (target_user_id, opened_at desc);

-- Nothing about who opened which session, on whom, why and when may change after the fact: only closing it once and counting
-- its reads. Rows are never deleted (oversight by platform administrators).
create function support_access_sessions_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    raise exception 'support_access_sessions rows are never deleted';
  end if;
  if new.id <> old.id or new.agent_id <> old.agent_id or new.target_user_id <> old.target_user_id
     or new.reason_code <> old.reason_code or new.reason <> old.reason or new.opened_at <> old.opened_at
     or new.expires_at <> old.expires_at
     or (old.closed_at is not null and new.closed_at is distinct from old.closed_at)
     or new.read_count < old.read_count then
    raise exception 'support_access_sessions: only closed_at (once), read_count and last_read_at may change';
  end if;
  return new;
end;
$$;
create trigger tr_support_access_sessions_guard before update or delete on support_access_sessions
  for each row execute function support_access_sessions_guard();

create table scheduled_job_runs (
  name                varchar(64) primary key,        -- the @SchedulerLock name, e.g. notifications.retry-deliveries
  last_started_at     timestamptz,
  last_finished_at    timestamptz,
  last_outcome        text check (last_outcome is null or last_outcome in ('SUCCESS', 'FAILURE')),
  last_error_class    text check (last_error_class is null or char_length(last_error_class) <= 200),
  last_duration_ms    bigint check (last_duration_ms is null or last_duration_ms >= 0),
  runs_total          bigint not null default 0,
  failures_total      bigint not null default 0
);
