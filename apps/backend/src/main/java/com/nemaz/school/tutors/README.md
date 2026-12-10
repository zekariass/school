# Tutors module (`com.nemaz.school.tutors`, M25, M26 and M27 part B)

Tutor onboarding and verification (M25) and the directory profile and search (M26) (Database_Design §4.4 and §4.27, spec §135, `docs/Spec_Review.md`
D32, D35, D36, `docs/as-built/M25.md`, `docs/as-built/M26.md`). Tutors are **adults who list themselves**; families find them in the directory
(M26) and will message them (M27). M25 is the tutor's own side (profile, subjects, languages, qualifications, verification documents, the submission
of the listing) and the platform's review of it; M26 adds the directory profile (delivery, rate, areas, weekly pattern, curriculum link), the
search and the public profile. It ships **switched off**.

## Switches

| What | Where |
|---|---|
| Setting `tutor_directory.enabled` (default **off**; platform or country scope, a country's value wins) | `R__20_definitions.sql` (`-- t4 tutors`), `application.TutorAccess` |
| Permission `platform.tutors.review` (platform administrators and platform moderators; never a school, campus, organization or country role) | `Permissions.PLATFORM_TUTORS_REVIEW`, `R__40_roles_permissions.sql` |
| Notification types `TUTOR_VERIFICATION_UPDATED`, `TUTOR_LISTING_REVIEWED` (generic texts) | `R__50_notification_types.sql`, both message bundles |
| Verification requirements per country | `verification_requirements`, seeded in `R__10_reference_data.sql` (`-- t4 tutors`); a country without rows cannot onboard tutors. Whether each is mandatory, and its order, is edited by the platform (rule 8) |
| Permission `platform.tutor_requirements.manage` (platform administrators only) | `Permissions.PLATFORM_TUTOR_REQUIREMENTS_MANAGE`, `R__40_roles_permissions.sql` (`-- t0 tutor requirements`) |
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
8. **The requirements are configuration** (D51; `TutorRequirementService`, `GET|PATCH /platform/tutors/requirements/{country}[/{code}]`). Only
   `is_mandatory` and `sort_order` change; nothing is added or deleted. An edit **changes the rule and nothing else**: no profile, request or
   document is touched and nobody is notified, so a VERIFIED tutor stays VERIFIED. The rule is read live: the next submission needs every mandatory
   document (409 `tutor.documents_missing`), and the next verification does too, a request already waiting included (409
   `tutor.documents_not_accepted`; the reviewer asks for more with NEEDS_INFO), as does the CHANGE request of a verified tutor. A country keeps at
   least one mandatory requirement with a document (409 `tutor.requirement_last_mandatory`). Every change is audited (`tutor.requirement.update`:
   ids, codes, the old and new values).

## The directory (M26)

Endpoints: the tutor's own (`/tutors/me/directory`, `/locations`, `/availability`, `/subjects/{id}`, `/directory-preview`; `TutorListingController`) and
what families read (`/tutor-directory/capabilities|search|tutors/{id}|areas|curriculum`; `TutorDirectoryController`). Rules every change must keep:

1. **Who may browse** (`TutorDirectoryAccess`, one place): a **student has no directory**: any account that is or ever was a student profile, and any
   managed account, meets 404 `tutor.directory_not_found` on every read, whether or not the directory is on (the same answer as for an unknown tutor).
   Only a **verified adult** may search or read a profile (Messaging_Rules R14): a plain, ACTIVE, not deleted account that never was a student and
   either (a) has a verified phone and a date of birth showing 18 or over, or (b) holds an ACTIVE, not custody-restricted guardian link (a school
   vouched for the adult), and never has a known date of birth under 18. Anything else is 403 `tutor.directory_not_available`; anonymous callers 401;
   the directory off in the visitor's country 403 `tutor.directory_disabled`. Since M27a `TutorDirectoryAccess.verifiedAdult` is
   `identity.AdultConfirmation` (`users.adult_confirmed_at`, derived by the database, plus the live floor). The reference lists (areas, curriculum) are also open
   to a tutor.
2. **Which tutors** (`TutorDirectoryAccess.VISIBLE`, the one SQL definition, also used by the photo rule and `TutorListingStatus`): `verification_status = VERIFIED` and
   `listing_status = LISTED` (so a suspended tutor, a suspended, paused or expired listing, an unreviewed change and a draft are all out) with an ACTIVE,
   plain, not deleted account, in the **visitor's own country** (home country, else the platform default) while `tutor_directory.enabled` is on there.
   Since M27 part B it also needs a live listing subscription (see below). A tutor who is not visible is 404 by id, whatever the reason.
3. **What a family sees** is only the profile as the reviewers approved it: any change of headline, bio, photo, **subject names or neighbourhood names**
   (`ListingRevision.textChanged`) raises the content revision and sends a LISTED listing back to PENDING_REVIEW, which takes the whole listing out of the
   directory until approved. Rate, delivery, age groups, levels, areas and availability are numbers and closed lists: they only move `last_active_at`.
   **Never** a phone, e-mail, address, coordinate, document, qualification, verification state, note, reason or birth date: no view has a field for
   one (`TutorDirectorySchemaTest`), and an area is as precise as a place gets (`tutor_locations` has no address column).
4. **Order** is relevance of the typed words (subject name 100, display name 80, headline 70, else trigram similarity of at least 30), then the week
   of `last_active_at`, then a daily rotation (`md5(id + day)`), and every page returns the factors and `paidPlacement = false`. **Paying buys a
   listing, not rank**: no subscription or money column may enter the order. Keyset paging only (the cursor carries relevance, week, tie and day), at
   most 20 cards, no total, no export.
5. **Against scraping** (all fail closed): `tutor-directory-search` and `tutor-directory-search-day` per person and `tutor-directory-profile` (the limits are the
   platform settings `tutor_directory.search_per_hour` (60), `search_per_day` (300) and `profile_reads_per_hour` (200), read for the visitor's country), `tutor-directory-reference` 300 an hour, `tutor-directory-edit` 120 an hour for a tutor's own edits.
6. **The listing photo** is an AVATAR upload of the tutor. `identity` owns that policy; the directory adds exactly one reader rule through
   `identity.AvatarViewerRule` (`TutorPhotoViewerRule`): a verified adult of the tutor's country reads the very upload named by
   `tutor_profiles.photo_media_id` while the tutor is visible, nothing else of anybody's. Evaluated on every signed-URL request; nothing cached.
7. **Curriculum link** (`curriculum.CurriculumCatalog`, the read-only port; the tutor module reads no curriculum table): a subject may name a curriculum
   subject and a range of levels offered to the tutor's country today (ACTIVE version in force on the country's date, of the country's or an
   international education system); a choice already held survives the retirement of its version; the subject and both levels share one version
   (composite foreign keys) and the first level is not after the last. The level filter of the search uses `CurriculumCatalog.boundsOf`.
8. A new text field a tutor can type that families read needs `ListingRevision.textChanged` and a marker in `TutorNoTextLeakTest`; a new endpoint needs
   cases in `AuthorizationMatrixTest.tutorCases()`.

## The listing subscription (M27 part B)

A tutor pays the platform to be listed (D35). **Paying buys a listing, never rank.** Rule book for every change:

1. **Visible = verified + approved + a live run.** `TutorDirectoryAccess.VISIBLE` (the one SQL definition used by the search, the profile read, the
   photo rule and `TutorListingStatus`) also needs a run in `subscriptions` with status TRIALING, ACTIVE or PAST_DUE whose `grace_ends_at` is after
   the clock (`:listingNow`): a late job never leaves a lapsed tutor visible. Nothing else reads the subscription: no order, relevance or card
   field (`TutorListingDirectoryTest.payingBuysAListingAndNeverRankSoTheOrderIgnoresTheSubscription`).
2. **The lifecycle** (`TutorListingSubscriptionService`, `TutorInvoiceSubscriber`, `TutorListingMaintenance`): `NONE` then a **trial** (once per tutor,
   before any other run, length `tutor_listing.trial_days`, no grace) or a **paid period** per invoice; at the end of a paid period the run is
   `PAST_DUE` for `tutor_listing.grace_days` (the listing still shows), then `EXPIRED` (hidden, data kept). Paying again lists the tutor at once
   **without a new review**: nothing here touches `listing_status` (a tutor who changed the words meanwhile is PENDING_REVIEW and stays hidden until a
   reviewer approves them). The new period follows the end of the one in force (no paid time is lost) or starts now when the listing had lapsed;
   one period ahead is the most a tutor can pay. A run keeps the grace it was given when its period was bought.
3. **Everything numeric is configuration**, never a constant: the price per country and currency (`plan_prices`, platform administrators,
   `platform.billing.manage`, see the `subscriptions` and `billing` READMEs), and the settings `tutor_listing.trial_days`, `grace_days`,
   `renewal_reminder_days`, `grace_reminder_days`, `invoice_valid_days` and `tutor_directory.search_per_hour|search_per_day|profile_reads_per_hour`
   (`ListingSettings`, definitions with floors and ceilings in `R__20_definitions.sql`). A country without a price cannot be subscribed, a trial
   included (422 `tutor.subscription_no_price`).
3a. **Who may start:** a VERIFIED tutor with an approved listing (a tutor who has subscribed before may also renew while an edit waits for review);
   suspended 403 `tutor.suspended`. The profile row is locked first in every mutation (the review, the settlement and the job lock in the same order).
4. **Money** is the payment core's, through the `billing` module: the tutor asks for an invoice (`POST /tutors/me/listing-subscription/invoices`, the
   open one is answered again at the price it was issued at), pays it with `POST /payments {payableType: PLATFORM_INVOICE}` and the server confirms
   with the provider; `TutorInvoiceSubscriber.settled` extends the run in the transaction that marks the invoice paid. A reversal (a platform
   administrator voids a paid invoice, the money being returned outside the system) takes one period back (`reversed`).
5. **The job** `tutors.listing-lifecycle` (hourly, ShedLock, returns `Integer`): ACTIVE becomes PAST_DUE, a trial or the grace ends as EXPIRED, one
   notice each (`TUTOR_LISTING_GRACE`, `TUTOR_LISTING_EXPIRED`), and reminders (`TUTOR_LISTING_ENDING`, `TUTOR_LISTING_GRACE`) at the configured offsets,
   once per run, period end and offset (`alreadyNotified` with a deterministic source id). Notices are generic: no amount, plan or price.
6. **Governance:** `TutorDataSubject` exports the tutor's runs and invoices (ids, amounts, dates, codes: no provider data) and, on erasure, ends the
   live run, voids an open invoice (`ERASED`) and deletes the profile; paid invoices and finished runs stay as accounting records, their foreign
   keys set to null. The retention purge never touches them (the periods are for counsel, U-10).

### The port for the inquiry and messaging module (M27 part A)

Stable, in the module's top-level package (`com.nemaz.school.tutors`), the only things that module may use:

- **`TutorListingStatus`**: `isContactable(tutorId)` and `contactable(ids)`: whether a verified adult of the tutor's country would find the tutor now (directory on,
  account active, VERIFIED, LISTED, and a live run: trial, paid period or grace). It does not include `accepting_learners` (the inquiry module's rule) and
  says nothing about the asker.
- **`TutorListingChanged(tutorId, reason, contactable, at)`**: published in the transaction that changed it (delivered at least once; re-read the port, do not
  trust the flag). Reasons: `SUBSCRIPTION_STARTED|RENEWED|EXPIRED|REVERSED`, `GRACE_STARTED` (only a warning: the listing still shows), `LISTING_APPROVED|REJECTED|
  CHANGED_FOR_REVIEW`, `SUSPENDED|REINSTATED`, `VERIFICATION_CHANGED`, `ERASED`. The inquiry module (M27a) closes open inquiries on `SUSPENDED` and
  `ERASED`; on `SUBSCRIPTION_EXPIRED` and `SUBSCRIPTION_REVERSED` they become read-only until the tutor is contactable again (it re-reads
  the port on every write). Ids and codes only.

Endpoints (all `/api/v1`): the tutor's own `GET /tutors/me/listing-subscription`, `POST .../trial`, `POST .../invoices` (201 new, 200 the open one),
`GET .../invoices[/{id}]` (an invoice is also its receipt); payment through `POST /payments` and `POST /payments/{id}/confirm`; the platform's
`/platform/billing/plans[/{code}[/prices[/{id}/retire]]]` and `/platform/billing/invoices[/{id}[/void]]` (`platform.billing.manage`); the tutor's own
`GET /tutors/me/directory-preview` also says `NO_SUBSCRIPTION` or `SUBSCRIPTION_ENDED`. Rate limit `tutor-listing-billing` (30 an hour, fails closed).

## Contacting a tutor (M27a)

The tutor inquiry itself (the conversation, its limits, notices and reads) lives in the **messaging** module (Messaging_Rules R14,
`docs/as-built/M27a.md`); this module answers its questions through ports and owns the tutor's side of the safety rules:

1. **`TutorListingStatus.isContactable`** (part B's port, below) is the one answer to "may this tutor be contacted". While it is false an
   open inquiry is read-only for both sides (a lapsed or reversed subscription, a listing back in review); paying again makes it writable.
2. **`TutorContacts`** (`TutorContactService`): who may inquire (`identity.AdultConfirmation`, the directory on in the adult's country,
   never a child account), whether a tutor is contactable (live listing, same country, accepting learners, the tutor terms in force
   accepted), whether a tutor is in good standing (VERIFIED, not suspended by a case, account ACTIVE), and the suspension by a moderation
   case (`suspendForCase` / `liftCaseSuspension`: `listing_status = SUSPENDED`, the earlier status kept in
   `listing_status_before_moderation`, `TutorListingChanged` SUSPENDED published; the restore publishes REINSTATED). A reviewer's
   suspension publishes the same SUSPENDED; the messaging module closes every open inquiry of the tutor on SUSPENDED and ERASED.
3. **`TUTOR_PROFILE` report target** (`TutorModeration`, `ReportTarget` + `ModerationTarget`): reportable by an adult who contacted the
   tutor or may see the profile in the directory (never a child account); no school, so the PLATFORM queue; HIDE or REMOVE suspends the
   listing, a restore returns it (LISTED only when the approved revision is still the content revision); SUSPEND_USER on the profile also
   suspends the listing; the case-bound read shows the listing text the families saw.
4. **Tutor terms** (`TutorTermsService`, `GET|POST /tutors/me/terms[/accept]`): a `TUTOR_TERMS` policy document of the tutor's country
   (`consent.PlatformNotices`, DRAFT pending legal review), accepted before the listing is submitted (409 `tutor.terms_not_accepted`), and
   required in force to be contactable.
5. **The verified adult** of the directory is `identity.AdultConfirmation` (`users.adult_confirmed_at`, derived by the database and cleared
   when its basis goes, plus the live floor); `TutorDirectoryAccess.verifiedAdult` delegates to it.

## Not here (and where it goes)

Every web and phone screen of the directory, the listing subscription and the inquiries.

## Data governance (M21a rules)

`TutorDataSubject` is the module's `PersonalDataHook` (export of the tutor's own data, never a reviewer's note or identity; erasure deletes the
profile, qualifications, requests and documents and discards the identity files; a SUSPENDED tutor's records are kept, reason `LEGAL_RECORD`).
The M26 tables (`tutor_locations`, `tutor_availability`, the curriculum link of `tutor_subjects`) hang off the profile with `on delete cascade`, and the
export lists them. `TutorRetention` (`tutors.retention`, category `TUTOR_REJECTED_REQUESTS`, DELETE, platform default 365 days, a placeholder) removes REJECTED requests and
their files after the period, skips tutors under a legal hold and does nothing while `governance.retention.enabled` is off. A new table with personal
data of a tutor must be added to both (`TutorGovernanceTest`).
