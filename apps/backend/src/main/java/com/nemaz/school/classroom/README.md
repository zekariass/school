# `classroom` module: the online classroom core (M45)

Live lessons between adult tutors and children through a third-party video provider: Cloudflare RealtimeKit when deployed, a
simulated provider in local development and tests. Sources: `docs/Tutor_Marketplace.md` sections 4.5 and 7, decisions D56, D57, D62
(`docs/Spec_Review.md`), `docs/Database_Design.md` §4.40, operator steps `docs/ops/Runbook.md` section 19, as built `docs/as-built/M45.md`.

Everything ships **off**: the RealtimeKit adapter is switched off, `classroom.provider` defaults to `SIMULATED` (which no deployed instance
has, so joins answer 503), and no product module joins anybody until M46. The only production endpoint is the provider's webhook.

## The rules every change must keep

1. **Rooms, seats and tokens come from the backend only, lazily at the first join.** No meeting exists for a lesson nobody joins. One
   room per (owner type, owner id); one seat per (room, person, role); the provider's meeting is created under the room's row lock, once.
2. **The owner decides, and is asked again.** An owner module authorizes its own HTTP call, then calls `Classroom.join`; the classroom
   asks the owner's `ClassroomOwnerPolicy.mayJoin` again (404 `classroom.not_found` when it says no or no policy exists) and applies the
   join window `[start - classroom.join_opens_minutes, end]` (409 `classroom.join_not_open` / `classroom.join_closed`).
3. **A token is a credential returned once.** It is minted per join with `expires_on = end + 15 minutes` (never the provider's default),
   returned in the `JoinTicket`, and stored nowhere: no column, log, audit row, event, error or idempotency store. The owner's HTTP layer
   answers it with `Cache-Control: no-store` and is never `@Idempotent`. If recording the join fails after the provider issued a token,
   the token is revoked at the provider before the error is answered.
4. **The provider sees as little as possible.** `custom_participant_id` is the seat's random reference (`seat_ref`, 32 random bytes),
   never a user id; `name` is the first name (learner) or display name (tutor) the owner supplied (1 to 40 characters, no control or
   format characters); no picture; the meeting title is our opaque room id; `record_on_start` is always `false`. **Host-centred
   rooms** (M47 group sessions, `ClassroomOwnerPolicy.hostCentred()`, D64): learners and observers get the group presets
   (`classroom.presets.group_learner_video|group_learner_audio|group_observer`), in which they see and hear only the host, see no
   participant list and no other participant's name, and have no chat, polls, files or plugins; a blank group preset refuses the join
   (503) like any other, never a fallback to a one-to-one preset. The owner still passes first names only. **Host reference:** the owner may pass
   `JoinRequest.hostUserId`; the join then makes sure the host's seat exists and answers `JoinTicket.hostRef` (that seat's `seat_ref`, the provider's
   `custom_participant_id` of the host; never a user id) so a client keeps only that participant. The settings guard refuses `group_learner_*` /
   `group_observer` preset names without "learner" / "observer" and `host_*` names with either (`classroom.preset_name_invalid`, interim).
5. **Presence comes only from verified notices** (and the provider's session report). The webhook checks the RSA signature over the raw
   body before parsing (`RealtimeKitWebhookVerifier`), records each `rtk-uuid` once and writes presence only for seats we created, of the
   room the notice names, of the provider whose key verified. Everything of one notice happens in one transaction; a failure is a 5xx so
   the provider retries. Unknown meetings, seats and event types are answered 200 and recorded as IGNORED with a code.
6. **Usage is reporting only.** Seconds are the union of a seat's intervals; the estimated cost uses the settings `classroom.cost.*`
   (defined by the tutoring lane; while undefined they count zero with one WARN). Nothing is ever charged to or deducted from anybody
   from these numbers.
7. **Cancellation and end are final.** `revokeAll` (refund, suspension) revokes every seat; `end` closes the room; both ask the provider
   to kick everybody and disable the meeting (retried nightly while unconfirmed), and a verified join notice into a closed room ends it at
   the provider again.
8. **No secret, token, provider body or name** in a log, audit row, event, error or the ledger tables. Exceptions are
   `VideoProviderException` codes; records with a token, a name or the configuration redact `toString`. `ClassroomNoSecretLeakTest` is
   the canary: extend it with a new surface.
9. **`classroom_presence` is append-only** (trigger); only `ClassroomRetention` deletes, through the database function `purge_classroom_presence` (U-52).
10. **Recording, the hosted whiteboard and persisted chat stay off** (D56, D62): `ClassroomSettingsGuard` refuses
    `classroom.whiteboard_enabled` and `classroom.chat_persist`, and the presets the operator creates grant no recording.

## For modules that own lessons (M46 individual lessons, M47 group sessions)

- **Register a `ClassroomOwnerPolicy` bean** for your owner type (`TUTORING_BOOKING`, `GROUP_SESSION`, upper case). `mayJoin(ownerId,
  userId, role, now)` reads your own rules live (the booking is CONFIRMED or IN_PROGRESS, the user is its tutor for HOST or its booking
  adult for LEARNER and OBSERVER, the tutor is not suspended...) and answers false for an unknown id. No side effects.
- **Join** from your endpoint (`POST /tutoring/lessons/{id}/join`) after your own authorization: `Classroom.join(ownerType, ownerId,
  new JoinRequest(role, userId, firstNameOrDisplayName, mediaFormat, lessonStart, lessonEnd))`. Answer the `JoinTicket` with
  `Cache-Control: no-store`; do not mark the endpoint `@Idempotent`; add the endpoint to `AuthorizationMatrixTest`.
- **Cancel** with `revokeAll` and **finish** with `end` in your own flows (after commit is fine; both are idempotent).
- **React** in your own idempotent listeners to `ClassroomParticipantJoined` (e.g. IN_PROGRESS) and `ClassroomMeetingEnded` (completion
  checks); read `attendance(ownerType, ownerId)` for the no-show rules (present, seconds per seat).
- The test owner `support.FakeClassroomOwner` (`TEST_ONLY`) and the test-only endpoint `/test/classroom/{ownerId}/join`
  (`support.ClassroomTestConfiguration`) show the expected shape.

## Provider adapters

- `domain.VideoRoomProvider` is the port: create room, add participant (explicit expiry), revoke token, end the live session, disable,
  session participant report. One bean per provider, chosen by `classroom.provider` for new rooms (a room keeps its provider).
- **`REALTIMEKIT`** (`infrastructure.RealtimeKitVideoRoomProvider`, `school.classroom.realtimekit.enabled`): JDK HttpClient through
  `RealtimeKitHttp` (timeouts, answers up to 64 KiB, JSON content type required, no redirects, a write never repeated, a read once), only
  `api.cloudflare.com` and `api.realtime.cloudflare.com` over https, the API token read by the NAME in `api-token-ref`
  (`SCHOOL_CLASSROOM_SECRET_*` only) at call time, provider ids checked against a strict pattern before they reach a path or a table.
  Only documented fields are sent and read (`docs/as-built/M45.md` lists them and what is still to be confirmed).
- **`SIMULATED`** (`infrastructure.SimulatedVideoRoomProvider`): `local` and `test` profiles only, with `school.classroom.simulated.enabled`;
  refused by the registry elsewhere and by `DeploymentConfigValidator` in every other profile.
- A new adapter: a bean implementing the port, a `WebhookVerifier` if it sends notices (its own public endpoint, added to
  `SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS`, the bearer-ignoring list and `MatrixAllowList` with a named test), a mock-server test, a
  `DeploymentConfigValidator` rule, a Threat_Model row and a Runbook entry.

## Settings

Platform settings (`R__20_definitions.sql`): `classroom.provider` (`SIMULATED`), `classroom.join_opens_minutes` (10; 0 to 30),
`classroom.whiteboard_enabled` (false, refused on), `classroom.presets.host_video|host_audio|learner_video|learner_audio|observer`
(names of the operator's presets; empty until set; REALTIMEKIT needs all), `classroom.chat_persist` (false, refused on). Read:
`classroom.cost.video_per_minute_micro_usd`, `classroom.cost.audio_per_minute_micro_usd` (M44).

Deployment (`school.classroom.*`): `webhook-max-bytes` (65536), `webhook-per-minute` (600 per address), `join-per-minute` (10 per person),
`max-joins-per-seat` (50), `display-name-retention` (P30D), `room-retention` (P400D), `webhook-event-retention` (P30D),
`reconcile-lookback` (P2D), `simulated.enabled` (false), `realtimekit.*` (`enabled`, `base-url`, `account-id`, `app-id`, `api-token-ref`,
`webhook-key-url`, `webhook-public-key`, `webhook-key-refresh` PT10M, `connect-timeout` PT5S, `request-timeout` PT15S,
`allow-insecure-urls` local and test only).

## Jobs

`classroom.usage-reconcile` (04:10 UTC, ShedLock, `Integer`): retries ending rooms at the provider, then reads the session report for the
rooms of the last 48 hours that are over and appends REPORT presence where no verified leave notice covers the time; usage is marked
reconciled. `classroom.retention` (03:50 UTC, ShedLock, `Integer`): first names, webhook events, then old rooms.

## Tests

`ClassroomJoinTest`, `ClassroomWebhookTest` (the named test of the webhook's `MatrixAllowList` entry), `ClassroomNoSecretLeakTest`,
`domain.ClassroomDomainTest`, `infrastructure.RealtimeKitVideoRoomProviderTest` and `infrastructure.RealtimeKitWebhookVerifierTest`
(mock servers on this machine, never the real provider), the classroom cases of `AppendOnlyTablesTest`, `DeploymentConfigValidatorTest`
and `RateLimitCallersTest`.
