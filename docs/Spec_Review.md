# Specification Review — Education_Platform.md

*Review of the 20 November 2026 working specification, done on 24 November 2026 before the database design.*
*Companion document: [Database_Design.md](Database_Design.md). Each finding below names the resolution the database design adopts.*

Section references (§) point to `Education_Platform.md`. Severity tells you how much the finding affects the schema:

- **High**: building the spec as written would give the wrong data model or an authorization hole.
- **Medium**: contradictions or ambiguity that must be settled before that module is built.
- **Low**: naming and clarity issues.

Items marked **⚑ Decision** need your confirmation. The design already applies the default shown.

> **Scope revision, 26 November 2026 (D32–D40, end of this file).** Findings about scope that was later removed are kept as history and no longer apply: R-04, R-05, R-22, R-23 (tutor bookings and sessions), R-20 and the course parts of R-06, R-15, R-17 and R-36 (online courses), R-21 (tutor data sharing), R-35 (recordings), R-38 (course reviews), and the AI phase in R-08 and R-24.

---

## 1. High-severity findings

### R-01 Students are modeled as school-owned, but they must exist outside schools
- **Conflict:** §94 lists a `students` table, and §98 puts tenant isolation on `students.school_id`. That makes a student a row owned by one school. Elsewhere the spec contradicts this:
  - A student "finds a tutor" (§2).
  - There is one global identity with a student *profile* (§6).
  - "Independent students/parents can discover tutors" (§48).
  - Students move between classes and schools (§12).
- **Risk:** A learner who is only in the marketplace has no school to belong to. A transfer would force a duplicate student record and break global identity.
- **Resolution:** Split the concept in two.
  - `student_profiles` is global, one per user.
  - `school_students` is the per-school enrollment record. It carries `school_id`, the student number and the external SIS id.
  - Tenant isolation applies to `school_students`, not to the person.

### R-02 "School membership" is the root of the access model but has no table
- **Conflict:** §8 and §121 make SCHOOL MEMBERSHIP the first branch of the access model. §6 separates identity, role, membership, relationship and permission. But §94 only has `user_roles`, which has no scope: it can't say *which* school a user is SCHOOL_ADMIN of.
- **Resolution:**
  - `school_staff` records teacher and staff employment per school.
  - `school_students` records student enrollment per school.
  - `role_assignments` holds administrative roles with an explicit scope (platform, country, organization, school or campus).
  - Guardian access to a school is **derived** through the child (§11). There is no guardian membership row.

### R-03 It's unclear what `student_id`, `teacher_id`, `parent_id` and `tutor_id` point to
- **Conflict:** `class_teachers.teacher_id` (§10), `point_transactions.student_id` (§21), `booking.parent_id/tutor_id` (§54) and `tutor_reviews.tutor_id` alongside `reviewer_user_id` (§58) mix references to profile ids and user ids. The spec never says which is which.
- **Resolution:** Profile tables use a **shared primary key**: `student_profiles.user_id = users.id`. A `student_id`, `teacher_id`, `guardian_id` or `tutor_id` is therefore always the user's id, constrained to a user who has that profile. This removes the ambiguity and keeps one identity.

### R-04 Small-group tutoring contradicts "a confirmed booking creates a session"
- **Conflict:** §55 gives `tutoring_session.booking_id`, so one booking maps to one session. But §52 and §115 support SMALL_GROUP, and §94 already has `tutoring_participants`. A group session has several bookings: one per learner or family.
- **Resolution:** `tutoring_sessions` stands on its own and has a tutor time range. Many `tutor_bookings` reference one session, and participants are listed in `tutoring_participants`. Tutor double-booking is prevented at the session level with an exclusion constraint.

### R-05 Booking points at a payment, but payments hang off orders
- **Conflict:** §54 has `booking.payment_id`. §59 defines the flow as Customer → **Order** → Payment, and §94 has `orders`. A booking can also be paid in several attempts, and refunded.
- **Resolution:** `tutor_bookings.order_id` points to `orders` and `order_items`. `payments` belong to an order (or to a school-fee invoice). Retries and refunds attach to the payment.

### R-06 Several "mode" enums mix independent dimensions
- **Conflict:**
  - **Course enrollment modes (§41):** `PUBLIC, INVITE_ONLY, APPROVAL_REQUIRED, SCHOOL_ONLY, CLASS_ONLY, PAID, FREE` mixes three things: *who may see the course*, *how enrollment is approved* and *price*. A course can be CLASS_ONLY **and** APPROVAL_REQUIRED **and** PAID at the same time.
  - **Library access (§34):** `PUBLIC … PRIVATE, PAID` mixes audience with commercial terms and ownership.
- **Resolution:**
  - Courses get three separate fields: `audience` (PUBLIC / SCHOOL / CLASS / INVITE_ONLY), `enrollment_policy` (OPEN / APPROVAL_REQUIRED / INVITE_ONLY) and `pricing_model` (FREE / ONE_TIME).
  - Library resources get any number of `resource_access_rules` rows, and any matching rule grants access. "PRIVATE" means no rules, so only the owner has access. Paid access comes through purchase, never through the rule enum.

### R-07 Subject teachers aren't modeled, and TEACHER_ASSISTANT is defined twice
- **Conflict:**
  - §15 says a class has subjects. In Ethiopian upper-primary and secondary schools, each section (8A) is taught by several subject teachers. But §10 `class_teachers` has no subject, so a Mathematics teacher assigned to 8A would get full access to everything in 8A.
  - TEACHER_ASSISTANT appears both as a global user type (§7) and implicitly as `class_teachers.role` (§10).
- **Resolution:**
  - `class_teachers.role` is one of LEAD / CO_TEACHER / SUBJECT_TEACHER / ASSISTANT, with an optional `subject_id`.
  - TEACHER_ASSISTANT is removed as a global user type. It becomes a class-level role.
  - Authorization can narrow subject teachers by subject where that matters, such as gradebooks.

### R-08 The phase order makes later dependencies arrive too late
- **Conflict:**
  - Phase 3 (§114) ships **live** and hybrid courses, but managed video only arrives in Phase 4 (§115).
  - Phase 3 has "course pricing and payments", and Phase 4 has "parent-led booking **and payment**". But orders, payments, reconciliation and refunds are only built in Phase 5 (§116).
- **Resolution (⚑ Decision D4):**
  - Move the **video room abstraction** into Phase 3.
  - Move the **payment core** into Phase 3: orders, payments and one country provider adapter with webhooks.
  - Phase 5 keeps refund automation, commissions, tutor earnings, payouts, reconciliation tooling and school-fee billing.

### R-09 Phase 1 publishes children's media, but consent has no phase
- **Conflict:** Phase 1 (§112) includes class feed photos and videos, stories and portfolio uploads. §131 requires media-publication consent to be captured and versioned, but §131 isn't assigned to any phase.
- **Resolution:**
  - Phase 1 includes `policy_documents`, `policy_versions` and `consent_records` for **account participation** and **media publication**.
  - Posts tag students (`post_student_tags`), so the backend can block publishing media of a student whose guardian has refused media consent.
  - Recording, transcription and AI consent types are added later, in the phases where those features ship.

### R-10 PARENT and GUARDIAN are two user types, but there is one profile
- **Conflict:** §7 lists both PARENT and GUARDIAN as user types. §6 and §94 have a single "Parent/Guardian Profile" and `guardian_profiles`.
- **Resolution:** One `guardian_profiles` type. The kind of relationship (MOTHER, FATHER, GRANDPARENT, LEGAL_GUARDIAN, …) lives on `student_guardians.relationship_type`. The UI can still say "Parent".

---

## 2. Medium-severity findings

### R-11 Inconsistent membership status names
- **Conflict:** §12 uses `CURRENT / FORMER / PENDING / REMOVED` for class membership. §83 and §101 use `ACTIVE` for course enrollment.
- **Resolution:** Use one vocabulary everywhere: `PENDING / ACTIVE / FORMER / REMOVED`. Course enrollment adds REJECTED, COMPLETED, CANCELLED and EXPIRED.

### R-12 Stories are class-only in one place and school-wide in another
- **Conflict:**
  - §17: `story.class_id` with a single `media_id`.
  - §18: parent contributions to "feed **or story**" with allowed scope CLASS/SCHOOL.
  - §81: feed scopes include SCHOOL.
  - ClassDojo, the reference product, has a School Story.
- **Resolution:** Stories get a `scope_type` of CLASS or SCHOOL, with a typed FK, the same way posts do.

### R-13 The GROUP feed scope is undefined
- **Conflict:** §81 lists a `GROUP` feed scope, but no "group" entity exists apart from chat groups (§30) and in-class student groups (§126).
- **Resolution:** Leave GROUP out of feed scopes for now. Groups communicate through `conversations` of type GROUP. It can be added if a concrete need appears.

### R-14 It's unclear whether announcements are posts
- **Conflict:**
  - §112 lists "Class feed, stories, teacher posts and school announcements" together.
  - §125 gives announcements GRADE-wide and *targeted* audiences, scheduling, withdrawal, acknowledgement and delivery tracking. Feed posts have none of these.
  - §132 makes `school_communications` a separate domain.
- **Resolution:** `announcements` is its own entity, with an audience table and a resolved recipient snapshot. The app's home feed can *show* announcements next to posts, but they are stored and authorized separately.

### R-15 Assignments, assessments and quizzes overlap
- **Conflict:**
  - §24 includes Quizzes and Projects as assignment types.
  - §25 includes Assignment and Project as assessment types.
  - §94 puts `quizzes` only under COURSES, but Phase 2 (§113) needs school quizzes.
  - The AI tutor (§130) needs practice questions too.
- **Resolution:**
  - `assignments` is work that students hand in, with `assignment_submissions`. It can be scoped to a class **or** a course.
  - `assessments` is the gradable record, with `assessment_results`. An assessment may grade an assignment or a quiz, or be offline (exam, participation).
  - `quizzes`, `quiz_questions` and `quiz_attempts` form **one shared engine**, used by school assessments, course lessons and AI practice.

### R-16 Points: positive-only or not, and parent points ⚑ Decision D2
- **Conflict:**
  - §112 and §126 say "**positive** behaviour points".
  - §21 requires corrections and reversals, which are negative entries.
  - ClassDojo, the benchmark, also has "needs work" points.
  - Parents can award points (§19), but categories are school-defined (§20). The spec doesn't say whether home points count toward class totals, badges (§23) or leaderboards.
- **Resolution:**
  - `point_categories.polarity` is POSITIVE or NEEDS_WORK. NEEDS_WORK is **enabled by default** (confirmed D2), and a school can switch it off.
  - `point_transactions.context` is CLASS, SCHOOL or HOME. Home points show on the child's profile and the parent's view. They **never** count toward class or school totals, leaderboards, school badges or reports. This is a fixed rule, not a setting (confirmed D2).
  - Reversals are separate negative transactions that reference the original.

### R-17 The calendar stores data that already lives elsewhere
- **Conflict:** §63's event types include ASSIGNMENT_DEADLINE, COURSE_SESSION, TUTOR_SESSION and HOLIDAY. That data already exists in `assignments`, `course_live_sessions`, `tutoring_sessions` and `holidays` (§94). Copying it creates two sources of truth that will drift apart.
- **Resolution:** The `events` table holds only *native* events: school, class, exam, parent meeting and other. The calendar API returns a **union**: native events, plus assignment due dates, live sessions, tutoring sessions and holidays, each filtered by the user's access.

### R-18 Three overlapping safety tables
- **Conflict:** SOCIAL `reports` (§94), PLATFORM `moderation_cases` (§94) and the incident management of §131 aren't related to each other anywhere in the spec.
- **Resolution:** Arrange them as a pipeline.
  - `content_reports` holds user reports about any object.
  - Reports group into `moderation_cases`. Each case has a reviewer, a decision and an action history.
  - Serious cases escalate to `safeguarding_incidents`, which have restricted access and are visible only to safeguarding leads.

### R-19 Naming collisions and undefined tables
| Spec | Problem | Design |
|---|---|---|
| `message_attachments` (§28) vs `message_media` (§94) | Same concept, two names | `message_attachments` |
| `booking` (§54) vs `tutor_bookings` (§94) | Same concept, two names | `tutor_bookings` |
| IDENTITY `sessions` (§94) | Collides with tutoring and live sessions | `auth_sessions` |
| `badges` vs `achievements` (§94) | Difference undefined | `badges` = definitions, `student_badges` = awards |
| `attendance` vs `attendance_records` | Undefined | `attendance_sessions` (class + date + slot) and `attendance_records` (per student) |
| CLASSROOM `progress` | Undefined | Replaced by `period_grades`, `lesson_progress`, `learning_evidence` and `mastery_records` |
| `TUTOR_SESSION` (§63) vs `TUTORING` (§28) | Inconsistent naming | `TUTORING_SESSION` |
| `post_media`, `story.media_id`, `message_media`, `portfolio_attachments` | Several media link styles | One `media` table plus one link table per owner |

### R-20 Is a course in the "marketplace world" or the "learning world"?
- **Conflict:**
  - §36 and §95 put courses in the MARKETPLACE WORLD.
  - §122 introduces a third LEARNING WORLD that holds courses.
  - Phase 3 is called "Online Learning *Marketplace*".
  - §42's example, a teacher's "Grade 10 Mathematics Live **Tutoring**" course restricted to SCHOOL_ONLY or CLASS_ONLY, is neither a marketplace offer nor a tutoring service (§37).
  - §39 lets a TEACHER own a course, but §40 keeps teacher (school) and tutor (marketplace) identities separate. Who owns a course that a teacher builds for their school?
- **Resolution:**
  - Courses form a *learning* domain with an explicit `owner_type` (SCHOOL, TEACHER, TUTOR, ORGANIZATION or PLATFORM) and an `audience`.
  - A course appears in the marketplace only if its audience is PUBLIC and it is published.
  - A course with audience SCHOOL or CLASS must be owned by the SCHOOL, with the teacher as an instructor, so it stays school property when the teacher leaves.
  - "Live Tutoring" in §42 is a *live course*, not a tutoring service.

### R-21 Tutor access to learner data has no entity to grant it
- **Conflict:** §85 and §103 say a tutor gets no school data "unless an explicit permission model allows it". §128 shares more learner information "after an authorised booking and with appropriate guardian permission". No table records that permission.
- **Resolution:**
  - `tutoring_relationships` links a tutor to a learner and a guardian.
  - `data_sharing_grants` records what the guardian has shared with the tutor, by category (e.g., GRADES, ATTENDANCE, PORTFOLIO, AI_PROGRESS), with an expiry and revocation.

### R-22 Missing booking states and concepts
- **Conflict:** §54 has 6 states. But §115 and §128 require guardian approval for minors, payment before confirmation, rescheduling, trial lessons, and recurring services such as "Grade 8 Weekly Tutoring" (§50).
- **Resolution:**
  - New states: REQUESTED, PENDING_GUARDIAN_APPROVAL, PENDING_PAYMENT, CONFIRMED, DECLINED, CANCELLED, COMPLETED, NO_SHOW, REFUNDED.
  - `is_trial` flag.
  - `rescheduled_from_booking_id`.
  - `booking_series` for recurring bookings.
  - `booking_status_history`.

### R-23 Tutor availability is weekly only
- **Conflict:** §53's weekly pattern can't express holidays, time off or one-off extra slots. Nothing prevents double booking.
- **Resolution:** Add `tutor_availability_exceptions`. A Postgres exclusion constraint on the tutor's session time ranges prevents double booking.

### R-24 Machine translation is required before the AI phase ⚑ Decision D5
- **Conflict:** Message translation (§32) and announcement translation (§125) are needed alongside Phase-1 messaging and announcements. But "AI translation" is in Phase 6 (§117; that phase no longer exists, D34, and translation stays the provider decision of D5), and no table stores translations.
- **Resolution:** A provider-agnostic `content_translations` table, built in Phase 1, for user content: posts, comments, messages and announcements. It keeps the original and flags machine output. Whether a machine-translation *provider* is switched on in Phase 1 is your call. The table works either way.

### R-25 Subscriptions and school fees aren't in any phase
- **Conflict:**
  - §105 defines plans and feature limits, and §80 feature flags are used from Phase 1. But subscriptions aren't in Phases 1–6.
  - School fee invoicing (§60) is described, but §116 only says to "keep it separate". It never schedules it.
- **Resolution:**
  - Phase 1: plans and entitlements are seeded, and a plan is assigned to each school manually by a platform admin. There is no billing.
  - Phase 5: subscription billing.
  - School fee invoicing (`fee_items`, `invoices`, `invoice_lines`) is designed but scheduled as Phase 5+. It needs your confirmation as a priority.

### R-26 The notification event list is a closed enum
- **Conflict:** §93 is a fixed list, and it doesn't cover the newer domains: announcements, acknowledgement requests, portfolio review, import completion, consent requests, booking cancel/reschedule, guardian link approval. §70 already says such lists must be data, not code.
- **Resolution:** A `notification_types` table, seeded by migrations.

### R-27 Offline sync has no data support
- **Conflict:** §72 and §104 require idempotency and conflict handling, but §94 has no structure for either.
- **Resolution:**
  - `sync_operations` keeps one row per device operation, unique per `(device, client_operation_id)`.
  - `version` columns provide optimistic concurrency.
  - Offline-capable rows (attendance, points, submissions) store their `client_op_id`.

### R-28 Messaging rules for students are undefined ⚑ Decision D3
- **Conflict:**
  - §29 defines only parent↔teacher messaging.
  - §31 lets students join "approved student groups".
  - §131 restricts adult→child direct messages by default.
  - Teacher↔student and student↔student direct messages aren't decided. A user-block table (§131 "block") is also missing.
- **Resolution (confirmed: configurable at school level):**
  - Each school sets the rules through `messaging.*` settings. The keys and defaults are listed in Database_Design §4.11.
  - The defaults are:
    - Students can't start direct messages.
    - Teacher↔student messaging happens only in class or group conversations.
    - No student↔student direct messages.
  - There is one safety floor a school can't switch off (§131): when adult→student direct messages are enabled, the student's active guardians are added as observers, or the thread is visible to school admins. Every such thread is audited.
  - `user_blocks` is added.

### R-29 The guardian link has no verification or permissions
- **Conflict:** §125 and §131 require school-approved verification, multiple guardians and "permission changes", such as a parent with restricted access. §94 `student_guardians` has no columns for any of this.
- **Resolution:** `student_guardians` gets:
  - `status` and `verification_method` / `verified_by` / `verified_at`
  - permission flags (view academics, message staff, award points, book tutors, pay, give consent)
  - `is_primary`
  - `custody_restricted`

  Imported contacts produce `invitations`, never active links (§125).

### R-30 Media access control table vs access derived from the parent object
- **Conflict:** §94 lists `media_access` as an ACL. §82 and §100 say access derives from the content's scope.
- **Resolution:** No ACL table. Media is always reached **through** the object that owns it (a post, message, portfolio item, etc.), which is authorized first. The API then issues short-lived signed URLs. Two independent permission systems would drift apart.

### R-31 Young students without email or phone ⚑ Decision D6
- **Conflict:** §131 calls for "school-managed student accounts where children do not have independent contact details", but no way to sign in is defined. ClassDojo uses class QR codes and text codes.
- **Resolution:**
  - `users.account_type = MANAGED` can exist without email or phone.
  - Sign-in uses `student_login_codes`: QR or text codes that a teacher issues, each revocable and expiring.
  - Older students can get their own credentials.

### R-32 Campus has an admin role but no data
- **Conflict:** CAMPUS_ADMIN exists (§7), but nothing in §94 is tied to a campus.
- **Resolution:** Add a nullable `campus_id` to `classes`, `school_staff`, `school_students` and `role_assignments`.

### R-33 Three configuration mechanisms with no precedence rule
- **Conflict:**
  - Feature flags by platform, country, organization and school (§80).
  - Plan feature limits (§105).
  - Behavior settings (§18 parent contributions, §23 leaderboards, §124 portfolio visibility, §125 quiet hours).

  The spec never says which one wins.
- **Resolution:**
  - A feature is available only if the plan includes it **and** the most specific feature flag enables it. Flags resolve school → organization → country → platform.
  - Behavior inside an enabled feature comes from `settings`, resolved with the same precedence and checked against `setting_definitions`.

### R-34 Operational roles are missing
- **Conflict:** Moderators (§87), support (§79) and safeguarding leads (§131) all have work assigned, as do non-teaching school staff such as a registrar running imports (§125). None of them appears in §7.
- **Resolution:** Add these roles to `roles` and assign them with `role_assignments`:
  - PLATFORM_MODERATOR
  - SUPPORT_AGENT
  - SAFEGUARDING_LEAD (school or platform scope)
  - SCHOOL_STAFF, with permissions granted per role

### R-35 Recording is "optional" in one section and consent-gated in others
- **Conflict:** §46 makes recording optional with no consent check. §115, §129 and §131 require opt-in consent, a visible indicator and a way to stop.
- **Resolution:** `video_rooms.recording_enabled` can only be set after consent has been verified for every participant, using `consent_records` of type RECORDING. `video_recordings` stores `consent_verified` and `retention_until`.

---

## 3. Low-severity findings

- **R-36: Tenant column rule (§98).** "`posts.school_id`" can't hold for COURSE-scoped posts on marketplace courses. Resolution: `school_id` is nullable on scope-polymorphic tables, with a CHECK that it is set whenever the scope is school-owned.
- **R-37: Person names.** Ethiopian naming is given name + father's name + grandfather's name, with no family name. The spec covers country-neutral addresses (§68) but not names. Resolution: `given_name`, `middle_name` and `family_name`, all optional except the given name, plus a `display_name`. The UI labels them per country, the same way addresses are labeled.
- **R-38: Course reviews.** §87 lists reviews and courses as moderatable, but only tutor reviews are modeled. Resolution: course reviews are left out and noted as a future addition.
- **R-39: Media key layout (§90).** It has no paths for portfolios, submissions, verification documents or recordings. Resolution: the key layout is derived from `media.purpose`. See the design doc.

---

## 4. Spec vs repository

- **R-40: Java version ⚑ Decision D1.**
  - §97 says **Java 21**.
  - The repo targets **Java 25**: `pom.xml` `java.version=25` and commit `3c512c5` (Maven Toolchains).
  - This machine has **only JDK 21** installed, and `~/.m2/toolchains.xml` **doesn't exist**, even though the README says it is configured. **The backend won't build as-is.**
  - Spring Boot 4.2 supports both versions. Options: install JDK 25 and create the toolchains file, or change the pom to 21.
- **R-41: Package name.** §96 uses `com.platform.*`, while the repo uses `com.nemaz.school`. Resolution: keep `com.nemaz.school` and use §96 and §132 as the module names beneath it.
- **R-42: Stack items not yet installed.**
  - shadcn/ui (web), Redis, R2, FCM/APNs and Agora are all listed in §97 but not set up. That's expected at this stage.
  - Background jobs: §91 recommends a transactional outbox, while §97 says "Redis for queues". Resolution: use a Postgres outbox as the source of truth, with Redis as the delivery queue and cache only.

---

## 5. Decisions (confirmed 24 November 2026)

| # | Question | Decision |
|---|---|---|
| D1 | Java 21 (as in the spec) or Java 25 (as in the repo)? | **Java 25.** Install JDK 25 and create `~/.m2/toolchains.xml`. §97 of the spec is superseded |
| D2 | Allow "needs work" points? Do parent (home) points count? | Needs-work points **allowed** (on by default, school can switch off). Home points **never** count toward class or school totals, leaderboards or badges |
| D3 | Student messaging policy | **Configurable per school** via `messaging.*` settings. Defaults: no direct messages started by students, teacher↔student only in class or group conversations, no student↔student direct messages. The safeguarding floor always applies |
| D4 | Move the payment core and video rooms to Phase 3? | Yes (video later removed, D33; Phase 3 is now payments and school fees) |
| D5 | Machine translation provider in Phase 1? | Storage ready in Phase 1. Provider switched on when chosen |
| D6 | Young-student sign-in method | Managed accounts with teacher-issued QR or text codes |
| D7 | When is school fee invoicing needed? | Phase 5+ (**revised by D37: Phase 3**) |

### Guardians and consent (M5a), confirmed 25 November 2026

The owner delegated these to the recommendations below, benchmarked on ClassDojo (a teacher can invite parents immediately; parents see only their own child; schools approve connections; consent is requested, not assumed).

| # | Question | Decision |
|---|---|---|
| D8 | Policy texts (Proclamation 1321/2024) | The seeded texts stay **DRAFT PLACEHOLDERS**. Legal review (and a native-speaker Amharic review) is a **blocker for any pilot with real families**, tracked in the M1.5/pilot checklist. Schools may publish their own texts meanwhile |
| D9 | May teachers see that a guardian link is custody-restricted? | **No.** Restricted links are invisible to teachers (list, queue and flag); only `school.guardians.manage` sees them and the note. A restricted adult simply sees nothing |
| D10 | Paper consent on an older policy version, and scanned evidence | **Current version only** (409 `consent.version_outdated` otherwise). Scanned evidence is deferred: the column exists, add a `CONSENT_EVIDENCE` media purpose when schools ask |
| D11 | Consent request when the guardian turned notifications off | **Still sent.** A consent request is a required, school-initiated notice, not marketing |
| D12 | Invitations while the school is ONBOARDING | **Allowed** (ONBOARDING or ACTIVE; not SUSPENDED or ARCHIVED). Schools invite parents while setting up, as in ClassDojo. Links still need school approval unless auto-verification applies. Student code sign-in is unchanged (ACTIVE only) |
| D13 | Links are global: may the child's current school revoke or restrict a link another school verified? | **Yes.** The student's current school owns access to the child's data; every such change is audited |

### School operations scope (26 November 2026)

The owner asked whether the design covers timetables, fee management with online payment, exams and results, student transfer, student IDs, attendance reports and methods (QR, NFC/RFID, GPS, manual), academic assessments, report cards, transcripts, question banks, online and secure exams, lesson planning, communications, a school AI assistant and HR/payroll. A gap analysis (26 November 2026) found the items below missing or only partly designed. The owner then **excluded HR and payroll and accepted the recommended design for everything else**. The same day, after a review of what was unnecessary, the owner **simplified the plan further** (D32–D40): the tutor marketplace became a paid directory, online courses and hosted video were removed, the Student AI Tutor and Tutor Copilot were removed, the school AI assistant was deferred, attendance became manual and QR only, student transfer became a status, the timetable became manual, and fees were reshaped around periodic schedules and payment verification. Where a later decision changes an earlier one, the earlier row says so. Each decision carries the security requirement that makes it safe to build; `Database_Design.md` §4.24–§4.37 and `Education_Platform.md` §134–§135 hold the detail, and `Implementation_Plan.md` the milestones.

| # | Question | Decision |
|---|---|---|
| D14 | HR and payroll | **Out of scope.** No employee records beyond `school_staff`, no leave, payroll, tax, pension or payslips, and no hooks for them. Staff attendance (D20) stays and carries no pay data. Revisit only as a separate product decision with its own security design (salaries, tax ids and bank accounts are the most sensitive adult data in the system) |
| D15 | "School financial books" vs. §119 ("do not overbuild school ERP") | **No ledger.** The financial reporting of a school is the **collection summary, arrears and ageing, cash book, receipts register, claims log and student statements**, built on immutable payments, allocations and receipts. No double-entry accounts, journals, period closing or trial balance (revised by D37; payroll, tax, purchasing and assets stay out, D14) |
| D16 | Fee scope (D7 said Phase 5+) | A school sets up **periodic payment** (fee structures, billing cycle, schedule), guardians **pay in the app** or **claim a payment made elsewhere that the platform verifies by reference**, the bursar can record cash, and every confirmed payment gets an immutable receipt with QR verification (D37 sets the detail and moves the timing to Phase 3) |
| D17 | How do QR codes relate to the attendance roll? | They are **evidence sources**. Every method ends in `RollService`, so the lock window, class membership, school-local date and conflict rules apply to all of them; a scan only ever creates PRESENT or LATE, never ABSENT, and never overwrites a different stored mark. **Manual marking** stays the default and the fallback. Only manual and QR are supported (D38) |
| D18 | Location privacy | **Superseded by D38.** GPS check-in is not built, so no location of any check-in is requested, stored or logged |
| D19 | QR credentials | **Separate from login codes** (a login code is a password; an attendance credential is an identifier). 128 random bits, no personal data inside, stored as an HMAC, revocable, reissued on loss. The **rotating QR** (teacher shows it, student scans) is derived from the server key and a time window, accepts the current and previous window, one check-in per student per session. The documented residual risk is a student sending a photo of the code to a friend; the mitigations are the short window and the teacher's live list. A **static student QR** (teacher scans the card) can be photographed and reused; repeated scans from two scanners raise an alert. NFC and RFID are not supported (D38) |
| D20 | Staff (teacher) attendance | Its own tables, readable by the staff member and `school.staff_attendance.read/manage` only; corrections need a reason and are append-only; no leave or payroll link (D14) |
| D21 | Student ID generation and cards | Student numbers are generated per school from a format (prefix, year, zero-padded sequence, optional check digit) with a locked counter, never reused. The number is an identifier only: **never a credential and never in a URL**. The card's QR token is a separate random credential (D19; NFC is not supported, D38) |
| D22 | Student transfer | **Superseded by D39** (a status only: no request flow, consent, package or prior-school records) |
| D23 | Question banks | Owned by a school (or platform-curated, read-only), organised by subject and grade, visibility PRIVATE / SUBJECT_TEAM / SCHOOL, tagged to curriculum objectives. A quiz **copies** the questions it uses, so later edits never change an exam already taken. **No cross-school sharing** in the first version |
| D24 | Secure online exams | **No webcam, microphone, screen-recording or biometric proctoring** (children's images and audio, §131). "Secure" means a scheduled window, a server-side timer, one active attempt and device, per-student seeded shuffle, optional access code and school-network allowlist, and **integrity signals shown to the teacher as evidence, never as an automatic penalty**. Answers never reach student clients before release (a DTO-level architecture test enforces it). Camera proctoring may be reconsidered only with a data-protection impact assessment and a new consent type |
| D25 | Assessment plans, marklists, semester results | A plan per class, subject and period with weighted components adding to 100; a marklist workflow DRAFT, SUBMITTED, (APPROVED), PUBLISHED; **after publication every change is an amendment** with a reason and a second approver, and the guardian is told that a result changed. Semester results are `period_results` computed by an idempotent job from the grades, never by deltas |
| D26 | Student ranking | A school setting `grading.rank.visibility` = `NONE`, `STAFF` or `OWN`; default `NONE`, and the Ethiopia configuration defaults to `OWN` because Ethiopian report cards print a rank. `OWN` shows a student and their guardians **only their own rank and class size, never a list**; no endpoint lists students by rank for families; rank is never in a push. Ties use competition ranking |
| D27 | Report cards and transcripts | **Immutable issued documents** generated from a snapshot, with a content hash and a QR verification token (128 bits, stored as an HMAC). The public verify page answers only type, school, issue date and status, with no name, marks or rank, in constant time, rate-limited. Corrections supersede or revoke, never edit. A transcript is signed by a second person. **Records are not withheld over unpaid fees by default** (`fees.hold_records_on_arrears` is an audited opt-in) |
| D28 | Lesson plans and the Ministry of Education format | Levels ANNUAL, TERM, WEEKLY, DAILY, chained, with a review workflow (reviewer is never the author) and revisions. **The format is data** (`lesson_plan_templates.fields`), so the Ministry layout is a template row. **The owner must supply the official Ministry of Education plan formats**; until then the platform ships a generic template. Plans are staff-only and carry no student reference |
| D29 | Timetable | **Versioned**: DRAFT, PUBLISHED (immutable), SUPERSEDED, with per-date overrides for substitutions. Clash-freedom is enforced by **unique indexes in the database** (class, teacher, room per weekday and period), so every hand edit is bound. Published timetables are a calendar source (R-17). Per-period attendance rolls come from timetable entries. **No automatic generator** (D40) |
| D30 | Payments, cash and receipts | The client never marks a payment paid: a payment succeeds only after a **verified signature, a provider status query, and an amount/currency/reference match**, once per event id. Cheques, deposit slips and larger cash amounts need a **second person**, and a second person signs off every cash session; a one-person school may switch this to a **single-person mode** that is flagged in the audit (D37). Records are **corrected by reversal, never edited**. Receipts are gapless per school and year, immutable, and verified by QR (D27 rules, plus amount) |
| D31 | School AI assistant | **Deferred (D34).** The design (tools that run as the signed-in user, no copy of children's records, read-only, off by default) is kept in `Database_Design.md` §4.37 and `Education_Platform.md` §134.9, with no milestone scheduled |
| D32 | Tutor marketplace | **Replaced by a tutor directory.** Tutors list themselves (subjects, levels, languages, area, weekly availability, rate, verified badge); families find a tutor and **message** them through the platform. **Removed:** services, bookings, sessions, payments for lessons, reviews and ratings, commissions, payouts, refunds, matching, recurring series, session notes, trials, and any access of a tutor to school data (`tutoring_relationships`, `data_sharing_grants`). Lessons are arranged and paid outside the platform, which says so everywhere. Reviews can be revisited with real demand because nothing proves a lesson happened |
| D33 | Online courses and recorded content | **Removed.** No courses, lessons, enrollments, live sessions, hosted video, recordings or transcripts, and no Agora. Class learning material is the digital library (M19) and assignments (M17); a student's progress is their assignments, assessments and portfolio. The quiz engine stays for school assessments |
| D34 | Student AI Tutor, Tutor Copilot, school AI assistant | **Student AI Tutor and Tutor Copilot removed**, together with the AI platform built for them (M32). **The school AI assistant is deferred, and on hold by the owner since 16 December 2026 (D72)**: nothing is scheduled and its AI platform would have to be designed when it is wanted. The AI-related consent types in the built schema stay unused |
| D35 | How do tutors pay to be listed? | A **listing subscription** (the `TUTOR_PRO` plan and `TUTOR` subscriptions that already exist), billed through the payment core with `platform_invoices`; a trial may be configured. A tutor is visible only while **verified, LISTED and subscribed** (a 7-day grace after a missed payment, then hidden, data kept). **Paying buys a listing, not rank**: results are ordered by relevance and recent activity, with the factors shown, and there is no paid placement. The platform takes no part in lesson payments and no commission |
| D36 | Who may contact a tutor, and how? | Only a **verified adult** (`users.adult_confirmed_at`: a phone verified by OTP and a date of birth showing 18 or over, or a guardian link a school verified) may start a conversation (`TUTOR_INQUIRY`), asking for a child ("Parent") or for themself ("Learner"); no school link is needed, so families outside platform schools can use it; **students under 18 never contact a tutor, directly or from their own account** (confirmed by the owner, 26 November 2026; Messaging_Rules R4.5 stays; adult status needs a verified phone and a date of birth showing 18 or over, `users.adult_confirmed_at`) and a tutor can never start a conversation. Student accounts have no directory (R4.6). The tutor sees "Parent" or "Learner" and the child's **age band and subject only**. Reports go to the platform moderation queue (normal reason codes); a platform moderator reads a tutor conversation only through a reported case. Limits: 5 new inquiries a day per user, one live inquiry per tutor and user, 30 new people a week per tutor, text only, no attachments in a first message. Either side can block and report; a case can suspend a listing at once. Search and profiles never expose phone, e-mail or an exact address. Messaging_Rules gets rule R14 for this |
| D37 | Fee payment: the owner's requirement | (1) A school sets up **periodic payment** (monthly, termly, yearly or once) and the platform issues invoices on the schedule; (2) guardians **pay in the app** through a payment provider; or (3) pay elsewhere and **submit the transaction reference**, which the platform **verifies through a verification API: Veritas (https://veritas.et), chosen by the owner on 26 November 2026; the build waits for the owner's API key, D73** (a third-party service that looks up Ethiopian bank and wallet receipts; it is in Beta and publishes no SLA or privacy terms, see open items; check.et is a possible second adapter). A verified claim needs the receiver account to match the school's account, the currency, a sane date, an unused reference and a verified amount; anything doubtful, or any field the service does not return, goes to a person. Only the reference and the second identifier a method needs (an account suffix, or a phone number for CBE Birr) leave the platform. Cash recording and receipts stay; the **ledger is dropped** (D15); second approval is **configurable** with a single-person mode for small schools. **Fees move to Phase 3** because nothing remains in Phase 5 to wait for |
| D38 | Attendance methods | **Manual marking and QR only** (rotating QR the student scans, static QR the teacher scans). **No NFC, RFID, GPS, kiosks, gate readers or location of any kind.** Staff attendance uses the same two QR methods. Supersedes D18; narrows D17 and D19 |
| D39 | Student transfer | **A status only.** A school administrator marks a student TRANSFERRED with a date (no destination is recorded); class memberships end, login codes, credentials and cards are revoked, guardians and teachers see "Transferred", and an administrator can undo it. No request flow, no consent type, no records package, no `prior_school_records`. A transcript (own results only) can be issued on request. Supersedes D22 |
| D40 | Timetable | **Manual builder with database-enforced clash rules and a weekly-period coverage check; the automatic generator is deferred** until a school with many classes asks. **Superseded on 16 December 2026 (D71): the owner asked for the generator if it is easy to implement and run, and it is built (M38).** The annual academic plan stays |
| D41 | May students sign in with a class code on the web? | **Yes (owner, 27 November 2026).** The web gets the same student sign-in as the phone: the teacher-issued QR code (scanned with the device camera) or the text code, with the same rules (school ACTIVE, codes revocable and expiring, every failure looks like a wrong code, rate limits), so the student screens of the web (portfolio, feed, attendance history) are reachable by managed students too. Tokens stay in httpOnly cookies through a dedicated Route Handler (the BFF refuses token-issuing endpoints) |
| D42 | Country configuration, no country hard-coding | The platform is multi-country (spec §65, §107: a new country is data, not a codebase), so **no code names a country**. There is **no single global "active country"**: several countries run at once. The country that applies is resolved by `tenancy.CountryResolver` in this order: **the school's country, the user's home country (`users.home_country_code`), the organization's country, the platform default country**. The last serves flows before any school or user is known (phone sign-in, one-time codes, invitation accept, `GET /meta`); a phone number with a `+` prefix always uses its own country. **The platform default country is a platform-scope setting in the database** (`platform.default_country`, seeded `ET`), which must name an **ENABLED** country: changing it to anything else is refused, and the application **refuses to start** when it is missing or not enabled (no literal fallback in code). Zones (the school's own `schools.timezone`, else the country's default), phone calling codes and parsing, calendars, languages, currency, address and name formats, payment methods, and which policy and safety text applies all come from the `countries` tables. **What stays code:** the calendar conversion algorithms and the `DateSystem` enum (a country *offers* a calendar through `country_calendars`; an import in the Ethiopian calendar is refused with 422 `import.date_system_not_available` for a school whose country does not), UI message bundles (files, detected by `SupportedLocales`), and provider adapters (SMS, payments), which the database enables per country. **Consent and safety text is never borrowed:** a school or adult whose country has no policy document gets 404 `policy.country_not_available` (a decision on another country's text is refused), and an emergency text is asked for per country and answers 404 `safety.emergency_info_not_found` when the country has none, because this is children's consent and a child's helpline. **A country is enabled only with its own published TERMS and PRIVACY** (owner, 27 November 2026: those two are enough for now; the account-participation and media-publication texts are not required, and without a media text a country's schools simply cannot show children's photos): a database trigger refuses the change of `countries.status` to ENABLED without them (`V16_01`), and the application refuses to start when an enabled country lacks them (`consent.CountryPoliciesCheck`, which covers a country inserted already enabled by a seed). A guard test (`NoCountryHardcodingTest`) fails the build on the literals `"ET"`, `"Africa/Addis_Ababa"`, `"ETB"`, `"+251"` and on literal language lists with `"am"` in Java. Fee payment methods become a `payment_methods` table (Database_Design §4.36) instead of a fixed list of Ethiopian banks and wallets |
| D43 | What is the brand colour? | **Purple (the `grape` palette) as the primary colour, as in the owner's design pictures (`web-feed-design.jpeg`, `monile-feed-design.jpeg`), 1 December 2026.** It is one block in `packages/design-tokens/src/tokens.ts` (`primary`, `ring`, light and dark) that both the web and the phone read, so changing it is one edit and `npm run codegen`. Success and the points bubbles stay green, the secondary accent stays sunshine yellow. The tokens are still provisional until the designer of M0.5 replaces them; the mark and the landing-page mock-ups are original (no mascot, no photos, no ClassDojo characters or copy) |
| D44 | Where do the release-gate measures (spec §133) live? | **First party, in our own Postgres, as daily per-school aggregates computed on the server (owner delegated the choice; 1 December 2026).** No third-party analytics service, no client SDK, no event stream from the apps and no tracking of individuals: that adds no processor to the privacy notice and the data processing agreements (M15 step 4), costs nothing, and means a child's activity never leaves the platform. The table `analytics_daily` holds a day, a school, a metric name, an optional dimension **code** (a role, an import type, a sync operation type: a closed upper-case vocabulary enforced by a CHECK, never an id) and a count and sum; **there is no user, student, child, guardian, name, note, free text, device or address column, and a schema test fails the build if one appears**. A nightly job computes every figure from the platform's own tables with aggregate SQL (people are counted inside the database and never reach the application) and overwrites the newest eight school-local days, so it is idempotent without an event ledger (an event key would itself be a record about one action) and late data (reads, offline operations) is corrected. Weekly figures are ISO weeks over the school-local dates; rows are kept 25 months. Read by platform administrators (`platform.analytics.read`, all schools or one) and by a school's administrators for their own school (`school.settings.manage`). Supersedes the M14 step 3 wording "choose the store (self-hosted or EU-region product analytics)" and the "events carry an event name, a school id, a role and counts" design: nothing is emitted by clients. Consent coverage (spec §133 Safety) is **not** a metric yet: the most-restrictive-wins consent rule lives in `consent.ConsentService` and would be duplicated in SQL; add it by asking that service for counts, not by re-implementing the rule |
| D45 | May Phase 2 and later be built before the pilot evaluation, and in parallel? | **Yes, as parallel tracks, shipped off (owner, 1 December 2026).** Milestones that do not depend on each other (curriculum and assignments, timetable and student numbers, fee structures, tutor onboarding and directory, the library) are built **at the same time**, each track by its own agent in its own worktree (`Implementation_Plan.md` B2a), without waiting for step 10 of B2. Everything built ahead **ships switched off**: its own feature flag, entitlement and permissions, default off, no menu item, notification or behaviour for a school that has not been given it, so the pilot schools see what they see today. §112 (prove regular use before building more) still decides what is **switched on** for real schools and in which order; it no longer decides what may be **built**. Money paths (M22, M31b, M31c) and tutor inquiries (M27) still wait for their owner decisions (payment provider, Veritas terms, listing price and legal view) and use the most capable model. At most four tracks run at once (review and CI capacity); merges are one migration-carrying PR at a time because migration versions follow merge order (CI refuses a version not above `main`'s highest) |
| D46 | Who receives the money paid in the app? | **The platform's merchant account collects, and each school is paid out (owner, 3 December 2026).** **Built on 16 and 17 December 2026 (`docs/as-built/D46.md`, #291): a payout is a recorded bank transfer, made outside the system by platform finance, and every payout needs two people (D68).** Before any real money moves (still open, owner and counsel): confirm that the provider's merchant terms and the law allow the platform to collect on behalf of schools (a licence may be needed), or whether the provider offers split settlement to school sub-accounts |
| D47 | What happens to a family's credit on a school's fees? | **Both (owner, 3 December 2026):** it can pay later invoices, and it can be returned to the family. A return is made outside the system (mobile banking or a bank) and recorded. Built (M31b-credit) |
| D48 | May one person record and confirm cash? | **Yes, as a school setting (owner, 3 December 2026).** Built: `fees.single_person_mode`, default off, every use flagged |
| D49 | Is a withdrawn student's approved school-wide portfolio work still shown? | **Hidden by default, configurable per school (owner, 3 December 2026: "do the recommended").** |
| D50 | Is rank printed on the transcript when a school hides ranks on screen? | **Yes (owner, 3 December 2026).** |
| D51 | Is a police clearance mandatory for tutors? | **Configurable per country by a platform administrator (owner, 3 December 2026).** Optional as seeded |
| D52 | Which lesson-plan format does M39 use? | **A generic sample, held as data, until an official format is available (owner, 3 December 2026).** It is not presented as official |
| D53 | Web first or phone first? | **Phone first for families (owner, 7 December 2026).** Most families have a phone and no computer, so every feature a parent or a student needs must also work in the phone app and is tested there first; administrators and staff work that needs a large screen stay on the website. Order: fees, paying and receipts, then report cards and transcripts, then exams, then portfolio and library (`Implementation_Plan.md` B2b) |
| D54 | May the tutor directory be public, and how is it paid for? | **Yes, a public directory of tutors is acceptable, and the full directory including contacting a tutor is built (M27) (owner, 10 December 2026).** Every price, fee, trial length, grace period, reminder and limit is a value in the database that a platform administrator edits (never a constant in code). Contact stays safeguarded: only verified adults (for themself or for a child) may write to a tutor, students under 18 do not (D36), the tutor sees only a role label, an age band and a subject, and the directory and each switch ship off until the owner and counsel approve the notice and terms texts (placeholders until then) |
| D55 | Does the tutor directory become a marketplace? | **Yes (owner, 10 December 2026; `Tutor_Marketplace.md`).** D32 is reversed in part: individual lessons (online and at home), group classes, payment for online lessons through the platform, one commission, tutor wallet and payouts, recorded refunds and (later) reviews from completed paid bookings are built. Kept: the directory and its visibility rule (D35, D54), contact rules (D36: verified adults only, no child contacts a tutor), no tutor access to school data, paying buys a listing and never rank. Ships off; counsel and tax items in `Tutor_Marketplace.md` section 13 before real money |
| D56 | Live online lessons | **Cloudflare RealtimeKit, for marketplace lessons only (owner, 10 December 2026).** D33 is narrowed, not reversed: no courses, hosted video or recordings; the platform never starts a recording. Rooms and tokens only from the backend, tokens expire at the lesson's end, signed webhooks, provider costs recorded and never charged to tutors |
| D57 | How does a child take part? | **Through the booking adult's account and device** (the seat shows the child's first name). No marketplace account for a child, no messages between a tutor and a child; the adult may watch as an observer. A child is a *learner* of the adult: one linked through a school (read live, not copied) or added with a first name, birth month and year and a grade only |
| D58 | Extra checks for tutors who teach children | A platform administrator marks verification requirements **required for minors** per country (extends D51). **Confirmed (owner, 10 December 2026): a police clearance for anyone teaching children online or at home** |
| D59 | Commission and price floor | **One rate for every online lesson** (`tutoring.commission_bps`, 15 % confirmed by the owner on 10 December 2026, copied onto each booking when paid; free cancellation until 24 h before, earnings held 3 days), on the amount kept after refunds, credited at completion and released after a hold. Home tutorials carry none. An online price below the floor computed from the provider's configurable cost rates, the safety factor, the exchange rate and the minimum paying learners is refused |
| D60 | Refunds and payouts | **Recorded, not automatic:** refunds are approved by platform finance and returned outside the system with a reference (D30, D47 pattern); payouts are recorded transfers with a second approval above a configurable amount. Provider refund and payout APIs come later |
| D61 | How is a group class paid? | **A section (one weekly time) has a fixed number of sessions and is paid in full at enrolment**, price per session shown with the total. No automatic charging. Seats are held while paying and a database lock keeps capacity |
| D62 | Hosted whiteboard | **Off by default.** The provider keeps boards indefinitely, cannot delete them and lets everyone edit. If switched on, users are told before joining. An own whiteboard is a later milestone |
| D63 | Directory pricing mode and periods | `tutor_listing.mode` FREE or PAID (country wins over platform), and a six-month period (`HALF_YEARLY`) beside monthly and yearly. Trial once per tutor, grace and manual renewal stay as built (M27b) |
| D64 | Who shares a group class, and what they see of each other | **A group class is either adults-only or children-only (owner, 11 December 2026, through the coordinator; M47).** Its age groups are required: exactly ADULT, or children's groups only, never mixed (validated and a database CHECK; copied onto each weekly time when it is published). **Group rooms are host-centred:** learners and observers see and hear only the host, with no participant list, no names of the other participants, and no chat, polls, files or plugins (provider presets `classroom.presets.group_learner_video`, `group_learner_audio`, `group_observer`; a missing one refuses the join). The owner may loosen this later by a setting. Class images show nobody but the tutor (the listing review refuses anything else) |
| D65 | Reviews and ratings of tutors (M50) | **Reviews exist, from the adult who paid for a completed lesson or class, once, moderated and reportable; a rating never affects the order of the directory (decided by the coordinator on the owner's behalf, 12 December 2026).** (1) Only the booking adult (a verified adult, never the tutor, never a child account) of a `COMPLETED` lesson, or of a `COMPLETED` group enrolment in which at least one session they paid for was held, may write one; once per booking or enrolment (a withdrawn review still uses the place); inside `tutoring.review_window_days` (30) of the completion; the author edits once (not after the tutor replied) and withdraws at any time (the words and the reply go; a review a moderation case holds cannot be withdrawn). A cancelled or refunded enrolment is not reviewable. (2) The author is labelled **only** "Parent" or "Learner" with the learner's grade (or age band) and the subject, a snapshot taken at writing: never a name. (3) The tutor sees the same labels and gives **one** public reply (plain text, 1,000 characters, not editable). (4) A tutor's rating, their reviews and "recently booked N" are shown **only while `tutoring.reviews_enabled` is on in the country and from a minimum**: `tutoring.reviews_min_count` (default 3, floor 3) **different adults** with published reviews, and `tutoring.recently_booked_min` (default 5, floor 3) different families with a completed lesson or class in the last 90 days; below it nothing is shown (no zero, no note). **One family counts once** (decided by the coordinator after the independent review): the shown count is the number of different adults and the average is the mean of each adult's own mean; "recently booked" counts families, not bookings; a group class whose every held session was refunded is not reviewable and not counted. **The tutor sees a review (and is told) only when it is public**; reviews written earlier appear together with one generic notice. A review a moderation case holds cannot be edited or withdrawn. A school's own free-text grade name is never copied into a review (a linked child shows the age band only; a child the adult added shows the curriculum level). (5) **Order: rating never affects it.** The directory order stays relevance, the week of the last change and a daily rotation (the factors list is unchanged); tested. (6) `TUTOR_REVIEW` is a platform-queue report target (the tutor, and any verified adult who can read it); the author is the case's subject; HIDE and REMOVE hide the review from every read, the average, the count and the minimum at once and never destroy it. (7) Switch `tutoring.reviews_enabled` needs `platform.tutoring.manage`; ships off |
| D66 | HOME group classes: what is shared, what is paid | **A group class at a physical place carries no money at all (decided for the owner, M47d, to confirm).** No payable, no commission, no wallet entry, no refund, no classroom: the families pay the tutor directly. The price is OPTIONAL and informative (shown as "about X per session, paid directly to the tutor", or "arranged with the tutor" when none): no floor applies and nothing collects it. A family **requests a place** (one child, one request per child and weekly time); the tutor accepts or declines; only an accepted place is a seat, counted under the weekly time's lock (the same minimum, deadline and FULL rules as online times; a time below its minimum at the deadline is cancelled, nothing to refund). The class carries a **public area** (an administrative area one of the tutor's HOME services covers; never an address); the **venue** (where the tutor teaches) is given per weekly time, **sealed** like M48's address, read on demand only by the tutor and the adults of accepted places while the time lives, audited, never cached, erased when the time ends (hourly backstop). The rules of D64 (adults-only or children-only) and the tutor's checks for minors apply as for online classes; a tutor who loses standing ends the time and the families are told. **A HOME place is not reviewable (M50) and does not count in "recently booked" for now (follow-up).** The classes search shows HOME classes only when asked for explicitly |
| D67 | A group class is reviewed on its own, not with the tutor's listing | **A group class (its words and its image) is reviewed apart from the tutor's listing (decided by the coordinator for the owner, 12 December 2026, after the browser walk showed that sending one new class sent the tutor's whole listing back to review and hid the tutor from every family meanwhile).** (1) A new class (submitted) or a changed one (its title, description or image changed while it waited, was published or was returned) is `PENDING_REVIEW` and is **hidden from the group-class search, the tutor's profile and new enrolments until a reviewer approves that class**; the tutor's listing stays LISTED and visible. (2) Weekly times already open or running continue, with their families and their money; only a new weekly time needs the class approved again. (3) A reviewer (`platform.tutors.review`, as for listings) sees every waiting class in its own queue with the title, the description and the new and the last approved picture, and approves it or **returns it to its draft with a reason code** (`INCOMPLETE`, `UNREADABLE`, `NOT_ACCEPTED`, `IMAGE_NOT_ACCEPTED`, `OTHER`; no free-text note); the decision names the revision read, so a class changed meanwhile is never approved unseen; **a reviewer never reviews their own class**; an approval also needs the tutor verified and not suspended. (4) The tutor gets one generic notice per decision and reads the state and the reason code on the class. (5) The listing review keeps only the profile's own words, photo and service texts. **Reviewer guidance is unchanged:** a class picture shows nobody but the tutor, never an identifiable child. (6) **Accepted by the coordinator:** families already enrolled in a class may read its current (pending) title in their own enrolment views; only the picture is held back to the last approved one |
| D68 | Who approves a payout to a school? | **Two people for every payout, whatever the amount (owner, 16 December 2026; built in the D46 PR).** One person prepares the payout; it then needs two approvals. The first (CREATED to UNDER_REVIEW) may be given by any finance person, the creator included; the second (UNDER_REVIEW to APPROVED) by somebody who is **neither the creator nor the first approver** (409 `settlement.payout_second_person`), so at least two different people always decide. The rule is enforced in `SchoolPayouts` and again in the database (the status trigger has no CREATED to APPROVED path; CHECKs require both approvals and that `second_approved_by` differs from `approved_by` and `created_by`). There is **no amount threshold** any more (the setting `settlements.payout_second_approval_minor` and the column `second_approval_required` were removed). Stricter than M49: whoever registered a school's payout account can neither verify it, read its number nor create, approve, pay, reject or fail a payout to it. Recording that the money was sent (PAID) needs no further approval. The caveat of D46 (merchant terms or split settlement, a possible licence) is unchanged and still open. Open question 6 of `D46.md` (may the creator give the first approval?) is closed by this rule |
| D69 | Do guardians hear about an exam before it starts? | **Yes: a reminder the day before (owner, 16 December 2026; M42 follow-ups 2).** Notification type `EXAM_GUARDIAN_REMINDER` goes to the guardians of the class's active students (ACTIVE link, not custody-restricted, allows academics and notifications) **24 hours before the opening time** (decided by the implementer: one rule everywhere, quiet hours already hold a night push), once per guardian, exam and opening time; a reschedule re-arms it and takes the old one back, a cancelled or already opened exam is never reminded. The text names the exam's title and the opening time in the class's zone and "Your child sits it online.", never a child's name. Students keep their own five notices. Open: whether guardians should also be told of a cancellation (U-68) |
| D70 | How do schools pay the platform for their plan? | **Yearly, priced by the size of the school, with size discounts stored as data (owner, 16 December 2026; M31).** School plans are billed per year only. The price comes from the number of ACTIVE students counted when the invoice is issued and is frozen on the invoice with its whole breakdown. A platform administrator chooses per plan and country how the price is built: `FLAT`, `BAND` (a band holding the count gives a yearly amount and a discount) or `PER_STUDENT` (a yearly amount per student, tiers with a discount each, graduated so that one more student never lowers the price). The **tiers and their discounts are rows in the database** (`plan_price_tiers`, immutable once saved), not constants; a per-school percentage discount is a row too (reason code, a day range, revoked and never edited). **Defaults confirmed as built (owner, 17 December 2026, `docs/as-built/M31.md`):** a 90-day free trial; a 30-day grace after a missed payment (the school keeps its plan), then the free plan with no data deleted (no read-only mode); reminders 30, 7 and 1 days before the end and 7 and 1 days before the grace ends; an invoice is valid 30 days; the count is the ACTIVE students when the invoice is issued (kept on the invoice); per-student tiers are graduated; only holders of `school.plan.manage` (administrators) pay. Still open: proration and mid-year plan changes, tax lines and invoice wording (counsel). No prices are seeded, so no school is billed until a platform administrator enters them. Ships off (`school_billing.enabled`) |
| D71 | Timetable generator (supersedes D40) | **Un-deferred and built (owner, 16 December 2026: "if it is easy to implement and run").** M38 runs inside the existing backend (plain Java, no new dependency or service), fills a DRAFT timetable version from the requirements, bell schedule, rooms and teachers' unavailable periods, keeps the lessons a school locked, lists what it could not place and why, and leaves publishing to the existing flow. Ships off (feature `timetable` plus the setting `timetable.generator.enabled`). The manual builder stays |
| D72 | School AI assistant (M43) | **On hold (owner, 16 December 2026).** Nothing is scheduled, designed or built; D34 (deferred) stands and its preconditions in the plan (an AI platform, the legal position on sending children's records to a model provider, the `AI_PROCESSING` consent type in use, injection and disclosure tests) still apply before anyone starts |
| D73 | Veritas verification (M31c) | **Waiting for the owner's Veritas API key (owner, 16 December 2026); not built.** D37 stands (Veritas chosen, check.et as a possible second adapter). The key is needed for step 0 of M31c (read the terms and privacy policy, choose a plan, record each method's real answer in a contract test), so nothing of M31c starts before it is supplied. Open item 2 below (terms, privacy, plan, who pays) stays open |
| D74 | Payment reconciliation without the providers' files (M29) | **Start without the providers' settlement report files; add a plug-in point for them later (owner, 16 December 2026).** M29 is built without a parser: `payments.domain.SettlementReportParser` is the point where one parser per provider is added once the owner supplies sample files of Chapa and ArifPay, with the upload endpoint, the matching pass and (open) who may upload and whether a second person confirms. A reversal is recorded by one platform finance person for now (a second person is open question 1 of `M29.md`) |
| D75 | Printable certificates of earned badges, configurable per school with the school's own art | **Printable certificates of earned badges, configurable per school with the school's own art (owner, 23 December 2026).** *C1:* a certificate is for one earned, not revoked badge of one student (every badge type; a school that wants a certificate at a points total makes a `POINTS_TOTAL` badge; HOME points never earn one, D2); it is recognition, not a credential: no serial number, no verification, nothing stored, the browser prints (no server PDF). *C2:* feature `certificates` ships off (entitled on every plan that has points); the setting `engagement.certificates.families_enabled` is **default false, the school opts in (owner, 23 December 2026)**: only then may the student and their guardians open and print their own certificates, the school's staff (points readers, the student's teachers) always may while the feature is on. *C4:* a school has up to 50 templates, a closed vocabulary (five designs, six palettes from the theme, A4 or Letter, landscape or portrait, short plain texts per content language, up to two signature blocks, the badges that use it, one active default) and the built-in design prints when nothing is configured. *C5:* the school uploads its own art (media purpose `CERTIFICATE_ART`: background, emblem, scanned signature; at most 100 images, also served as a LARGE rendition for print), managed only by `school.points.manage` holders; signature images are visible to whoever may print a certificate that carries them (accepted, with a warning in the editor); only badge managers edit templates (accepted). Rule book: `docs/Certificate_Rules.md`; as built: `docs/as-built/Certificates.md` |

**Open items for the owner**
1. The official **Ministry of Education lesson-plan and report-card formats** (D28, D27), and whether the Ethiopian grading bands and promotion rules are national or per school.
2. **Veritas: the owner's API key (D73), and its terms before M31c starts (D37).** The owner chose Veritas (https://veritas.et). Its public pages (read 26 November 2026) show a Beta product with a hosted API on a third-party domain, a changelog that mentions a fallback proxy, **no SLA, terms of service, privacy policy, data-retention statement or bank-affiliation statement**, no documented response fields, and no statement about calling Telebirr from outside Ethiopia. Before M31c: read or request its terms and privacy policy (what it stores about a payer's name and amount), ask for an SLA or at least a status commitment, choose a plan and price (Pro is 199 ETB a month for 2,000 lookups) and who pays (the plan assumes the platform holds one key and caps each school), and run the M31c spike with a real key to record each method's actual response. check.et (https://check.et, free, similar API) is the fallback candidate for a second adapter.
3. The Ethiopian payment providers are **Chapa and ArifPay** (owner, 2 December 2026; built in M22b). Open: ArifPay's currency field (the owner confirms against a sandbox), and the settlement terms of D46.
4. The **price and trial** of the tutor listing plan: set per country by a platform administrator in the console (D54); nothing is seeded, so no tutor is listed until a price and trial exist. Whether the directory may be browsed without an account is still open (the design says authenticated adults only).
5. The **legal position** on a public directory of tutors who teach children, and the terms that say the platform does not run or guarantee lessons.

**Confirmations (owner, 26 November 2026, second round).** (1) Use **Veritas** (https://veritas.et) for payment verification (D37). (2) **Students under 18 do not chat with tutors** (D36). (3) The judgment calls of the previous round stand: **no ledger**, cash recording and receipts kept, second approval **configurable** with a single-person mode (D15, D30, D37). (4) **Online courses stay removed**: class material is the digital library plus assignments (D33).

**Confirmations (owner, 27 November 2026, after the consistency review).** (1) **Attendance is manual and QR only**; NFC, RFID and GPS are not needed (D38). (2) The fixes of the consistency review are accepted, including that **any verified adult** may contact a tutor, for a child or for themself, without a school link (D36), the two finance roles `SCHOOL_BURSAR` and `SCHOOL_FINANCE_MANAGER` (D30), and in-app fee digests with counts only (D37).
