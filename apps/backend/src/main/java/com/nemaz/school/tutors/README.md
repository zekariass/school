# Tutors module (`com.nemaz.school.tutors`, M25)

Tutor onboarding and verification (Database_Design §4.4 and §4.27, spec §135, `docs/Spec_Review.md` D32, D35, D36, `docs/as-built/M25.md`). Tutors
are **adults who list themselves**; families will find them in the directory (M26) and message them (M27). This slice is the tutor's own side
(profile, subjects, languages, qualifications, verification documents, the submission of the listing) and the platform's review of it. It ships
**switched off**.

## Switches

| What | Where |
|---|---|
| Setting `tutor_directory.enabled` (default **off**; platform or country scope, a country's value wins) | `R__20_definitions.sql` (`-- t4 tutors`), `application.TutorAccess` |
| Permission `platform.tutors.review` (platform administrators and platform moderators; never a school, campus, organization or country role) | `Permissions.PLATFORM_TUTORS_REVIEW`, `R__40_roles_permissions.sql` |
| Notification types `TUTOR_VERIFICATION_UPDATED`, `TUTOR_LISTING_REVIEWED` (generic texts) | `R__50_notification_types.sql`, both message bundles |
| Verification requirements per country | `verification_requirements`, seeded in `R__10_reference_data.sql` (`-- t4 tutors`); a country without rows cannot onboard tutors |
| Media purpose `VERIFICATION_DOC` and its policy | `application.TutorMediaPolicy` |

While the directory is off for a tutor's country every tutor endpoint answers 403 `tutor.directory_disabled`, the capabilities answer `enabled=false`
(so clients show nothing) and `VERIFICATION_DOC` uploads are refused. The reviewers' endpoints keep working: they only ever see what was submitted
while it was on.

## Rules every change must keep

1. **Who may be a tutor** (`TutorAccess.eligible`): a plain (`STANDARD`), ACTIVE, phone-verified account that is not and never was a student (no
   `student_profiles` row), with a date of birth showing 18 or over when one is known, and the tutor's declaration `adultConfirmed`. Everything
   else is 403 `tutor.not_eligible`. The profile is always the caller's own (`user_id` is never taken from a request); an account without a profile,
   a student's included, meets 404 `tutor.profile_not_found` on every tutor endpoint. **Nothing in this module lets a tutor see or contact a student
   or a guardian** (M27 adds the inquiry conversation under Messaging_Rules R14, not here).
2. **Identity documents** are media of purpose `VERIFICATION_DOC`, context `USER` (the tutor's own account). `TutorMediaPolicy`: only a tutor may
   upload (a profile must exist and the directory be on); the tutor reads their own; holders of `platform.tutors.review` read a file only once it
   belongs to a **submitted** request (a draft is the tutor's own); nobody else reads it, so a school administrator, an organization or country
   administrator, a support agent, a safeguarding lead and another tutor all get 404; the tutor cannot delete a file that belongs to a review (it is
   evidence); every signed-URL read is audited (`media.read`, purpose only). A file attaches only when READY (`MediaService.requireAttachable`: a
   file still scanned or quarantined is 409 `media.scan_pending` / `media.quarantined`). **Never** put a document's name, content, a reason or a
   reviewer's note in a log, an audit row, an event or a notification (`TutorNoTextLeakTest` is the canary).
3. **Verification** (`TutorVerificationService`, `TutorReviewService`): a request is `DRAFT` while the tutor collects documents, `PENDING_REVIEW`
   once submitted (locked), `NEEDS_INFO` when a reviewer asked for something (the tutor replaces rejected documents and submits again) and
   `VERIFIED` or `REJECTED`. One open request per tutor (partial unique index). The profile's `verification_status` follows (UNVERIFIED, then
   PENDING_REVIEW, then VERIFIED or REJECTED; SUSPENDED is the platform's act). A decision needs PENDING_REVIEW and locks the profile and the
   request; VERIFY needs every mandatory document ACCEPTED; NEEDS_INFO and REJECT need a **reason code** (`ReasonCode`), never text. The reviewer's
   note (at most 500 characters) is internal: only reviewers read it. A reviewer never reviews themself (`tutor.review_own`).
4. **A change of identity or qualification returns the tutor to review**: when a VERIFIED tutor adds, changes or removes a qualification or replaces a
   document, a request with origin `CHANGE` is opened in PENDING_REVIEW (carrying the earlier accepted documents) and the profile leaves VERIFIED. The
   country cannot change after a first submission.
5. **Listing review** (plan M25 step 3): headline, bio and photo are reviewed before the first listing (`DRAFT`, `PENDING_REVIEW`, `LISTED`). Only a
   VERIFIED tutor with a headline and a bio may submit. Every change of those three raises `listing_content_rev`; a LISTED listing then goes back
   to PENDING_REVIEW, and a decision must name the revision it read (409 `tutor.listing_changed`). **`LISTED` means approved**: being found (M26) also
   needs `verification_status = VERIFIED` and, from M27, a subscription. A rejection returns the listing to DRAFT with a reason code.
6. Text is plain text (`PlainText.clean`); audit rows carry ids, codes, counts and field names only. Rate limits (`RateLimiter`, all fail closed):
   `tutor-profile-create` (3 a day), `tutor-document-attach` (60 a day), `tutor-verification-submit` (5 a day), `tutor-review-read` (300 an hour).
7. A new endpoint needs its cases in `AuthorizationMatrixTest.tutorCases()`; a new text field needs a marker in `TutorNoTextLeakTest`.

## Not here (and where it goes)

The public directory, search and profile reads (M26: `tutor_locations`, `tutor_availability`, `pg_trgm` search over verified, LISTED, subscribed adults;
the listing photo needs a read rule for directory visitors in `identity`'s avatar policy), inquiries and the listing subscription (M27: `TUTOR_PROFILE`
report target, `users.adult_confirmed_at`, `TUTOR_INQUIRY` conversations), every web and phone screen.

## Data governance (M21a rules)

`TutorDataSubject` is the module's `PersonalDataHook` (export of the tutor's own data, never a reviewer's note or identity; erasure deletes the
profile, qualifications, requests and documents and discards the identity files; a SUSPENDED tutor's records are kept, reason `LEGAL_RECORD`).
`TutorRetention` (`tutors.retention`, category `TUTOR_REJECTED_REQUESTS`, DELETE, platform default 365 days, a placeholder) removes REJECTED requests and
their files after the period, skips tutors under a legal hold and does nothing while `governance.retention.enabled` is off. A new table with personal
data of a tutor must be added to both (`TutorGovernanceTest`).
