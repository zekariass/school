# U-53 Authorization matrix review, done by hand

> **Status (23 December 2026, PR "U-53: four-eyes guardian verification, ...")**
> - **H1:** the guardian step is closed. A teacher can no longer approve or reject a request from their own invitation or parent code (403 `guardian_link.verify_own_invitation`); an administrator or another lead teacher of the student decides it. **Open, owner decision:** a teacher may still add any active student of the school to a class they teach (`ClassRosterService.addStudents`), which gives them that child's class data.
> - **H2:** closed. Platform staff (an ACTIVE role at PLATFORM or COUNTRY scope) cannot be designated a school's safeguarding lead (409 `safeguarding.lead_platform_staff`). Organization administrators are treated like school administrators (designating one is a deliberate act, S4.2).
> - **M1:** closed. A custody-restricted link is 404 to every non-administrator, also by its id (approve, reject, change).
> - **M2 to M6 and the low findings:** open, listed for the owner.


- **What was reviewed:** `docs/security/Authorization_Matrix.md` and `authorization_matrix.csv` at `origin/main` d6b803dc (23 December 2026).
- **Size:**
  - 1,206 HTTP endpoints. 1,187 have a matrix case and 19 are on the allow-list.
  - 1,281 cases: 1,016 in the main suite and 265 in the moderation suite.
  - 31 personas plus the anonymous caller.
- **Scope:** read-only. Nothing in the repository was changed.
- **Code paths:** backend paths below are relative to `apps/backend/src/main/java/com/nemaz/school/`.

## How the review was done

1. **Mechanical scan of all 1,281 CSV rows:**
   - Any status other than 404 or 401 for people outside the school on `/schools/{schoolId}/**`.
   - Any 2xx for outsiders anywhere.
   - Every 2xx for guardians, students, `TEACHER_OTHER_A` and `CAMPUS_ADMIN_A` on school paths.
   - Every `{studentId}` and object-id path for members who are not related to the student or object.
   - Who succeeds in each media, moderation and safeguarding row.
   - Rows open to anonymous and suspended callers.
   - Blank cells: personas that a case never runs.
2. **Code reading by module group:** every row that looked suspicious was followed in the code (controller, then service, then SQL):
   - marketplace: 235 cases;
   - grading, assignments, curriculum, lesson plans and report cards: 263 cases;
   - administration and money: 331 cases;
   - classroom life: 393 cases;
   - cross-cutting checks (roles in `R__40`, `SchoolGate`, `SecurityConfig`, the allow-list, media, moderation and safeguarding): about 90 cases.
3. **Earlier items:** the M15b review items (AR-01 to AR-09 in `Authorization_Review.md`) were re-checked against the current code.

**Severity:**
- **High:** a child's data, or another school's or family's data, can be reached.
- **Medium:** an existence leak, or staff access wider than the rules allow.
- **Low:** an inconsistency, or a gap in the tests only.

**Labels:**
- **CONFIRMED:** the code path was read.
- **PLAUSIBLE:** inferred, not followed to the SQL.

## Summary

| Id | Severity | Status | One line |
|---|---|---|---|
| H1 | High | CONFIRMED | Any teacher can attach any child of the school to a class of their own, then invite an adult and verify that adult as the child's guardian, all with the default settings. |
| H2 | High | CONFIRMED | Platform, country and organization administrators can add themselves as staff of any school and designate themselves its safeguarding lead. That gives them its incidents and bypasses the role-grant no-escalation rule. |
| M1 | Medium | CONFIRMED | A lead teacher can approve or reject a custody-restricted PENDING guardian link by its id. The answer carries the guardian's name. A subject teacher gets 403 instead of 404 on the same link. |
| M2 | Medium | CONFIRMED | Support agents and platform safeguarding leads (`school.read` at platform scope) read the school, campus and grade events of every school without a support session. |
| M3 | Medium | CONFIRMED | Curriculum evidence and mastery go to every class-teacher row: ASSISTANTs, and subject teachers for all subjects. They contain normalized published marks and the staff-only basis note. |
| M4 | Medium | CONFIRMED | `TUTORING_FINANCE` reads the family's free-text dispute note on `GET /platform/tutoring/bookings/{id}`, which is meant for operations only. |
| M5 | Medium | CONFIRMED | AR-01 is still open and has grown. `PLATFORM_ADMIN` succeeds on 607 of 708 school-path cases (336 of them writes), with no per-read audit at that scope. |
| M6 | Medium | CONFIRMED | Persona gaps. The matrix cannot show several rules that the code enforces, and H1, M1 and M3 were all found in those gaps. |
| L1 to L10 | Low | see below | Inconsistencies and small leftovers. |

**Checked and fine:**
- Tenant hiding.
- Incidents are 404 to everybody but the leads, apart from H2.
- Staff attendance between colleagues.
- Rosters are closed to guardians.
- HOME points stay out of aggregates.
- Report-job and data-request ownership.
- Guardian fee ownership.
- Campus filters on fee reports.
- Allow-list reasons.
- Anonymous access is limited to the four public reads.

---

## High

### H1: a teacher can reach any child of the school and make any adult that child's verified guardian (CONFIRMED)

**Endpoints, in order** (persona: any ACTIVE teacher, for example `TEACHER_OTHER_A` acting on `STUDENT_A1`):
1. `POST /api/v1/schools/{s}/classes`
2. `POST /api/v1/schools/{s}/classes/{own}/students` with the id of a child from another class
3. `POST /api/v1/schools/{s}/students/{studentId}/guardian-invitations`. An accomplice, or the teacher's second account, accepts it.
4. `POST /api/v1/schools/{s}/guardian-links/{linkId}/approve`

**What the matrix shows:**
- "POST class students" is 200 for `TEACHER_LEAD_A` and `TEACHER_SUBJECT_A`.
- The case adds a brand-new student who is in no class (`AuthorizationMatrixTest.java` ~700-703).
- So "a teacher adds a child who is in someone else's class" is never run.

**What is right:** 403, unless the student is already in one of the caller's classes or the caller holds `class.manage` or `school.students.manage`. In any case, a teacher must never verify a link they invited.

**Rules broken:**
- DB §5: teacher access to a student comes from a class membership granted by the school.
- Spec §4441 ("school-approved verification") and Spec_Review R-29: verification is a check by the school.
- CLAUDE.md "Guardians and consent": "may adult U act for child S" comes only from a verified link.

**Code path:**
1. **Class creation:** `academic/application/ClassService.java:116-121`. A teacher may create a class while `classes.teachers_can_create` is on, and it is on by default (`R__20_definitions.sql:266-268`). The creator becomes LEAD.
2. **Adding the child:** `academic/application/ClassRosterService.java:133-147` (`addStudents`) checks only two things:
   - that the caller may teach the target class (`lookups.teachable`);
   - that the students are ACTIVE students of the school (`people.activeStudents`).

   Nothing ties the child to the teacher.
3. **What the teacher then reads:** the child's FULL profile (date of birth, gender, username), the guardian list, attendance, absence reasons and points.
4. **Inviting:** `guardians/application/GuardianRules.java:61-64`. `mayInvite` holds for a teacher of the student, with `guardians.teachers_can_invite` on by default (`R__20_definitions.sql:95-97`).
5. **Verifying:**
   - `GuardianRules.java:66-69`: `mayVerify` holds for the LEAD of any class the student is in, with `guardians.teachers_can_verify` on by default (`R__20:92-94`).
   - `GuardianLinkService.approve` (230-256) and `lockForVerification` (520-529) never compare the verifier with the inviter or the guardian.
   - The link becomes ACTIVE / SCHOOL_VERIFIED.
6. **The new "guardian"** gets the full guardian reach: grades, attendance, portfolio, parent meetings, messaging with staff.
7. **Covering tracks:** the teacher can then remove the child from the class. Only audit rows remain (`class.students.add`, `guardian_link.approve`).

**Fixes:**
- (a) Adding a student who is not in one of the caller's classes needs `class.manage` or `school.students.manage`.
- (b) A link may not be verified by the person who invited it, or by the guardian.
- (c) Matrix cases:
  - `TEACHER_OTHER_A` adds `STUDENT_A1` to 7B, expecting 403.
  - A lead approves a link they invited, expecting 403/409.

### H2: platform, country and organization administrators can make themselves a school's safeguarding lead and read its incidents (CONFIRMED)

**Endpoints:**
1. `POST /api/v1/schools/{s}/staff` with the administrator's own phone or e-mail.
2. `POST /api/v1/schools/{s}/safeguarding/leads` with `{userId: self}`.
3. `GET /api/v1/schools/{s}/safeguarding/incidents` and `/safeguarding/incidents/{id}/*`.

**Personas:** `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, in any school below them.

**What the matrix shows:**
- 201 for those three on "POST staff" and on "POST designate a safeguarding lead". The matrix encodes the rule.
- 404 on the incident reads, but only until they designate themselves.

**What is right:** designation only by a person who is a member of the school, or the platform administrator refused as a designee. In any case, the lead role must not be granted by someone who could not grant it through `POST /platform/role-assignments`.

**Rules broken:**
- `docs/Safeguarding_Rules.md` lines 99-102 (S4.2): platform administrators "cannot read incidents and do not see that one exists". The decision drafted there is no.
- `R__40` line ~202: PLATFORM_SAFEGUARDING_LEAD is "granted deliberately, never to administrators by default".
- The role-grant no-escalation rule (`authorization/application/RoleAssignmentService.java:49`).

**Code path:**
1. **Self-add as staff:** `people/application/StaffService.add` (142-152) needs only `school.staff.manage`, which all three hold (R__40). `provision` (199-240) finds the existing account by phone or e-mail, has no self check, and inserts `school_staff` with status `'ACTIVE'` at once (line ~230).
2. **Self-designation:** `safeguarding/application/LeadService.designate` (57-68) checks `school.staff.manage` and "is ACTIVE staff", then calls `roles.grantAsSystem(userId, SAFEGUARDING_LEAD, school)`.
3. **The bypass:** `RoleAssignmentService.grantAsSystem` (145-149) saves the grant with no escalation check. The grantor does not hold `school.safeguarding.read`, so an ordinary grant would be refused.
4. **Traces:** two audit rows (`staff.add`, `safeguarding.lead.designate`). Nobody in the school is notified.

**Severity:** High. Incident narratives are the most sensitive children's data on the platform, this works in every school, and it defeats an explicit rule. It does take two deliberate, audited steps by a highly privileged account.

**Fixes:**
- In `designate`, refuse the caller as designee unless they hold school-level `school.staff.manage`, or require a school-scope grantor.
- Notify the school's existing leads and administrators of every new lead (generic text).
- Make the matrix case expect 403 for the platform, country and organization administrators, or add a "designate oneself" case.

---

## Medium

### M1: custody-restricted PENDING link: a lead teacher can approve or reject it by id (CONFIRMED)

**Endpoints:** `POST /api/v1/schools/{s}/guardian-links/{linkId}/approve` and `/reject`.
- `TEACHER_LEAD_A` gets 200 and the response carries `guardianId` and `guardianName`.
- `TEACHER_SUBJECT_A` gets 403, which confirms that the link exists.
- What is right: 404 `guardian_link.not_found` for both.

**Rule broken:** D9 (`docs/Spec_Review.md:324`): restricted links are invisible to teachers "(list, queue and flag)". The code's own comment says the same (`GuardianLinkService.java:293`).

**Code path:**
- The teacher queue (202-203) and `forStudent` (294) filter `not sg.custody_restricted`.
- `lockInSchool` (536-552) and `lockForVerification` (520-529) do not.
- `update` allows restricting a PENDING link, so the state is reachable.
- The link id can reach the lead through the `GUARDIAN_LINK_REQUESTED` notification, which is sent before the restriction is set.

**What the matrix shows:** it only tests an unrestricted link.

**Fix:** in `lockInSchool`, answer 404 for non-managers when the link is `custodyRestricted`, and add the matrix case.

### M2: platform staff with `school.read` read every school's calendar without a support session (CONFIRMED)

**Endpoints:** `GET /api/v1/calendar?schoolId=` and `GET /api/v1/events/{eventId}`, for the SCHOOL, CAMPUS and GRADE_LEVEL events of any school.
- **Personas:** `SUPPORT_AGENT` and `PLATFORM_LEAD`.
- **What the matrix shows:** nothing. The main suite never runs these personas; their cells are blank on all 1,016 main rows.

**Rule broken:** CLAUDE.md "Platform administration": platform staff see an account only through the audited, time-boxed support view. R__40 describes SUPPORT_AGENT as "read-only for now", but `('SUPPORT_AGENT','school.read')` at PLATFORM scope makes every school visible to `SchoolGate.canSee` (`common/security/SchoolGate.java:36-39`).

**Code path:**
- `calendar/application/CalendarAccess.java:140-147`: with a `schoolId`, `gate.canSee` decides.
- Lines 176-182: anyone who holds `school.read` counts as an administrator of the school.
- The `visible` SQL (~276-279) then shows `scope_type in ('SCHOOL','CAMPUS','GRADE_LEVEL')` events of those schools.
- Parent meetings and CLASS events are not exposed.

**Elsewhere** (PLAUSIBLE, inferred from the `CAMPUS_ADMIN_A` column, which has the same effective permission): the same holders get school summaries (counts), `/platform/schools/{id}`, its configuration and campuses, reference data, period requirements (L5), and empty lists. Library, feed, portfolio, announcements and messaging groups are filtered in SQL and return nothing.

**Fixes:**
- Remove `school.read` from SUPPORT_AGENT, which needs only `platform.users.search` and `platform.support.view`.
- Give PLATFORM_SAFEGUARDING_LEAD a narrower visibility.
- Run all moderation-suite personas in the main suite.

### M3: curriculum evidence and mastery are open to every teacher row of the child's class (CONFIRMED)

**Endpoints:** `GET /api/v1/schools/{s}/curriculum/students/{studentId}/evidence` and `.../mastery`.
- **Personas:** an ASSISTANT teacher of 8A (no persona exists for it), and `TEACHER_SUBJECT_A` for subjects other than Mathematics.
- **What the matrix shows:** 200 for the subject teacher, which is right for the case, but the answer is not narrowed to the teacher's subject.

**Rule broken:** `grading/application/GradingAccess.java` class javadoc: an ASSISTANT never reads marks, and a SUBJECT_TEACHER reads only their own subjects. Evidence rows carry `score_normalized` of published results and the result id.

**Code path:**
- `curriculum/application/Mastery.java:172-198`: `viewerOf` uses `TEACHER_FROM_WITH` (158-164) with an empty `{subjects}` and no `role <> 'ASSISTANT'`.
- That gives `Viewer.STAFF`, which also receives the basis note.
- The write path in the same class (`teachesStudent`, 141-156) already applies both rules.

**Fix:** read with the semantics of `teachesStudent`. Add an ASSISTANT persona and a case for a second subject.

### M4: the finance role reads the family's dispute note (CONFIRMED)

**Endpoint:** `GET /api/v1/platform/tutoring/bookings/{bookingId}`, persona `TUTORING_FINANCE`. The 200 status is right; the body is not.

**Rule broken:**
- `tutoring/README.md` item 10: the note is read "by operations".
- Tutor_Marketplace §3: finance handles refunds and payouts; operations decide disputes.
- The group-dispute twin is operations-only: `TUTORING_FINANCE` gets 403 there.

**Code path:**
- `tutoring/api/PlatformTutoringController.java:64-69` allows MANAGE or FINANCE.
- `tutoring/application/PlatformLessons.get` (129-134) always calls `view(b, true)`.
- `view` (136-147) returns `tutoring_disputes.note`: up to 1,000 characters of the family's words, which may name a child.

**Fix:** set `withNote` only for holders of `platform.tutoring.manage`.

### M5: AR-01 is still open and larger (CONFIRMED)

**Size:** on the 708 cases under `/schools/{schoolId}`:
- `PLATFORM_ADMIN` succeeds on 607, of which 336 are writes.
- `COUNTRY_ADMIN_ET` and `ORG_ADMIN` succeed on 590 each.
- For `PLATFORM_ADMIN`, by module: grading 103, fees 88, timetable 52, attendance 46, portfolio 35, feed 33, people 26, library 23, ID cards 15, lesson plans 13, guardians 11, report cards 11, consent 9.

**New in R__40 since M15b, for the three roles:**
- grading, grading.approve, exams, report cards (issue and sign), lesson plans (read, review, manage);
- library, ID cards, data governance;
- fees. `PLATFORM_ADMIN` also holds record, verify and void, so it alone satisfies the fee two-person rules by acting twice.

**What is missing:** an audit of each read at those scopes.

**The reason given in R__40** is the "no escalation" rule. H2 shows that rule is itself bypassed by `grantAsSystem`.

**Fix:** the owner decision recommended in AR-01 is still open.

### M6: persona gaps hide real rules (CONFIRMED by the absence of cases; each rule below is enforced in code unless noted)

- **No second tutor** (about 45 tutor-side object cases). Ownership is enforced in SQL (`BookingService.tutorGet`, `HomeRequestService.tutorRow`, `GroupClassService.ownClass`, `Payouts.mineOne` and others).
- **No ASSISTANT teacher.** M3 sits in this gap.
- **No second active student of 8A.** Classmate isolation of attempts, submissions and quiz reviews rests on module tests; `QuizAttemptService.own` and `ExamAttemptService.own` are owner-bound.
- **No assessment, quiz or assignment in a subject other than Mathematics.**
- **No PRIVATE or SUBJECT_TEAM question bank.**
- **No bursar or finance-manager persona.** The fee record, verify and void limits and the two-person rules are shown only through `PLATFORM_ADMIN`.
- **The moderation personas never run in the main suite:** `LEAD_A`, `LEAD_B`, `SUPPORT_AGENT`, `PLATFORM_LEAD`, `PLATFORM_MODERATOR`. M2 sits in this gap, as does the messaging review family that both lead roles hold `school.messaging.review` for.
- **No custody-restricted PENDING link** (M1), and no teacher who invites and then verifies (H1).
- **Earlier gaps still open** (AR-03 and AR-04):
  - no administrator of another organization;
  - no withdrawn student;
  - no class on campus A, so `CAMPUS_ADMIN_A` never has a positive class row;
  - no guardian with permission flags off;
  - no school that is not ACTIVE.
- **Media:** the matrix's `GET /media/{id}/url` and `/media/{id}` cases cover only branding, import and report files. No case reads a child's photo (purposes POST, STORY, PORTFOLIO, SUBMISSION, MESSAGE, AVATAR); those rest on `FeedMediaAccessTest`, `PortfolioMediaAccessTest` and `MessageMediaTest`.

---

## Low

- **L1 (CONFIRMED): the restricted adult's identity reaches teachers through invitations.** `GET /schools/{s}/students/{id}/guardian-invitations` gives every inviting teacher the name and masked contact of each invitation, including one whose link later became custody-restricted (`guardians/application/InvitationService.forStudent` 273-281). This is D9 in spirit; it needs an owner decision.
- **L2 (CONFIRMED): the two teacher reads of guardian links disagree.** A verifying lead can list REJECTED and REVOKED links in the queue (`GuardianLinkService.queue` takes any `status`), but `forStudent` shows teachers PENDING and ACTIVE only.
- **L3 (CONFIRMED): a withdrawn mark stays visible as curriculum evidence.** After unpublishing, the evidence remains for the student, the guardian and teachers (`grading/application/AssessmentEvidenceFeed` has no delete; `grading/README.md:98` lists it as an M16b follow-up). This contradicts "unpublished marks are never visible".
- **L4 (CONFIRMED): a child learns whether the tutor directory is on.**
  - `GET /tutors/capabilities` answers 200 to students, with `enabled` (`tutors/application/TutorProfileService.java:116-122`).
  - `POST /tutors/me` answers 403 to students rather than 404.
  - This breaks the rule in the `TutorDirectoryAccess` javadoc and Messaging_Rules R4.6: a child learns nothing about the directory.
- **L5 (CONFIRMED): students read the timetable period requirements.** `GET /schools/{s}/timetable/requirements` is open to every student, and to `school.read` holders. It returns the teacher id for every class and subject (`timetable/api/TimetableSetupController.java:151-157`, `timetable/application/RequirementService.java:29-53`). It should be staff or `school.timetable.manage` only.
- **L6 (CONFIRMED): guardians get 200 on the class gallery and showcase.** `GET /schools/{s}/classes/{c}/portfolio/gallery` and `/featured`, although the API text and Portfolio_Rules P7.4 say they are for class members. Nothing leaks: `PortfolioAudience.viewable` uses `rosterVisibleClasses`, so a guardian sees only their own child.
- **L7 (CONFIRMED): one finance person can complete a group refund below the threshold.** Below `tutoring.refund_second_approval_minor`, the same `TUTORING_FINANCE` user can request, approve and record a group-session refund (`tutoring/application/GroupDisputes.java:316`; `PlatformLessons.java:393-402, 430`). The README documents the threshold; this needs an owner decision.
- **L8 (CONFIRMED): leftovers of earlier items.**
  - AR-02: a rejected operation of a registered sync type still stores the handler's payload (`SyncService` 191-192, 234). Unknown types now store `{}`.
  - AR-05: `POST /platform/users` answers 409 `user.contact_unavailable` for an inactive account in any country (`UserProvisioningService` 111-119). It is an existence oracle, but rate limited.
  - AR-07: an administrator can publish another teacher's draft, while schedule and unschedule stay author-only.
- **L9 (CONFIRMED): two 404/403 exceptions to the convention.**
  - Lesson-plan endpoints answer 404 to school members (students, campus administrator), deliberately (`LessonPlanAccess`). CLAUDE.md's 404/403 rule should name the exception.
  - Teachers and students get 404 on `GET /schools/by-slug/{slug}`.
- **L10 (PLAUSIBLE): DB §5 does not match the code on attendance credentials.** DB §5 says the student, their guardians and `school.idcards.manage`. In the code the class LEAD lists and issues them, and the student gets 403 on their own. The doc and the code should be aligned.

---

## Checked and fine

- **Tenant hiding.** On every `/schools/{schoolId}/**` row, these personas get only 404 or 401: `SCHOOL_ADMIN_B`, `STUDENT_B1`, `COUNTRY_ADMIN_KE`, `PLAIN_USER`, `UNRELATED_ADULT`, `LEAD_B`, and the pending, restricted and revoked guardians. The only 403s for outsiders are on `/platform/schools/{id}/**` and `/platform/billing/schools/{id}/discounts`. Those are platform-permission gates that answer the same for unknown ids, so they are no oracle.
- **Guardians.**
  - The 2xx rows of `GUARDIAN_A1` and `GUARDIAN_OF_A2` concern only their own child, or school-wide filtered lists.
  - Rosters are 404 to guardians.
  - The teacher queue and student link list exclude restricted links.
  - Parent meetings re-check custody restriction in SQL.
- **Object paths.** Student, class and object paths answer 404 to unrelated members. The 403s (credentials, consent, fees, ID cards, transcripts, withdraw) come from permission-first gates that run before any lookup, so they are no oracle (for example `attendance/application/CredentialService.java:553-562`).
- **Staff attendance.** A colleague gets 404 on a record and 403 on lists.
- **Attendance dashboard.** Scoped to classes the teacher teaches.
- **HOME points.** Kept out of the leaderboard, class totals, reports and badges.
- **Ownership checks in SQL:**
  - report jobs (`findOwned`, with a re-check on download);
  - data requests (`requested_by = me`);
  - notifications and push devices;
  - guardian invoices and receipts (`childrenOf` plus VIEW_FEES);
  - payments (payer only);
  - family-side tutoring objects (`booked_by`, `requested_by`, `owner_user_id`).
- **Campus fee reports.** The campus filter is applied in every query.
- **Incidents.** 404 to everybody but the school lead and the platform lead, apart from H2. Platform moderators and administrators get only the separate legal-hold endpoint.
- **Allow-list.** All 19 entries are justified:
  - 15 are in `SecurityConfig` `PUBLIC_AUTH_ENDPOINTS` or `PUBLIC_WEBHOOK_ENDPOINTS`, or are `GET /meta`;
  - 5 `/me/mfa/*` endpoints and `POST /auth/logout-all` act on the caller's own factor or sessions only, with no id in the path;
  - each names its own test class.
- **Endpoints open without sign-in.** Only `GET /policies/{type}`, `POST /invitations/preview`, `GET /safety/emergency-info` and `POST /documents/verify`. The last returns status, type, school name and date only, never a child's name.
- **The 35 "no persona succeeds" endpoints.** Each is an unknown-id or feature-off case. For the `/me/*` ones, ownership is enforced in SQL (above).

## Not covered

- **Response bodies of filtered lists** (AR-09): `/me/*`, `/platform/schools`, role assignments, the class consent summary.
- **Consent withholding of media on read:** module tests only.
- **QR rotation and abuse cases.**
- **SMS and billing services** beyond their class-level `@PreAuthorize`.
- **Analytics SQL.**
- **`SettlementReads.schoolPayout`:** assumed to be school-scoped; not read.
- **The internals of `MessagingPolicy.tutorAccess`:** relied on the matrix's 404s.
- **The online-classroom join paths:** they live in the owning modules, and only the classroom webhook is in this module.
- **The backend test suite was not run**, as instructed.
