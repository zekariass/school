-- M49w: a tutor withdraws their own payout request while it is still REQUESTED (nobody at platform finance has acted on it).
--
-- tutor_payout_requests   a new final state WITHDRAWN (with withdrawn_at). No ledger effect (the ledger is written only at PAID and FAILED),
--                         and the amount is no longer "open", so it is available again at once. The only move is REQUESTED -> WITHDRAWN: a request
--                         that finance took into review or approved is not withdrawn by the tutor (finance rejects it).

alter table tutor_payout_requests add column withdrawn_at timestamptz;

alter table tutor_payout_requests drop constraint tutor_payout_requests_status_check;
alter table tutor_payout_requests add constraint tutor_payout_requests_status_check
  check (status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED', 'PAID', 'REJECTED', 'FAILED', 'WITHDRAWN'));

alter table tutor_payout_requests add constraint ck_tutor_payout_requests_withdrawn check ((status = 'WITHDRAWN') = (withdrawn_at is not null));
-- a withdrawn request was never touched by finance
alter table tutor_payout_requests add constraint ck_tutor_payout_requests_withdrawn_untouched check (
  status <> 'WITHDRAWN' or (reviewed_by is null and reviewed_at is null and approved_by is null and approved_at is null
                            and second_approved_by is null and second_approved_at is null and paid_by is null and paid_at is null
                            and transfer_reference is null and rejected_by is null and rejected_at is null and reject_reason_code is null
                            and failed_by is null and failed_at is null and fail_reason_code is null));

-- the time of a withdrawal never changes once it is set
create function tutor_payout_requests_withdrawn_at_fixed() returns trigger language plpgsql as $$
begin
  if old.withdrawn_at is not null and new.withdrawn_at is distinct from old.withdrawn_at then
    raise exception 'tutor_payout_requests: withdrawn_at cannot be changed' using errcode = 'check_violation';
  end if;
  return new;
end;
$$;
create trigger tr_tutor_payout_requests_withdrawn_at_fixed before update of withdrawn_at on tutor_payout_requests
  for each row execute function tutor_payout_requests_withdrawn_at_fixed();

create or replace function tutor_payout_requests_transition() returns trigger language plpgsql as $$
begin
  if new.status = old.status then
    return new;
  end if;
  if (old.status, new.status) in (
      ('REQUESTED', 'UNDER_REVIEW'), ('REQUESTED', 'APPROVED'), ('REQUESTED', 'REJECTED'), ('REQUESTED', 'WITHDRAWN'),
      ('UNDER_REVIEW', 'APPROVED'), ('UNDER_REVIEW', 'REJECTED'),
      ('APPROVED', 'PAID'), ('APPROVED', 'REJECTED'),
      ('PAID', 'FAILED')) then
    return new;
  end if;
  raise exception 'tutor_payout_requests: % to % is not allowed', old.status, new.status using errcode = 'check_violation';
end;
$$;
