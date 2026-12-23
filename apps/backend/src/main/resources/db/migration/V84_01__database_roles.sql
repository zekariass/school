-- U-52 · database integrity: the runtime role and the retention purge out of the runtime role's reach (Database_Design §1 "Database
-- roles", §4.19; docs/ops/Runbook.md section 6.1; docs/as-built/U-52.md).
--
--   * Two roles. The MIGRATION role is whoever runs Flyway (the migrate job, the local profile, the tests): it owns the schema and
--     every object. The RUNTIME role is the group school_runtime (NOLOGIN); the API connects with a login that is a member of it
--     (DB_USERNAME; provisioned by the migrate job from DB_RUNTIME_USERNAME/DB_RUNTIME_PASSWORD, system.database.RuntimeLogin).
--     The runtime role reads and writes rows and does nothing else: no DDL, no TRUNCATE, no ownership, so it cannot drop or
--     disable a trigger, create or detach a partition, or set session_replication_role. Grants on tables created later come from
--     ALTER DEFAULT PRIVILEGES of the migration role.
--   * The history tables: UPDATE and DELETE revoked from the runtime role where a trigger refuses every change (the *_append_only
--     functions), DELETE revoked where a guard trigger lets only a retention purge delete. The triggers stay as the first wall
--     (they also stop the owner, who is not subject to privileges).
--   * The retention purge. Until now a DELETE passed when the transaction had set the custom setting school.retention_purge, which
--     any role may set. Now it passes only while retention_purge_active() is true: a row of retention_purge_marks for the current
--     transaction, a table only the migration role can write. The marks are opened and closed inside SECURITY DEFINER functions
--     owned by the migration role (purge_*), one per purged ledger, each with the fixed predicate its retention job or erasure
--     used; the runtime role may execute those and nothing else, and every purge that removed rows writes an audit row the runtime
--     role cannot change. A cascade does not open the hatch either (it runs as the table owner but needs the mark too).
--   * audit_logs partitions: only the owner of audit_logs may create one, so the monthly job calls audit_logs_ensure_partition
--     (SECURITY DEFINER), which creates exactly one month and leaves the runtime role insert and select on it.
--   * messages are NOT made append-only: editing and deleting a message are features (owner decision, docs/as-built/U-52.md).

-- 1. The runtime group role -------------------------------------------------------------------------------------------------
do $$
begin
  if not exists (select 1 from pg_roles where rolname = 'school_runtime') then
    begin
      create role school_runtime nologin;
    exception when insufficient_privilege then
      raise exception 'The role school_runtime does not exist and % may not create it. Create it once as an administrator '
                      '(create role school_runtime nologin; docs/ops/Runbook.md section 6.1), then run the migrations again.',
                      current_user;
    end;
  end if;
  if exists (select 1 from pg_roles where rolname = 'school_runtime'
             and (rolsuper or rolbypassrls or rolcreaterole or rolcreatedb or rolreplication)) then
    raise exception 'The role school_runtime must not be a superuser or hold CREATEROLE, CREATEDB, REPLICATION or BYPASSRLS';
  end if;
end
$$;

-- The schema: usage only. (PostgreSQL 15 and later already deny CREATE to PUBLIC on a new database; an older one is fixed here.)
revoke create on schema public from public;
grant usage on schema public to school_runtime;

-- 2. The retention hatch, out of the runtime role's reach ---------------------------------------------------------------------
-- One row while a purge function runs, keyed by the transaction. Empty outside a purge (the function deletes its row, an error
-- rolls it back). Nobody but the owner has any privilege on it.
create table retention_purge_marks (
  xid        xid8 primary key,
  job        text not null check (job ~ '^[a-z][a-z0-9_.]{2,63}$'),
  opened_at  timestamptz not null default now()
);

-- Read by every append-only trigger: true only inside a purge function of this transaction.
create function retention_purge_active() returns boolean
  language sql volatile security definer set search_path = pg_catalog, public, pg_temp as $$
  select exists (select 1 from public.retention_purge_marks where xid = pg_current_xact_id_if_assigned())
$$;

-- Owner only (not granted): used by the purge functions, and by an operator holding the migration role for a manual purge.
create function retention_purge_begin(p_job text) returns void
  language plpgsql set search_path = pg_catalog, public, pg_temp as $$
begin
  if exists (select 1 from public.retention_purge_marks where xid = pg_current_xact_id()) then
    raise exception 'a retention purge is already open in this transaction';
  end if;
  insert into public.retention_purge_marks (xid, job) values (pg_current_xact_id(), p_job);
end;
$$;

create function retention_purge_end() returns void
  language sql set search_path = pg_catalog, public, pg_temp as $$
  delete from public.retention_purge_marks where xid = pg_current_xact_id()
$$;

-- The audit row of a purge that removed rows: the function and the count, never an id of a person or any text.
create function retention_purge_record(p_table text, p_function text, p_rows integer) returns void
  language sql set search_path = pg_catalog, public, pg_temp as $$
  insert into public.audit_logs (action, outcome, target_type, metadata)
  select 'retention.purge', 'SUCCESS', p_table, jsonb_build_object('function', p_function, 'rows', p_rows)
  where p_rows > 0
$$;

-- Every trigger function that honoured the old setting now asks retention_purge_active() instead. The functions are rewritten in
-- place from their own definition; any other form of the old test stops the migration.
do $$
declare
  f record;
  def text;
begin
  for f in select p.oid from pg_proc p
           where p.pronamespace = 'public'::regnamespace and p.prosrc like '%school.retention_purge%' loop
    def := pg_get_functiondef(f.oid);
    def := replace(def, $old$coalesce(current_setting('school.retention_purge', true), '') = 'on'$old$, 'public.retention_purge_active()');
    if position('school.retention_purge' in def) > 0 then
      raise exception 'unexpected form of the retention hatch in %', f.oid::regprocedure;
    end if;
    execute def;
  end loop;
end
$$;

-- 3. The purge functions: one per ledger, with the predicate of the job that purges it ------------------------------------------
-- SECURITY DEFINER, owned by the migration role, search_path pinned (pg_temp last). They do not re-check retention periods or legal
-- holds (the calling job does, as before); what they take away from the runtime role is any other delete or any update.

-- attendance (AttendanceLedgerErasure, a data-subject erasure): a student's check-ins outside the held schools, removals first
create function purge_attendance_checkins(p_student uuid, p_held_schools uuid[]) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_student is null or p_held_schools is null then
    raise exception 'purge_attendance_checkins: arguments are required';
  end if;
  perform public.retention_purge_begin('attendance.ledger_erasure');
  delete from public.attendance_checkin_removals where checkin_id in (
    select id from public.attendance_checkins where student_id = p_student and not (school_id = any(p_held_schools)));
  delete from public.attendance_checkins where student_id = p_student and not (school_id = any(p_held_schools));
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('attendance_checkins', 'purge_attendance_checkins', n);
  return n;
end;
$$;

-- classroom (ClassroomRetention): the presence rows of rooms past their retention
create function purge_classroom_presence(p_rooms uuid[]) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_rooms is null then
    raise exception 'purge_classroom_presence: arguments are required';
  end if;
  perform public.retention_purge_begin('classroom.retention');
  delete from public.classroom_presence where seat_id in (select id from public.classroom_seats where room_id = any(p_rooms));
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('classroom_presence', 'purge_classroom_presence', n);
  return n;
end;
$$;

-- engagement (EngagementLedgerErasure, a data-subject erasure): a student's points outside the held schools
create function purge_point_transactions(p_student uuid, p_held_schools uuid[]) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_student is null or p_held_schools is null then
    raise exception 'purge_point_transactions: arguments are required';
  end if;
  perform public.retention_purge_begin('engagement.ledger_erasure');
  delete from public.point_transactions where student_id = p_student and not (school_id = any(p_held_schools));
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('point_transactions', 'purge_point_transactions', n);
  return n;
end;
$$;

-- grading (GradingRetention): the amendments of a student's results in a school
create function purge_result_amendments(p_student uuid, p_school uuid) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_student is null or p_school is null then
    raise exception 'purge_result_amendments: arguments are required';
  end if;
  perform public.retention_purge_begin('grading.retention');
  delete from public.result_amendments where student_id = p_student and school_id = p_school;
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('result_amendments', 'purge_result_amendments', n);
  return n;
end;
$$;

-- lesson plans (LessonPlanRetention): one plan; its revisions and reviews go with it (on delete cascade, inside the hatch)
create function purge_lesson_plan(p_plan uuid) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_plan is null then
    raise exception 'purge_lesson_plan: arguments are required';
  end if;
  perform public.retention_purge_begin('lessonplans.retention');
  delete from public.lesson_plans where id = p_plan;
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('lesson_plans', 'purge_lesson_plan', n);
  return n;
end;
$$;

-- moderation (ModerationRetention): the actions of one case
create function purge_moderation_actions(p_case uuid) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_case is null then
    raise exception 'purge_moderation_actions: arguments are required';
  end if;
  perform public.retention_purge_begin('moderation.retention');
  delete from public.moderation_actions where case_id = p_case;
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('moderation_actions', 'purge_moderation_actions', n);
  return n;
end;
$$;

-- portfolio (PortfolioRetention, also the portfolio erasure): the history of one item
create function purge_portfolio_approvals(p_item uuid) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_item is null then
    raise exception 'purge_portfolio_approvals: arguments are required';
  end if;
  perform public.retention_purge_begin('portfolio.retention');
  delete from public.portfolio_approvals where item_id = p_item;
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('portfolio_approvals', 'purge_portfolio_approvals', n);
  return n;
end;
$$;

-- portfolio (PortfolioRetention): the history of one collection
create function purge_portfolio_collection_approvals(p_collection uuid) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_collection is null then
    raise exception 'purge_portfolio_collection_approvals: arguments are required';
  end if;
  perform public.retention_purge_begin('portfolio.retention');
  delete from public.portfolio_collection_approvals where collection_id = p_collection;
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('portfolio_collection_approvals', 'purge_portfolio_collection_approvals', n);
  return n;
end;
$$;

-- report cards (ReportCardsRetention, also their erasure): a student's issued documents in a school, in one statement
create function purge_school_documents(p_student uuid, p_school uuid) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_student is null or p_school is null then
    raise exception 'purge_school_documents: arguments are required';
  end if;
  perform public.retention_purge_begin('reportcards.retention');
  delete from public.school_documents where student_id = p_student and school_id = p_school;
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('school_documents', 'purge_school_documents', n);
  return n;
end;
$$;

-- safeguarding (SafeguardingRetention): the notes of one incident
create function purge_safeguarding_incident_notes(p_incident uuid) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_incident is null then
    raise exception 'purge_safeguarding_incident_notes: arguments are required';
  end if;
  perform public.retention_purge_begin('safeguarding.retention');
  delete from public.safeguarding_incident_notes where incident_id = p_incident;
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('safeguarding_incident_notes', 'purge_safeguarding_incident_notes', n);
  return n;
end;
$$;

-- sms (SmsRetention): the oldest delivery rows before a moment, at most p_limit (1 to 10000) per call
create function purge_sms_delivery_attempts(p_older_than timestamptz, p_limit integer) returns integer
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  n integer;
begin
  if p_older_than is null or p_limit is null or p_limit < 1 or p_limit > 10000 then
    raise exception 'purge_sms_delivery_attempts: arguments are required (limit 1 to 10000)';
  end if;
  perform public.retention_purge_begin('sms.retention');
  delete from public.sms_delivery_attempts where id in (
    select id from public.sms_delivery_attempts where occurred_at < p_older_than order by occurred_at limit p_limit);
  get diagnostics n = row_count;
  perform public.retention_purge_end();
  perform public.retention_purge_record('sms_delivery_attempts', 'purge_sms_delivery_attempts', n);
  return n;
end;
$$;

-- 4. audit_logs partitions without ownership ---------------------------------------------------------------------------------
-- Creates the partition of the month that contains p_month (named audit_logs_yYYYYmMM, bounds in UTC) when it is missing and
-- returns its name. The runtime role keeps insert and select on it (through default privileges), never update or delete.
create function audit_logs_ensure_partition(p_month date) returns text
  language plpgsql security definer set search_path = pg_catalog, public, pg_temp as $$
declare
  first_day date;
  name text;
begin
  if p_month is null or p_month < date '2000-01-01' or p_month >= date '3000-01-01' then
    raise exception 'audit_logs_ensure_partition: a month between 2000 and 2999 is required';
  end if;
  first_day := date_trunc('month', p_month)::date;
  name := 'audit_logs_y' || to_char(first_day, 'YYYY') || 'm' || to_char(first_day, 'MM');
  execute format('create table if not exists public.%I partition of public.audit_logs for values from (%L) to (%L)', name,
                 first_day::timestamp at time zone 'UTC', (first_day + interval '1 month')::timestamp at time zone 'UTC');
  execute format('revoke update, delete, truncate on public.%I from school_runtime', name);
  return name;
end;
$$;

-- 5. Privileges of the runtime role ------------------------------------------------------------------------------------------
-- Rows of every table, the sequences (identity and serial columns), and the same for every table created later by the
-- migration role. Never TRUNCATE, REFERENCES or TRIGGER; never ownership.
grant select, insert, update, delete on all tables in schema public to school_runtime;
grant usage, select on all sequences in schema public to school_runtime;
alter default privileges in schema public grant select, insert, update, delete on tables to school_runtime;
alter default privileges in schema public grant usage, select on sequences to school_runtime;

-- Flyway's history: read only (the deployed API validates it).
revoke insert, update, delete on flyway_schema_history from school_runtime;
-- The hatch: nothing.
revoke all on retention_purge_marks from school_runtime;

-- Tables whose trigger refuses every UPDATE and lets a DELETE through only inside a purge: no UPDATE, no DELETE.
revoke update, delete on
  account_lock_actions, attendance_checkin_removals, attendance_checkins, audit_logs, classroom_presence, consent_records,
  lesson_plan_reviews, lesson_plan_revisions, moderation_actions, payment_allocations, payment_reversals,
  payment_settlement_reports, payment_transactions, point_transactions, portfolio_approvals, portfolio_collection_approvals,
  result_amendments, safeguarding_incident_notes, school_settlement_entries, sms_delivery_attempts,
  staff_attendance_corrections, student_fee_credits, tutor_wallet_entries
  from school_runtime;
-- Tables whose guard trigger allows some updates (a status moving forward, a one-time void, a counter) but never a delete outside a
-- purge: no DELETE.
revoke delete on
  cash_session_counts, cash_sessions, fee_credit_applications, fee_credit_returns, manual_payments, payment_discrepancies,
  payment_settlement_lines, plan_price_tiers, plan_prices, platform_invoice_payments, platform_invoices, receipts,
  school_billing_discounts, school_documents, school_payout_lines, support_access_sessions
  from school_runtime;
-- Every existing partition of audit_logs (privileges of a partition are its own when it is named directly).
do $$
declare
  part regclass;
begin
  for part in select inhrelid::regclass from pg_inherits where inhparent = 'public.audit_logs'::regclass loop
    execute format('revoke update, delete, truncate on %s from school_runtime', part);
  end loop;
end
$$;

-- Functions: the hatch helpers are the owner's; the runtime role may test the hatch, run the purges and create audit partitions.
revoke all on function retention_purge_begin(text), retention_purge_end(), retention_purge_record(text, text, integer) from public;
revoke all on function retention_purge_active() from public;
grant execute on function retention_purge_active() to school_runtime;
revoke all on function
  purge_attendance_checkins(uuid, uuid[]), purge_classroom_presence(uuid[]), purge_point_transactions(uuid, uuid[]),
  purge_result_amendments(uuid, uuid), purge_lesson_plan(uuid), purge_moderation_actions(uuid), purge_portfolio_approvals(uuid),
  purge_portfolio_collection_approvals(uuid), purge_school_documents(uuid, uuid), purge_safeguarding_incident_notes(uuid),
  purge_sms_delivery_attempts(timestamptz, integer), audit_logs_ensure_partition(date)
  from public;
grant execute on function
  purge_attendance_checkins(uuid, uuid[]), purge_classroom_presence(uuid[]), purge_point_transactions(uuid, uuid[]),
  purge_result_amendments(uuid, uuid), purge_lesson_plan(uuid), purge_moderation_actions(uuid), purge_portfolio_approvals(uuid),
  purge_portfolio_collection_approvals(uuid), purge_school_documents(uuid, uuid), purge_safeguarding_incident_notes(uuid),
  purge_sms_delivery_attempts(timestamptz, integer), audit_logs_ensure_partition(date)
  to school_runtime;
