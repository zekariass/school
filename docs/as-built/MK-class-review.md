# MK: a group class is reviewed on its own (as built, 12 December 2026)

Branch `mk/class-review`, one slice (backend, web, phone). Decision **D67** (`docs/Spec_Review.md`), told to the owner in `docs/Handover.md` 10.5. Migration
`V69_01__class_review.sql` (provisional number: renumber in merge order). Nothing here is a switch: it changes who waits for what inside the marketplace that
already ships off (`tutoring.group_classes_enabled`). Rules: `BE/tutoring/README.md` ("Group classes", rule 2), `BE/tutors/README.md`, threat row T-480.

## Why

The browser walk of the marketplace (`origin/dev/marketplace-demo`, `docs/as-built/e2e-marketplace.md`, round two, point 13) found that sending one new class for
review sent the tutor's **whole listing** back to review (`reviewedContentChanged` raised the listing's content revision), so the tutor's profile answered 404 to
every family until a reviewer approved it. A tutor who only wanted to add a class disappeared from the directory.

## What was built

1. **Backend, per-class review.**
   - `tutoring_group_classes` gained `content_rev` (raised on every change of the title, description or image, in any status), `approved_rev`, `reason_code`,
     `reviewed_by`, `reviewed_at`, a CHECK `status <> 'PUBLISHED' or approved_rev = content_rev` and an index for the queue. The existing `status` is the review
     state (DRAFT, PENDING_REVIEW, PUBLISHED, ARCHIVED): a new or changed class is PENDING_REVIEW and every read that offers a class (search, the tutor's
     profile, enrolment, the media policy) already asked for PUBLISHED through `GroupDirectoryService.OFFERED`, so a waiting class disappears without a new rule.
   - **The coupling is removed:** `GroupClassOffering.reviewedContentChanged`, the `tutors.ReviewedListingContent` SPI and the listing queue's `otherContent`
     are deleted; `GroupClassService` no longer calls into `tutors` on a class change; the listing decision no longer approves or rejects classes.
   - `GroupClassReview` (now a public service in `tutoring.application`): `GET /api/v1/platform/tutoring/group-class-reviews` (cursor paging, oldest first;
     title, description, subject, age groups, the new image, the last approved image, `contentRev`, `everApproved`) and
     `POST /api/v1/platform/tutoring/group-classes/{classId}/review` (204; `decision` APPROVE or REJECT, a `reasonCode` for REJECT, the `contentRev` read), both
     `platform.tutors.review`. Errors: 403 `tutor.review_own`, 404 `tutoring.group_class_not_found`, 400 `tutor.reason_required`, 409
     `tutoring.group_class_not_pending`, `tutoring.group_class_changed`, `tutor.not_verified` (an approval needs the tutor in good standing:
     `TutorContacts.inGoodStanding`). The class row is locked, so two reviewers cannot both decide.
   - Reasons: `INCOMPLETE`, `UNREADABLE`, `NOT_ACCEPTED`, `IMAGE_NOT_ACCEPTED`, `OTHER` (the class's own list; no note). A rejection returns the class to DRAFT and the
     tutor's `TutorClassView` carries `reasonCode` (only while DRAFT), `reviewedAt` and `everApproved`; sending the class again clears the reason.
   - Notification `TUTORING_GROUP_CLASS_REVIEWED` (generic, to the tutor, one per decision, path `/tutoring/teaching/group-classes/{id}`).
   - Audit `tutoring.group_class.review` (ids, decision, reason code, revision; never a word).
2. **Web.** The console's Tutors page has a third tab "Classes" (`components/console/tutor-class-reviews.tsx`): a card per waiting class with its words as plain
   text, the new picture and (when it differs) the one families see now, a "new class" or "change of an approved class" badge, Approve and "Return to draft"
   (`ReasonDialog` now takes its codes and catalog branch as props). The tutor's group classes tab says that only the class waits (and that running times go
   on, from `everApproved`) and shows the reason of a returned class. Notification links open the tutor's list of classes (`lib/notifications/deep-link.ts`).
3. **Phone.** The tutor's class card shows the waiting state, "running times go on" and the reason of a returned class (`knownReviewReason`); the notification path
   opens the tutor's classes (`lib/groups/notifications.ts`). Reason words are `mobile.groups.tutor.reason.*` (plural-free).
4. **Count texts.** Web `school.timetable.rooms.seats` is an ICU plural (`1 seat`) in en and am. The phone stays plural-free: `mobile.groups.times.total` reads
   "Total for all classes ({count}): {amount}", `mobile.groups.class.upTo` "Most learners in a class: {count}", `mobile.groups.tutor.section.minimum` "Paid learners
   needed for the class to run: {count}." The web learner counts the walk fixed on its branch (`groupClasses.detail.upTo`, `groupClasses.tutor.section.placesLine`
   and `minNote`) are in that branch, not here.

## Tests

`GroupClassReviewTest` (a new class waits and the tutor stays LISTED and found; a changed class is hidden until approved while the profile, the running time and the
paying family stay; a numbers-only change does not send it back; an old revision is refused and the new one approves; a rejection needs a reason and returns the
class to DRAFT with the code, running times continue, resubmitting clears it and a second decision is a second notice; reviewer self-review is refused; an approval
needs a tutor in good standing; archived classes leave the queue; tutors and families never read it), `GroupClassReviewNoTextLeakTest` (the words stay in the class
row and the queue: not in audit, events, notifications, the idempotency store or the log), `GroupClassesTest` (the first test is now the per-class flow), matrix
cases `GET platform tutoring group class reviews` and `POST a platform tutoring group class review`, web (`tutors.test.tsx`, `groups.test.tsx`,
`count-texts.test.ts`, `tutoring-deep-links.test.ts`) and phone (`rules.test.ts`, `catalog.test.ts`, `notifications.test.ts`, `tutoring/notifications.test.ts`).

## Merge notes for the coordinator

- `origin/dev/marketplace-demo` adds an `otherContent` block to `ListingCard` in `apps/web/components/console/tutors-view.tsx` and a test for it; **drop both when
  merging**: the field no longer exists (the class queue replaces it), and its "Sending a class for review also sends your listing back to review" sentence in
  `groupClasses.tutor.hint` is already replaced here. Its `plurals.test.ts` and the three plural texts it fixed do not clash with this branch.
- The generated files and the catalogs (`packages/i18n/messages/{en,am}.json`, union by key) were regenerated here (`openapi:export`, `codegen`, `authz:matrix`); take the merged side and regenerate once more.
- Demo seed scripts of that branch that publish a class through the listing approval need `POST /platform/tutoring/group-classes/{id}/review` instead.

## Follow-ups and decisions to confirm

- A class that a reviewer returns keeps its weekly times as they are; a class that goes back to review keeps `approved_image_media_id` so enrolled families still read
  the last approved picture.
- The class words an enrolled family reads in their own enrolment views are the current ones (unchanged from M47); only the picture is held back.
- Amharic texts are first drafts and need native review.
