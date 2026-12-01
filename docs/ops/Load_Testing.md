# Load testing (M15b)

k6 scripts and a seed script for the three paths the pilot depends on: **feed**, **messaging** and **attendance** (online rolls and the
offline sync endpoint), plus a mixed "school morning". Everything is in `loadtest/` at the repository root. The tooling was run end
to end once on a developer laptop (results at the end); **those numbers show that the scripts work and which queries were wasteful, not
what the production hardware can carry.** Capacity figures come from running the same scripts against staging on production-like
hardware (M1.5, U-24) and are recorded in the table at the end of this page.

## What is in `loadtest/`

| Path | What |
|---|---|
| `seed/seed.sh`, `seed/seed.sql`, `seed/HashPassword.java` | Creates a tenant in a **local or staging** database with plain SQL and writes the fixture JSON the scripts read |
| `lib/env.js` | Target guard, profiles (rates), budgets (thresholds) |
| `lib/fixture.js`, `lib/session.js`, `lib/util.js` | Fixture loading, one session per virtual user, helpers |
| `lib/flows.js` | The flows (one user doing one thing) and their checks |
| `scenarios/feed.js`, `messaging.js`, `attendance.js`, `school-morning.js` | The runnable scenarios |

### Install k6

k6 is a single binary and is not a repository dependency. macOS: `brew install k6`. Any platform: download the release archive from
https://github.com/grafana/k6/releases (checksums are published with each release), unpack, put `k6` on the `PATH`. The scripts were
written and run with k6 v2.4.0 and use only built-in modules (`k6/http`, `k6/data`, `k6/execution`, `k6/metrics`). `k6 inspect` parses a
script without running it.

## Safety: what stops a run from hitting the wrong system

- `seed.sh` needs `LOADTEST_ALLOW_HOST` equal to the database host, refuses host or database names that contain `prod`, `production`,
  `live` or `prd`, needs `LOADTEST_CONFIRM_NOT_PRODUCTION=yes` for any host that is not loopback, refuses a database that already holds
  schools it did not create (override: `LOADTEST_ALLOW_EXISTING_SCHOOLS=yes`), and refuses a `--out` path inside the repository.
- Every scenario calls `guardTarget()` first: `LOADTEST_ALLOW_HOST` must equal the host of `BASE_URL`, the same name rules apply, and a
  non-loopback host needs `LOADTEST_CONFIRM_NOT_PRODUCTION=yes`. A wrong target stops k6 before the first request.
- The throw-away password is random per seeding run, is hashed once, and exists in plaintext only in the fixture file (`chmod 600`,
  outside the repository) and in the process arguments of the seed run. Nothing prints it. Do not commit or share the fixture.
- The seed inserts rows directly (the way the tests' `Personas` do): the application's events, notifications and audit rows do not
  exist for them. Use a **disposable database** (drop it, or restore a snapshot, afterwards); there is no purge command.

## Rate limits and the forwarded client address

Sign-in is rate limited per client address (50 password attempts per 15 minutes, 300 class-code attempts) and per identifier (10 password
attempts per 15 minutes). A load test from one machine would hit the per-address limits at once. The production defaults are **not**
changed: the API already accepts a forwarded client address from the school web server when it is sent with a shared secret
(`WebForwardedIpFilter`, property `school.web.forwarded-ip.secret`, environment `SCHOOL_WEB_FORWARDED_IP_SECRET`). Start the **test**
API with a throw-away secret and pass the same value to k6 as `FORWARD_SECRET`; each virtual user then presents its own address (10.x.y.z),
and the sign-in flows a random one per iteration. The per-identifier limit stays active: every virtual user keeps its session
(access tokens live 15 minutes and are renewed after 12), and the sign-in flows draw from hundreds of accounts. Never set that secret on
a system that real clients can reach with a guessable value.

## The assumed tenant and traffic

These are assumptions, to be replaced with the pilot schools' real numbers (U-23) and, after four to six weeks, with telemetry.

| Profile | Schools x classes x students | Students | Guardians (3 per 2 students) | Teachers (1 lead per class, 1 subject teacher per 4) |
|---|---|---|---|---|
| `small` | 2 x 6 x 25 | 300 | 450 | 15 |
| `pilot` | 10 x 40 x 35 | 14,000 | 21,000 | 500 |
| `x10` | 100 x 40 x 35 | 140,000 | 210,000 | 5,000 |

Rates (iterations per second, from `lib/env.js`; one iteration is one user doing one thing; `x10` is ten times `pilot`):

| Flow | smoke | pilot | Reasoning for the pilot figure |
|---|---:|---:|---|
| Feed read (family feed, class feed, one post, sometimes a reaction) | 3 | 10 | about 4,000 guardians (20 % of 21,000) open the app in the busiest hour, a few reads each |
| Feed post (teacher, `Idempotency-Key`) | 0.3 | 0.3 | 500 teachers, about 2 posts each in a busy hour |
| Messaging read (list and open) | 2 | 5 | a fifth of the guardians who open the app look at messages |
| Messaging send | 0.5 | 1 | about 3,600 messages in the busiest hour |
| Roll (read, half of them saved) | 0.5 | 1 | 500 teachers take roll in a 20-minute window |
| Sync batch (8 operations of 35 marks) | 0.5 | 1.5 | a school's phones reconnect together after a power or network cut |
| Announcement inbox | 1.5 | 4 | the push after an announcement sends a share of 21,000 guardians to the inbox |
| Sign-in (password; staff and guardians) | 0.5 | 2 (x3 in the morning scenario) | morning rush |
| Student sign-in (class code) | 0.3 | 2 (x3 in the morning scenario) | a class signs in together |

`LOADTEST_RATE_SCALE` multiplies every rate, `LOADTEST_RAMP` and `LOADTEST_HOLD` replace the phases (k6 durations).

## Budgets (thresholds) and why

Per operation tag, measured at the API without the mobile network (the proposals are the first thing to correct with staging data):

| Operation | p95 budget | Why |
|---|---:|---|
| feed list, messages list/read, inbox | 400 ms | the screens a parent opens first; with mobile latency of 300 to 600 ms in the target markets the page should still appear within about a second |
| feed read, `/me` | 300 ms | single-row reads |
| feed react and "seen" | 400 ms | fire-and-forget on the phone |
| message send | 600 ms | one write plus the fan-out record |
| feed post | 800 ms | a write plus the notification fan-out record |
| roll read | 500 ms | roster of 35 plus records |
| roll write | 1,000 ms | 35 marks and the guardian notifications for absences |
| sync batch (8 operations) | 2,500 ms | eight transactions; the phone shows a spinner, not a failure |
| sign-in | 1,500 ms | argon2id (16 MiB, 2 passes) is meant to be slow |
| every run | check rate above 99.5 %, failed requests below 0.5 % | a wrong answer is worse than a slow one |

The checks verify answers, not only status codes: the family and class feeds hold only published posts of the child's school and show no
edit rights to a guardian; the class feed is newest first and only of that class; a roll lists exactly the class's students and every
record is accounted for (`applied + unchanged + conflicts = students`); a sync response has one result per operation in the order sent;
replaying a whole batch answers DUPLICATE for every operation; replaying a post with the same `Idempotency-Key` returns the same post
with `Idempotent-Replayed: true`; replaying a message with the same `clientMessageId` returns the same message and `created: false`;
the inbox never holds a draft or another school's announcement; a student signed in with a class code is a managed account of the right
school and is refused the staff list with 403.

## Running

```bash
# 1. a disposable database, migrated by starting the API once (Flyway migrates in the local profile); then the API for the test:
SPRING_PROFILES_ACTIVE=local SERVER_PORT=8214 \
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5442/school_loadtest SPRING_DATA_REDIS_URL=redis://localhost:6390/14 \
SCHOOL_WEB_FORWARDED_IP_SECRET=<throw-away secret> MANAGEMENT_TRACING_SAMPLING_PROBABILITY=0 \
  java -Xmx1g -jar apps/backend/target/school-backend-0.0.1-SNAPSHOT.jar        # JDK 25; build with apps/backend/mvnw -DskipTests package

# 2. the tenant (needs psql, a JDK and a local Maven repository holding spring-security-crypto and bcprov: build the backend once)
LOADTEST_ALLOW_HOST=localhost PGHOST=localhost PGPORT=5442 PGUSER=school PGPASSWORD=school PGDATABASE=school_loadtest \
  loadtest/seed/seed.sh --profile pilot --out "$TMPDIR/loadtest-fixture.json"

# 3. a scenario
k6 run -e LOADTEST_ALLOW_HOST=localhost -e FIXTURE="$TMPDIR/loadtest-fixture.json" -e FORWARD_SECRET=<same secret> \
  -e LOADTEST_PROFILE=pilot loadtest/scenarios/school-morning.js
```

Use a separate Redis database number (`/14`) when Redis is shared, and never flush keys you did not create. For staging: set `BASE_URL`,
`LOADTEST_ALLOW_HOST=<staging host>`, `LOADTEST_CONFIRM_NOT_PRODUCTION=yes`, seed with `PGHOST=<staging db host>` and the same two
variables, and start the staging API with the forwarded-address secret for the run only. The first run of each scenario should use
`LOADTEST_PROFILE=smoke` to prove the target, then `pilot`, then `x10`.

What `setup()` does, once per run, through the real API: lead teachers of the first N classes (`SETUP_CLASSES`, default 6 / 40 / 100) post
three class posts; a few guardians per class (`SETUP_GUARDIANS_PER_CLASS`, default 6) open a direct conversation with the teacher and
send a message; each school's administrator publishes one school-wide announcement to the guardians (a fan-out of every guardian of the
school, which is itself load worth watching); teachers issue the student login codes of their class. Setup requests are tagged
`op:setup` and are not part of the budgets.

## What to watch while it runs

| Where | What | How |
|---|---|---|
| API | CPU, heap, GC pauses, thread count, Hikari pool (`hikaricp_connections_active/pending`), request rates and errors | `/actuator/prometheus` (enabled in the local profile), or `ps -o %cpu,rss -p <pid>` locally |
| Postgres | connections against `max_connections`; slow statements; sequential scans of large tables | on staging enable `pg_stat_statements` (needs `shared_preload_libraries`); locally `ALTER DATABASE <db> SET log_min_duration_statement = 25` plus `pg_terminate_backend` of the pool's sessions so they pick it up, and `auto_explain` through `session_preload_libraries` for plans; `pg_stat_user_tables` (`seq_scan`, `seq_tup_read`) after `pg_stat_reset()` shows which tables are scanned whole |
| Redis | memory, commands per second, latency | `redis-cli --latency`, `INFO` |
| Background | `event_publication` (rows, incomplete), `notifications` and `notification_deliveries` growth, the announcement delivery chunks, `analytics.daily` (02:40 UTC), `events.resubmit-incomplete` (every minute) | `GET /platform/health/overview`, `scheduled_job_runs` |
| k6 | `http_req_duration{op:...}`, `checks`, `dropped_iterations` (the open model could not start iterations: the system is behind), `vus_max` | the end-of-run summary; `--summary-export file.json` |

### Reading the result

- `dropped_iterations` above zero or `vus_max` climbing to the cap means the target cannot keep the arrival rate; latency numbers of such a run are a lower bound.
- A threshold failing on every operation at once is a saturated resource (CPU, pool, one slow shared query), not 13 separate problems: look at the pool and the database first.
- `loadtest_roll_conflicts` and `loadtest_sync_results{status}` show how many roll saves and sync operations ended in CONFLICT (two devices on the same roll); the scripts keep the online flow on the DAY, AM and PM rolls and the sync flow on the eight periods so they do not conflict with each other.
- Sync is deliberately a write-heavy path with guardian notifications for ABSENT and LATE marks: its `notification_deliveries` and `event_publication` growth is part of the measurement.

## Recording results

Copy this table into the pull request or the staging notes for every run that is kept:

| Date | Commit | Target (hardware, DB size, Redis) | Profile / scenario | Rate scale | Duration | Dropped | Checks | p95 per operation (ms) | API CPU / heap / pool | DB observations | Verdict |
|---|---|---|---|---|---|---|---|---|---|---|---|
| | | | | | | | | | | | |

## Results of the M15b run (a developer laptop; not capacity)

Machine: one shared developer laptop running the API (JDK 25, 1 GiB heap), Postgres 18 and Redis in Docker, k6, and other people's work (the
last run saw a load average of 60 to 70). Data: the `pilot` tenant (35,711 users, 14,000 students, 21,000 guardians; database 64 MB).

| Run | Result |
|---|---|
| Smoke, each scenario alone (50 s) | All checks 100 % (after fixing one wrong assumption in the script), all budgets met; sync batch p95 1.8 s |
| School morning, smoke rates | Checks 100 %, all budgets met except sync batch p95 3.5 s |
| School morning, pilot rates x 0.5 (20 s ramp, 90 s hold, 6,186 requests) | Checks 100 %, **all 13 budgets met** (p95: feed list 151 ms, feed post 343, messages list 225, send 232, roll read 206, roll write 350, sign-in 136, sync batch 1.38 s); API CPU peak 112 %, RSS 580 MB |
| School morning, pilot rates (30 s ramp, 120 s hold, 14,599 requests) | Checks 99.99 % (a single failure), **budgets exceeded for 12 of 13 operations** (p95 1.0 to 4.4 s), 99 dropped iterations, 164 virtual users, API CPU 125 to 138 %, RSS 625 MB: the laptop is saturated at the pilot rate; this says nothing about production hardware |
| Same, repeated after the two index migrations | Not usable: the machine's load average was 60 to 70 from other work; the API's connection pool (10) was exhausted with 200 requests waiting and some requests timed out. Not a measurement of the change |

What the run did show, with evidence (the indexes are in V22_01 and V22_02, described in `Database_Design.md`):

- **Sign-in by e-mail or username scanned the `users` table**: `pg_stat_user_tables` showed 1,215 sequential scans of 36,000 rows in one run; `auto_explain` on the live statement showed `Filter: ((email)::text = $1)` against a `citext` column; 8.5 ms per sign-in against 0.145 ms with a text index. Fixed by V22_02.
- **The outbox's resubmission read scanned the whole `event_publication` table every minute**: 5,351 buffers and 12 ms on 62,000 rows (48 to 72 ms in the slow-statement log under load). Fixed by V22_01 (one buffer, 0.01 ms).
- The messaging eligibility statement (live policy SQL on every conversation list) averaged 6.6 ms per call with one conversation per guardian (329 calls in an 11-second smoke); it grows with conversations per user, so measure it again with realistic counts.
- `GET /me` runs 13 separate `select ... from users where id = ?` for one request (all primary-key lookups; about 3 ms in total).
- A half-rate, two-minute run wrote 28,000 `event_publication` rows (about 8,400 notifications): the attendance sync flow flips marks to ABSENT and LATE on purpose, and every change notifies the guardians. Check the outbox purge and the notification volume against real pilot rolls before sizing.
- The default Hikari pool is 10 connections: it was exhausted (200 waiting) once the machine was saturated. Size it explicitly on staging (`spring.datasource.hikari.maximum-pool-size`) against the database's `max_connections` and the number of API instances.
- Concurrent password sign-ins of the **same** account (the script picks accounts at random) occasionally answered 500 (`ObjectOptimisticLockingFailureException` updating `users.last_login_at`); one failed check in the pilot-rate run. Filed in Part C.

## Index and partitioning advice

Only what was measured: the two indexes above. `messages`, `notifications`, `notification_deliveries`, `point_transactions` and
`event_publication` are the partitioning candidates of Database_Design §6; at the volumes of this run (tens of thousands of rows) nothing
suggests partitioning is needed yet, and no partitioning decision should be made before a staging run with real pilot volumes.
