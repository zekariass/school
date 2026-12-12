# Handover for the next Claude session (tutor marketplace and coordination)

Written 11 December 2026 by the coordinating Claude session and brought up to date on 12 December 2026 (after PR #268), for
another Claude account that continues the work. Read this first, then `CLAUDE.md`. Where this file and the code disagree, the
code is right; where it and `CLAUDE.md` disagree, `CLAUDE.md` wins.

---

## 1. The situation in one paragraph

The owner asked (10 December 2026) to turn the tutor directory into a **tutor marketplace**: individual online lessons, group
classes (online and at a physical place), home tutorials, payment through the platform with one commission, tutor payouts,
reviews, and live video through Cloudflare RealtimeKit, with ClassDojo Tutor screenshots (`images/`) as the page-structure
benchmark. I wrote the design (`docs/Tutor_Marketplace.md`, decisions D55–D66 in `docs/Spec_Review.md`, milestones M44–M50) and
built it in parallel lanes. **Everything is now built and merged on `main`, on the server, the website and the phone, and
everything ships switched off.** What is left is not code that anybody has asked for: it is checks on real devices and a staging
environment, native Amharic review, counsel and operator work, and a few small product follow-ups (section 4). The owner's
standing instruction: *do not start a new milestone without asking*.

---

## 2. What is merged into `main` (all switched off)

| PR | What | As-built note |
|---|---|---|
| #242 | Design `docs/Tutor_Marketplace.md`, D55–D63 | — |
| #243 | **M45** online classroom core (module `classroom`, RealtimeKit + simulated adapter, signed webhooks, join windows, usage/cost) | `M45.md` |
| #244, #245, #246 | **M44** services, prices, price floor, learners, saved tutors, discovery, slots, FREE/PAID listing, `HALF_YEARLY`, `required_for_minors`: server, web, phone | `M44.md`, `M44-web.md`, `M44-mobile.md` |
| #247, #249, #250 | **M46** individual online lessons: holds, payment, join, settlement, wallet ledger, refunds, disputes, family notice; web and phone screens, tutor lessons and wallet, finance console | `M46.md`, `M46-web.md`, `M46-mobile.md` |
| #251 | **M46b** lesson API gaps (receipt, `canObserve`, closed reason enums, `TUTORING_LESSON` report target, references, `mediaFormat`, tutor zone) | `M46b.md` |
| #248, #252, #254 | **M48** home tutorials: requests, proposals, sealed home address, tutor-standing listener; web; phone (no mutation persistence, screenshot protection while the address shows) | `M48.md`, `M48-web.md`, `M48-mobile.md` |
| #253, #255 | **M47** group classes (online): classes, weekly times, sessions, seats, `GROUP_ENROLMENT` payable, per-session settlement, D64; web (host-only group seat lock) | `M47.md`, `M47-web.md` |
| #259, #260 | **M47b** group-class API gaps (`TUTORING_GROUP_SESSION` report target, receipts, `hostRef`, limits and floor preview); **M47p** group classes on the phone | `M47b.md`, `M47-mobile.md` |
| #263 | **M47c** disputes of a group session and finance refunds of settled sessions | `M47c.md` |
| #267 | **M47d** HOME group classes (D66): requests for a place, sealed venue per weekly time, no money; server, web, phone | `M47d.md`, `M47d-mobile.md` |
| #256, #261, #264 | **M49** payouts (accounts, requests, second approver), Marketplace console (all settings incl. FX rates), listing administration, reports; tutor payout screens on web (#261) and phone (#264) | `M49.md`, `M49-web-tutor.md`, `M49-mobile.md` |
| #265, #266 | **M50** reviews and ratings (D65): server and web (#265), phone (#266) | `M50.md`, `M50-mobile.md` |
| #268 | **MK** small gaps: every `TUTORING_*` notification opens a screen on web and phone, receipt sharing and a group receipt on the phone, `areaName` on home requests, operations rescheduling of a lesson, console tidy (Marketplace > Classes), a QR-reader flake fix | `MK-small-gaps.md` |
| #257, #258 | Owner's handover section 10 (`docs/Handover.md`), this file | — |

Migrations on main run up to `V68_01__home_groups.sql` (the next free number is `V69_01`; renumber at merge, never name the
number in docs). The conventions of every note are folded into `CLAUDE.md` (the three "Tutor marketplace" bullets: backend, web,
phone) and the statuses into `docs/Implementation_Plan.md` part B; follow-ups are row U-62 of part C.

---

## 3. In flight right now

Nothing. No PR of the marketplace is open (the Dependabot PRs #182–#188 were left untouched on purpose). The `docs/marketplace-conventions`
branch that folds the conventions into `CLAUDE.md`, the plan and the handovers, and renumbers two threat-model rows, is the
last piece.

---

## 4. What is not done, in recommended order

### 4.1 Before any real money or switch-on (owner and operator, not code)
Lawyer/accountant (collecting lesson money for tutors, tax, real tutor terms, family notice `TUTORING_FAMILY_NOTICE`, refund
policy, a data-processing agreement with the video provider), Cloudflare account and the 8 presets (Runbook §19),
`school.tutoring.encryption.*` keys, payment provider and SMS per country, console values (FX rate — **no online price can be
saved without it** —, commission, payout methods, thresholds), phone rebuild (new native packages), device and staging checks
(Runbook §19.4, the M46/M48/M49/M47d mobile notes), native Amharic review. Full list: `docs/Handover.md` §10.3.

### 4.2 Checks that need a person, a device or staging (no code expected, fix what they find)
1. **Nothing in the marketplace has been clicked through.** Walk every page at 390 and 1440 px, both themes, both languages,
   and every phone screen at 390 pt (large text, dark mode, Amharic). Extend `scripts/dev/demo/` with marketplace data (services,
   a booked lesson, a group class, a HOME class, a home request, a payout) first; it has none.
2. **Staging with a real RealtimeKit room (Runbook 19.4):** that leaving really marks the seat left at the provider; the exact
   socket host for the security policy; that group seats (learner, observer) see and hear only the host (`customParticipantId`
   equals `hostRef`, the SDK flags stop an already subscribed track, no kit element bypasses the filtered lists); no Google font.
3. **Real phones:** the room (kit polyfills next to `safeCheckoutUrl`, the merged Android manifest, the 30-second background
   timer on iOS, the refused Bluetooth permission), screenshot protection of the address, the venue and the payout sheet on a
   real Android device (the capture lock before the `Modal`), the lesson payment hand-off.
4. **Amharic:** every marketplace text (server bundle, web and phone catalogs, permission texts) is a first draft (U-09).

### 4.3 Small code follow-ups (ask the owner before starting; the owner delegates product choices but approves starting)
Listed in part C, row U-62 of `docs/Implementation_Plan.md`: real payment-fee data (replace the `tutoring.processing_cost_bps`
estimate) and later a provider payout adapter; the shared i18n catalog per route group (payload budgets were raised twice in
`apps/web/payload-budget.json`); police-clearance expiry and renewal; HOME places reviewable and counted in "recently booked";
the tutor directory's group filter and profile for HOME classes; a console view of HOME places and a country filter on the
group-sections list; a review metric in `analytics`; the review label of a linked child (needs school grades mapped to
curriculum levels); `serviceId` on the tutor's home request; a by-id area read; removing the interim preset-name guard
(`classroom.preset_name_invalid`) now that both clients use `hostRef`; operations finding a lesson by its `LSN-` reference.
The browser walk of the marketplace is `docs/as-built/e2e-marketplace.md` (two rounds, the fixes made and its "Open items" section: read it before the next walk). Its product question about sending a class for review is answered by D67 and `docs/as-built/MK-class-review.md`.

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

D55–D66 (marketplace scope, RealtimeKit, child joins through the adult's seat, required-for-minors checks incl. police
clearance [owner confirmed], one commission 15 % [confirmed], recorded refunds/payouts, sections paid in full, whiteboard off,
FREE/PAID mode, **D64** adults-only or children-only classes and host-centred group rooms, **D65** reviews, **D66** HOME group
classes with no money). Plus, in the as-built notes: tutor paid only with ≥ 50 % presence (`tutoring.min_tutor_presence_pct`);
both absent → refund; no family cancel inside 24 h; Bluetooth permission blocked on the phone; screenshot protection while a home
address, a venue or a payout account number shows; payouts in the country's currency only; an APPROVED payout can only be
rejected as `NOT_TRANSFERRED` and PAID is always recordable; reinstated listing returns to its pre-suspension status unless an
invoice was paid meanwhile; one family counts once in a rating (distinct adults, mean of each adult's mean) and the tutor sees
reviews only when they are public; a move of a lesson never shortens the family's free cancellation and never happens once joining
opens; HOME classes and home tutorials carry no money; a venue is erased a day after the last session (two hours of reading plus
a day of backstop). The owner has not objected to any; list them again when you report.

---

## 7. Where to look

`docs/Tutor_Marketplace.md` (design), `docs/Spec_Review.md` D55–D66, `docs/as-built/M44*.md`–`M50*.md` and `MK-small-gaps.md`
(each ends with the conventions now in `CLAUDE.md`, plus its review fixes), module READMEs (`tutoring`, `tutors`, `classroom`,
`payments`, `subscriptions`), `docs/ops/Runbook.md` §19–§20 (classroom operator setup, finance: refunds, disputes, payouts),
`docs/security/Threat_Model.md` (rows T-440…T-522; the group-class rows T-487 and T-488 were T-480 and T-481 until M48's ids won),
`docs/Handover.md` §10 (owner-facing summary), `docs/Implementation_Plan.md` part B rows M44–M50, MK and part C row U-62.
