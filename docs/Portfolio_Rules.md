# Portfolio rule book (M12a)

Plain-language rules for children's portfolios (their own work, photos and drawings), written for the owner to review
**before** the code that enforces them. A portfolio stores a child's work and shows it to teachers and families, so privacy and
consent come first.

- Source: Implementation Plan M12, Database Design 4.16 and 4.9, Spec Review R-09, R-30, D2, D8-D13, spec 100, 124, 126, 131.
- **When a rule is silent or unclear, the most restrictive behaviour was chosen.** Every such place is marked
  **(added by the implementer)** and is listed again in "Open questions" at the end. Please confirm or relax each one.
- Every rule has at least one automated test, named after the rule (`Class.method`, all in
  `apps/backend/src/test/java/com/nemaz/school/portfolio`, except the endpoint matrix). The names below are a promise: if
  one is missing or red, the rule is not enforced.
- Collections, formal feedback with rubrics, objective tags and featured work for the class and the school are built (M20, P10 to P13)
  and ship **switched off** behind the school setting `portfolio.full.enabled` (P8). Sharing to the class story stays deferred (P6).

## Words used in the rules

| Term | Meaning |
|---|---|
| Item | One piece of work (text, photo, drawing, scan, document). |
| Active | The account is ACTIVE, the school is ACTIVE, and the person's link to the school, class or child is ACTIVE and not ended. |
| Own guardians | The student's guardians whose link is ACTIVE, **not custody-restricted**, with `can_view_academics`. Read live on every request, like everywhere else. |
| Reviewer | For one item: an ACTIVE LEAD or CO_TEACHER of the item's class; an ACTIVE SUBJECT_TEACHER of that class when the item's subject is theirs; a class manager (`class.manage` over the class); a holder of `school.portfolios.review` over the school (school, organization, country and platform administrators). |
| Effective visibility | The **lower** of the item's own visibility and the school cap `portfolio.max_visibility` (default GUARDIANS). Order: STUDENT_TEACHER < GUARDIANS < CLASS < SCHOOL. |
| Beyond own guardians | Effective visibility CLASS or SCHOOL. |
| Withheld media | The item is shown but its pictures and files are not (consent, see P4). |

## P1 Creating

1. A student creates items about their **own** work only if the `portfolio` feature is on for the school, the school
   setting `portfolio.student_create.enabled` is on (default **false**, decision of 1 December 2026: like every student-facing feature it is off until a school turns it on) and they are an ACTIVE student of the school. Managed
   accounts sign in by class code and call the API as the student. A person who is not a member of the school gets 404
   (`school.not_found`); a member who may not create gets 403.
2. Item types now: **TEXT, PHOTO, DRAWING, SCAN, DOCUMENT**. TEXT carries text and no file; PHOTO and DRAWING carry images;
   SCAN images or PDF; DOCUMENT a PDF. 1 to 10 files per item. A file belongs to **one** item.
3. **AUDIO and VIDEO are deferred (documented decision).** The media pipeline has no audio type at all and videos are stored
   as uploaded (no re-encoding, no metadata stripping, no poster), so they cannot meet "originals never served, metadata
   stripped". The values are reserved in the database; asking for them answers 422 `portfolio.item_type_unsupported` and the
   media purpose PORTFOLIO accepts images and PDFs only. No pipeline rule was weakened.
4. Media goes through the new purpose **PORTFOLIO** (context SCHOOL). Who may read a file is decided by the item it is
   attached to, never by a separate ACL (R-30). Until it is attached, only its uploader reads it.
5. Fields: title (required, 120), description (1000), reflection "what I learned" (1000), text content (5000, TEXT only),
   work date (not in the future; default today), optional class (one the student is ACTIVE in; drives review rights) and
   optional subject (a subject of the school). **(added by the implementer)** If the class is omitted and the student is ACTIVE in
   exactly one class, that class is used; otherwise the item has no class and only holders of `school.portfolios.review`
   review it.
6. Visibility is chosen per item: STUDENT_TEACHER, GUARDIANS, CLASS or SCHOOL. **(added by the implementer)** The default is
   GUARDIANS, the default of Database Design 4.16 (the child's own family); effective visibility is then lowered by the cap (P4).
7. A student saves a DRAFT or submits at once (`mode`).
8. **Teacher quick capture** (spec 126): an ACTIVE LEAD, CO_TEACHER or SUBJECT_TEACHER of a class creates an item **for** a student
   ACTIVE in that class. ASSISTANTs only while `portfolio.assistants_can_capture` (default **off**). Class managers,
   administrators, students and guardians cannot. `created_by` is the teacher; the item is **auto-APPROVED**, the history has
   a CAPTURED row and the audit log a `portfolio.item.quick_capture` row (ids only). It is visible only by the rules of P4.
   **(added by the implementer)** A quick capture with media says whether other children may appear (`showsOtherChildren`); if
   the teacher says nothing it counts as **true** (P4).
9. Text is plain text, cleaned like announcements (control, bidirectional and zero-width characters removed), bounded, and
   **never** put in logs, events, audit metadata or notifications.
10. **(added by the implementer)** At most 100 items a day per user (429 `portfolio.rate_limited`).

Tests: `PortfolioCreateTest.studentCreatesDraftThenSubmits`, `.submitInOneCall`, `.studentCreateSwitchedOffRefuses`,
`.featureFlagOffAnswers403`, `.onlyActiveStudentsOfTheSchoolMayCreate`, `.audioAndVideoAreRefusedWithTheDeferralError`,
`.itemTypeAndMediaMustMatch`, `.textIsCleanedAndBounded`, `.classMustBeOneTheStudentIsActiveIn`, `.classDefaultsWhenTheStudentHasExactlyOne`,
`.subjectMustBelongToTheSchool`, `.mediaMustBeReadyOwnPortfolioUpload`, `.oneFileBelongsToOneItem`, `.createIsIdempotent`,
`.portfolioIsCreatedLazilyOncePerStudentAndSchool`, `.visibilityDefaultsToGuardians`, `.workDateCannotBeInTheFuture`,
`.createIsRateLimited`; `PortfolioQuickCaptureTest.leadCoAndSubjectTeachersMayCapture`, `.assistantsOnlyWhenTheSettingIsOn`,
`.teacherOfAnotherClassIsRefused`, `.managersStudentsAndGuardiansCannotCapture`, `.studentMustBeActiveInThatClass`,
`.capturedItemIsApprovedAndAuditedWithoutText`, `.capturedItemFollowsTheVisibilityRules`,
`.groupPhotoNeedsTagsOrAConfirmation`, `.showsOtherChildrenDefaultsToTrue`; `PortfolioMediaAccessTest.uploadNeedsAnActiveStudentOrTeacher`,
`PortfolioSettingsTest.settingsFlagAndPermissionAreSeeded`.

## P2 Status workflow

```
            create                 submit                 review
 (nothing) ───────► DRAFT ──────────────────► SUBMITTED ───────────► APPROVED ──archive──► ARCHIVED
     │                                           ▲  │                    ▲                   │
     │ quick capture (teacher)                   │  ├── CHANGES_REQUESTED│                   │
     └────────────────────────► APPROVED         │  │         │ resubmit  └──── unarchive ────┘
                                                 └──┘◄────────┘         (reviewers only)
                                                    └── REJECTED (end)
```

1. DRAFT is visible to its **creator only**. The student edits a DRAFT or a CHANGES_REQUESTED item (and nobody else edits
   it) and submits it; resubmitting after CHANGES_REQUESTED makes a **new SUBMITTED row** in the history.
2. A reviewer decides on a SUBMITTED item: APPROVE, REQUEST_CHANGES (needs a note) or REJECT (needs a note). REJECTED is the end:
   the student cannot resubmit it **(added by the implementer)**. A reviewer may lower the item's visibility while approving, never raise it.
3. Only an APPROVED item can be archived (by the student or a reviewer) and unarchived (**by a reviewer only**, the
   consent gate of P4 runs again) **(added by the implementer: a student cannot undo a teacher's archiving)**. ARCHIVED is
   visible to the student and the reviewers only.
4. Every transition (including featured, archive, unarchive and delete) **appends** a row to `portfolio_approvals`: actor,
   from and to status, optional note (500). The table is append-only: a database trigger refuses UPDATE and DELETE. The
   note is visible to the student, the item's reviewers and administrators, **never to guardians or classmates**. The history
   (`GET .../history`) is for the student and the reviewers only.
5. **Reviewers** are defined under "Words". **(added by the implementer)** ASSISTANTs and subject teachers of another subject are
   not reviewers; nobody reviews a quick capture (it is approved and audited).
6. **Deleting.** A student deletes their own DRAFT, SUBMITTED or CHANGES_REQUESTED item. A reviewer deletes an item in any
   status. Soft delete (`deleted_at`): the item disappears for everybody, its files are discarded through `MediaService.discard`.
   **(added by the implementer)** The text of the item and its comments is erased at once; the row, the history and the audit
   rows remain as a tombstone. An APPROVED item is otherwise removed only on a data-subject request: the hook
   (`PortfolioItemService.erase`, the same soft delete without the reviewer check) exists, the erasure workflow is not built.
   **(added by the implementer)** Switching `portfolio.student_create.enabled` off stops students from creating, editing and
   submitting, never from deleting their own unreviewed items.
7. **Featured.** A reviewer sets or clears `is_featured` on an APPROVED item (the history gets a FEATURED or UNFEATURED row).

Tests: `PortfolioWorkflowTest.everyLegalTransitionWorks`, `.everyIllegalTransitionIsRefused`, `.draftIsVisibleToItsCreatorOnly`,
`.studentEditsOnlyDraftAndChangesRequested`, `.resubmissionAppendsANewSubmittedRow`, `.changesRequestedAndRejectedNeedANote`,
`.rejectedIsTheEnd`, `.reviewerMayLowerVisibilityNeverRaise`, `.historyIsAppendOnlyInTheDatabase`,
`.everyTransitionAppendsOneHistoryRow`, `.noteIsVisibleToStudentAndReviewersNeverGuardians`, `.historyIsForStudentAndReviewersOnly`,
`.reviewersAreExactlyTheDefinedPeople`, `.studentDeletesOnlyDraftSubmittedAndChangesRequested`,
`.reviewerDeletesAnyStatusAndTheTextIsErased`, `.deletedItemIsGoneForEveryoneAndItsMediaIsDiscarded`,
`.featuredOnlyOnApprovedItemsByReviewers`, `.archiveHidesFromEveryoneButStudentAndReviewers`, `.unarchiveIsForReviewersAndRerunsTheGate`,
`.reviewQueueListsOnlySubmittedItemsForReviewers`.

## P3 Notifications

1. `PORTFOLIO_SUBMITTED` goes to the item's class teachers who review (LEAD, CO_TEACHER, matching SUBJECT_TEACHER) when an item is
   submitted or resubmitted.
2. `PORTFOLIO_REVIEWED` goes to the **student** after a review and after a quick capture (managed accounts have no push: in-app only).
3. `PORTFOLIO_NEW_ITEM` goes to the student's own guardians **once per approved item**, when the item is APPROVED and guardian-visible
   (effective visibility GUARDIANS or higher): guardians with an ACTIVE, unrestricted link, `can_view_academics` **and**
   `can_receive_notifications`. The setting `portfolio.notify_guardians` (default on) turns it off.
4. `PORTFOLIO_COMMENT` goes to the student when somebody else comments **(added by the implementer: not to guardians, to keep
   the volume low)**.
5. Texts are generic ("A portfolio item is ready for review", "Your portfolio has an update", "A new item was added to your child's
   portfolio"): no item title, reflection, comment, note or child's name. `data.path` is `/portfolio/items/{id}`.
6. Listeners are idempotent (`alreadyNotified`); a redelivered event creates nothing new. The guardian notification is
   re-checked live when the listener runs (an item that is no longer guardian-visible, or a link that was restricted meanwhile, notifies nobody).

7. (M20) Three more types follow the same rules (generic text, idempotent, re-read when the handler runs, nothing while `portfolio.full.enabled` is off):
   `PORTFOLIO_COLLECTION_SUBMITTED`, `PORTFOLIO_COLLECTION_REVIEWED` (P10) and `PORTFOLIO_FEEDBACK` (P11).

Tests: `PortfolioNotificationTest.submissionNotifiesReviewersGenerically`, `.reviewNotifiesTheStudentGenerically`,
`.approvalNotifiesEligibleGuardiansOncePerItem`, `.guardiansAreNotNotifiedWhenTheSettingIsOff`,
`.restrictedPendingAndNonNotifiedGuardiansGetNothing`, `.guardiansAreNotNotifiedWhenTheItemIsNotGuardianVisible`,
`.notificationsNeverContainTitleReflectionOrNames`, `.listenersAreIdempotentUnderRedelivery`, `.commentNotifiesTheStudent`.

## P4 Visibility (the core)

1. A non-creator sees an item only when its status is **APPROVED**. The student sees their own items in every status; the
   reviewers see every status except DRAFT; ARCHIVED is for the student and the reviewers only; a deleted item is seen by nobody.
2. Audiences by effective visibility:
   - **STUDENT_TEACHER**: the student and the item's reviewers.
   - **GUARDIANS**: adds the student's own guardians. No consent is needed for this audience.
   - **CLASS**: adds the ACTIVE students and teachers of the item's class (while the student is still ACTIVE in that class).
     They get BASIC student data only (name, avatar) and **no guardian data** of any child.
   - **SCHOOL**: adds every ACTIVE student and staff member of the school. Guardians of other children never see it.
3. School cap `portfolio.max_visibility` (default **GUARDIANS**): CLASS and SCHOOL are off until a school raises it. It lowers
   the effective visibility of existing items too, and raising it later restores them (the stored visibility is never rewritten).
4. A **former** student (withdrawn, left the school) and their guardians lose access at once; a student who only left the
   class keeps their own items but no longer sees the class's items. **(added by the implementer: history stays closed to former
   members, as in the feed)**
5. **Media consent (R-09).** An item with files needs MEDIA_PUBLICATION consent GRANTED for the student (`ConsentService`,
   UNKNOWN counts as no, re-read on every request) when it is visible **beyond own guardians** or when `showsOtherChildren`
   is true. Other children who appear are **tagged** (ACTIVE students of the school, at most 20); every tagged child needs consent
   too. With **no tags** the creator must send `confirmNoUnconsentedStudents: true` ("no child without consent appears"), which is
   stored with the time and audited. The gate runs when an item becomes visible (approval, unarchive) and fails with 422
   `portfolio.media_consent_missing` (with the ids, names only for callers who may see the roster) or 422
   `portfolio.media_confirmation_required`. The confirmation is dropped when the files or tags change. Text-only items never
   need consent.
6. **Withholding.** On every read the same rule is applied live: when consent is missing (withdrawn, refused, a guardian link
   ended) or the confirmation is missing, the item stays but `media` is empty and `mediaWithheld` is true, and the signed-URL
   endpoint answers 404 for those files. Not withheld from: the student and the reviewers (they see a warning flag) and, when the
   reason is the student's **own** consent, the student's own guardians. **(added by the implementer)** When the reason is
   another tagged child (or the missing confirmation about others), the student's own guardians are also withheld: they must not
   see a child whose own guardians have not agreed. Granting consent again brings the files back without any action.
   **(added by the implementer)** The same live test covers a school that raises its cap after an item was approved: an item that
   reaches CLASS or SCHOOL only now, without consent or the creator's confirmation, shows its text but withholds its files (the
   creator cannot confirm an approved item: archive it and add it again, or the school lowers the cap).
7. Media access follows the item (R-30): draft files are read by their creator only; submitted files by the student and the
   reviewers; approved files by the item's audience (minus withholding); archived files by the student and the reviewers; files
   of a deleted item by nobody. A signed URL is never issued for an image original (images only as re-encoded variants).
8. Oversight reads (**added by the implementer**): when somebody sees an item only because they hold `school.portfolios.review` (not as
   a teacher of the class), the read is audited (`portfolio.item.read_oversight`, ids only; spec 131).
9. **Work of a student who is no longer enrolled** (owner decision D49, 3 December 2026). When the student has no ACTIVE enrollment in
   the item's school, their approved work is **not shown to the CLASS or SCHOOL audience**: classmates, other students and staff who
   do not review the item get the same 404 as for an unknown item in the single read, the files answer 404, and it is in no list. The
   school setting `portfolio.showcase.include_withdrawn` (default **false**) keeps it instead.
   - **Who counts as no longer enrolled (added by the implementer: the most restrictive reading):** every enrollment status but ACTIVE:
     WITHDRAWN, TRANSFERRED, GRADUATED, SUSPENDED and PENDING. A student who is ACTIVE again (reinstated, suspension lifted) is shown
     again without any other action; nothing about the item is rewritten.
   - **Reviewers keep their access** (P2.5, including holders of `school.portfolios.review`): the single read, the files, the student's
     portfolio, the history and their actions (archive, delete, feature) are unchanged.
   - **Galleries and showcases list the same work to everybody** (added by the implementer): the school gallery, the school showcase,
     the class gallery and the class showcase leave the work out for reviewers and administrators too, while the setting is off.
   - **The class audience** follows the same rule. Leaving the school through the usual paths also ends the class membership, which
     already hides CLASS work from classmates (P4.4); the setting never lifts that, so keeping the work brings back the school-wide
     view only for such a student.
   - **Leaving only a class** (still ACTIVE in the school) is not leaving the school: nothing changes beyond P4.2 and P4.4.
   - The setting widens nothing else: the stored visibility, the school cap, the consent gate (P4.5, P4.6), moderation take-downs and the
     rules for guardians (the student's own guardians already lose access, P4.4) apply as before.

Tests: `PortfolioVisibilityMatrixTest.everyStatusVisibilityAndPersonFollowsTheMatrix` (status x effective visibility x 14 personas,
single reads and list inclusion), `.theSchoolCapLowersEffectiveVisibilityAndRaisingItRestoresIt`,
`.guardianAudienceNeedsALiveActiveUnrestrictedLinkWithAcademics`, `.formerAndWithdrawnStudentsLoseAccess`,
`.classAudienceSeesBasicStudentDataAndNoGuardianData`, `.payloadsNeverCarryPrivateStudentFields`,
`.oversightReadsAreAudited`; `PortfolioWithdrawnStudentTest.aWithdrawnStudentsWorkIsHiddenFromOtherStudentsAndStaffByDefault`,
`.reviewersKeepTheirAccessButNoGalleryOrShowcaseListsTheWorkToThem`, `.theSchoolMayKeepTheWorkAndSwitchingItOffHidesItAtOnce`,
`.keepingTheWorkNeverLiftsTheMediaConsentGate`, `.everyStatusOtherThanActiveCountsAsNoLongerEnrolledForTheClassToo`,
`.aReinstatedStudentsWorkIsShownAgain`, `.leavingOnlyTheClassDoesNotCountAsLeavingTheSchool`,
`.theSwitchIsPerSchoolAndOnlyTheSchoolsSettingsManagersTurnIt`; `PortfolioConsentTest.classAndSchoolMediaNeedConsentAtApproval`, `.ownGuardiansNeedNoConsent`,
`.withdrawalWithholdsFromClassmatesButNotFromStudentReviewersOrOwnGuardians`, `.grantingConsentAgainRestoresTheMedia`,
`.aTaggedChildWithoutConsentWithholdsEvenFromOwnGuardians`, `.confirmationIsRequiredWithoutTagsAndIsAudited`,
`.confirmationIsDroppedWhenFilesOrTagsChange`, `.raisingTheCapNeverExposesUnconsentedMedia`, `.textOnlyItemsNeedNoConsent`,
`.taggedStudentsMustBeActiveInTheSchool`; `PortfolioMediaAccessTest.draftFilesAreReadByTheCreatorOnly`,
`.submittedFilesAreReadByStudentAndReviewers`, `.approvedFilesFollowTheAudience`, `.archivedFilesAreForStudentAndReviewers`,
`.deletedItemFilesAreNobodysAndAreDiscarded`, `.withheldFilesAnswer404`, `.imageOriginalsAreNeverSigned`,
`.unattachedUploadIsReadableByItsUploaderOnly`, `.mediaDeletedClearsTheAttachment`.

## P5 Comments (encouragement)

1. Comments exist only on **APPROVED** items that are guardian-visible (effective visibility GUARDIANS or higher). Who may write:
   the student, the student's own guardians (while `portfolio.comments.guardians_enabled`, default on) and the item's
   reviewers. **(added by the implementer)** A teacher who is not a reviewer of the item (an assistant, a subject teacher of another
   subject) cannot comment.
2. **Who may read:** the student, the student's own guardians and the item's reviewers, whatever the item's audience.
   **Never classmates, other families or other teachers, even on CLASS and SCHOOL items** (the audience of a comment is always these
   three groups, whoever wrote it).
3. A custody-restricted, revoked or pending guardian can neither read nor write comments, from the very next request.
4. Plain text, 1 to 500 characters, cleaned like P1; 30 comments an hour per user (429 `portfolio.rate_limited`).
5. Guardian and student authors appear by **role label only** ("Parent", "Student": `authorRole`, no name, no id); an author sees
   `mine: true`. Reviewers appear by name.
6. Reviewers hide a comment with a reason (audited; the comment stays as a **tombstone**: status HIDDEN, no text for anyone but
   the author and the reviewers). The author deletes their own (the text is erased). Nobody else can.
7. No comment text in notifications, events or audit metadata.

Tests: `PortfolioCommentTest.onlyApprovedGuardianVisibleItemsAcceptComments`, `.whoMayWriteComments`,
`.commentsAreVisibleOnlyToStudentOwnGuardiansAndReviewers`, `.commentsStayPrivateOnClassAndSchoolItems`,
`.restrictedRevokedAndPendingGuardiansLoseCommentsAtOnce`, `.guardianCommentsCanBeSwitchedOff`, `.authorsAppearByRoleLabelOnly`,
`.reviewerHidesWithAReasonAndLeavesATombstone`, `.authorDeletesOwnCommentAndTheTextIsErased`, `.otherPeopleCannotHideOrDelete`,
`.commentsAreRateLimited`, `.commentTextIsCleanedAndBounded`.

## P6 Sharing to the class story (U-26)

"The class story" is the class feed (Class Story, Implementation Plan M8): an item is shared as an **ordinary class post of type
ACHIEVEMENT** (not as one of the 24-hour `stories`: a post carries several pictures and stays). The post belongs to the feed (its
visibility predicate, its consent gate, its media policy, its notifications); this module decides only whether an item may be shared,
and tells the feed when the post must go. Everything below is **added by the implementer** (the earlier text said "deferred") and
follows the rule "when silent, the most restrictive".

1. **Switch.** The school setting `portfolio.share_to_story.enabled` (default **false**) and the feed feature. Off: 403
   `portfolio.share_disabled`, `capabilities.shareToStoryAvailable` and every item's `canShareToStory` false.
2. **Who shares.** A **reviewer of the item** (P2) who also speaks for the class: the ACTIVE LEAD or CO_TEACHER of the item's class, or a
   class manager (a `class.manage` grant, a school administrator included), **and** who may post to that class's feed (the feed's
   own rule, which also refuses an archived class). A subject teacher who reviews the item, an assistant and a holder of
   `school.portfolios.review` who neither teaches nor manages the class cannot (403 `portfolio.share_not_allowed`; the others who
   cannot review at all get the usual 403 `portfolio.review_not_allowed` and 404). **Never a student or a guardian** (they may
   not ask either: a request path is a follow-up).
3. **Which item.** APPROVED, not taken down by a moderation case, with a class, an **effective** visibility (the item's, lowered by the
   school cap) of CLASS or SCHOOL, at least one READY **image** (documents and PDFs are never shared; text-only items have nothing to
   show), whose student is still an ACTIVE student of the class and is presented (P4.9). Otherwise 409
   `portfolio.share_not_eligible` or `portfolio.share_no_images`. An item has **one live post**: sharing it again is 409
   `portfolio.already_shared` (the post can be deleted by its author, which frees the item to be shared again).
4. **What is copied.** The item's **title** becomes the post's text and its **images** become the post's pictures, as **feed-owned
   copies** (`MediaService.copyImage`: a new media row of purpose POST in the class's context, owned by the sharer, the stored
   objects copied inside the store, nothing re-uploaded). Never the description, reflection, written text, review notes, comments,
   documents or the names of tagged children. **Why a copy and not the same file:** a file has one owner purpose and one policy (R-30);
   referencing it from the post would have made the portfolio's policy decide who reads a feed picture and the feed's deletion
   discard a portfolio file. With a copy each place has its own file and its own policy, and **one consent decision**: the post tags
   the student and every child tagged on the item, so the feed's live test and the portfolio's live test (P4) read the same
   `ConsentService` for the same children on every request.
5. **Consent.** Every child shown (the student and the item's tagged children) needs MEDIA_PUBLICATION consent GRANTED **now**: 422
   `portfolio.media_consent_missing` with `students` (names only for a sharer who sees the class roster). When no other child is
   tagged the **sharer** must send `confirmNoUnconsentedStudents: true` ("nobody without consent appears"), whatever the item's own
   confirmation said: 422 `portfolio.media_confirmation_required`. The confirmation is stored on the post (`media_confirmed_by`) and
   audited. The feed runs its own gate again when it publishes, and nothing is copied for a refused share.
6. **After sharing.** The post is published at once (families are notified as for any post) and read like every post: a withdrawal or
   refusal of consent hides its pictures from everybody but the author and the moderators **on the next request**, and they return
   when consent is granted again. The post's pictures and tagged children cannot be changed (409 `feed.shared_post_locked`, a changed
   set would be a second, silent consent decision); its text, comment switch and pin can.
7. **When the post is withdrawn** (it is deleted, its copies are discarded, unless a moderation case holds the post as evidence;
   audited as `feed.post.withdraw` with the reason code; **no history of the item changes**): the item is **archived**, **deleted** or
   erased, **taken down by a moderation case** (HIDE or REMOVE), the school's audience cap falls **below CLASS**, or the student
   **leaves the class** or the school. The first three happen in the same transaction as the change; the cap and the roster arrive as
   events and apply within moments. A restore, an unarchive or a higher cap **does not bring the post back**: the item is shared
   again (a new post, new copies). The comments and reactions of a withdrawn post go with it.
8. **Who sees that it is shared.** The item's `sharedToStory` (post id, class id, time) is part of the view for the student and the
   item's reviewers only, so a child can see that their work is on the class feed; guardians and classmates meet it as a post.
9. **Audit.** `portfolio.item.share_to_story` and `feed.post.share` (ids, counts, class; never text), `feed.post.withdraw` (ids, reason
   code), `media.copy` (ids, purpose). No text of the item is in an event, a notification, a log or an audit row
   (`PortfolioShareTest.theItemsTextIsOnlyInThePost`; the post's own text is the feed's).

Tests: `PortfolioShareTest` (`leadCoTeacherAndClassManagerShareAndTheOthersCannot`, `aSubjectTeacherWhoReviewsTheItemStillCannotSpeakForTheClass`,
`theSwitchIsOffByDefaultAndTheCapabilityFollowsIt`, `onlyApprovedClassWideItemsWithPicturesOfAStudentWhoIsStillInTheClassCanBeShared`,
`theItemBecomesAClassPostWithCopiedPhotosAndOnlyItsTitle`, `theItemShowsItsShareToTheStudentAndReviewersOnlyAndOffersItOnce`,
`withNobodyElseTaggedTheSharersConfirmationIsRequiredAndIsStored`, `everyChildShownNeedsConsentAndTheTeacherSeesWhoLacksIt`,
`aWithdrawalOfConsentHidesThePhotosOfTheStoryAtOnceAndGrantingBringsThemBack`, `theSharedPostKeepsItsPhotosAndTagsButItsTextCanBeEdited`,
`whenTheAuthorDeletesThePostTheItemCanBeSharedAgain`, `archivingTheItemWithdrawsThePostAndItsCopiesButNotTheOriginals`,
`deletingTheItemWithdrawsThePost`, `aModerationDecisionThatHidesTheItemWithdrawsThePost`, `aSchoolCapBelowClassWithdrawsThePostWithinMoments`,
`aStudentWhoLeavesTheClassTakesTheirStoryOffTheClassFeed`, `theItemsTextIsOnlyInThePost`); the media copy is also covered there.

## P7 Reads and lists

All lists are filtered in SQL by the same predicate as the single read, keyset paged (`CursorPage`), and answer 404 to callers who
cannot see the school, student or item and 403 to members who lack the permission.

1. `GET /schools/{s}/students/{student}/portfolio`: the student's portfolio, for the student, their own guardians, their teachers,
   class managers and holders of `school.portfolios.review`; **everybody else gets 404** (classmates and other families use the
   galleries) **(added by the implementer)**. Each caller gets the items they may see (guardians: APPROVED and guardian-visible only).
2. `GET /schools/{s}/portfolio/mine`: the items the caller created or that are about them, in every status.
3. `GET /schools/{s}/classes/{c}/portfolio/review-queue`: SUBMITTED items of the class, oldest first, for reviewers only (a
   subject teacher sees only their subject's items).
4. `GET /schools/{s}/classes/{c}/portfolio/gallery`: APPROVED items of effective visibility CLASS or SCHOOL, for members of the class,
   without the work of students who are no longer enrolled (P4.9).
5. `GET /schools/{s}/portfolio/gallery`: APPROVED items of effective visibility SCHOOL, for ACTIVE members of the school, without the
   work of students who are no longer enrolled (P4.9).
6. `GET /me/portfolio`: a guardian's combined view across their children, **APPROVED and guardian-visible only**, optional `studentId`.
7. Payloads carry media ids and variant names, never URLs. Students appear with BASIC data only (id, name, avatar): date of birth,
   gender and username never appear. The review note and history only for the student and reviewers. One portfolio per
   student per school, created lazily with the first item.

Tests: `PortfolioListsTest.studentPortfolioForStudentGuardianAndReviewers`, `.mineListsEveryStatus`, `.classGalleryShowsClassVisibleApprovedItemsOnly`,
`.schoolGalleryShowsSchoolVisibleItemsToSchoolMembersOnly`, `.guardianCombinedViewAcrossChildrenWithFilter`, `.listsAreKeysetPaged`,
`.invalidCursorIs400`, `.capabilitiesDescribeTheCaller`; the single-read matrix is in P4.

## P8 Settings, permission, flag

Settings (school scope, repeatable seed `R__20`): `portfolio.full.enabled` false (M20: collections, formal feedback, objective tags,
showcases and the school-level feature; while off, every one of those endpoints answers 403 `portfolio.full_disabled` after the 404 for strangers,
and no item shows feedback counts or the M20 controls), `portfolio.student_create.enabled` false, `portfolio.max_visibility` GUARDIANS,
`portfolio.assistants_can_capture` false, `portfolio.notify_guardians` true, `portfolio.share_to_story.enabled` false (P6),
`portfolio.comments.guardians_enabled` true, `portfolio.showcase.include_withdrawn` false (P4.9). Permission `school.portfolios.review` (`R__40`, `Permissions`; PLATFORM, COUNTRY,
ORGANIZATION and SCHOOL administrators). Feature flag **`portfolio`** (the existing key; 403 `portfolio.feature_disabled`).

## P9 Reporting and moderation (U-27)

A portfolio item is a reportable target (`docs/Safeguarding_Rules.md` rules 30 to 35; code `PortfolioModeration`, migration `V20_01`).

1. **Who may report:** exactly the people who may read the item now, because the report is resolved through `PortfolioAudience.find`
   (P4), not through a second rule. Everybody else, drafts included, gets the same 404 as the item. The item says whether the caller
   may report it (`capabilities.canReport`: false for its creator and for an item a case took down).
2. **The case is about the creator** (the student, or the teacher who captured the item), who cannot report their own item (409
   `moderation.cannot_report_own`); the student and their guardians can report an item a teacher captured.
3. **HIDE and REMOVE** set `moderation_hidden_at`: the item is then visible to its creator only, in the single read, every list and
   gallery, the guardian's `GET /me/portfolio`, the comments and the media policy (the same predicate, so they cannot disagree);
   reviewers, teachers, guardians, classmates and administrators get 404. The school's moderators read it and its files through the
   case. The status and the history are not touched, so nothing but the case's restore can show it again (a REMOVE cannot be
   restored by the case).
4. **A taken-down item** can be read and deleted by its creator, not edited, submitted or discussed (409 `moderation.content_held`).
   No notification is sent about it, now or later.
5. **Evidence hold:** while a case concerns an item (`moderation_case_id`), a delete only takes it out of every read; its text, tags,
   comments and files are kept, and a file cannot be taken off it by an edit. The hold is released by a retention job (M21, U-27).

Tests: `PortfolioModerationTest`, `PortfolioModerationNoTextLeakTest`, `AuthorizationMatrixTest` (`POST report a portfolio item`).

## P10 Collections (M20)

A collection is a set of a student's **own** items that the student curates (a term, a project, a learning goal, anything) and a teacher
approves before the family sees it. It is the student's text (title, description) about their own work.

1. **Switched off** until the school turns `portfolio.full.enabled` on (403 `portfolio.full_disabled`, after the 404 for people who cannot see the
   school). A student also needs `portfolio.student_create.enabled` (as for items) to create, edit, submit, reopen and archive.
2. **Creating.** An ACTIVE student creates a collection with a title (120), a description (1000), a type (SUBJECT, PROJECT, LEARNING_GOAL or
   CUSTOM), an optional class (the same default as an item: the only class they are ACTIVE in), an optional subject of the school and up to 50
   **own, not deleted** items (400 `portfolio.collection_item_invalid`; 400 `portfolio.collection_too_many_items`). The same item may be in several
   collections. 20 collections a day (429). Text is plain text like all portfolio text.
3. **Audience (the most restrictive choice, added by the implementer).** A collection can be shown to STUDENT_TEACHER or GUARDIANS only (400
   `portfolio.collection_visibility_invalid` for CLASS or SCHOOL; default GUARDIANS), lowered by the school cap exactly like an item. Reason: a
   collection's text has no report path (rule P9 covers items and comments), so it never reaches classmates, other families or the school.
   It is read by: its student (any status), the collection's **reviewers** (any status but DRAFT; the people who review an item of that class and
   subject: LEAD and CO teachers, the SUBJECT_TEACHER of its subject, class managers, holders of `school.portfolios.review`) and, only while it is
   APPROVED and its effective visibility is GUARDIANS, the student's own guardians (ACTIVE, not custody-restricted, `can_view_academics`, read live).
   ARCHIVED is for the student and the reviewers only. Everybody else gets the same 404 as for an unknown id. One SQL predicate
   (`PortfolioAudience.viewableCollection`) serves the single read, every list and the review queue.
4. **The items inside never get a wider audience.** A viewer sees a collection's item only if the item's own rule (P4: status, effective
   visibility, own guardians, consent withholding) lets them see it, and sees it exactly as the item itself would be shown (files withheld while
   consent is missing). `itemCount` counts only the items the viewer may see. Putting an item in a collection, or approving the collection,
   never makes the item visible to anybody new.
5. **Workflow** (`PortfolioCollectionWorkflow`, the moves of P2 plus one): DRAFT, submit (at least one item: 400 `portfolio.collection_items_required`),
   SUBMITTED, a reviewer approves, asks for changes (note required) or rejects (note required, REJECTED is the end), APPROVED, archive (the
   student or a reviewer), unarchive (reviewers only). **Reopen** (the student) takes an APPROVED collection back to DRAFT; it then leaves the
   family's view until a teacher approves it again. A student edits (title, text, items, audience) only a DRAFT or CHANGES_REQUESTED collection
   (409 `portfolio.invalid_state` otherwise). A reviewer may lower the audience while approving, never raise it. Every move appends to the
   append-only `portfolio_collection_approvals` (database trigger; only the retention transaction's hatch deletes). The note is visible to the
   student and the reviewers, never to guardians. The history (`GET .../history`) is for the student and the reviewers.
6. **Deleting.** The student deletes their own DRAFT, SUBMITTED or CHANGES_REQUESTED collection; a reviewer deletes any non-draft one. Soft delete:
   the title and description are erased, the list of items is dropped, the row and the history stay as a tombstone. **The items are never touched.**
7. **Reading.** `GET /students/{s}/portfolio/collections` (the same people as the student's portfolio: P7.1; lists carry counts, not items),
   `GET .../collections/{id}` (with the visible items) and `GET /classes/{c}/portfolio/collections/review-queue` (SUBMITTED, oldest first, reviewers only).
   An oversight read (only through `school.portfolios.review`) is audited like an item's (`portfolio.collection.read_oversight`, ids only).
8. **Notifications** (generic text, `data.path` `/portfolio/collections/{id}`): `PORTFOLIO_COLLECTION_SUBMITTED` to the class's reviewing teachers (LEAD,
   CO_TEACHER, a matching SUBJECT_TEACHER); `PORTFOLIO_COLLECTION_REVIEWED` to the student. Guardians are not told (they open the child's list).
   Re-read when the handler runs, idempotent, nothing while the full portfolio is off.

Tests: `PortfolioCollectionTest.studentBuildsATermCollectionTheTeacherApprovesItAndTheGuardianSeesIt`, `.theFullPortfolioIsOffUntilTheSchoolTurnsItOn`,
`.onlyTheStudentsOwnItemsMayBeCollected`, `.aCollectionIsForTeachersAndFamilyOnlyNeverTheClassOrTheSchool`, `.everyLegalCollectionTransitionWorksAndEveryIllegalOneIsRefused`,
`.rejectedIsTheEndAndAGuardianCannotDoAnything`, `.reviewersAreTheItemReviewersAndMayOnlyLowerTheAudience`, `.theSchoolCapLowersACollectionLiveAndRaisingItRestoresIt`,
`.guardianLinksAreReadLiveForCollections`, `.anItemInACollectionKeepsItsOwnConsentGate`, `.deletingACollectionNeverTouchesItsItems`,
`.historyIsForTheStudentAndReviewersAndNeverRewritable`, `.theReviewQueueListsSubmittedCollectionsOfTheClassForItsReviewersOnly`,
`.collectionsNeedAnActiveStudentWhoWritesAboutThemselves`; `PortfolioFullVisibilityMatrixTest.collectionsFollowTheirOwnNarrowerMatrix` (status x audience x 19 people, single
reads and lists); `PortfolioFullNotificationTest.aSubmittedCollectionTellsTheReviewersAndTheDecisionTellsTheStudentGenerically`, `.listenersAreIdempotentUnderRedelivery`;
`AppendOnlyTablesTest.portfolioCollectionApprovalsRefuseUpdateAndDeleteButTheRetentionHatchDeletes`.

## P11 Formal feedback with rubrics (M20)

1. **Who writes.** The item's reviewers (P2.5) on a SUBMITTED or APPROVED item that no moderation case took down (409 `portfolio.feedback_not_available`
   for other statuses, 409 `moderation.content_held`); 403 `portfolio.review_not_allowed` for the student, the guardians and non-reviewers who see
   the item, 404 for the rest. 60 an hour per teacher (429). A guardian cannot write, change or answer formal feedback (guardians have comments, P5).
2. **Content.** Plain text of at most 2000 characters and/or a rubric of the school that the teacher may use (the gradebook's rule, through the
   `grading.RubricCatalog` port: the teacher's own, one shared with the SCHOOL, any for a holder of `school.grading.manage`; 400
   `portfolio.rubric_invalid` otherwise, without saying whether it exists). With a rubric the teacher picks **exactly one level per criterion**
   (each with an optional comment of at most 300 characters; 400 `portfolio.feedback_scores_invalid`); the weighted total and the rubric's maximum are
   stored. Neither text nor rubric is 400 `portfolio.feedback_required`.
3. **Snapshots.** The rubric's title, the criteria and levels chosen (title, label, weight, points, the best level of the criterion) are copied into
   `portfolio_feedback_scores` when the feedback is given; editing or deleting the rubric afterwards never changes what a family read.
4. **Who reads (one rule, `PortfolioFeedbackService.readable`).** The student and the item's reviewers whenever they see the item; the student's own guardians
   (live link) **only while the item is APPROVED and its effective visibility reaches the guardians** (so not after the school lowers its cap, or after an
   archive); **never classmates, other families or other teachers, even on CLASS and SCHOOL items** (403 `portfolio.feedback_not_allowed` when they see
   the item, 404 when they do not). The list, the `feedbackCount` shown on an item and the capabilities use the same rule. A retracted feedback is
   read by nobody.
5. **Author's rights.** The author (still a reviewer of the item) replaces their feedback (`editedAt` is shown) or retracts it (the text, the rubric
   snapshot and the scores are erased, the row stays); nobody else changes it (403 `portfolio.feedback_edit_not_allowed`).
6. **Notifications.** `PORTFOLIO_FEEDBACK` to the student, in-app only, generic text (never the feedback or a score); guardians are not told **(added
   by the implementer: to keep the volume low, as for comments; open question 13)**.
7. Deleting an item retracts its feedback (text and scores erased) and a data-subject erasure of the student or the teacher erases it (see
   "Data governance of the full portfolio").

Tests: `PortfolioFeedbackTest.aTeacherGivesRubricFeedbackAndTheStudentAndTheGuardianReadIt`, `.feedbackIsOffUntilTheSchoolTurnsTheFullPortfolioOn`,
`.classmatesAndOtherFamiliesNeverReadFeedbackWhateverTheAudienceOfTheItem`, `.guardiansReadFeedbackOnlyWhileTheItemIsApprovedAndReachesThem`,
`.guardiansCannotWriteOrChangeFeedbackAndNeitherCanStudentsOrNonReviewers`, `.feedbackIsGivenOnSubmittedAndApprovedItemsOnly`,
`.aRubricMustBeOneTheTeacherMayUseAndEveryCriterionNeedsOneLevel`, `.rubricScoresAreSnapshotsThatSurviveTheRubric`,
`.theAuthorChangesOrWithdrawsTheirOwnFeedbackOnly`, `.deletingTheItemErasesItsFeedback`, `.feedbackIsRateLimitedPerTeacher`;
`PortfolioFullVisibilityMatrixTest.feedbackFollowsTheItemsMatrixAndNeverReachesMoreThanTheStudentTheReviewersAndTheOwnGuardians` (status x audience x 19
people, the list and the count agree); `PortfolioFullNotificationTest.feedbackTellsTheStudentOnlyAndNeverSaysWhatItSaid`.

## P12 Learning-objective tags (M20)

Items are tagged with curriculum objectives through the M16a port (`curriculum.CurriculumTagging`, target type PORTFOLIO_ITEM). The portfolio is the
only authority over its items: `PortfolioTagPolicy` answers **read** with the item's own predicate (`PortfolioAudience.viewable`: whoever may read the
item reads its tags, nobody for a draft, a deleted item or one a moderation case took down) and **write** with the item's reviewers, not on an
ARCHIVED, DRAFT or case-held item (403 `curriculum.tag_denied` for a reader who may not). Nothing is shown or written while the school has not been
given the full portfolio (403 `portfolio.full_disabled`) or has the curriculum feature off (`curriculum.feature_disabled`; no tags are returned).
A deleted item loses its tags (`removeAllTags`). Endpoints: `GET|PUT /schools/{s}/portfolio/items/{i}/objectives`. Tags are curriculum text, not
the child's, and feed no evidence yet.

Tests: `PortfolioObjectivesTest.reviewersTagAnItemAndWhoeverMayReadTheItemReadsItsTags`, `.tagsFollowTheItemsVisibilityLive`,
`.objectivesNeedTheFullPortfolioAndTheCurriculumFeature`, `.deletingTheItemRemovesItsTagsAndADraftIsNeverTagged`.

## P13 Featured work and showcases (M20)

1. **Marks.** An APPROVED item can be featured by its reviewers (P2.7) for the **class** (the default: what the M12a endpoint always did) or, with
   `?scope=SCHOOL`, for the **school**. A school-level feature, taking one away, or lowering it to the class is for the holders of
   `school.portfolios.review` only (403 `portfolio.feature_school_not_allowed`; class teachers feature for the class). A school-level feature needs
   `portfolio.full.enabled`. The history records FEATURED or UNFEATURED with the scope as a code. Archiving or deleting clears the mark (as before).
2. **A feature is a mark, never an audience.** The class showcase (`GET /classes/{c}/portfolio/featured`: APPROVED, featured at either scope, effective
   visibility CLASS or SCHOOL, for the class's members) and the school showcase (`GET /portfolio/featured`: featured at SCHOOL, effective visibility
   SCHOOL, for the school's ACTIVE students and staff, never for guardians) apply the same predicate as the single read, so an item never shows to
   more people than it already reaches, files are withheld while consent is missing, and the **school cap lowers or restores a showcase live**
   (the stored visibility and the mark are never rewritten). Work of a student who is no longer enrolled is in neither showcase unless the
   school keeps it (P4.9); the mark stays on the item. Both showcases are keyset paged and need `portfolio.full.enabled`.
3. The M12a rules of featuring (P2.7: only APPROVED items, reviewers only) and the `featured` filter of the student's portfolio are unchanged.

Tests: `PortfolioFeaturedTest.classTeachersFeatureForTheClassAndOnlyTheSchoolsReviewersFeatureForTheWholeSchool`,
`.aSchoolFeatureNeedsTheFullPortfolioButTheClassMarkKeepsWorking`, `.theClassShowcaseListsFeaturedWorkTheClassMaySeeAndNothingElse`,
`.theSchoolShowcaseListsSchoolFeaturedWorkForTheSchoolsStudentsAndStaffNotGuardians`, `.theShowcaseWithholdsFilesWhoseConsentIsMissing`,
`.featuredListsAreKeysetPaged`; `PortfolioFullVisibilityMatrixTest.showcasesNeverListMoreThanTheSingleReadOfTheItemAllows`.

## Data governance of the full portfolio (M20)

The `portfolio` hook exports the student's own collections (title, description, status, audience, dates, the ids of the items) and the feedback
**text** a teacher wrote (never rubric scores, never feedback about a child, never anybody else's collection), and erases a student's collections (with their
append-only history, through the one retention hatch of `PortfolioRetention`), the feedback about their items (with the items) and the text of the
feedback a teacher wrote (the rows stay as RETRACTED; not on an item a moderation case holds). A school under a legal hold keeps all of it. Deleted
collections are removed with the retention category `PORTFOLIO_DELETED_ITEMS` (the same period as deleted items). Tests: `PortfolioFullGovernanceTest`.

## Never in logs, events, audit or notifications

The title, description, reflection, text, notes and comments of a portfolio exist in the portfolio tables and nowhere else. Audit
rows carry ids, status, visibility, counts; events carry ids only; notification texts are generic.

Tests: `PortfolioNoTextLeakTest.portfolioTextIsNeverInAuditEventsNotificationsOrLogs`, and for the M20 text (collection titles, descriptions and notes,
feedback, rubric words and comments) `PortfolioFullNoTextLeakTest.collectionAndFeedbackTextIsNeverInAuditEventsNotificationsOrLogs`; endpoint rules:
`AuthorizationMatrixTest` (every portfolio endpoint x every persona, including another school's administrator, a guardian of
another child, a student and a teacher of another class).

## Open questions (for the owner)

1. May a child choose CLASS or SCHOOL visibility for their own work at all (today: yes when the school's cap allows)? Should
   the teacher confirm it at approval?
2. Default visibility GUARDIANS for new items (Database Design default) versus STUDENT_TEACHER (most restrictive).
3. A student cannot delete an approved item (not even a quick capture about them); only a reviewer can. Is that right?
4. Should guardians be told about comments (today only the student is)?
5. Audio and video: which processing (transcoding, metadata stripping, poster, audio sniffing) and which retention before they are allowed?
6. Sharing to the class story: copy the file into a post (new media operation) or let a post reference portfolio media?
7. Retention of deleted items' history rows and approval notes (the table is append-only; a purge needs a documented exception).
8. Archived and deleted items' files are discarded or kept for safeguarding evidence (M13)?
9. An item approved while the cap was GUARDIANS and without the creator's confirmation stays withheld from classmates (and from its own
   guardians, because others may appear in it) once the cap is raised: is there a way for the creator to confirm an approved item?
10. Portfolios are an entitlement of SCHOOL_BASIC and up (the existing plan matrix); schools on SCHOOL_FREE get 403 `portfolio.feature_disabled`.
    Is that the intended product decision for a feature that stores children's own work?
11. Whether SUBJECT_TEACHERs of other subjects and assistants should see CLASS-visible items (today: yes, as class members, but they cannot comment or review).
12. (M20) May a collection ever reach the class or the school? Today it cannot (it has no report path); a wider audience needs a decision and a
    report target for collections.
13. (M20) Should guardians be told about formal feedback and an approved collection (today only the student is, like comments)?
14. (M20) Feedback is given on SUBMITTED and APPROVED items only. Should a teacher also give formal feedback while asking for changes or after an
    archive?
15. (M20) A school-level feature is for holders of `school.portfolios.review` only. Should a head of year or a LEAD teacher be able to nominate work?
16. **Closed (D49, owner, 3 December 2026).** Approved school-wide work of a student who is no longer enrolled is hidden by default from other
    students and staff, and each school may keep it (`portfolio.showcase.include_withdrawn`): see P4.9. Still to confirm: P4.9 counts
    graduated, transferred and suspended students like withdrawn ones, and the galleries leave the work out for reviewers too.
