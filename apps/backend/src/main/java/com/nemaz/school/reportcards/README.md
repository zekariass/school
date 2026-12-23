# Report cards module (`com.nemaz.school.reportcards`, M41)

Report cards and transcripts: issued documents made from published results, printed, signed and stamped by the school by hand, and
checkable by anybody who holds one. Ships **switched off**. Rule sources: `docs/Database_Design.md` §4.32 ("As built (M41)"), spec
§134.3, `docs/Spec_Review.md` D27, D42, D45 and D50, `docs/formats/Transcript_Ethiopia_Regional_Bureau.md`, `docs/as-built/M41.md`.

## Switches

| What | Where |
|---|---|
| Feature flag `reportcards` (default **off**; entitled from `SCHOOL_BASIC`, so a school needs a plan and the flag) | `R__20_definitions.sql` (`-- t1 report cards`), `R__30_subscription_plans.sql` |
| Permissions `school.reportcards.issue` and `school.reportcards.sign` (platform, country, organization and school administrators). Reading the registry and issued PDFs as staff: `school.grading.read` or `.manage`, or one of these two | `Permissions`, `R__40_roles_permissions.sql` |
| Settings `reportcards.second_signature_required` (false), `reportcards.contact_po_box`, `.contact_fax`, `.contact_phone` (school scope) | `R__20_definitions.sql` |
| Notification type `SCHOOL_DOCUMENT_ISSUED` (the school's name only; the user may switch it off) | `R__50_notification_types.sql`, both message bundles |
| Templates (data: generic and per country) | `R__85_document_templates.sql` |
| Retention category `SCHOOL_DOCUMENTS` (DELETE, placeholder 9125 days, off until governance switches retention on) | the migration, `ReportCardsRetention` |
| Server configuration `school.documents.secrets.*` and `school.documents.verify-base-url` | `DocumentsProperties`; without them nothing can be issued |

A school without the flag answers 403 `reportcards.feature_disabled` (after the permission checks). Documents already issued stay
checkable through the public verification when a school stops using the feature; their PDFs are not served while it is off.

## Rules every change must keep

1. **Published results only**, read through `grading.PublishedResults`: a period appears when the student has a PUBLISHED period
   result for it, a mark when its period grade is PUBLISHED. No pass mark and no promotion rule is applied (the national values are
   not decided): the completion sentence prints the `promotion_decision` the school recorded.
2. **A document is a snapshot** (`DocumentSnapshot`, stored as text with its SHA-256): everything printed is formatted when it is
   prepared. The database trigger refuses every edit of it, writes the issue values once and lets the status only move forward
   (PENDING_SIGNATURE to ISSUED or CANCELLED; ISSUED to SUPERSEDED or REVOKED; SUPERSEDED to REVOKED). A correction is a new
   document (`replace` for a class, `replacesDocumentId` for a transcript) or a revocation. Never regenerate an issued PDF.
3. **Two people.** A transcript is always prepared by one person and issued by another (`sign`); a report card only while the school
   asks for it. The signer is never the preparer (also a CHECK) nor the student, and signing refuses
   (`reportcards.results_changed`) when the published results no longer give what was prepared. The system holds no signature or seal
   image: the printout has empty places for them.
4. **One card per student, class and period** at a time (an advisory lock and partial unique indexes).
5. **The PDF** is media purpose `REPORT`, written by the platform (`MediaService.storeGenerated`; nobody uploads, attaches or deletes
   one) and read only through its document (`ReportMediaPolicy`): while ISSUED, by registry staff, the student, or a guardian with
   an ACTIVE, not custody-restricted link allowing academics (the student ACTIVE, TRANSFERRED or GRADUATED); everybody else 404;
   every read audited. Teachers have no access by being the class's teacher.
6. **Verification** (`POST /api/v1/documents/verify`, public): the token is 128 random bits, printed in the QR code and stored only
   as a keyed hash. The answer holds status, kind, school name and issue date, nothing about the student (a test fixes the shape).
   Unknown and malformed answer the same. Rate limits fail closed. The token travels in a request body, never in an API URL, and is
   never logged, audited or put in an event.
   The QR code points at the web page `/{locale}/verify/{token}` (`{verify-base-url}` is the web application's origin and
   `{locale}` the document's language, so every printable language needs a web catalog). The page asks this endpoint from the
   web server (`apps/web/lib/server/verify-document.ts`): the browser receives only the answer, the token goes into no title,
   storage, query key or log, and the page sends `no-referrer` and `noindex` (metadata and `lib/security-headers.ts`).
   **Fee receipts share this check** (M31b): `ReceiptCodes` (their token, derived from the same keys under its own purpose) and
   `VerifiableReceipts` (what `fees` lets the check say: number, date, amount, valid or voided, besides the school).
7. **Rank.** A transcript prints the student's own rank per period and for the year **even when the school hides ranks on screens**
   (owner decision D50). A report card prints rank (`n / size`) only while `grading.rank.visibility` is OWN. No registry or family
   answer carries a rank, a mark or a comment.
8. **Layout is data, labels are messages.** A template's `layout` says how a page is built (see `R__85`); labels are
   `reportcard.pdf.*` in the bundles; names, courses and class names are printed as the school wrote them. No country name, calendar
   or authority is literal in Java.
9. **Fonts and printing.** Apache PDFBox with embedded subsets of Noto Sans Ethiopic (SIL OFL 1.1, licence file beside the fonts).
   A character the font does not have is never replaced: the document is refused (`reportcards.unprintable_text`, or
   `UNPRINTABLE_TEXT` for that student in a class run). After a layout change run `DocumentRendererTest` with
   `-Dreportcards.sample.dir=<dir>` and look at the pages.
10. **Children's data** never goes to logs, audit metadata, events or notifications (`ReportCardNoTextLeakTest`); records that hold
    it redact `toString`. Audit actions `reportcards.*` carry ids, kinds, counts and reason codes. File names never name a person.
11. **Governance:** `ReportCardsDataSubject` exports the person's own documents and requests and erases them (not under a legal
    hold); `ReportCardsRetention` (through `DocumentRecords` and the database function `purge_school_documents`, U-52) is the only path that deletes from this table.

12. **Flags for clients.** A registry document's `can` block uses `DocumentRules`, the state rules the actions use; change a rule there.
    `GET /me/documents/capabilities` follows `DocumentAccess.isFamilyOf` and the flag. The issue notice carries `data.studentId` and
    nothing else about the student.

## School address and contact lines

The header, woreda, zone, telephone, P.O. box and fax lines come from `GET/PUT /api/v1/schools/{id}/address` (module `tenancy`,
`school.settings.manage`): the levels and their names are the country's `address_format`, the areas `administrative_areas`; a level
without area data for the chosen parent holds typed text (`addresses.administrative_level_n`), which a document prints when there
is no area. The three contact lines are the `reportcards.contact_*` settings.

## Not here

The screens (web: `apps/web/components/reportcards`, `docs/as-built/M41-web.md`; phone, families only:
`docs/as-built/M41-mobile.md`), report generation in the background
(`report_jobs`, U-34: a class is issued within the request), school-written templates, a digital signature or seal image, the
student's photo on the transcript (an empty frame is printed), calibration of the data-only print against a real pre-printed form,
and `fees.hold_records_on_arrears` (records are never withheld).
