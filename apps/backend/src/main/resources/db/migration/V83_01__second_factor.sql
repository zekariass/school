-- U-51 · a second factor for privileged accounts (Database_Design §4.3 "As built (U-51)", docs/as-built/U-51.md).
--
--   * user_mfa_factors: one TOTP authenticator per account (RFC 6238, 30-second steps, 6 digits). The shared secret is never
--     stored in the clear: secret_envelope is an AES-256-GCM envelope (identity.application.MfaSecretCipher, keys
--     school.auth.mfa.encryption.*, the user id bound as additional data). PENDING while the person has not yet proved it with a
--     first code, ACTIVE afterwards. last_used_step is the newest time step a code was accepted for: a code of that step or an older
--     one is refused (replay).
--   * user_mfa_recovery_codes: the single-use recovery codes, only as HMAC-SHA256(pepper, "mfa-recovery:<user>:<code>").
--   * mfa_challenges: the short-lived, single-use challenge between the first factor (code or password) and the second; only the
--     SHA-256 of the challenge token is stored.
--   * auth_session_mfa: when a session family last proved the second factor (sign-in challenge, enrolment or step-up). Read per
--     request for accounts that have a second factor or must have one.
--   * user_devices: the devices an account has signed in on, as SHA-256(user id, a random device id the client keeps); used only to
--     tell the owner about a sign-in on a new device. No fingerprint, address or user agent.
-- Nothing here holds a code, a secret in the clear or a device name.

create table user_mfa_factors (
  user_id          uuid primary key references users,
  kind             text not null default 'TOTP' check (kind in ('TOTP')),
  status           text not null check (status in ('PENDING', 'ACTIVE')),
  secret_envelope  text not null check (secret_envelope like 'v1.%'),
  last_used_step   bigint check (last_used_step is null or last_used_step >= 0),
  created_at       timestamptz not null default now(),
  confirmed_at     timestamptz,
  updated_at       timestamptz not null default now(),
  check ((status = 'ACTIVE') = (confirmed_at is not null))
);

create table user_mfa_recovery_codes (
  id          uuid primary key default uuidv7(),
  user_id     uuid not null references users,
  code_hash   text not null check (code_hash ~ '^[0-9a-f]{64}$'),
  created_at  timestamptz not null default now(),
  used_at     timestamptz,
  unique (user_id, code_hash)
);
create index ix_user_mfa_recovery_codes_unused on user_mfa_recovery_codes (user_id) where used_at is null;

create table mfa_challenges (
  id           uuid primary key default uuidv7(),
  user_id      uuid not null references users,
  token_hash   text not null unique check (token_hash ~ '^[0-9a-f]{64}$'),
  auth_method  text not null check (auth_method in ('PASSWORD', 'OTP')),
  attempts     smallint not null default 0 check (attempts >= 0),
  expires_at   timestamptz not null,
  consumed_at  timestamptz,
  created_at   timestamptz not null default now()
);
create index ix_mfa_challenges_user on mfa_challenges (user_id);
create index ix_mfa_challenges_expires on mfa_challenges (expires_at);

create table auth_session_mfa (
  token_family_id  uuid primary key,
  user_id          uuid not null references users,
  verified_at      timestamptz not null
);
create index ix_auth_session_mfa_user on auth_session_mfa (user_id);

create table user_devices (
  user_id        uuid not null references users,
  device_hash    text not null check (device_hash ~ '^[0-9a-f]{64}$'),
  first_seen_at  timestamptz not null,
  last_seen_at   timestamptz not null,
  primary key (user_id, device_hash)
);

-- A session family ends when its second factor is reset or switched off.
alter table auth_sessions drop constraint auth_sessions_revoked_reason_check;
alter table auth_sessions add constraint auth_sessions_revoked_reason_check
  check (revoked_reason is null
         or revoked_reason in ('ROTATED', 'LOGOUT', 'LOGOUT_ALL', 'REUSE_DETECTED', 'EXPIRED', 'USER_INACTIVE', 'PASSWORD_CHANGED',
                               'MFA_CHANGED'));
