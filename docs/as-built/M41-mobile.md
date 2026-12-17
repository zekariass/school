**As built: M41-mobile report cards and transcripts on the phone (8 Dec 2026, mobile only; track T7 lane 2, branch `m41-mobile/report-cards`).** The phone half of M41 step 6 for families, on top of the merged M41 backend (ships off): a parent sees the issued report cards and transcripts of a child, a student sees their own; each PDF opens in the system share sheet (save to Files, print, send); a family asks for a transcript and sees the state of the request. No backend, API, migration or native configuration change. One new dependency (`expo-sharing`, see below). Everything stays **off**: no entry point appears until the API has answered the list of documents for the person. **No simulator or device run was done**; what was and was not checked is at the end.

**Not in this slice:** the web screens, the web verification page `/{locale}/verify/{token}`, the school address endpoint (all other lanes); the registry, issue, sign and decline screens (staff, web); reading a mark, an average or a rank on the phone (they exist only inside the PDF the school issued).

## Screens and entry points

One stack above the tabs (no new tab), a fixed header title, ids only in routes.

| Route | Who | Entry point, and what turns it on |
|---|---|---|
| `/documents[?studentId=&schoolId=]` | a student (own, one chip per school when several), a guardian (one child, chips) | a "Report cards and transcripts" tile on the guardian's child page, only when the link allows academics and one of the child's schools **answered** `GET .../my-documents?studentId=` (an empty list counts); a card on the student's profile (same rule, own list); the notification path `/documents` (`SCHOOL_DOCUMENT_ISSUED`, with `data.schoolId`; the notification names no child, so a guardian lands on the first child of that school and can switch with the chips; a teacher's phone ignores it) |

The screen shows, per child and school: **Issued documents** (type, purpose of a transcript, the period and class of a report card, the serial number, the issue date, and the button "Open or share PDF") and **Transcript requests** (purpose, the school's answer as the API sent it, the dates, and "Request a transcript").

**Changed 9 December 2026 (with the receipt PDF of M31b):** the cache handling is shared (`lib/media/share-cache.ts`): on Android only the shared file is removed 30 s after the chooser returns (before, the whole folder), and leftovers are purged at app start, sign-out and session end instead of when the documents screen opens.

## What each part follows

- **Lists:** exactly `listMyDocuments` and `listMyTranscriptRequests`, in the API's order, nothing filtered, summed or ranked. The only `.filter` calls drop empty text parts of a heading and, as on the results screen, the children whose link does not allow academics (the API's own flag). Statuses and decline reasons are catalog sentences by enum value (`lib/reportcards/model.ts`, a test checks each exists in en and am). A 403 `reportcards.feature_disabled` says "Not available yet"; any other 403 or 404 says "Nothing to show" and drops what was shown (access that ended); no connection says the documents are not kept on the phone.
- **Opening a PDF:** only on a tap, never ahead of time. The tap asks `GET /media/{id}/url?variant=ORIGINAL` (the API audits every read), downloads the five-minute link once into a folder of the **cache** directory (`reportcards-share`, file name = the serial number made safe, else `document.pdf`: never a name of a person, class or school), opens the share sheet (`expo-sharing`, `application/pdf`) and deletes the file when the sheet closes, also when the download or the sheet failed (`lib/reportcards/share.ts`, tested with fakes). On Android the deletion waits 30 s because the chosen app reads the file through a content link after the chooser returns. Leftovers of an app that was killed while the sheet was open are removed when the documents screen opens (`purgeSharedFiles`). The link is never a query, a state, a route, a log or a browser URL; the mutation that runs the share has `gcTime: 0` and holds only the media id.
- **Requesting a transcript:** a sheet with the four purposes the API allows, `POST .../transcript-requests` with one `Idempotency-Key` per user action (kept while the same request is retried, renewed when the purpose changes and after a success). The button gives way to a line "A request is already waiting" while the API lists an `OPEN` request (the API allows one per student and answers 409 `reportcards.request_exists`, shown with its own sentence if it happens anyway). A success shows a confirmation and refreshes the requests. The school's later notification when the transcript is issued is the backend's.
- **Low data:** nothing downloads by itself, in any mode; with the data saver on the screen says so. Lists carry metadata only (at most 200 and 50 rows from the API), no images.

## Data rules

Document lists and requests are memory only: query root `reportcards` (`gcTime` three minutes, `networkMode: 'online'`), wired into `lib/query/persistence.ts` and tested (`keys.test.ts`). The PDF and its link are never stored: the only file code is `share-device.ts` (cache folder, deleted). `lib/reportcards/privacy.test.ts` scans the sources for storage, other file-system or share-sheet use, logs, non-id route params, mutations without `gcTime: 0`, a link outside `fetchPdfLink`, browsers, an `Idempotency-Key` outside the one create, prefetching or an automatic download, any sort, sum, mark, average or rank, links in the school's text, and non-fixed titles.

## Catalog

`mobile.reportcards.*` in English and Amharic (plural-free; `catalog.test.ts` checks that every key the code uses exists in both, that the two languages have the same keys and placeholders, that no key is dead and that nothing is an ICU plural). Terms follow the backend's Amharic labels ("የውጤት ካርድ", "ትራንስክሪፕት"). The Amharic is a draft and needs a native speaker.

## Dependency

`expo-sharing ~58.0.24` added with `npx expo install` (autolinked; its config plugin is **not** added, so no iOS share extension or Android intent filter is created: the app only shares out). It is a native module: a development build has to be made again (`npx expo run:ios|android` or an EAS development build) before the share sheet works on a device; Expo Go is not used by this app. `expo-doctor` passes.

## Tests

`src/lib/reportcards` (keys and persistence, model, share orchestration, state, catalog, privacy: 47 tests), the notification route (`/documents`) in `lib/notifications/routes.test.ts`; the existing accessibility, low-data and permission scans cover the new files. `npm run lint`, `typecheck` and `test` of `school-mobile` (180 files, 1709 tests, 20 live-API tests skipped as usual), lint, typecheck and test of `@school/i18n`, `npx expo-doctor`, and `npx expo export --platform ios` (the bundle builds) all pass.

## Not checked (needs a simulator or a device)

1. Any run of the screens: no iOS simulator, Android emulator or device was used and no API was running. The entry tile and card, the list screen in both languages, large font sizes, VoiceOver and TalkBack, the request sheet, the offline and error states, and the pull to refresh are untested as UI (vitest here runs pure TypeScript).
2. The share flow on a device: the real PDF download from the object store's signed link, the share sheet on iOS (Save to Files, Print, Mail, iPad anchor) and Android (the chooser, a target app reading the file inside the 30 s window, the result when the chooser is cancelled), deleting the file afterwards, and the leftover purge after killing the app mid-share. `expo-sharing` and `expo-file-system` were read from their bundled types and the SDK 58 docs only.
3. That the Amharic PDF (Ethiopic script) displays correctly in the system viewers on both platforms (the backend's own note asks for the same check).
4. A notification opening `/documents` from a real push (only the route function is tested), with a guardian of several children and with a student of two schools.
5. Behaviour against a school with the feature on and off, and a guardian whose link is restricted or revoked while the screen is open (the states are unit-tested, the flow is not).

## Not done / follow-ups

1. **API gap: no capabilities answer for families.** Whether a school has report cards on, and whether the person may ask for a transcript, is learned from the list of documents itself (a 403 `reportcards.feature_disabled` hides the entry). A small `GET .../documents/my-capabilities` (feature on, may request, the open request) would let the child page and the profile decide without listing, and would let the request button follow the server instead of the requests list.
2. **API gap: the notification names no child.** `SCHOOL_DOCUMENT_ISSUED` carries only the school; a guardian of several children in one school lands on the first child. A `studentId` in `data` would open the right one.
3. The PDF is handed to the system's share sheet (there is no in-app viewer): the PDF's content type is served as an attachment. An in-app preview would need a viewer package and is a product decision.
4. A pass on a device (the list above), and a native review of the new Amharic texts.
5. The web slice of M41 (family view) has its own copy of these screens to build; nothing here is shared with it except the API.

## Conventions for `CLAUDE.md` (proposed)

*Report cards and transcripts on the phone (M41-mobile, `lib/reportcards`, `components/reportcards`, `app/documents`):* the entry (child page tile, student profile card, `/documents`) appears only after the API answered the list of documents for the person; the lists are shown exactly as sent, and no mark, average or rank is ever shown or computed (they are inside the issued PDF only). Root `reportcards` is memory only (`lib/query/persistence.ts`). A PDF is opened only by a tap: `GET /media/{id}/url?variant=ORIGINAL` once, downloaded to the cache folder under a name that names no person, shared with the system sheet and deleted afterwards (`share.ts` pure, `share-device.ts` the only file code, purge when the list screen opens); the link and the file are never stored, cached, logged or put in a route. The one create (`POST .../transcript-requests`) carries an `Idempotency-Key` per user action; routes carry `schoolId` and `studentId` only; the header title is fixed.
