<!-- GENERATED FILE: do not edit by hand. Regenerate with `npm run authz:matrix -w school-backend`.
     Source: AuthorizationMatrixTest (apps/backend/src/test/java/com/nemaz/school/authorization). -->

# Authorization matrix

Generated from `AuthorizationMatrixTest`: every case calls one endpoint as every persona and the test asserts the status
listed here, so this document is what the code **does**, not what anybody hoped. Regenerate with
`npm run authz:matrix -w school-backend` (or run `AuthorizationMatrixTest` with `-Dmatrix.write=true`); the test fails when the
committed file is out of date. The same data as a full grid (one column per persona) is in
[`authorization_matrix.csv`](authorization_matrix.csv).

## Summary

| | Count |
|---|---:|
| HTTP endpoints under `/api` (from the Spring handler mappings) | 523 |
| Endpoints with at least one matrix case | 512 |
| Endpoints outside the matrix on the justified allow-list | 11 |
| Endpoints whose cases expect no persona to succeed (denial or not-found rows only) | 23 |
| Matrix cases | 580 (534 in the main suite, 46 in the moderation and safeguarding suite) |
| Personas | 27 (22 fixture personas, 5 more in the moderation suite) plus the anonymous caller |

## How to read the tables

- **401**: no valid sign-in (and the suspended account). **403**: signed in, the school or object is visible to the
  caller, but the permission is missing. **404**: the caller must not learn that the school, class or object exists (tenant
  hiding) or the object does not exist. **409/422/400**: the caller passed authorization and the request itself was refused.
- Each cell lists the personas that get a status other than the most common one; **all others** is exact (the legend below
  names every persona of the suite). The anonymous caller is shown separately.
- A case that sends an unknown id on purpose (to prove the permission check comes first) shows 404 for the allowed
  personas: the **Endpoints whose cases expect no persona to succeed** list at the end names them; their success path is
  asserted in the module tests.

## Personas

| Persona | Role | Scope | School membership / link |
|---|---|---|---|
| `PLATFORM_ADMIN` | PLATFORM_ADMIN | platform | none |
| `COUNTRY_ADMIN_ET` | COUNTRY_ADMIN | country ET (the country of schools A and B and of the organization) | none |
| `COUNTRY_ADMIN_KE` | COUNTRY_ADMIN | country KE (school KE only) | none |
| `ORG_ADMIN` | ORGANIZATION_ADMIN | the fixture organization, which owns schools A and B | none |
| `SCHOOL_ADMIN_A` | SCHOOL_ADMIN | school A | none (a role, not a staff row) |
| `SCHOOL_ADMIN_B` | SCHOOL_ADMIN | school B (the other school's administrator) | none |
| `CAMPUS_ADMIN_A` | CAMPUS_ADMIN | campus A of school A | none |
| `PLAIN_USER` | none | none | none (an active account with no role) |
| `SUSPENDED_USER` | none | none | account SUSPENDED: every call is 401 |
| `TEACHER_LEAD_A` | none | none | ACTIVE teacher of school A; LEAD of class 8A |
| `TEACHER_SUBJECT_A` | none | none | ACTIVE teacher of school A; SUBJECT_TEACHER (Mathematics) of class 8A |
| `TEACHER_OTHER_A` | none | none | ACTIVE teacher of school A; LEAD of class 7B (not of 8A) |
| `STUDENT_A1` | none | none | managed student of school A, ACTIVE in class 8A |
| `STUDENT_A2` | none | none | managed student of school A, ACTIVE in class 7B |
| `STUDENT_FORMER_A` | none | none | managed student of school A whose class 8A row is FORMER (left) |
| `STUDENT_B1` | none | none | managed student of school B, ACTIVE in class 9B |
| `GUARDIAN_A1` | none | none | guardian of A1: link ACTIVE, not custody-restricted |
| `GUARDIAN_PENDING_A1` | none | none | guardian of A1: link PENDING (not verified) |
| `GUARDIAN_RESTRICTED_A1` | none | none | guardian of A1: link ACTIVE but custody-restricted |
| `GUARDIAN_REVOKED_A1` | none | none | guardian of A1: link REVOKED |
| `GUARDIAN_OF_A2` | none | none | guardian of A2: link ACTIVE (a guardian of another child of the same school) |
| `UNRELATED_ADULT` | none | none | active account, no role, no link to any child |
| `LEAD_A` | SAFEGUARDING_LEAD | school A | ACTIVE support staff of school A (moderation cases only) |
| `LEAD_B` | SAFEGUARDING_LEAD | school B | ACTIVE support staff of school B (moderation cases only) |
| `PLATFORM_MODERATOR` | PLATFORM_MODERATOR | platform | none (moderation cases only) |
| `SUPPORT_AGENT` | SUPPORT_AGENT | platform | none (moderation cases only) |
| `PLATFORM_LEAD` | PLATFORM_SAFEGUARDING_LEAD | platform | none (moderation cases only) |
| anonymous | no token | | |

## Endpoints by module

### academic

38 of 38 endpoints have a matrix case; 40 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/me/classes` | GET my classes | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/academic-years` | GET academic years | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/academic-years` | POST academic year | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/academic-years/{yearId}` | DELETE academic year | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/academic-years/{yearId}` | GET academic year | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/academic-years/{yearId}` | PATCH academic year | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/academic-years/{yearId}/make-current` | POST make year current | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/academic-years/{yearId}/periods` | GET periods | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/academic-years/{yearId}/periods` | POST period | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/academic-years/{yearId}/periods/{periodId}` | DELETE period | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/academic-years/{yearId}/periods/{periodId}` | PATCH period | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes` | GET classes (filtered to what the caller may see) | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes` | POST class | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/classes/{classId}` | DELETE empty class | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}` | GET class 7B | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_OTHER_A`, `STUDENT_A2`, `GUARDIAN_OF_A2`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET class 8A | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/classes/{classId}` | PATCH class 8A | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/archive` | POST archive class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/group-sets` | POST class group set | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/groups` | GET class groups | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/groups` | POST class group | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/classes/{classId}/groups/{groupId}` | DELETE class group | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/classes/{classId}/groups/{groupId}` | PATCH class group | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/restore` | POST restore class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/students` | GET class 7B students | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_OTHER_A`, `STUDENT_A2`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET class students | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/students` | POST class students | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/classes/{classId}/students/{studentId}` | DELETE class student | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/students/{studentId}/move` | POST move class student | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/teachers` | GET class teachers | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/teachers` | POST class teacher | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/classes/{classId}/teachers/{classTeacherId}` | DELETE class teacher (the subject teacher's own row) | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/grade-levels` | GET grade levels | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/grade-levels` | POST grade level | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/grade-levels/{gradeId}` | DELETE grade level | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/grade-levels/{gradeId}` | PATCH grade level | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/subjects` | GET subjects | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/subjects` | POST subject | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/subjects/{subjectId}` | DELETE subject | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/subjects/{subjectId}` | PATCH subject | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |

### analytics

2 of 2 endpoints have a matrix case; 3 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/platform/analytics/release-gates` | GET the platform release-gate analytics | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | GET the platform release-gate analytics of one school | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/analytics/summary` | GET a school's analytics summary | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`, `LEAD_A`, `SUPPORT_AGENT`, `PLATFORM_LEAD`<br>**404**: all others<br>anonymous **401** |

### attendance

44 of 44 endpoints have a matrix case; 52 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `POST /api/v1/schools/{schoolId}/absence-reports/{reportId}/acknowledge` | POST acknowledge absence report | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/absence-reports/{reportId}/cancel` | POST cancel absence report | **200**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/absence-reports/{reportId}/decline` | POST decline absence report | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/attendance/credentials` | GET school attendance credentials | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/attendance/dashboard` | GET attendance dashboard | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/attendance/methods` | GET attendance methods | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/attendance/period-report` | GET attendance period report of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | GET attendance period report of the school | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/attendance/period-report.csv` | GET attendance period report CSV of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | GET attendance period report CSV of the school | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}` | GET class QR session | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | GET staff QR session | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/check-ins` | POST check in to a class QR session | **200**: `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**409**: `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| ″ | POST check in to a staff QR session | **200**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/check-ins/{checkinId}` | DELETE class QR check-in | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/close` | POST close class QR session | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | POST close staff QR session | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/codes` | GET class QR session codes | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | GET staff QR session codes | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/attendance/report` | GET attendance report of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | GET attendance report of the school | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/attendance/report.csv` | GET attendance report CSV of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | GET attendance report CSV of the school | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/absence-reports` | GET class absence reports | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/attendance` | GET class roll | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/classes/{classId}/attendance` | PUT class roll | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/attendance-credentials` | POST class attendance credential sheet | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/attendance/qr-sessions` | POST open class QR session | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/attendance/scans` | POST scan a student card | **401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff-attendance/days/{date}` | GET staff attendance day | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/staff-attendance/days/{date}` | PUT staff attendance day | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff-attendance/me` | GET my staff attendance | **200**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/staff-attendance/qr-sessions` | POST open staff QR session | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff-attendance/records` | GET staff attendance records | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff-attendance/records/{recordId}` | GET staff attendance record | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/staff-attendance/records/{recordId}/corrections` | POST staff attendance correction | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff-attendance/reports/daily` | GET staff attendance daily | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff-attendance/reports/daily.csv` | GET staff attendance daily.csv | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff-attendance/reports/monthly` | GET staff attendance monthly | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff-attendance/reports/monthly.csv` | GET staff attendance monthly.csv | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/staff-attendance/scans` | POST scan a staff card | **401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff/{staffId}/attendance-credentials` | GET staff attendance credentials | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/staff/{staffId}/attendance-credentials` | POST issue staff attendance credential | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/staff/{staffId}/attendance-credentials/reissue` | POST reissue staff attendance credential | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/staff/{staffId}/attendance-credentials/revoke` | POST revoke staff attendance credential | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/absence-reports` | GET student absence reports | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/absence-reports` | POST absence report | **201**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/attendance` | GET student attendance history | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/attendance-credentials` | GET student attendance credentials | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/attendance-credentials` | POST issue student attendance credential | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/attendance-credentials/reissue` | POST reissue student attendance credential | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/attendance-credentials/revoke` | POST revoke student attendance credential | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |

### audit

2 of 2 endpoints have a matrix case; 2 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/platform/audit-logs` | GET audit logs | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/audit-logs/counts` | GET audit counts per action | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |

### authorization

3 of 3 endpoints have a matrix case; 4 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/platform/role-assignments` | GET role assignments of a user | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `COUNTRY_ADMIN_KE`, `ORG_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/role-assignments` | POST PLATFORM_ADMIN | **201**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | POST SCHOOL_ADMIN of school A | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/platform/role-assignments/{id}` | DELETE a school A role assignment | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |

### calendar

12 of 12 endpoints have a matrix case; 28 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/calendar` | GET calendar | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| ″ | GET calendar of school A | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `DELETE /api/v1/events/{eventId}` | DELETE cancelled class event | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | DELETE cancelled school event | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| ″ | DELETE personal event | **204**: `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/events/{eventId}` | GET class event | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET parent meeting | **200**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET personal event | **200**: `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET school event | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `PATCH /api/v1/events/{eventId}` | PATCH class event | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | PATCH parent meeting | **200**: `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | PATCH personal event | **200**: `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | PATCH school event | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/events/{eventId}/cancel` | POST cancel class event | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | POST cancel parent meeting | **200**: `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | POST cancel school event | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/events/{eventId}/occurrences/{occurrenceId}` | DELETE one occurrence's exception | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/events/{eventId}/occurrences/{occurrenceId}` | PATCH one occurrence | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/events/{eventId}/occurrences/{occurrenceId}/cancel` | POST cancel one occurrence | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/events/{eventId}/rsvp` | PUT answer a parent meeting | **200**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`<br>**404**: all others<br>anonymous **401** |
| ″ | PUT answer a school event | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/me/events` | POST personal event | **401**: `SUSPENDED_USER`<br>**201**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/events` | POST campus event | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| ″ | POST class event (lead, managers) | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | POST grade event | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| ″ | POST parent meeting (teachers of the student) | **201**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| ″ | POST school-wide event | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/events/capabilities` | GET calendar capabilities | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |

### communications

23 of 23 endpoints have a matrix case; 26 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/me/announcements` | GET my announcements | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/me/announcements/summary` | GET my announcement summary | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/me/communication-channels` | GET my communication channels | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `PUT /api/v1/me/communication-channels` | PUT my communication channels | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/announcements` | GET school announcements | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/announcements` | POST announcement to a class | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | POST school-wide announcement | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| ″ | POST urgent announcement needs the urgent permission | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/announcements/authored` | GET authored announcements | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/announcements/capabilities` | GET announcement capabilities | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/announcements/{announcementId}` | DELETE draft announcement | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/announcements/{announcementId}` | GET announcement (draft: author and managers only) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET announcement (published) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/announcements/{announcementId}` | PATCH announcement (author and managers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/announcements/{announcementId}/acknowledge` | POST acknowledge announcement | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/announcements/{announcementId}/preview` | GET announcement audience preview | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/announcements/{announcementId}/publish` | POST publish announcement | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/announcements/{announcementId}/read` | POST mark announcement read | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/announcements/{announcementId}/remind` | POST remind the unacknowledged | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/announcements/{announcementId}/report` | GET announcement report | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/announcements/{announcementId}/report.csv` | GET announcement report CSV | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/announcements/{announcementId}/report/recipients` | GET announcement report recipients | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/announcements/{announcementId}/revisions` | GET announcement revisions | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/announcements/{announcementId}/schedule` | POST schedule announcement | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/announcements/{announcementId}/unschedule` | POST unschedule announcement | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/announcements/{announcementId}/withdraw` | POST withdraw announcement | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |

### consent

12 of 12 endpoints have a matrix case; 13 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/me/consents` | GET my consents | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/me/consents` | POST consent for child A1 (guardians who may give consent) | **201**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | POST my own TERMS acceptance | **401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`, `STUDENT_B1`<br>**201**: all others<br>anonymous **401** |
| `GET /api/v1/policies/{policyType}` | GET policy text (public) | **200**: every persona<br>anonymous **200** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/consent-summary` | GET class 8A consent summary | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/policies` | GET school policies | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/policies` | POST school policy | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/policies/{documentId}` | PUT school policy | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/policies/{documentId}/versions` | POST school policy version | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/policies/{documentId}/versions/{versionId}` | PUT school policy version | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/policies/{documentId}/versions/{versionId}/publish` | POST publish school policy version | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/consents` | GET student A1 consents | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/consents` | POST paper consent | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |

### curriculum

8 of 8 endpoints have a matrix case; 8 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/platform/curriculum/versions` | GET platform curriculum versions | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/curriculum/capabilities` | GET curriculum capabilities | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/curriculum/objectives/search` | GET curriculum objective search | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/curriculum/versions` | GET curriculum versions of a school | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/curriculum/versions/{versionId}/levels` | GET curriculum levels | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/curriculum/versions/{versionId}/objectives` | GET curriculum objectives of a topic | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/curriculum/versions/{versionId}/subjects` | GET curriculum subjects | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/curriculum/versions/{versionId}/topics` | GET curriculum topics | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |

### engagement

26 of 26 endpoints have a matrix case; 31 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/schools/{schoolId}/activity-templates` | GET activity templates | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/activity-templates` | POST activity template | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/activity-templates/{templateId}` | DELETE activity template (owner or points manager) | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/activity-templates/{templateId}` | GET activity template | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/activity-templates/{templateId}` | PATCH activity template (owner or points manager) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/badges` | GET badges | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/badges` | POST badge | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/badges/{badgeId}` | PATCH badge | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/leaderboard` | GET class leaderboard (off by default) | **401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | GET class leaderboard (switched on): never for guardians | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/point-categories` | POST class point category | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/classes/{classId}/point-categories/{categoryId}` | PATCH class point category | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/points` | GET class points overview | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/points/awards` | POST class points award | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/point-categories` | GET point categories | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| ″ | GET point categories of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/point-categories` | POST point category | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/point-categories/{categoryId}` | PATCH point category | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/points/awards` | POST school-wide points award | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/points/batches/{batchId}/reverse` | POST reverse a point batch | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/points/report` | GET points report of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | GET points report of the school | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/points/report.csv` | GET points report CSV of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | GET points report CSV of the school | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/points/transactions/{transactionId}/reverse` | POST reverse a point transaction | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/badges` | POST manual badge | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/home-point-categories` | GET home point categories | **200**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/home-points` | POST home points | **201**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/points` | GET student points | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/points/transactions` | GET student HOME point transactions: family only | **200**: `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| ″ | GET student point transactions | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |

### feed

41 of 41 endpoints have a matrix case; 41 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/me/feed` | GET my feed | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/me/stories` | GET my stories | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/contributions` | POST contribution (off by default) | **401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/feed` | GET class feed | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/posts` | POST class post | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/stories` | GET class stories | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/stories` | POST class story | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/contributions/pending` | GET pending contributions of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/contributions/{postId}/approve` | POST approve contribution | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/contributions/{postId}/reject` | POST reject contribution | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/feed` | GET school feed | **401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/feed/capabilities` | GET feed capabilities | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/my-posts` | GET my posts | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts` | POST school post | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/posts/{postId}` | DELETE post (author or moderator) | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/posts/{postId}` | GET post | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/posts/{postId}` | PATCH post (author only) | **200**: `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/archive` | POST archive post | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/posts/{postId}/comments` | GET comments | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/comments` | POST comment | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/posts/{postId}/comments/{commentId}` | DELETE comment (author or moderator) | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/comments/{commentId}/hide` | POST hide comment (moderators) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/comments/{commentId}/translation` | POST comment translation (off by default) | **401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/comments/{commentId}/unhide` | POST unhide comment (moderators) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/hide` | POST hide post (moderators) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/posts/{postId}/pin` | DELETE unpin post | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/posts/{postId}/pin` | PUT pin post | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/publish` | POST publish a draft (author or moderator) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/posts/{postId}/reaction` | DELETE reaction | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/posts/{postId}/reaction` | PUT reaction | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/report` | POST report post | **202**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/schedule` | POST schedule a draft (author only) | **200**: `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/translation` | POST translation (off by default) | **401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/unhide` | POST unhide post (moderators) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/unschedule` | POST unschedule (author only) | **200**: `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/view` | POST seen | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/stories` | GET school stories | **401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/stories` | POST school story | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/stories/{storyId}` | DELETE story (author or moderator) | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/stories/{storyId}` | GET story | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/stories/{storyId}/view` | POST story view | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |

### governance

20 of 20 endpoints have a matrix case; 20 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/me/data-requests` | GET my data requests | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/me/data-requests` | POST my data request (export of my own data) | **401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`, `STUDENT_B1`<br>**201**: all others<br>anonymous **401** |
| `GET /api/v1/me/data-requests/{requestId}` | GET a (somebody else's) data request | **401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/me/data-requests/{requestId}/cancel` | POST cancel a (somebody else's) data request | **401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/me/data-requests/{requestId}/export` | GET the export of a (somebody else's) data request | **401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/platform/data-governance/legal-holds` | GET platform legal holds | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/data-governance/legal-holds` | POST platform legal hold | **201**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/data-governance/legal-holds/{holdId}/release` | POST release a legal hold (platform) | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/data-governance/requests` | GET platform data requests | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/data-governance/requests/{requestId}` | GET a platform data request | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/data-governance/requests/{requestId}/decision` | POST platform decision on a data request | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/data-governance/retention-policies` | GET retention policies | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/data-governance/retention-policies` | PUT a school's retention policy | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/platform/data-governance/retention-policies/{policyId}` | DELETE a country retention policy | **204**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/data-governance/legal-holds` | GET school legal holds | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/data-governance/legal-holds` | POST school legal hold | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/data-governance/legal-holds/{holdId}/release` | POST release a school legal hold | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/data-governance/requests` | GET school data requests | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/data-governance/requests/{requestId}/decision` | POST school decision on a data request | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/data-governance/retention-policies` | GET school retention policies | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |

### grading

34 of 34 endpoints have a matrix case; 34 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/schools/{schoolId}/classes/{classId}/assessments` | GET assessments of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/assessments` | POST assessment in a class | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}` | DELETE assessment | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}` | GET assessment | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}` | PATCH assessment | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/objectives` | GET assessment objectives | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/objectives` | PUT assessment objectives | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/publish` | POST publish assessment results | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/results` | GET assessment results | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/results` | PUT assessment results | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/assessments/{assessmentId}/unpublish` | POST unpublish assessment results (managers only) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/gradebook` | GET gradebook of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/period-grades` | GET period grades of a class | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/period-grades/compute` | POST compute period grades | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/period-grades/publish` | POST publish period grades | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/period-grades/unpublish` | POST unpublish period grades (managers only) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/classes/{classId}/period-grades/{periodGradeId}/comment` | PUT comment on a period grade | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/classes/{classId}/period-grades/{periodGradeId}/override` | DELETE the override of a period grade | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/classes/{classId}/period-grades/{periodGradeId}/override` | PUT override a period grade | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/grading/capabilities` | GET grading capabilities | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/grading/period-grades` | GET published period grades of a child | **200**: `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/grading/results` | GET published results of a child | **200**: `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/grading/rubrics` | GET grading rubrics | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/grading/rubrics` | POST grading rubric (teachers and managers) | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/grading/rubrics/{rubricId}` | DELETE grading rubric (its owner and managers) | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/grading/rubrics/{rubricId}` | GET grading rubric | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/grading/rubrics/{rubricId}` | PUT grading rubric (its owner and managers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/grading/schemes` | GET grading schemes | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/grading/schemes` | POST grading scheme | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/grading/schemes/from-template/{templateId}` | POST copy a grading scheme template | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/grading/schemes/{schemeId}` | DELETE grading scheme | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/grading/schemes/{schemeId}` | GET grading scheme | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/grading/schemes/{schemeId}` | PUT grading scheme | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/grading/schemes/{schemeId}/default` | POST make a grading scheme the default | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |

### guardians

14 of 14 endpoints have a matrix case; 14 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `POST /api/v1/invitations/preview` | POST invitation preview (public) | **200**: every persona<br>anonymous **200** |
| `GET /api/v1/me/children` | GET my children | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/me/guardian-links` | POST redeem an invitation while signed in | **401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`, `STUDENT_B1`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/parent-codes` | POST parent codes | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/guardian-invitations/{invitationId}/revoke` | POST revoke guardian invitation | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/guardian-links` | GET guardian link queue | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/guardian-links/{linkId}` | PATCH guardian link | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/guardian-links/{linkId}/approve` | POST approve guardian link | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/guardian-links/{linkId}/reject` | POST reject guardian link | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/guardian-links/{linkId}/revoke` | POST revoke guardian link | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/guardian-invitations` | GET guardian invitations | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/guardian-invitations` | POST guardian invitation | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/guardians` | GET student A1 guardians | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/guardians` | POST student guardian (created by the school) | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |

### identity

12 of 21 endpoints have a matrix case; 12 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/me` | GET /me | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `PATCH /api/v1/me` | PATCH /me (own profile) | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `DELETE /api/v1/me/avatar` | DELETE my avatar | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `PUT /api/v1/me/avatar` | PUT my avatar (unknown media) | **401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/me/password` | PUT /me/password (weak password: refused for every signed-in persona) | **401**: `SUSPENDED_USER`<br>**400**: all others<br>anonymous **401** |
| `POST /api/v1/platform/users` | POST user | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `COUNTRY_ADMIN_KE`, `ORG_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/users/lookup` | POST user lookup | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `COUNTRY_ADMIN_KE`, `ORG_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/users/search` | POST search one account | **200**: `PLATFORM_ADMIN`, `PLATFORM_MODERATOR`, `SUPPORT_AGENT`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/users/{id}` | GET user by id | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `COUNTRY_ADMIN_KE`, `ORG_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/users/{userId}/lock` | POST lock an account | **200**: `PLATFORM_ADMIN`, `PLATFORM_MODERATOR`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/users/{userId}/lock-history` | GET an account's lock history | **200**: `PLATFORM_ADMIN`, `PLATFORM_MODERATOR`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/users/{userId}/unlock` | POST unlock an account | **200**: `PLATFORM_ADMIN`, `PLATFORM_MODERATOR`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |

### imports

18 of 18 endpoints have a matrix case; 20 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/schools/{schoolId}/imports` | GET imports | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/imports` | POST import | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| ″ | POST import from a file that is being scanned | **401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |
| ″ | POST import from a quarantined file | **401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/imports/mapping-profiles` | GET import mapping profiles | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/imports/mapping-profiles` | POST import mapping profile | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/imports/mapping-profiles/{profileId}` | DELETE import mapping profile | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/imports/mapping-profiles/{profileId}` | PUT import mapping profile | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/imports/templates/{importType}` | GET import template | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/imports/types` | GET import types | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/imports/{importId}` | DELETE import | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/imports/{importId}` | GET import | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/imports/{importId}/cancel` | POST cancel import | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/imports/{importId}/commit` | POST import commit (changed since the dry run) | **401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/imports/{importId}/dry-run` | POST import dry run | **202**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/imports/{importId}/error-report` | GET import error report | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/imports/{importId}/mapping` | PUT import mapping | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/imports/{importId}/preview` | GET import preview | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/imports/{importId}/rows` | GET import rows | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/imports/{importId}/rows/{rowId}/resolve` | POST resolve import row | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |

### media

6 of 6 endpoints have a matrix case; 17 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/media/policies` | GET media policies | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/media/uploads` | POST AVATAR upload | **401**: `SUSPENDED_USER`<br>**201**: all others<br>anonymous **401** |
| ″ | POST BRANDING upload for school A | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | POST BRANDING upload for the organization | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | POST upload for a portfolio (students and teachers of the school) | **201**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | POST upload for a purpose without a policy | **401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/media/{id}` | DELETE branding media | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/media/{id}` | GET READY branding media | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| ″ | GET import file being scanned (uploader and managers only) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET pending branding media (uploader and managers only) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET quarantined import file (uploader and managers only) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/media/{id}/complete` | POST complete for somebody else's media | **200**: `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/media/{id}/url` | GET branding media original url | **401**: `SUSPENDED_USER`<br>**400**: all others<br>anonymous **401** |
| ″ | GET branding media url | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| ″ | GET preview url of an import file being scanned | **401**: `SUSPENDED_USER`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |
| ″ | GET url of a quarantined import file | **401**: `SUSPENDED_USER`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |
| ″ | GET url of an import file being scanned | **401**: `SUSPENDED_USER`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |

### messaging

37 of 37 endpoints have a matrix case; 41 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/conversations/{conversationId}` | GET conversation | **200**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/conversations/{conversationId}` | PATCH conversation settings | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/approve` | POST approve student group | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/leave` | POST leave direct conversation (never allowed) | **401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | POST leave group | **204**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/conversations/{conversationId}/members` | GET conversation members | **200**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/members` | POST add group members | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/members/{memberId}/remove` | POST remove group member | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/conversations/{conversationId}/messages` | GET messages | **200**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/messages` | POST send message | **201**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/conversations/{conversationId}/messages/{messageId}` | DELETE own message | **204**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/conversations/{conversationId}/messages/{messageId}` | GET one message | **200**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/conversations/{conversationId}/messages/{messageId}` | PATCH edit own message | **200**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/messages/{messageId}/hide` | POST hide message | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/conversations/{conversationId}/messages/{messageId}/reaction` | DELETE message reaction | **200**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/conversations/{conversationId}/messages/{messageId}/reaction` | PUT message reaction | **200**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/messages/{messageId}/report` | POST report message | **204**: `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**409**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/messages/{messageId}/translation` | POST translate message | **401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/messages/{messageId}/unhide` | POST unhide message | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/conversations/{conversationId}/mute` | DELETE mute conversation | **204**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/conversations/{conversationId}/mute` | PUT mute conversation | **200**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/read` | POST mark conversation read | **204**: `TEACHER_LEAD_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/conversations/{conversationId}/reject` | POST reject student group | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/me/blocks` | GET my blocks | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/me/blocks` | POST block a member | **201**: `TEACHER_LEAD_A`, `STUDENT_A1`<br>**400**: `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/me/blocks/{blockId}` | DELETE a block of the caller | **204**: `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/me/conversations` | GET my conversations | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/me/messaging/unread-count` | GET my messaging unread count | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/me/scheduled-messages` | GET my scheduled messages | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/messaging/capabilities` | GET messaging capabilities | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/messaging/contacts` | GET messaging contacts of a child | **200**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/messaging/conversations/direct` | POST start parent-teacher conversation | **201**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| ″ | POST start teacher-guardian conversation | **201**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| ″ | POST start teacher-student conversation | **201**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/messaging/groups` | GET group conversations | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/messaging/groups` | POST create class conversation | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | POST create school conversation (moderators only) | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/messaging/review/blocks` | GET students' blocks of adults | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/messaging/review/conversations` | GET reviewable conversations | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/messaging/review/conversations/{conversationId}/read` | POST review a conversation | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/messaging/review/reports` | GET message reports | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |

### moderation

14 of 14 endpoints have a matrix case; 16 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/moderation/cases/{caseId}` | GET a case | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/moderation/cases/{caseId}/assign` | POST assign a case | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/moderation/cases/{caseId}/content` | GET the case-bound content | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/moderation/cases/{caseId}/decision` | POST decide a case | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/moderation/cases/{caseId}/legal-hold` | PUT case legal hold | **200**: `PLATFORM_ADMIN`, `LEAD_A`, `PLATFORM_MODERATOR`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/moderation/cases/{caseId}/lift-suspension` | POST lift a suspension | **401**: `SUSPENDED_USER`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/moderation/cases/{caseId}/priority` | PUT case priority (leads only) | **200**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/moderation/cases/{caseId}/refer-up` | POST refer a case up | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/moderation/cases/{caseId}/reopen` | POST reopen a case | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/moderation/cases/{caseId}/restore` | POST restore hidden content | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/moderation/reports` | POST report a portfolio item | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**409**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| ″ | POST report a post | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**409**: `TEACHER_LEAD_A`<br>**404**: all others<br>anonymous **401** |
| ″ | POST report an announcement | **201**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**409**: `TEACHER_LEAD_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/platform/moderation/cases` | GET the platform moderation queue | **200**: `PLATFORM_ADMIN`, `PLATFORM_MODERATOR`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/safety/emergency-info` | GET emergency information (public) | **200**: every persona<br>anonymous **200** |
| `GET /api/v1/schools/{schoolId}/moderation/cases` | GET the school's moderation queue | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`, `SUPPORT_AGENT`<br>**404**: all others<br>anonymous **401** |

### notifications

12 of 12 endpoints have a matrix case; 12 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/me/notification-preferences` | GET notification preferences | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `PUT /api/v1/me/notification-preferences` | PUT notification preferences | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/me/notification-settings` | GET notification settings | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `PUT /api/v1/me/notification-settings` | PUT notification settings | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/me/push-devices` | POST push device | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `DELETE /api/v1/me/push-devices/{id}` | DELETE a (somebody else's) push device | **401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/notifications` | GET notifications | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/notifications/read-all` | POST mark all notifications read | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/notifications/test` | POST test notification | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/notifications/unread-count` | GET unread notification count | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/notifications/{id}/archive` | POST archive a (somebody else's) notification | **401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/notifications/{id}/read` | POST mark a (somebody else's) notification read | **401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |

### payments

4 of 5 endpoints have a matrix case; 4 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `POST /api/v1/payments` | POST start a payment | **201**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/payments/{paymentId}` | GET a payment (payer only) | **200**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/payments/{paymentId}/confirm` | POST confirm a payment (payer only) | **200**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/platform/payments/reconciliation.csv` | GET payment reconciliation report | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |

### people

16 of 16 endpoints have a matrix case; 19 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `POST /api/v1/schools/{schoolId}/classes/{classId}/login-codes` | POST class login codes | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/classes/{classId}/login-codes/{codeId}` | DELETE class login code | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff` | GET staff | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/staff` | POST staff | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/staff/{staffId}` | GET one staff member | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/staff/{staffId}` | PATCH staff | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/staff/{staffId}/deactivate` | POST deactivate staff | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students` | GET students | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students` | POST student (no class) | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| ″ | POST student into class 8A | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}` | GET student A1 | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET student A2 | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_OTHER_A`, `STUDENT_A2`, `GUARDIAN_OF_A2`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/students/{studentId}` | PATCH own avatar (student A1) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| ″ | PATCH student A1 | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/login-codes` | GET student login codes | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/login-codes/revoke` | POST revoke student login codes | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/password` | POST student password (school setting is off) | **401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/withdraw` | POST withdraw student | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/summary` | GET school summary | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `CAMPUS_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |

### platformadmin

6 of 6 endpoints have a matrix case; 6 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/platform/health/overview` | GET the system health overview | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/support/sessions` | GET the support session oversight list | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/support/sessions` | POST open a support session | **201**: `PLATFORM_ADMIN`, `SUPPORT_AGENT`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/support/sessions/mine` | GET my open support sessions | **200**: `PLATFORM_ADMIN`, `SUPPORT_AGENT`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/support/sessions/{sessionId}/account` | GET the support view of a session | **200**: `SUPPORT_AGENT`<br>**401**: `SUSPENDED_USER`<br>**404**: `PLATFORM_ADMIN`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/support/sessions/{sessionId}/close` | POST close a support session | **204**: `SUPPORT_AGENT`<br>**401**: `SUSPENDED_USER`<br>**404**: `PLATFORM_ADMIN`<br>**403**: all others<br>anonymous **401** |

### portfolio

24 of 24 endpoints have a matrix case; 26 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/me/portfolio` | GET my children's portfolio | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/portfolio/gallery` | GET the class gallery | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/portfolio/quick-capture` | POST quick-capture a portfolio item (the class's teachers) | **201**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/classes/{classId}/portfolio/review-queue` | GET the review queue of a class (reviewers; members who see the class get 403) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/portfolio/capabilities` | GET the portfolio capabilities | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/portfolio/gallery` | GET the school gallery (members of the school, not guardians) | **401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `GUARDIAN_A1`, `GUARDIAN_OF_A2`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/portfolio/items` | POST create portfolio item (students of the school only) | **201**: `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/portfolio/items/{itemId}` | DELETE a submitted item (its student or a reviewer) | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/portfolio/items/{itemId}` | GET a submitted item (the student and reviewers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET an approved guardian-level item (adds the guardian) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET an archived item (the student and reviewers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/portfolio/items/{itemId}` | PATCH a draft (its student only; a draft is invisible to everybody else) | **200**: `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/portfolio/items/{itemId}/archive` | POST archive an approved item (its student or a reviewer) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/portfolio/items/{itemId}/comments` | GET comments of an approved item | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/portfolio/items/{itemId}/comments` | POST a comment | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/portfolio/items/{itemId}/comments/{commentId}` | DELETE a comment (its author only) | **204**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**403**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/portfolio/items/{itemId}/comments/{commentId}/hide` | POST hide a comment (reviewers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/portfolio/items/{itemId}/featured` | DELETE the featured mark (reviewers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/portfolio/items/{itemId}/featured` | PUT feature an approved item (reviewers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/portfolio/items/{itemId}/history` | GET the history of an item (the student and reviewers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/portfolio/items/{itemId}/review` | POST review a submitted item (reviewers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/portfolio/items/{itemId}/share-to-story` | POST share to the class story (deferred: reviewers are told it is not eligible, nobody else is) | **401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`, `GUARDIAN_A1`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/portfolio/items/{itemId}/submit` | POST submit a draft | **200**: `STUDENT_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/portfolio/items/{itemId}/unarchive` | POST unarchive (reviewers) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `STUDENT_A1`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/portfolio/mine` | GET my portfolio items | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/students/{studentId}/portfolio` | GET the portfolio of a student | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |

### realtime

1 of 1 endpoints have a matrix case; 1 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `POST /api/v1/realtime/tickets` | POST realtime ticket | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |

### reference

3 of 3 endpoints have a matrix case; 3 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/reference/countries` | GET /reference/countries | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/reference/countries/{code}/administrative-areas` | GET /reference/countries/{code}/administrative-areas | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/reference/languages` | GET /reference/languages | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |

### safeguarding

16 of 16 endpoints have a matrix case; 16 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/platform/safeguarding/incidents` | GET the platform's incidents | **200**: `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/safeguarding/incidents/{incidentId}/legal-hold` | PUT platform incident legal hold | **200**: `PLATFORM_ADMIN`, `PLATFORM_MODERATOR`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/safeguarding/incidents/{incidentId}` | GET an incident's metadata | **200**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/safeguarding/incidents/{incidentId}/assign` | POST assign an incident | **400**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/safeguarding/incidents/{incidentId}/guardian-informed` | POST record guardians informed | **200**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/safeguarding/incidents/{incidentId}/legal-hold` | PUT incident legal hold | **200**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/safeguarding/incidents/{incidentId}/notes` | POST add an incident note | **201**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/safeguarding/incidents/{incidentId}/open` | POST open an incident | **200**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/safeguarding/incidents/{incidentId}/referral` | POST record a referral | **200**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/safeguarding/incidents/{incidentId}/status` | POST change an incident's status | **200**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/safeguarding/capability` | GET safeguarding capability | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`, `LEAD_A`, `SUPPORT_AGENT`, `PLATFORM_LEAD`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/safeguarding/concerns` | POST raise a concern (active staff) | **201**: `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/safeguarding/incidents` | GET the school's incidents | **200**: `LEAD_A`, `PLATFORM_LEAD`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/safeguarding/leads` | GET safeguarding leads | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`, `LEAD_A`, `SUPPORT_AGENT`, `PLATFORM_LEAD`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/safeguarding/leads` | POST designate a safeguarding lead | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`, `LEAD_A`, `SUPPORT_AGENT`, `PLATFORM_LEAD`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/safeguarding/leads/{userId}` | DELETE a safeguarding lead | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`, `LEAD_A`, `SUPPORT_AGENT`, `PLATFORM_LEAD`<br>**404**: all others<br>anonymous **401** |

### sync

1 of 1 endpoints have a matrix case; 1 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `POST /api/v1/sync` | POST sync | **401**: `SUSPENDED_USER`<br>**200**: all others<br>anonymous **401** |

### tenancy

28 of 28 endpoints have a matrix case; 34 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/platform/definitions` | GET configuration definitions | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `COUNTRY_ADMIN_KE`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `SCHOOL_ADMIN_B`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/platform/feature-overrides` | DELETE platform feature override | **204**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/feature-overrides` | GET platform feature overrides | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/feature-overrides` | PUT ET feature override | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/organizations` | GET organizations | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `COUNTRY_ADMIN_KE`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/organizations` | POST organization in ET | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/organizations/{id}` | GET organization | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/organizations/{id}` | PUT organization | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/platform/organizations/{id}/logo` | DELETE organization logo | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/organizations/{id}/logo` | PUT organization logo | **401**: `SUSPENDED_USER`<br>**404**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/plans` | GET school plans | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/schools` | GET schools (filtered) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `COUNTRY_ADMIN_KE`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `SCHOOL_ADMIN_B`, `CAMPUS_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/schools` | POST independent school in ET | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | POST school in the organization | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/schools/{schoolId}` | GET school A | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `CAMPUS_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | GET school KE | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_KE`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | GET unknown school | **401**: `SUSPENDED_USER`<br>**404**: `PLATFORM_ADMIN`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/schools/{schoolId}/campuses` | GET school A campuses | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `CAMPUS_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `POST /api/v1/platform/schools/{schoolId}/campuses` | POST campus in school A | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/schools/{schoolId}/campuses/{campusId}` | PUT campus A | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/schools/{schoolId}/configuration` | GET school A configuration | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `CAMPUS_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/platform/schools/{schoolId}/cover` | DELETE school A cover | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/schools/{schoolId}/cover` | PUT school A cover | **401**: `SUSPENDED_USER`<br>**404**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/platform/schools/{schoolId}/logo` | DELETE school A logo | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/schools/{schoolId}/logo` | PUT school A logo | **401**: `SUSPENDED_USER`<br>**404**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/schools/{schoolId}/status` | PUT school A status | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/schools/{schoolId}/subscription` | PUT school A subscription | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `DELETE /api/v1/platform/settings` | DELETE school A setting | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/platform/settings` | GET organization settings | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | GET platform settings | **200**: `PLATFORM_ADMIN`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `PUT /api/v1/platform/settings` | PUT ET setting | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| ″ | PUT school A setting | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: all others<br>anonymous **401** |
| `GET /api/v1/schools/by-slug/{slug}` | GET school A by slug | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `CAMPUS_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| ″ | GET unknown school by slug | **401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |

### timetable

35 of 35 endpoints have a matrix case; 36 cases.

| Endpoint | Case | Expected status |
|---|---|---|
| `GET /api/v1/schools/{schoolId}/classes/{classId}/timetable` | GET class timetable (class 8A) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `STUDENT_A1`, `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/bell-schedules` | GET bell schedules | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/timetable/bell-schedules` | POST bell schedule | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/bell-schedules/{scheduleId}` | GET bell schedule | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/timetable/bell-schedules/{scheduleId}` | PATCH bell schedule | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/timetable/bell-schedules/{scheduleId}/periods` | POST bell period | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/timetable/bell-schedules/{scheduleId}/periods/{periodId}` | DELETE bell period | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/timetable/bell-schedules/{scheduleId}/periods/{periodId}` | PATCH bell period | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/capabilities` | GET timetable capabilities | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/my` | GET my timetable | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| ″ | GET my timetable of a child | **200**: `GUARDIAN_A1`<br>**401**: `SUSPENDED_USER`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/overrides` | GET timetable overrides | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/timetable/overrides` | POST timetable override | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/timetable/overrides/{overrideId}` | DELETE timetable override | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/requirements` | GET period requirements | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/timetable/requirements` | PUT period requirement | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/timetable/requirements/{requirementId}` | DELETE period requirement | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/rooms` | GET timetable rooms | **401**: `SUSPENDED_USER`<br>**404**: `COUNTRY_ADMIN_KE`, `SCHOOL_ADMIN_B`, `PLAIN_USER`, `STUDENT_B1`, `GUARDIAN_A1`, `GUARDIAN_PENDING_A1`, `GUARDIAN_RESTRICTED_A1`, `GUARDIAN_REVOKED_A1`, `GUARDIAN_OF_A2`, `UNRELATED_ADULT`<br>**200**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/timetable/rooms` | POST timetable room | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/timetable/rooms/{roomId}` | PATCH timetable room | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/rooms/{roomId}/lessons` | GET room timetable | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/teachers/{teacherId}` | GET teacher timetable (the lead of 8A) | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`, `TEACHER_LEAD_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/versions` | GET timetable versions | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/timetable/versions` | POST timetable version | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/timetable/versions/{versionId}` | DELETE timetable version | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/versions/{versionId}` | GET timetable version | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PATCH /api/v1/schools/{schoolId}/timetable/versions/{versionId}` | PATCH timetable version | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/timetable/versions/{versionId}/copy` | POST copy timetable version | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/versions/{versionId}/coverage` | GET timetable coverage | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries` | GET timetable entries | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries` | POST timetable entry | **201**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries/check` | POST check timetable entry | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `DELETE /api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries/{entryId}` | DELETE timetable entry | **204**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `GET /api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries/{entryId}` | GET timetable entry | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `PUT /api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries/{entryId}` | PUT timetable entry | **200**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**404**: all others<br>anonymous **401** |
| `POST /api/v1/schools/{schoolId}/timetable/versions/{versionId}/publish` | POST publish timetable version (empty draft) | **401**: `SUSPENDED_USER`<br>**403**: `CAMPUS_ADMIN_A`, `TEACHER_LEAD_A`, `TEACHER_SUBJECT_A`, `TEACHER_OTHER_A`, `STUDENT_A1`, `STUDENT_A2`, `STUDENT_FORMER_A`<br>**409**: `PLATFORM_ADMIN`, `COUNTRY_ADMIN_ET`, `ORG_ADMIN`, `SCHOOL_ADMIN_A`<br>**404**: all others<br>anonymous **401** |

## Endpoints outside the matrix

Allow-listed in `MatrixAllowList` with the reason; the coverage guard fails for any other endpoint without a case.

| Endpoint | Why it has no case |
|---|---|
| `GET /api/v1/meta` | public by design (SecurityConfig): the platform's default country and enabled countries for the sign-in screens before anyone has an account; tested in ApiBehaviourTest and CountryConfigTest |
| `POST /api/v1/auth/login-code` | public by design (SecurityConfig.PUBLIC_AUTH_ENDPOINTS): it is how a person gets a token, so there is no persona to deny; refused input, lockout and rate limits are tested in LoginCodeSignInTest |
| `POST /api/v1/auth/logout` | public by design (SecurityConfig.PUBLIC_AUTH_ENDPOINTS): it is how a person gets a token, so there is no persona to deny; refused input, lockout and rate limits are tested in TokenLifecycleTest (the refresh token is the credential, not a bearer token) |
| `POST /api/v1/auth/logout-all` | needs a sign-in but acts only on the caller's own sessions and revokes them, which would invalidate the shared persona tokens for the other cases: tested separately by AuthorizationMatrixTest#logoutAllNeedsASignInAndEndsOnlyTheCallersSessions and TokenLifecycleTest |
| `POST /api/v1/auth/otp/request` | public by design (SecurityConfig.PUBLIC_AUTH_ENDPOINTS): it is how a person gets a token, so there is no persona to deny; refused input, lockout and rate limits are tested in OtpSignInTest |
| `POST /api/v1/auth/otp/verify` | public by design (SecurityConfig.PUBLIC_AUTH_ENDPOINTS): it is how a person gets a token, so there is no persona to deny; refused input, lockout and rate limits are tested in OtpSignInTest |
| `POST /api/v1/auth/password` | public by design (SecurityConfig.PUBLIC_AUTH_ENDPOINTS): it is how a person gets a token, so there is no persona to deny; refused input, lockout and rate limits are tested in PasswordSignInTest |
| `POST /api/v1/auth/refresh` | public by design (SecurityConfig.PUBLIC_AUTH_ENDPOINTS): it is how a person gets a token, so there is no persona to deny; refused input, lockout and rate limits are tested in TokenLifecycleTest (the refresh token is the credential, not a bearer token) |
| `POST /api/v1/invitations/accept` | public by design (SecurityConfig): accepts an invitation with its token and a one-time code; tested in GuardianInvitationFlowTest and InvitationAccountSafetyTest |
| `POST /api/v1/invitations/otp` | public by design (SecurityConfig): a guardian invited by a school proves a phone or e-mail before having an account; the invitation token is the credential; tested in GuardianInvitationFlowTest and InvitationAccountSafetyTest |
| `POST /api/v1/payments/webhooks/{provider}` | public by design (SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS): a payment provider calls it server to server and its signature is the credential (bearer headers are ignored), so there is no persona to allow or deny; forged, replayed, stale, oversized and unknown-provider webhooks, the rate limit and a provider outage are tested in PaymentWebhookTest, leaks in PaymentNoSecretLeakTest |

## Endpoints whose cases expect no persona to succeed

Every case below proves a refusal only (an unknown or invalid object was sent on purpose); the permission check is
covered, the successful path is not part of the matrix.

| Endpoint |
|---|
| `DELETE /api/v1/me/push-devices/{id}` |
| `GET /api/v1/me/data-requests/{requestId}` |
| `GET /api/v1/me/data-requests/{requestId}/export` |
| `POST /api/v1/conversations/{conversationId}/messages/{messageId}/translation` |
| `POST /api/v1/me/data-requests/{requestId}/cancel` |
| `POST /api/v1/moderation/cases/{caseId}/lift-suspension` |
| `POST /api/v1/notifications/{id}/archive` |
| `POST /api/v1/notifications/{id}/read` |
| `POST /api/v1/safeguarding/incidents/{incidentId}/assign` |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/attendance/scans` |
| `POST /api/v1/schools/{schoolId}/classes/{classId}/contributions` |
| `POST /api/v1/schools/{schoolId}/imports/{importId}/commit` |
| `POST /api/v1/schools/{schoolId}/portfolio/items/{itemId}/share-to-story` |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/comments/{commentId}/translation` |
| `POST /api/v1/schools/{schoolId}/posts/{postId}/translation` |
| `POST /api/v1/schools/{schoolId}/staff-attendance/scans` |
| `POST /api/v1/schools/{schoolId}/students/{studentId}/password` |
| `POST /api/v1/schools/{schoolId}/timetable/versions/{versionId}/publish` |
| `PUT /api/v1/me/avatar` |
| `PUT /api/v1/me/password` |
| `PUT /api/v1/platform/organizations/{id}/logo` |
| `PUT /api/v1/platform/schools/{schoolId}/cover` |
| `PUT /api/v1/platform/schools/{schoolId}/logo` |
