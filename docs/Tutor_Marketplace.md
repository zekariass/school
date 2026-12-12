# Tutor marketplace: requirement, design and plan

Status: **approved for building, shipped off** (owner request of 10 December 2026; decisions D55 to D63 in `Spec_Review.md`).
This document turns the owner's "Tutor Marketplace – Functional and Technical Requirements" into a requirement that fits the
platform as built. Where this document and the owner's text differ, the reason is given in section 1. Where it is silent,
`CLAUDE.md`, `Spec_Review.md` and the module READMEs apply.

UI benchmark: ClassDojo Tutor (screenshots in `images/`, owner, 10 December 2026). We copy the **structure** of its pages
(two discovery tabs, filters on the left, a booking panel on the right, weekly time options with seats left, a child
picker before paying). We copy none of its brand, colours, illustrations, mascot, badge names ("Super Tutor") or copy.

---

## 1. What changed against the owner's text, and why

| # | Owner's text | Here | Why |
|---|---|---|---|
| 1 | New tables `TutorDirectorySettings`, `DirectorySubscriptionPlan`, `TutorSubscription`, `SubscriptionPayment`, `PlatformCommissionSettings`, `InfrastructureCostSettings` | **Reused:** platform settings (`R__20_definitions.sql`, floors and ceilings, platform or country scope), `subscription_plans` + `plan_prices` (M27b), `subscriptions` runs, `platform_invoices`, the payment core | The listing subscription, trial, grace, reminders, manual renewal, idempotent settlement and console pricing already exist (M27b, #232/#234). Building them again would fork the money paths |
| 2 | Monthly, six-month and annual plans | Add the billing period `HALF_YEARLY` to `plan_prices` and `platform_invoices`; MONTHLY and YEARLY exist | One enum value, not a new plan model |
| 3 | FREE / PAID directory mode | Setting `tutor_listing.mode` (`FREE`, `PAID`; default `PAID`), country scope wins over platform. In FREE the visibility predicate does not ask for a run | `TutorDirectoryAccess.VISIBLE` stays the one definition |
| 4 | Commission "global" | Setting `tutoring.commission_bps` (basis points, platform scope; a country value may override it later). **The rate is copied onto each booking when it is paid** | A later change of rate never alters a paid booking, and reports can explain every amount |
| 5 | Refunds "reusing the existing refund infrastructure" | There is none: the payment core has **no refunds** (D30). A refund is a **recorded return** approved by a platform finance person (money sent back through the provider's dashboard or a bank), as for fee credit (D47). Automatic provider refunds are a later adapter feature | Honest about what exists. Refunds still change the booking, the wallet and the commission correctly |
| 6 | Group class "price per student", paid per class | A group class is offered in **sections** (one weekly time option each, as in the benchmark) with a **fixed number of sessions**; a family pays for the **whole section at enrolment** (price per session × sessions, shown both ways) | No automatic charging (owner's rule for Ethiopia) and no unpaid seats. A weekly pay-as-you-go model would need recurring collection |
| 7 | "My Children" | A **learner** of a booking adult: either a child the adult is already linked to through a school (`guardians`, read through `GuardianAccess`, no copy) or a child the adult adds (first name, birth month and year, school grade: nothing else), or the adult themself ("Learner", D36) | Avoids duplicate child records and never creates a `student_profiles` row (that would make the child a school student) |
| 8 | Child joins the classroom | The child joins **from the booking adult's account and device** (the seat carries the child's first name). There is no child account in the marketplace and no tutor-to-child messaging (D36 stays). A parent may opt in to **watch** the lesson as an observer | Keeps D36 and the messaging rules; matches how families with one phone work |
| 9 | Whiteboard: hosted Cloudflare plugin | **Off by default** (`classroom.whiteboard_enabled`, platform scope). When a platform administrator turns it on, families and tutors are told before joining that the board is stored by the provider indefinitely and cannot be cleared. An own whiteboard is a later milestone if owners want teacher-only editing | Provider facts (section 7.4): one board per meeting kept indefinitely, no delete API, everyone can edit. Children's work should not be kept by a third party without end |
| 10 | Reviews and ratings "when available" | Reviews are possible now: only the adult who paid for a **completed** lesson or section may leave one, once per booking, moderated and reportable (M50). Until then cards show **no** rating at all. "Recently booked" counts come only from completed bookings | D32 removed reviews because nothing proved a lesson took place; paid, completed bookings now do (built in M50: `docs/as-built/M50.md`, D65; a rating never affects the order) |
| 11 | Tutor "verification status" | The existing VERIFIED badge only. Teaching children online or at home needs the requirements a platform administrator marks as **required for minors** per country (D51 extended: e.g. a police clearance) | No invented badges; safeguarding before money |
| 12 | Token lifetime unspecified | Classroom tokens expire at the **end of the lesson plus 15 minutes** (the provider's default is 100 days) and are issued only inside the join window | Least privilege |
| 13 | Home tutorial address | The family's address goes to **one tutor, only after they accept**, is never in a list, log, event or notification, and is erased 30 days after the lesson (setting) | Spec §131, D36 |
| 14 | Payout providers | Payouts are made by a platform finance person (bank or wallet transfer outside the system) and **recorded**; a second person approves above a configurable amount. Automatic payout APIs are later | Same model as fee cash (D30, D48); no provider payout API is wired |
| 15 | Seven-step individual booking | Same steps, plus a **slot hold** (default 15 minutes, setting) while the family pays; the database refuses overlapping holds and lessons of a tutor | Double booking is prevented by a constraint, not by a check in code |

---

## 2. What exists and is reused

| Need | Already built | Change |
|---|---|---|
| Tutor account, eligibility, verification, documents | `tutors` (M25): `TutorAccess`, `TutorVerificationService`, `verification_requirements` per country | Flag `required_for_minors` on requirements (D58) |
| Profile, subjects, languages, qualifications, areas, weekly availability | `tutor_profiles`, `tutor_subjects` (curriculum link), `tutor_languages`, `tutor_qualifications`, `tutor_locations`, `tutor_availability` (M25, M26) | Kept. Profile delivery flags become a summary computed from services (section 4.1) |
| Directory search, profile read, anti-scraping limits, photo rule, ordering without paid rank | `TutorDirectoryService`, `TutorDirectoryAccess.VISIBLE` | New filters (type, mode, price, duration, day, area, grade) and fields (services, starting price, group classes) |
| Listing review, content revision | `ListingRevision`, `TutorReviewService` | Service descriptions join the reviewed text; a group class's words and image are reviewed on their own (D67), never through the listing |
| Listing subscription, trial, grace, reminders, manual renewal, invoices, console prices | `subscriptions`, `billing`, `TutorListingSubscriptionService`, `TutorListingMaintenance`, console (#234) | `HALF_YEARLY`, FREE/PAID mode, administrator extend/suspend with a reason |
| Payment through Chapa / ArifPay, verified once, webhooks, poller | `payments` core (M22a/b) | Two new payables: `TUTORING_BOOKING`, `GROUP_ENROLMENT` |
| Contacting a tutor (verified adult, role label, age band) | M27a inquiry conversations (`messaging`, Messaging_Rules R14) | "Message tutor" opens the same inquiry. Lesson chat after booking is the same conversation, unchanged rules |
| Reporting a tutor, suspension by a case | `TUTOR_PROFILE` target, `suspendForCase` | New targets `TUTORING_LESSON`, `TUTORING_GROUP_SESSION` (M46b, M47b) and `TUTOR_REVIEW` (M50) |
| Notifications, push, quiet hours | `notifications` | New types (section 9) |
| Platform settings with floors | `tenancy` settings, `SettingChangeGuard` | New definitions (section 8) |
| First-party analytics | `analytics` (D44) | Marketplace metrics (section 10) |
| Platform console frame | `components/console`, `SECTIONS` | Marketplace section |

Not reused on purpose: school calendar, attendance and points. Lessons are not school data; a school never sees a family's
tutoring and a tutor never sees school data (D32 rule that stays).

---

## 3. Who may do what

| Person | May |
|---|---|
| Verified adult (D36: `users.adult_confirmed_at`) | Browse, save tutors, add learners, book, enrol, pay, cancel within policy, join as the learner's seat, review after completion, report |
| Child | Nothing on their own: no marketplace account, no directory, no messages. Joins a lesson only through the adult's seat |
| School student account | No directory (R4.6), no booking, no join (a family uses the adult's account) |
| Tutor (VERIFIED, listing approved, minors requirements met for child learners) | Manage services, availability, group classes; accept or decline home requests; see a learner's **first name, age band and grade** of their own bookings only; join and host their own lessons; see their wallet; request payouts |
| Tutor not yet verified, suspended or lapsed | Edit drafts only; no new bookings. **Bookings already paid stay** (the family's money and the lesson are honoured, or refunded if the platform suspends the tutor) |
| Platform finance (`platform.tutoring.finance`) | Refunds, payouts, commission and cost reports, manual payment verification |
| Platform tutoring operations (`platform.tutoring.manage`) | Bookings, classes, cancellations and reschedules with a reason, subscription extend/suspend with a reason |
| Platform administrator | Settings (commission, mode, plans, trial, grace, holds, windows, cost rates) |
| School roles | Nothing in the marketplace |

All checks are server side, each endpoint gets a case in `AuthorizationMatrixTest`, and a resource the caller may not see is 404.

---

## 4. Domain model

All amounts are `bigint` minor units with a `currency_code`; all instants `timestamptz`; time zones explicit (the tutor's
availability zone; the family sees their own zone and the lesson's).

### 4.1 Services (module `tutors`)

- `tutor_services`: one row per **teaching type × delivery mode** the tutor offers individually:
  `teaching_type` (`INDIVIDUAL` only here; group offers are group classes), `delivery_mode` (`ONLINE`, `HOME`),
  `media_format` (`VIDEO`, `AUDIO`, online only), `description` (reviewed text), `status` (`ACTIVE`, `PAUSED`), subjects (a
  subset of `tutor_subjects`), levels (curriculum levels via the subject link) and age groups, `min_notice_hours`,
  `booking_horizon_days`, `buffer_minutes`; HOME adds service areas (subset of `tutor_locations`) and `travel_note`.
- `tutor_service_prices`: `(service_id, duration_minutes, price_minor, currency_code)`, durations from a setting list
  (default 30, 45, 60, 90). The online price must be at least the **price floor** (section 6.2).
- `tutor_availability_exceptions`: dates or ranges off, in the tutor's zone.
- The profile's `teaches_online`, `teaches_in_person`, `rate_from_*` stay as columns and are **recomputed** from active
  services and published group classes in the same transaction (existing readers keep working). The migration creates no
  service from old data: a tutor who listed before keeps their card and is asked to set up services (a banner) before
  anything is bookable.

### 4.2 Learners (module `tutoring`)

- `tutoring_learners`: owned by one adult (`owner_user_id`). `kind` = `SELF` (the adult), `LINKED` (`student_id` of a child the
  adult holds an ACTIVE, not custody-restricted guardian link to, checked live through `GuardianAccess` on every use; name and
  grade read from `people`, not copied) or `OWN` (`first_name` ≤ 40, `birth_year_month`, `grade_level_id` optional).
  Never a surname, photo, school, phone or document. Deleting a learner with future bookings is refused; with past ones it is
  anonymised. Export and erasure through a `PersonalDataHook`.
- A tutor sees a learner only through their own booking or enrolment, as first name, age band and grade.

### 4.3 Individual lessons (module `tutoring`)

- `tutoring_bookings`: `learner_id`, `booked_by`, `tutor_id`, `service_id`, `delivery_mode`, `media_format`,
  `starts_at`, `ends_at`, `time_zone`, price snapshot (`price_minor`, `currency_code`, `duration_minutes`),
  `commission_bps` (copied when paid), `status`, `hold_expires_at`, `payment_id`, cancellation fields (who, reason code,
  when), `version`.
- Exclusion constraint (`btree_gist`): no two rows of one tutor whose `tstzrange(starts_at - buffer, ends_at + buffer)`
  overlap while `status in ('HELD', 'AWAITING_PAYMENT', 'CONFIRMED', 'IN_PROGRESS')`; the same for the learner. Group
  sessions of the tutor take part in the same check (a shared `tutor_time_blocks` table both write).
- HOME bookings: `tutoring_home_requests` (preferred times, requirements text, the address **only after acceptance**, sealed
  like incident text, erased after the retention period), states in section 5.

### 4.4 Group classes (module `tutoring`)

- `tutoring_group_classes`: title, description (reviewed text), subject, levels/age range, `delivery_mode`, `media_format`,
  `price_per_session_minor`, currency, `session_minutes`, `min_learners`, `max_learners`, `status`, image (media purpose
  `GROUP_CLASS`, reviewed like the listing photo).
- `tutoring_group_sections`: one weekly time option (day, start time, zone), `first_session_on`, `session_count`,
  `enrolment_deadline`, `status`; the benchmark's "1 place left" is `max_learners - seats_taken`.
- `tutoring_group_sessions`: the occurrences (instants), each with its own meeting (online).
- `tutoring_group_enrolments`: `section_id`, `learner_id`, `booked_by`, `status` (`HELD`, `CONFIRMED`, `CANCELLED`,
  `REFUNDED`), amount snapshot, `commission_bps`, `hold_expires_at`, `payment_id`. Seats are taken under a lock of the section
  row: `HELD + CONFIRMED < max_learners` or 409 `tutoring.section_full`. One enrolment per learner and section.
- Parents of one class never see each other, other children or anyone's payment.

### 4.5 Classroom (module `classroom`)

- Port `VideoRoomProvider` (create room, add participant, revoke, end, session report) with `REALTIMEKIT` (deployed) and
  `SIMULATED` (local, test) adapters, chosen by setting; credentials only from the secrets store by name.
- `classroom_rooms` (one per booking or group session: provider meeting id, status), `classroom_seats` (one per person
  and room: role `HOST`, `LEARNER`, `OBSERVER`; opaque `seat_id` sent as `custom_participant_id`; provider participant id;
  `token_expires_at`; never the token), `classroom_presence` (append-only join and leave per provider peer, from verified
  webhooks), `classroom_usage` (per seat: minutes by media type, estimated cost, reconciled flag).
- `classroom_webhook_events` (once per `rtk-uuid`).

### 4.6 Money (module `tutoring`)

- `tutor_wallet_entries` (**append-only**, trigger): `EARNING_PENDING` (net of commission, when a lesson is completed),
  `EARNING_RELEASED` (after the hold), `COMMISSION` (the platform's share, for reporting), `REVERSAL` (a refund after
  release), `PAYOUT` (negative), `PAYOUT_RETURNED`. Balances are sums, never a stored column; a `tutor_wallet_balances`
  projection may be added for speed, recomputed from the ledger like `point_balances`.
- `tutor_payout_accounts` (bank or wallet, holder name, account number **masked in every answer**, verified by finance),
  `tutor_payout_requests` (states in section 5).
- `tutoring_refunds` (a booking or enrolment, amount, reason code, requested by, approved by, recorded return reference).
- Payment processing costs: `tutoring_payment_costs` (per payment, fee as reported or estimated from a setting), for reports.

---

## 5. States (enforced in services and by CHECK constraints; a forbidden move is 409)

- **Directory visibility** (computed, shown to the tutor): `DRAFT` → `PENDING_REVIEW` → `VISIBLE` → `GRACE` → `HIDDEN_UNPAID`;
  `REJECTED`; `SUSPENDED`. Mapped from `listing_status`, `verification_status` and the run (or FREE mode).
- **Individual online booking**: `HELD` (slot held, checkout open) → `CONFIRMED` (payment verified) → `IN_PROGRESS` (first
  join) → `COMPLETED` (section 6.4) ; `HELD` → `EXPIRED` (hold ran out, no money); `CONFIRMED` → `CANCELLED` (by family or
  tutor within policy) → `REFUNDED`; `COMPLETED` → `DISPUTED` (within the dispute window) → `COMPLETED` or `REFUNDED`.
- **Home request**: `REQUESTED` → `ACCEPTED` | `DECLINED` | `PROPOSED` (another time; family accepts → `ACCEPTED`) →
  `COMPLETED` | `CANCELLED`. No money, no commission.
- **Group class**: `DRAFT` → `PENDING_REVIEW` → `PUBLISHED`; per section `OPEN` → `MIN_REACHED` → `FULL` → `RUNNING` →
  `COMPLETED`; `OPEN` past the deadline below the minimum → `CANCELLED` (all confirmed enrolments refunded, families and tutor
  told) unless the tutor moved the deadline once before it passed.
- **Listing run** (exists): `TRIALING`, `ACTIVE`, `PAST_DUE` (grace), `EXPIRED`, `CANCELLED`; administrator `SUSPENDED` added.
- **Payment** (exists): `PENDING`, `SUCCEEDED`, `FAILED`, `CANCELLED`; refunds are recorded on the booking, not the payment.
- **Payout**: `REQUESTED` → `UNDER_REVIEW` → `APPROVED` → `PAID` ; `REJECTED`; `FAILED` (money came back: `PAYOUT_RETURNED`); `WITHDRAWN` (the tutor takes their own request back, only while it is still `REQUESTED`; no ledger effect).

---

## 6. Money rules

### 6.1 Commission

- One rate for all online lessons and group sessions, individual or group, audio or video: `tutoring.commission_bps`,
  switch `tutoring.commission_enabled`. Home tutorials never carry commission and never pass through the platform.
- Computed per paid booking or enrolment on the amount actually kept after refunds and discounts:
  `commission = round_half_up(kept_minor × bps / 10000)`, `tutor_net = kept_minor − commission`.
- Credited when the lesson is **completed** (per session for group sections: the section's amount is split evenly over its
  sessions, the remainder on the last), pending for `tutoring.earnings_hold_days` (dispute window), then available.
- Never charged on cancelled, refunded or failed lessons. Provider (Cloudflare) costs are **never** deducted from a tutor.

### 6.2 Price floor (protects the platform on cheap online lessons)

```
cost_estimate     = rate_per_minute(media) × minutes × (paying_learners + 1) × safety_factor × exchange_rate
minimum_price     = cost_estimate / (commission_bps / 10000 × paying_learners)        (per learner, per session)
paying_learners   = 1 for an individual lesson; min_learners (at least 1) for a group class
```

Settings: `classroom.cost.video_per_minute_micro_usd` (seeded 2000 = $0.002), `classroom.cost.audio_per_minute_micro_usd`
(seeded 500 = $0.0005), `classroom.cost.included_minutes_*` (10,000 each, used only in reports), `classroom.cost.safety_factor_pct`
(150), `classroom.cost.currency` (USD), and the exchange rate per country currency (`classroom.cost.fx.<currency>`, set by the
platform administrator; no rate is ever a constant). A price below the floor is refused with 422 `tutoring.price_below_floor`
and the floor in the answer. If commission is off the floor is not applied (the platform has chosen to carry the cost).

Worked example (illustrative rates): video $0.002/min, 30 minutes, one learner, safety 150 %, commission 15 %:
cost = 0.002 × 30 × 2 × 1.5 = $0.18; minimum price = 0.18 / 0.15 = $1.20 per lesson, converted with the configured rate.

### 6.3 Settlement, refunds, disputes

- Family cancels ≥ `tutoring.cancel_free_hours` (24) before: full refund. Later: no refund (the tutor is paid) unless the
  tutor agrees. Tutor cancels any time: full refund and a count on the tutor's record (ops sees it). Platform cancels
  (suspension): full refund.
- No-show: learner absent (no presence) → completed, tutor paid; tutor absent → refunded automatically; both present
  → completed. Presence comes only from verified provider webhooks (and the provider's session report).
- A family may dispute a completed lesson within the hold; ops decides (`COMPLETED` or `REFUNDED`); a refund after release
  writes `REVERSAL` (a negative available balance blocks payouts until earned back).
- Refund money is returned outside the system by finance and recorded with its reference.

### 6.4 Completion

A lesson is `COMPLETED` when it ended (meeting ended or the end time plus 15 minutes passed) and the presence rules above
decided; a job (`tutoring.lesson-settlement`, ShedLock, returns `Integer`) settles completed lessons and releases holds, once
per lesson (unique ledger key per lesson and entry type).

### 6.5 Payouts

Available balance ≥ `tutoring.payout_min_minor`; one open request at a time; amount ≤ available (checked under a lock of the
tutor's wallet row); the payout account must be verified; above `tutoring.payout_second_approval_minor` a second finance
person approves (D30 pattern). Marking PAID needs the transfer reference.

### 6.6 Legal gate (before any real money)

The platform's merchant account would collect money **on behalf of tutors** (as for schools, D46). Counsel and the provider
must confirm this is allowed (a payment licence or split settlement may be needed), and an accountant must settle the tax
treatment of commission and payouts. Until then `tutoring.payments_enabled` stays off: online booking works end to end only
with the simulated provider.

---

## 7. Online classroom (Cloudflare RealtimeKit)

### 7.1 Facts from the provider's documentation (read 10 December 2026)

Base `https://api.cloudflare.com/client/v4/accounts/{account}/realtime/kit/{app}/`, bearer API token (backend only). Add a
participant: `POST meetings/{id}/participants` with `custom_participant_id`, `preset_name`, `name`, optional `picture` and
`token.not_before|expires_on`; answers `id` and `token` (a JWT, default life 100 days). Revoke: `DELETE .../participants/{p}/token`;
end: `POST meetings/{id}/active-session/kick-all`; disable: `PATCH meetings/{id}` `{"status":"INACTIVE"}`. Sessions report:
`GET sessions/{session}/participants/{participant}` (`joined_at`, `left_at`, `duration`). Webhooks: `meeting.started|ended`,
`meeting.participantJoined|Left`, signed with header `rtk-signature` (RSA-SHA256, PKCS#1 v1.5, over the raw body; public key
from `https://api.realtime.cloudflare.com/.well-known/webhooks.json`), deduplicated by `rtk-uuid`, retried on 5xx. Presets set
the meeting type (Video or Audio, which sets the price) and permissions. Pricing: 10,000 free minutes a month each for
audio/video and audio-only, then $0.002 and $0.0005 per participant-minute, billed from join to leave to the second, muted
participants billed, no-shows not billed. Retention: meeting and participant records indefinitely, chat 7 days unless
persisted, recordings 7 days, whiteboard indefinitely with no delete. `custom_participant_id` must not carry personal data.
SDKs: `@cloudflare/realtimekit-react(-ui)` (web), `@cloudflare/realtimekit-react-native(-ui)` (phone, needs a development build).

### 7.2 Rules

1. Rooms and seats are created by the backend only, **lazily** at the first join (no meeting for a lesson nobody joins).
2. `POST /tutoring/lessons/{id}/join` (and `/group-sessions/{id}/join`): the caller must be the tutor (HOST) or the booking adult
   (LEARNER seat, named with the learner's first name; OBSERVER when they chose to watch); booking `CONFIRMED`/`IN_PROGRESS`;
   now within the join window (`classroom.join_opens_minutes` before, 10, until the end). Rate limited, fails closed.
   Answers the token with `Cache-Control: no-store`; the token is never stored, logged or put in an event.
3. Presets (created by an operator, named in settings): `tutor_host_video|audio`, `learner_video|audio`, `observer`.
   Learner presets: no private chat, no kicking, no screen-share by default, no recording permission. Recording is **never
   started** by the platform and `record_on_start` is never sent. Chat is not persisted.
4. `custom_participant_id` = the seat's random id; `name` = the tutor's display name or the learner's first name; no picture.
5. Cancelling, suspending or refunding revokes seats and kicks the room.
6. Webhooks: public endpoint, size limit, rate limit, signature checked before parsing, key cached and refreshed on a failed
   check, once per `rtk-uuid`, presence rows only for known seats; unknown meetings are ignored with 200.
7. Usage is recorded per seat from presence and reconciled nightly with the sessions report; monthly report compares
   estimated cost, reconciled cost and commission per country.
8. The family is told before the first online lesson that audio and video pass through a third-party provider (a
   `TUTORING_FAMILY_NOTICE` policy document per country, DRAFT until counsel approves, accepted once per version).

### 7.3 Whiteboard

Off by default. When on: registered per platform with the plugin URL and the token in the URL fragment; a notice in the
classroom says the board is stored by the provider and cannot be deleted; never on by default for learner presets.

---

## 8. Settings (all in `R__20_definitions.sql` with floors and ceilings; platform scope, country scope where it makes sense)

`tutoring.enabled` (off), `tutoring.payments_enabled` (off), `tutoring.home_enabled` (off), `tutoring.group_classes_enabled`
(off), `tutoring.commission_enabled`, `tutoring.commission_bps` (1500; 0 to 5000), `tutoring.hold_minutes` (15; 5 to 60),
`tutoring.cancel_free_hours` (24), `tutoring.earnings_hold_days` (3; 1 to 30), `tutoring.payout_min_minor`,
`tutoring.payout_second_approval_minor`, `tutoring.durations` (30, 45, 60, 90), `tutoring.home_address_retention_days` (30),
`tutoring.reviews_enabled` (off), `tutor_listing.mode` (`PAID`), `classroom.provider` (`SIMULATED` locally), `classroom.join_opens_minutes`
(10), `classroom.whiteboard_enabled` (off), `classroom.presets.*`, `classroom.cost.*` (section 6.2). Who may change: platform
administrators (`platform.settings.manage`); money settings also need `platform.tutoring.finance` (a `SettingChangeGuard`).

## 9. Notifications (generic texts: never a child's name, a price, an address or lesson text in a push)

Families: booking held/confirmed/declined, payment failed, enrolment confirmed, schedule changed, class approaching, lesson
reminder (24 h and 15 min), tutor cancelled, refund recorded, home request answered. Tutors: new home request, new booking, new
enrolment, class near its minimum, class full, cancellation, earnings released, payout update, listing reminders (exist), trial
ending (exists), grace started (exists), listing hidden (exists), renewal confirmed.

## 10. Reports (console, platform finance and ops)

Counts and sums by date range, country, teaching type and delivery mode: tutors registered, visible listings, trials, paid
runs, expired and suspended; online bookings, group sections and enrolments, home requests; family payments, commission,
tutor earnings (pending, available), payouts (paid, pending), refunds; audio and video minutes, estimated and reconciled
provider cost, payment processing cost, and contribution = commission − provider cost − processing cost. Daily aggregates go
through the `analytics` module (no person-level rows); money totals are read from the ledgers.

## 11. Pages

Families (phone first, D53; the web gets the same pages):

| Page | Structure (benchmark) | Notes |
|---|---|---|
| **Tutors home** | Two tabs at the top: *Find a tutor* · *Group classes*; then *My lessons* and *Saved* | Inside the existing signed-in shell (`AppHeader`); a family pill "Tutors" |
| **Find a tutor** | Filters on the left (grade, subject, online/home, individual/group, price, lesson length, day and time, area for home), results on the right: photo, name, VERIFIED badge, subjects and grade, availability summary, starting price, experience; buttons *Choose tutor* and *Message tutor*; heart to save | No ratings until reviews exist; result count "20+" style only (no total, anti-scraping) |
| **Tutor profile** | Left: header (photo, name, badge, experience, Share, Save), About, services (one block per enabled service with mode, length, price), Subjects and grades (expandable per level), Education and certifications (titles only, no documents), Location (area only), Reviews (later). Right, sticky: **booking panel** (service and length, a week strip of days, time slots in the family's zone with the zone shown, Continue, Message tutor, "From X per lesson") | Unavailable services show no panel |
| **Group classes** | Search, subject chips, filters on the left, cards: image, title, price per session, length, grades, tutor (photo, name, badge), next weekly times | Only sections accepting enrolment are offered |
| **Class detail** | Left: title, price, image, description, tutor card with Message, "About this class" (length and weekly rhythm, grades, small group up to N), expectations. Right: **Select a weekly time** (each section: day, time, next class date, places left, *Enrol*), "See more times" | |
| **Confirm** | Child picker (*Add a child* when none, grade check), schedule summary (first session, number of sessions), total, Next → pay | Same page for an individual lesson |
| **My lessons** | Upcoming and past lessons and classes, Join (from 10 minutes before), cancel within policy, receipts, refunds, dispute | |
| **Classroom** | Provider UI kit inside our frame; leave, report | |
| **My children** | Learners: linked children (read only) and added ones | |

Tutors (web first, phone for the daily part): **Services** (four switches: individual online, individual home, group online, group
home, then each service's prices, lengths, subjects, areas), **Availability** (weekly pattern exists, plus time off), **Group
classes** (create, sections, roster of first names, attendance, status), **Requests** (home), **Lessons** (calendar, join),
**Wallet** (balances, history, payout accounts, request payout), **Listing** (exists: subscription, invoices, preview state).

Console: **Marketplace** section with Settings (commission, directory mode and plans, trial, grace, classroom cost rates),
Subscriptions (filter by state, history, extend or suspend with a reason), Bookings and classes (cancel, reschedule, refund),
Payouts, Reports.

---

## 12. Milestones

| # | Milestone | Scope | Model | Depends on |
|---|---|---|---|---|
| **M44** | Services, learners and discovery (backend) | `tutor_services`, prices, exceptions, profile summary recompute, learners (`tutoring` module), saved tutors, directory filters and richer profile/cards, bookable-slot computation (read only), `HALF_YEARLY` and FREE/PAID mode, `required_for_minors`, settings | Sonnet high, **Opus review** (children's data) | — |
| **M45** | Classroom core (backend) | `classroom` module, `VideoRoomProvider`, RealtimeKit and simulated adapters, webhooks with RSA verification, rooms, seats, presence, usage, cost settings and estimate, join endpoint behind a test-only owner | **Opus** (third party with children's audio and video, secrets) | — (parallel with M44) |
| **M46** | Individual online lessons | Holds with the exclusion constraint, `TUTORING_BOOKING` payable, confirmation, join, completion, cancellation, refunds (recorded), commission snapshot, wallet ledger, settlement job, notifications | **Opus** (money) | M44, M45 |
| **M47** | Group classes | Classes, sections, sessions, enrolment with seat locks, `GROUP_ENROLMENT` payable, minimum and deadline job, cancellation with refunds, group join, per-session settlement | **Opus** (money, concurrency) | M46 |
| **M48** | Home tutorials | Requests, propose/accept/decline, sealed address with retention, no money | Sonnet high, Opus review | M44 |
| **M49** | Wallet, payouts, finance console and reports | Payout accounts and requests with second approval, refunds console, subscription administration, marketplace settings console, reports, analytics metrics | **Opus** (money) | M46 |
| **M50** | Reviews | Verified reviews after completed bookings, moderation target, ratings on cards | Sonnet high | M46 |
| **M44w/p … M50w/p** | Screens | Web and phone for each milestone in the page structure of section 11, families on the phone first | Sonnet high, Opus privacy review | each backend |

Lanes (at most two at a time): lane 1 M44 then M46 then M47 then M49; lane 2 M45, then M44 screens, then M48, then the rest
of the screens. Ports and databases: API 8380/8381, web 3380/3381, Metro 8143/8144, `school_mk*`, Redis databases 14 and 15.
Everything ships off; the demo seed gets marketplace data in the last step.

## 13. Owner and counsel items (none blocks building; all block switching on)

1. Counsel: collecting lesson money on behalf of tutors (licence or split settlement), tutor payout terms, tax treatment of
   commission and payouts, refund policy text, the family notice for the video provider (`TUTORING_FAMILY_NOTICE`).
2. ✅ **Confirmed (owner, 10 December 2026: "defaults are fine"):** commission 15 %, free cancellation until 24 h before, earnings hold 3 days; the payout minimum is set by finance in the console.
3. Owner: whether the hosted whiteboard may be switched on at all for children (recommended: no until an own board exists).
4. ✅ **Confirmed (owner, 10 December 2026):** a police clearance is required for minors (any tutor who teaches children online
   or at home), set per country by a platform administrator.
5. Operator: a Cloudflare account, a RealtimeKit app, the presets of section 7.2, the webhook registration, and the API token
   in the secrets store (Runbook section to be written in M45).
