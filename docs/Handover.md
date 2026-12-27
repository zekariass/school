# Owner's handover guide

This guide is for the owner of the platform, and for a developer the owner may hire. It uses plain English.

Written on 9 December 2026 from the code at that date, and updated on 11 and 12 December 2026 with the tutor marketplace (section 10). Where this guide and the code disagree, the code is right.

**How sure is each part?**

| Part | How it was checked |
|---|---|
| Building the two production images and starting the production stack | Rehearsed on one Mac, with made-up secrets (section 6.8) |
| Backup and restore | Rehearsed on the same Mac (section 7) |
| Feature list and switches | Read from the code and from `docs/as-built/`. Screens were **not** clicked through |
| Running on your computer | Taken from `README.md`. **Not** run again for this guide |
| A real server, Cloudflare, R2, SMS, payments, app stores | **Never tried.** No account existed |

---

## 1. What the product is

A platform for schools and families. One installation serves many schools. Each school only sees its own data.

There are four parts:

| Part | Folder | What it is |
|---|---|---|
| API (the server) | `apps/backend` | Java 25, Spring Boot. All rules and permissions live here |
| Web app | `apps/web` | Next.js. For staff, families and the platform team |
| Phone app | `apps/mobile` | Expo / React Native. iOS and Android |
| Shared code | `packages/*` | Translations (English and Amharic), calendar (Ethiopian and Gregorian), colours |

The database is PostgreSQL 18. Redis holds short-lived data. Files (photos, PDFs) go to an S3-compatible store; the plan is Cloudflare R2.

The first country is Ethiopia. Countries, time zones, calendars and languages are data, not code.

## 2. What is built

"Yes" means the screens or endpoints exist in the code. It does not mean someone has tried them in a browser or on a phone. **No screen of the phone app has been tested on a real device.**

### 2.1 On by default (every new school gets these)

| Feature | Web | Phone | Plan needed |
|---|---|---|---|
| Attendance: daily, per period, staff, QR check-in | yes | yes | any |
| Points and badges | yes | yes | any |
| Class and school feed (stories) | yes | yes | any |
| Messaging | yes | yes | any |
| Announcements | yes | yes | any |
| Calendar and events | yes | yes | any |
| Reports, moderation, safeguarding | yes | reporting only | any |
| Student portfolios (basic) | yes | yes | Basic or higher |

These have no switch at all: schools, classes, staff, students, roster import, parents and consent, the platform console, usage figures.

Some parts inside these features are still off by default. The main examples are anything that lets **students** write to others. See section 3.4.

### 2.2 Off by default (you must switch them on)

| Feature | Switch (key) | Web | Phone | Plan needed |
|---|---|---|---|---|
| Full portfolio (collections, feedback, showcases) | `portfolio` + setting `portfolio.full.enabled` | yes | students and families | Basic or higher |
| Digital library | `library` | staff only | read only | Basic or higher |
| National curriculum | `curriculum` | yes | no | Basic or higher |
| Assignments and hand-ins | `assignments` | yes | hand in and review | Basic or higher |
| Gradebook, quizzes, marklists, results, ranking | `grading` | yes | results, mark entry, quizzes | Basic or higher |
| Question banks and online exams | `exams` (and `grading`) | yes | students only | Basic or higher |
| Report cards and transcripts | `reportcards` | yes | view documents | Basic or higher |
| Timetable | `timetable` | yes | view | Basic or higher |
| Lesson planning | `lesson_planning` | yes | no | Basic or higher |
| Student numbers and ID cards | `idcards` | yes | no | Basic or higher |
| School fees, invoices, cash, receipts, fee reports | `fees` | yes | guardians | Premium or Enterprise |
| Paying online | `payments` (and `fees`) | yes | guardians | Premium or Enterprise |
| Tutor directory and contacting a tutor | setting `tutor_directory.enabled` | yes | yes | none |
| Tutor marketplace: online lessons, group classes, home tutorials, payouts, reviews | settings `tutoring.*` (section 10) | yes | yes | none |
| Data requests and automatic deletion | settings `governance.*` | yes | no | none |

The annual academic plan is part of the timetable feature. It has an API but **no screen**.

## 3. How to switch a feature on

A feature works for a school only when **all** of these are true:

1. The school's **plan** includes it.
2. The **feature flag** is on.
3. Any extra **setting** is on.
4. Any extra **requirement** is met (a safeguarding lead, secret keys, loaded data).

### 3.1 First: the school must be Active

A new school starts as **Onboarding**. Some things (student sign-in, QR check-in) work only when the school is **Active**.

Platform console > Schools > choose the school > Overview > change the status.

### 3.2 Give the school a plan

Platform console > Schools > the school > **Subscription** > Assign plan.

The plans are Free, Basic, Standard, Premium and Enterprise. A school with no plan counts as Free. All prices in the database are 0 today. Nobody is charged: billing of schools is not built.

### 3.3 Turn the feature flag on

For one school: Platform console > Schools > the school > **Configuration** > Features > set the override to On.

For many schools: Platform console > **Feature flags**. Choose the level (platform, country, organization or school). The most specific level wins: school, then organization, then country, then platform, then the default.

Only a platform administrator can do this. A school sees its features (School > Features) but cannot change them.

### 3.4 Change settings

A school administrator: School workspace > **Settings**.

The platform team: Platform console > **Settings** (platform and country values).

Settings you are most likely to change:

| Setting | Default | What it does |
|---|---|---|
| `messaging.student.enabled` | off | Students may use messaging. Needs a safeguarding lead |
| `messaging.student.teacher_direct.enabled` | off | One teacher and one student. Needs a lead |
| `messaging.student.student_direct.enabled` | off | Student to student. Needs a lead |
| `messaging.student.media_enabled` | off | Students may send pictures. Needs a lead |
| `feed.student_contributions.enabled` | off | Students may post to the feed. Needs a lead |
| `feed.parent_contributions.enabled` | off | Parents may post to the feed (with approval) |
| `announcements.students_enabled` | off | Students receive announcements |
| `portfolio.student_create.enabled` | off | Students add their own work |
| `portfolio.full.enabled` | off | The full portfolio |
| `attendance.methods.enabled` | manual only | Add the QR methods |
| `attendance.staff.enabled` | off | Staff attendance |
| `announcements.channel.sms.enabled` | off | Urgent announcements by SMS (needs a provider) |
| `fees.second_approval` | on | A second person approves billing |
| `engagement.leaderboard.enabled` | off | Points leaderboard |

The full list, with defaults and meanings, is in `apps/backend/src/main/resources/db/migration/R__20_definitions.sql`.

### 3.5 Name a safeguarding lead

A safeguarding lead is a staff member who handles child-protection cases. The system refuses to switch on student messaging or student posting until a school has one.

There is now a screen for this: **School settings, Safeguarding leads** (`/s/<school>/settings/safeguarding-leads`, linked from the settings and staff pages; needs the permission to manage staff). It lists, appoints and removes leads. If the screen is not available to you, a developer can do the same through the API:

```bash
API=https://<your api host>
# 1. ask for a sign-in code, then trade it for a token (the token lasts a few minutes)
curl -s $API/api/v1/auth/otp/request -H 'Content-Type: application/json' -d '{"phone":"<your phone>"}'
curl -s $API/api/v1/auth/otp/verify  -H 'Content-Type: application/json' -d '{"phone":"<your phone>","code":"<code>"}'
TOKEN=<accessToken from the answer>
# 2. find the staff member and copy their userId
curl -s $API/api/v1/schools/<schoolId>/staff -H "Authorization: Bearer $TOKEN"
# 3. make them a lead
curl -s $API/api/v1/schools/<schoolId>/safeguarding/leads -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"userId":"<userId>"}'
```

Then switch the student settings on, school by school.

### 3.6 Extra requirements per feature

| Feature | Also needed |
|---|---|
| Student sign-in | School Active |
| QR check-in | School Active, `attendance.methods.enabled`, the attendance secret keys |
| Report cards and receipt PDFs | The `SCHOOL_DOCUMENTS_SECRETS_*` keys on the server. Back them up: printed documents are checked with them |
| Report card content | Published results, so `grading` too |
| Document uploads (PDFs and similar) | The malware scanner must be running |
| Curriculum | The platform team first creates and publishes a curriculum, then the school adopts it. No curriculum content is included |
| ID cards | The school sets up its number format first |
| Fees | The school gives people the Bursar and Finance manager roles (School > Fees > Roles). Nobody can give a role to themselves |
| Paying online | A signed payment provider, its keys, and a database row per country (`docs/ops/Runbook.md` section 16). There is no screen for that row |
| Tutor directory | `tutor_directory.enabled` (platform or country) and the tutor terms and family notice texts (placeholders until a lawyer writes them) |
| Tutor marketplace | Everything in section 10.3, in that order |
| Data requests and deletion | A lawyer's review of the process and the time limits first |
| Announcements by SMS | A configured SMS provider (section 6.3) |

### 3.7 Other things with no screen

A developer uses the API or SQL for these:

- Platform and country roles (moderator, support, country or organization administrator): `/api/v1/platform/role-assignments`.
- Year-end rollover (move students to the next year): `/api/v1/schools/{id}/rollovers`. **Plan this before the first school year ends.**
- Annual academic plan, lesson-plan templates and reviewers, platform question banks.
- Enabling a new country, emergency contact texts, plan prices, areas below region level, payment methods: database rows.

## 4. Where the documents are

| Question | Read |
|---|---|
| What should the product do? | `docs/Education_Platform.md` |
| Which decisions changed the specification? | `docs/Spec_Review.md` (these win) |
| What was built, step by step? | `docs/Implementation_Plan.md` and `docs/as-built/`. The status table in the plan is **out of date** for work after 27 November; the `as-built` notes are newer |
| How is the database shaped? | `docs/Database_Design.md` |
| How do I run the server? | `docs/ops/Runbook.md` |
| Where should I host it, and what does it cost? | `docs/ops/Hosting_Options.md` |
| Safety rules | `docs/Safeguarding_Rules.md`, `docs/Messaging_Rules.md`, `docs/Portfolio_Rules.md` |
| Rules for people (and tools) writing code | `CLAUDE.md` |

## 5. Run it on your own computer

You need: Node.js 26 (22.18 or newer works), Docker Desktop, JDK 25. For the phone app also Xcode or Android Studio. `README.md` shows how to register JDK 25 with Maven.

```bash
npm install                                   # once
npm run infra:up                              # database, cache, file store, test mailbox
npm run dev -- --filter=school-backend        # API on http://localhost:8180
npm run dev -- --filter=school-web            # web on http://localhost:3100
npm run seed:local                            # optional: one demo school
```

Open `http://localhost:3100/en/sign-in`. Sign in as the test administrator `0900000001`. The code appears in the API's log. No SMS is sent.

Phone app: read `apps/mobile/README.md`.

### 5.1 The demo school: everything switched on, with sample data

`npm run seed:local` makes a small school. To click through **the whole product**, use `npm run seed:demo` instead. It builds one school, *Sunrise Demo Academy*, on the highest plan, with every feature switched on and sample data in every area. It takes about a minute and can be run again at any time: a second run adds only what is missing. Everything is invented: made-up names and test phone numbers (`+251 9111 2xxxx`).

Give the demo its own copy of the API, database and Redis index (so it never touches your own working copy), then run the seed. The exact commands are in `README.md`, "Demo data" (database `school_demo`, API on port 8370, web on port 3370, Redis index 7). The seed refuses to run against the normal development API (port 8180), against the database `school`, or against anything that is not on your own computer. Sign in with a phone number from the table the seed prints at the end. The sign-in code is not sent by SMS: it appears in the API's log as a `[console SMS]` line (the seed reads those lines itself). Start with `+251900000001` (platform console), `+251911120001` (school administrator), `+251911120021` (a parent) and `+251911120006` (a class teacher). Student class codes are printed too (`/en/student-code`).

What the demo school contains:

- **Setup:** the highest plan, every feature flag, the settings that features need (student messaging and contributions, portfolios, both QR attendance methods, staff attendance, a second person for billing, cash sessions), the tutor directory and data requests, and the simulated payment provider.
- **People:** an administrator and a deputy (for second signatures), two finance managers, a bursar, a safeguarding lead, five teachers; two classes of 12 students with class codes (four also have a user name and password); nine parents with two children each, including two children with the same first name and a family where one parent's link is restricted by custody; invitations that are waiting, revoked, accepted and rejected.
- **Learning:** curriculum (adopted and mapped), timetable (published, with a substitute), annual plan, library, lesson plans in each review state, assignments (individual, group, extension, counted in the gradebook), quizzes with every question type, a question bank and an online exam, grading scheme, rubric, assessment plans, marklists (published, waiting, draft, an amendment), class results with ranks, report cards (one revoked) and a transcript.
- **School life:** attendance (rolls, QR code with student check-ins, cards, absence reports, staff), points and badges, consent, feed (posts, a story, contributions), messages, announcements, calendar, portfolios, student numbers and ID cards, a safeguarding concern, reports in the moderation queue, data requests.
- **Tutor directory:** the platform's own configuration for it (directory on, a 30-day trial, a monthly `TUTOR_PRO` price for the default country), three tutors with their own accounts (one with a paid subscription, one on the free trial, one approved but not subscribed and so hidden), the tutor terms accepted, the family notice acknowledged and one open inquiry from a guardian to the paid tutor with his reply.
- **Money:** fee items, plan, structure, discounts, schedule, invoice runs, cash and cheque payments checked by a second person, a bounced cheque (receipt voided), credit used and returned, a cash session signed off, and online payments with the simulated provider.

What it cannot show: invoices marked overdue (the nightly job does that), class rolls of earlier days (students joined today), an expired invitation, and real SMS, e-mail, push or payment providers. The simulated provider has no payment page; the seed completes its payments through a control that exists only in the `local` profile. To start again from nothing, drop the database and run the steps of `README.md` again.

Stop the services with `npm run infra:down`. Your data stays.

If the database container does not start, your local data volume may come from another PostgreSQL major version. Local data is only test data: remove that one volume (`docker volume rm school_pgdata`), start again and seed again. **Never do this on a server.**

## 6. Put it on a server

The details are in `docs/ops/Runbook.md`. This is the short version, in order.

### 6.1 Decide with a lawyer first

- Where may children's data be stored? Ethiopian data-protection law may require storage in Ethiopia. This is **not decided** (`docs/ops/Hosting_Options.md` section 2). It affects which server and which file store you can buy.
- The terms and privacy texts in the system are drafts. A lawyer must write the real ones.
- Agreements with each school about the data.

### 6.2 What to buy or arrange

| Item | Needed for | Notes |
|---|---|---|
| A Linux server (x86-64, 8 GB memory) | everything | The malware scanner needs about 2 GB and runs only on x86-64. Prices in `Hosting_Options.md` (check them again) |
| A domain name | everything | Two names per environment, for example `app.` and `api.` |
| Cloudflare account | DNS, TLS, tunnel | Free plan is the starting point |
| Cloudflare R2 (or other S3 store) | photos and files | One private bucket for files, another for backups, each with its own key |
| **An SMS provider** | sign-in codes | **Production will not start without a configured one.** No developer work: configuration in the console (6.3) |
| An email (SMTP) service | email codes and notices | Optional |
| Expo account | phone builds and push | |
| Apple Developer account, Google Play account | app stores | Yearly and one-time fees |
| Payment provider (Chapa or ArifPay) | paying fees online | Only when you want online payment. Also decide how money reaches each school |
| Error tracking (Sentry or similar) | finding crashes | Optional |
| An uptime monitor | knowing it is down | Strongly advised |
| A password manager | all secrets | Plus one sealed offline copy of the keys |
| A designer | logo, illustrations | |
| Amharic reviewers | the translations | About a thousand or more texts (`docs/i18n/REVIEWING.md`) |

### 6.3 The SMS provider is configuration, and the platform ships the sender

The platform sends sign-in codes (and invitation texts, and announcement SMS once a school switches them on) through its own SMS engine, with `SCHOOL_SMS_PROVIDER=routed`. No provider is hard-coded: a platform administrator chooses and configures them in the console (Platform, SMS delivery), per country. Two adapters are built and tested against a mock server: a generic HTTP gateway that is described entirely by data (URL, headers, body template, how to read the answer) and Africa's Talking. Any provider with an HTTP API that can send a text can be used through the generic one, so choosing a provider needs **no developer work**, only configuration. The old "console" sender (codes in the log) is refused in production.

What you do (details: Runbook section 18, `docs/ops/sms-provider-adapter.md`):

1. Choose the provider and open the account. Ask for the countries you need; register the **sender id** for each (some countries need days and a form). Create an API key with the least rights and set a spending alert at the provider.
2. Put the key on the server in `/opt/school/.env` as `SCHOOL_SMS_SECRET_<NAME>`. The console only ever knows the variable's name, never the key.
3. In the console create the provider, switch the country on, send yourself the test message. Start with small budgets.
4. The platform protects against **SMS pumping** (fraudsters making the platform text premium numbers): per-number, per-address, per-prefix and per-country limits, a daily and an hourly budget per country, a deny list of premium ranges, and a pause with an alert when a budget is used up or a provider keeps failing. Every number has a safe bound that cannot be loosened, even by an administrator.
5. Watch the alerts and the delivery counts in the console and in the system health page. Texts and codes are never stored or shown; only counts, masked numbers and error codes.

A first start of a new deployment needs `SCHOOL_SMS_DEFER_CONFIG_CHECK=true` once (Runbook 18.2). Until a provider and the country are configured, nobody can sign in with a code; staging can use the log sender with test numbers.

### 6.4 Secrets and settings (names only)

They live in one file on the server, `/opt/school/.env`, readable only by the deploy user. `infra/deploy/.env.example` explains each one. **Never commit this file.**

Secrets (generate them; never reuse a development value):

| Name | For |
|---|---|
| `SCHOOL_AUTH_JWT_KEYS` | signing sign-in tokens (`npm run -s jwk:generate -w school-backend`) |
| `SCHOOL_AUTH_OTP_PEPPER` | one-time codes and student codes |
| `SCHOOL_SAFEGUARDING_ENCRYPTION_ACTIVE_KEY_ID`, `SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1` | safeguarding records. **Lose the key, lose the records** |
| `SCHOOL_ATTENDANCE_SECRETS_ACTIVE_KEY_ID`, `SCHOOL_ATTENDANCE_SECRETS_KEYS_K1`, `SCHOOL_ATTENDANCE_SECRETS_QR_KEY` | attendance cards and codes |
| `SCHOOL_DOCUMENTS_SECRETS_ACTIVE_KEY_ID`, `SCHOOL_DOCUMENTS_SECRETS_KEYS_K1` | report cards and receipts (only if used) |
| `SCHOOL_WEB_FORWARDED_IP_SECRET` | shared between web and API |
| `DB_PASSWORD`, `REDIS_PASSWORD` (and `REDIS_URL`, which contains it) | database and cache |
| `SCHOOL_STORAGE_ACCESS_KEY`, `SCHOOL_STORAGE_SECRET_KEY` | file store |
| `TUNNEL_TOKEN` | Cloudflare tunnel |
| `SCHOOL_SMS_SECRET_*` (one per SMS provider key, named in the console) | SMS providers |
| `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | email |
| `EXPO_ACCESS_TOKEN` | push notifications (phones) |
| `SCHOOL_PUSH_WEBPUSH_VAPID_PRIVATE_KEY` (with the public key and `SCHOOL_PUSH_WEBPUSH_SUBJECT`) | push notifications (browsers) |
| `SCHOOL_PAYMENTS_CHAPA_SECRET_KEY`, `SCHOOL_PAYMENTS_CHAPA_WEBHOOK_SECRET` | Chapa |
| `SCHOOL_PAYMENTS_ARIFPAY_API_KEY`, `SCHOOL_PAYMENTS_ARIFPAY_WEBHOOK_SECRET` | ArifPay |
| `SENTRY_DSN` | error tracking |
| `GHCR_USER`, `GHCR_TOKEN` | only if the container images are private |

Settings that are not secret but are required: `SCHOOL_PROFILE`, `COMPOSE_PROFILES`, `APP_HOST`, `API_HOST`, `APP_ORIGIN`, `CORS_ALLOWED_ORIGINS`, `SCHOOL_GUARDIANS_INVITE_BASE_URL`, `DB_URL`, `DB_USERNAME`, `SCHOOL_SMS_PROVIDER`, `SCHOOL_PUSH_PROVIDER`, `SCHOOL_STORAGE_ENDPOINT`, `SCHOOL_STORAGE_BUCKET`, `SCHOOL_BOOTSTRAP_ADMIN_PHONE` (the first administrator).

Kept in GitHub (Settings > Environments), not on the server: `DEPLOY_SSH_HOST`, `DEPLOY_SSH_USER`, `DEPLOY_SSH_PRIVATE_KEY`, `DEPLOY_SSH_KNOWN_HOSTS`, and the `BACKUP_*` secrets if GitHub runs the backups.

Kept **off** the server: the private backup key.

### 6.5 Public GitHub values

Variables per environment: `PUBLIC_API_URL`, `PUBLIC_WEB_URL`. Repository variables that switch things on: `DEPLOY_STAGING_ENABLED`, `DEPLOY_PROD_ENABLED`, `BACKUP_WORKFLOW_ENABLED`.

The web app also needs the live-update address **at build time**: repository variables `WEB_REALTIME_URL_STAGING` and `WEB_REALTIME_URL_PRODUCTION`, each `wss://<api host>/ws`. Set them **before** the images are built. Without them the web app still works, but new notifications do not arrive live.

### 6.6 First deployment

1. Prepare the server: Docker with Compose, a `deploy` user, a firewall that allows only SSH.
2. Create `/opt/school`, copy `infra/deploy/` into it.
3. `cp .env.example .env`, `chmod 600 .env`, fill it in. Start with `SCHOOL_PROFILE=staging`.
4. Create the R2 bucket, its key and its CORS rule (Runbook section 10).
5. Create the Cloudflare tunnel (Runbook section 9). Both host names point to `http://proxy:80`.
6. Run: `./deploy.sh --backend ghcr.io/<owner>/school-backend:sha-<short> --web ghcr.io/<owner>/school-web:sha-<short> --commit <full commit id>`.
7. The script runs the database changes, starts everything and tests it. If a test fails it goes back to the previous version.
8. Sign in as the first administrator. In staging the code is in the log: `docker compose logs backend | grep "console SMS"`.

If the API does not start, read its log. It lists **every** wrong or missing setting in one message, without printing secret values. Do not work around it: fix the setting.

### 6.7 Later deployments

- Staging: every merge to `main` deploys by itself (once switched on).
- Production: create a tag such as `v1.0.0` on `main`. A reviewer approves it in GitHub.
- Go back: `./deploy.sh --rollback`. What is running: `./deploy.sh --status`.
- Deploy outside school hours. There is a short interruption.

### 6.8 What the rehearsal did and did not prove

On 9 December 2026 the deployment was rehearsed on one Mac. No real server, domain or account was used. The details are in `docs/ops/Runbook.md` section 14.1.

**It worked:**

- Both production images (API and web) built from `main`. On a busy laptop the web build took more than an hour. Expect much less on a CI runner, but do not be alarmed by a long build.
- The database was built from nothing: 74 changes in about 12 seconds. An older database moved forward too.
- The kit's `./deploy.sh` ran the whole sequence: migrate, start, smoke test, "deployed". A failed smoke test put the old version back. `--rollback` and `--status` worked.
- The API refused to start with each unsafe setting we tried: a weak password, an `http` address, development keys, no malware scanner, the console SMS sender in production, and more. It named every problem at once and never printed a secret.
- The web app reached the API. A sign-in with a one-time code worked through the web app. The secure cookies were set. A wrong code and a wrong origin were refused.
- An image upload went through the store and the malware scanner and ended "ready".
- The encrypted backup and the restore test both passed.

**Problems found and fixed during the rehearsal** (each is its own commit, listed in the pull request):

- The database image had been moved to PostgreSQL 19. That version cannot open a version 18 data folder, and the backup tool cannot copy it. It is back on 18.
- The web image could not be told the address for live notifications. It now can (section 6.5).
- With the "origin certificate" proxy option, every deploy would have failed its own smoke test and rolled back.
- A few settings and notes in the kit did not match the runbook.

**Not proven (could not be tried here):**

- A real server, the Cloudflare tunnel and firewall rules, the object store and its browser rules, pulling images from GitHub, and the GitHub deploy and backup workflows. These have never run.
- Starting with the `prod` profile. It starts only when an SMS provider is configured for the default country (6.3, Runbook 18). Only the `staging` profile was run.
- Real SMS, email, push messages and payments.
- Memory and speed with real data.
- The phone apps.
- Upgrading a database that holds real data. Only an empty one and a nearly empty old one were tried.
- Sending metrics to a monitor. The metrics page needs a sign-in token and there is no scrape credential yet (Runbook section 3), so the alerts in the runbook cannot be fed by a standard scraper. A developer must add one.

## 7. Back up and restore

**What to back up:**

1. The database. This is the most important.
2. The secrets in `.env`, in the password manager. Keep them **apart** from the database backups.
3. The files in the file store. **The backup script does not copy them.** Decide how to protect them.

**Make the backup key once** (on a safe computer, not the server): `age-keygen -o backup.key`. The server gets only the public line (`age1...`). Without the private key no backup can be opened.

**Nightly backup:** `scripts/ops/backup-postgres.sh`. It encrypts while it dumps, uploads to the backup bucket and removes old copies (older than 14 days, always keeping 7). Copy the `scripts/` folder to the server once: deployments do not update it. The cron line and the `backup.env` file are in Runbook section 8.

**Restore test:** `scripts/ops/restore-drill.sh`. It restores the newest backup into a temporary database, checks it and deletes it. It never touches the live database. Run it before launch, then every three months. Write down the result in Runbook section 8.

**Real disaster:** new server, same application version as the backup, restore into an empty database with `pg_restore`, run `deploy.sh`, check, then point the tunnel at the new server. With nightly backups you can lose up to 24 hours of work.

## 8. Make a change safely

1. Start from an up-to-date `main`. Make a new branch. Never work on `main`.
2. Make one change at a time. Read the module's `README` and `CLAUDE.md` first.
3. Run the checks:

   ```bash
   npm run lint typecheck test        # Docker must be running for the server tests
   npm run build
   npm run codegen                    # only if the API or the colours changed; commit the result
   ```

4. Open a pull request. Wait for the `js`, `backend` and `migrations` checks to pass. Then merge.
5. Check in GitHub (Settings > Branches or Rules) that `main` really **requires** a pull request and those checks. Do not rely on habit.

Rules that must not be broken:

- **Never edit a database migration that is already merged.** Add a new one.
- A database change must also work with the previous version of the app. Add first, remove one release later. This is what makes going back possible.
- Permissions are checked on the server. Never hide data only on the screen.
- Every new endpoint needs permission tests (`AuthorizationMatrixTest`).
- Every new text goes in both `en.json` and `am.json`.
- New features ship switched **off**.
- Never commit secrets or real personal data. **The repository is public.**
- Do not upgrade PostgreSQL to a new major version by changing a number. It needs a planned dump and restore.

When you hire a developer, ask for: Java and Spring, TypeScript (Next.js and React Native), PostgreSQL, Docker. Ask them to start with section 5, then `CLAUDE.md`.

Weekly: look at the security checks in GitHub Actions and the Dependabot pull requests (Runbook section 15). To report a security problem, see `SECURITY.md`.

## 9. What is left, in order

### 9.1 Before any real school (do not skip)

1. Lawyer: data location, terms, privacy notice, agreements, how long data is kept.
2. Choose hosting and the domain.
3. Choose the SMS provider, open the account and register the sender ids (6.3, Runbook 18). Nothing goes live without it.
4. Deploy staging. Check uploads, email, push, backups and a restore on the real services.
5. Test every screen on real phones and in browsers. This has hardly been done.
6. Native Amharic review.
7. Security work: have your developer go through the pre-pilot items in `docs/Implementation_Plan.md` part C2 and `docs/security/`, then pay for an external penetration test.
8. Load test on staging (`docs/ops/Load_Testing.md`).
9. Make the phone apps and put them in the stores (Runbook section 11). The app addresses in `apps/mobile/eas.json` are still examples.
10. Make invitation links open the phone app (universal-link files are not served yet).
11. A pilot with a few schools for 4 to 6 weeks. Fix what they find before building more.

### 9.2 Soon after

- Year-end rollover screen (before the first school year ends).
- Real emergency contact texts (the seeded ones are placeholders).
- Answer the open questions in the three safety rule documents.

### 9.3 Features still to build

- The small items left of the tutor marketplace (section 10.6).
- Reconciliation of payments, payouts to schools, billing schools for their plan.
- Checking payments made outside the app (needs the provider's terms).
- Web screens for the annual academic plan, lesson-plan templates and lesson-plan reviewers (the server has them).
- Phone screens for lesson plans, curriculum, marklists, ID cards.
- Data export and deletion for the newer modules.
- Message search and automatic translation (no translation service is connected).

### 9.4 Decisions only you can make

- Hosting, storage region, SMS provider, payment provider and how schools are paid.
- Plan prices.
- Official formats from the Ministry or Bureau of Education for lesson plans and report cards, and the pass and promotion rules.
- The curriculum source and its licence.
- The tutor marketplace's legal questions (section 10.3, step 1) and the choices in section 10.5.

### 9.5 Open items found by the browser walks (all non-urgent)

Two long walks of a seeded school as every role (details in `docs/as-built/e2e-learning.md` and `docs/as-built/e2e-school-money.md`) found and fixed many problems. These are still open:

- **Not walked at all:** the phone apps, push, e-mail and SMS delivery, the camera QR scan, real Chapa and ArifPay, the nightly analytics with real data, retention jobs, dark theme, right-to-left, other countries. Do these on staging.
- **Roster import:** parent contacts in an import file are stored as candidates that nothing reads yet; parents are invited from the student's page.
- **Erasure requests:** the school sees the name of a student or staff member, not of a guardian.
- **Notifications** show dates in the Gregorian style even for a school that uses the Ethiopian calendar.
- **Small screens:** a "Roll saved" message covers the attendance buttons for a few seconds; list settings show raw values; the family library cards lack grade and subject names (the API does not give them to guardians); two children with identical full names can only be numbered; students get no timetable-change notification.
- **Cash book** does not yet list the session difference per cashier; the Amharic words for receipt differ between notifications and screens; consent texts still say "draft placeholder" until a lawyer reviews them.

### 9.6 Choices made for you (change them if you disagree)

- Fee reports: campus administrators see the reports of their own campus only.
- Gradebook link: an assignment marked "missing" counts as absent (zero, as the school's setting says); on drafts the teacher's latest action wins; an assessment linked to an assignment cannot use a rubric.
- Cashier sessions: switched off until a school sets both the small-cash limit and the per-session limit; with only one verifier the cashier may sign off their own session, flagged; a signer accepts a difference only with a reason code.
- Recording a manual payment does not subtract credit uses that are still waiting for approval.
- Guardians cannot see the other members of a student's group, only the status.
- Exams: no screen-capture protection yet (recommended before real exams); the student side sends an attempt id so that another sign-in on a shared computer cannot write into a classmate's attempt.

Do **not** build the items that were removed from the plan (online courses, recorded video, AI tutors and others). See `docs/Spec_Review.md` decisions D32 to D40. The tutor marketplace (lessons, group classes, live video for lessons only) was brought back on purpose by decisions D55 to D66; see section 10.

## 10. The tutor marketplace (added 11 December 2026, brought up to date 12 December 2026)

The tutor directory became a marketplace. Families find a tutor, book and pay for online lessons, enrol a child in a group class (online or at a physical place), or ask a tutor to come home; after a paid lesson or class the paying adult can rate the tutor. Tutors are paid out from their earnings, less the platform's commission. The full design and every rule are in `docs/Tutor_Marketplace.md`, the decisions are D55 to D66 in `docs/Spec_Review.md`, and each part has an as-built note (`docs/as-built/M44*.md` to `M50*.md` and `MK-small-gaps.md`).

**Everything is built, and everything is switched off.** Nothing can take real money until the steps in 10.3 are done. Nothing here was clicked through in a browser or on a phone, and no real Cloudflare, Chapa or ArifPay account was used: it is tested by automated tests and by independent reviews of every part that touches money or children.

### 10.1 What is built

| Part | What a person can do | Server | Website | Phone |
|---|---|---|---|---|
| M44 Services and discovery | Tutors set up individual lessons (online or at home), prices per length, time off. Families search with filters, read a tutor's profile, save tutors, add their children, see free times | yes | yes | yes |
| M45 Online classroom | Live video or audio lessons through Cloudflare RealtimeKit; joining only during the lesson; attendance and video cost recorded (the room screens belong to the lessons and classes below) | yes | yes | yes |
| M46 Online lessons | Book a time (held 15 minutes), pay, join, cancel, dispute; receipts and lesson references; the tutor's lessons and earnings; finance handles refunds and disputes; the operations team can move a paid lesson | yes | yes | yes |
| M47 Group classes | Tutors publish classes with weekly times; families enrol a child and pay for all sessions at once; seats can never be oversold; the tutor is paid per session held; a family can dispute a session and finance can refund one already paid out. **Classes at a physical place** (no money on the platform): a family asks for a place, the tutor accepts, the venue is encrypted and shown only on request | yes | yes | yes |
| M48 Home tutorials | Families ask a tutor to come home; the tutor accepts, declines or proposes other times; the home address is encrypted and shown only to that tutor, only on request | yes | yes | yes |
| M49 Payouts, console and reports | Tutors' payout accounts and requests (and withdrawing an open request); finance approves (a second person above a set amount) and records the transfer; the Marketplace console for every price and setting; reports of revenue, payouts, video cost and the platform's net contribution | yes | yes (tutor screens and console) | yes (tutor screens) |
| M50 Reviews | After a completed lesson or class the paying adult rates the tutor (1 to 5 and a few words), once; the tutor replies once; reports and moderation; a rating and "recently booked" show only when there are enough different families | yes | yes | yes |
| Small gaps | Every marketplace notification opens the right screen; sharing a receipt from the phone; area names on home requests; one Marketplace > Classes entry in the console | yes | yes | yes |

The listing subscription (monthly, six-monthly or yearly, a free trial, a grace period, renewal by hand) and contacting a tutor were built before (M27) and are part of the marketplace. The directory can also be made free (`tutor_listing.mode` = `FREE`).

### 10.2 How money works

- **Commission** is one percentage for every online lesson and group class (15 %, setting `tutoring.commission_bps` = 1500). It is copied onto each booking when it is paid, so a later change never alters a paid booking. Home tutorials and classes at a physical place are paid directly to the tutor and carry no money on the platform: no price that is charged, no commission, no refund.
- **Earnings** are credited when a lesson is completed and released after 3 days (the dispute window). Everything is an append-only ledger; balances are always sums of it.
- **Price floor:** an online price below what the video minutes cost the platform (Cloudflare's rates × length × people × a safety factor ÷ commission) is refused. It needs an exchange rate for the currency, set in the console; **until a rate is set, no tutor can save an online price**.
- **Refunds and payouts are recorded, not automatic.** Finance sends the money through the provider's dashboard or the bank, then records it with its reference. A second finance person approves above a set amount (for a class refunded in several steps, the running total counts), and nobody approves their own lesson or payout. A tutor never sees the second-approval limit.
- **Cloudflare costs** are recorded per lesson for the reports and never taken from a tutor.
- **Reviews never change the order of the directory**: relevance, the week of the last change and a daily rotation stay the only factors.

### 10.3 Before switching it on (in this order)

1. **Lawyer and accountant.** May the platform collect lesson money on behalf of tutors (a payment licence, or the provider's split settlement)? How are commission and payouts taxed? Write the real tutor terms, the family notice about the video provider (`TUTORING_FAMILY_NOTICE`) and the refund policy; the texts in the database are placeholders. A data-processing agreement with the video provider is part of this.
2. **Cloudflare.** Open a Cloudflare account and a RealtimeKit app; create the eight presets exactly as Runbook section 19 says (host, learner and observer, and the three for group classes; no recording, no chat, files, polls or plugins for anyone; group learners and observers see and hear only the tutor); register the webhook; put the API token in the secrets store by name. Then do the staging checks in Runbook 19.4 (leaving a lesson really ends it, the exact socket address for the security policy, group seats see only the tutor, nothing left in the browser).
3. **Keys.** Set `school.tutoring.encryption.*` (it seals home addresses, venues of classes at a physical place and payout account numbers). Keep old keys configured until everything sealed with them is gone: nothing is re-sealed.
4. **Payment provider** for the country (as for school fees, Runbook 16) and **SMS** (section 6.3).
5. **In the Marketplace console** (platform administrator with the finance permission): the exchange rate for the country's currency, the commission, listing prices, payout methods for the country, payout and refund second-approval amounts, the payment processing fee.
6. **Tutor checks:** decide which documents a tutor must have to teach children. A police clearance is already marked as required (your decision). It never expires today: decide how long a certificate stays valid.
7. **Phones:** rebuild the development and store apps (new native packages for video and for screenshot protection), then test on real phones.
8. **Switches** (platform administrators; a country administrator cannot switch these): `tutor_directory.enabled`, `tutoring.enabled`, then `tutoring.payments_enabled`, `tutoring.home_enabled`, `tutoring.group_classes_enabled` and `tutoring.reviews_enabled` as each part is ready. Home tutorials and classes at a physical place cannot be switched on without an active encryption key.
9. Native Amharic review of every marketplace text.

### 10.4 Child safety, in short

- Only verified adults search, book and pay. A child never has a marketplace account and never messages a tutor; the child joins a lesson from the parent's account, and the parent may watch.
- A tutor who loses their verification, their police clearance or their standing is stopped at once: no joining, future lessons and classes cancelled and refunded, home arrangements ended and the address and venue erased.
- Group rooms show a child only the tutor. A class is for adults or for children, never both (D64). Class pictures must show nobody but the tutor.
- No lesson is recorded. The provider's whiteboard and chat are off (the provider keeps whiteboards forever).
- Home addresses, venues and payout account numbers are encrypted, shown only on request, never cached, and blocked from screenshots on the phone.
- A review shows the author only as "Parent" or "Learner" with a grade or age band and the subject, never a name.

### 10.5 Choices made for you (change them if you disagree)

- 15 % commission, free cancellation until 24 hours before, earnings released after 3 days (you confirmed these).
- A tutor is paid only when present for at least half of the lesson; if neither side came, the family is refunded; a family cannot cancel inside 24 hours (only the tutor can, with a full refund).
- **Moving a lesson (operations only):** never once joining has opened, same length, at most five times, and a move **never shortens** the family's free cancellation (moved earlier, the original deadline stays; moved later, it extends). Families and tutors cannot move a lesson, they cancel and book again.
- Group classes: the 24-hour rule per session; enrolment closes before the first session (one day before by default); siblings in the same class join from one parent seat.
- **D64:** a class is for adults or for children; rooms show a learner only the tutor; the class picture shows only the tutor.
- **D65 (reviews):** only the adult who paid for a completed lesson (or a class with a session held) may review, once, within 30 days; the author edits once and withdraws any time; the tutor replies once. **One family counts once**: ratings and counts are of different adults (the average is the mean of each adult's own mean), and nothing is shown until at least 3 different families reviewed and, for "recently booked", 5 different families booked. **The tutor sees reviews only when they are public**, so a tutor cannot learn who wrote the first ones. A review that moderation is holding cannot be edited or withdrawn. A rating never changes the order of the search.
- **D66 (classes at a physical place):** no money on the platform at all (the price is only information, "paid directly to the tutor"); a family asks for a place and the tutor accepts; only accepted places take seats; the venue is given per weekly time, shown only to the tutor and the accepted families on request, **erased a day after the last session** (two hours to read it, then a day of backstop) or at once if the time ends or is cancelled; these places are not reviewable yet.
- Home tutorials: one open request per parent, tutor and child; the tutor sees the address only until 2 hours after the last agreed lesson and the parent's first name only next to it; the address is erased at once when the request is declined, cancelled or completed.
- Payouts: one open request per tutor, in the country's currency only; an approved payout can be rejected only as "not transferred"; a transfer already made can always be recorded.
- **Bluetooth** headsets are not used in phone lessons (the permission is blocked in a children's app), and location, storage and background video services are removed from the app.
- **Screenshots and screen recordings are blocked** on the phone while a home address, a venue or a payout account sheet is open (the typed number is also cleared when the app goes to the background).
- A home service's prices stay visible on the tutor's profile with "payment is arranged directly".
- **A new or changed group class is checked on its own (D67).** Before, sending one class for review also sent the tutor's whole listing back to review and made the tutor disappear for families until a reviewer looked. Now only that class waits: it is hidden from families until a reviewer approves it, the tutor stays listed, and times already open or running carry on. A reviewer who is not satisfied sends the class back to its draft with a reason (never a note), and the tutor sees the reason and can change and send it again. Reviewers find the waiting classes in the console under Tutors, tab "Classes". The tutor's listing review now covers only the profile's words, photo and service texts.

### 10.6 Still to do (nothing here blocks the code; most of it is people, devices and paperwork)

- **Checks nobody has done:** a walk through every marketplace page in a browser at phone and desktop widths, in both languages and both themes, and through every phone screen on real phones; the staging checks of Runbook 19.4 with a real video room; the demo school (`npm run seed:local`) has no marketplace data yet.
- **Native Amharic review** of every marketplace text.
- **Lawyer, accountant and operator items** of section 10.3 (collecting money for tutors and its tax, real texts, the video provider's agreement, Cloudflare, keys, console values, which documents tutors need, phone rebuild).
- **Small build items, only if you want them:** real payment-fee data instead of the processing-fee estimate (and later a payout through the provider), a catalog of texts per page so pages download less, the validity period of a police clearance, rating and counting classes at a physical place, a console view of those places, a review figure in the release-gate analytics.
