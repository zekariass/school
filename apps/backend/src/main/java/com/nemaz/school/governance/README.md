# Data governance (`governance` module, M21a)

Retention policies, legal holds and data-subject requests (export and erasure) for children's data (spec §131, Database_Design
§4.18, docs/Safeguarding_Rules.md S6). This file is the rule book of the module and the checklist for every other module. When
a rule here is silent, choose the most restrictive option (keep the data, refuse the request, ask a human) and write the choice
down here with its test.

## Switched off until the legal review

| Setting | Scopes | Default | While off |
|---|---|---|---|
| `governance.retention.enabled` | PLATFORM, COUNTRY | `false` | every retention purge of this module family does nothing (the jobs run and return 0) |
| `governance.requests.enabled` | PLATFORM | `false` | filing a request and downloading an export answer 409 `governance.requests_disabled`; the processing job does nothing |
| `governance.requests.reauth_minutes` | PLATFORM | 15 | identity check: the caller's sign-in must be at most this old |
| `governance.export.available_days` | PLATFORM | 7 | how long a READY export can be downloaded |
| `governance.export.max_downloads` | PLATFORM | 5 | downloads of one export |

Policies and holds can be prepared while both switches are off. Switching retention on for a country (or the platform) is the
moment counsel has confirmed the periods (U-10, U-59); set `legallyReviewed` on each confirmed policy at the same time.

The older moderation and safeguarding purges (`moderation.purge-cases`, `safeguarding.purge-incidents`) keep running as before
(their own settings, their own periods) and now also skip anything under a governance legal hold.

## Retention

- **Policies are data** (`retention_policies`): one row per data category and scope. A school's own policy wins, then its
  country's, then the platform's. There is **no period in code and no country literal** (D42): a category without any policy is
  never purged. Policies are set by the platform (`PUT /platform/data-governance/retention-policies`); a school reads its
  effective policies only.
- **Categories are registered by the owning module** through a `RetentionPurge` bean (`categories()`: code and action). The API
  refuses an unknown category and an action the purge does not perform.
- **Seeded platform defaults (placeholders, `legally_reviewed = false`)**: `NOTIFICATIONS` 365 days DELETE, `PORTFOLIO_DELETED_ITEMS`
  365 days DELETE, `GUARDIAN_INVITATIONS` 365 days ANONYMIZE, `DATA_SUBJECT_REQUESTS` 1095 days DELETE. They are deliberately long:
  nothing is lost before the review.
- **Each module purges its own data in its own job**: `@Scheduled` + `@SchedulerLock(name = "<module>.retention")`, returns
  `Integer`, calls `purgeExpired()`. Today: `notifications.retention`, `portfolio.retention`, `guardians.retention`,
  `governance.retention`.
- **Every purge transaction first calls `LegalHolds.inForce()`** (a shared advisory lock that placing a hold takes exclusively)
  and skips every row of a held person or school. `MediaService.discard` never discards media under `media.legal_hold`.
- **Append-only tables** are purged only through the transaction-local escape hatch, and only by the classes listed in
  `AppendOnlyTablesTest`. M21a added `portfolio_approvals` to the hatch and `PortfolioRetention` to the list.
- **Moderation evidence holds (U-27)**: an owner's row keeps `moderation_case_id` while the case exists; the moderation purge
  removes the case when its retention ends; the owner's retention job then asks `moderation.EvidenceCases.stillHeld` and releases
  the hold (clears the column and finishes a delete the hold postponed). Built for portfolio items; feed, messaging and
  announcements follow in M21b.

## Legal holds

- **Targets**: a person (`USER`) or a school (`SCHOOL`). A hold stops every retention purge and every erasure of the target's data,
  and holds every data-subject request about the person (or about a person one of whose schools is held).
- **Who**: the platform (`platform.data_governance.manage`) on anybody or any school, and lifts any hold; a school
  (`school.data_governance.manage`) on itself or on a person who holds a record in it (current or former staff or student, a
  guardian it verified; anybody else is 404 `governance.subject_not_found`), and lifts only its own holds.
- **The note** (optional, plain text, at most 500 characters) lives only in `legal_holds`: never in an audit row, an event, a log
  or a notification. Audit rows carry the target, the reason code and the scope.
- **Other modules' holds**: a held moderation case or safeguarding incident of the person (`moderation.LegalHold`, exposed as a
  `LegalHoldSource`) holds a data-subject request exactly like a governance hold (Safeguarding_Rules S6.3).
- Lifting a hold does not resume held requests: the platform resumes each one (`RESUME`), so a human looks at it.

## Data-subject requests

**Who files.** A signed-in person for themself, or a guardian for their child. A school-managed child account (account type
MANAGED) cannot file a request itself (403 `governance.managed_account`): its guardian (or, later, the school) does. A guardian acts
for a child only with an **ACTIVE link that is not custody-restricted and allows consent decisions** (`GuardianAccess.can(...,
GIVE_CONSENT)`); pending, revoked, rejected and restricted links, other guardians, teachers and administrators get the same 404 as
for an unknown person. The right to act is checked again at every download.

**Identity.** The caller's sign-in (the first session of the token's family, not the last refresh) must be at most
`governance.requests.reauth_minutes` old (403 `governance.reauthentication_required`): a borrowed, already unlocked phone is not
enough. Recorded as `verification_method = RECENT_SIGN_IN`.

**Export.** READY at once, without a school's approval: it is the person's own data, which they or their guardian can already
see. It is **assembled at each download and never stored**, downloadable for `available_days` and at most `max_downloads` times,
every download audited. The archive is JSON: one section per module with a hook, plus `notYetIncluded` (the pending modules).

**Erasure.** Needs the approval of **every school that holds a school record of the person** (`SchoolRecordHolders`: staff or
student membership in any status, a guardian link the school verified), or of the platform when none does. One refusal (with a
reason code) refuses the request. When all approved, `governance.process-requests` runs the hooks, each in its own transaction, in
`order()` (identity last), after reading the holds under the shared lock: a hold found then turns the request HELD before anything
more is erased. A failed hook is FAILED and retried on the next run (hooks are idempotent).

**What is kept on an erasure (standing rules).**

| Kept | Why | Reason code |
|---|---|---|
| Safeguarding incidents and notes, and a custody restriction on a guardian link | the school must keep knowing who may not see a child; kept for the incident retention period | `SAFEGUARDING_RECORD` |
| Reported content held by a moderation case (text, tags, comments, files) | evidence until the case's retention ends (U-27); the item is taken out of every read at once | `MODERATION_EVIDENCE` |
| Consent decisions | proof that the platform acted lawfully (append-only); purged later by a counsel-approved policy | `LEGAL_RECORD` |
| The data-subject request records themselves | the record that the request was handled; `DATA_SUBJECT_REQUESTS` retention | `LEGAL_RECORD` |
| Anything of a person or school under a legal hold | the hold | `LEGAL_HOLD` (and the request waits HELD) |
| The account row of a person who holds an ACTIVE administrative role | never remove the last administrator; revoke the roles first | `ACTIVE_ROLE` |
| Data of modules without a hook yet (pending list) | not supported until M21b; the operator finishes by hand (Runbook 13) | outcome `NOT_SUPPORTED` |

The account row itself is never deleted (every module refers to it): it is anonymized (no name, contact detail, birth date,
gender, preference or avatar; `—` in the two required name columns), DEACTIVATED and marked `deleted_at`; all sessions end at once.

The request ends **COMPLETED** when everything was erased or kept by a standing rule, and **PARTIALLY_COMPLETED** when a module
cannot erase yet or something was kept for a hold or an active role.

**What each reader sees.** The requester and the schools see a public status: `IN_REVIEW` (waiting for approval *or held*: a
hold is never named), `IN_PROGRESS`, `READY`, `COMPLETED`, `REFUSED`, `CANCELLED`, `EXPIRED`, plus the list of modules that cannot
export or erase yet. Only the platform sees the stored status (HELD included), the approvals and the per-module outcomes with
their reason codes; no counts are kept (a count of kept items would reveal a case or a hold).

**Audit.** `governance.request.create|cancel|decide|resume|held|complete`, `governance.export.download`,
`governance.legal_hold.place|release`, `governance.retention_policy.set|delete`: ids, codes, counts, never content, never a note.

## Checklist for a module that holds personal data

Every module built after M21a does this in its own milestone and says so in its as-built note
(`PersonalDataHooksGuardTest` fails the build otherwise; the pending list is frozen):

1. **One `PersonalDataHook` bean** in the module's `application` package, `module()` = the module name.
   - `export`: the person's own data only. Never another child's name, id, tag or text, never another person's comment, never a
     secret (token, code, hash, push token), never a moderation, safeguarding or review note, never a sign that a report, case,
     incident or hold exists. Ids of the person's own objects are fine; other people appear by role label at most.
   - `erase`: idempotent; runs in governance's transaction after the holds were checked; leave rows of `heldSchools` alone; keep
     what a standing rule keeps and return the reason; never put the erased data in a log, audit row or event; no notification.
2. **A `SchoolRecordHolders` bean** if the module owns memberships or links a school verifies.
3. **A `RetentionPurge` bean and job** for each kind of data that expires: register the category, seed its platform default
   (a placeholder, long, `legally_reviewed = false`) in the module's migration, follow the purge rules above, and add the class to
   `AppendOnlyTablesTest` if it opens the escape hatch.
4. **A `LegalHoldSource` bean** if the module has its own holds.
5. Tests: export contains only the person's own data (and never a classmate's); erasure leaves no personal data in the module's
   tables for a seeded person; a held person's or school's data survives the purge.
6. Remove the module from `PendingModules` (M21b) in the same change.

## Pending modules (M21b)

`academic`, `attendance`, `audit`, `authorization`, `calendar`, `communications`, `engagement`, `feed`, `imports`, `media`,
`messaging`, `moderation`, `people`, `platformadmin`, `safeguarding`, `sync`, `system` (what each holds is in
`application/PendingModules.java`).

## API

| Endpoint | Permission |
|---|---|
| `GET/PUT /api/v1/platform/data-governance/retention-policies`, `DELETE .../retention-policies/{id}` | `platform.data_governance.manage` |
| `GET/POST /api/v1/platform/data-governance/legal-holds`, `POST .../legal-holds/{id}/release` | `platform.data_governance.manage` |
| `GET /api/v1/platform/data-governance/requests[/{id}]`, `POST .../requests/{id}/decision` (APPROVE, REFUSE, RESUME) | `platform.data_governance.manage` |
| `GET /api/v1/schools/{schoolId}/data-governance/retention-policies` | `school.data_governance.manage` (404 to non-members) |
| `GET/POST /api/v1/schools/{schoolId}/data-governance/legal-holds`, `POST .../legal-holds/{id}/release` | `school.data_governance.manage` |
| `GET /api/v1/schools/{schoolId}/data-governance/requests`, `POST .../requests/{id}/decision` (APPROVE, REFUSE) | `school.data_governance.manage` |
| `POST/GET /api/v1/me/data-requests`, `GET .../{id}`, `POST .../{id}/cancel`, `GET .../{id}/export` | signed in; decided per request |

Error codes are `governance.*` in both message bundles.
