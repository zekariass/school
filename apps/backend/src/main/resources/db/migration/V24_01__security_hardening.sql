-- M15d · backend security hardening (Database_Design §4.3, §4.6, §4.18, §4.19 "As built (M15d)").
--
--   * login_code_failure_counters (identity): the database-side limit of student class-code sign-in. Failed attempts are
--     counted per fixed 15-minute window, per client address bucket (an IPv4 address, or the /64 network of an IPv6 address)
--     and per code prefix (the first five letters and digits). Keys are stored only as HMAC-SHA256 with the sign-in pepper
--     (identity.CodeHasher, purposes 'login-code-guard-address' and 'login-code-guard-prefix'): never an address or a code.
--     Checked and written in the transaction that looks the code up, so it holds whatever state the Redis limits are in.
--     Rows older than a day are purged by identity.purge.
--   * Append-only guards: consent_records (UPDATE was already refused; DELETE now too), audit_logs and point_transactions
--     refuse UPDATE, DELETE and TRUNCATE. A DELETE is let through only inside a transaction that set the transaction-local
--     setting school.retention_purge = 'on' (the retention escape hatch of moderation_actions and the other append-only
--     tables); an UPDATE never is.
--   * audit_logs is partitioned: a row trigger created on the partitioned table is cloned to every partition, the existing
--     ones and every partition created or attached later (audit.application.AuditPartitionMaintenance), so the guard needs
--     no maintenance. Statement triggers (TRUNCATE) are not cloned: the TRUNCATE guard covers the partitioned table itself.
--   * What these triggers do not stop: the table owner and superusers can drop or disable a trigger, detach, drop or
--     truncate a partition, or set session_replication_role = replica (superuser). The deployment note on separate migration
--     and runtime roles is docs/ops/Runbook.md section 6.1 and docs/ops/db-roles.sql.

create table login_code_failure_counters (
  key_kind      text not null check (key_kind in ('ADDRESS', 'PREFIX')),
  key_hash      text not null check (key_hash ~ '^[0-9a-f]{64}$'),
  window_start  timestamptz not null,
  failures      integer not null default 0 check (failures >= 0),
  primary key (key_kind, key_hash, window_start)
);
create index ix_login_code_failure_window on login_code_failure_counters (window_start);

-- consent_records: UPDATE and DELETE refused (DELETE only for the retention escape hatch)
create or replace function consent_records_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'consent_records is append-only';
end;
$$;
drop trigger tr_consent_records_append_only on consent_records;
create trigger tr_consent_records_append_only before update or delete on consent_records
  for each row execute function consent_records_append_only();

-- audit_logs (partitioned: the row trigger is cloned to every partition)
create function audit_logs_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'audit_logs is append-only';
end;
$$;
create trigger tr_audit_logs_append_only before update or delete on audit_logs
  for each row execute function audit_logs_append_only();

-- point_transactions: an undo is a REVERSAL row, never a change
create function point_transactions_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'point_transactions is append-only';
end;
$$;
create trigger tr_point_transactions_append_only before update or delete on point_transactions
  for each row execute function point_transactions_append_only();

-- TRUNCATE skips row triggers: refuse it on the three tables
create function append_only_no_truncate() returns trigger language plpgsql as $$
begin
  raise exception '% is append-only', tg_table_name;
end;
$$;
create trigger tr_consent_records_no_truncate before truncate on consent_records
  for each statement execute function append_only_no_truncate();
create trigger tr_audit_logs_no_truncate before truncate on audit_logs
  for each statement execute function append_only_no_truncate();
create trigger tr_point_transactions_no_truncate before truncate on point_transactions
  for each statement execute function append_only_no_truncate();
