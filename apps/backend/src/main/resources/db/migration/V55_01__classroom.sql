-- M45 online classroom core (module classroom; docs/Tutor_Marketplace.md sections 4.5 and 7, Spec_Review D56, D57, D62).
-- Provisional version number (lane 2 of the tutor marketplace; renumbered in merge order if another migration lands first).
--
-- Live lessons between adult tutors and children run through a third-party video provider (Cloudflare RealtimeKit when
-- deployed, a simulated provider in local and test). The backend alone creates rooms and seats, lazily at the first join.
--
-- classroom_rooms           one per owner object (an individual lesson of M46, a group session of M47): the provider, its meeting
--                           id, the media format (which sets the provider's price) and the status. Nothing about the lesson.
-- classroom_seats           one per (room, person, role): HOST (the tutor), LEARNER (the booking adult's seat, named with the
--                           learner's first name) or OBSERVER (an adult who watches). seat_ref is random and is the only thing sent to
--                           the provider as custom_participant_id (no personal data). NEVER a token: a token is returned once to the
--                           owner's caller and kept nowhere. display_name is the first name the owner supplied; it is cleared by the
--                           retention job and never goes to a log, an audit row or an event.
-- classroom_presence        append-only (trigger; only the retention job deletes, with the transaction-local school.retention_purge):
--                           one row per verified provider notice of a join (left_at null) or a leave (the whole interval), and rows of
--                           the provider's session report when a notice was missed (source REPORT).
-- classroom_usage           per seat: seconds by media type and the estimated provider cost in micro-USD, for reports only (nothing is
--                           ever charged to a tutor or a family from it); reconciled once the provider's session report was read.
-- classroom_webhook_events  once per provider event id (rtk-uuid): the normalized type and outcome only, NEVER the body.

create table classroom_rooms (
  id                   uuid primary key,
  owner_type           text not null check (owner_type ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  owner_id             uuid not null,
  provider             text not null check (provider ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  provider_meeting_id  text check (provider_meeting_id is null or provider_meeting_id ~ '^[A-Za-z0-9_-]{1,100}$'),
  media_format         text not null check (media_format in ('VIDEO', 'AUDIO')),
  -- OPEN: joinable; ENDED: the provider's session ended (a later join in the window starts a new one); CLOSED: the owner ended the
  -- lesson; REVOKED: the owner cancelled it (every seat revoked). CLOSED and REVOKED are final.
  status               text not null default 'OPEN' check (status in ('OPEN', 'ENDED', 'CLOSED', 'REVOKED')),
  session_ids          text[] not null default '{}' check (cardinality(session_ids) <= 50),
  created_at           timestamptz not null default now(),
  started_at           timestamptz,
  ended_at             timestamptz,
  closed_at            timestamptz,
  -- when the provider confirmed the end of a CLOSED or REVOKED room (kick-all and the meeting disabled); retried while null
  provider_closed_at   timestamptz,
  reconciled_at        timestamptz,
  constraint ux_classroom_rooms_owner unique (owner_type, owner_id),
  check ((status in ('CLOSED', 'REVOKED')) = (closed_at is not null))
);
create unique index ux_classroom_rooms_meeting on classroom_rooms (provider, provider_meeting_id) where provider_meeting_id is not null;
create index ix_classroom_rooms_created on classroom_rooms (created_at);
create index ix_classroom_rooms_provider_close on classroom_rooms (closed_at)
  where status in ('CLOSED', 'REVOKED') and provider_closed_at is null;

create table classroom_seats (
  id                        uuid primary key,
  room_id                   uuid not null references classroom_rooms (id),
  role                      text not null check (role in ('HOST', 'LEARNER', 'OBSERVER')),
  -- the adult or tutor the owner named; null after an erasure (the seat keeps its presence for the lesson's records)
  subject_user_id           uuid references users on delete set null,
  seat_ref                  text not null check (seat_ref ~ '^[A-Za-z0-9_-]{16,64}$'),
  display_name              text check (display_name is null or char_length(display_name) between 1 and 40),
  provider_participant_id   text check (provider_participant_id is null or provider_participant_id ~ '^[A-Za-z0-9_-]{1,100}$'),
  -- every participant the provider created for this seat (one per join), for the session report; bounded
  provider_participant_ids  text[] not null default '{}' check (cardinality(provider_participant_ids) <= 50),
  token_expires_at          timestamptz,
  joins                     integer not null default 0 check (joins >= 0),
  last_joined_at            timestamptz,
  created_at                timestamptz not null default now(),
  revoked_at                timestamptz,
  constraint ux_classroom_seats_ref unique (seat_ref)
);
create unique index ux_classroom_seats_subject on classroom_seats (room_id, subject_user_id, role) where subject_user_id is not null;
create index ix_classroom_seats_room on classroom_seats (room_id);
create index ix_classroom_seats_subject_user on classroom_seats (subject_user_id) where subject_user_id is not null;

create table classroom_presence (
  id           uuid primary key,
  seat_id      uuid not null references classroom_seats (id),
  peer_id      text check (peer_id is null or peer_id ~ '^[A-Za-z0-9_-]{1,100}$'),
  joined_at    timestamptz not null,
  left_at      timestamptz,
  source       text not null check (source in ('WEBHOOK', 'REPORT')),
  recorded_at  timestamptz not null default now(),
  check (left_at is null or left_at >= joined_at),
  check (source = 'WEBHOOK' or left_at is not null),
  check (source = 'REPORT' or peer_id is not null)
);
create index ix_classroom_presence_seat on classroom_presence (seat_id);
-- a provider notice is recorded once: one join row and one leave row per peer; one report row per seat and start
create unique index ux_classroom_presence_join on classroom_presence (seat_id, peer_id) where source = 'WEBHOOK' and left_at is null;
create unique index ux_classroom_presence_leave on classroom_presence (seat_id, peer_id) where source = 'WEBHOOK' and left_at is not null;
create unique index ux_classroom_presence_report on classroom_presence (seat_id, joined_at) where source = 'REPORT';

create function classroom_presence_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'classroom_presence is append-only';
end;
$$;
create trigger tr_classroom_presence_append_only before update or delete on classroom_presence
  for each row execute function classroom_presence_append_only();
create trigger tr_classroom_presence_no_truncate before truncate on classroom_presence
  for each statement execute function classroom_presence_append_only();

create table classroom_usage (
  seat_id                   uuid primary key references classroom_seats (id),
  room_id                   uuid not null references classroom_rooms (id),
  audio_seconds             bigint not null default 0 check (audio_seconds >= 0),
  video_seconds             bigint not null default 0 check (video_seconds >= 0),
  estimated_cost_micro_usd  bigint not null default 0 check (estimated_cost_micro_usd >= 0),
  reconciled                boolean not null default false,
  computed_at               timestamptz not null,
  reconciled_at             timestamptz,
  check (reconciled = (reconciled_at is not null))
);
create index ix_classroom_usage_room on classroom_usage (room_id);

create table classroom_webhook_events (
  id           uuid primary key,
  provider     text not null check (provider ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  event_id     text not null check (event_id ~ '^[A-Za-z0-9_-]{1,100}$'),
  event_type   text not null check (event_type in ('MEETING_STARTED', 'MEETING_ENDED', 'PARTICIPANT_JOINED', 'PARTICIPANT_LEFT', 'OTHER')),
  room_id      uuid references classroom_rooms (id) on delete set null,
  status       text not null check (status in ('PROCESSED', 'IGNORED')),
  outcome      text check (outcome is null or outcome ~ '^[a-z_]{1,40}$'),
  received_at  timestamptz not null,
  constraint ux_classroom_webhook_events unique (provider, event_id)
);
create index ix_classroom_webhook_events_received on classroom_webhook_events (received_at);
