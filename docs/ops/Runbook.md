# Operations runbook

How the School platform is deployed, configured, backed up and operated. Written for M1.5 before any hosting account exists: every hostname, account id and secret below is a placeholder (`example.org`, `<ACCOUNT_ID>`). What is **verified** and what is **not** is stated per section; the verification status is summarised in section 14.

Related: [Hosting_Options.md](Hosting_Options.md) (where to run it, costs, what the owner must decide), [../research/R2_Compatibility.md](../research/R2_Compatibility.md) (R2 behaviour and the manual smoke test), [../Implementation_Plan.md](../Implementation_Plan.md) (M1.5), `infra/deploy/` (the deployment kit), `scripts/ops/` (backup, restore drill, R2 smoke test). Load testing: [Load_Testing.md](Load_Testing.md) (k6 scripts in `loadtest/`, seed, budgets, what to watch).

## 1. Environments

| | Local | Staging | Production |
|---|---|---|---|
| Spring profile | `local` | `staging` (+ `deployed`) | `prod` (+ `deployed`) |
| Purpose | development | demo and testing outside a laptop, real HTTPS, cookies, CORS | pilot schools |
| Deploy | `npm run infra:up`, `npm run dev` | automatic from `main` after the Images workflow (`deploy-staging.yml`) | `v*.*.*` tag, after approval (`deploy-prod.yml`) |
| Config check at startup | none | strict | strictest (no console SMS, no `log` push, no public metrics) |
| Data | fake | fake or anonymised only | real children's data: only after counsel's sign-off on region and the data-protection law |

Topology of the single-host kit (`infra/deploy/docker-compose.yml`):

```
Internet --> Cloudflare (DNS, TLS, CDN, WAF) --tunnel--> proxy (Caddy, plain HTTP)
                                                           |-- app host --> web (Next.js :3000) --BFF--> backend
                                                           '-- api host --> backend (Spring Boot :8080)
backend --> postgres (container or managed)   --> redis (container or managed)   --> Cloudflare R2 (media)
```

Browsers only call the web app (the BFF) and, for uploads and the WebSocket, the API host directly; presigned upload and download URLs point at R2.

## 2. What the deployed profiles enforce

`staging` and `prod` refuse to start unless the configuration is complete and safe. All problems are listed in one message (secret values are never printed):

```
APPLICATION FAILED TO START
Invalid configuration for profile(s) [staging]: 3 problems
  1. REDIS_URL is not set; without it Spring would silently use localhost:6379 (...)
  2. SCHOOL_AUTH_OTP_PEPPER is a documented sample or development value; generate a random one
  3. CORS_ALLOWED_ORIGINS every origin must use https:// (found: http://localhost:3100)
```

Rules (`system.startup.DeploymentConfigValidator`, covered by unit tests): database settings present, not localhost, no development password and at least 12 characters; `REDIS_URL` present and not localhost; `CORS_ALLOWED_ORIGINS` non-empty, `https://` only, exact origins, no `*`; JWT keys a valid JWK Set of EC P-256 keys whose first key has its private part, ephemeral keys off; OTP pepper at least 32 characters and none of the documented sample values; SMS provider `console` refused in `prod` and allowed in `staging` only with `SCHOOL_SMS_ALLOW_CONSOLE=true`; push provider `log` likewise; guardian invitation base URL https; `SCHOOL_WEB_FORWARDED_IP_SECRET` required (always in `prod`; in `staging` unless `SCHOOL_WEB_FORWARDED_IP_ALLOW_UNSET=true`, for a staging without real users), at least 32 characters, not a sample and not repetitive; storage endpoint, bucket and keys present, no localhost endpoints, public (presigned) endpoint https, `create-bucket` false, no development bucket or keys; malware scanner: `SCHOOL_MEDIA_SCANNER_PROVIDER` must be `clamav` with a host that is not localhost (`none` is refused in production and, in staging, unless `SCHOOL_MEDIA_SCANNER_ALLOW_NONE=true`; section 7.1); the dev administrator (`+251900000001`) refused; `local`/`test` profiles must not be combined with a deployed one; in `prod`, public metrics and API docs off; the simulated payment provider off, and a payment provider adapter switched on only with all its credentials, never a sample or test value, and in `prod` never a test key, test mode or sandbox routes (section 16). Any other profile (for example none) only checks the two settings that would otherwise fall back to localhost: database and Redis.

**SMS in a deployed profile:** `SCHOOL_SMS_PROVIDER` must be `routed` in `prod` (sign-in codes go through the providers configured in the database, section 18); `console` (codes in the log) is refused in `prod` and allowed in `staging` only with `SCHOOL_SMS_ALLOW_CONSOLE=true` (use only test phone numbers). With `routed`, `SCHOOL_SMS_ALLOW_INSECURE_URLS` must not be set, and after the database is up the application also refuses to start when a country enabled for sign-in has no working provider configuration or the platform default country has none at all (section 18.2).

**Database role (U-52):** after Flyway's validation the application checks its own database login and refuses to start when it is a superuser, the owner of the schema (or a member of the owner), a role with CREATEROLE, CREATEDB, REPLICATION or BYPASSRLS, or not a member of `school_runtime` (`system.startup.DatabaseRoleConfig`; section 6.1). In `staging` only, `SCHOOL_DATABASE_ALLOW_PRIVILEGED_RUNTIME=true` lets it start anyway with a warning, for the hour in which a server is converted; never leave it on.

Other deployed-profile behaviour: JSON logs (ECS), graceful shutdown (30 s), `school.migrations.mode=validate` (section 5).

## 3. Health, readiness and version

Unauthenticated, status only (no component details):

| URL (API host) | Meaning | Used by |
|---|---|---|
| `/actuator/health/liveness` | process is up | container restarts |
| `/actuator/health/readiness` | database **and** Redis reachable | deploy smoke test, load balancers, uptime checks (503 when down) |
| `/actuator/info` | `build.version`, `build.time`, `app.commit` (full git SHA of the image) | "is the right version live" checks |
| `/api/v1/meta` | service metadata and server time | clients |

`/actuator/prometheus` is **not** public in `prod` (and the proxy answers 404 for every `/actuator/*` path except health and info). Scrape it from inside the host (`http://backend:8080/actuator/prometheus`). **Checked in the rehearsal (section 14): without a bearer token that URL answers 401 in the deployed profiles, and no scrape credential exists**, so a Prometheus scraper cannot read it yet. With a signed-in user's bearer token it answers 200 (from inside the host the scanner metrics read `school_media_scanner_up 1.0`). A scrape credential is a developer task; until then the alerts of sections 7 and 7.1 cannot be fed by a scraper. (`OTLP_METRICS_EXPORT_ENABLED=true` switches OTLP push on, but the kit does not pass the collector's address through either.)

Web: **there is no dedicated health route in the Next.js app today** (`apps/web/app/api` has only `auth`, `bff`, `invitations`). Until one is added, the kit probes `GET /en/sign-in` (a public page that renders without the API). Its version is the image label `org.opencontainers.image.revision` set by `images.yml`; `deploy.sh` and the workflow compare the API commit only. A `GET /api/health` route returning `{"status":"ok","commit":...}` would be a small, worthwhile web change.

## 4. GitHub setup (owner)

Nothing deploys until these exist. Until then both deploy workflows end green with a notice ("Deploy skipped").

1. **Environments** (Settings > Environments): `staging` (no protection needed) and `production` (**Required reviewers**: at least one person other than the author; optionally a wait timer and "prevent self-review"; deployment branches/tags: `v*.*.*`).
2. **Secrets, per environment** (each environment has its own host and key):

   | Secret | Value |
   |---|---|
   | `DEPLOY_SSH_HOST` | server address (DNS name or IP) |
   | `DEPLOY_SSH_USER` | deploy user on the server (member of the `docker` group, nothing else) |
   | `DEPLOY_SSH_PRIVATE_KEY` | private half of a dedicated ed25519 key (`ssh-keygen -t ed25519 -f deploy_key -N ''`); public half in the user's `authorized_keys` (restrict with `from=` if the runner ranges are acceptable, otherwise leave open) |
   | `DEPLOY_SSH_KNOWN_HOSTS` | output of `ssh-keyscan -t ed25519 <host>` taken from a trusted network (the host key is pinned, no trust on first use) |

3. **Variables, per environment:** `PUBLIC_API_URL` (e.g. `https://api.staging.example.org`) and `PUBLIC_WEB_URL` (e.g. `https://staging.example.org`) for the post-deploy smoke test; optional `DEPLOY_PATH` (default `/opt/school`) and `DEPLOY_SSH_PORT` (default 22).
4. **Repository variables for the web image build:** `WEB_REALTIME_URL_STAGING` and `WEB_REALTIME_URL_PRODUCTION`, each `wss://<api host>/ws` (for example `wss://api.staging.example.org/ws`). The web app fixes this address into its browser code and its Content-Security-Policy when the image is built (`NEXT_PUBLIC_REALTIME_URL`; section 9.1), so it cannot be set on the server afterwards: `images.yml` uses the production value for a release tag and the staging value for every other build. Set them **before** the first image is built. Left empty, the image uses the local default `ws://localhost:8180/ws`, the browser's live connection is refused by the Content-Security-Policy, so the web app gets no live notifications (messaging falls back to polling). A release tag rebuilds the web image of its commit under the same `sha-<short>` tag, so deploying that commit to staging afterwards would carry the production address.
5. **Repository variables (the on-switches):** `DEPLOY_STAGING_ENABLED=true` and `DEPLOY_PROD_ENABLED=true`. They exist so a half-configured environment never hangs on an approval or fails; set each only after its environment is complete.
6. **Branch protection** stays as is (PR plus `js`, `backend`, `migrations`); note that on a private repository on the free plan GitHub does not enforce it (U-60). Tag protection: restrict who can create `v*` tags (Settings > Tags) to the release managers: a tag is what triggers production.
7. **Scheduled backups (optional, section 8):** secrets `BACKUP_*` (see below) and repository variable `BACKUP_WORKFLOW_ENABLED=true`.
8. **GHCR packages** are public (images.yml). If the owner makes them private, set `GHCR_USER`/`GHCR_TOKEN` (a read-only token with `read:packages`) in the server's `.env`.

What the pipelines do: staging deploys the `sha-<short>` images of the commit that `main` just published; production resolves the tag's images to immutable digests, refuses tags that are not `vMAJOR.MINOR.PATCH` or not on `main`, and waits for reviewer approval. Both rsync `infra/deploy/` to the server (never `.env`, `certs/` or `.deploy/`), run `deploy.sh`, then smoke-test the public URLs from GitHub (readiness, `app.commit` equals the deployed SHA, web page, metrics not public). Application secrets live only in the server's `.env`; GitHub holds only the means to reach the server.

## 5. Deploy, migrations and rollback

### Server preparation (once)

1. A Linux VM with Docker Engine and Compose v2, a non-root `deploy` user in the `docker` group, firewall allowing only SSH (and 80/443 when no tunnel is used), unattended security upgrades, time sync.
2. `mkdir -p /opt/school && chown deploy /opt/school`; copy `infra/deploy/` there once (the pipeline keeps it in sync afterwards), then `cp .env.example .env && chmod 600 .env` and fill it in. Every variable is documented in `infra/deploy/.env.example` and marked `[SECRET]`/`[required]`.
3. Create the Cloudflare tunnel (section 9) and put its token in `.env`.
4. First deploy by hand: `./deploy.sh --backend ghcr.io/<owner>/school-backend:sha-<short> --web ghcr.io/<owner>/school-web:sha-<short> --commit <full sha>`.

### What `deploy.sh` does

1. Preflight: Docker, `.env`, the compose file renders (a missing required variable stops here); refuses `latest`/`main` tags.
2. Pulls the two images.
3. Starts the local Postgres/Redis containers when their profiles are on, and waits for them to be healthy.
4. **Runs the migrate job once** (`docker compose run --rm migrate`, the backend image with `--migrate`). If it fails (exit 3) nothing was rolled and the old version keeps running.
5. Rolls `backend`, `web` and `proxy` and waits for their health checks.
6. Smoke test through the local proxy: API readiness, liveness, `/api/v1/meta`, the web sign-in page, `app.commit` equals `--commit`, `/actuator/prometheus` is 404; plus the public URLs when `PUBLIC_*_URL` are set.
7. **On any failure it re-starts the previous images** (recorded in `.deploy/images.env`) and exits 1. On success the new references become the current ones and the previous ones are kept for `--rollback`.

Single host means a short interruption while containers are replaced (seconds to a minute). Schedule production deploys outside school hours until a second instance exists.

### Migrations: once per deploy, before traffic

- The backend image has a one-shot mode: `docker run --rm -e DB_URL=... -e DB_USERNAME=<migration role> -e DB_PASSWORD=... [-e DB_RUNTIME_USERNAME=<API login> -e DB_RUNTIME_PASSWORD=...] <image> --migrate` (or `SCHOOL_MIGRATE_ONLY=true`). It runs Flyway only (no web server, Redis or storage) as the **migration role** (the owner of the schema), then, when `DB_RUNTIME_*` are given, creates the API's runtime login if it is missing, sets its password when it changed and makes it a member of `school_runtime` (section 6.1). It exits `0` (migrated or already current), `1` (a migration or the login failed) or `2` (missing or invalid `DB_*`, or the runtime login equal to the migration role). The deploy kit passes `DB_MIGRATION_USERNAME`/`DB_MIGRATION_PASSWORD` as the migration role and `DB_USERNAME`/`DB_PASSWORD` as the runtime login; the backend container only ever receives the latter.
- In `staging`/`prod` the application itself runs Flyway in **validate-only** mode (`school.migrations.mode=validate`): at startup it checks that every migration and every repeatable seed script is applied exactly as shipped and otherwise refuses to start with "Run the migrate job first". Instances therefore never race on the schema, and a new image cannot start against an old schema. (The application can be told to migrate at startup with `SCHOOL_MIGRATIONS_MODE=migrate`, for a one-off emergency only. The deploy kit does **not** pass this variable to the container, so a line in `.env` has no effect; use the migrate job.)
- Concurrent migrate jobs are safe: Flyway takes a lock on its history table, so a second runner waits and finds nothing to do (tested with three parallel runs).
- **Migrations are forward-only and must be backward-compatible with the previous release** (expand, then contract): add columns/tables/nullable fields in release N; remove or tighten them in release N+1 after N is fully deployed. The roll-back below re-starts the old images on the new schema; a migration that breaks the old code makes rollback impossible, so never ship one in a single step. CI's migration checks (immutability, ordering) apply as usual.
- A dangerous migration (data rewrite, large table lock) is a deliberate, separate step: back up first (`scripts/ops/backup-postgres.sh`), run it in a quiet window, record the duration.

### Rollback

- Automatic: a failed health check or smoke test inside `deploy.sh`.
- Manual: `./deploy.sh --rollback` (previous images, same smoke test). `--status` shows current and previous.
- Database: not rolled back. If a migration itself was the problem and the data changed, restore from backup into a scratch database first (section 8) and decide; a restore over production is a last resort and loses everything since the dump.
- Verify afterwards: `curl -s https://<api host>/actuator/info` shows the commit you expect.

## 6. Secrets: inventory and rotation

All application secrets live in the server's `/opt/school/.env` (mode 600, owner `deploy`), generated on the server or stored in the owner's password manager. GitHub holds only the SSH deploy credentials. Nothing is committed; `.env.example` has placeholders only.

| Secret | Where used | How to create | Rotation |
|---|---|---|---|
| `SCHOOL_AUTH_JWT_KEYS` | signs and verifies access tokens | `npm run -s jwk:generate -w school-backend` | Every 6-12 months or on suspicion: generate a new key, put it **first** in the JWK Set (old key second), deploy; after 15 minutes (access-token lifetime) remove the old key and deploy again. Refresh tokens are not affected. |
| `SCHOOL_AUTH_OTP_PEPPER` | HMAC of one-time codes and **student login codes** | `openssl rand -base64 48` | Rotating invalidates every issued student login code and codes in flight (users request again; teachers re-issue class codes). Do it in a quiet window, only on suspicion or yearly. |
| `SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1` (and `_K2`, `_K3` for rotation) with `SCHOOL_SAFEGUARDING_ENCRYPTION_ACTIVE_KEY_ID` | AES-256-GCM key(s) that encrypt the narrative, the notes and the referral text of **safeguarding incidents** (children's data) | `openssl rand -base64 32` per key (32 random bytes, base64); the active id is the key new text is encrypted with (e.g. `k1`). The deployed profiles **refuse to start** without a valid key, and refuse the development and test keys of the repository | **Never delete a key that encrypted something** (the text could not be read again). Rotation: (1) generate the new key, add it as `..._KEYS_K2`; (2) set `..._ACTIVE_KEY_ID=k2` and deploy: new text uses `k2`, old text still reads with `k1`; (3) keep `k1` for as long as incidents written under it exist (the retention of closed incidents is 7 years by default). Back the keys up in the password manager and a sealed offline copy, **separately from the database backups**: a database backup without the keys cannot be read, which is the point. If a key leaks: add a new key, make it active, and re-encrypt is **not** automatic: tell the owner and counsel (this is exposure of children's data, section 12). |
| `SCHOOL_AUTH_MFA_ENCRYPTION_KEYS_K1` (and `_K2` for rotation) with `SCHOOL_AUTH_MFA_ENCRYPTION_ACTIVE_KEY_ID` (U-51, **required**) | AES-256-GCM key(s) that seal the **TOTP secret of every second factor** (the authenticator app of administrators, safeguarding leads and anyone who enrolled); the envelope is bound to the account | `openssl rand -base64 32` per key; ids lower case (`k1`, `k2`). The deployed profiles **refuse to start** without a valid key and refuse the development and test keys of the repository; without an active key nobody can enrol (503 `mfa.encryption_unavailable`) | Add `_K2`, set the active id to `k2`, deploy: new enrolments use `k2`, existing factors still open with `k1`. **No re-encryption**: keep `k1` while `select split_part(secret_envelope, '.', 2), count(*) from user_mfa_factors group by 1` shows factors under it, or ask those people to switch the factor off and on again (a platform administrator may reset it: section 22). A lost key makes every factor sealed with it unusable: reset them all (section 22) and the people enrol again. A leaked key plus a database dump would reveal the secrets: rotate, then reset every factor sealed with the old key. Back the keys up with the other secrets, separately from the database backups. |
| `SCHOOL_ATTENDANCE_SECRETS_KEYS_K1` (and `_K2`, `_K3` for rotation) with `SCHOOL_ATTENDANCE_SECRETS_ACTIVE_KEY_ID`, and `SCHOOL_ATTENDANCE_SECRETS_QR_KEY` | The **pepper keys of the attendance credentials** (the QR on a student's or staff member's card; only `HMAC(key, token)` is stored) and the **server key of the rotating codes** (`HMAC(qr key, session \| window)`) | `openssl rand -base64 32` per key (32 random bytes, base64). The deployed profiles **refuse to start** without valid values and refuse the development and test keys of the repository. One pepper per purpose: not the OTP pepper | **Credential keys, overlap rotation (no card is reprinted):** (1) generate a new key, add it as `..._KEYS_K2`; (2) set `..._ACTIVE_KEY_ID=k2` and deploy: new cards use `k2`, cards made under `k1` still scan, and each is re-hashed under `k2` on its first successful scan; (3) when `select key_id, count(*) from attendance_credentials where revoked_at is null and expires_at > now() group by 1` shows no live card under `k1` (or after the school year, when every card has been reissued or expired), remove `k1`. **Removing a key while live cards still use it makes them look unknown to every scanner (refused as invalid): reissue those cards.** If a credential key leaks: add a new key, make it active, and reissue the cards (a leaked pepper plus a database dump lets an attacker test guesses, but a token has 128 random bits, so this is not a way to forge a card; still, rotate). **QR key:** rotating it makes every code in flight invalid at once (a teacher's display and the codes already handed to it stop working): do it in a quiet window; students and teachers only need a new code (open a new session). Back the keys up with the other secrets, separately from database backups. |
| `SCHOOL_TUTORING_ENCRYPTION_KEYS_K1` (and `_K2` for rotation) with `SCHOOL_TUTORING_ENCRYPTION_ACTIVE_KEY_ID` (optional until home tutorials are opened: the marketplace ships switched off) | AES-256-GCM key(s) that seal the **address a family gives a home tutor** (M48: a child's home; the envelope is bound to the request, so it cannot be moved to another row) | `openssl rand -base64 32` per key (32 bytes, base64); ids are lower case (`k1`, `k2`); the active id seals new addresses, every listed key still opens what it sealed. Without an active key an address can be neither given nor read (503 `tutoring.encryption_unavailable`) and nothing is stored in the clear; a configured key that is malformed, not 32 bytes, low-entropy or one of the repository's stops a staging or production start | Add `_K2`, switch the active id, deploy; **there is no re-encryption**: keep every old key configured until every envelope it sealed is erased. An address is erased when its arrangement ends and at the latest `tutoring.home_address_retention_days` (default 30) after the last agreed lesson, so an old key can be removed once that period (plus the longest agreed series) has passed since the active id was switched; check with `select distinct split_part(address_envelope, '.', 2) from tutoring_home_requests where address_envelope is not null union select distinct split_part(venue_envelope, '.', 2) from tutoring_group_sections where venue_envelope is not null` before removing a key (M47d: the venue of a HOME group class is sealed with the same keys and erased when its weekly time ends). A lost key makes the sealed addresses unreadable (the families give them again); it never exposes them. Before opening home tutorials in a country set the key, then `tutoring.home_enabled` (the switch is refused, 409 `tutoring.home_key_required`, while no active key is configured) |
| `SCHOOL_DOCUMENTS_SECRETS_KEYS_K1` (and `_K2` for rotation) with `SCHOOL_DOCUMENTS_SECRETS_ACTIVE_KEY_ID` (optional: report cards and fees ship switched off) | HMAC keys of the **verification tokens** printed on report cards, transcripts and **fee receipts** (only `HMAC(key, token)` is stored; without a key and the verification address no receipt can be printed either) | `openssl rand -base64 32` per key. The deployed profiles refuse the keys of the repository | Add the new key as `..._KEYS_K2`, set `..._ACTIVE_KEY_ID=k2` and deploy. **Keep every old key as long as documents made under it should verify**: a removed key turns their codes into UNKNOWN (and a receipt first printed under it can no longer be printed), and a printed document cannot be re-hashed (the token is not stored). Back the keys up with the other secrets, separately from database backups. |
| `SCHOOL_SETTLEMENTS_ENCRYPTION_KEYS_K1` (and `_K2` for rotation) with `SCHOOL_SETTLEMENTS_ENCRYPTION_ACTIVE_KEY_ID` (optional until school payouts are switched on, D46) | AES-256-GCM key(s) that seal a **school's payout bank account number** (bound to the account's id) | `openssl rand -base64 32` per key; the deployed profiles refuse the repository's keys, a malformed or low-entropy key and an active id that is not listed. Without an active key no account can be registered or read (503) | Add `_K2`, switch the active id, deploy; **no re-encryption**: keep every old key while a live account uses it (query in 20.3). A lost key makes the numbers unreadable (schools register again), never exposes them |
| `SCHOOL_WEB_FORWARDED_IP_SECRET` (the **same value** in the backend and the web service) | Lets the web server name the real client address of a browser to the API (`X-School-Web-Secret` + `X-School-Client-Ip`, accepted only when the secret matches, constant-time comparison), so web sign-ins and every other per-address rate limit count each browser instead of one address for the whole web server (U-40). **Required:** the backend refuses to start without it in `prod`, and in `staging` unless `SCHOOL_WEB_FORWARDED_IP_ALLOW_UNSET=true` (a staging without real users only). Set the web service's copy at the same time: a web server without it forwards nothing, and its sign-ins then count as one address | `openssl rand -base64 48 \| tr -d '\n'` (at least 32 characters; deployed profiles refuse a shorter one, a sample value and a repetitive one). Set `SCHOOL_WEB_TRUST_PROXY=true` (the stack's default) only while the web container is reachable **only** through the proxy service, and keep `SCHOOL_WEB_CLIENT_IP_HEADER` on the header that proxy overwrites (`x-forwarded-for`, or `cf-connecting-ip` behind Cloudflare alone) | Put the new value in `.env` and **deploy both services** (`./deploy.sh`; they restart together). While one has the old value and the other the new, the API ignores the web server's headers and counts the web server's own address (nothing breaks, the buckets are shared for a few minutes). If it leaks, an attacker who can also reach the API directly could name any address and so dodge per-address limits: rotate, then look at the audit log for sign-ins from unexpected addresses. It never reaches a browser. |
| `DB_PASSWORD` | the API's **runtime login** (`DB_USERNAME`, a member of `school_runtime`; U-52) | random 24+ characters | Put the new value in `.env` and run `./deploy.sh` with the current images: the migrate job finds that the login no longer signs in with `DB_PASSWORD`, sets the new password (hashed on the client, never in a statement log) and the backend restarts with it. The few seconds between the two are a short outage of the API only. Managed DB without the migrate job managing the login: `\password <login>` in psql, then `docker compose up -d backend`. |
| `DB_MIGRATION_PASSWORD` | the **migration role** (`DB_MIGRATION_USERNAME`, the owner of the schema; only the migrate job uses it) | random 24+ characters | `ALTER ROLE <owner> PASSWORD ...` through `\password` in psql (as the same role or an administrator), update `.env`; nothing restarts (the next deploy's migrate job uses it). With the `local-db` profile this is the database container's superuser: rotating it does not change the container's `POSTGRES_PASSWORD` variable, which only matters for a new volume. Never give this credential to the backend container, a backup job or a person who only needs to read data. |
| `REDIS_PASSWORD` / `REDIS_URL` | Redis | random | Update `.env`, restart `redis` and `backend`. |
| R2 runtime token (`SCHOOL_STORAGE_ACCESS_KEY/SECRET_KEY`) | Object Read & Write on **one** bucket | Cloudflare dashboard (section 10) | Create a new token, update `.env`, deploy, then delete the old token. Existing presigned URLs expire within minutes (5 min read, 10 min upload). |
| R2 backup token (`BACKUP_S3_*`) | write-only-ish token for the **backup** bucket | separate bucket and token | Same as above, independent of the media token. |
| Backup encryption | age key pair | `age-keygen -o backup.key`; the server gets only the public key (`age1...`) | The private key is stored offline (password manager + a second sealed copy), never on the server. To rotate, add the new public key as an extra recipient first; old backups stay decryptable only with the old private key: keep it as long as they are retained. |
| `TUNNEL_TOKEN` | cloudflared | Zero Trust dashboard | Roll the tunnel token in the dashboard, update `.env`, restart `tunnel`. |
| `EXPO_ACCESS_TOKEN`, `SPRING_MAIL_PASSWORD`, `SENTRY_DSN` | push, email, error tracking | respective consoles | Per provider. A DSN is low risk (it only allows sending events) but rotate if leaked. |
| `DEPLOY_SSH_PRIVATE_KEY` (GitHub) | deploy over SSH | dedicated ed25519 key | Generate a new key, append the public half on the server, update the secret, delete the old public key. |
| Cloudflare API tokens, Expo/EAS token | IaC, mobile builds | per service | Least privilege, expiry dates, owned by a shared role account, not a person. |
| `SCHOOL_SMS_SECRET_*` (one variable per SMS credential: an API key, a gateway token, a webhook secret; the NAMES are chosen by the platform administrator in the console, section 18) | The credentials of the SMS providers. The database holds only the variable's name; only variables with this prefix can be named, so no other secret of the deployment can be sent to a provider | The provider's console (an API key or token) or `openssl rand -base64 32` (a webhook secret shared with the provider) | Create the new value at the provider, change the variable in `.env`, `docker compose up -d backend`, send the console's test message, then revoke the old one at the provider. A webhook secret: change it at the provider and in `.env` in the same window (receipts in between are refused, the provider retries). |
| `SCHOOL_PAYMENTS_CHAPA_SECRET_KEY`, `SCHOOL_PAYMENTS_CHAPA_WEBHOOK_SECRET` (t3 payments, M22b) | Chapa: the merchant's secret API key (bearer token of every call) and the "secret hash" that signs Chapa's webhooks (`x-chapa-signature`) | The key from the Chapa dashboard (live key in production: the backend refuses a `CHASECK_TEST` key there); the secret hash: `openssl rand -base64 48 \| tr -d '\n'`, typed into the dashboard's Webhooks tab and `.env` | Key: create a new one in the dashboard, update `.env`, deploy, revoke the old one. Secret hash: change it in the dashboard and `.env` in the same quiet window and deploy; notices signed with the old hash in between are refused (401) and Chapa retries them, and the status poller asks about every open payment anyway. See section 16. |
| `SCHOOL_PAYMENTS_ARIFPAY_API_KEY`, `SCHOOL_PAYMENTS_ARIFPAY_WEBHOOK_SECRET` (t3 payments, M22b) | ArifPay: the merchant's API key (`x-arifpay-key`) and **our own** key of the per-payment notification token (ArifPay signs nothing) | The key from the ArifPay dashboard (API Management); our key: `openssl rand -base64 48 \| tr -d '\n'` (32+ characters) | API key: create a new one in the dashboard, update `.env`, deploy, delete the old one. Our key: changing it invalidates the notification URLs of payments already opened (their notices are refused; the status poller still settles them): rotate in a quiet window. See section 16. |

If a secret leaks: rotate it, then look for use (audit log, provider logs), then record the incident (section 12). A leaked JWT signing key means every token can be forged: rotate at once and also revoke sessions (`UPDATE auth_sessions SET revoked_at = now() WHERE revoked_at IS NULL`, or `logout-all` through the API for affected users).

### 6.1 Database roles: the migration role, the runtime role and the append-only tables (U-52)

**Two roles.** The **migration role** (`DB_MIGRATION_USERNAME`) owns the schema and every table, function and sequence; only the migrate job (section 5) connects with it. The API connects with a **runtime login** (`DB_USERNAME`), a member of the NOLOGIN group role **`school_runtime`**, which the migrations create and grant: `SELECT, INSERT, UPDATE, DELETE` on the tables and `USAGE` on the sequences (also for tables created later: `ALTER DEFAULT PRIVILEGES` of the migration role), and nothing else. The runtime login therefore cannot run DDL, `TRUNCATE`, drop or disable a trigger, create, detach or drop a partition, `SET session_replication_role`, or open the retention hatch; a compromised API process or an SQL injection is limited to what the application could do with rows anyway, minus the history tables below. The deployed profiles refuse to start as anything more (section 2).

**History tables.** These refuse `UPDATE` and `DELETE` through a row trigger, which also stops the owner: `audit_logs` (every monthly partition: the row trigger of the partitioned table is cloned to each partition, also the ones created later), `consent_records`, `point_transactions`, `moderation_actions`, `safeguarding_incident_notes`, `portfolio_approvals`, `portfolio_collection_approvals`, `account_lock_actions`, `staff_attendance_corrections`, `attendance_checkins`, `attendance_checkin_removals`, `classroom_presence`, `lesson_plan_revisions`, `lesson_plan_reviews`, `result_amendments`, `sms_delivery_attempts`, the payment, fee, settlement and wallet ledgers, and the guarded tables that allow only forward moves (receipts, payouts, cash sessions, `school_documents`, `support_access_sessions`). The runtime role additionally has **no `UPDATE` or `DELETE`** on the strictly append-only ones and **no `DELETE`** on the guarded ones (the list is in the migration `database_roles` and `DatabaseRolesTest`), and no `TRUNCATE` anywhere (the TRUNCATE triggers also stop the owner).

**The retention hatch.** A `DELETE` on a history table passes only while `retention_purge_active()` is true, i.e. inside one of the migration role's `SECURITY DEFINER` purge functions (`purge_point_transactions`, `purge_sms_delivery_attempts`, ... one per purged ledger, with the fixed predicate of its retention job or erasure; they write an audit row `retention.purge` with the function and the row count). The old custom setting `school.retention_purge`, which any role could set, opens nothing any more. An operator holding the migration role can purge by hand in one transaction: `begin; select retention_purge_begin('manual.<reason>'); delete ...; select retention_purge_end(); commit;` (an `UPDATE` is never let through).

**What still bypasses it all:** a superuser (`session_replication_role = replica`, `ALTER TABLE ... DISABLE TRIGGER`) and the owner of the tables (dropping a trigger or a partition). With the `local-db` profile the migration role is the database container's superuser: keep its password out of everything but the migrate job's environment. On a managed database prefer a non-superuser owner (`docs/ops/db-roles.sql` section C).

**New server.** Set `DB_MIGRATION_USERNAME`/`DB_MIGRATION_PASSWORD` (the container creates that superuser on the first start with `local-db`; on a managed database use its admin role or a dedicated owner) and `DB_USERNAME`/`DB_PASSWORD` for the API (different names, `deploy.sh` refuses equal ones). The first `./deploy.sh` migrates and creates the runtime login.

**Existing server (installed before U-52), once:**

1. Back up (section 8).
2. In `/opt/school/.env`: add `DB_MIGRATION_USERNAME` and `DB_MIGRATION_PASSWORD` with the **current** `DB_USERNAME` and `DB_PASSWORD` (with `local-db` that role is the container's superuser and owns every table; with a managed database it is whoever ran the migrations so far). Then give `DB_USERNAME` a **new** name (for example `school_api`) and `DB_PASSWORD` a new random password.
3. If the migration role may not create roles (some managed databases), run `docs/ops/db-roles.sql` section A as an administrator first.
4. `./deploy.sh` with the new images. The migrate job applies `database_roles` (group role, grants, the rewritten triggers, the purge functions) and creates the API's login; the backend starts as it. If the backend refuses to start with "The API connects to the database as a role that ...", `DB_USERNAME` still names the old role.
5. Check: `\du` shows the new login as a member of `school_runtime` with no attributes; `\dp audit_logs` shows `school_runtime=ar/...`; the API's readiness is UP; an audit row appears in the console's audit viewer after a sign-in.

**Backups and restores.** Run `pg_dump` (section 8) as the migration role: the runtime role cannot read `retention_purge_marks`. A restore that keeps privileges needs the role `school_runtime` on the target server (section A of `db-roles.sql`) before `pg_restore`; after a restore with `--no-privileges` (the drill's flags) re-apply section D before pointing an API at it.

**Rotation:** `DB_PASSWORD` and `DB_MIGRATION_PASSWORD`, section 6 table. **If the runtime password leaks:** rotate it (deploy), then look at the audit log for unusual activity; the leaked credential never allowed DDL or history changes. **If the migration password leaks:** rotate at once; the holder could have changed anything, including the triggers: compare the schema with a fresh migration of the same version (`pg_dump --schema-only` of both).
## 7. Observability

All optional and off by default except structured logs.

- **Logs:** JSON (ECS) on stdout of every container, rotated by Docker (`json-file`, 20 MB x 5). Each line has the request id and trace ids. Ship them with Grafana Alloy, Vector or the Better Stack/Datadog agent reading the Docker JSON logs (Hosting_Options.md lists free tiers). Do **not** ship logs from the staging console SMS provider: they contain sign-in codes. The application never logs login codes, tokens or passwords; phone numbers and emails are masked.
- **Traces:** set `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT` in `.env` (an OTLP/HTTP collector URL such as `http://collector:4318/v1/traces`); leave the line out for no export (an empty value breaks startup). Sampling `TRACING_SAMPLING_PROBABILITY` (0.1). Metrics are scraped from `/actuator/prometheus` on the private network; OTLP metrics push is `OTLP_METRICS_EXPORT_ENABLED=true`.
- **Error tracking (backend):** `io.sentry:sentry-spring-boot-4-starter` 8.66.0 (Sentry's Spring Boot 4 starter, built against Boot 4.2.0, released 25 Nov 2026; verified here only by the full test suite booting with it on the classpath and a staging boot with a DSN). It is **inert unless `SENTRY_DSN` is set**. When set: server errors only (4xx `ApiException`s, validation and access-denied errors are dropped), no request data of any kind (URL, query, headers, cookies, body), no user, no server name, no breadcrumbs, `send-default-pii=false`, and exception messages are scrubbed of emails, phone numbers, database values (`Key (col)=(value)`), bearer tokens and long opaque strings (`system.observability`, unit-tested). Stack traces are sent. The DSN points at Sentry SaaS or a compatible self-hosted server (GlitchTip): pick the region/instance with counsel because event text could still contain residual personal data. Web and mobile error tracking are not wired (apps are out of scope of M1.5).
- **Uptime checks** (external, from outside the host): HTTP check every 1-5 minutes on `https://<api host>/actuator/health/readiness` (expect 200 and `"status":"UP"`), `https://<app host>/en/sign-in` (200), and a TLS-expiry check. Alert to a phone number or chat that someone actually watches. A heartbeat monitor (healthchecks.io style) for the nightly backup via `BACKUP_HEARTBEAT_URL`.
- **Monitoring checklist** (review weekly, alert on the starred items): * readiness DOWN > 2 min; * 5xx rate; * `audit_logs` growth and partition creation (the `audit` module creates months ahead; check that next month's partition exists); * disk usage of the VM and the `pgdata` volume (> 70 %); * Postgres connections vs `max_connections`; * Redis memory vs `REDIS_MAXMEMORY`; * failed logins and OTP rate-limit hits (a spike means abuse); * backup heartbeat missing > 26 h *; * R2 storage and Class A operations; * certificate/tunnel status; * stale `import_jobs` and `event_publication` rows (incomplete events pile up when a listener keeps failing); * the malware scanner (below): `school_media_scanner_up` 0 for 5 minutes *, `school_media_scan_backlog` above 0 for 15 minutes *, signature age over 3 days.

### 7.1 Malware scanner (ClamAV, U-11)

Every upload that is not an image (PDFs, spreadsheets, CSV, video; today PORTFOLIO, IMPORT_FILE and SAFEGUARDING accept them) is scanned before anybody can read it. Images are re-encoded from pixels and are not scanned. **Fail closed:** a document is `SCANNING` and unreadable and unattachable (409 `media.scan_pending`) until the scanner says clean; a scanner that is down, slow or refusing leaves it there, the sweep job (`media.scan-sweep`, every 30 s, ShedLock) retries with an exponential back-off (30 s, 1 min, 2 min ... capped at 10 min), and after 8 attempts, or 1 hour since it entered the scan, or a permanent error, the file is `QUARANTINED` with reason `scan_failed` (409 `media.quarantined`) and the uploader gets one generic notification. An infected file is `QUARANTINED` at once (`scan_infected`), with an audit row `media.quarantined` (media id, purpose, reason, signature code, scanner; never a file name) and the same generic notification. Nothing in the API ever returns a quarantined file or the name of what was found.

**What runs.** `infra/deploy/docker-compose.yml` has a `clamav` service (profile `scan`, image `clamav/clamav:1.4`, linux/amd64 only; no published port, reached by the backend as `clamav:3310` on the internal network). `COMPOSE_PROFILES` must include `scan`; `deploy.sh` starts it without waiting (a first start loads the signatures for a few minutes; documents stay `SCANNING` meanwhile) and never recreates it, so an image update is deliberate: change the tag in the compose file, `docker compose --profile scan pull clamav && docker compose --profile scan up -d clamav`. Signatures live in the `clamav-db` volume and `freshclam` inside the container updates them `CLAMAV_UPDATE_CHECKS_PER_DAY` (12) times a day.

**Settings** (deployed environments; the backend refuses to start without them):

| Variable | Meaning |
|---|---|
| `SCHOOL_MEDIA_SCANNER_PROVIDER` | `clamav` (the kit's default). `none` calls every file clean: **refused in production**, and in staging unless `SCHOOL_MEDIA_SCANNER_ALLOW_NONE=true` (fake data only). Unknown values refuse to start. |
| `SCHOOL_MEDIA_SCANNER_CLAMAV_HOST` / `_PORT` | The clamd service (`clamav` / 3310); `localhost` is refused. |
| `SCHOOL_MEDIA_SCANNER_CLAMAV_TIMEOUT` (`PT10S`), `_MAX_SIZE` (`100MB`) | Per-wait timeout; the largest file sent (a bigger one is a permanent error, quarantined). The clamd side must accept at least that: `CLAMAV_STREAM_MAX_LENGTH=110M` sets `StreamMaxLength`/`MaxFileSize`, and `AlertExceedsMax yes` makes clamd report (not pass) a file it cannot fully scan. |
| `SCHOOL_MEDIA_SCANNER_MAX_ATTEMPTS` (8), `_MAX_AGE` (`PT1H`), `_QUARANTINE_RETENTION` (`P7D`) | Retry limit; how long an unscanned file may wait; how long the object of a quarantined file stays in the bucket (then the hourly job `media.purge-quarantined` deletes it; `PT0S` = at the next run). The database row (signature code, scanner, times) is kept as the record. |

**Memory and cost.** clamd holds the whole signature database in RAM: about 1.2-1.6 GB with `CLAMAV_CONCURRENT_RELOAD=no` (the kit's default: scans pause for a few seconds to a minute while a signature update loads, and are retried), about double for a minute with `yes`. The kit limits the container to 2 GB (`CLAMAV_MEMORY`); budget **6 GB for the whole single-VM stack** (backend 1.5, web 0.5, Postgres 2, Redis 0.4, ClamAV 2, proxy). A managed scanner would be one more adapter of the `MalwareScanner` SPI. The signatures need outbound HTTPS to the ClamAV mirrors (`database.clamav.net`); in an environment without it the image still starts from the signatures baked into it (a few days old).

**Monitoring.** The backend exports Micrometer metrics on `/actuator/prometheus` (private network): `school_media_scanner_up` (1 when clamd answers a ping, refreshed every 30 s; **alert at 0 for 5 minutes**), `school_media_scan_backlog` (files waiting for a scan) and `school_media_scan_oldest_seconds` (the longest wait; **alert when the backlog stays above 0 for 15 minutes**, or the oldest wait passes 20 minutes), the counters `school_media_scan_total{result="clean|infected|error"}` and `school_media_quarantined_total{reason="infected|scan_failed"}` (a burst of `scan_failed` means the scanner is the problem, a burst of `infected` means an attack or a campaign worth looking at). Signature age: `docker compose exec clamav clamdscan --version` prints `ClamAV <version>/<database version>/<database date>`; alert when the date is older than 3 days (freshclam cannot reach the mirrors or the volume is read-only). `docker compose logs clamav` shows `freshclam` runs. Check `media` rows by hand: `select status, count(*) from media where media_kind <> 'IMAGE' group by 1`.

**When it is down.** Uploads of documents keep working but stay "Checking the file..." for the uploader; nothing unscanned is served. Restart it (`docker compose --profile scan up -d clamav`); the sweep picks the waiting files up within a minute. Files that waited past 1 hour were quarantined (`scan_failed`) and the uploaders must upload again. **Never** switch the provider to `none` to "unblock" uploads in production: the backend will not start, and in staging it means documents are served unscanned.

**An infected upload** is not an incident by itself (children share files from home computers): the audit row has the signature code, the purpose and the school, and the uploader was told generically. Look at `school_media_quarantined_total` and the audit rows (`action = 'media.quarantined'`) for patterns (one school, one uploader, many files). The object stays 7 days in the bucket and is deliverable to nobody; do not download it onto a work machine. To re-check a false positive, ask the uploader to upload again after the signatures were updated.

**Legacy files.** Migration `V21_01` sends every non-image that was `READY` before scanning existed back to `SCANNING`; the sweep rescans them (they are unreadable until then) and rebuilds their previews.

**Verified here:** the clamd client against an in-process fake clamd (CLEAN, INFECTED, every error, timeouts, size limits, the deadline) and against a real `clamav/clamav:1.4` container with the EICAR file (emulated on Apple Silicon, `ClamAvContainerIT`, optional: `SCHOOL_CLAMAV_IT=true ./mvnw test -Dtest=ClamAvContainerIT`), and the full pipeline against a scripted scanner. **Not verified:** the kit on a real VM; the memory figures on production-sized signature sets over weeks; freshclam against the public mirrors from the host's network; a managed scanner.

## 8. Backups and restore

### What is backed up

PostgreSQL only (all business data and audit logs). Media objects live in R2 (durable, but **not** versioned: enable R2 bucket-level protections you can afford, and do not give application tokens delete rights on a backup bucket). Redis is a cache (rebuildable). Secrets are not in backups; keep them in the password manager.

### Nightly backup

`scripts/ops/backup-postgres.sh` streams `pg_dump --format=custom` through `age` (public-key encryption), writes only ciphertext to a private temp directory, uploads it to an S3-compatible **backup bucket** (separate from media, separate token), verifies the object is listed, deletes the local file, and prunes backups older than `BACKUP_RETENTION_DAYS` (default 14) while always keeping the newest `BACKUP_MIN_KEEP` (7). No plaintext ever touches the disk. `gpg` (`BACKUP_GPG_RECIPIENT`) works the same way.

Cron on the host (the host needs `age`, `curl`, and either `pg_dump` 18 or Docker with `PG_CLIENT_IMAGE=postgres:18`):

```cron
# /etc/cron.d/school-backup   nightly 01:30 UTC, i.e. 04:30 in Addis Ababa
30 1 * * *  deploy  set -a; . /opt/school/backup.env; set +a; /opt/school/scripts/ops/backup-postgres.sh >> /var/log/school-backup.log 2>&1
```

`/opt/school/backup.env` (mode 600, **not** in git) holds `PGHOST=postgres`, `PGUSER` and `PGPASSWORD` (the migration role, section 6.1: the API's runtime login cannot read every table), `PGDATABASE`, `PG_CLIENT_IMAGE=postgres:18`, `PG_CLIENT_NETWORK=school-internal`, `BACKUP_S3_*`, `BACKUP_AGE_RECIPIENT`, `BACKUP_ENV`, `BACKUP_HEARTBEAT_URL` (variables are documented at the top of the script). The `scripts/` directory is not part of the deploy kit's rsync: copy it to the host (`git clone` read-only deploy key, or rsync) once and update it with releases.

Alternative for a **managed** database (no host of your own): `.github/workflows/backup.yml` runs the same script nightly on a GitHub runner against the database over a network path you provide. It is disabled until `BACKUP_WORKFLOW_ENABLED=true`; for a database that is not reachable from the internet use cron on a host inside the network instead. Prefer the provider's point-in-time recovery in addition when available (Hosting_Options.md).

### Restore drill (do it before launch, then quarterly, and after any Postgres major upgrade)

`scripts/ops/restore-drill.sh` downloads the newest backup (or `DRILL_KEY`), decrypts it on the fly with the **private** age key (`RESTORE_AGE_IDENTITY_FILE`), restores it into a **new scratch database** (`restore_drill_<timestamp>`, never the live one), runs integrity checks and drops the scratch database, also on failure. Checks: no failed Flyway migrations; the schema has a migration version (optionally equal to `DRILL_EXPECT_MIGRATION`); seed tables (`countries`, `roles`, `permissions`) are not empty; `users` has at least `DRILL_MIN_USERS` rows; a three-table join runs; all constraints are validated; row counts are printed for information. The elapsed time is the measured restore time (RTO for this data size).

```bash
set -a; . ./restore.env; set +a        # BACKUP_S3_*, PGHOST/PGUSER/PGPASSWORD of a scratch server, BACKUP_ENV, BACKUP_DATABASE
RESTORE_AGE_IDENTITY_FILE=~/secure/backup.key scripts/ops/restore-drill.sh
```

For a real disaster recovery: provision the host, deploy the kit with the **same** image version as the backup's migration version (the restore drill prints it), `pg_restore` into an empty database (the drill script shows the exact command and flags), run `deploy.sh`, verify, and re-point DNS/tunnel. Recovery point objective with nightly dumps is up to 24 hours; recovery time is the drill's elapsed time plus provisioning. Tighten both with point-in-time recovery (managed Postgres or WAL archiving) before real children's data is held.

### Drill record

**Drill of 25 November 2026 (local rehearsal, not a production result).** Setup: PostgreSQL 18.7 in Docker (`school_m15`, schema applied by the backend image's `--migrate` mode: 26 migrations, version 6.01, one bootstrap administrator), SeaweedFS 4.52 as the S3 store, `age` 1.3.2, `pg_dump`/`pg_restore`/`psql` from the `postgres:18` image through Docker.

| Step | Result |
|---|---|
| Backup (`backup-postgres.sh`) | 333,444 bytes encrypted, dump plus encryption 4 s, upload about 2 s, object listed in the bucket, temp directory removed (no plaintext on disk at any point) |
| Retention (`BACKUP_RETENTION_DAYS=0 BACKUP_MIN_KEEP=1`, two backups) | the older backup deleted, the newest kept ("1 kept, 1 deleted") |
| No encryption recipient configured | refused with exit 2 and no upload |
| Restore drill (`restore-drill.sh`) | newest backup restored in 28 s into `restore_drill_<timestamp>`; checks PASS: 0 failed migrations, version 6.01 (equals expected), countries 2, roles 9, permissions 19, users 1 (minimum 1), a three-table join, 0 unvalidated constraints; total 77 s; scratch database dropped |
| Drill with the wrong private key | `age: no identity matched`, `pg_restore failed`, exit 1, scratch database still dropped |

Caveats: the data set is tiny and the machine was busy with parallel image builds, so the timings say nothing about production recovery time (each check started a fresh `psql` container, about 3-4 s each); the bucket was SeaweedFS, not R2; the age private key lived on the same laptop. The first real drill must run against a copy of staging data, from a machine that is not the backup host, and its elapsed time becomes the documented recovery time. **Record every later drill here** (date, backup key, restore time, result, who ran it).


## 9. Cloudflare setup (owner steps)

None of this was exercised: no Cloudflare account existed. Steps follow Cloudflare's documentation as understood on 25 Nov 2026; verify each against the dashboard.

1. **Add the domain** to a Cloudflare account and switch the registrar's nameservers to Cloudflare. Create two hostnames per environment, for example `staging.example.org` (web) and `api.staging.example.org` (API); production `app.example.org`/`api.example.org`. Use hostnames under one registrable domain so cookies and CORS stay simple (the web app talks to the API server-side; only uploads and the WebSocket go browser-to-API).
2. **SSL/TLS:** mode **Full (strict)**; Always Use HTTPS on; minimum TLS 1.2. The web app and Caddy already send `Strict-Transport-Security: max-age=31536000; includeSubDomains` for the app and API hosts (it covers those hosts and names below them only, never the apex or sibling hosts; section 9.1). Cloudflare's zone-wide HSTS (the apex and every other host) stays off until every host of the domain is https, then start with a short max-age. `preload` is a separate decision of the domain owner: it is hard to undo. With the tunnel (recommended) the origin needs no certificate; without it, create a **Cloudflare Origin CA** certificate, place it in `infra/deploy/certs/origin.pem` and `origin.key` on the server, set `CADDYFILE=Caddyfile.origin-tls`, and open 443 only to Cloudflare's IP ranges. The key must be owned by root: `sudo chown root:root certs/origin.key certs/origin.pem && sudo chmod 600 certs/origin.key && sudo chmod 644 certs/origin.pem`. The proxy container runs as root without any file-permission override, so it cannot read a `600` key owned by the `deploy` user and does not start.
3. **Tunnel (recommended for a single VM):** Zero Trust > Networks > Tunnels > create a *cloudflared* tunnel, copy the token into `.env` (`TUNNEL_TOKEN`) and add **public hostnames** for the app and API hosts, both pointing to `http://proxy:80`. No inbound ports are needed on the VM. DNS records are created automatically.
4. **WebSockets** are supported on all plans; the gateway uses `wss://<api host>/ws` and a 10 s heartbeat, which keeps connections alive through Cloudflare's idle limit.
5. **WAF and rate limiting** (free plans include basic rate limiting rules; check the current limits on your plan): 
   - Managed ruleset on; Bot Fight Mode on for the web host, **off or "skip" for the API host** (the mobile apps are not browsers and would be challenged).
   - Rate limit `POST /api/v1/auth/*` on the API host and `POST /api/auth/*` on the web host: 20 requests per minute per IP, action block for 10 minutes. This is on top of the application's own limits (OTP: 5/hour per destination and 30/hour per IP; password: 10 per 15 minutes).
   - Rate limit `/api/v1/**` per IP at a generous level (for example 300 per minute) as a flood guard. Schools share NAT addresses: a whole school can look like one IP; do not make this strict.
   - Custom rule: block `/actuator/*` except `/actuator/health*` and `/actuator/info` (the proxy already answers 404; defence in depth), block `/v3/api-docs*` and `/swagger-ui*` on production.
   - Country/ASN blocking: **not** recommended without counsel and the owner's input (Ethiopian users, diaspora guardians, roaming).
6. **Caching:** do not cache API paths. HTML of the web app is dynamic (cookies): no "Cache Everything". Static assets under `/_next/static/*` are cacheable (long immutable headers are already sent by Next.js).
7. **Cookies:** the web app sets the session cookies `__Host-sch_at`/`__Host-sch_rt` (production build; `sch_at`/`sch_rt` in development) as `httpOnly`, `SameSite=Lax`, `Path=/`, host-only (no `Domain` attribute) and **`Secure`** (decided by `NODE_ENV=production`, which the web image sets, never by the request's scheme). The `__Host-` prefix makes the browser refuse any version of them without `Secure`, with a `Domain` or another path, so a sibling host or a plain-http answer cannot plant or shadow a session. Because Cloudflare terminates HTTPS and the tunnel/proxy forward plain HTTP, the browser still sees `https://` and accepts them; the app must be reached over https only (a production build tried on `http://localhost` works in Chromium and Firefox, which treat localhost as secure). Changing the names signs everybody out once. `APP_ORIGIN` must equal the public origin exactly (the BFF Origin check).
8. **Zero Trust Access in front of staging** (recommended): a Cloudflare Access policy (email one-time PIN for the team) on the staging app host keeps strangers out of a demo environment. Do not put Access in front of the API host (mobile apps cannot pass it); exempt `/api/*` or use service tokens only if you also protect the API host.
9. **Email DNS** (when email sending is chosen): SPF, DKIM, DMARC records for the sender domain.
10. **Verify** after DNS: `curl -sI https://<app host>/en/sign-in`, `curl -s https://<api host>/actuator/info`, a sign-in on a phone over mobile data, and the `cf-ray` header's three-letter suffix to see which Cloudflare data centre serves Ethiopian networks (Hosting_Options.md, latency).

### 9.1 Response headers and the Content-Security-Policy

What a browser gets, and where it comes from (the web app and Caddy set the same values; Caddy's `header` replaces what the upstream sent, so nothing is sent twice):

| Header | Web pages and Route Handlers | API |
|---|---|---|
| `Content-Security-Policy` | per request, with a fresh nonce: `proxy.ts` and `apps/web/lib/server/csp.ts` (pages only) | `default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'` (Caddy `api_headers`) |
| `Strict-Transport-Security` | `max-age=31536000; includeSubDomains`, no `preload` (`next.config.ts` in production, and Caddy) | same (Caddy; Spring Security sends it too over https) |
| `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, `Cross-Origin-Opener-Policy: same-origin`, `Cross-Origin-Resource-Policy: same-site` | `apps/web/lib/security-headers.ts`, and Caddy. `/{locale}/verify/{token}` sends `Referrer-Policy: no-referrer` and `X-Robots-Tag: noindex, nofollow`: Caddy's `Referrer-Policy` is only a default (`?`), so that value passes | Caddy (Spring Security adds `nosniff`, `DENY` and `Cache-Control: no-store`) |
| `Permissions-Policy` | camera, microphone, geolocation, payment, USB, serial, HID and topics denied; the camera is allowed (`self`) on `/{locale}/student-code` only, and the camera and the microphone on `/{locale}/tutoring/classroom/{bookingId}` only (the online classroom, M46) | Caddy's default (everything denied) |
| `Server`, `X-Powered-By` | removed (`poweredByHeader: false`; Caddy `-Server`, `header_down -Server`) | removed by Caddy |

The page policy, as shipped: `default-src 'self'`; `script-src 'self' 'nonce-…'` plus the hashes of two fixed inline scripts (the theme bootstrap and React's timing marker), no `'unsafe-inline'`, `'unsafe-eval'` only under `next dev`; `style-src 'self' 'unsafe-inline'` (styles only, see the comment in `csp.ts`); `img-src 'self' data: blob:` plus `MEDIA_ORIGINS`; `connect-src 'self'` plus `MEDIA_ORIGINS` and the origin of `NEXT_PUBLIC_REALTIME_URL`; `media-src 'self'` plus `MEDIA_ORIGINS` (the library's audio player plays a signed link); `font-src`, `worker-src`, `manifest-src 'self'`; `frame-src`, `object-src`, `base-uri`, `frame-ancestors 'none'`; `form-action 'self'`; `upgrade-insecure-requests` when the build is production and `APP_ORIGIN` is https. `'strict-dynamic'` is not used: the page shells that Next.js prerenders at build time load same-origin `<script src>` tags without a nonce, which `'strict-dynamic'` would block.

**The online classroom page (M46)** gets a policy of its own, only for `/{locale}/tutoring/classroom/{bookingId}` (`isClassroomPath` in `csp.ts`): on top of the above, `connect-src` adds `https://api.realtime.cloudflare.com`, `https://rtk-assets.realtime.cloudflare.com`, `wss://realtime.cloudflare.com` and `wss://*.realtime.cloudflare.com` (the provider's API and log endpoint, its asset host and its signalling sockets: the one wildcard anywhere in the policy), `img-src` and `media-src` add the asset host (the kit's pictures and sounds) and `worker-src` adds `blob:` (the SDK keeps its timers in a worker made from a blob). No script origin is added (the kit is part of our bundle), no font host (the page never passes `googleFont`, so no Google font is requested), WebRTC media and TURN are not governed by CSP. The exact signalling host was read from the SDK's bundle (RealtimeKit 2.1.0), not from a live meeting: **confirm it in staging with the browser console open (section 19.4); if the console shows a `Refused to connect` for another provider host, add that one host to `CLASSROOM_*_ORIGINS` in `csp.ts` with a test.** **TODO after the staging check: replace `wss://*.realtime.cloudflare.com` with the exact signalling host(s) seen in the network panel and drop the wildcard.**

Settings: `MEDIA_ORIGINS` (run time, web service; the compose file passes the API's `SCHOOL_STORAGE_PUBLIC_ENDPOINT`), `NEXT_PUBLIC_REALTIME_URL` (build time), `APP_ORIGIN` (run time). An image or upload that fails with a `Refused to load` / `Refused to connect` message in the browser console means the storage origin in `MEDIA_ORIGINS` is not the one the API signs links for.

**Adding a third-party origin safely** (a CDN, an analytics endpoint, a font host):

1. Add it in `apps/web/lib/server/csp.ts`, to the **narrowest** directive that needs it (`img-src` for images, `connect-src` for `fetch`/XHR/WebSocket, `font-src` for fonts), as a full origin (`https://host[:port]`), never a wildcard, a scheme (`https:`) or a path-less pattern; read it from configuration like `MEDIA_ORIGINS` if it differs per environment.
2. Never add `'unsafe-inline'` or `'unsafe-eval'` to `script-src`, and never add a third-party script origin without the owner's decision: a script from another origin can read everything a page shows. Prefer self-hosting (copy the file into the app).
3. An inline script of our own goes into a Client Component or a same-origin file; if it must be inline in the root layout, add its text to `lib/shell-scripts.ts` (or `lib/theme.ts`) and its hash follows automatically. `npm run build -w school-web` runs `scripts/check-csp-shells.mjs`, which fails when a prerendered page shell holds an inline script the policy would block (wrap the content of that `<Suspense>` in `<PerRequest>`).
4. Extend `apps/web/lib/server/csp.test.ts`, build, and open the changed pages with the browser console open: a violation is logged as `Refused to …` / `violates the following Content Security Policy directive`.
5. To try a change on staging without breaking pages, a deployment may temporarily send the new policy as `Content-Security-Policy-Report-Only` next to the enforced one (edit `proxy.ts`), then switch it to enforcing.

Edge limits (Caddy): request bodies at most 64 MB on the web host and 16 MB on the API host (uploads go straight to the object store); request headers must arrive within 15 s and idle keep-alive connections close after 2 minutes. There is no body-read or write timeout on purpose: uploads on slow mobile links and the WebSocket gateway's long streams would be cut. Both sites strip client-supplied `X-School-Web-Secret` and `X-School-Client-Ip` (section 6).

## 10. Cloudflare R2 setup (owner steps)

Read [R2_Compatibility.md](../research/R2_Compatibility.md) first. **Decide EU jurisdiction vs default placement with counsel before creating the production bucket** (it cannot be changed later; there is no African region).

1. Enable R2 (payment method required). One bucket per environment: `school-staging-media`, `school-prod-media`; a separate private bucket per environment for **backups** (`school-staging-backups`, `school-prod-backups`).
2. **Runtime token** (media): R2 > Manage API tokens > create an **Object Read & Write** token scoped to that **one bucket** only (prefer an account-owned token). Put the Access Key ID and Secret Access Key in `.env` (`SCHOOL_STORAGE_ACCESS_KEY`, `SCHOOL_STORAGE_SECRET_KEY`); the endpoint is `https://<ACCOUNT_ID>.r2.cloudflarestorage.com` (EU jurisdiction: `https://<ACCOUNT_ID>.eu.r2.cloudflarestorage.com`) in both `SCHOOL_STORAGE_ENDPOINT` and `SCHOOL_STORAGE_PUBLIC_ENDPOINT` (presigned URLs only work on the S3 API host, not custom domains). `SCHOOL_STORAGE_REGION=auto`. **Never** give the application an Admin token and never set `SCHOOL_STORAGE_CREATE_BUCKET`.
3. **Backup token:** another token, Object Read & Write on the backup bucket only, used by `backup-postgres.sh` (and read-only for the restore machine when possible). Do not reuse the media token.
4. **CORS rule** (bucket > Settings > CORS policy): exact web origins, nothing else. This is what lets browsers PUT presigned uploads and read ETag:

   ```json
   [
     {
       "AllowedOrigins": ["https://staging.example.org"],
       "AllowedMethods": ["PUT", "GET", "HEAD"],
       "AllowedHeaders": ["Content-Type"],
       "ExposeHeaders": ["ETag"],
       "MaxAgeSeconds": 3600
     }
   ]
   ```

   Changes take up to about 30 seconds. Mobile apps ignore CORS. If a bucket cannot allow the origin, build the web app with `NEXT_PUBLIC_UPLOAD_MODE=proxy` and set `UPLOAD_PROXY_ORIGINS`.
5. **Lifecycle rule for stale `PENDING_UPLOAD` objects: do not create the prefix rule that R2_Compatibility.md describes.** Finding from the code (`MediaUploads.objectKey`): a pending upload and a ready original share one key shape (`{owner}/{id}/{purpose}/{mediaId}/original`), so no prefix separates them and a lifecycle expiry would eventually delete **ready** originals (the document warns never to expire READY objects). Stale uploads are already removed by `MediaMaintenance` (hourly job: media rows still `PENDING_UPLOAD` after 24 hours are deleted together with their object). Optional safe rule: *Abort incomplete multipart uploads* after 1 day (the application does not use multipart, so this is only a backstop). A prefix rule becomes possible if the backend one day uploads pending objects under a dedicated prefix (for example `pending/`) and moves them on `complete`: record that as a backlog item.
6. **Run the smoke test** against the real staging bucket before the first user: `SMOKE_ENDPOINT=... SMOKE_BUCKET=... SMOKE_ACCESS_KEY=... SMOKE_SECRET_KEY=... SMOKE_WEB_ORIGIN=https://staging.example.org SMOKE_OTHER_BUCKET=<another bucket> node scripts/ops/r2-smoke.mjs` (add `SMOKE_ADMIN_ACCESS_KEY/SMOKE_ADMIN_SECRET_KEY` with an Admin token for step 8). It prints PASS/FAIL/INFO per step and records the open Content-Length question (step 3). Then do one real upload from the staging web app and from a phone: that exercises the SDK's `chunkedEncodingEnabled(false)` path the script cannot.
7. R2 free tier and prices: see R2_Compatibility.md (egress is free). Presigned downloads are not edge-cached and are bearer links until they expire (5 minutes for reads).

## 11. Mobile builds (Expo EAS)

`apps/mobile/eas.json` defines `development` (dev client, simulator), `preview` (internal APK/ad hoc, channel `preview`), `staging` (store build for TestFlight/internal testing, channel `staging`) and `production` (store, channel `production`). Each sets `EXPO_PUBLIC_API_URL` (the only variable the app reads for the API base URL) and, for store builds, `SCHOOL_UNIVERSAL_LINK_HOST` (the web host that serves invitation links). The hostnames in the file are placeholders (`example.com`): replace them when the domain exists. Owner steps, none done yet:

1. Create an Expo account (organisation), install EAS CLI, `eas login`.
2. In `apps/mobile`: `npx eas-cli init` (creates the project and writes `extra.eas.projectId` into `app.json`), then `npx eas-cli update:configure` (adds `updates.url` and `runtimeVersion` to `app.json`). **Both edit `app.json`**, which this milestone deliberately did not touch.
3. Apple Developer Program (USD 99/year) and Google Play Console (USD 25 once): bundle id/package `com.nemaz.school` are set. `eas credentials` to let EAS manage signing; fill the `submit` profiles (`ascAppId`, Google service account) in `eas.json`.
4. Secrets for builds: `eas env:create` (EAS environment variables) for anything not `EXPO_PUBLIC_*`; **never put secrets in `EXPO_PUBLIC_*`** (they are inlined into the bundle). A push-credentials upload (FCM, APNs) is needed for `SCHOOL_PUSH_PROVIDER=expo`.
5. Build: `eas build --profile staging --platform all`. OTA updates: `eas update --channel staging --message "..."`; a channel serves updates only to builds made with the same profile and a compatible runtime version. Do not publish an OTA update that depends on a new backend before that backend is deployed.
6. Physical-device uploads in staging work because R2 presigned URLs are public https URLs (no LAN workaround needed).

## 12. Incidents

1. **Triage (first 15 minutes):** is it down (uptime alert) or degraded? `./deploy.sh --status`; `docker compose ps`; `curl https://<api host>/actuator/health/readiness`. Check the last deploy (`/actuator/info`) and the status of Cloudflare, R2 and the host provider.
2. **Bad deploy:** `./deploy.sh --rollback`. **Database down:** restart the container, check disk (`df -h`), then logs; do not delete WAL by hand. **Redis down:** the API is unready by design; restart Redis (data is a cache). Until it is back, every limit that fails closed answers **503 `rate_limit.unavailable` with `Retry-After: 30`** and processes nothing: one-time code request and check, password sign-in and change, student class-code sign-in, invitation and parent-code keys, QR scans and check-ins, platform account search, support views, and the reads of safeguarding incidents, reviewed messages and reported content. People already signed in keep working (token refresh and `/me` use no limiter); low-risk limits fail open and are logged (`Rate limiter unavailable, allowing request for bucket ...`): uploads, messages, comments, contributions, exports, imports, sync, reports, raising a safeguarding concern and the emergency information. Refusals are logged as `Rate limiter unavailable, refusing request for bucket ...` (bucket name and exception class only). Every limit chooses its mode in code (`RateLimiter.FailureMode`; `RateLimitCallersTest` lists the reviewed open ones). Class-code sign-in also counts failures in the database (`login_code_failure_counters`, 20 per address or /64 network and 10 per code prefix per 15 minutes), so a Redis that restarted empty does not reopen guessing.
3. **Sign-in storms or abuse:** tighten the Cloudflare rate limit, check `audit_logs` (sign-in failures, lockouts), revoke sessions if accounts were taken over.
4. **Suspected data exposure** (children's data): contain (rotate secrets, revoke sessions, block the path), preserve logs and the audit trail, tell the owner immediately; notification duties to the regulator and affected families are set by the data-protection law and counsel (Proclamation 1321/2024) and the school contracts: **have the contact list and the decision owner written down before launch**.
5. After: a short written post-mortem (timeline, cause, fix, what detection was missing), actions tracked as issues.

Keep an on-call sheet outside the system (who, how to reach them, where the password manager emergency access is). Admin access to the host: SSH keys only, no passwords, root login off.

## 13. Data-subject requests and retention (pointers)

- Spec: `docs/Education_Platform.md` (data protection and consent sections) and `docs/Spec_Review.md` (decisions D1-D7); schema in `docs/Database_Design.md`. Consent and policy records live in the `consent` module tables; guardian relationships in `guardians`; student personal data (date of birth, gender, username) is only shown at full data-access level.
- **Since M21a** a data-subject request (export or erasure) can be filed through `/api/v1/me/data-requests` and decided by the schools and the platform (`apps/backend/src/main/java/com/nemaz/school/governance/README.md`), but it ships switched off: `governance.requests.enabled` and `governance.retention.enabled` stay `false` until counsel has reviewed the process and the periods. Since M21b every module that holds personal data has a hook (`docs/as-built/M21b.md` lists what each exports, erases and keeps), so no module is `NOT_SUPPORTED` any more; a request that ends PARTIALLY_COMPLETED did so because of a legal hold or an active administrative role (revoke the roles, lift the hold and `RESUME`), and what an erasure keeps (financial records, moderation evidence, safeguarding records, staff records) is by rule, not an unfinished step. The manual procedure below is only for a data the hooks cannot find (free text about a child in other people's messages or posts). A HELD request waits for a platform administrator (`RESUME` once no legal hold applies, or `REFUSE`).
- Access and correction: the platform's own screens first; for exports and deletion of the modules without a hook (and everything while the switch is off), handle requests as an operator task: identify the person through the school, query by user id, export the rows of the user across modules, delete or anonymise through a reviewed script, and write an `audit_logs` entry; never edit audit rows. Document each request (date, requester, decision) outside the application database.
- Media of students needs media-publication consent; deleting a media row also clears its R2 objects (`MediaDeleted`); a quarantined upload (malware scan) keeps its object for `school.media.scanner.quarantine-retention` (7 days) and is never deliverable; backups still contain deleted data until they expire (14 days): say so in the privacy notice and honour deletions again after a restore.
- Import files and raw import rows (children's data) are purged automatically (30 days after creation, 7 after commit). Audit logs are partitioned monthly; the retention period for audit data is a counsel decision (open).
- Cross-border transfer and local-storage questions: Hosting_Options.md section 2 (open for counsel).

## 14. Verification status of this milestone

| Item | Status |
|---|---|
| Startup validator, migrate mode, validate-only start, probes, structured logs | unit and integration tests; booted from the Docker image against local Postgres/Redis (see the drill record and the report) |
| R2 smoke script | run against local SeaweedFS only; **never run against R2** |
| Backup and restore scripts | exercised against local Postgres 18 and SeaweedFS (drill record above); not against R2 |
| Deploy kit (`docker-compose.yml`, `deploy.sh`, Caddy) | rendered and exercised on this machine with the backend and web images, most recently in the rehearsal of section 14.1; **not on a real VM, not behind Cloudflare or a tunnel** |
| GitHub workflows | linted with actionlint; **never run on GitHub** (no environments or secrets exist) |
| Cloudflare, R2 bucket settings, EAS | documentation only |
| Sentry | compiles, boots, scrubber unit-tested; **no event was ever sent to a Sentry server** |
| Malware scanner (U-11, section 7.1) | client against a fake clamd and (optional test) a real `clamav/clamav:1.4` with EICAR; pipeline and fail-closed rules in integration tests; the compose service rendered; **not run on a real VM, memory figures unmeasured, freshclam mirrors not reached from the host network** |
| Security scanning (M15a, section 15) | `.github/workflows/security.yml` and `image-scan.yml` pass actionlint and a YAML parse; the gitleaks configuration was run with the pinned image over the full history (clean) and the working tree; `npm audit` was run once by hand; **the workflows have never run on GitHub**: the Trivy, dependency-review, CodeQL and SARIF steps are unproven until their first run; the repository is private, so dependency review, CodeQL and SARIF uploads are skipped by design |

### 14.1 Rehearsal of 9 December 2026 (one Mac, no real server)

The backend and web images were built from `main` (commit 5417da04) with their Dockerfiles, and the kit's own `deploy.sh` rolled them out under a throwaway project name, with its own volumes, generated secrets, the `staging` profile, ClamAV (the amd64 image, emulated), a local S3 store standing in for R2, and no tunnel. What was checked, and what was not:

| Step | Result |
|---|---|
| Empty database | 74 migrations applied by the migrate job in about 12 s (schema version 50.01); with no `DB_*` settings it exits 2, with a wrong password 1 |
| Older schema | a database left at version 0.02 by a two-week-old image migrated forward to 50.01 (72 migrations). A real upgrade of a populated database was not tried |
| First deploy | migrate, roll, smoke test and "DEPLOYED" all passed; the first attempt on a machine under heavy load failed because the backend needed 160 s to start (start period widened to 120 s) |
| Health and hardening | backend and web healthy; both run as non-root, read-only, all capabilities dropped; unknown host names get 404 from the proxy; `/actuator/prometheus`, `/actuator/env` answer 404 on the API host |
| Sign-in | a one-time code through the web app's own route (BFF) set the `__Host-` session cookies; `GET /me` and the platform console pages answered with them; a wrong code and a wrong `Origin` were refused |
| Unsafe settings | these unsafe configurations (prod with the console SMS provider, weak database password, `http` CORS origin, localhost Redis, repository development keys, no scanner, sample pepper, short forwarded-address secret, development administrator, `local` profile mixed with `staging`, adapter without credentials, development storage keys, simulated payments) were each refused at start with the full list of problems and no secret value |
| Failed roll-out | a wrong `--commit` made the smoke test fail and the previous release was started again; a failed first deploy stops the new containers |
| Origin-certificate proxy | `Caddyfile.origin-tls` serves TLS only; the smoke test of `deploy.sh` now uses its TLS port (before the fix every such deploy would have rolled back) |
| Upload | an image went ticket, PUT through an https front to the store, complete, READY on the read-only backend container; the ClamAV scanner answered (`school_media_scanner_up 1.0`) |
| Backup | `backup-postgres.sh` produced an age-encrypted dump (1.4 MB) in the backup bucket; with no recipient it refuses (exit 2); `restore-drill.sh` restored it in 37-85 s and all checks passed |
| Not rehearsed | a real VM, the Cloudflare tunnel and WAF, R2 and its CORS rule, GHCR pulls, the GitHub workflows, the `prod` profile (it cannot start before a real SMS provider exists), real SMS, email, push, payments, memory figures on production data, a major PostgreSQL upgrade, the phone apps |

Defects found and fixed in this rehearsal: PostgreSQL had been bumped to 19 (it refuses an 18 volume and the backup tool cannot dump it), the proxy's TLS-only mode failed the smoke test, the web image had no way to receive its realtime address (a rebuilt image, deployed and rolled back, then allowed the socket), the scanner tuning variables were not passed through, the key of an origin certificate could not be read by the proxy, a start period shorter than a loaded host needs, an example version in the drill script. Found and recorded only: the metrics endpoint needs a token (section 3).

## 15. Security scanning

What the pipeline checks automatically (M15a), who reads it, and what to do with a finding. None of these checks is a required status check: a red run is a signal for a person, not a gate. The threat model, the ASVS checklist and the penetration test brief are in `docs/security/`; the reporting policy is `SECURITY.md`.

| Check | Workflow and job | When | What it reports | Fails the run |
|---|---|---|---|---|
| Dependency review | `security.yml`, `dependency-review` | pull requests, **only when the repository is public or has Advanced Security** (skipped while it is private) | New or bumped dependencies with a known **high or critical** vulnerability (needs the dependency graph and, on a private repository, Advanced Security) | yes, on a finding |
| `npm audit` | `security.yml`, `npm-audit` | pull requests that change a dependency manifest, main, weekly | Production dependencies of the lockfile at level high and above; also a warning annotation; the text is an artifact | never (report only) |
| Trivy, dependencies | `security.yml`, `trivy-fs` | pull requests that change a dependency manifest (report only), main and weekly (red) | `package-lock.json` files and `apps/backend/pom.xml`: HIGH and CRITICAL vulnerabilities **that have a fix**. Output: the job summary and an artifact (SARIF to code scanning only when the repository is public or has Advanced Security) | main and weekly only |
| Secrets | `security.yml`, `gitleaks` | pull requests (the PR's commits), main and weekly (the whole history) | Secrets in commits; the allowlist is `.gitleaks.toml`, every entry with its reason | yes, on a finding |
| CodeQL | `security.yml`, `codeql` | main and weekly only, **and only when the repository is public or has Advanced Security** (skipped while it is private) | Java/Kotlin and JavaScript/TypeScript static analysis (`security-extended`), in the repository's Security tab | no (alerts) |
| Container images | `image-scan.yml`, `scan` (backend and web) | weekly; and on pull requests and main **only when a Dockerfile, a dependency manifest or `.dockerignore` changes** (report only on pull requests, red on main) | Trivy on a rebuild of both images: HIGH and CRITICAL with a fix. The weekly run rebuilds without cache and with fresh base images. Output: job summary and artifact | main and weekly only |
| Dependabot | `.github/dependabot.yml` | weekly | Update pull requests for npm, Maven, GitHub Actions, Dockerfiles and the Compose files | n/a |

**Who reads it.** The owner (or the person the owner names as the security contact in `SECURITY.md`) reads the **Monday run** of `Security` and `Image scan` every week (the cron times are 04:17 and 04:43 UTC, before the working week), and the job summaries and artifacts of those runs (while the repository is private there is no Security tab with code scanning alerts). A red run on `main` is read the same day. Dependabot pull requests are reviewed in the same weekly slot. Nobody is notified automatically: turn on GitHub's notification of failed workflow runs for the repository for the security contact, and enable Dependabot alerts (Settings, Code security) where the plan allows it.

**Handling a finding.**

1. **Triage within 3 working days**: is the vulnerable code reachable in our use, and is a fix available? The Trivy and audit output names the package, the installed and the fixed version. Note that the lockfile of the monorepo mixes build tooling and runtime packages (for example the Expo and ESLint tooling): a finding in a build-only package never reaches a server or a phone.
2. **Fix** by the smallest update (`npm update <package>`, a Maven property or a Dependabot pull request); for an Expo-managed package only through `npx expo install --fix` (an SDK upgrade, see `CLAUDE.md`). Run the usual checks and open a pull request.
3. **Severity targets**: critical or high with a reachable path and a fix: within 14 days (7 for anything reachable from the internet); medium: within 90 days; a finding in an image: rebuild (`images.yml` rebuilds on every push to `main`), then redeploy by the usual route (section 5).
4. **No fix yet, or not reachable**: write it down in `docs/Implementation_Plan.md` part C with the reason, the advisory id and a date to look again. For Trivy, a documented exception goes into a `.trivyignore` file at the repository root (one advisory id per line, each with a comment giving the reason and an expiry date); for gitleaks, into `.gitleaks.toml` (an exact file and rule, with a reason); for `npm audit`, the same part C row. Never silence a finding without a written reason.
5. **A secret found in the history** is treated as leaked: rotate it first (section 6), then decide on rewriting history. A development-only value that the deployed profiles already refuse (`DeploymentConfigValidator`) may be allowlisted by exact file.
6. **A CodeQL alert**: open the alert, decide (fix, or dismiss with a reason: "false positive", "used in tests", "won't fix"); a dismissed alert needs the reason in the comment.
7. **Record**: security-relevant changes go through a pull request like any other; a fixed vulnerability in children's data paths is also mentioned to the owner, who decides whether it is an incident (section 12).

**What the checks do not do.** They do not scan the running deployment (the penetration test does), they do not scan the contents of uploaded files (ClamAV does, section 7.1), they do not find authorization mistakes (see `docs/security/Pentest_Brief.md` and U-53), and a green run is not a statement that the platform is secure.

**Private repository and minutes (free plan).** The repository is private. GitHub Advanced Security is not available, so dependency review, CodeQL and the SARIF uploads are gated with `github.event.repository.private == false` and are **skipped**, not failed; they start working by themselves if the repository is made public or Advanced Security is bought. Gitleaks, Trivy, `npm audit` and Dependabot work on a private repository. The free plan has 2,000 Actions minutes a month: on pull requests only gitleaks always runs (about a minute); the dependency scans run when `package.json`, `package-lock.json` or a `pom.xml` changes; the image scan runs when a Dockerfile or a dependency manifest changes; the full set runs on main and in the weekly run. Watch the usage under Settings, Billing; if the minutes run short, drop the manual (`workflow_dispatch`) runs first, then the image scan on pull requests. **Branch protection is not enforced on a private repository on the free plan**, so the required checks `js`, `backend` and `migrations` and the review rule are a convention until the owner upgrades (U-60): every merge still goes through a pull request by agreement, and the scanning above does not replace the protection.

**If the repository is ever made public**, re-check before the switch: that no secret, personal data or internal hostname is in the history (run gitleaks over the full history, and look at `docs/`, `infra/` and the fixtures by eye); that `docs/security/` (which lists the known weaknesses) is acceptable to publish, or move it out; that `SECURITY.md` has a working contact and private vulnerability reporting is on; that branch protection and the required checks are on; and that the first runs of dependency review and CodeQL are triaged (U-56).

**First run.** Expect the first runs on GitHub to need small adjustments (the dependency graph switched on, an action version bumped, code scanning enabled for the SARIF upload, the Trivy database download rate-limited). Do not make any of these jobs a required check until it has run green for a few weeks.

## 16. Switch a payment provider on for a country (t3 payments, M22b)

Which provider collects a country's payments is **data**, not code: the enabled rows of `country_payment_providers` for the country, the one with the lowest `sort_order` being the default. Ethiopia can use Chapa or ArifPay; another country gets its own adapter later (one bean, one `payment_providers` row). Everything ships off: no country has an enabled row, and both adapters are switched off. Do the steps **in staging first** (with the provider's sandbox or test keys), then in production with the live keys. Background and what must be confirmed in each sandbox before go-live: `docs/as-built/M22b.md`; rules: `apps/backend/src/main/java/com/nemaz/school/payments/README.md`.

### 16.1 Before you start

- The commercial agreement with the provider is signed, the merchant account is verified, and the owner has decided how school fee money reaches each school (one platform account, sub-accounts or split payments: `docs/as-built/M22b.md`, follow-up 2).
- The sandbox confirmations of `docs/as-built/M22b.md` (follow-up 1) are done and recorded. **ArifPay:** until it is confirmed where its session answer reports the currency, every ArifPay success is held for a person ("needs review") instead of being confirmed automatically, so do not enable ArifPay for a country before that is settled.
- `SCHOOL_PAYMENTS_RETURN_URL` points at the web app's return page, `https://<app host>/payments/return` (no language prefix: the web app adds the payer's; it ignores and removes whatever the provider appends). The web app needs no Content-Security-Policy change for checkout (section 9.1): the browser leaves for the provider's page by a normal navigation, and the web app loads nothing from the provider.

### 16.2 Configure the adapter (environment, `.env`)

Set the variables of `infra/deploy/.env.example` ("payments"); secrets in the password manager (section 6):

- **Chapa:** `SCHOOL_PAYMENTS_CHAPA_ENABLED=true`, `SCHOOL_PAYMENTS_CHAPA_SECRET_KEY` (dashboard; live key in production), `SCHOOL_PAYMENTS_CHAPA_WEBHOOK_SECRET` (generate it, then enter the same value as the "secret hash" in the dashboard's Webhooks tab), `SCHOOL_PAYMENTS_CHAPA_CURRENCIES` (the account's ISO 4217 codes, comma separated), `SCHOOL_PAYMENTS_CHAPA_EXPECTED_MODE` (`test` in staging, `live` in production). `SCHOOL_PAYMENTS_CHAPA_BASE_URL` only if Chapa gives another API host.
- **ArifPay:** `SCHOOL_PAYMENTS_ARIFPAY_ENABLED=true`, `SCHOOL_PAYMENTS_ARIFPAY_BASE_URL` (the gateway host ArifPay gives you), `SCHOOL_PAYMENTS_ARIFPAY_API_KEY` (dashboard, API Management), `SCHOOL_PAYMENTS_ARIFPAY_WEBHOOK_SECRET` (generate it; it stays with us, ArifPay never sees it), `SCHOOL_PAYMENTS_ARIFPAY_NOTIFY_URL=https://<api host>/api/v1/payments/webhooks/ARIFPAY`, `SCHOOL_PAYMENTS_ARIFPAY_CURRENCIES`; `SCHOOL_PAYMENTS_ARIFPAY_SANDBOX=true` in a staging that uses the developer-portal sandbox only (refused in production).

Deploy (section 5). The backend **refuses to start** with an adapter switched on and a credential missing, short, a sample value, a test key or the sandbox in production (`DeploymentConfigValidator`; the message names every variable to fix, never a value).

### 16.3 Register the webhook URL with the provider

- **Chapa:** dashboard, Webhooks tab: URL `https://<api host>/api/v1/payments/webhooks/CHAPA` and the secret hash above. Chapa retries a notice that is not answered 200 (every 10 minutes, up to 72 hours).
- **ArifPay:** nothing to register: the adapter gives ArifPay a notification URL per payment (the notify URL above plus that payment's token). ArifPay does not retry notifications; the status poller (`payments.status-poll`, every minute) settles every open payment anyway.
- The path is public by design and the API bounds and rate limits it (64 KiB, `payment-webhook-ip`); nothing in Caddy or Cloudflare may require a login or a browser challenge on it (a Cloudflare bot challenge would block the provider: add a WAF skip rule for that path only).

### 16.4 Enable the provider for the country (data)

As the database owner role (section 6.1), in one transaction:

```sql
-- enable, as the country's default (sort_order 0)
insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order)
values ('<country>', '<CHAPA or ARIFPAY>', true, 0)
on conflict (country_code, provider_code) do update set is_enabled = true, sort_order = 0;
```

- **Switch the country to the other provider:** enable it with `sort_order` 0 and give the old one `sort_order` 1 (both stay available: a payer may still name the second), or set the old one's `is_enabled = false` (a payment already open with it is still checked and settled through its adapter; only new payments move). Keep both adapters configured while any payment of the old one is open.
- **Switch payments off for a country:** `update country_payment_providers set is_enabled = false where country_code = '<country>'`. New payments answer 422 `payment.no_provider`; open ones are still settled.
- The change applies to the next payment (nothing is cached). A row enabled for an adapter that is **not** configured on the instance is skipped (that country has one provider fewer) and logged as an ERROR at start (`PaymentProvidersCheck`); the instance still starts. Configure the adapter or disable the row.
- Methods (banks, wallets, cards) for display: add rows of `payment_methods` for the country and link them with `payment_provider_methods` (`is_enabled = false` until the method is confirmed on the merchant account). Payments work without them (the provider's page offers the account's methods).
- Schools also need the `payments` feature (default off, plan entitlement) before any school payable can be paid.

### 16.5 Staging smoke test (with the provider's sandbox or test keys)

1. The backend starts; `GET /actuator/health/readiness` is UP; the log shows no `PaymentProvidersCheck` error.
2. With a test payable (M31b) start a payment: the answer has a `checkoutUrl` on the provider's host; the payment row is `PENDING` with the provider's code.
3. Pay on the provider's test page and come back: `POST /api/v1/payments/{id}/confirm` answers `SUCCEEDED` (Chapa). For ArifPay: until the currency question is settled, expect `needsReview`.
4. The provider's notice arrives: `payment_webhook_events` has a `PROCESSED` row for it (`select status, failure_code from payment_webhook_events order by received_at desc limit 5`); a notice with a wrong signature (send one by hand with `curl`) is answered 401 and stores nothing.
5. A failed and a cancelled test payment end `FAILED` / `CANCELLED`; one left open ends `CANCELLED` (`EXPIRED`) after the checkout time plus the grace.
6. The log and `payment_transactions` contain no key, no webhook body and no payer name or phone (search the log for the key's first characters).
7. Record the answers of each case as contract-test fixtures (`apps/backend/src/test/resources/payments/<provider>`) if they differ from the documented ones, and fix the adapter in a pull request before production.

### 16.6 Watch

The weekly checklist of section 7 gains: payments stuck in `PENDING` past their expiry (the poller cannot reach the provider), `payment_webhook_events` with `status = 'FAILED'`, mismatches (`verification_status = 'MISMATCH'`, a person decides: M29), and repeated `<provider>_circuit_open` or `<provider>_http_5xx` warnings in the log.

## 17. Open the tutor listing subscription for a country (M27 part B)

0. **The ban marker key.** Set `SCHOOL_TUTORS_BAN_MARKERS_KEYS_K1` (base64 of 32 random bytes) and `SCHOOL_TUTORS_BAN_MARKERS_ACTIVE_KEY_ID=k1` before
   any tutor can sign up (without them profile creation answers 503). To rotate, add `..._K2`, switch the active id, and keep the old key
   listed for as long as markers made with it may exist (the retention setting `tutor_listing.ban_marker_retention_days`).
0. **The tutor terms and the family notice are DRAFT placeholders.** `R__60_policies.sql` publishes `TUTOR_TERMS` and `TUTOR_FAMILY_NOTICE`
   (and the contact-details notice of the message bundles) in every environment, marked "DRAFT: requires legal review". Before any price
   is set or `tutor_directory.enabled` is switched on in production, publish lawyer-approved texts for the country as a new version label
   (both languages), never by editing a published version.
1. The country needs an enabled payment provider (section 16) that collects the currency (a price in another currency is refused, 422 `billing.currency_not_collectable`), and `tutor_directory.enabled` on for it. **Rollout order: set the `TUTOR_PRO` prices of a country before switching `tutor_directory.enabled` on for it.** A listing without a live subscription run (trial, paid period or grace) is hidden, and tutors already listed are not grandfathered: once the directory is on and the subscription exists, every tutor needs a trial or a payment to show.
2. Set the price as a platform administrator: `POST /api/v1/platform/billing/plans/TUTOR_PRO/prices` (`countryCode`, `currencyCode`, `amountMinor`, `kind` STANDARD, optional `effectiveFrom`). Nothing is seeded: **a country without a price cannot be subscribed**. A price is for the plan's billing period at the time it is added: if the plan's period is changed later, the old prices stop being quoted and every country needs a new price. A change is a new version; a promotion is a `PROMOTION` version with an end; `.../prices/{id}/retire` stops offering a price. Every change is audited; invoices already issued keep their price.
3. Trial, grace, reminder offsets, invoice validity and the directory search limits are settings (`tutor_listing.*`, `tutor_directory.search_*`), changed through `PUT /api/v1/platform/settings` at platform or country scope (floors and ceilings are in the definitions).
4. Watch: the jobs `tutors.listing-lifecycle` and `billing.invoice-expiry` (platform health overview), `payment_invoice` payments confirmed but not settled (`payments` SUCCEEDED with no `platform_invoice_payments` row; the outbox retries every minute), and `platform_invoice_payments.outcome = 'SURPLUS'` rows (money to return outside the system, then void the invoice as a reversal if it was a mistake).

## 18. Sign-in codes by SMS (provider onboarding, budgets, alerts)

Sign-in codes, invitation codes and invitation texts go out through the `sms` module (`school.sms.provider=routed`). Everything a platform administrator decides is in the console (Platform, SMS delivery); everything that is a secret or only the operator may decide is in `/opt/school/.env`. Design and the adapter reference: `docs/ops/sms-provider-adapter.md`.

### 18.1 Onboard a provider (once per provider, then once per country)

1. **At the provider:** open the account, ask for the countries you need and register the **sender id** per country if the country requires one (the operator or regulator may take days). Create an API key or token with the least rights that can send; set a spending alert at the provider as well. For Africa's Talking: username and API key (use the sandbox first).
2. **On the server (`/opt/school/.env`):** add one variable per credential, with the prefix `SCHOOL_SMS_SECRET_`: for example `SCHOOL_SMS_SECRET_AT_API_KEY=...`. For a generic gateway also add its host to `SCHOOL_SMS_GATEWAY_ALLOWED_HOSTS` (comma separated, host names only; the API refuses a gateway on any other host and any internal address). Pass the variables to the backend service in `infra/deploy/docker-compose.yml` (the file lists the example names; add the ones you invented) and `docker compose up -d backend`. Never put a value anywhere else.
3. **In the console, Providers:** create the provider (kind, id, name), edit its configuration (the example is a template; credentials only as `{secret:SCHOOL_SMS_SECRET_...}` or `"apiKeySecretRef"`), switch it on. It shows **Ready** only when the configuration is valid and every named variable is set on the server; a missing one is listed by name.
4. **If the provider sends delivery reports:** choose the webhook mode (a signature of the body, or a shared token in a header), the header name and the variable that holds the secret, and register `https://<API_HOST>/api/v1/sms/receipts/<provider id>` at the provider. Without receipts a message stays "Accepted".
5. **In the console, Countries:** switch the country on for sign-in codes, list its providers in order (the first is used, the next ones are tried after a transient failure), set the sender id and, if you want, the country's own budgets and rates. The API refuses to switch a country on with a provider that is not ready.
6. **Send the test message** (top right): it goes to your own verified number through the whole path (limits, budgets, provider) and tells you the outcome. Three per hour.
7. **Pilot:** keep the budgets low for the first days (`sms.budget.hourly`, `sms.budget.daily` for the country), watch the Delivery tab, then raise them within their bounds.

### 18.2 First start of a new deployment

A deployed profile refuses to start while the platform default country has no ready SMS configuration (nobody could sign in). On the very first start there is nothing configured yet: start once with `SCHOOL_SMS_DEFER_CONFIG_CHECK=true` (an alert "No country is ready for sign-in codes" stays open), sign in as the bootstrap administrator, then complete 18.1, **remove the variable** and restart. The bootstrap administrator can only sign in once a provider works: either configure the first provider and country directly in the database (`sms_providers`, `sms_country_config`; the columns are those of the console, the configuration is JSON as in the adapter document) or use staging's console sender for the very first sign-in on a separate staging copy, never in production.

### 18.3 Budgets, limits and what an alert means

The numbers are settings (`sms.*`, platform and country scope) with a **safe bound** that nobody can pass, the console shows it beside each value, and a value found outside it is pulled back when read. Defaults: 5 codes per number per hour, 12 code requests per client address per hour, 30 seconds between two codes to one number, 300 texts per country per hour and 2000 per day.

| Alert | Meaning | What to do |
|---|---|---|
| Hourly or daily budget used up | Sending to that country stopped until the window ends. Either real traffic or someone pumping texts | Open the Delivery tab: many REJECTED or THROTTLED rows from one prefix, or a sudden jump, is abuse (add the prefix to the deny list, lower the country's per-prefix rate). Real traffic: raise the budget within its bound |
| A provider is failing and was paused | Several failures in a row: the provider is skipped for a minute and the next provider is used | Check the provider's status page, credentials and balance; the circuit closes by itself after one good message |
| No provider for a country | The country is on but none of its providers is switched on and ready | Fix the provider (missing variable, switched off) or switch the country off |
| Limits could not be checked | Redis was unreachable; every send stopped by design | Restore Redis (section 3); nothing needs resending, people ask again |
| No provider for a country (also for an enabled country nobody configured) | Every code to that country is dropped | Configure it (18.1) or leave it: the alert says which country |
| No country is ready for sign-in codes | The application started with the deferred check | Complete 18.1 |
| Switch-off of the start check was left on | `SCHOOL_SMS_DEFER_CONFIG_CHECK` is still set although everything is ready; the alert is raised at every start until the variable is removed, then closes by itself | Remove the variable from `.env` and restart |

A country's rate and budgets are shared: sign-in codes of existing accounts may use all of it, invitations at most 30 percent and announcements at most 30 percent (settings `sms.share.*`, 80 percent together at most), so a flood of invitation requests or a large urgent announcement cannot stop people from signing in. Announcement texts that the country's limits hold back are not failed: they wait and are offered again every two minutes for six hours. The Africa's Talking sandbox is refused in a deployed environment (the provider shows "not ready"). The platform default country cannot be switched off.

Acknowledge an alert after you acted on it. Alerts also show in the system health overview (section 3), which is red while one is open.

### 18.4 The ledger

`sms_delivery_attempts` is append-only and holds, per provider call, the country, provider, a masked number, the status, the provider's message id, a short error code and the cost the provider reported; receipts are appended as their own rows. It never holds a code, a text or a full number. Rows older than `SCHOOL_SMS_LEDGER_RETENTION` (180 days) are deleted by the nightly job `sms.retention` (visible in the health overview). To look at one provider's day: `select status, error_code, count(*) from sms_delivery_attempts where provider_id = '<id>' and occurred_at > now() - interval '1 day' group by 1, 2 order by 3 desc;`.

### 18.5 When a provider changes or is dropped

Add the new provider and make it first in each country's list while the old one stays second; after a day of clean delivery remove the old one from the countries, switch it off, delete its variables from `.env`, revoke its key at the provider. A provider that is the only one of a country that sends codes cannot be switched off (the API answers 409).

## 19. Online classroom: the video provider (Cloudflare RealtimeKit, M45)

Live tutoring lessons (D56) run through Cloudflare RealtimeKit; the `classroom` module creates rooms and seats and mints one token per
join. **Everything ships off:** the adapter is switched off, `classroom.provider` is `SIMULATED` (a deployed instance has no simulated
adapter, so every join is refused with 503 until this section is done), and no product module joins anybody until M46. Do the steps **in
staging first**. Rules: `apps/backend/src/main/java/com/nemaz/school/classroom/README.md`; what was built and what must still be
confirmed: `docs/as-built/M45.md`.

### 19.1 At Cloudflare (owner or operator)

1. A Cloudflare account (the same one as the edge, or a separate one for media), with RealtimeKit enabled. Note the **account id**.
2. Create a **RealtimeKit app** (one per environment: staging and production never share an app). Note the **app id**.
3. Create the **eight presets** in the app and write their exact names down. Every preset: **no recording permission**, no
   livestream, no transcription; **chat, polls, file upload and plugins OFF in every preset (host, learner and observer)**: the kit's
   chat is an unmoderated side channel between an adult and a child (it can carry files and keeps drafts in the browser), so
   nothing in a lesson may let participants message each other. The web classroom also removes those elements from the kit's UI
   (`apps/web/lib/lessons/classroom-config.ts`), but that is the second lock: the preset is the first, because the provider's
   permissions are enforced on its side whatever a client shows.
   - **Host, video** and **host, audio** (the tutor): camera (video preset only) and microphone, screen share allowed, no recording;
     meeting type Video or Audio respectively (the meeting type sets the price).
   - **Learner, video** and **learner, audio** (the booking adult's device, shown with the child's first name): camera (video only) and
     microphone; **no private chat, no kicking, no muting others, no screen share, no recording**; meeting type Video or Audio.
   - **Observer** (an adult who watches): view only: no camera, no microphone, no chat, no kicking, no recording. The cost estimate
     counts observers at the video rate.
   - **Group learner, video** and **group learner, audio**, and **group observer** (M47 group sessions: several families in one room;
     D64): **host-centred**. The participant sees and hears **only the host**: subscribe to the host's audio and video only, **no
     participant list, the names of the other participants hidden**, no chat, no polls, no files, no plugins, no private chat, no kicking,
     no muting others, no screen share, no recording. The learner presets keep the camera (video only) and microphone for the host to
     see and hear; the group observer has neither. Meeting type Video or Audio. Never reuse the one-to-one learner presets for groups.
   - **Whiteboard plugin: not enabled** in any preset (D62: the provider keeps boards indefinitely and cannot delete them; the platform
     refuses `classroom.whiteboard_enabled` in this release).
4. Create an **API token** with the RealtimeKit permission of this account only (no other Cloudflare permission). Store it in the
   password manager (section 6).
5. **Webhooks:** register `https://<API_HOST>/api/v1/classroom/webhooks/realtimekit` for the events `meeting.started`, `meeting.ended`,
   `meeting.participantJoined` and `meeting.participantLeft` (nothing else is needed). The provider signs each notice (`rtk-signature`,
   RSA-SHA256 over the body) with the key it publishes at `https://api.realtime.cloudflare.com/.well-known/webhooks.json`; the API
   fetches that key itself. Nothing in Caddy or Cloudflare may require a login or a browser challenge on this path (add a WAF skip rule
   for that path only, as for the payment webhooks).

### 19.2 On the server (`/opt/school/.env`)

Set the variables of `infra/deploy/.env.example` ("online classroom"):

- `SCHOOL_CLASSROOM_REALTIMEKIT_ENABLED=true`, `SCHOOL_CLASSROOM_REALTIMEKIT_ACCOUNT_ID`, `SCHOOL_CLASSROOM_REALTIMEKIT_APP_ID`.
- The token **by name**: `SCHOOL_CLASSROOM_REALTIMEKIT_API_TOKEN_REF=SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN` and the token itself in
  `SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN` (a reference may only name a `SCHOOL_CLASSROOM_SECRET_...` variable). Pass both to the backend
  service in `infra/deploy/docker-compose.yml`.
- Optional: `SCHOOL_CLASSROOM_REALTIMEKIT_WEBHOOK_PUBLIC_KEY`, a pinned PEM public key (`-----BEGIN PUBLIC KEY-----`), only if the
  operator wants to pin the provider's key instead of fetching it; a pinned key is never refreshed, so a rotation at the provider then
  needs a new value here.
- The API calls only `api.cloudflare.com` (the API) and `api.realtime.cloudflare.com` (the webhook key), over https; any other host
  is refused (the adapter refuses to start, `DeploymentConfigValidator` refuses the start). If outbound traffic is filtered, allow those
  two hosts.

Deploy (section 5). The backend refuses to start with the adapter switched on and the account, app, token reference or the token
missing or a sample value, a host other than the two above, or the simulated provider switched on (`DeploymentConfigValidator`; the
message names variables, never values).

### 19.3 In the console (platform settings)

As a platform administrator, `PUT /api/v1/platform/settings` at platform scope, in this order:

1. `classroom.presets.host_video`, `host_audio`, `learner_video`, `learner_audio`, `observer`, `group_learner_video`,
   `group_learner_audio`, `group_observer`: the exact preset names of 19.1 (eight presets; a group seat never falls back to a one-to-one
   preset: a blank group preset refuses the join with 503). **Name each preset for what it is** (interim guard, 409
   `classroom.preset_name_invalid`): the two `group_learner_*` names must contain "learner", `group_observer` must contain "observer", and
   the `host_*` names must contain neither word (case does not matter), so that swapping a host and a group preset cannot be set by
   mistake. The join answer also carries `hostRef`, the host seat's opaque id, which the group clients use to show only the tutor
   (see the as-built note of M47b for what to confirm on staging).
2. `classroom.provider` = `REALTIMEKIT`. Refused (409 `classroom.provider_not_configured`) while the adapter is not configured on the
   instance, and (409 `classroom.presets_missing`) while a preset is blank; a preset cannot be blanked while REALTIMEKIT is chosen.
   Existing rooms keep the provider they were created with.
3. `classroom.join_opens_minutes` (10; 0 to 30): how early people may join.
4. Leave `classroom.whiteboard_enabled` and `classroom.chat_persist` off (both are refused on in this release).
5. Cost rates (`classroom.cost.*`, defined with the tutoring settings of M44): the provider's price per participant-minute in micro-USD
   (video 2000 = $0.002, audio-only 500 = $0.0005 as of 10 December 2026; check the provider's pricing page). While they are not set,
   estimated costs count zero.

At start the log says, by name only, when the chosen provider has no adapter (INFO for the default `SIMULATED`, ERROR for
`REALTIMEKIT`) or a preset is missing (ERROR).

### 19.4 Before switching on (checklist)

- Presets checked by a second person against 19.1 (no recording permission anywhere, learner presets without private chat, kicking or
  screen share, observer view only, no whiteboard).
- The create-meeting request is confirmed in staging: the adapter sends only `title` (our opaque room reference) and
  `record_on_start: false`; other fields of the create call are not confirmed and not sent (`docs/as-built/M45.md`).
- A staging smoke test with the test owner of a later milestone (M46): a join answers a token that expires 15 minutes after the lesson;
  a notice with a wrong signature is answered 401 and stores nothing; the provider's notices appear in `classroom_webhook_events`
  (`select event_type, status, outcome, count(*) from classroom_webhook_events group by 1, 2, 3`); after a lesson,
  `classroom_usage` has the seconds of each seat; the nightly `classroom.usage-reconcile` marks rooms reconciled.
- The log contains no token, no API token and no learner's name (search for the token's first characters).
- The web classroom page (`/{locale}/tutoring/classroom/{bookingId}`, M46w) is opened in staging by the tutor and by the family with the
  browser console open: the room loads and both hear each other, the console shows no `Refused to ...` / `violates the following
  Content-Security-Policy directive` message (the classroom's origins are in `apps/web/lib/server/csp.ts`, section 9.1), the
  browser asks for the camera and the microphone only after the person presses a button in the kit, and the same asks are refused on
  any other page (`Permissions-Policy`). The class-code sign-in (`/{locale}/student-code`) and the classroom are reached by whole
  document loads (plain links, not client-side navigation: the headers belong to the document), so open them from the sign-in page,
  the landing page and a lesson in a fresh tab and confirm the camera (and microphone) prompt appears there and the CSP console is
  clean. **Network panel, filter `fonts.g`:** the classroom page must make no request to `fonts.googleapis.com` or
  `fonts.gstatic.com` (the kit's default config asks for a Google font; ours does not, and removes any such link). **Chat, polls,
  files and plugins:** none of them appears in the room's controls for the tutor, the learner or the observer, and `localStorage`
  holds no `rtk-*`, `Realtimekit::*` or `[Realtimekit]*` key after Leave. **Leave:** after Leave, closing the tab and navigating
  away, the seat shows as left in the provider's dashboard and `classroom_presence` has the leave interval of that seat. Nothing in the address, in `localStorage`/`sessionStorage` or in the network panel's
  page requests carries the seat's token other than the one join call and the provider's own connection.
- **A group room (M47w, `/{locale}/tutoring/classroom/{sessionId}?group=1`) is host-centred (D64), checked with a tutor and two
  learners (one video, one audio) and an observer in staging.** The preset is the first lock (19.1: other participants hidden, only
  the host subscribed); the web adds a second (`restrictGroupSeatConfig`, `hostOnlyMeeting` in `apps/web/lib/lessons/classroom-config.ts`).
  Check from each learner's and the observer's browser: the grid shows **only the host's tile**; there is **no participant count, no
  viewer count, no name tag on any tile or shared screen, no "X joined" or "X left" notice, no captions or transcript, no participant
  list**; the tutor sees their learners' tiles. The web recognises the host as the participant whose preset name is not the seat's
  own and does not read as a learner or an observer (`NON_HOST_PRESET`: the words *learner*, *observer*, *viewer*, *student*), so **name
  the group presets with those words** (19.1 does) and confirm that the host's tile is the one shown; if the tutor's preset name
  contains one of them, the host's tile would be hidden. A learner who edits the address to `host=1` still gets the restricted seat
  (it follows the role the API put in the ticket).
- The family notice of the video provider (`TUTORING_FAMILY_NOTICE`, counsel) exists before any family joins (D56, M46).

### 19.5 What the provider keeps (data retention, as documented on 10 December 2026)

Meeting and participant records indefinitely; chat 7 days unless persisted (the platform does not persist it); recordings 7 days (the
platform never records: no preset may record, `record_on_start` is never sent); whiteboards indefinitely with no delete (the whiteboard
stays off). The provider receives a random seat reference (`custom_participant_id`, never a user id), the first name the owner supplied,
the preset name and the token's validity; never a picture, a surname, a school, an age or a lesson text. On our side: rooms, seats,
presence and usage for 400 days (`SCHOOL_CLASSROOM_ROOM_RETENTION`), first names on seats 30 days after the lesson
(`SCHOOL_CLASSROOM_DISPLAY_NAME_RETENTION`), webhook event ids 30 days (`classroom.retention`, nightly).

### 19.6 Watch

The weekly checklist of section 7 gains: `classroom_rooms` with `status in ('CLOSED', 'REVOKED') and provider_closed_at is null` (the
provider could not be told to end a cancelled lesson; the nightly job retries, and a join notice into such a room ends it again);
repeated `realtimekit_unauthorized` or `realtimekit_http_4xx` errors (token or preset wrong); `Classroom webhook refused` warnings
(a burst means someone is probing the endpoint; a steady stream after a rotation means the key could not be fetched); and the job
`classroom.usage-reconcile` in the health overview. To rotate the API token: create the new token, put it in
`SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN`, restart the backend, then delete the old token at Cloudflare.

## 20. Tutor marketplace: lesson refunds and disputes (finance and operations, M46)

Money for an online lesson is collected by the platform's merchant account (the payment core). The platform never asks a provider for a
refund (D30, D60): **a refund is a record** that finance approves, pays back outside the system and records with its reference.

1. **Who.** Platform administrators hold both `platform.tutoring.finance` (refunds) and `platform.tutoring.manage` (bookings, cancellations,
   disputes). Nobody approves or records a refund, cancels, refunds or decides a dispute of a lesson they booked, paid for or taught: ask a
   colleague.
2. **Where refunds come from** (`GET /api/v1/platform/tutoring/refunds?status=REQUESTED`, oldest first): a family cancelled in time
   (`CANCELLED_BY_FAMILY`), the tutor or the platform cancelled (`CANCELLED_BY_TUTOR`, `CANCELLED_BY_PLATFORM`: also a suspended tutor, an ended
   guardian link, an erased account), the tutor did not come (`TUTOR_ABSENT`), a dispute was decided for the family (`DISPUTE_UPHELD`), the
   platform refunded a completed lesson (its own reason code), a payment arrived after the slot was taken (`LATE_PAYMENT_SLOT_GONE`), the tutor
   or the learner was gone when it arrived (`BASIS_GONE`), a second payment of a paid lesson (`DUPLICATE_PAYMENT`) or an unexpected amount
   (`AMOUNT_MISMATCH`). Each row names the payment, the payer's id and the provider; the amount is the whole price (partial refunds do not
   exist).
3. **Approve** (`POST .../refunds/{id}/approve`), **return the money** through the provider's dashboard or a bank transfer to the payer, then
   **record** it (`POST .../refunds/{id}/record` with the transfer's reference, 1 to 100 characters). Above
   `tutoring.refund_second_approval_minor` (per country) a second finance person records it. Recording tells the payer (a generic notice) and
   turns a cancelled booking into REFUNDED. Never record before the money left.
4. **Disputes.** A family may dispute a completed lesson until its earnings are released (`tutoring.earnings_hold_days`). Operations read the
   booking (`GET /api/v1/platform/tutoring/bookings/{id}`: the note is the family's words, the read is audited) and decide
   (`POST .../dispute-decision`: `COMPLETED` pays the tutor after the hold, `REFUNDED` reverses the earning and opens a refund). Ask the tutor
   through the inquiry conversation if needed; never copy the note elsewhere.
5. **A refund after the earning was released** writes a `REVERSAL` from the tutor's available balance; the balance may go below zero, which
   blocks payouts until it is earned back (M49).
6. **Settlement waits** for the classroom's nightly reconciliation (04:10 UTC) or `tutoring.settlement_wait_hours` (26) after a lesson's end. A
   lesson stuck in IN_PROGRESS a day later means the job `tutoring.lesson-settlement` is failing: check it in the health overview.

7. **Moving a lesson** (Console → Lesson bookings → the booking → **Move the lesson**, `platform.tutoring.manage`; MK small gaps). Use it when a lesson has to
   change time and both sides agree (the tutor or the family asked, a scheduling mistake, a video-provider outage): a CONFIRMED lesson that has not started goes to another
   start of **the same length** that the tutor's availability offers (the tutor's weekly windows, days off, notice and horizon; the lesson's service must still be ACTIVE).
   Pick the time on the clock of the console's own time zone (the dialog names it) and a reason from the list. **No money changes**: the payment, the price and the
   commission stay; for another length cancel the lesson (a full refund) and let the family book again. A clash with another lesson of the tutor or of the child is refused
   and nothing moves; a lesson moved five times, a lesson that has started or been entered, and one of your own are refused too. Both sides get a generic notice (no time,
   no reason): tell them the new time yourself if needed, the lesson page shows it. Families and tutors cannot move a lesson themselves.

### 20.1 Group classes (M47)

A family pays for a whole weekly time of a group class at once; refunds use the same queue and steps as above. What is different:

1. **Partial refunds exist.** A refund row names the enrolment (`groupEnrolmentId`) and, when it returns one session's share, the session
   (`groupSessionId`). Reasons: `CANCELLED_BY_FAMILY` (the sessions starting at least `tutoring.cancel_free_hours` later; the earlier ones stay
   paid), `CANCELLED_BY_PLATFORM` (operations cancelled one enrolment: the sessions not started), `SECTION_CANCELLED` (the tutor, operations, a
   suspension, an erasure or the minimum not reached at the deadline: the sessions not started), `TUTOR_ABSENT` (one session the tutor missed,
   its share only), `LATE_PAYMENT_SEAT_GONE` (a payment after the place was given to somebody else: in full), `BASIS_GONE`, `DUPLICATE_PAYMENT`,
   `AMOUNT_MISMATCH`. One payment can therefore have several refunds (one per missed session plus at most one for the rest): add them up before
   returning money, never return more than the payment.
2. **Cancelling** (`platform.tutoring.manage`): a whole weekly time with `POST /api/v1/platform/tutoring/group-sections/{id}/cancel` or one
   enrolment with `POST /api/v1/platform/tutoring/group-enrolments/{id}/cancel`, with a reason code; every session that has not started is
   refunded and the families and the tutor are told (generic texts). Sessions that started are still settled from the tutor's presence. You
   cannot cancel a time in which you booked, paid or teach (ask a colleague).
3. **Reading** a weekly time (`GET .../group-sections/{id}`, audited): ids, money, states, refunds and how many times the tutor cancelled; no
   names. Families' first names are never shown to operations.
4. **Jobs:** `tutoring.group-sections` (every minute: holds, deadlines, the minimum, RUNNING), `tutoring.group-settlement` (every five minutes:
   sessions, then releases) and `tutoring.group-reminders`. A session still SCHEDULED a day after its end means the settlement job is failing:
   check the health overview.
5. **Disputes of a held session (operations, M47c).** A family may report a problem with one session that took place and that it paid
   for, until the session's earnings would be released (`tutoring.earnings_hold_days` after it was settled). While the dispute is open that
   family's share of that session is **not released** to the tutor, whatever the time. The queue is the console's **Group class disputes**
   (`GET /api/v1/platform/tutoring/group-disputes?status=OPEN`, oldest first; ids, the session, the share, the reason code). Open one to read
   the family's note (each opening is audited and counted). Decide with `POST .../group-disputes/{id}/decision`: `COMPLETED` (the tutor keeps
   the share; released at once if the hold has passed, else at its time) or `REFUNDED` (a refund row `DISPUTE_UPHELD` of the share appears in
   the refund queue and the tutor's earning and the commission are taken back now). Ask the tutor or the family for their side outside the
   system if needed; never copy the note anywhere. You cannot decide a dispute of a class you teach, booked or paid for (ask a colleague).
   Work the queue at least daily: an open dispute holds the tutor's money (the console shows how many days the oldest open one has
   waited). The reason must fit the decision (keeping it paid: "no fault found" or another reason; a refund: a fault or another reason). The
   tutor sees only that a session has an open dispute; when a single family paid for that session the tutor can guess who reported it, so
   watch for retaliation and treat it as a conduct matter.
6. **Refunding held sessions after settlement (finance, M47c).** For goodwill or a service failure that no dispute covers, open the
   enrolment (from the weekly time's page, or `GET /api/v1/platform/tutoring/group-enrolments/{id}`), choose the sessions marked refundable
   and refund them with a reason code (`POST .../group-enrolments/{id}/refund`). Each session's share can be refunded once; the API refuses
   more than was paid (less what is already owed back), a session that did not take place and a session with an open dispute (decide the
   dispute instead). One decision writes one refund row per session that share a `batchId`: approve and record them like any refund. **The
   second-person rule counts the total of every refund of held sessions of that payment**, all decisions together: once it is above
   `tutoring.refund_second_approval_minor` another finance person records every such row, even when each row or each decision alone is
   below it (splitting a refund into several decisions does not avoid it). The tutor's earnings are taken back when you refund (from the available balance when
   already released; a balance that goes negative blocks payout requests until earned back); the tutor gets a generic notice.

**HOME group classes (M47d).** A class at a physical place carries no money: there is nothing for finance to refund, approve or pay out, and no
payment, wallet entry or classroom exists for it. What operations may meet: (a) cancelling a HOME weekly time (the same cancel endpoint and reasons
as above) ends every request and place of it, tells the families and the tutor once (generic text) and erases its venue; (b) the jobs
`tutoring.group-sections` (also ends unanswered requests after `tutoring.home_request_expiry_hours`), `tutoring.group-settlement` (a session of a
HOME time simply completes: no presence is read) and `tutoring.group-venue-retention` (hourly: a venue nobody ended is erased once the last session is
two hours and a day past); (c) the venue cannot be read by operations (no endpoint; the support view lists no venue); (d) switching
`tutoring.home_enabled` on needs the encryption key (409 `tutoring.home_key_required`), HOME classes also need `tutoring.group_classes_enabled`.
A complaint about a home class is a report of the tutor or of a person (the existing reportable targets).

### 20.2 Payouts, payout accounts and the marketplace reports (finance, M49)

A payout is a **record of a transfer** finance makes outside the system (a bank or mobile-wallet transfer, D60). The platform never calls a
payout API. Everything is in the console's **Marketplace** section (`/platform/marketplace`), or the endpoints under
`/api/v1/platform/tutoring/payout-*` and `/payouts` (`platform.tutoring.finance`, platform administrators).

1. **Payout methods first.** A tutor can only add an account of a method of their country. Add each bank or wallet once
   (`PUT .../payout-methods/{CODE}`: country, kind BANK or MOBILE_WALLET, the institution's name, optionally a regular expression the account
   number must match, e.g. `^[0-9]{13}$`). A method stays in its country; switch it off (`enabled: false`) rather than deleting it.
2. **Check new accounts** (Payouts, tab Accounts, `status=UNVERIFIED`). Press **Show number** only when you are about to check it with the
   bank or wallet (each read is audited and limited to 60 an hour); compare the holder's name, then **Verify** or **Reject** with a reason code.
   Never copy the number into a ticket, chat or spreadsheet. You cannot check your own account (ask a colleague). A verified account that turns
   out wrong can be rejected unless a payout to it is open.
3. **Work the payout queue** (tab Requests, oldest first). Each open request shows what the tutor may still be paid besides it. **Review**
   (optional) → **Approve** → above `tutoring.payout_second_approval_minor` (per country) a **different** finance person gives the second
   approval → make the transfer → **Mark paid** with the transfer's reference (only after the money left). Paying writes the `PAYOUT` ledger
   entry; the tutor gets a generic notice. **Reject** (with a reason code) any open request you will not pay: nothing was paid and the amount
   is available again. If the bank returns the money, **Mark failed** with a reason: the amount is credited back (`PAYOUT_RETURNED`).
   A tutor can **withdraw** their own request while it is still REQUESTED (status WITHDRAWN in the queue's filter, no notice, nothing in the ledger); once you have taken a request in (Review or Approve) the tutor can no longer withdraw it, and a request you open at the same moment is decided by whoever reaches it first (the other gets 409 `tutoring.payout_invalid_state`).
4. **A transfer that was made is always recorded.** Marking an APPROVED payout PAID is never refused for the balance: if a refund after release
   took money back after the approval, the tutor's available balance goes negative, which blocks new requests until lessons earn it back (follow
   up with the tutor if needed). **409 `tutoring.payout_exceeds_balance` when approving** means the money is no longer there before anything was
   sent: reject the request (`BALANCE_CHANGED`); the tutor can ask again for what is left. An APPROVED payout can be rejected **only** with
   `NOT_TRANSFERRED`, and only when you are sure no money left. A payout that comes back as `WRONG_ACCOUNT` or `ACCOUNT_CLOSED` sends the account
   back to UNVERIFIED: check it again before the next payout. When a tutor's account is erased, requests not yet approved are rejected by the
   system; an APPROVED one stays for you to record (PAID) or reject (`NOT_TRANSFERRED`). Payouts are only in the currency of the tutor's
   country. Nobody may act on their own payout (409 `tutoring.payout_own`).
4a. **Keys.** Account numbers are sealed with the tutoring keys (`school.tutoring.encryption.*`, Runbook section 6). When the active key
   rotates, existing accounts are **not re-sealed**: keep every old key listed until no live account uses it (the accounts are removed or
   erased); a key that is gone makes those numbers unreadable (503) even for finance.
5. **Settings** (Marketplace → Settings, `platform.settings.manage` plus `platform.tutoring.finance` for money keys):
   `tutoring.payout_min_minor`, `tutoring.payout_second_approval_minor`, `tutoring.refund_second_approval_minor`, the commission, the classroom
   cost rates and **the exchange rate of every currency a country prices lessons in** (`classroom.cost.fx.<CUR>`: without it online prices in
   that currency are refused and the reports show no provider cost), and `tutoring.processing_cost_bps` (the providers' fee estimate for the
   reports; 0 until set). The plan prices of the listing stay under Billing. Listing renewal is always manual.
6. **Reports** (Marketplace → Reports): counts come from the nightly aggregates (`analytics.daily`, 02:40 UTC: through yesterday), money is
   summed live per currency (never added across currencies). Contribution = commission − provider cost − processing cost; a missing exchange
   rate shows as "no rate" rather than a guess. The CSV export is audited and limited (20 an hour); it contains totals only, never a person.
7. **Listing administration** (Marketplace → Subscriptions, `platform.tutoring.manage`): extend a live run (1 to 366 days, no charge),
   suspend it (hidden at once and frozen; paid lessons are not cancelled; use the reviewers' suspension of the profile for safety) or reinstate
   it, always with a reason code and, if useful, a short note (kept only with the action). You cannot act on your own listing.

### 20.3 School payouts: paying schools the money families paid in the app (finance, D46)

The platform's merchant account collects in-app fee payments for schools; each school is paid out by a **bank transfer you make outside the
system and record here** (no provider payout or split-settlement API; D46 and the pattern of 20.2). Everything is in the console's
**School payouts** section (`/platform/school-payouts`) or under `/api/v1/platform/school-payouts` (`platform.school_payouts.manage`,
platform administrators). Rules: `apps/backend/src/main/java/com/nemaz/school/settlements/README.md`.

0. **Before switching on** (owner and counsel, not code): confirm that the provider's merchant terms and the law allow the platform to collect
   on behalf of schools (D46). Then set the keys (below), review the settings and switch `settlements.enabled` on for a country (or the
   platform). The settlement ledger is kept even while it is off, so nothing collected before is lost.
1. **Keys.** `SCHOOL_SETTLEMENTS_ENCRYPTION_KEYS_K1` (and `_K2` for rotation) with `SCHOOL_SETTLEMENTS_ENCRYPTION_ACTIVE_KEY_ID`:
   `openssl rand -base64 32` per key. Without an active key no account can be registered or read (503 `settlement.encryption_unavailable`);
   a repository key or a malformed one stops a staging or production start. There is **no re-encryption**: keep every old key configured
   while a live account uses it (`select distinct split_part(account_envelope, '.', 2) from school_payout_accounts where account_envelope is not
   null`). A lost key makes those numbers unreadable (the schools register their accounts again); it never exposes them.
2. **Check accounts** (tab Accounts to check). Press **Show the full number** only when you are about to check it with the bank; compare the
   holder with the school's registration documents (a school account, not a person's, unless the school's contract says otherwise). Never copy
   the number into a ticket, chat or spreadsheet. **Mark as checked** or **Do not accept** with a reason code. You cannot check an account you
   registered. Every change of account by a school starts unchecked again and is told to the school's other finance people: if a change looks
   unexpected, call the school on a number you already have before you check it.
3. **Prepare a payout** (tab Balances, "Only schools owed money"). **Prepare a payout** covers every entry past the hold period
   (`settlements.hold_days`, default 7) not yet paid out, minus the platform's processing cost (`settlements.processing_cost_bps`, default 0)
   and any reversals. One open payout per school. 409 `settlement.nothing_to_pay` means reversals took more than was collected since: wait for
   new collections.
4. **Approve, transfer, record** (tab Payouts). **Every payout needs two approvals by two people, whatever the amount** (owner decision,
   16 December 2026): **Approve** (anyone in platform finance, also who prepared it), then the **second approval** by somebody who neither
   prepared nor first approved it (409 `settlement.payout_second_person`; so a team of two works when the one who prepares it also gives the
   first approval, and needs a third person when somebody else gave it); make the bank transfer; **Record the transfer** with the bank's reference (only after the money left):
   this writes the `PAYOUT` entry and tells the school's finance people (school name only). 409 `settlement.payout_exceeds_balance` at an
   approval means money was reversed since the payout was prepared: **Reject** it (`BALANCE_CHANGED`) and prepare a new one. An APPROVED payout
   can be rejected **only** as `NOT_TRANSFERRED`, and only when you are sure no money left. Nobody who registered the school's account acts on
   a payout to it (409 `settlement.payout_own`).
5. **A transfer came back**: **Record that it came back** with the reason. The amount is owed again (`PAYOUT_RETURNED`) and covered by the next
   payout; `WRONG_ACCOUNT` or `ACCOUNT_CLOSED` sends the account back to unchecked.
6. **Reversals** (refunds, chargebacks): mark the payment reversed in the console's **Reconciliation** section (20.4), never in the database
   (a REVERSED payment without its reversal row is refused at commit). The school's ledger writes the reversal at once; the sweep
   (`settlements.sweep`, every five minutes) stays the safety net. If the money was already paid out, the school's balance goes negative and is
   recovered from its next collections; tell the school.
7. **Reconcile** each payout against the bank statement with its lines (payment id, receipt number, amount) and the balances CSV (audited,
   20 an hour, totals per school and currency, never added across currencies). The school sees the same statement and can download it.

### 20.4 Payment reconciliation and reversals (finance, M29)

The reconciliation compares our payments with each provider's own status answers (the providers' settlement report files are not imported
yet: owner decision of 16 December 2026). Everything is in the console's **Reconciliation** section (`/platform/reconciliation`) or under
`/api/v1/platform/payments` (`platform.payments.reconcile`, platform administrators). Rules: `apps/backend/src/main/java/com/nemaz/school/
payments/README.md` ("Reconciliation and reversals").

0. **Switch on** (platform settings): `payments.reconciliation.enabled` (default off) and, if needed, `payments.reconciliation.window_days`
   (default 14, at most 93). While off, the nightly run asks nothing and nobody can mark a payment reversed. The provider limits are
   properties (`SCHOOL_PAYMENTS_RECONCILIATION_*`, defaults in the README): at most 500 status queries a run and 60 a minute per provider.
1. **The nightly run** starts after 02:30 UTC (job `payments.reconcile`, ShedLock, every minute); **Run now** asks for one at once (it starts
   within a minute; one at a time). Each run lists how many payments it checked, what it applied, what it found, the provider errors and what
   it left for the next run. A FAILED run with `RATE_LIMIT_UNAVAILABLE` means Redis was down (it stops rather than ask without limits);
   `ABANDONED` means an instance stopped while it ran.
2. **Discrepancies** (tab Discrepancies, OPEN first). For each, compare with the provider's dashboard (merchant reference and provider
   reference are on the detail):
   - **MISSED_SUCCESS** is already applied (the provider confirmed a success the platform had missed; the payable's owner settled it once):
     nothing to do; it is listed RESOLVED by the system for the record.
   - **STATUS_MISMATCH** or **UNKNOWN_AT_PROVIDER** on a SUCCEEDED payment: the provider no longer shows the money (a refund, a chargeback, a
     provider correction). If the money really went back, **Mark the payment reversed** (step 3); if the provider was wrong, **Resolve** as
     PROVIDER_CORRECTED once it shows the payment again.
   - **AMOUNT_, CURRENCY_ or REFERENCE_MISMATCH** on a payment held for review (MISMATCH): never accepted as a success. Return the money to the
     payer outside the system, then **Resolve** as RETURNED_TO_PAYER with the return's reference: the payment ends (FAILED) and the family can
     pay again. On a SUCCEEDED payment the same kinds mean the provider now reports another amount: investigate with the provider first.
   - **Ignore** only test transactions, a known provider issue or a duplicate, with the reason.
3. **Mark a payment reversed** (from a discrepancy, or **Find a payment** by its merchant or provider reference): the confirmation lists what
   each owner will do. Always the whole payment; enter the refund's or chargeback's reference and the reason. The owners:
   - **School fees**: the payment's allocations are reversed, the invoice is open again, the receipt VOIDED (RETURNED) and the credit it left
     reversed. Refused (`fee.credit_in_use`) while that credit was used for another invoice or returned to the family: ask the school's finance
     manager to void that use or return first. Refused (`fee.reversal_not_settled`) for a minute after the payment while the fees settle it.
   - **School settlement ledger**: the reversal is written at once; a payout already prepared for that money can no longer be approved
     (`settlement.payout_exceeds_balance`): reject it and prepare a new one.
   - **Platform invoices** (tutor listings): the invoice is voided as REFUNDED and the tutor loses the period it bought, as a billing void.
     An invoice billing voided already needs nothing more. Refused (`billing.reversal_not_settled`) until billing recorded the payment.
   - **Tutoring lessons and group classes**: record the refund through **Tutoring refunds** first (20, step 4: approve, then record with the
     reference; the tutor's earning is taken back there). Only once the whole payment is RECORDED there may it be marked reversed
     (`tutoring.reversal_refund_first` before).
   A reversal is final (no undo): a mistaken one needs a new payment from the payer. One person records it (no second approval yet; see the
   open questions in `docs/as-built/M29.md`).
4. **Settlement report files** cannot be imported yet. When a provider sends one, keep it outside the system with the period; once the owner
   has a sample file of each provider, its parser is built (`payments.domain.SettlementReportParser`).

## 21. Background reports (U-34)

Large reports (the fee arrears, cash book and receipts register above 50,000 rows, the attendance summaries, the payment reconciliation
report) are prepared by a worker and downloaded from the "Downloads" page of the school workspace and the platform console. Nothing is
sent by e-mail; the person gets a generic in-app notice ("Your report is ready"). Rules: `apps/backend/.../reports/README.md`.

1. **Nothing to deploy.** The facility needs the object store (the same bucket as every other file), Redis (its rate limit) and a
   writable temporary directory. The file is written to `java.io.tmpdir` first (owner-only, deleted when the job ends) and then streamed to
   the object store, so a worker needs disk for the largest report (about 100 bytes a row: 100 MB for a million rows) and almost no memory.
2. **Settings** (environment names follow Spring's binding: `SCHOOL_REPORTS_RETENTION` and so on): `school.reports.retention` (how long a
   file is kept, default `P7D`), `history-retention` (`P90D`), `max-rows` (`1000000`; beyond it the job fails with `report.too_large`),
   `starts-per-hour` (`20`), `lease-duration` (`PT3M`), `stuck-after` (`PT5M`), `max-attempts` (`3`), `signed-url-lifetime` (`PT2M`),
   `sync-row-cap` (`50000`: above it the CSV download answers 413 and the person is sent to Downloads). Lowering `retention` only
   affects files made afterwards.
3. **Looking at jobs.** `select id, report_type, status, rows_written, attempts, failure_code, created_at, finished_at, expires_at from
   report_jobs order by created_at desc limit 50;` shows what is running or failed. There are no figures, names or parameters worth
   reading in a failed row: the code (`report.failed`, `report.too_large`, `report.access_lost`, `report.worker_lost`, or the report's own
   code such as `fee.report_range_invalid`) says why. Never read a file from the bucket to "see what went wrong": it holds the school's
   data.
4. **A stuck job.** A job whose instance died is queued again within about five minutes (`reports.resubmit-stuck`, every minute) and ends
   `report.worker_lost` after three starts. A QUEUED job that never starts means the two worker threads are busy with long reports; wait,
   or restart the instance (the jobs start again).
5. **Expiry.** `reports.expire-files` runs every ten minutes and deletes the files whose time is up (the job becomes EXPIRED, the
   media module removes the object); `reports.purge-history` removes the rows of finished jobs after 90 days. If the object store is
   unreachable the job stays COMPLETED and the file stays readable by its owner only until the next run succeeds; nobody else can read it
   at any time.
6. **Removing a person's reports at once** (an erasure request does it by itself): the person's DELETE of the job, or `delete from
   report_jobs` after `update media set status = 'DELETED' where id = ...` is not needed: use the data-subject request of the governance
   module, which also covers legal holds.
7. **A new report** is code (a `ReportSource` bean in the module that owns it): nothing to configure; it appears in the Downloads page of
   the people whose synchronous export it matches.

## 22. Second factor for privileged accounts (U-51)

1. **What is enforced.** `SCHOOL_AUTH_MFA_ENFORCE` (default `true`; production refuses `false`, staging may set it for a trial) makes
   every **privileged** account set up an authenticator app (TOTP) before it can do anything else: anyone with a role at platform or
   country scope, any `platform.*` permission (organization administrators), `school.safeguarding.*`, `school.messaging.review` or
   `school.settings.manage` (school administrators and every role above them). Their next request after a deploy answers
   `mfa.enrolment_required`; the web shows the set-up step (account area), the phone says to set it up on the web. Any account that has
   a second factor (privileged or not) is asked for it at every sign-in, and before role grants and revocations, account locks, staff
   consent changes, exports and support views when its last proof is older than `SCHOOL_AUTH_MFA_STEP_UP_WINDOW` (default 10 minutes).
2. **Before switching it on in an environment:** set the key (section 6), tell the administrators that they need an authenticator app
   (any RFC 6238 app: Google Authenticator, Microsoft Authenticator, Aegis, 1Password ...) and to keep their recovery codes. The
   bootstrap administrator enrols at the first sign-in like everybody else.
3. **A lost phone.** The person uses one of their recovery codes (each works once) and then sets the factor up again in the account
   area (switch off, set up). Without a recovery code a **platform administrator** resets the factor: Platform console > Users, find
   the account, "Reset second step", a reason code; the administrator's own second factor is asked for (step-up). Every session of the
   account ends, its owner is told, and the reset is audited (`identity.mfa.reset`, reason code only). **Check who is asking before you
   reset** (a call back on the number the school has on file, or the school administrator in person): a reset is exactly what an
   attacker who has a person's SMS code would ask for. A platform administrator who loses their own factor asks another platform
   administrator; a platform with a single administrator keeps the recovery codes in the sealed offline copy with the other secrets.
4. **New-device notices.** After a sign-in on a device the account had not used (the web keeps a random httpOnly device cookie, the
   phone a random id in its secure store; the API stores only a hash), the owner gets "New sign-in to your account". Changes of the
   password and of the second factor send "Your sign-in details changed". Both cannot be switched off. A person who did not do it should
   change their password and contact support.
5. **Optional: Cloudflare Access in front of the platform console** (defence in depth; the application already demands the second
   factor). In Zero Trust > Access > Applications, add a self-hosted application on the **web host** with the paths `en/platform*`,
   `am/platform*` (one per enabled interface language) and `api/bff/api/v1/platform/*`, and a policy that allows only the platform
   team (e-mail one-time PIN or the identity provider, with its own second factor). **Never put Access on the API host** (the phone apps
   cannot pass it) and never on the whole web host (families and staff sign in there). Check afterwards that `/en/sign-in`, the school
   workspace and `/api/auth/*` still load without Access, and that a platform page asks for Access first.
6. **Watching.** `select action, outcome, count(*) from audit_logs where action like 'identity.mfa.%' or action like 'auth.mfa.%' and
   occurred_at > now() - interval '1 day' group by 1, 2;` shows enrolments, failures (`reason` wrong_code or replayed_code) and resets. A
   burst of `auth.mfa.verify` failures for one account means somebody has its first factor: lock the account (section 12) and reset its
   password and second factor with the owner.
