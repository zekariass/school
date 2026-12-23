-- Database roles of a deployment (U-52; docs/ops/Runbook.md section 6.1). The migrations do the normal work themselves:
-- the migration `database_roles` creates the group role school_runtime (when the migration role may create roles), grants it the
-- row privileges and sets the default privileges, and the migrate job creates the API's login from DB_RUNTIME_USERNAME and
-- DB_RUNTIME_PASSWORD. This script is for the cases the migrate job cannot handle by itself. Run the sections you need with psql,
-- as an administrator, connected to the application database. Every section is idempotent. Replace the REPLACE-ME values.
--
--   A. The migration role may not create roles (a managed database whose admin role is not the schema owner): create the group
--      role BEFORE the first migrate that contains U-52.
--   B. The API's login, created by hand instead of by the migrate job (leave DB_RUNTIME_USERNAME unset in the migrate job then).
--   C. Optional hardening: move ownership of the schema from the bootstrap superuser to a NON-superuser owner, and migrate as it.
--   D. Repair: re-apply the runtime privileges (after a restore with --no-privileges, or if the migrations ever ran as a role other
--      than the owner of the tables). Same statements as the migration.
--   E. Check.

\set ON_ERROR_STOP on

-- A. The group role ------------------------------------------------------------------------------------------------------------
do $$
begin
  if not exists (select 1 from pg_roles where rolname = 'school_runtime') then
    create role school_runtime nologin;
  end if;
end
$$;
-- On PostgreSQL 16 and later a non-superuser migration role also needs to be able to add members (section B or the migrate job):
-- grant school_runtime to <migration role> with admin option, inherit false, set false;

-- B. The API's login (instead of the migrate job's DB_RUNTIME_USERNAME/DB_RUNTIME_PASSWORD) ------------------------------------
-- Use \password school_app afterwards (it hashes on the client) rather than a PASSWORD literal, which a statement log could keep.
-- create role school_app login inherit nosuperuser nocreatedb nocreaterole noreplication nobypassrls;
-- \password school_app
-- grant school_runtime to school_app;

-- C. Optional: a non-superuser owner of the schema ------------------------------------------------------------------------------
-- The bundled kit migrates as the database container's superuser. To migrate as a non-superuser owner instead, create it, move
-- every object to it (object by object: REASSIGN OWNED cannot move objects of the bootstrap superuser), give it CREATEROLE (only
-- for the migrate job's login management; or create the login with section B) and put it in DB_MIGRATION_USERNAME.
-- create role school_owner login password 'REPLACE-ME' nosuperuser createrole nocreatedb;
-- do $$
-- declare
--   obj record;
-- begin
--   for obj in
--     select c.oid::regclass as name, c.relkind from pg_class c
--     where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'p', 'v', 'm', 'f', 'S')
--       and not c.relispartition
--       and not exists (select 1 from pg_depend d where d.objid = c.oid and d.classid = 'pg_class'::regclass
--                       and d.deptype in ('a', 'i') and c.relkind = 'S')
--       and not exists (select 1 from pg_depend d where d.objid = c.oid and d.deptype = 'e')
--   loop
--     execute format('alter %s %s owner to school_owner',
--                    case obj.relkind when 'v' then 'view' when 'm' then 'materialized view' when 'S' then 'sequence'
--                                     when 'f' then 'foreign table' else 'table' end, obj.name);
--   end loop;
--   for obj in select c.oid::regclass as name from pg_class c where c.relnamespace = 'public'::regnamespace and c.relispartition loop
--     execute format('alter table %s owner to school_owner', obj.name);
--   end loop;
--   for obj in select p.oid::regprocedure as name from pg_proc p where p.pronamespace = 'public'::regnamespace
--                and not exists (select 1 from pg_depend d where d.objid = p.oid and d.deptype = 'e') loop
--     execute format('alter function %s owner to school_owner', obj.name);
--   end loop;
-- end
-- $$;
-- alter schema public owner to school_owner;
-- grant school_runtime to school_owner with admin option, inherit false, set false;
-- Then run section D as school_owner (set role school_owner;) so that its default privileges exist too.

-- D. Repair: the runtime privileges (as the owner of the tables) -------------------------------------------------------------
revoke create on schema public from public;
grant usage on schema public to school_runtime;
grant select, insert, update, delete on all tables in schema public to school_runtime;
grant usage, select on all sequences in schema public to school_runtime;
alter default privileges in schema public grant select, insert, update, delete on tables to school_runtime;
alter default privileges in schema public grant usage, select on sequences to school_runtime;
revoke insert, update, delete on flyway_schema_history from school_runtime;
revoke all on retention_purge_marks from school_runtime;
revoke update, delete on
  account_lock_actions, attendance_checkin_removals, attendance_checkins, audit_logs, classroom_presence, consent_records,
  lesson_plan_reviews, lesson_plan_revisions, moderation_actions, payment_allocations, payment_reversals,
  payment_settlement_reports, payment_transactions, point_transactions, portfolio_approvals, portfolio_collection_approvals,
  result_amendments, safeguarding_incident_notes, school_settlement_entries, sms_delivery_attempts,
  staff_attendance_corrections, student_fee_credits, tutor_wallet_entries
  from school_runtime;
revoke delete on
  cash_session_counts, cash_sessions, fee_credit_applications, fee_credit_returns, manual_payments, payment_discrepancies,
  payment_settlement_lines, plan_price_tiers, plan_prices, platform_invoice_payments, platform_invoices, receipts,
  school_billing_discounts, school_documents, school_payout_lines, support_access_sessions
  from school_runtime;
do $$
declare
  part regclass;
begin
  for part in select inhrelid::regclass from pg_inherits where inhparent = 'public.audit_logs'::regclass loop
    execute format('revoke update, delete, truncate on %s from school_runtime', part);
  end loop;
end
$$;
-- The functions keep their grants through a restore with privileges; after --no-privileges re-grant them:
-- revoke all on function retention_purge_begin(text), retention_purge_end(), retention_purge_record(text, text, integer) from public;
-- revoke all on function retention_purge_active() from public; grant execute on function retention_purge_active() to school_runtime;
-- and for audit_logs_ensure_partition(date) and every purge_* function: revoke all ... from public; grant execute ... to school_runtime;
-- (the list is in the migration `database_roles`; DatabaseRolesTest names every SECURITY DEFINER function).
-- A table added by a LATER migration that is append-only has its own revoke in that migration: re-run it from there.

-- E. Check -------------------------------------------------------------------------------------------------------------------
--   \du school_runtime school_app      no Superuser, Create role, Create DB, Replication or Bypass RLS; school_app "Member of" school_runtime
--   \dp audit_logs                     school_runtime=ar/<owner>   (insert, select)
--   \dp point_transactions             school_runtime=ar/<owner>
--   \dp consent_records                school_runtime=ar/<owner>
--   select count(*) from pg_proc where prosrc like '%school.retention_purge%';   -- 0
--   The deployed API refuses to start when its login is a superuser, owns the schema or is not in school_runtime.
