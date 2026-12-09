# Safeguarding leads screen, the fee desk's student picker, names on erasure approvals and small fixes (branch `feat/leads-fee-picker-erasure-names`)

Gaps found by a browser walk of the school platform (`docs/as-built/e2e-school-money.md`). One commit per gap; no migration.

## 1. Safeguarding leads screen (web only)

- **Where:** `/s/{slug}/settings/safeguarding-leads` (`components/school/safeguarding-leads.tsx`, `lib/school/leads.ts`). Linked from the
  school settings page and from the staff page (buttons beside the other actions); there is no menu item. Opened by holders of
  `school.staff.manage` (the permission of `GET|POST|DELETE .../safeguarding/leads`; the API checks again, anything else is the usual
  "not available to you" card).
- **What it does:** lists the leads (name, since when), designates an ACTIVE member of staff chosen from the staff list (search,
  people who already lead are left out) and removes a lead after a confirmation. The API's own sentences are shown for every refusal
  (`safeguarding.lead_must_be_staff`, `safeguarding.last_lead_required`, `safeguarding.lead_not_found`).
- **Notice:** where the caller may also read `GET .../safeguarding/capability` (`school.settings.manage`, which administrators hold) a
  one-line notice says whether the school has no lead, has student features on without a lead, or has only one lead that therefore
  cannot be removed while student messaging or contributions are on (`leadNotice`, a pure function of the API's own facts, with a test).
  A person without that permission simply gets no notice (the query is not retried).
- **404 convention:** the rule books make *incidents* 404 to everybody but leads; the *list of leads* is explicitly the school
  administrator's (`school.staff.manage`, decision 3 and S4.7), so it is not hidden like an incident. The page shows no incident data.
- **Privacy:** lead names are kept in TanStack memory only, `gcTime` three minutes (`LEADS_GC_MS`), never in a URL, storage or log.
- Messages `school.leads.*`, `school.settings.leadsLink`, `school.teachers.leadsLink` (en and am; the Amharic needs review).

## 2. The fee desk's student picker

- **API:** `GET /api/v1/schools/{schoolId}/fees/student-search?q=&includeFormer=&cursor=&limit=` (`fees.api.FeeStudentController`,
  `fees.application.FeeStudentSearch`), operation `searchFeeStudents`, schema `FeeStudentChoice`. No migration.
  - **Who:** `school.fees.read`, `.manage` or `.record` at the school (whole school) or at a campus (only the students whose current
    enrolment is at one of the caller's campuses; a campus grant never covers the school and a student without a campus is seen only
    school-wide). `school.fees.report` alone (campus administrators) is not enough (403). Other school: 404; member without the
    permission (teacher, student): 403; then 403 `fee.feature_disabled`.
  - **Answer:** id, display name, the names of the current classes (comma separated) and the campus name. Nothing else (no date of
    birth, gender, username, **student number**, contact, guardian, status or avatar). The number can be searched, not read back.
  - **Search:** name (`ilike`), the folded name key (`student_profiles.name_fold`, Ethiopic homophones), or student number; `%` and `_` are
    plain text; `q` at most 100 characters (400 `fee.student_search_invalid`); empty `q` pages through everybody by name.
    `includeFormer` takes the current or latest enrolment of any status (statements and invoice filters of former students); the default
    is ACTIVE students. Keyset paging on (display name, enrolment id).
  - **Limit:** 120 per minute and person (`fee-student-search`), failing closed (429 `fee.rate_limited`, 503 `rate_limit.unavailable`).
    Not audited: it shows names the fee lists show already.
  - **Tests:** `FeeStudentSearchTest` (finds by name and number, the no-leak check on the raw body and the exact field set, paging and
    former students, campus scope and a foreign campus grant, every denied persona, feature off, rate limit and Redis outage) and a case
    in `AuthorizationMatrixTest` (`GET fee student search`; matrix document and CSV regenerated).
- **Web:** `StudentSelect` gets `from="fees"`: the discount form, the single and per-student assignment forms, the invoice filter
  (also finds former students) and the payment desk use it; the report-card screens keep the school's student list. Results show the
  class and campus beside the name (two students of the same name can be told apart). Fee student names are kept `FEES_GC_MS` (the
  existing privacy test enforces it). The "refused search" workaround of the earlier walk (`hideWhenRefused`, on branch
  `e2e/school-money`) is no longer needed once this is merged: drop it when merging.
- Documented in `apps/backend/src/main/java/com/nemaz/school/fees/README.md`.

## 3. Names on erasure approvals

- `SchoolDataRequest` (`GET .../data-governance/requests`, and the decision answer) has a new optional `subjectName`: the subject's display
  name **only** when that person is a student (any status) or staff member (any status) of the school the endpoint is for. Guardians and
  everybody else stay "account {id}". Only the school endpoint carries it (the platform view, the person's own view, audit rows and
  events do not; `DataSubjectRequestTest` checks the school sees it and the platform view does not contain it). The screen says
  "About {name} (account {id})" (`school.governance.requests.aboutNamed`).

## 4. Roster import and parent contacts

Checked: the student import stages the contacts in `guardian_contact_candidates` (status PENDING) and **nothing reads that table**: no
guardians, consent, invitation or web code consumes it ("M5 turns them into invitations" never happened). So the screens no longer say
the contacts are "saved for invitation": the confirmation step and the finished screen say they were read from the file but are not
used yet, that nobody is invited or contacted, and to invite parents from the student's page. If a later milestone consumes the
candidates, change the three messages back (`school.import.review.commit.contactsNote`, `school.import.done.contacts|contactsNote`).

## 5. Small fixes

- **Manual payment detail names the staff who decided:** `FeeManualPaymentView` has `verifiedByName`, `rejectedByName`, `voidedByName` (the
  same display names as the existing `recordedByName`, staff endpoints only; no new personal data); the detail page shows "Name · time".
  Tested in `FeeManualPaymentTest`.
- **Photo-tag picker:** `StudentTags` has a `loading` state ("Loading") while the roster loads, instead of "There are no students to tag"
  (feed composer, story composer, portfolio form).
- **No Cancel beside Done:** `ConfirmDialog` and `FormDialog` take `noCancel`; the finished bulk-assignment result and the finished
  contribution dialog use it.

## Checked in a real browser

Own API on :8363 (database `school_e2e_c`, Redis database 6, the demo school of `npm run seed:local`, fees switched on by the
premium plan and the school's `fees` override, a bursar and a finance manager given their roles through `POST .../fees/roles`), web on
:3363, headless Chromium (Playwright) at 1280 px, English:

- Leads: the empty page and its notice; designating through the dialog; switching student messaging on only after a lead existed;
  the "only lead" notice and the API's own refusal in the removal dialog ("This is the last safeguarding lead. Appoint another one
  before removing this one."); both links; a teacher gets "This page isn't available to you".
- Fee picker: the bursar finds students on the payment desk (class beside the name: two "Abel"s are told apart) and in the invoice
  filter with no refused call; the finance manager finds students in the assignment and discount dialogs; the bulk assignment
  finished dialog shows Done only.
- Erasure approval: "About Abel Tesfaye (account …)" for the school's administrator.
- Manual payment detail: "Bursar Desk · time" as recorded by, "Finance Manager · time" as verified.
- Photo tags: the roster request delayed by 6 s showed "Loading", then 12 students.

Not checked in the browser: the finished roster-import screen (message text only), the contribution dialog's single button (the same
`noCancel` flag as the assignment dialog), Amharic, phone width.

## Generated files

The API spec (`packages/api-client/openapi/openapi.json`), the generated client types and the authorization matrix files are committed
in the last commit, because one export covers the three API changes above.

## Decisions to confirm

1. The leads screen needs `school.staff.manage` (as the API does), and lives under settings with links, not in the menu.
2. The picker does not return the student number (searchable, not shown) and is not audited.
3. `includeFormer` on the invoice filter (invoices of former students exist); the payment desk and the assignment forms stay with active students.
4. Guardians are not named on erasure approvals (only students and staff of the school).
5. Parent contacts: the claim was removed rather than the contacts consumed; consuming `guardian_contact_candidates` is still open work.
