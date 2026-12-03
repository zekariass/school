**As built: T0 editable tutor verification requirements (3 Dec 2026, backend only; branch `t0/tutor-requirements`).** The owner's decision D51: whether a police clearance, or any verification requirement, is mandatory is configurable per country by a platform administrator. Closes follow-up 4 of the M25 note for the backend. No web screen in this slice.

- **Migration / module:** no migration (`verification_requirements` already has `is_mandatory` and `sort_order`; it has no active flag, so none can be switched off); module `tutors` (`TutorRequirementService`, `TutorRequirementController`).
- **API** (permission `platform.tutor_requirements.manage` at PLATFORM scope; 401 anonymous, 403 everybody else):
  - `GET /api/v1/platform/tutors/requirements/{countryCode}`: `code`, `name` (caller's language), `mandatory`, `requiresDocument`, `sortOrder`, in listing order; empty for a country without rows.
  - `PATCH /api/v1/platform/tutors/requirements/{countryCode}/{requirementCode}` with `mandatory` and/or `sortOrder` (0 to 32767); a value left out stays. 404 `tutor.requirement_not_found`, 409 `tutor.requirement_last_mandatory`, 400 on a sort order out of range. No create, no delete.
- **Rules (decisions; "added by the implementer" marked):**
  - **Effect on tutors:** an edit changes the rule and nothing else. VERIFIED tutors stay VERIFIED and listed; nobody is revoked or notified. It applies to the next submission (409 `tutor.documents_missing`) and to the next verification, a request already waiting included (409 `tutor.documents_not_accepted`: the reviewer asks for more, the tutor adds the document and submits again), and to the CHANGE request opened when a verified tutor changes a qualification or document. Making a requirement optional lets a waiting request be verified without it.
  - *Added by the implementer:* a country keeps at least one mandatory requirement with a document, so tutors can never be asked for nothing.
  - *Added by the implementer:* a new permission for platform administrators only; platform moderators (`platform.tutors.review`) can neither change nor list the rules.
  - *Added by the implementer:* works whether the directory is on or off, so a country can be configured before it opens. No rate limit, like the other platform configuration writes (settings, features, retention policies).
  - Audit `tutor.requirement.update` (target `verification_requirement`; country, requirement code, old and new `mandatory` and `sortOrder`); an edit that changes nothing writes no row.
- **Settings, permissions, notification types, feature flag:** permission `platform.tutor_requirements.manage` (`R__40`, block `-- t0 tutor requirements`, `Permissions`); error text `error.tutor.requirement_last_mandatory` (en and am; the Amharic is a draft). The police clearance stays optional as seeded; the seed never overwrites an edited row.
- **Tests:** `TutorRequirementPolicyTest` (7: list and change, who is refused, the last mandatory document, the audit row, a newly mandatory requirement against a verified and a collecting tutor, a waiting request in both directions); two `AuthorizationMatrixTest` cases for every persona; matrix documents regenerated.
- **Threat model:** rows T-300 and T-301 (§4.13).
- **Not done / follow-ups:**
  1. **Web screen** in the platform console (list per country, a switch for mandatory, the order), with the note that verified tutors are not affected.
  2. The reviewer's detail lists only the attached documents; a reviewer who meets `tutor.documents_not_accepted` for a requirement made mandatory meanwhile does not see which one is missing. The reviewer screen or the answer should show it.
  3. Finding tutors verified before a requirement became mandatory, and asking them for the document, is not built (it would need an owner decision).
  4. Adding a requirement, and retiring one (an active flag), still need a reference-data change.
  5. A native review of the Amharic text.
- **Conventions for `CLAUDE.md`:** *Tutor verification requirements:* platform administrators change only `is_mandatory` and `sort_order` (`platform.tutor_requirements.manage`, audited); an edit never touches a profile or request and applies to the next submission and verification; a country keeps at least one mandatory document.
