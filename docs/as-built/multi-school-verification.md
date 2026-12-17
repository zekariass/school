**As built: multi-school verification on a running copy (9 Dec 2026, branch `e2e/multi-school`; no migration, no change of the public API shape).**

The question: is this one platform for many schools, each seeing only its own data, with people who belong to several schools working correctly? This note says what was built to find out, what was tested, what the results were, what is shared between schools on purpose, and what was not tested. Everything ran on the demo copy (API on :8370, database `school_demo`, Redis index 7) through the public HTTP API with real tokens; nothing was read from or written to a database directly.

## What was built

**A second school in the demo seed** (`scripts/dev/demo/second-school.mjs`, run by `npm run seed:demo`, or alone with `node scripts/dev/seed-demo.mjs --only-second`; idempotent; the first school is never changed). *Hillview Academy* has its own administrator, finance manager, bursar, two teachers, classes 6A and 6B with six students each (class codes), guardians, a fee structure with invoices for three months, a cash session and a cheque with receipts, an assignment that a student handed in and that was graded in the gradebook, a class post, an announcement, a closed day, a library resource, a portfolio item (teacher quick capture) and a conversation between a parent and a teacher. Its logins are printed by the seed (phones in the `+251 9111 3xxxx` range; the shared people keep their Sunrise numbers).

**People who belong to both schools, with one account (one phone number):**

| Person | At Sunrise | At Hillview |
|---|---|---|
| Rahel Abebe | maths teacher (subject teacher of 5A and 5B) | lead teacher of 6B |
| Fatuma Yusuf | guardian of two children | guardian of one child |
| Kidus Tilahun | science teacher | guardian of one child (no staff role) |

**Differences between the schools on purpose** (so that a leak of configuration would show): plan (Enterprise at Sunrise, Premium at Hillview), features (Hillview has the timetable, lesson plans, exams, report cards, curriculum and payments switched off; the library, ID cards, fees and the rest on), settings (leaderboard on at Sunrise and off at Hillview, no rank for students at Hillview, no second approval for fees at Hillview, a different cash-session threshold, only manual attendance, students may not create portfolio items and the audience cap is the class, parents may not contribute to the feed), school year (starts 1 September at Sunrise, 1 October at Hillview) and student number format (`SDA/26/0001-3` with a check digit, `HVA/26/001` without). Only one country is enabled on the platform, so the currency is the same (ETB) in both.

## How to repeat it

```bash
export SEED_BACKEND_LOG=$PWD/demo-api.log      # the demo API's log: sign-in codes are "console SMS" lines
npm run seed:demo                              # builds Sunrise and Hillview (a second run adds nothing)
npm run check:multi-school                     # the attack matrix, with writes, shared people and references in bodies (about 20 minutes)
npm run check:multi-school:curated             # 57 targeted checks (add --platform-lifecycle to suspend and reactivate Hillview)
npm run test -w school-backend -- -Dtest=MultiSchoolMembershipTest    # the backend integration test
```

Both scripts refuse a non-local API and the standard development API (port 8180). The API allows 5 codes per phone and 30 per address an hour: the scripts keep the refresh tokens in `node_modules/.cache/seed-demo/sessions.json`, so a second run does not ask for new codes. The attack matrix writes only through requests that must be refused (its victim for writes is Hillview).

## What was tested and what came back

### 1. The attack matrix (`scripts/dev/multi-school/attack.mjs`, 20,757 calls in the final run)

It reads the OpenAPI document (951 operations), crawls each school as its own people (administrator, finance manager, bursar, teacher, guardian, student; 301 of 337 GET operations answered for Sunrise and 215 for Hillview, the rest being operations a role or a switched-off feature does not offer or ones that need a state the demo lacks), and harvests every id and name that exists in only one school (711 ids and 168 names at Sunrise, 171 ids and 55 names at Hillview). Then it replays the operations as the people of the other school and without a token:

- **GET, both directions:** the victim's school id and object ids in the path (*direct*), the attacker's own school id with the victim's object ids (*mixed*), and the victim's ids as query filters on the attacker's own endpoints (*filter*; every optional id parameter, e.g. `studentId`, `classId`, `runId`, a `schoolId` filter on `/me` lists); 482 and 574 request shapes, each as 7 callers. Every call is repeated with a made-up id; a different status or error code between a real foreign id and a made-up one is reported as an *existence hint*.
- **Writes (POST, PUT, PATCH, DELETE), Sunrise people against Hillview:** 491 request shapes with a body built from the schema and Hillview's ids, as 7 callers: direct (Hillview's school id) and mixed (own school, Hillview's object ids). 3,437 calls: 2,157 answered 404, 641 answered 403, 487 answered 401 (no token), 124 answered 400, 9 answered 409 or 415, and 19 answered 2xx, all of them requests that are meant to succeed for anyone: the public document verification, "mark my notifications read" and the offline sync endpoint (checked separately, see 2).
- **References in bodies:** the attacker's own school and own objects in the path, the other school's ids in the body, as Hillview people (and anonymous) against Sunrise ids, and as the three shared people (who are real members of both schools): 84 shapes. Only one 2xx (a school-wide announcement in Hillview; the foreign ids were not used), everything else 404, 403, 400, 409 or 422.
- **The shared people as attackers (GET):** a school's path with the other school's objects or filters (207 and 251 shapes); their rights in each school are real, so only these mixed uses count.

Result: **no response held an id or a name that exists only in the other school** (the nine flagged answers are the person's own `/me/announcements` and `/me/conversations` filtered by `schoolId`, which belong to the person and are person-level on purpose), **no 5xx**, no 2xx for a write across schools. The existence hints that remained are the shared things below (grading scheme templates, the tutor directory), two answers that the change below removed, and the shared teacher's own record.

### 2. Targeted checks (`scripts/dev/multi-school/curated.mjs`, 57 checks, all pass)

- **People of both schools** (Rahel, Fatuma, Kidus): `/me` lists both memberships with their own staff rows; "my classes" per school; a class of one school under the other's path is 404; the two student lists never overlap; each child of Fatuma lists one school only; her invoices, receipts and balances carry the right school and the right numbers; 36 interleaved calls by Kidus (teacher at Sunrise, parent at Hillview) in both schools: staff rights only at Sunrise, none at Hillview, no flicker.
- **Settings, features, plans, numbers and totals:** leaderboard, second approval, portfolio capabilities (as a student of each school), the timetable feature, feature overrides and school years differ per school; invoice numbers, receipt numbers and student numbers are sequences of their own per school (both schools start at `INV-2026-000001`, `RCT-2026-000001`); school summaries, attendance dashboards and analytics are per school and an administrator of one school gets 404 for the other's analytics. A feature switched off and a setting changed at Hillview show at Hillview at once and never at Sunrise (the school-configuration cache is keyed by school).
- **Cursors, idempotency keys:** a cursor of one school's list on the other's returns nothing of the first school; an `Idempotency-Key` reused on the other school's path is 422 `idempotency.key_reused`, never a replay of the first school's object, while the same request in the same school is replayed.
- **Media:** uploads into the other school's class or school context are refused; a Hillview picture cannot be attached to a Sunrise post; Sunrise people and the anonymous caller get 403/404 for the record and the signed link; the owner gets the link.
- **Search boxes and pickers:** the six endpoints with a search parameter (classes, staff, students, library, fee student search, curriculum objectives) as five roles of each school with the other school's names, number prefixes and school name as search terms (360 calls): nothing comes back.
- **Offline sync:** attendance marks, point awards and check-ins that name a Hillview class and student, sent by Sunrise people with Hillview's or Sunrise's school id, are all `REJECTED`, and Hillview's roll is unchanged.
- **Platform level:** the platform administrator lists both schools and can change both; a school administrator sees only their own school in the platform list, cannot open or change the other, and cannot change their own status; setting Hillview `SUSPENDED` leaves Sunrise's data, people and finance untouched (identical answers), keeps the shared teacher working at Sunrise, and blocks Hillview's students' class codes (the generic 400) while Sunrise's keep working; `ACTIVE` again restores everything. Nothing was deleted.

### 3. The browser (headless Chromium, Playwright; web on :3370)

Rahel (28 pages), Fatuma (13), Kidus (8), Hillview's administrator (11) and a Sunrise teacher with no link to Hillview: the school picker lists both schools for Rahel; each workspace shows only its own classes, students, calendar and library; the menus differ per school (Hillview has no timetable, lesson plans or question banks); six alternating switches between the two workspaces never showed a value of the other school; the top-level calendar shows both schools' events (with the school named, see the changes below) and has a school filter; the family pages show Fatuma's three children each under its own school, fees per child and school, results, report cards and library per child; Kidus sees only his Hillview child in the family pages and gets the same 404 page for a Hillview workspace as a stranger; a Sunrise teacher gets the identical "Page not found" for `/s/hillview-academy/...` as for a school that does not exist; Hillview's administrator gets 404 for Sunrise's pages and for the platform console. No page showed text of the other school. The two web changes below were checked in the browser on a second web server of this branch (port 3375) against the same API: Kidus gets the 404 page for every Hillview workspace address, and Rahel's all-schools calendar names the school of each entry.

### 4. Backend integration tests

`MultiSchoolMembershipTest` (7 tests, in the normal suite): a teacher of two schools, a guardian with a child in each, a staff member of one school who is only a parent in the other, and an administrator of both; lists per path, class and student of the other school 404, rights that do not follow the account (repeated calls), foreign ids refused in bodies, a key reused on the other school's path. `PortfolioListsTest` has the test for the change below.

## Found and changed

| What | Severity | Change |
|---|---|---|
| A student's portfolio and collections answered `200` with an empty list (not `404`) to a reviewer, and to a teacher who teaches that student at **another** school, when the student id belongs to another school: a known id could be told from an unknown one. No data was returned (the item query is scoped to the school of the path). | low (an id was already known to the caller) | `PortfolioQueries.mayOpenPortfolioOf` first requires a `school_students` row for the school of the path; test fails (200) without it |
| A person who teaches at one school and is a parent at another could type `/s/{slug}` of the second school and get the workspace shell (menu, banner) from the guardian membership; every API call behind it was refused. | low (no data; wrong chrome) | `getWorkspaceSchool` needs a teacher or staff membership (`isWorkspaceMembership`, shared with the school picker), so a parent gets the same 404 as a stranger |
| The all-schools calendar did not say which school an event belongs to (two "Closed day" entries looked the same). | usability | each agenda entry names its school when the list mixes schools; tests added |

## What is shared between schools on purpose

- **The account.** One user row per phone number; `/me`, `/me/children`, `/me/fees/*`, `/notifications`, `/me/conversations` and the like are person-level and combine every school of the person (with a `schoolId` filter where offered).
- **Platform templates and reference data:** grading scheme templates of the country (`GET /schools/{id}/grading/schemes/{templateId}` answers for any school; a school copies one with `from-template`), point category and badge templates (copied into each school), notification types, the platform's policy texts, the national curriculum versions (a school adopts one), countries, languages and the country's public holidays.
- **The tutor directory** and the public library list (`/library/public/resources`): global by design.
- **Public verification of a printed report card, transcript or fee receipt** (`POST /documents/verify`): by token, no sign-in; it names the issuing school.
- **Platform staff** (platform, country and organization administrators, platform moderators) see across schools within their scope.
- **Redis:** the caches are keyed by user (grants, user snapshot) or by school (school configuration); a person's grants are one entry for all their schools and are evaluated per school on every request.

## Not tested

The phone apps; push, e-mail and SMS delivery (the sign-in codes appear in the API log); real-time sockets across schools; scheduled jobs (nightly analytics, retention, reminders) per school; organization and campus administrators (covered by `AuthorizationMatrixTest`); more than one country (only one is enabled), so currency and calendar differences between countries; the real payment providers (the simulated one only); the virus scanner; the data-governance export and erasure flows across schools; report cards, transcripts and quizzes at Hillview (those features are off there by design, the attacks on them use Sunrise's ids); Amharic screens; load and concurrency beyond the interleaved calls above; a school with thousands of students.
