# Library module (`com.nemaz.school.library`, M19)

The digital library: shared classroom resources with an owner, a licence, a rights attestation and explicit access rules, shipped
**switched off**. Rule sources: `docs/Database_Design.md` §4.23, spec §33 to §35, `docs/Spec_Review.md` R-06, D33 and D42,
`docs/as-built/M19.md`. Backend only; web and phone screens are later slices.

## Switches

| What | Where |
|---|---|
| Feature flag `library` (default **off**; entitled from `SCHOOL_BASIC`: a school needs a plan and the flag) | `R__20_definitions.sql`, `R__30_subscription_plans.sql` (both already held the flag) |
| Permission `school.library.manage` (platform, country, organization and school administrators) | `Permissions.SCHOOL_LIBRARY_MANAGE`, `R__40_roles_permissions.sql` (`-- t5 library`) |
| Media purpose `LIBRARY` (images, PDFs, audio; no video) | `LibraryMediaPolicy`, `media.application.PurposeRules` |
| Retention category `LIBRARY_DELETED_RESOURCES` (a 365-day placeholder, off until `governance.retention.enabled`) | the library migration, `LibraryRetention` |

A school without the flag answers 403 `library.feature_disabled` (after the membership check, so a stranger gets 404), shows nothing in
the public list and in no media policy.

## Rules every change must keep

1. **One predicate** (`LibraryVisibility.visible`). "May this user read this resource" is one SQL expression used by the lists, the single
   reads, the collections, `LibraryMediaPolicy`, `LibraryCurriculumPolicy` and the moderation reporter check. Never add a second rule: change
   the predicate and the tests that compare them (`LibraryAccessMatrixTest`). Readers: the creator (any state short of deleted); a library
   manager (not what a moderation case hid); the audiences of the rules of a PUBLISHED resource. Roles are STUDENT, TEACHER (school staff, or
   in a class the class teacher or its manager) and GUARDIAN (ACTIVE, not custody-restricted, `can_view_academics`). No rules: owner and
   managers only (R-06). All live, no copy.
2. **Who may address what** (`LibraryResourceService.normalize`): staff share with the classes they teach and the grades of those classes;
   `school.library.manage` also with the school, individual people and the public. A teacher cannot change rules a manager set
   (`library.access_managed`).
3. **Rights and licence (spec §35).** Publishing needs a known licence and the attestation of who may share the work (stored: who and when);
   a new file, link or licence of a published resource needs it again. Only an open licence (`OWNED`, `CC_*`, `PUBLIC_DOMAIN`) can make a
   file downloadable or give a PUBLIC rule (also checked by CHECK constraints).
4. **Files.** Only READY (scanned) files of purpose LIBRARY in the school's context attach (`MediaService.requireAttachable`), one file per
   resource (unique index). Images are served only as variants. The **original** of a document or audio file is signed only where the
   resource is downloadable or the caller edits it (`MediaPurposePolicy.canReadOriginal`, 403 `media.original_not_allowed`); a reader of a
   view-only PDF gets the first-page preview. An audio file needs a downloadable licence (it is played from the file). **No hosted video
   (D33):** `VIDEO` and `LINK` resources are links; links are plain http or https (`LibraryRules.externalUrl`), never fetched.
5. **Takedown and moderation.** A manager's takedown is status `TAKEN_DOWN` with a reason. Moderation (`LibraryModeration`, U-27): reporters
   are exactly the readers of a PUBLISHED resource; a **copyright** report hides it at once (a provisional hide that a decision of NO_ACTION,
   WARN_USER or SUSPEND_USER lifts; HIDE and REMOVE keep it; ESCALATE keeps it while open); hide and remove set `moderation_hidden_at`,
   which the one predicate honours (creator only); delete by the creator or a manager keeps the file and tags while `moderation_case_id` is
   set (evidence hold). A resource a case holds back cannot be edited by its creator (409 `library.held_by_moderation`).
6. **Curriculum tags** only through `CurriculumTagging` from this module's endpoints; `LibraryCurriculumPolicy` is the one policy bean for
   `LIBRARY_RESOURCE`. Tags are removed with the resource (not under an evidence hold).
7. **No text anywhere but its own table.** Titles, descriptions, links, takedown reasons and collection text never reach audit rows
   (ids, types, counts, codes), events, logs or notifications (this module sends none): `LibraryNoTextLeakTest`.
8. **Governance (M21a).** `LibraryDataSubject` (export: the person's own contributions only; erase: their resources, collections and
   audience rules, keeping what a moderation case or a legal hold keeps) and `LibraryRetention` (tombstones; evidence release).

## Not here (yet)

Web and phone screens, platform-owned and licensed content (PLATFORM, ORGANIZATION and LICENSED_CONTENT owners need a platform media
context), a PENDING_REVIEW workflow, per-page renditions so that a view-only PDF can be read in full, paid access (R-06: through purchase,
never the rule enum), reading statistics, and the client lists of reportable types (`REPORTABLE_TARGETS`, `QUEUE_TARGETS`,
`ReportableType`).
