**As built: M41 report cards and transcripts, web screens (8 Dec 2026, web only; branch `m41-web/report-cards`).** The web half of M41 step 6, on top of the merged backend and the follow-ups (school address, verification page). No backend, API, migration or generated-client change, no new dependency. Everything stays **off**: every entry point needs the API to answer first.

## Screens and what turns them on

| Route | Who | Turned on by |
|---|---|---|
| `/s/{slug}/report-cards` (menu "Report cards") | holders of `school.reportcards.issue`, `.sign`, `school.grading.read` or `.manage` | `GET .../documents/capabilities` says `enabled` |
| `/documents`, `/documents/{schoolId}` (student pill "Report cards") | a student | `GET .../my-documents` answers 200 |
| `/family/documents` (family pill "Report cards") | a guardian with a link that allows academics | the same, for any child and school (schools the child left included) |

The notification `SCHOOL_DOCUMENT_ISSUED` (path `/documents`) opens `/documents/{schoolId}`; a guardian is taken to the family page. The school settings page names the section and the second-signature setting.

## Staff page

- **Documents:** the registry as the API pages it, filtered by document, status, class, period and student (also students who left). Per document: sign and issue (with a preview button in the dialog), download the issued PDF, preview, print on pre-printed forms (offsets of at most 30 mm), issue a report card again, replace a transcript, cancel, revoke with a reason code. A signer who may not issue starts on "waiting for signature"; the preparer is told another person must sign.
- **Issue report cards** (`canIssue`): class, period, layout, print language, replace, optionally only some students; a confirmation that says whether cards are issued or wait for a signature; the API's outcome per student, named from the class roster.
- **Prepare transcript** (`canIssue` and `readyToIssue`): student, purpose, years, layout, language.
- **Transcript requests** (`canIssue`): prepare (the request id goes with it) or decline with a reason code.

## Families

Issued documents per school exactly as listed (type, period, class, purpose, serial, issue date) with a download button, the transcript requests with the school's answer, and "Request a transcript" while none is open.

## Which controls follow what

`ReportCardCapabilities` (`enabled`, `canIssue`, `canSign`, `readyToIssue`, `secondSignatureRequired`, `languages`) and, per document, its `status`, `preparedByMe` and `mediaId` (`lib/reportcards/view.ts`, `documentActions`, which mirrors what the endpoints document). The API decides again on every call and its sentence is shown.

## Data rules

No mark, average or rank is read, computed or shown (they exist only inside the PDF). Queries under the `reportcards` root with a three-minute `gcTime`, mutations `gcTime: 0`; ids only in routes; fixed titles; nothing in storage or logs. A file is fetched only on a click: an issued PDF through `GET /media/{id}/url?variant=ORIGINAL` once (served as an attachment and followed by an anchor, never kept), preview and print data through the BFF and saved as `document-preview.pdf` / `document-print-data.pdf`. `Idempotency-Key` only on the three creates (class run, transcript, family request), kept while the same body is retried. Views and dialogs other than the registry are loaded when opened. `components/reportcards/privacy.test.ts` scans for these.

## Tests and verification

`lib/reportcards/view.test.ts`, `components/reportcards/reportcards.test.tsx`, `privacy.test.ts`. `lint` and `typecheck` of `school-web` and `@school/i18n`; `test` (web 243 files, 2714 tests; i18n 18 tests); `npm run build -w school-web` (492 prerendered shells pass the CSP check) and `npm run sizes -- --check` (budgets met; the new routes have no budget of their own, `report-cards` is 271.8 KB gzip). No browser run (below).

## API gaps found (no backend change made)

1. No per-document `can` block: the web derives the buttons from capabilities and status (as the endpoint summaries say).
2. No family capabilities answer: the menu entry is learned from the list of documents, and "may request" from the request list.
3. `SCHOOL_DOCUMENT_ISSUED` names no child: a guardian of several children lands on the first and switches.
4. No preview before a report card is prepared: with `reportcards.second_signature_required` off a class run issues at once, and the only preview is of an already stored document.
5. `TranscriptRequestItem` does not say how its prepared transcript stands: the page reads each such document.
6. `SchoolDocument` carries no template id, so "issue again" starts from the default layout.
7. The class run answers student ids only: a chosen or listed student who is no longer in the roster shows as "A student".
8. The registry has no "waiting for my signature" count, so signers get no reminder besides the status filter.

## Not done / follow-ups

1. A pass in a real browser against a seeded school with report cards on and the verification keys set, at 390 and 1440 px, both themes and languages (screens are covered by server render tests, types, lint and the build only; dialog contents are not rendered by the tests).
2. Native review of the new Amharic texts (`school.reportcards.*`, `family.reportcards.*`, `nav.reportCards`).
3. The class list of the filters and the issue form reads at most 100 classes in one page.
4. `report_jobs` (U-34): a class run still waits for the request.

## Conventions for `CLAUDE.md` (proposed)

*Report cards and transcripts on the web (M41-web, `components/reportcards`, `lib/reportcards`):* entry points only after the API says so (staff: `documents/capabilities.enabled`; families: `me/documents/capabilities`); buttons only from each document's `can`; never read, compute or show a mark or rank; files only on a click (signed link followed at once, never kept; preview and print data saved under fixed names); `Idempotency-Key` only on the three creates (`createKeyTracker`); query root `reportcards`, memory only.
