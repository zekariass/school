# ID cards module (`com.nemaz.school.idcards`, M35)

ID cards of students and staff, with the student number format and the transferred status that go with them (those two live in
`people`, see below). Rule sources: `docs/Database_Design.md` §4.35, spec §134.6, `docs/Spec_Review.md` D21, D39, D42 and D45,
`docs/as-built/M35.md`. Ships **switched off**.

## Switches

| What | Where |
|---|---|
| Feature flag `idcards` (default **off**; entitled from `SCHOOL_BASIC`, so a school needs a plan and the flag). It gates the card endpoints, the number format and bulk numbering, and the allocation at admission | `R__20_definitions.sql` (`-- t2 idcards`), `R__30_subscription_plans.sql` |
| Permission `school.idcards.manage` (platform, country, organization and school administrators; not campus administrators) | `Permissions.SCHOOL_IDCARDS_MANAGE`, `R__40_roles_permissions.sql` |
| Notification type `STUDENT_ENROLMENT_CHANGED` (the transferred status; not switchable by the user; text in both bundles) | `R__50_notification_types.sql` |
| Retention category `ID_CARDS` (DELETE, placeholder 1095 days, off until governance switches retention on) | the migration, `IdCardRetention` |

A school without the flag answers 403 `idcard.feature_disabled` to its managers (after the permission check), numbers nothing, and the
student's and guardian's `/me` lists are empty. **The transferred status needs no flag**: it is a status an administrator may set in
every school (D39), and it is the only part of M35 that is not switched off.

## Rules every change must keep

1. **The QR is the M7e attendance credential, never the student number** (D21, D19). A card's QR is `attendance.AttendanceCredentials.issueForCard`:
   128 random bits, only the keyed hash stored, expiring with the card, `attendance_credentials.id_card_id` pointing back. The token is in
   the answer of the issue (and the batch) **only**, with `Cache-Control: no-store`; those calls are never `@Idempotent`; every record that
   holds one redacts `toString`; it is never logged, audited, put in an event, a notification or a list. A digital card for the student or
   the guardian shows state, dates, number and photo, **never a QR** (there is nothing to show: the token cannot be read again).
2. **One live card and one live credential per person** (partial unique indexes). Issuing while one is live is 409 `idcard.card_exists`
   (an expired one is closed as EXPIRED and replaced). Reissue ends the card as REPLACED with a reason and revokes its credential, then
   issues the new one, in **one transaction**; revoke ends it as REVOKED. The scanner then answers REJECTED_REVOKED and logs it.
3. **A card dies with the person's place in the school.** `people` calls every `StudentDeparture` bean in the same transaction as a
   withdrawal or a transfer (`IdCardLifecycle` revokes the cards, `attendance` revokes the credential); a staff member who leaves loses the
   card through the `StaffDeactivated` event (after the commit, idempotent).
4. **The photo** is media purpose `ID_PHOTO`, context SCHOOL, images only, served as re-encoded variants (never an original). `IdCardPhotoPolicy`:
   upload by `school.idcards.manage` while the feature is on; read through the card only (the student, their ACTIVE not custody-restricted
   guardians, the staff member, card managers); the uploader reads an unattached file; a file on a card is not deletable through the media API (the
   card changes it and discards the old one when no card uses it). It can never be attached to a post, story, portfolio item, avatar or message:
   those modules call `requireAttachable` with their own purpose. The media-publication consent rule (R-09) governs a photo shown *outside* the
   school record, which no endpoint does.
5. **Who reads what**: managers read cards and lists (never the QR); `GET /me/id-cards` returns the caller's own cards (as a student or a staff
   member); `GET /me/children/{studentId}/id-cards` only for an ACTIVE, not custody-restricted guardian (404 for everybody else). A teacher who
   scans a card sees a first name and an avatar and nothing of the card.
6. **No endpoint is addressed by student number** (it is an identifier, not a credential, never in a URL): students by UUID, staff by `school_staff` id.
7. **Templates** are a closed vocabulary (`IdCardModels.normalizeLayout`: size, fields, an accent from the theme tokens, `showLogo`): no free text,
   colour or URL. Card numbers (`ID-000042`) come from a locked counter row (`student_number_counters`, scope `CARD`), never reused.
8. **Printing** is the client's: the batch endpoint (`POST /id-cards/sheet`, at most 500 students) returns the cards with their tokens once and the
   web prints them; `POST /id-cards/printed` records the print. A server-made PDF through `report_jobs` (U-34) is **not built**.
9. **Governance**: `IdCardDataSubject` (export: the person's own cards, never a QR; erasure: revoke the credential, delete the card, discard the
   photo, leave a school under a legal hold), `IdCardRetention` (category `ID_CARDS`; a live valid card is never purged).
10. Audit actions `idcard.*` carry ids, kinds, reasons, dates and counts, never a token, a name or a number.

## Student numbers and the transferred status (in `people`)

* `people.StudentNumbers.allocate(schoolId, campusId, admissionOn)` runs inside the admission transaction (`StudentService.provision`, so the roster
  import too): the counter row of the scope (`<campus or SCHOOL>:<ALL or the admission year>`) is locked, a number that is already used (typed or
  imported) is skipped, the unique index stays the final guard. A school with no active format, or without the feature, gets no number; a number
  typed by hand is always kept. A format is never edited: a new one replaces the active one, the sequence continues. Bulk numbering
  (`POST /student-numbers/generation`) is a dry run first, then a run that carries the count it was shown; a fixed order (admission date, name key, id);
  at most 5,000 per call; idempotent.
* `POST /students/{id}/mark-transferred` and `/reinstate` (`school.students.manage`, always available): see `StudentTransferService`. The status is a
  status and nothing more: no destination, no request, no package. In one transaction the enrollment becomes TRANSFERRED, class memberships end, login
  codes, the attendance credential and the cards are revoked, the account is signed out when nowhere else enrolled, the guardians (ACTIVE, not restricted,
  allowing notifications) get one generic notification (`STUDENT_ENROLMENT_CHANGED`: the school's name only) and the audit row has ids, the date and
  counts. Guardian links and the child's identity are untouched; the guardian's `GET /me/children` shows the school with status TRANSFERRED and the day the
  child left (and no classes). Reinstating undoes only the status.

## Not here

Server-made card PDFs (`report_jobs`, U-34), the web and phone screens, the student's own page in the web (the data is served), a card QR on the
student's phone (it would need the token again: not offered), an NFC chip (D38), the media-publication consent check (no endpoint shows the photo
outside the card), moderation of card photos.
