# Portfolio module (`com.nemaz.school.portfolio`, M12a and M20)

A student's own work (text, photos, drawings, scans, PDFs), the teacher's review of it, comments, and since M20 collections, formal feedback
with rubrics, learning-objective tags and featured work. It is children's own work and photos, so **the rule book is
`docs/Portfolio_Rules.md`** (P1 to P13; when a rule is silent, the most restrictive behaviour is chosen, marked "added by the implementer", and
given a named test). Schema: `docs/Database_Design.md` §4.16 ("As built (M12a)", "As built (M20)"). As-built notes: `docs/as-built/M20.md`.

## Switches

| What | Where |
|---|---|
| Feature flag `portfolio` (entitled from `SCHOOL_BASIC`) and the school settings `portfolio.student_create.enabled` (default **false**), `portfolio.max_visibility` (GUARDIANS), `portfolio.assistants_can_capture`, `portfolio.notify_guardians`, `portfolio.comments.guardians_enabled`, `portfolio.showcase.include_withdrawn` (default **false**, rule 12), `portfolio.share_to_story.enabled` (default **false**: sharing to the class story, rule 11) | `R__20_definitions.sql`, `application.PortfolioSettings` |
| **M20: `portfolio.full.enabled` (default false)**: collections, formal feedback, objective tags, showcases and the school-level feature. Off means 403 `portfolio.full_disabled` (after the 404 for strangers), no feedback count and no M20 control on an item, no notification | `PortfolioAccess.requireFull`, `PortfolioSettings.fullEnabled` |
| Permission `school.portfolios.review` (oversight: school, organization, country and platform administrators) | `R__40_roles_permissions.sql`, `Permissions` |
| Notification types `PORTFOLIO_SUBMITTED|REVIEWED|NEW_ITEM|COMMENT`, and (M20) `PORTFOLIO_COLLECTION_SUBMITTED|REVIEWED`, `PORTFOLIO_FEEDBACK` | `R__50_notification_types.sql`, both message bundles |
| Media purpose `PORTFOLIO` (images and PDFs, context SCHOOL), read only through its item | `application.PortfolioMediaPolicy` |
| Retention category `PORTFOLIO_DELETED_ITEMS` (deleted items **and deleted collections**), job `portfolio.retention`; the module's data-subject hook | `application.PortfolioRetention`, `application.PortfolioDataSubject` |

## Rules every change must keep

1. **One predicate per object.** `PortfolioAudience.viewable` (items) and `PortfolioAudience.viewableCollection` (collections) are the only SQL definitions
   of "may this user see it", used by the single read, every list, gallery, showcase and the review queue, the media policy, the comments, the feedback and the
   tag policy. Never write a second copy. Nothing is cached: links, memberships, the school cap and the school's status are read on every request.
2. **A collection is narrower than an item and never widens one.** Its audience is its student, its reviewers (not a draft) and, while APPROVED, the student's own
   guardians; never CLASS or SCHOOL (no report path for its text). It lists only the items the viewer may see by the item's own rule and shows them through
   `PortfolioViews` (consent withholding included).
3. **Feedback is read by the student, the item's reviewers and the own guardians only** (`PortfolioFeedbackService.readable`: guardians only while the item is APPROVED
   and its effective visibility reaches them), never classmates, whatever the audience of the item. The list, the count on an item and the capabilities use that one
   function. Rubric text and chosen levels are snapshots (`portfolio_feedback_scores`); the rubric is reached only through `grading.RubricCatalog`.
4. **A feature is a mark, not an audience.** Showcases apply `viewable` and the live school cap; a school-level feature is for `school.portfolios.review` holders.
5. **Consent gate (R-09) stays live and in one place** (`PortfolioConsent`): collections, showcases, feedback and tags never decide what files are shown.
6. **Status moves live in `PortfolioWorkflow` (items) and `PortfolioCollectionWorkflow` (collections, one move more: reopen)**; every move appends to the append-only
   `portfolio_approvals` / `portfolio_collection_approvals` (database triggers; only `PortfolioRetention`, through the database purge functions `purge_portfolio_approvals` and `purge_portfolio_collection_approvals` (U-52), deletes).
7. **Text** (titles, descriptions, reflections, notes, comments, feedback, rubric comments) is plain text via `PortfolioText` and exists only in the portfolio tables:
   never in logs, events, audit metadata or notifications (`PortfolioNoTextLeakTest`, `PortfolioFullNoTextLeakTest`). A request or answer record with text overrides
   `toString`. Marks and scores are not put in audit metadata either (counts and ids only).
8. **Deleting an item** retracts its feedback (text and scores), drops its objective tags and its places in collections (`PortfolioItemExtras`), as well as the
   old rules (text erased, files discarded, comments erased) unless a moderation case holds it (evidence hold, U-27). A new table with a person's data extends
   `PortfolioDataSubject` and `PortfolioRetention` in the same change.
9. **Objective tags** go through `curriculum.CurriculumTagging`; `PortfolioTagPolicy` is the only `CurriculumTargetPolicy` of `PORTFOLIO_ITEM` (read: the item's
   predicate; write: the item's reviewers, not on an archived, draft or case-held item) and answers false while `portfolio.full.enabled` is off.
10. **Errors** are `ApiException` codes in both bundles; every new endpoint has a case in `AuthorizationMatrixTest` and a unique OpenAPI operation id and schema name.
11. **Sharing to the class story (U-26, P6)** lives in `PortfolioStoryShares` and nowhere else. It never writes feed tables: it asks the feed's port
    `feed.ClassStoryShares` (the feed makes the post, copies the pictures with `MediaService.copyImage` and runs its own consent gate). Who may share, what is
    shared (the title and the images, nothing else) and when the post is withdrawn are decided in that class; **every new way an item can stop being shareable
    (a new status move, a new takedown, a delete path) must call `PortfolioStoryShares.withdraw` in the same transaction**, and `canShareToStory` is computed by
    the same helpers as the endpoint (`stillShareable`, `speaksForClass`, `placed`), never re-derived. The post is the feed's: its pictures and tagged children
    cannot be edited (`feed.shared_post_locked`), withdrawal deletes it and discards the copies. Tests: `PortfolioShareTest`.
12. **Work of a student who is no longer enrolled (P4.9)** leaves the class and school audiences unless the school keeps it.
    `PortfolioAudience.presentedAuthor` is the one definition: `viewable` applies it to CLASS and SCHOOL, and every gallery and
    showcase list adds it for all callers (reviewers included). A new list that presents work to a class or the school adds it too.
