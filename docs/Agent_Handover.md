# Handover for the next Claude session (tutor marketplace and coordination)

Written 11 December 2026 by the coordinating Claude session, for another Claude account that continues the work.
Read this first, then `CLAUDE.md`. Where this file and the code disagree, the code is right; where it and `CLAUDE.md`
disagree, `CLAUDE.md` wins.

---

## 1. The situation in one paragraph

The owner asked (10 December 2026) to turn the tutor directory into a **tutor marketplace**: individual online lessons, group
classes, home tutorials, payment through the platform with one commission, tutor payouts, and live video through Cloudflare
RealtimeKit, with ClassDojo Tutor screenshots (`images/`) as the page-structure benchmark. I wrote the design
(`docs/Tutor_Marketplace.md`, decisions D55–D64 in `docs/Spec_Review.md`, milestones M44–M50) and built most of it in parallel
lanes. **Everything ships switched off.** The owner's last instruction was: *"continue and finish started tasks, don't start new
task yet"* — so **ask the owner before starting any new milestone** below.

---

## 2. What is merged into `main` (all switched off)

| PR | What | As-built note |
|---|---|---|
| #242 | Design `docs/Tutor_Marketplace.md`, D55–D63 | — |
| #243 | **M45** online classroom core (module `classroom`, RealtimeKit + simulated adapter, signed webhooks, join windows, usage/cost) | `docs/as-built/M45.md` |
| #244 | **M44** backend: tutor services and prices, price floor, time off, learners ("My children"), saved tutors, discovery filters, bookable slots, FREE/PAID listing mode, `HALF_YEARLY`, `required_for_minors` | `M44.md` |
| #245, #246 | M44 web and phone screens | `M44-web.md`, `M44-mobile.md` |
| #247 | **M46** individual online lessons backend: holds (GiST exclusion), payment (`TUTORING_BOOKING` payable), join, settlement, wallet ledger, refunds, disputes, reminders, family notice | `M46.md` |
| #249, #250 | M46 web and phone screens (booking, pay, My lessons, classroom, tutor lessons/wallet, finance console) | `M46-web.md`, `M46-mobile.md` |
| #251 | **M46b** lesson API gaps (receipt, `canObserve`, closed reason enums, `TUTORING_LESSON` report target, references, `mediaFormat`, tutor zone) | `M46b.md` |
| #248 | **M48** home tutorials backend (requests, proposals, sealed home address, tutor-standing listener, calendar blocks) | `M48.md` |
| #252, #254 | M48 web and phone screens (+ M46b client wiring; phone: no mutation persistence, screenshot protection while the address shows) | `M48-web.md`, `M48-mobile.md` |
| #253 | **M47** group classes backend (classes, sections, sessions, seats, `GROUP_ENROLMENT` payable, per-session settlement, D64) | `M47.md` |
| #255 | M47 web screens (incl. the host-only group-seat lock `restrictGroupSeatConfig`) | `M47-web.md` |
| #256 | **M49** payouts (accounts, requests, second approver), Marketplace console (all settings incl. FX rates), listing administration, reports | `M49.md` |
| #257 | Owner's handover section 10 (`docs/Handover.md`), plan statuses, fix of flaky `SmsNoLeakTest` | — |

Migrations on main: up to `V61_01__payouts.sql`. Every as-built note ends with "conventions to fold into CLAUDE.md": **they have
not been folded into `CLAUDE.md` yet** (task in 4.2).

---

## 3. In flight right now

| Work | State | Where |
|---|---|---|
| **M47b** group-class API gaps (report target `TUTORING_GROUP_SESSION`, receipt `GRC-`/reference `GRP-`, `canObserve`, section `ageGroups`, published group limits, price-floor preview, platform first-session instant, refund rows' reference) | Built and committed; **pushed without a PR** (`origin/m47b/group-api-gaps`, head 6cc4adb6); migration `V62_01__group_api_gaps.sql` | Local worktree `.claude/worktrees/agent-aeb3edd26611b6d3e` (only on the original machine) |

To finish it: read `docs/as-built/M47b.md` on that branch; `git merge origin/main` (main now has `V61_01__payouts.sql`, so
`V62_01` is correctly next); resolve conflicts (keep both sides in `R__20`/`R__50`/message bundles/READMEs; take main's
generated files and re-run `npm run openapi:export -w school-backend`, `npm run codegen`, `npm run authz:matrix -w school-backend`);
run the targeted tests; gitleaks; open the PR; **independent Opus review** (it adds a moderation target and a receipt); fix;
merge when CI is green. No other PR is open (the Dependabot PRs #182–#188 were left untouched on purpose).

---

## 4. What is not done, in recommended order

### 4.1 Before any real money or switch-on (owner and operator, not code)
Lawyer/accountant (collecting lesson money for tutors, tax, real tutor terms, family notice `TUTORING_FAMILY_NOTICE`, refund
policy), Cloudflare account and the 8 presets (Runbook §19), `school.tutoring.encryption.*` keys, payment provider and SMS per
country, console values (FX rate — **no online price can be saved without it** —, commission, payout methods, thresholds), phone
rebuild (new native packages), device and staging checks (Runbook §19.4, M46/M48 mobile notes), native Amharic review. Full list:
`docs/Handover.md` §10.3.

### 4.2 Code still to build (ask the owner before starting; the owner delegates product choices but approves starting)
1. **Finish M47b** (section 3).
2. **Group classes on the phone** (M47 mobile) — mirror `M47-web.md` incl. its review fixes; families are phone-first (D53).
3. **Tutor payout screens** web + phone (API from M49 is ready); a tutor withdrawing their own open request (backend + screens).
4. **Before real money for groups:** disputes of a group session; platform refund of an already-settled session.
5. **M50 Reviews** (only the paying adult of a completed lesson/section; moderated, reportable; until then no rating anywhere).
6. HOME group classes (M47 builds ONLINE only; CHECK allows ONLINE).
7. Smaller gaps: lesson notifications' deep links on the phone; receipt print/share on the phone; `areaName` on home requests;
   by-id area read; real payment-fee data; ops rescheduling of a lesson; merging the console's `tutoringGroups` section with
   Marketplace → Classes; the shared i18n catalog per route (payload budgets were raised twice: `apps/web/payload-budget.json`).
8. Fold the "conventions for CLAUDE.md" paragraphs of every `docs/as-built/M44*.md`–`M49.md` (and M47b) into `CLAUDE.md`
   (web, mobile, backend sections), and update `docs/Implementation_Plan.md` part B (M47b, M50) — do this as one docs PR after
   the lanes stop.
9. **Demo seed + browser walk:** extend `scripts/dev/demo/` with marketplace data (services, a booked lesson, a group class,
   a home request, a payout) and walk every new page at 390/1440 px, both themes, both languages. **Nothing in the marketplace has
   been clicked through yet.**

---

## 5. How I worked (keep doing this)

**Roles.** You are the coordinator: write a brief per milestone, run agents in isolated worktrees (`Agent` with
`isolation: "worktree"`, `run_in_background: true`), review, merge `main` into branches, renumber migrations in merge order,
regenerate generated files, scan secrets, push, open PRs, merge when CI is green. Agents commit locally and **never push** unless
told to (later I let fixers push to their own branch to save a round trip).

**Lanes and models.** At most **two agent lanes** at a time (the 5-hour usage limit was hit four times; with two lanes it is
manageable). Sonnet (effort high) builds screens and ordinary backend; **Opus builds or reviews anything with money, secrets or
child safety**. Every money/child-safety milestone got an **independent read-only Opus review** before merge; every review found
real defects (examples: double-pay on PAID, offline mutations persisted to disk, group rooms showing other children, the meeting
not left on Leave, a guardian link's book-and-pay flag ignored). Do not skip them.

**When the usage limit hits:** agents stop with their work saved; after the reset send each one a `SendMessage` ("the usage limit
has reset, continue where you stopped"). A one-shot `CronCreate` at reset time + 1 minute works (session-only).

**Brief template** (see the many in this session's style): goal and design sections to read; setup `git fetch origin && git
checkout -b <branch> origin/main`; the conventions to read (`CLAUDE.md` sections, module READMEs, earlier as-built notes and their
"Review fixes"); numbered deliverables; tests; docs (`Database_Design.md`, README rules, Runbook, threat model rows as *described
controls* — **the repository is PUBLIC, never weakness wording**, `docs/as-built/<M>.md`); `openapi:export`, `codegen`,
`authz:matrix` once at the end; targeted tests only (no full backend suite, the machine is shared); ports/databases/Redis DB
assigned per lane; "do not edit `docs/Implementation_Plan.md` part B or `CLAUDE.md`"; commit message ending with the
`Co-Authored-By` line for the model; report briefly with decisions to confirm.

**Ports and resources used (avoid clashes).** Never touch 8180, 3100, 8081 (owner's own dev), 8370/3370/8141 (demo), 8374–8388
(lanes of this session). Redis DBs 0–15 were all handed out at some point. Databases `school_*` in Postgres :5442. Pick new
numbers above these.

**Migrations.** Provisional numbers in branches, **renumber at merge** so they stay in merge order (two lanes once both took the
same number). Never name the number in docs. After renaming, delete the stale copy in `apps/backend/target/classes/db/migration/`
or Flyway runs both.

**Merging main into a branch:** conflicts are almost always `R__20_definitions.sql` (separate insert statements: keep both, each
with its own `on conflict` trailer), `R__50_notification_types.sql`, `messages*.properties` (keep both; check no duplicate keys),
module READMEs (keep both), `docs/security/Authorization_Matrix.md` and generated files (take main's, then regenerate), and
`packages/i18n/messages/{en,am}.json` (union by key). Java conflicts: give them back to the agent that wrote the code.

**Before pushing:** gitleaks on the changed files only, because a worktree's `.git` is a file:
copy `git diff --name-only --diff-filter=AMR origin/main...HEAD` into a scratch folder and run
`docker run --rm -v <dir>:/scan -v $PWD/.gitleaks.toml:/cfg.toml ghcr.io/gitleaks/gitleaks:latest dir /scan -c /cfg.toml --no-banner --redact`.
Test canaries must not look like JWTs or keys.

**CI.** Required checks: `js`, `backend`, `migrations`. I merged with a background watcher loop (`gh pr view <n> --json
statusCheckRollup,headRefOid`, pinned to the pushed head SHA, then `gh pr merge <n> --merge`). Backend CI runs every class in
one shared database: tests that leave rows in reference data or toggle settings without restoring them break other classes
(CLAUDE.md "Flake-free tests"). `gh run rerun <id> --failed` sometimes does nothing the first time: check the attempt number.
Web `tsc` needs `next typegen` first (`npm run typecheck -w school-web` does it; ~7 minutes).

**Owner preferences** (from the memory notes of this account, which you do not have): the owner delegates product decisions
("do based on your recommendations and benchmark ClassDojo") — decide, record the decision in `docs/Spec_Review.md` with a
D-number, and tell the owner in plain words; choose the most restrictive option on child-safety questions. Branch + PR per
milestone; the owner was fine with merging on green CI after review. Report in short plain language with what changed for a
person, not internals. Never copy ClassDojo's brand, copy, mascot or badge names.

---

## 6. Decisions taken on the owner's behalf (already in `Spec_Review.md` or as-built notes)

D55–D64 (marketplace scope, RealtimeKit, child joins through the adult's seat, required-for-minors checks incl. police
clearance [owner confirmed], one commission 15 % [confirmed], recorded refunds/payouts, sections paid in full, whiteboard off,
FREE/PAID mode, **D64 adults-only or children-only classes and host-centred group rooms**). Plus, in the as-built notes:
tutor paid only with ≥ 50 % presence (`tutoring.min_tutor_presence_pct`); both absent → refund; no family cancel inside 24 h;
Bluetooth permission blocked on the phone; screenshot protection while a home address shows; payouts in the country's currency
only; an APPROVED payout can only be rejected as `NOT_TRANSFERRED` and PAID is always recordable; reinstated listing returns to
its pre-suspension status unless an invoice was paid meanwhile. The owner has not objected to any; list them again when you
report.

---

## 7. Where to look

`docs/Tutor_Marketplace.md` (design), `docs/Spec_Review.md` D55–D64, `docs/as-built/M44*.md`–`M49.md` (+ `M47b.md` on its
branch), module READMEs (`tutoring`, `tutors`, `classroom`, `payments`, `subscriptions`), `docs/ops/Runbook.md` §19–§20
(classroom operator setup, finance: refunds, disputes, payouts), `docs/security/Threat_Model.md` (rows T-440…T-495),
`docs/Handover.md` §10 (owner-facing summary), `docs/Implementation_Plan.md` part B rows M44–M50.
