# Authorization review (M15b, hand review of the generated matrix)

Reviewed: [`Authorization_Matrix.md`](Authorization_Matrix.md) and [`authorization_matrix.csv`](authorization_matrix.csv) as generated on
1 December 2026 (421 HTTP endpoints, 411 with matrix cases, 10 allow-listed, 478 cases, 27 personas), against Database_Design §5,
`Messaging_Rules.md`, `Portfolio_Rules.md`, `Safeguarding_Rules.md`, the confirmed decisions in `Spec_Review.md` (D9 custody-restricted
guardians, D32 no tutor access, D38 no location, D42 countries) and the conventions of `CLAUDE.md` (404 for what the caller must not
know exists, 403 for visible-but-forbidden, student data levels).

**What the matrix can and cannot show.** It proves *status codes per persona*, which is the authorization decision. It does not
assert response bodies: what a list contains for each persona (feed posts, `me/*` lists, the filtered `GET /platform/schools`,
student fields by `DataAccessLevel`) is covered by the module tests named below, and the matrix has no persona for several situations
(AR-03, AR-04). A pass here is necessary, not sufficient, for the penetration test.

**How the review was done.** Besides reading the tables, the CSV grid was scanned mechanically for: (1) any 2xx for the personas that
must be refused (pending, restricted and revoked guardians, the former student, unrelated adults, the plain user, the other school's
administrator and student, the other country's administrator, platform staff roles); (2) any status other than 404 or 401 for a
person outside a school on a `/schools/{schoolId}/...` path; (3) every write a guardian or student can make; (4) every 2xx the
platform, country and organization administrators have on school-owned children's data; (5) hierarchy gaps (a school administrator
allowed where the organization or country administrator is not). Each result below was then checked against the code or the rule book.

Status key: **OK** matches the design; **Question** needs an owner decision or a test the matrix cannot give; **Finding** is a gap or
risk with a recommended fix. Severity is for the pilot (children's data, real families). Nothing here was changed in the authorization
code: the only fixes made in M15b are the matrix cases and the guard themselves (below). Findings go to Part C of the implementation
plan (U-49 to U-53).

## Summary

| Id | Area | Status | Severity | One line | Part C |
|---|---|---|---|---|---|
| AR-01 | Platform, country and organization administrators | **Finding** | Medium | They inherit every school permission over children's data (235 of 261 school endpoints, 135 of them writes), not only the audited messaging and portfolio review that the rule books grant | U-49 |
| AR-02 | `POST /sync` | **Finding** | Medium | Any signed-in account can store up to 1 MiB per request (120 requests a minute) in `sync_operations` through rejected operations of an unknown type | U-50 |
| AR-03 | Organization isolation | Question | Medium | No persona is the administrator of a *different* organization: organization isolation is only exercised through the other country's and the other school's administrators | U-51 |
| AR-04 | Persona gaps | Question | Medium | No withdrawn student, no guardian with permission flags off, no class in the campus of the campus administrator, no non-ACTIVE school | U-51 |
| AR-05 | Account directory | Question | Low | The other country's administrator can create, look up and read users of any country | U-52 |
| AR-06 | Staff directory | Question | Low | Every teacher reads every colleague's employee number, job title and masked contacts | U-52 |
| AR-07 | Feed drafts and scheduling | Question | Low | "Draft is private to you" but managers see (403) and publish another teacher's draft; schedule and unschedule are author only | U-52 |
| AR-08 | Campus administrator | Question | Low | Reads school-wide reference data but gets 403 on students, staff, classes of its own campus | U-52 |
| AR-09 | Body-level behaviour | Question | Low | The matrix proves statuses only; filtered lists and student data levels rely on module tests | U-53 |
| AR-10 | Tenant hiding | OK | | Every school-scoped endpoint answers 404 (never 403, never 2xx) to every person outside the school | |
| AR-11 | Custody-restricted, pending, revoked guardians | OK | | 404 on every school path; `me/*` lists exist but are filtered in the module (tested elsewhere) | |
| AR-12 | Safeguarding, support, locks | OK | | Incidents 404 to everybody but leads; the platform administrator has no incident content; support view is the agent's own session only | |
| AR-13 | Public endpoints | OK | | Ten public or self-only endpoints are on the allow-list with a reason and a named test | |

## Findings

### AR-01 (Finding, Medium): platform, country and organization administrators reach every school's children's data

**What the matrix shows.** In 413 of the 432 main-suite rows `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET` and `ORG_ADMIN` have exactly the same
status as `SCHOOL_ADMIN_A` (the role permissions descend through the scope hierarchy). Of the 261 school-owned endpoints in the matrix,
`PLATFORM_ADMIN` is allowed on **235, of which 135 write**. Among them: reading and taking the class roll and attendance reports,
issuing student attendance credentials, reading student consents and granting paper consent, reading and moderating a student's
portfolio (review, approve, feature), reading class posts, comments and stories **and posting to a class feed**, listing guardians
and invitations, listing a student's login codes, withdrawing a student, awarding badges, reading points history, the messaging review
endpoints (read any conversation with a reason), and so on.

**What the rules say.** Messaging R5 and Portfolio Rules list the platform, country and organization administrators as reviewers (so
those two are by design, audited and reason-bound for messaging). Safeguarding S4.2 says platform administrators have no access to
incident contents, and the matrix agrees (404 for everybody but the leads). Database_Design §5's class-content predicate names only
school and campus role assignments. M13d built the *support view* precisely so that platform staff do **not** need school data. No
document decides that a platform, country or organization administrator may read or write attendance, feed, consent, points or
portfolio data of children in every school below them, and there is no audit row for those reads (only the messaging review and the
safeguarding reads are audited).

**Risk.** An insider or a stolen platform-administrator account reads and writes the data of all schools, indistinguishably from a
school administrator, with no per-read audit. This is also the first thing a penetration test will find.

**Recommended fix (owner decision first, then backend).** Decide per module whether platform, country and organization administrators
are meant to operate inside schools. If not (recommended for the pilot): keep for those roles only `school.read`, settings,
subscription, roles and the audited reviews, and remove the other `school.*` permissions from `PLATFORM_ADMIN`, `COUNTRY_ADMIN` and
`ORGANIZATION_ADMIN` in `R__40_roles_permissions.sql` (the `RolesAndPermissionsSeedTest` keeps code and seed equal; the matrix then
shows the change as a reviewable diff of this file). If yes for some modules: audit every platform-level read of children's data
(`AuditLog` with the actor's scope level) and add the rows to the matrix suite.

### AR-02 (Finding, Medium): `POST /api/v1/sync` stores arbitrary payloads for any signed-in account

`SyncService.reject` stores `op.payload()` as sent when the operation type has no handler (`handler != null ? handler.storedPayload(...)
: op.payload()`), up to `maxOperationBytes` (64 KiB) per operation, 100 operations and 1 MiB per request, 120 requests a minute per
user, retained 30 days. The matrix shows every active persona, a plain account included, gets 200 (the handler decides per operation,
so this is by design), but an unknown `operationType` is rejected only *after* its payload has been written. One account can add
roughly 120 MiB a minute to `sync_operations`; many cheap accounts multiply it. **Fix:** store `{}` for operations without a handler or
that failed authorization, keep payloads only for APPLIED and CONFLICT operations of a registered handler, and consider a lower request
rate or a daily byte cap for accounts that hold no teacher membership. Add a test to `SyncApiTest` (an unknown type stores
no payload).

## Questions

### AR-03 (Medium): no administrator of another organization
Schools A and B belong to the same organization, so `ORG_ADMIN` administers both; the other-organization case is represented only by
`COUNTRY_ADMIN_KE` (other country) and `SCHOOL_ADMIN_B` (other school, same organization). The scope code is generic (`AuthorizationServiceTest`, `ScopedAccessTest`
for the filtered lists), but the matrix, which is what a reviewer reads, never shows "organization administrator of organization 2" being refused on
school A. Add `ORG_ADMIN_OTHER` (a second organization with a school) to `Personas`; it must be 404 on every `/schools/{id}` path and 403
on the platform paths. Cheap and closes the last tenant-isolation row.

### AR-04 (Medium): personas the matrix does not have
- **A student withdrawn from the school** (`school_students.status = WITHDRAWN`): membership queries filter `ACTIVE` (`PeopleMembershipPorts`)
  and `MembershipsAndAvatarsTest` covers the membership list, but no matrix row shows the withdrawn student refused on feed, portfolio,
  messaging and attendance. `STUDENT_FORMER_A` (a former *class* member who is still a school member) is the only near case, and the
  matrix shows it correctly keeps school-wide access (school feed, gallery, portfolio) and loses the class.
- **A guardian with permission flags off** (`can_view_academics`, `can_message_staff`, `can_view_fees` false): `Personas.linkGuardian` sets
  every flag on, so the flag rows rely on `GuardianAccessTest` and the messaging matrix tests.
- **A class in the campus of the campus administrator.** DB §5 lets a CAMPUS assignment see the class content of its campus; no fixture
  class has a `campus_id`, so `CAMPUS_ADMIN_A` never gets a positive row on class endpoints and the rule is untested here.
- **A school that is not ACTIVE** (ONBOARDING, suspended): the gate is tested in the school tests, not in the matrix.

### AR-05 (Low): the user directory is not scoped to the caller
`POST /platform/users`, `GET /platform/users/lookup` and `GET /platform/users/{id}` need `platform.roles.manage` *at any scope*, so
`COUNTRY_ADMIN_KE` can create an account and look up (exact phone or e-mail, 30 per 15 minutes, masked destination and display name)
any user of any country, including a guardian in an Ethiopian school. The purpose (finding the person to grant a role) is legitimate; the
reach is wider than the caller's scope. Consider limiting the lookup to users with no membership or to users homed in the caller's scope,
or accept and document it (the response is a display name and a masked phone).

### AR-06 (Low): staff directory fields
`GET /schools/{id}/staff` and `/staff/{staffId}` are open to every teacher of the school (not to students, guardians or the campus
administrator) and return `employeeNumber`, `jobTitle`, `maskedEmail`, `maskedPhone`. Teachers of other classes see them. Probably a
deliberate staff directory; confirm it, and whether `employeeNumber` belongs in it.

### AR-07 (Low): drafts, scheduling and publishing
`PostCreateRequest` says a draft "keeps it private to you", yet the matrix shows managers get 403 (not 404) on another teacher's draft, so
they learn it exists, and `POST .../publish` is allowed to them; `schedule` and `unschedule` are author only (managers 403). Either
the draft is the author's alone (404 for managers, publish by the author only) or it is a moderated object: pick one, and make
publish, schedule and unschedule agree.

### AR-08 (Low): campus administrator
`CAMPUS_ADMIN_A` reads academic years, grade levels, subjects, announcements, calendar and feed capabilities of the whole school (school
membership by `school.read`) but gets 403 on students, staff, classes' rolls and the summary of its own campus's classes. Not a leak; the
role cannot do its job yet (and see AR-04).

### AR-09 (Low): what the matrix does not assert
Lists answered 200 to everybody (`me/feed`, `me/portfolio`, `me/children`, `me/conversations`, `me/announcements`, `GET /platform/schools`,
`GET /platform/organizations`, `GET /platform/role-assignments`) are filtered inside the service. The status is identical for the
restricted guardian and the plain user; the content is tested in `PostFeedTest`, `PortfolioListsTest`, `GuardianAccessTest`,
`AnnouncementAudienceTest`, `ScopedAccessTest` and the messaging tests. Recommendation: add body assertions for these lists to the matrix
(each persona's list holds only their own rows) so that a regression in a filter shows up in this one place.

## Checked and fine

- **AR-10 tenant hiding.** For `/api/v1/schools/{schoolId}/**` (261 endpoints in the matrix) `SCHOOL_ADMIN_B`, `STUDENT_B1`, `PLAIN_USER`,
  `UNRELATED_ADULT`, `COUNTRY_ADMIN_KE` and the pending, restricted and revoked guardians never get anything but 404 (or 401 when signed
  out): no 403 that would confirm a school or class exists, no 2xx. `/api/v1/platform/schools/{schoolId}` answers 403 to a person outside
  the school for an existing and an unknown id alike, so it is no existence oracle.
- **AR-11 guardians.** The custody-restricted, pending and revoked guardians are refused on every school path (D9), including where the
  teacher is allowed. `GUARDIAN_OF_A2` (an active guardian of another child of the same school) reads school-wide content and her own
  child's data only; she gets 404 on student A1 and on every class she has no child in. Guardians and students can write only: absence
  reports, home points, announcement read and acknowledge, comments and reactions, "seen", reports, parent-teacher conversations,
  portfolio comments (guardian) and the student's own portfolio items, own avatar and QR check-in.
- **AR-12 safeguarding, moderation, support, locks.** Incidents and their notes answer 404 to everybody but safeguarding leads (school
  lead for his school, platform lead for the platform queue), including `PLATFORM_ADMIN`, administrators and the other school's lead;
  the platform moderator and administrator reach incidents only through the separate legal-hold endpoint (Safeguarding_Rules decision 24).
  Reporter identity needs the lead. A support session belongs to its agent (the platform administrator gets 404 on another agent's
  session, 403 elsewhere). Locking, unlocking and the lock history are platform administrator and moderator only; the support agent
  searches but cannot lock. The platform analytics report is the platform administrator's; a school's numbers need
  `school.settings.manage` (403 for other members, 404 for strangers).
- **AR-13 public and self-only endpoints** (allow-list, each with a named test): `GET /meta`, the sign-in, refresh and logout endpoints,
  the two invitation endpoints; `POST /auth/logout-all` is covered by `AuthorizationMatrixTest#logoutAllNeedsASignInAndEndsOnlyTheCallersSessions`.
  `POST /invitations/preview`, `GET /policies/{type}` and `GET /safety/emergency-info` are public and have matrix rows (200 for everybody,
  including anonymous).
- **Other places the convention was checked.** Staff attendance: only the staff member and `school.staff_attendance.*` read a record (a
  colleague teacher gets 404 on a record, 403 on lists), as DB §5 says. Student credentials and login codes: students 403, teachers of the
  class and administrators 200. Pending-media and scanned documents (U-11): 404 for everybody but the uploader and managers, 409 on
  their URL. Idempotent creates, analytics and the platform console follow the platform-administrator-only rule; the other country's
  administrator is 403 on every school-A platform path.

## What M15b changed in the matrix

- Added a guard: `everyEndpointHasAMatrixCaseOrAJustifiedException` fails when a handler mapping under `/api` has no case and is not on the
  allow-list (`MatrixAllowList`), when a case reached no controller, when an allow-listed endpoint disappeared or got a case, and when a
  persona has no legend row. At the start of M15b 28 endpoints had no case.
- Added 18 cases for them (academic: PATCH and DELETE of periods, grade levels and subjects; feed: unpin, unhide post, schedule, unschedule,
  delete, hide, unhide and translate comment; `GET /reference/languages`, `GET /reference/countries/{code}/administrative-areas`,
  `PATCH /me`, `PUT /me/password`) and one test for `POST /auth/logout-all`. All passed on the first run against the expected statuses
  chosen from the rules, except `schedule` and `unschedule`, which turned out author-only (AR-07); the case now records that behaviour.
- The remaining 10 endpoints are the public sign-in family, listed with reasons in `MatrixAllowList`.
