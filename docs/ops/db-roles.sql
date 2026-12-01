-- Two database roles for a deployment (docs/ops/Runbook.md section 6.1). Run ONCE, as a superuser (on a managed database:
-- its admin role), connected to the application database, after the schema has been migrated. Replace the two passwords.
-- The migrations never run this: roles belong to the deployment.
--
--   school_owner  owns the schema and every object; Flyway (--migrate) connects as it. Never used by the running API.
--   school_app    the API's DB_USERNAME: reads and writes rows, nothing else. Not superuser, not owner, so it cannot drop or
--                 disable a trigger, run DDL, truncate, or set session_replication_role.
--
-- In the bundled compose stack the postgres service creates DB_USERNAME as the container's superuser (POSTGRES_USER). Keep that
-- superuser for administration only and give the API the school_app credentials.
--
-- Re-run the GRANT part (section 3) after a migration that adds tables only if default privileges were not set (section 4
-- sets them, so new tables created by school_owner are granted automatically).

\set ON_ERROR_STOP on

-- 1. Roles ---------------------------------------------------------------------------------------------------------------
create role school_owner login password 'REPLACE-with-a-long-random-password' nosuperuser nocreaterole nocreatedb;
create role school_app login password 'REPLACE-with-another-long-random-password' nosuperuser nocreaterole nocreatedb
  noinherit;

-- 2. Ownership: every table, view, sequence and function of the public schema moves to school_owner ---------------------------
--    (object by object: REASSIGN OWNED cannot be used when today's owner is the bootstrap superuser)
do $$
declare
  obj record;
begin
  for obj in
    select c.oid::regclass as name, c.relkind from pg_class c
    where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'p', 'v', 'm', 'f', 'S')
      -- sequences of identity and serial columns follow their table
      and not exists (select 1 from pg_depend d where d.objid = c.oid and d.classid = 'pg_class'::regclass
                      and d.deptype in ('a', 'i') and c.relkind = 'S')
      -- objects of extensions stay with the extension
      and not exists (select 1 from pg_depend d where d.objid = c.oid and d.deptype = 'e')
  loop
    execute format('alter %s %s owner to school_owner',
                   case obj.relkind when 'v' then 'view' when 'm' then 'materialized view' when 'S' then 'sequence'
                                    when 'f' then 'foreign table' else 'table' end, obj.name);
  end loop;
  for obj in select p.oid::regprocedure as name from pg_proc p where p.pronamespace = 'public'::regnamespace
               and not exists (select 1 from pg_depend d where d.objid = p.oid and d.deptype = 'e') loop
    execute format('alter function %s owner to school_owner', obj.name);
  end loop;
end
$$;
alter schema public owner to school_owner;
revoke create on schema public from public;
grant usage on schema public to school_app;

-- 3. Runtime privileges: rows only -----------------------------------------------------------------------------------------
grant select, insert, update, delete on all tables in schema public to school_app;
grant usage, select on all sequences in schema public to school_app;
grant execute on all functions in schema public to school_app;

-- Append-only tables that no job deletes from: insert and read only. Their triggers stay as a second wall.
revoke update, delete, truncate on audit_logs, consent_records, point_transactions from school_app;
-- Flyway's history: read only for the API (deployed profiles only validate it).
revoke insert, update, delete on flyway_schema_history from school_app;

-- 4. Default privileges for tables the migrations create later -------------------------------------------------------------
alter default privileges for role school_owner in schema public
  grant select, insert, update, delete on tables to school_app;
alter default privileges for role school_owner in schema public
  grant usage, select on sequences to school_app;
alter default privileges for role school_owner in schema public
  grant execute on functions to school_app;
-- A new partition of audit_logs inherits nothing from these defaults that would allow change: privileges on a partition
-- are its own, so revoke on each new partition too (the function below does).

-- 5. Monthly audit_logs partitions without ownership -----------------------------------------------------------------------
--    Only the owner of audit_logs may create its partitions. This function runs with school_owner's rights, takes only a
--    month, and creates exactly one partition named audit_logs_yYYYYmMM. Before switching the API to school_app, change
--    audit.application.AuditPartitionMaintenance to call it (select audit_logs_ensure_partition(<first day of month>))
--    instead of running CREATE TABLE itself.
create or replace function audit_logs_ensure_partition(month date) returns void
  language plpgsql security definer set search_path = public, pg_temp as $$
declare
  first_day date := date_trunc('month', month)::date;
  name text := 'audit_logs_y' || to_char(first_day, 'YYYY') || 'm' || to_char(first_day, 'MM');
begin
  execute format('create table if not exists %I partition of audit_logs for values from (%L) to (%L)', name,
                 first_day::timestamp at time zone 'UTC', (first_day + interval '1 month')::timestamp at time zone 'UTC');
  execute format('revoke update, delete, truncate on %I from school_app', name);
  execute format('grant select, insert on %I to school_app', name);
end;
$$;
alter function audit_logs_ensure_partition(date) owner to school_owner;
revoke all on function audit_logs_ensure_partition(date) from public;
grant execute on function audit_logs_ensure_partition(date) to school_app;

-- Existing partitions: insert and read only for the API.
do $$
declare
  part regclass;
begin
  for part in select inhrelid::regclass from pg_inherits where inhparent = 'audit_logs'::regclass loop
    execute format('revoke update, delete, truncate on %s from school_app', part);
    execute format('grant select, insert on %s to school_app', part);
  end loop;
end
$$;

-- 6. Check ---------------------------------------------------------------------------------------------------------------
--    \dp audit_logs          school_app=ar/school_owner   (insert, select)
--    \dp point_transactions  school_app=ar/school_owner
--    \dp consent_records     school_app=ar/school_owner
--    \du school_app          no Superuser, no Create role, no Create DB
