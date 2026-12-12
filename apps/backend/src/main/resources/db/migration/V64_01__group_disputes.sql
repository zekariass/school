-- M47c: disputes of a group session and the platform refund of an already-settled group session (docs/Tutor_Marketplace.md 6.3).
--
-- tutoring_disputes   a dispute is of an individual lesson (booking_id, as in M46) or of ONE enrolment's share of ONE group session
--                     (group_enrolment_id, group_session_id): one dispute per enrolment and session. The table gets a surrogate key;
--                     a booking still has at most one dispute (unique). The family's note stays here only (and is anonymised by the
--                     same retention category, TUTORING_DISPUTE_NOTES).
-- tutoring_refunds    batch_id: the refund rows of one platform refund of several settled sessions of an enrolment (one row per session,
--                     so each session's share is refunded at most once by the existing unique index) share it, and marks the row as a
--                     finance refund of a settled session. The second-person rule compares the total of every such row of the same
--                     payment (all batches, a sum that only grows) with tutoring.refund_second_approval_minor, so splitting a refund
--                     into several decisions under the threshold changes nothing.

-- --- 1. disputes of a group session ------------------------------------------------------------------------------------------------

alter table tutoring_disputes add column id uuid not null default uuidv7();
alter table tutoring_disputes drop constraint tutoring_disputes_pkey;
alter table tutoring_disputes add constraint pk_tutoring_disputes primary key (id);
alter table tutoring_disputes alter column booking_id drop not null;
alter table tutoring_disputes add constraint ux_tutoring_disputes_booking unique (booking_id);
alter table tutoring_disputes add column group_enrolment_id uuid references tutoring_group_enrolments (id);
alter table tutoring_disputes add column group_session_id uuid references tutoring_group_sessions (id);
alter table tutoring_disputes add constraint ck_tutoring_disputes_subject check (
  (booking_id is not null and group_enrolment_id is null and group_session_id is null)
  or (booking_id is null and group_enrolment_id is not null and group_session_id is not null));
-- one dispute per enrolment and session, whatever its state (a decided dispute is not opened again)
create unique index ux_tutoring_disputes_group on tutoring_disputes (group_enrolment_id, group_session_id) where group_enrolment_id is not null;
-- the operations queue and the release job's "not while a dispute is open"
create index ix_tutoring_disputes_group_open on tutoring_disputes (opened_at, id) where group_enrolment_id is not null and status = 'OPEN';
create index ix_tutoring_disputes_group_session on tutoring_disputes (group_session_id) where group_session_id is not null;

-- --- 2. one platform refund of several settled sessions -----------------------------------------------------------------------------

alter table tutoring_refunds add column batch_id uuid;
alter table tutoring_refunds add constraint ck_tutoring_refunds_batch check (batch_id is null or group_session_id is not null);
create index ix_tutoring_refunds_batch on tutoring_refunds (batch_id) where batch_id is not null;
