-- M21b: the data-governance hooks of the later modules (renumbered at merge).
--
-- Database_Design §4.18 (as built, M21b):
--   * attendance_checkins and attendance_checkin_removals (append-only ledgers of the QR check-in, M7e, U-38 (1)) may now delete
--     rows through the transaction-local retention escape hatch (`school.retention_purge`), like moderation_actions: the erasure of
--     a student removes the child's check-ins (`attendance.application.AttendanceLedgerErasure`, listed in AppendOnlyTablesTest).
--     An UPDATE is still always refused.
--   * No new table and no new column: every other hook works on the tables its module already owns.

create or replace function attendance_checkins_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'attendance_checkins is append-only';
end;
$$;

create or replace function attendance_checkin_removals_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'attendance_checkin_removals is append-only';
end;
$$;
