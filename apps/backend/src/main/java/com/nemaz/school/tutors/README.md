# Tutors module (`com.nemaz.school.tutors`, M25, M26, M27 part B and M44)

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
| Setting `tutor_requirements.reminder_days` (platform or country; default `[30, 7]`), notification types `TUTOR_DOCUMENT_EXPIRING`, `TUTOR_DOCUMENT_EXPIRED` | `R__20_definitions.sql`, `R__50_notification_types.sql` (`-- u62`), `application.TutorDocumentExpiry` |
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
8. **The requirements are configuration** (D51, U-62; `TutorRequirementService`, `GET|POST /platform/tutors/requirements/{country}`,
   `PATCH|POST .../{country}/{code}[/retire|/restore]`). A platform administrator **adds** a requirement to a country (code, names per language with
   English required, document needed, mandatory, required for minors, validity, sort order), changes `is_mandatory`, `sort_order`,
   `required_for_minors` and `validity_months`, and **retires** one (`active = false`, never deleted: the code stays taken, the documents already accepted
   stay on record, restore brings it back). An edit **changes the rule and nothing else**: no profile, request or document is touched and nobody is
   notified, so a VERIFIED tutor stays VERIFIED. The rule is read live: the next submission needs every active mandatory document (409
   `tutor.documents_missing`), and the next verification does too, a request already waiting included (409 `tutor.documents_not_accepted`; the reviewer
   asks for more with NEEDS_INFO), as does the CHANGE request of a verified tutor. A retired requirement is asked of nobody (not listed for tutors, not
   missing, not mandatory, not required for minors, 404 on attach) and a country keeps at least one **active** mandatory requirement with a document (409
   `tutor.requirement_last_mandatory`, for an edit, a retirement and the first requirement of a country). Every change is audited
   (`tutor.requirement.create|update|retire|restore`: ids, codes, the old and new values, never the names). A requirement required for minors, or with a
   validity period, needs a document. Since M44 a requirement can also be **required for minors**: it changes who may be booked for children (rule 7 of
   the services section), never who is VERIFIED.
9. **Validity and expiry of a document (U-62, D58; `DocumentDates`, `TutorDocumentExpiry`).** A requirement may carry `validity_months` (null: never
   expires; a period set later applies to documents accepted from then on and changes none already accepted). Accepting such a document needs the **issue
   date the reviewer read on it** (`issuedOn`; 400 `tutor.issue_date_required|issue_date_invalid`, 409 `tutor.document_expired`: reject it with the reason
   EXPIRED); `expires_on = issued_on + validity_months` in calendar months and is **the first day the document no longer counts**, in the tutor's
   country's time zone. Rejecting, replacing or newly attaching a document clears the dates; a change request copies them. A document that has expired
   no longer counts anywhere: not for `TutorSafeguardingChecks` (the SQL compares with the clock on every call, so the rule holds the first day whether or
   not the job has run), not when a reviewer verifies a request (`tutor.documents_not_accepted`). **Effect at expiry (the most restrictive reasonable one):**
   a requirement **required for minors**: the tutor is no longer offered for children at once (`mayTeachMinors` false), stays VERIFIED and listed for
   adults, and the job publishes `VERIFICATION_CHANGED` so that what is arranged for children ends (the weekly group times and home requests are cancelled
   with the families refunded and told, an online lesson cannot be joined and is settled as the tutor's absence: the same response as when a document
   the minors rule needs is withdrawn); a requirement that is **mandatory**: the job opens a request with origin `EXPIRY` in NEEDS_INFO (reason code
   EXPIRED, the expired document REJECTED with reason EXPIRED) and the profile leaves VERIFIED (not found, teaches nobody) until the tutor uploads a new
   document, submits and a reviewer accepts it; a requirement that is neither: nothing depends on it, so nothing happens. **Renewal** is the ordinary route
   (the tutor replaces the document in their verification, web and phone; a reviewer accepts it with the new issue date through the review queue); a
   replaced document sends a VERIFIED tutor through review as any change does. **Reminders:** `TutorDocumentExpiry` (daily, ShedLock
   `tutors.document-expiry`, returns `Integer`, one transaction per tutor with the profile locked) sends `TUTOR_DOCUMENT_EXPIRING` at the offsets of the
   setting `tutor_requirements.reminder_days` (default 30 and 7 days; the nearest offset reached, once per document and expiry date through
   `alreadyNotified`) and `TUTOR_DOCUMENT_EXPIRED` once; both are generic (never the document or the date) and only for a requirement that matters
   (mandatory or required for minors) and a country with the directory on.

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
   Since M44 the subscription is asked for only while the directory of the tutor's country is **PAID** (`tutor_listing.mode`, see "Listing mode").
3. **What a family sees** is only the profile as the reviewers approved it: any change of headline, bio, photo, **subject names or neighbourhood names**
   (`ListingRevision.textChanged`) raises the content revision and sends a LISTED listing back to PENDING_REVIEW, which takes the whole listing out of the
   directory until approved. Rate, delivery, age groups, levels, areas and availability are numbers and closed lists: they only move `last_active_at`.
   **Never** a phone, e-mail, address, coordinate, document, verification state, note, reason or birth date: no view has a field for
   one (`TutorDirectorySchemaTest`), and an area is as precise as a place gets (`tutor_locations` has no address column). **One deliberate exception
   (M44):** the profile lists the tutor's **VERIFIED qualifications** as type, title, institution and year (`DirectoryQualification`), never the
   document, the status, a reason or a note; the schema test allows the field name `qualifications` and pins exactly those four members. There is **no
   rating, review or count of either** on any card or profile until reviews exist (M50).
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
8. A new text field a tutor can type that families read needs `ListingRevision.textChanged` and a marker in `TutorNoTextLeakTest` (service descriptions
   and travel descriptions: `TutorServicesGovernanceTest`); a new endpoint needs cases in `AuthorizationMatrixTest.tutorCases()` (the marketplace's in
   `tutoringCases()`, inside it).

## Services, discovery by service and the bookable slots (M44)

The first slice of the tutor marketplace (`docs/Tutor_Marketplace.md`, `docs/as-built/M44.md`); it ships off. Rules every change must keep:

1. **A service** (`TutorServices`, `/tutors/me/services`, `/tutors/me/availability/exceptions`): one per delivery mode (ONLINE with a media format VIDEO or AUDIO, or
   HOME with at least one of the tutor's own places), with a subset of the tutor's subjects, optional age groups, notice, horizon, buffer and one price per lesson
   length. Lengths come from the setting `tutoring.durations`, prices are in the currency of the tutor's country. Everything is the caller's own, changed under the
   profile's row lock; audit rows carry ids, codes, counts and field names, never text. A HOME service needs `tutoring.home_enabled`; setting services up does **not**
   need `tutoring.enabled` (that switch only decides whether the directory says a service can be booked).
2. **The profile summary is derived.** `teaches_online`, `teaches_in_person` and `rate_from_*` are recomputed from the ACTIVE services in the same transaction
   (`TutorServices.recompute`); once a tutor has a service row the delivery and rate fields of `PATCH /tutors/me/directory` answer 409 `tutor.settings_from_services`.
   No service is made from old data. A service that loses all its subjects (or, at home, all its places) is paused by `reconcile`; the locations rewrite keeps the
   row of an area that stays, so a service keeps its place.
3. **Reviewed words.** A service's description and travel description are reviewed like the bio: any change marks the service `unreviewed_text` (whatever its status, a
   new service included) and, while it is ACTIVE, calls `ListingRevision.textChanged`; the flag is cleared **only** by a reviewer's approval of the listing, so pausing a
   service (by the tutor or by `reconcile`) never takes its words out of review; resuming a service whose flag is set sends the listing back to review; the review queue shows
   the words of **every** service, paused ones included (`serviceTexts`). Prices and the other numbers only move the activity time.
4. **The price floor** (`PriceFloor`, pure and exact, rounded up; docs section 6.2): an ONLINE price below it is 422 `tutoring.price_below_floor` carrying `floorMinor`;
   it is skipped while the platform takes no commission (`tutoring.commission_enabled` off or 0 basis points); with a commission and **no exchange rate** for the
   currency (`classroom.cost.fx.<CURRENCY>`, data, no default) online prices are refused (422 `tutoring.fx_rate_missing`, fail closed). Checked on create, on a price
   change and on resume. `GET /tutors/me/services` returns the floors so the tutor sees them first.
5. **Settings** (`TutoringSettings`, definitions with floors and ceilings in `R__20`), changed through any endpoint only with a permission held **at platform scope**
   (`TutoringSettingsGuard`): money (`tutoring.commission_*`, `tutoring.payout_*`, `classroom.cost.*`, `tutoring.payments_enabled`, `tutor_listing.mode`,
   `tutoring.cancel_free_hours`, `tutoring.durations`) needs `platform.tutoring.finance`; the switches (`tutoring.enabled`, `tutoring.home_enabled`,
   `tutoring.group_classes_enabled`) need `platform.tutoring.manage`. A country administrator cannot open the marketplace. A HOME service counts towards the profile summary
   only while `tutoring.home_enabled` is on in the tutor's country (`TutorHomeSwitchListener` recomputes when it changes).
6. **Discovery by service.** New search filters describe **one ACTIVE service**: `teachingType` (GROUP: since M47 the tutors with a group class open for
   enrolment, asked of `tutors.GroupClassDirectory`; the other service filters do not apply to it), `deliveryMode`, `mediaFormat`,
   `duration`, `minPrice`/`maxPrice` (a lesson's price: **at the chosen duration, else normalised to 60 minutes**, so lessons of different lengths compare; in minor
   units of `currencyCode`, default the country's), `timeFrom`/`timeTo` (a window of the tutor's weekly pattern in the tutor's own time, on `day` when given) and, with
   `deliveryMode=HOME`, `areaId` through the places of the home services. The older `mode`, `minRate`/`maxRate` and `rateUnit` keep reading the profile summary.
   Cards carry the services offered, the starting price (the lowest ACTIVE price) and the media formats; a HOME service is shown and found only while
   `tutoring.home_enabled` is on in the visitor's country. **The order is unchanged: no price, service or money is in it.**
7. **`canBook`** (per service on the profile): false while `tutoring.enabled` is off; for a service open to children (age groups not limited to ADULT) also false until
   `TutorSafeguardingChecks.mayTeachMinors` (VERIFIED and every `required_for_minors` requirement of the country ACCEPTED in the tutor's latest request, read live; a
   country that marks none asks only for VERIFIED). It says nothing about free times or why not; the booking module checks the learner's age itself.
8. **Bookable slots** (`TutorSlotService`, `SlotCalculator`, `GET /tutor-directory/tutors/{id}/services/{serviceId}/slots?duration&from&to`, read only): the same
   audience as the profile read plus its own limit (`tutor-directory-slots`, 300 an hour, fails closed), at most 14 days a call, `from`/`to` ISO instants. Start times
   fall on a **30-minute grid anchored at the start of each weekly window** (the lesson must end inside the window), each window in **its own time zone** (DST-correct:
   candidates move along the real timeline), minus days off (in the exception's zone), minimum notice, booking horizon, the buffer on both sides and the tutor's other
   commitments, which any `tutors.BusyTimes` bean reports **already widened by the buffer of their own service, tutor-wide** (the candidate is widened by its own service's
   buffer; the test is the bookings' exclusion constraint). None yet: the booking milestone adds one; with no bean nothing is busy. Answered as UTC instants plus the
   tutor's zone. Nothing is reserved.
9. **Saved tutors** (`SavedTutorService`, `/tutoring/saved-tutors`): saving is the directory's audience (a verified adult); a tutor can be saved only while visible;
   reading and removing one's own rows needs no verification (a student has none: 404); the list shows only the tutors visible now (the row of one who is not is kept); at most 200 per person; rate limit `tutor-saved`. The table and service live here because the list returns
   directory cards.
10. **The home port (M48).** `tutors.HomeServiceOffers` is how the home requests of the `tutoring` module read a tutor's HOME service, live: the service when it is the tutor's own, ACTIVE and
    `tutoring.home_enabled` is on in the tutor's country (notice, horizon, buffer, age groups, the tutor's zone), whether an administrative area is one of its places or inside one, and the tutor's
    country. It names no address, coordinate or family. The lessons agreed in an ACCEPTED home request come back to the slot computation through the `BusyTimes` port (rule 8 above).

## Group classes in the listing and the directory (M47)

Group classes live in the `tutoring` module (its README, "Group classes"); this module answers through ports and owns their review and discovery:

1. **`GroupClassOffering`** (port, `DefaultGroupClassOffering`): the tutor's country, currency and zone, `tutoring.durations`, whether a subject is the
   tutor's own, the **price floor of a group session** (`TutorServices.checkGroupFloor`: the service rule with the class's `min_learners` as the paying
   learners, the same 422s) and the HOME-class helpers. **A class is reviewed on its own (D67)**: the former `reviewedContentChanged` call and the
   `ReviewedListingContent` SPI (the listing queue's `otherContent`) are gone, so a class change never sends a LISTED listing back to review; the queue
   and the decision of classes are `tutoring.application.GroupClassReview` (`platform.tutors.review`).
2. **Reviewers' guidance for a class's picture** (like the listing photo): a class image shows nobody but the tutor, never an identifiable child (no
   pupils, no classroom photo with children); return the class to its draft with `IMAGE_NOT_ACCEPTED` otherwise. Only the image an approval saw is shown to
   families (`approved_image_media_id`), also to families already enrolled while a new one waits.
3. **`GroupClassDirectory`** (SPI, implemented by `tutoring`): the `teachingType=GROUP` filter (a SQL subquery over `p` from `offeringPredicate`, the booking
   module's one definition, with `groupCountry`/`groupNow` bound: tutors offering a class open for enrolment in the visitor's country), the card's `groupClassCount` and the profile's `groupClasses` (published title, price of a session, length, next first session). Ids,
   reviewed words, numbers and instants only; the order is unchanged (no money in it).

## Ratings in the directory (M50)

`TutorRatings` (SPI, implemented by `tutoring.ReviewDirectory`) gives the card and the profile their `rating` (average, count) and `recentlyBooked`, and the page of public
reviews (`GET /tutor-directory/tutors/{id}/reviews`, same audience and 404 as the profile). Rules: **no rating, count or booking number is ever an input of the order**
(relevance, the week of the last change and a daily rotation stay the only factors); nothing is shown while `tutoring.reviews_enabled` is off in the visitor's country or
below the platform's minimums (absent, never zero); no name or id of an author is in any answer. The rules of the reviews themselves are in the `tutoring` README.

## Listing mode and the half-yearly period (M44)

`tutor_listing.mode` (`FREE` or `PAID`, platform or country scope, a country's value wins, default PAID). In **FREE** `TutorDirectoryAccess.VISIBLE` does not ask for a
live run (it reads the mode in SQL: country row, platform row, definition default, the same precedence as the settings service, so the one definition stays one),
no trial or invoice can be started (409 `tutor.listing_free`, subscription block `LISTING_FREE`) and the tutor's preview says so (`listingMode`, no `NO_SUBSCRIPTION`
reason). An existing run is untouched and keeps its lifecycle if the mode goes back to PAID. `HALF_YEARLY` is a billing period of a plan, a price version and an
invoice (six calendar months in the tutor's country zone).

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

### Listing administration (M49)

Platform operations (`platform.tutoring.manage`; the reads also `platform.tutoring.finance`) see each tutor's latest run by status and country with its
**directory visibility** (`DRAFT`, `PENDING_REVIEW`, `VISIBLE`, `GRACE`, `HIDDEN_UNPAID`, `REJECTED`, `SUSPENDED`: from the profile, the run and the one
`VISIBLE` definition), one tutor's history (runs, invoices, acts) and act on the latest run (`TutorListingAdmin`, `/platform/tutors/listing-runs[/{id}/extend|suspend|reinstate]`,
`/platform/tutors/{tutorId}/listing-history`), each with a reason code and an optional note (at most 500 characters, kept only in `tutor_listing_actions`):
**extend** a live run by 1 to 366 days (no charge), **suspend** it (`SUSPENDED`: hidden at once, frozen by the lifecycle job, no trial or invoice beside it,
published as `SUBSCRIPTION_EXPIRED`; paid lessons are kept), **reinstate** it (`TutorListingAdmin.reinstatedStatus`: a run that was TRIALING before its
latest suspension, with no listing invoice paid since, is a trial again, TRIALING or EXPIRED, no grace; otherwise ACTIVE, PAST_DUE in its grace or EXPIRED;
`SUBSCRIPTION_RENEWED` when shown again). An invoice issued before a suspension and paid after it extends the same suspended run
(`TutorInvoiceSubscriber.settledWhileSuspended`, with the paid grace), and a paid invoice voided while the run is suspended shortens it (it stays SUSPENDED,
or ends CANCELLED when nothing paid is left). Nobody acts on their own listing
(409 `tutor.listing_own`). Renewal stays manual. `GET /platform/tutors/price-floor` answers the floor of a sample lesson with the settings in force
(`TutorServices.floorPreview`, the same `PriceFloor` arithmetic). `TutorListingFigures` counts visible listings per country for the reports.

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
data of a tutor must be added to both (`TutorGovernanceTest`). Since M44 the export also lists the services, their prices, the days off and the tutor's (or any
person's) saved tutors; erasure removes a person's saves even without a profile, and the tutor's services cascade with the profile (`TutorServicesGovernanceTest`).
