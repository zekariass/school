# Badge certificate rule book (decision D75)

Plain-language rules for printable certificates of earned badges, written before the code that enforces them. A
certificate is **recognition, not a credential**: it shows what the platform already shows (a child's name, a badge they
earned, the school), printed nicely.

- Sources: spec §19 to §23 (points, badges, achievements), Spec Review D2 (HOME points never count), D42 (no country
  literals), D43 (brand colours from the tokens), R-30 (media access follows the owning object), the ID card precedent
  (`idcards/README.md`, M35: per-school templates, a closed design vocabulary, printing by the browser).
- Every rule has at least one automated test named after it. **(added by the implementer)** marks a choice the spec does
  not make; they are listed again under "Open questions".
- Ships **switched off** (feature flag `certificates`).

## C1 What a certificate is for

1. A certificate exists for **one earned badge of one student**: a `student_badges` row that is not revoked. There are no
   certificates for a points total without a badge: a school that wants "a certificate at 100 points" makes a
   `POINTS_TOTAL` badge with threshold 100 (or a `CATEGORY_TOTAL` badge for one skill). This keeps one place, the badge,
   where a school sets thresholds.
2. Every badge type qualifies (POINTS_TOTAL, CATEGORY_TOTAL, ATTENDANCE_STREAK, MANUAL). HOME points never earn badges
   (D2), so they never earn certificates.
3. A revoked award has no certificate (404 `certificate.not_found`). A badge that was deactivated after it was earned keeps
   its certificate (the award stands).
4. **Printing is the browser's** (print dialog, which also saves a PDF). The API returns the data of a certificate; the web
   draws it. No server PDF, no third party, no file stored. **(added by the implementer:** the ID cards precedent; a
   server PDF through `report_jobs` is a follow-up.)

## C2 Switches

| What | Where | Default |
|---|---|---|
| Feature flag `certificates` (entitled on every plan that has `points`) | `R__20_definitions.sql`, `R__30_subscription_plans.sql` | **off** |
| The school's badges are on (`engagement.badges.enabled`) | existing | on |
| Setting `engagement.certificates.families_enabled`: the student and their guardians may open and print their own certificates | `R__20_definitions.sql` | **false** (owner, 23 December 2026: the school must allow it; staff printing is unaffected) |
| Managing templates and art: `school.points.manage` (the badge managers) | existing permission | |

Feature off: 403 `certificate.feature_disabled` (after the access check, like `points.feature_disabled`). Badges off: 409
`points.badges_disabled`.

## C3 Who may print a student's certificate

The same people who may see the student's school points (`PointViews.viewer`), narrowed:

1. Holders of `school.points.read` or `school.points.manage` in the school.
2. A teacher who teaches the student (`memberships.teachesStudent`) or may teach a class the student earned points in.
3. The student themself and their guardians (ACTIVE, not custody-restricted, `VIEW_ACADEMICS`), **only while
   `engagement.certificates.families_enabled` is on**.
4. Anybody else gets what `EngagementAccess.studentDenied` answers (404 `school.not_found` / `student.not_found`, 403
   `points.access_denied` for a member who can see the student).
5. A **class sheet** (every holder of one badge in one class) is for the class's teachers (`ClassAccess.canTeach`) and
   points managers/readers; families never get a class sheet.

## C4 Templates (per school)

A school has any number of templates (at most 50). A template is a **closed vocabulary plus short plain texts**:

| Field | Values |
|---|---|
| `name` | 1 to 80 characters, for the admin list only |
| `design` | `CLASSIC` (double frame, corner flourishes), `RIBBON` (rosette and ribbon), `STARS` (playful, for young pupils), `MODERN` (side band), `PLAIN` (no built-in decoration, meant for the school's own background art) |
| `palette` | a palette of the design tokens: `GRAPE`, `SKY`, `MEADOW`, `SUNSHINE`, `CORAL`, `SLATE` (no free colours) |
| `pageSize` / `orientation` | `A4` or `LETTER` / `LANDSCAPE` or `PORTRAIT` |
| `texts` | per content language of the school: `headline` (≤ 80), `presented` (≤ 120, the line above the name), `closing` (≤ 240). Plain text (`common.text.PlainText`), every field optional: an empty one is replaced by the catalog's default sentence in that language |
| `options` | `showLogo`, `showSchoolName`, `showBadgeIcon`, `showBadgeDescription`, `showDate` (booleans, all default true except `showBadgeDescription`) |
| `backgroundArtId`, `emblemArtId` | the school's own art (C5) of kind BACKGROUND / EMBLEM, or none |
| `signatures` | 0 to 2 blocks: `name` (≤ 80), `titles` per language (≤ 80, e.g. "Principal"), `artId` (kind SIGNATURE) or none |
| `isDefault` | at most one active default per school |
| `badgeIds` | the badges that use this template; a badge has at most one template (assigning it moves it) |
| `active` | an inactive template is never used for printing and cannot be the default |

Unknown keys, values outside the vocabulary, languages that are not the school's content languages, and art of another
school, of the wrong kind or inactive are 400 `certificate.template_invalid`. Texts never contain markup: they are shown as
text.

**Which template prints an award:** the badge's template when active, else the school's default when active, else the
**built-in default** (CLASSIC, GRAPE, A4 landscape, catalog texts, logo and date on). A certificate always prints, even
before a school configures anything.

## C5 The school's own art

1. Art is an image the school uploads through the media pipeline: purpose **`CERTIFICATE_ART`**, context SCHOOL, JPEG,
   PNG or WEBP up to 10 MB, uploaded by `school.points.manage` while the feature is on. It is registered as a
   `certificate_art` row with a `kind`: `BACKGROUND` (the whole page: a frame, a pattern, a watermark), `EMBLEM` (a seal or
   crest in the middle at the bottom) or `SIGNATURE` (a scanned signature above a signature line), and a name (≤ 80).
   At most 100 art rows per school.
2. Images are re-encoded (metadata stripped) and, like every image of the platform, **flattened onto white** (JPEG). For
   print quality this purpose alone also gets a **LARGE** rendition (longest side 2400 px, about 200 dpi on A4). The web
   draws EMBLEM and SIGNATURE art with `mix-blend-mode: multiply`, so the white around a seal or an ink signature
   disappears on the paper; a BACKGROUND is drawn under the text (the editor says: keep the middle light).
3. **Who reads art:** points managers always; otherwise only active art used by an active template, and only to people who
   may print a certificate of that school (C3: the school's staff; the school's students and guardians of its students
   while families may print). Inactive or unused art: managers only.
4. **Signature images are visible to everyone who may print** a certificate that carries them. The editor says so next to
   the signature upload. A school that does not want families to have them uses typed names only or switches family
   printing off.
5. Art is renamed and (de)activated through its own endpoints. **Deleting** art that a template or a signature uses is 409
   `certificate.art_in_use`; deleting unused art discards the media file (`MediaService.discard`). The generic
   `DELETE /media/{id}` is refused for registered art (the purpose policy's `canManage`).

## C6 What the printed page shows (fixed order)

Background art or the design's own decoration; the school logo and name; the headline; the "presented" line; the student's
**display name**; "for earning the badge" with the badge's icon and name (in the chosen language, falling back like the
badge list does) and optionally its description; the closing line; the emblem; the award date (in the **school's** time
zone and default calendar, never the browser's); up to two signature blocks.

The language is chosen when printing, among the school's content languages (default: the viewer's language when the
school has it, else the school's first). Long names shrink to fit one line.

## C7 Privacy

1. URLs carry ids only (school, student, badge, class); the document title is the static "Certificate".
2. Names and texts of a certificate live only in TanStack memory (short `gcTime`): never in storage, logs, toasts or
   analytics. `components/certificates/privacy.test.ts` scans for it.
3. Template and art changes are audited (`certificate.template.create|update`, `certificate.art.create|update|delete`)
   with ids, codes and counts, never texts or names. Reading a certificate is not audited (it shows nothing a points view
   does not); a class sheet is (`certificate.sheet`, the class, the badge and a count).
4. Signatory names are typed by the school into its own configuration; they are not linked to accounts and are not part
   of a person's data export.

## C8 Not in this slice

Editing templates and art on the phone (web only); a server-made PDF;
certificates for anything other than badges (report-card honours, attendance awards, library challenges); a
verification code or serial number; e-mailing certificates; free colours or uploaded fonts.

## Owner answers (23 December 2026)

1. Family printing (C2): **off until the school allows it** (`engagement.certificates.families_enabled` default false).
2. Signature images visible to whoever may print (C5.4): **yes**, with the warning in the editor.
3. Templates are edited by badge managers only (C2): **yes**; teachers print.
4. Phone screens: **built** (students and guardians open, print and share their own certificates; teachers print a class
   sheet). Templates and art are edited on the web only.
