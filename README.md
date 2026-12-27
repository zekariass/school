# School — Monorepo

Multi-country, multi-tenant education platform (ClassDojo-style school & family
engagement, learning, and tutoring). npm workspaces + [Turborepo](https://turbo.build).

## Documentation

| Doc | What it is |
|---|---|
| [docs/Handover.md](docs/Handover.md) | Owner's guide: what is built, how to switch features on, run, deploy, back up, change safely, what is left |
| [docs/Education_Platform.md](docs/Education_Platform.md) | Product specification |
| [docs/Spec_Review.md](docs/Spec_Review.md) | Spec inconsistencies, resolutions, confirmed decisions D1–D7 |
| [docs/Database_Design.md](docs/Database_Design.md) | Full PostgreSQL schema (tables, fields, relationships, phases) |
| [docs/Implementation_Plan.md](docs/Implementation_Plan.md) | Step-by-step delivery plan, Phase 0 → Phase 6 |
| [docs/i18n/REVIEWING.md](docs/i18n/REVIEWING.md) | Amharic native-speaker review pack (spreadsheet, guide, `scripts/i18n/*` to export and apply) |

## Layout

```
apps/
  backend    Spring Boot 4.2 API (Maven, Java 25)
  mobile     Expo SDK 58 / React Native app
  web        Next.js 16 app
packages/
  api-client      typed API client generated from the backend OpenAPI spec
  calendar        Gregorian <-> Ethiopian conversion and formatting (display only)
  config          shared tsconfig and ESLint presets
  design-tokens   colors, radii, typography; generates Tailwind 4 theme CSS
  i18n            UI message catalogs (en, am) and locale helpers
  validation      shared zod form schemas (errors are i18n keys)
infra/       local development infrastructure (Docker Compose)
docs/        specification, review, database design, plan
```

Shared packages are source-only TypeScript: both Next.js (Turbopack) and
Expo (Metro) compile them directly, so there is no package build step.
Generated files (API types, theme CSS) are committed; regenerate them with
`npm run codegen`. See [CLAUDE.md](CLAUDE.md) for repository conventions.

## Prerequisites

- **Node.js** ≥ 22.18 (26 recommended, see `.nvmrc`) and npm 10
- **Docker Desktop** (local Postgres, Redis, S3, mail)
- **JDK 25**, registered in Maven Toolchains:
  ```bash
  brew install openjdk@25
  ```
  then create `~/.m2/toolchains.xml` with an entry for it:
  ```xml
  <toolchains>
    <toolchain>
      <type>jdk</type>
      <provides><version>25</version></provides>
      <configuration>
        <jdkHome>/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home</jdkHome>
      </configuration>
    </toolchain>
  </toolchains>
  ```
  The pom selects JDK 25 through `maven-toolchains-plugin`, so Maven builds,
  tests and `spring-boot:run` use JDK 25 even when the `java` on your `PATH`
  is another version. Running the packaged jar directly (`java -jar`) does
  need a JDK 25 `java`.
- **Mobile (optional):** Xcode with an iOS simulator for `npm run ios -w school-mobile`
  (a development build); Android Studio with an emulator for Android. See
  `apps/mobile/README.md`. Keep the repository **outside iCloud-synced folders**
  (Desktop/Documents with iCloud Drive): iCloud adds extended attributes that make
  the iOS code-signing step fail.

## Local infrastructure

```bash
npm run infra:up      # start Postgres, Redis, S3, Mailpit
npm run infra:ps      # status
npm run infra:down    # stop (data volumes are kept)
```

| Service | Host port | Notes |
|---|---|---|
| PostgreSQL 18 | 5442 | DB `school`, user/password `school` |
| Redis | 6390 | |
| S3 (SeaweedFS, stand-in for Cloudflare R2) | 8343 | key `school-dev` / `school-dev-secret`; the backend creates bucket `school-media-dev` and its CORS rule for `http://localhost:3100` |
| Mailpit | 1035 (SMTP), [8035 (UI)](http://localhost:8035) | |

Ports are non-default on purpose so this stack runs alongside other local
projects. All credentials are for local development only.

## Commands

Run everything from the repo root:

```bash
npm install                 # install all JS workspaces

npm run dev                 # turbo: run all dev servers
npm run build               # turbo: build all packages
npm run lint                # turbo: lint all packages
npm run typecheck           # turbo: type-check all packages and apps
npm run test                # turbo: test all packages
npm run codegen             # regenerate API client types and theme CSS
```

Target a single app with `--filter`:

```bash
npm run dev -- --filter=school-web       # Next.js dev server (http://localhost:3100)
npm run dev -- --filter=school-mobile    # Expo dev server (Metro on :8081)
npm run dev -- --filter=school-backend   # Spring Boot, "local" profile (http://localhost:8180)
npm run build -- --filter=school-web
```

Or run workspace scripts directly:

```bash
npm run dev --workspace=school-web
```

## School workspace (web)

`/{locale}/s/{slug}` is the school workspace. Its menu comes from `GET /me` (`lib/school/access.ts`): administrators see
Dashboard, Classes, Students, Teachers, Academic year, Settings and Features; a teacher (a membership, no role) sees the
Dashboard and My classes; a student-only account is sent to `/student-app` ("students sign in with the School app").
Student login codes are generated on a class's *Login codes* tab and printed from
`/{locale}/s/{slug}/classes/{classId}/login-codes/print`. The plaintext codes live only in the React state of the issuing
tab (never in URLs, storage or query caches), so reloading the print page asks you to issue them again.

## Web configuration

- `API_ORIGIN` (server-only) is the School API origin. It defaults to
  `http://localhost:8180` outside production and is required in production
  (see `apps/web/.env.example`). Browsers never call the API directly; they go
  through the BFF at `/api/bff/api/v1/...`.
- `APP_ORIGIN` (server-only, optional) is the public origin of the web app
  (for example `https://app.example.com`). Mutating requests to `/api/auth/*`
  and `/api/bff/*` must come from this origin (`Origin` header, or
  `Sec-Fetch-Site: same-origin`); it defaults to the origin of the request URL,
  so set it only behind a proxy that rewrites the host.
- `SCHOOL_WEB_FORWARDED_IP_SECRET`, `SCHOOL_WEB_TRUST_PROXY`, `SCHOOL_WEB_CLIENT_IP_HEADER` (server-only, all
  optional): the real client address of a browser, passed to the API so web sign-ins have a rate-limit bucket
  per client and not one for the whole web server (U-40). The secret must be the API's
  `SCHOOL_WEB_FORWARDED_IP_SECRET` (at least 32 characters); without it nothing is forwarded. The address is
  read only from the header named by `SCHOOL_WEB_CLIENT_IP_HEADER` (default `x-forwarded-for`; Cloudflare:
  `cf-connecting-ip`), first hop only, and only while `SCHOOL_WEB_TRUST_PROXY=true` (default `false`). Turn
  trust on only when the reverse proxy **overwrites** that header and the web container cannot be reached
  except through the proxy; otherwise a client could name any address. The secret is sent to the API only and
  never reaches a browser; `X-School-*` headers sent by a browser are discarded by the BFF.
- `NEXT_PUBLIC_UPLOAD_MODE` (build-time, `direct` by default): `direct` PUTs files from the
  browser straight to the presigned storage URL (the bucket needs a CORS rule for the web
  origin); `proxy` streams them through `PUT /api/bff/uploads/{mediaId}` instead, for buckets
  that cannot allow the origin. In proxy mode set `UPLOAD_PROXY_ORIGINS` (server-only,
  comma-separated storage origins; defaults to `http://localhost:8343` outside production).
- `NEXT_PUBLIC_REALTIME_URL` (build-time, default `ws://localhost:8180/ws`): the API's WebSocket
  gateway for live notifications. Browsers connect to it directly with a single-use ticket from
  `POST /api/bff/api/v1/realtime/tickets`; deployed it is `wss://<api host>/ws` and the web origin
  must be in the API's `CORS_ALLOWED_ORIGINS`.
- Sessions live in httpOnly cookies (`sch_at`, `sch_rt`). `proxy.ts` renews
  the access token before it expires; with several web instances use sticky
  routing (see the M1c note in `docs/Implementation_Plan.md`).
- Local pages: http://localhost:3100/en (landing), `/en/sign-in`,
  `/en/status` (live API check through the BFF), `/en/platform` (console for
  platform, country and organization administrators), `/en/schools` (school
  picker) and `/en/s/<school>` (workspace). Sign in locally as the dev admin
  `0900000001` (see below); the code appears in the backend log.

## Backend configuration

- Deployed environments supply `DB_URL`, `DB_USERNAME` and `DB_PASSWORD`.
  There are no built-in defaults, so a misconfigured deploy fails fast.
  `DB_USERNAME` is the API's **runtime login** (a member of `school_runtime`:
  rows only, no DDL); the migrate job connects as the owner of the schema and
  creates that login (U-52, `docs/ops/Runbook.md` section 6.1). Locally Flyway
  runs as `school` and the API connects as `school_app`, which Flyway creates on
  the first start.
- Local development uses the `local` Spring profile
  (`apps/backend/src/main/resources/application-local.yaml`), which points
  at the Compose Postgres. `npm run dev` enables it automatically.
- Backend tests use Testcontainers (`postgres:18`), so Docker must be running
  for `npm run test`.
- Flyway owns the schema (`ddl-auto: validate`). Migrations go in
  `apps/backend/src/main/resources/db/migration`.

**Signing in locally.** The `local` profile creates a platform administrator
"Dev Admin" with phone `+251900000001` at startup, prints one-time codes in the
backend log (console SMS provider) and sends email codes to Mailpit. The JWT
signing key is generated per process, so tokens stop working when the backend
restarts.

```bash
curl -X POST localhost:8180/api/v1/auth/otp/request -H 'Content-Type: application/json' \
  -d '{"phone":"0900000001"}'
# log: [console SMS] to +2519****001: 123456 is your School sign-in code ...
curl -X POST localhost:8180/api/v1/auth/otp/verify -H 'Content-Type: application/json' \
  -d '{"phone":"+251900000001","code":"123456"}'      # -> accessToken, refreshToken
curl localhost:8180/api/v1/me -H "Authorization: Bearer <accessToken>"
```

On the web, open `/en/sign-in`, enter `0900000001` and the code from the backend
log. To try a school administrator: in the console create a school, open its
**Administrators** tab, look up a new phone number, create the user and assign
them, then sign in with that number (the code is in the backend log again).

**Demo data.** With the API running, `npm run seed:local` creates one ACTIVE demo school (admin, two teachers, two classes with 12 students each, two guardians, student class codes) through the public API and prints the phone numbers to sign in with. It asks for the Dev Admin sign-in code (printed in the API log), or reads it itself when `SEED_BACKEND_LOG` points at the log file. It refuses a non-local API, and a second run reports the existing school and changes nothing (`SEED_SCHOOL_SLUG` picks another school).

**Demo school with everything switched on (`npm run seed:demo`).** One repeatable command builds *Sunrise Demo Academy*, a school on the highest plan with every feature flag and the settings the features need, and sample data in every area, so you can click through the whole product in one running copy. It uses the public API only (the single SQL statement, which enables the simulated payment provider for the default country, is marked in `scripts/dev/demo/platform.mjs`), shares its client with `seed:local` (`scripts/dev/lib/seed-client.mjs`), and uses invented names and local test phone numbers only (`+251 9111 2xxxx`, the range of `seed:local`; the platform administrator is `0900000001`). It takes about a minute.

The seed also builds a **second school**, *Hillview Academy* (`node scripts/dev/seed-demo.mjs --only-second` adds only that one), with its own staff, classes, fees, an assignment, a post and more, other plan, features, settings and school year, and three people who belong to both schools with one phone number (Rahel Abebe teaches in both, Fatuma Yusuf is a guardian in both, Kidus Tilahun teaches at Sunrise and is a parent at Hillview). `npm run check:multi-school` and `npm run check:multi-school:curated` try to read and change one school's data as the other school's people and report anything that gets through; what they cover and found is in `docs/as-built/multi-school-verification.md`.

Give the demo its **own** API, database, Redis index and bucket, so it never touches your day-to-day copy (it refuses the standard development API on port 8180, the database `school` and any non-local host):

```bash
npm run infra:up
psql postgresql://school:school@localhost:5442/postgres -c 'create database school_demo owner school'
# API on :8370 with the "local" profile (a jar from `npm run build -w school-backend`, or `npm run dev -- --filter=school-backend` with the same variables)
SPRING_PROFILES_ACTIVE=local SERVER_PORT=8370 \
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5442/school_demo SPRING_DATA_REDIS_URL=redis://localhost:6390/7 \
SCHOOL_STORAGE_BUCKET=school-media-demo SCHOOL_STORAGE_CORS_ORIGINS=http://localhost:3370 \
SCHOOL_CORS_ALLOWED_ORIGINS=http://localhost:3370 SCHOOL_GUARDIANS_INVITE_BASE_URL=http://localhost:3370 \
SCHOOL_DOCUMENTS_VERIFY_BASE_URL=http://localhost:3370 SCHOOL_PAYMENTS_RETURN_URL=http://localhost:3370/payments/return \
  java -jar apps/backend/target/school-backend-0.0.1-SNAPSHOT.jar > demo-api.log 2>&1 &
# web on :3370
API_ORIGIN=http://localhost:8370 APP_ORIGIN=http://localhost:3370 MEDIA_ORIGINS=http://localhost:8343 \
NEXT_PUBLIC_REALTIME_URL=ws://localhost:8370/ws npm run dev -w school-web -- --port 3370 &
# the seed signs in as many people, so it reads their one-time codes ("console SMS" lines) from the API log
SEED_BACKEND_LOG=$PWD/demo-api.log npm run seed:demo
```

(`SEED_API_URL` defaults to `http://localhost:8370`; `SEED_DEMO_DATABASE_URL` to `postgresql://school:school@localhost:5442/school_demo`.) At the end it prints a table of logins (phone per role) and the student class codes. Sign-in codes are never sent anywhere: they appear in the API log as `[console SMS]` lines. The API allows 5 codes per phone and 30 per address an hour; the seed keeps the sessions it opened in `node_modules/.cache/seed-demo/` (git-ignored, mode 600, together with the class codes the API shows only once), so a second run does not ask for new codes.

A second run finds what exists and adds only what is missing (nothing is duplicated). `SEED_DEMO_REISSUE_CODES=yes` issues new class codes when the cached ones are gone. To rebuild from nothing: stop the API, `drop database school_demo with (force)`, create it again, `docker exec school-redis-1 redis-cli -n 7 flushdb`, delete `node_modules/.cache/seed-demo`, start the API and run the seed again. A step that fails is reported at the end ("Not seeded") and does not stop the others.

**What the demo contains** (`scripts/dev/demo/*.mjs`, one file per area):

- *Platform and school:* a platform administrator; one ACTIVE school on the ENTERPRISE plan; every feature flag on; platform settings for the tutor directory (on, a 30-day trial) and data governance (requests and retention), and the monthly `TUTOR_PRO` price of the default country; school settings for student messaging (to teachers and to each other, with pictures), parent and student contributions, student announcements, full portfolios and student items, both QR attendance methods, per-period rolls (DAY, AM, PM, P1 to P4), staff attendance, leaderboard, marklist approval, a second signature on report cards, question bank review, students' own sign-in with a password, a second person for billing and the two cash-session limits; the simulated payment provider for the platform's default country.
- *People:* administrator and a deputy administrator (second signature), two finance managers, a bursar, a safeguarding lead, five teachers (two class leads, maths, science, English); classes 5A and 5B with 12 students each, every student with a class code and four with their own user name and password; nine guardians with two children each (one mother with two children of the same given name and different family names, one family where the father's link is custody-restricted); guardian invitations sent and waiting, revoked, accepted (a link waiting for the school), accepted and rejected, a printed parent code redeemed and approved.
- *Learning:* a national curriculum published by the platform (CSV import) and adopted and mapped by the school, teachers' mastery levels; terms, bell schedule, rooms, weekly requirements, a published timetable with a one-day substitute and a published annual plan; a library (PDF, notes, a link, a draft, a collection, objectives, audiences); lesson plans approved, with changes asked, waiting for review and as a draft, with linked resources; assignments (individual with a file, hand-ins in every state, a returned work, a resubmission asked, missing and excused marks, an extension, counted in the gradebook; group work with a group mark; scheduled, draft and closed); quizzes with all eight question types taken by students (essay marked, scores sent to the gradebook and published, answers released) and one still open; a question bank approved by a second person; an online exam with an access code that two students started; a grading scheme from the country template, a rubric and a rubric-marked project, assessment plans, assessments, marklists (published, waiting for approval, a draft, with an amendment waiting), period grades and class results with ranks and comments; report cards of 5A (issued with a second signature, two waiting, one revoked) and a transcript for a family's request (another request declined).
- *School life:* today's rolls of both classes, a per-period roll, a class QR session with student check-ins, printed cards and a card scan, an absence report acknowledged and one waiting, staff attendance and a staff QR code; points (whole class, single awards, a needs-work point, an undone award, a manual badge, home points); consent decisions (granted, refused, withdrawn); the class feed (a post with two pictures, pinned, an achievement, a draft, a scheduled post, comments and reactions), a class story, contributions from a family (approved, waiting) and a student (waiting); messages (family and teacher, two class groups, a staff group, teacher and student, student and student); announcements (normal, one asking for a confirmation that a family gave, urgent, a class one, for a grade, scheduled, draft); calendar events (school day, class trip, exam, a repeating assembly, a parent meeting with an answer, a personal event); portfolio items of a student (approved with feedback, featured and commented, waiting, changes asked, draft), a collection, a teacher's quick capture; student numbers and four ID cards; a safeguarding concern raised by a teacher; two reports in the moderation queue; a data export and a child's erasure request waiting for the school; the tutor directory (see below).
- *Tutor directory (`demo/tutors.mjs`):* the platform's own configuration (directory on, trial of 30 days, a `TUTOR_PRO` price of 299.00 in the default country's currency, added through `POST /platform/billing/plans/TUTOR_PRO/prices`; the tutor terms and the family notice of the default country are the published DRAFT texts that the migrations already seed) and three tutors with their own accounts, each with a verified phone, a profile, subjects, languages, an area, availability, a document and a qualification checked by the platform administrator, accepted tutor terms and an approved listing: **Dagim Tilahun** (`+251 9111 20041`, subscription ACTIVE: the first period was paid with the simulated provider), **Tinsae Berhanu** (`...20042`, TRIALING) and **Meseret Alemu** (`...20029`, the guardian who also tutors: approved but not subscribed, so hidden from the directory, to try the free trial or the payment yourself). **Almaz Tesfaye** (guardian, `...20021`) has one open inquiry to Dagim with his reply (two messages), after reading and acknowledging the family notice. Try: as Almaz open `/en/tutor-directory` (Dagim and Tinsae show, Meseret does not) and `/en/tutor-inquiries`; as Dagim `/en/tutor` (subscription, receipt) and `/en/tutor-inquiries`; as Meseret `/en/tutor` and start the trial; as the platform administrator `/en/platform/tutors` and the billing page.
- *Tutor marketplace (`demo/marketplace.mjs`, on top of the directory; `node scripts/dev/seed-demo.mjs --only-marketplace` adds only this to an existing demo, `SEED_DEMO_MARKETPLACE=no` leaves it out):* the platform switches (`tutoring.enabled`, `tutoring.payments_enabled`, `tutoring.group_classes_enabled`, `tutoring.home_enabled`, `tutoring.reviews_enabled`, the simulated classroom, an invented exchange rate of 150 ETB per US dollar for the classroom cost and the price floor, two payout methods of the country); a **second platform administrator** (Hanna Gebremedhin, `+251 9111 20051`, `PLATFORM_ADMIN`: finance and manage permissions, the second person for refunds and payouts; the first is `0900000001`); services, prices (raised to the price floor where lower), weekly windows and a day off for Dagim (online and at home), Tinsae and Meseret; learners of five families (each a linked child, Almaz also an added one) and the family notice accepted by all but Fatuma; five **completed** lessons with Dagim (Almaz twice, Bekele, Mulu, Haile), three of them reviewed (5, 4 and 5 stars: from three different adults, so Dagim's rating shows) with one reply, Haile's left to dispute (or rate) and Almaz's second (Lulit) left to rate; one confirmed upcoming online lesson (Almaz and Dagim, paid with the simulated provider); a group class "Fractions without fear" with two weekly times (Saturday 10:00, Wednesday 17:00, four classes each, published) and Bekele's paid enrolment; two home tutorials (Mulu's accepted with her address given, Haile's waiting for Dagim); Dagim's payout account (verified), one payout paid and one request waiting for finance. Logins (all `+251 9111 2xxxx`, code in the API log): Almaz `20021` (`/en/tutoring/lessons`, `/en/tutoring/children`, `/en/tutoring/group-classes`), Bekele Girma `20022` (`/en/tutoring/group-enrolments`), Mulu Wolde `20023` (`/en/tutoring/home-requests`: show the request, change the address), Haile Desta `20024` (a completed lesson: rate it or report a problem; a home request waiting), Fatuma Yusuf `20025` (no lesson yet and the family notice not accepted: books Tinsae from `/en/tutor-directory`, pays with the simulated provider, then enrols in the class), Dagim `20041` (`/en/tutor`: services, time off, lessons, wallet with a payout to take back, group classes, home requests to accept or propose, reviews to answer), Tinsae `20042`, Meseret `20029`, the platform administrators (`/en/platform/marketplace`: settings, listing runs, payouts, classes, report; `/en/platform/tutoring/bookings`, `/refunds`, `/groups`). **A lesson can only be completed after its time has passed**, and nothing in the API moves time, so the seed does one thing outside the API (the second SQL piece, beside the payment provider): it books and pays each "completed" lesson as the family, moves it to a few minutes ago, lets tutor and family join the simulated classroom through the API, moves it back by whole weeks, writes the presence rows a provider notice would write and waits for the platform's own settlement job (every five minutes; the first run takes about ten minutes because of two such waits, a second run changes nothing). To **try the classroom**, run `node scripts/dev/seed-demo.mjs --live-lesson` with the same environment: Almaz's next lesson then starts in five minutes (joining opens ten minutes before) and she and Dagim can join and leave; `--live-class` does the same for the first class of Bekele's group enrolment (he and Dagim join the host-centred room). The seed signs in as about sixty people and the API allows 30 sign-in codes per address an hour, so when the API refuses a code the seed clears the rate limits of the demo's own Redis index itself (`SEED_DEMO_REDIS_URL`, default `redis://localhost:6390/7`, container `SEED_DEMO_REDIS_CONTAINER`, default `school-redis-1`; never index 0 and never a Redis that is not on this machine; `SEED_DEMO_REDIS_FLUSH=no` turns it off) and goes on: a first run passes without manual steps.
- *Money:* fee items, an instalment plan, a grade 5 structure, assignments to both classes (5B on the instalment plan), discounts, optional items, a monthly billing schedule activated by the second finance manager, invoice runs for September to December (dry run, second approval), manual payments (cash into a cash session that a finance manager signed off, a cheque and a deposit slip verified by a second person, one refused, one bounced and voided with its receipt), credit kept from an overpayment, used on an invoice and partly returned, a cancelled invoice, and online payments with the simulated provider (paid, cancelled, failed).

**Limits of the demo.** Class rolls of earlier days cannot be made (a student can only be marked for days after joining the class, and the API has no back-dating). Invoices carry the status `ISSUED`: `OVERDUE` is set by the nightly job. Invitations cannot be shown as expired. The simulated payment provider has no checkout page: the seed completes its payments through `POST /api/v1/dev/simulated-payments/{providerReference}/{succeed|fail|cancel}`, a control that exists only in the `local` profile while the simulated provider is on (`LocalSimulatedCheckoutController`). Phone push, e-mail and SMS are not sent.

Local endpoints (`npm run dev -- --filter=school-backend`):

| URL | What |
|---|---|
| http://localhost:8180/api/v1/meta | Public service metadata + server time |
| http://localhost:8180/swagger-ui/index.html | API explorer (local only) |
| http://localhost:8180/v3/api-docs | OpenAPI spec (local only) |
| http://localhost:8180/actuator/health | Health; `/readiness` (database + Redis) and `/liveness` probes, status only; `/actuator/info` returns version and commit |
| http://localhost:8180/actuator/prometheus | Metrics (local only; private network elsewhere) |

Deployed environments (`staging`, `prod` profiles) refuse to start unless the configuration is complete and safe:
the check lists **every** problem in one message (see [docs/ops/Runbook.md](docs/ops/Runbook.md#2-what-the-deployed-profiles-enforce)).
They configure, besides the database:

| Variable | Purpose |
|---|---|
| `REDIS_URL` | **Required** in every profile except `local` and `test`, e.g. `rediss://user:pass@host:6379`. Startup fails when it is unset (there is no localhost fallback). |
| `CORS_ALLOWED_ORIGINS` | Comma-separated browser origins allowed to call the API |
| `API_DOCS_ENABLED` | `true` to serve the OpenAPI spec / Swagger UI (off by default) |
| `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` | JSON logs for log aggregation |
| `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT` | Enables trace export (e.g. `http://collector:4318/v1/traces`) |
| `TRACING_SAMPLING_PROBABILITY` | Trace sampling ratio (default 0.1) |
| `OTLP_METRICS_EXPORT_ENABLED` | `true` to push metrics over OTLP (default: scrape Prometheus) |
| `SCHOOL_AUTH_JWT_KEYS` | **Required.** JWK Set (`{"keys":[...]}`) of EC P-256 keys with private parts. The first key signs access tokens, all keys verify (put a new key first to rotate; drop the old one after 15 minutes). Generate one with `npm run jwk:generate -w school-backend`. Secret. |
| `SCHOOL_AUTH_OTP_PEPPER` | **Required.** HMAC key (≥ 32 characters) of stored one-time-code hashes. Secret; changing it invalidates codes in flight only. |
| `SCHOOL_SAFEGUARDING_ENCRYPTION_ACTIVE_KEY_ID`, `SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1` (`_K2`, ... for rotation) | **Required in `staging` and `prod`** (startup is refused without a valid key). AES-256 keys (base64 of 32 random bytes, `openssl rand -base64 32`) that encrypt safeguarding incidents; the active id encrypts new text, every listed key still decrypts. Secret. The `local` profile has a development key in `application-local.yaml` (refused when deployed). Without any key (a bare `docker run`) safeguarding incidents cannot be stored or read (503 `safeguarding.encryption_unavailable`). |
| `SCHOOL_ATTENDANCE_SECRETS_ACTIVE_KEY_ID`, `SCHOOL_ATTENDANCE_SECRETS_KEYS_K1` (`_K2`, ... for rotation), `SCHOOL_ATTENDANCE_SECRETS_QR_KEY` | **Required in `staging` and `prod`** (startup is refused without valid values). Base64 of 32 random bytes (`openssl rand -base64 32`): the pepper keys of the attendance QR credentials (the active id hashes new credentials, every listed key still verifies) and the server key of the rotating codes. Secret. The `local` profile has development keys in `application-local.yaml` (refused when deployed). Without them the QR check-in endpoints answer 503 `attendance.secrets_unavailable`. Rotation: `docs/ops/Runbook.md` section 6. |
| `SCHOOL_WEB_FORWARDED_IP_SECRET` | Optional (`school.web.forwarded-ip.secret`). Shared with the web server (the same variable there). A request that carries it in `X-School-Web-Secret` (constant-time comparison) may name the real client address of a browser in `X-School-Client-Ip` (exactly one valid IPv4/IPv6 literal); that address then drives every rate limit, session and audit row. Without the secret, or with a wrong one, both headers are ignored and the connection address is used, so a client that calls the API directly cannot choose its own. Blank (default) = off. In `staging`/`prod` at least 32 characters when set. Secret. Rotation: deploy both services with the new value (`docs/ops/Runbook.md` section 6). |
| `SCHOOL_AUTH_JWT_ISSUER` / `SCHOOL_AUTH_JWT_AUDIENCE` | Token `iss` / `aud` (default `school-api` / `school-apps`) |
| `SCHOOL_SMS_PROVIDER` | **Required.** SMS provider; only `console` (log output) exists yet, which is refused unless `SCHOOL_SMS_ALLOW_CONSOLE=true` (staging only, never production) |
| `SCHOOL_PUSH_PROVIDER` | **Required.** Push provider: `expo` (Expo push service, `https://exp.host`) or `log` (writes a masked line per push; refused outside local/test unless `SCHOOL_PUSH_ALLOW_LOG=true`). |
| `SCHOOL_GUARDIANS_INVITE_BASE_URL` | **Required.** Web app origin used in guardian invitation links (`{origin}/{locale}/invite/{token}`), e.g. `https://app.example.org`; the local profile uses `http://localhost:3100`. |
| `EXPO_ACCESS_TOKEN` | Optional bearer token for the Expo push API (enhanced push security). Secret. |
| `SCHOOL_PUSH_WEBPUSH_VAPID_PUBLIC_KEY` / `SCHOOL_PUSH_WEBPUSH_VAPID_PRIVATE_KEY` / `SCHOOL_PUSH_WEBPUSH_SUBJECT` | Optional: browser notifications (Web Push, RFC 8030 with VAPID). Off while the key pair is empty (the web hides the option). The keys are a P-256 pair in base64url (65 byte public point, 32 byte private scalar; `npx web-push generate-vapid-keys` makes one); the subject is a `mailto:` or `https:` contact. The local profile ships a development pair (public, in the repository): deployed profiles refuse it. `SCHOOL_PUSH_WEBPUSH_ALLOWED_HOSTS` (default: FCM, Mozilla autopush, Apple, Windows push hosts) limits where a browser subscription may point. The private key is a secret. |
| `SCHOOL_MAIL_PROVIDER`, `SCHOOL_MAIL_ZEPTOMAIL_TOKEN`, `SCHOOL_MAIL_ZEPTOMAIL_BASE_URL`, `SCHOOL_MAIL_FROM`, `SCHOOL_MAIL_VERIFIED_DOMAIN` | E-mail through the ZeptoMail HTTP API (`zeptomail`), or `none` (no e-mail; the API says so). Locally the profile uses `smtp` to Mailpit. See `docs/as-built/email-zeptomail.md` |
| `SCHOOL_BOOTSTRAP_ADMIN_PHONE` / `SCHOOL_BOOTSTRAP_ADMIN_EMAIL` / `SCHOOL_BOOTSTRAP_ADMIN_NAME` | First platform administrator, created at startup only while no active platform administrator exists |
| `SCHOOL_STORAGE_ENDPOINT` | **Required.** S3 API endpoint the backend uses (R2: `https://<account>.r2.cloudflarestorage.com`). |
| `SCHOOL_STORAGE_PUBLIC_ENDPOINT` | Host that clients put in presigned URLs (default: `SCHOOL_STORAGE_ENDPOINT`). Set it when the backend reaches the store on a private address. For uploads from a physical phone locally, see [Media storage](#media-storage). |
| `SCHOOL_STORAGE_BUCKET`, `SCHOOL_STORAGE_ACCESS_KEY`, `SCHOOL_STORAGE_SECRET_KEY` | **Required.** Bucket name and its S3 credentials (secret). The bucket and its CORS rule (allow `PUT`/`GET` from the web origin) are provisioned with the platform; the application only creates them locally. |
| `SCHOOL_STORAGE_REGION` | Signing region (default `auto`, which is what R2 uses). |
| `SPRING_PROFILES_ACTIVE` | `staging` or `prod` in deployed environments: strict startup validation (below), JSON logs, graceful shutdown, Flyway validate-only. |
| `SCHOOL_MIGRATIONS_MODE` | `validate` (default in `staging`/`prod`: the app only checks the schema, migrations run with `--migrate`) or `migrate` (Flyway migrates at startup; default elsewhere). |
| `SCHOOL_MIGRATE_ONLY=true` / argument `--migrate` | One-shot migrate mode of the image: runs Flyway and exits (0 ok, 1 failed, 2 bad `DB_*`), no web server. |
| `SCHOOL_BUILD_COMMIT` | Set by the image build (`GIT_SHA`); returned by `/actuator/info` for deploy smoke tests. |
| `SENTRY_DSN` | Optional. Enables error tracking (Sentry or compatible); events carry no request data, users or personal data. Off when empty. |
| `SERVER_FORWARD_HEADERS_STRATEGY` | Set to `native`/`framework` only behind a trusted proxy; otherwise rate limits and audit see the proxy's address (`X-Forwarded-For` is ignored) |

### Media storage

Uploads go straight from the client to S3-compatible storage with a presigned `PUT`
(`POST /api/v1/media/uploads`, then `POST /api/v1/media/{id}/complete`); the backend
checks size, type and the file's first bytes, and processes images (JPEG renditions with
all metadata, including GPS, removed) and PDFs (first-page preview). Reads are signed
links that expire in 5 minutes. Locally the backend (`local` profile) creates the bucket
`school-media-dev` in SeaweedFS and a CORS rule for `http://localhost:3100`, so the web
app uploads directly from the browser (`NEXT_PUBLIC_UPLOAD_MODE=direct`, the default).

**Malware scan.** Documents (anything that is not an image) are scanned before they can be read:
`SCANNING`, then `READY` or `QUARANTINED` (fail closed). Locally `school.media.scanner.provider` is `none`
(every file is clean). To scan for real: `npm run infra:up:scan` (ClamAV on `127.0.0.1:3350`; linux/amd64 only, so
emulated on Apple Silicon, and the first start takes minutes), then
`SCHOOL_MEDIA_SCANNER_PROVIDER=clamav npm run dev -- --filter=school-backend`, then upload a CSV (the roster import)
that contains only the EICAR test string: it ends `QUARANTINED`. Deployed profiles refuse to start without a scanner (`docs/ops/Runbook.md`, section 7.1).

**Uploading from a phone or the Android emulator.** Presigned URLs carry the host from
`SCHOOL_STORAGE_PUBLIC_ENDPOINT`, so a phone on Wi-Fi cannot use `localhost`. Expose the
store on the LAN and name that address:

```bash
S3_BIND_ADDRESS=0.0.0.0 npm run infra:up          # SeaweedFS listens on all interfaces
SCHOOL_STORAGE_PUBLIC_ENDPOINT=http://192.168.1.20:8343 npm run dev -- --filter=school-backend
```

(The iOS Simulator reaches `localhost` itself, so it needs neither; the Android emulator
needs `http://10.0.2.2:8343`.) PDF previews render text with PDFBox, so a stripped-down
backend base image without `fontconfig` can make them fail; the default Temurin image has it.

### Notifications and real-time

`NotificationService.notify(...)` (Java API of the `notifications` module) writes one inbox row per
recipient in the recipient's language, then, after commit, pushes the item to their open apps over
the WebSocket gateway and, where the user's preference allows PUSH, to their push devices
(quiet hours are held back unless the notification is URGENT and its type may be urgent). Devices
are registered with `POST /api/v1/me/push-devices`; they stop receiving pushes when their session
is signed out. Locally `SCHOOL_PUSH_PROVIDER` defaults to `log` (pushes appear in the backend log);
set `SCHOOL_PUSH_PROVIDER=expo` to send real ones (needs an EAS project id in the mobile app: `EAS_PROJECT_ID`, see `apps/mobile/README.md`).
A recurring job (`notifications.push-receipts`) reads Expo's delivery receipts 15 minutes after a push and records DELIVERED or the error
(a dead device is switched off). Browsers subscribe with Web Push on the account's notification settings page (`GET /api/v1/me/push-devices/web-config`
says whether it is on); locally a development key pair is set, so it works on `localhost`.

The gateway is STOMP over a plain WebSocket at `ws://localhost:8180/ws` (`wss://<api host>/ws`
deployed; `CORS_ALLOWED_ORIGINS` is also its allowed-origin list). Apps connect with
`Authorization: Bearer <access token>` (mobile) or a single-use `ticket` from
`POST /api/v1/realtime/tickets` (browsers), then subscribe to `/user/queue/notifications`. Behind a
load balancer the WebSocket path needs upgrade support and idle timeouts above 30 seconds (the
heartbeat is 10 seconds); instances share events through Redis pub/sub (`rt:user-events`).

### Schools, classes and student sign-in

Under `/api/v1/schools/{schoolId}/...`: academic years and periods, grade levels, subjects, classes with
rosters, staff and students (see the OpenAPI document). Teachers and students have no role assignments; the
web and mobile apps read `GET /api/v1/me` -> `memberships` and `GET /api/v1/me/classes`. Young students sign in
with a QR or text code that a teacher issues per class (`POST .../classes/{classId}/login-codes`, shown once)
at `POST /api/v1/auth/login-code`; codes are stored only as an HMAC with `SCHOOL_AUTH_OTP_PEPPER`, so changing
the pepper invalidates every issued code. Optional settings (platform, country, organization or school level):
`classes.teachers_can_create`, `students.login_code.ttl_days`, `students.password_login.enabled`; the session
lifetime of code sign-ins is `school.auth.sessions.login-code-absolute-ttl` / `login-code-idle-ttl`.

### Roster import

`/api/v1/schools/{schoolId}/imports` (permission `school.import.manage`, school administrators and the higher
administrators): upload a CSV or XLSX through the media flow (purpose `IMPORT_FILE`, 10 MB), `POST /imports`
(preview and suggested mapping), `PUT .../mapping`, `POST .../dry-run`, review `GET .../rows`, decide possible
duplicates, `POST .../commit`; templates at `GET /imports/templates/{type}?format=csv|xlsx`. Types: grade levels,
subjects, classes, staff, students, enrollments (academic years are set up by hand). Limits (20,000 rows, 60
columns, 1,000 characters per cell, 30 s to read) and retention (raw rows and the file are purged 30 days after
creation, 7 after commit) are `school.imports.*` (`ImportProperties`). Roster files hold children's data: they are
only ever read by the import. The Ethiopian calendar conversion is a Java port of `packages/calendar`; after changing
that package run `node scripts/gen-calendar-parity-fixture.mjs` and the backend's `CalendarParityTest`.

**Changing the API:** after editing controllers or DTOs, run
`npm run openapi:export -w school-backend` (writes
`packages/api-client/openapi/openapi.json`) and then `npm run codegen`
(regenerates the TypeScript client). `OpenApiSpecTest` fails until both are done.

## Container images

Both deployable apps ship as Docker images, built by
[`.github/workflows/images.yml`](.github/workflows/images.yml). Pushes to
`main` and `v*.*.*` tags publish to GHCR as
`ghcr.io/<owner>/school-backend` and `ghcr.io/<owner>/school-web`
(tags: `sha-<short>`, `main`, `latest`, and `1.2.3` / `1.2` for release tags).
Pull requests only build the images (no push) to catch Dockerfile breakage.

```bash
# Backend: Spring Boot on Temurin JRE 25 (build context: apps/backend)
docker build -t school-backend:local apps/backend
docker run --rm -p 8080:8080 \
  -e DB_URL=jdbc:postgresql://host.docker.internal:5442/school \
  -e DB_USERNAME=school -e DB_PASSWORD=school \
  -e REDIS_URL=redis://host.docker.internal:6390 \
  -e SCHOOL_AUTH_JWT_KEYS="$(npm run -s jwk:generate -w school-backend)" \
  -e SCHOOL_AUTH_OTP_PEPPER=change-me-to-a-long-random-secret-0123456789 \
  -e SCHOOL_SMS_PROVIDER=console -e SCHOOL_SMS_ALLOW_CONSOLE=true \
  -e SCHOOL_PUSH_PROVIDER=log -e SCHOOL_PUSH_ALLOW_LOG=true \
  -e SCHOOL_GUARDIANS_INVITE_BASE_URL=http://localhost:3000 \
  school-backend:local

# Web: Next.js standalone server on Node 26 (build context: repo root)
docker build -f apps/web/Dockerfile -t school-web:local .
docker run --rm -p 3000:3000 \
  -e API_ORIGIN=http://host.docker.internal:8080 \
  school-web:local
```

| Image | Port | Required env | Optional env |
|---|---|---|---|
| `school-backend` | 8080 | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `REDIS_URL`, `SCHOOL_AUTH_JWT_KEYS`, `SCHOOL_AUTH_OTP_PEPPER`, `SCHOOL_SMS_PROVIDER`, `SCHOOL_PUSH_PROVIDER`, `SCHOOL_GUARDIANS_INVITE_BASE_URL` | the variables in [Backend configuration](#backend-configuration), `JAVA_TOOL_OPTIONS` |
| `school-web` | 3000 | `API_ORIGIN` (read at request time) | `PORT`, `HOSTNAME` |

Both run as a non-root user. The Postgres started by
`npm run infra:up` is reachable from a container at `host.docker.internal:5442`.

## Deployment (staging and production)

Provider-agnostic kit in [`infra/deploy/`](infra/deploy): `docker-compose.yml` (backend, web, one-shot `migrate`,
Caddy proxy, optional Cloudflare tunnel and local Postgres/Redis; non-root, read-only filesystems, health checks,
resource limits), `.env.example` (every variable, secrets marked) and `deploy.sh`:

```bash
# on the server, in /opt/school (infra/deploy copied there; .env filled in from .env.example)
./deploy.sh --backend ghcr.io/<owner>/school-backend:sha-<short> --web ghcr.io/<owner>/school-web:sha-<short> --commit <full sha>
./deploy.sh --rollback        # previous images
./deploy.sh --status
```

It pulls pinned images (`sha-<commit>` tags or digests, never `latest`), runs the migrations once with the backend
image's `--migrate` mode, rolls the services, smoke-tests and rolls back by itself when that fails. The GitHub Actions
pipelines `deploy-staging.yml` (after `Images` on `main`) and `deploy-prod.yml` (tag `v*.*.*`, environment
`production` with required reviewers) use the same script over SSH; both skip with a notice until the owner has set
up the environments (Runbook, section 4). Operations manual, secrets, backups, Cloudflare and R2 setup, incident
basics: [docs/ops/Runbook.md](docs/ops/Runbook.md). Where to host and what it costs:
[docs/ops/Hosting_Options.md](docs/ops/Hosting_Options.md).

Operations scripts (`scripts/ops/`):

| Script | What |
|---|---|
| `backup-postgres.sh` | `pg_dump` (custom format) encrypted with `age`/`gpg`, uploaded to an S3-compatible bucket, retention; no plaintext on disk |
| `restore-drill.sh` | restores the newest backup into a scratch database, runs integrity checks, drops it |
| `r2-smoke.mjs` | the 9-step manual smoke test of [docs/research/R2_Compatibility.md](docs/research/R2_Compatibility.md) against any S3-compatible bucket |

Mobile builds: `apps/mobile/eas.json` has `development`, `preview`, `staging` and `production` profiles with OTA
channels (Runbook, section 11).

## Notes

- `apps/backend` is a Maven project. Its `package.json` only wraps `./mvnw`
  so Turborepo can schedule it.
- `apps/mobile` needs no Metro config changes. Expo SDK 52+ auto-detects
  the workspace root. `expo-env.d.ts` is generated by `expo start` and is
  git-ignored; run the dev server once before `npx tsc --noEmit`.
