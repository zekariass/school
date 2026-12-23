# New look, phase 3b: screens

Branch `design/new-look-screens`, on top of phase 3a (`phase-3a.md`). Source of the designs: the Figma file `EsQasbTw6sp22toDsPTgC2` (sections W03 shell, W05 to W13, Light default frames, Dark checked for colour) and `docs/design/web/concept-2-web-brief.md` (design worktree). Phase 3b is visual only: every behaviour, permission check, prop, data flow, i18n key and test is kept. No backend, mobile, catalog or API change.

## Phase 3b part 1 (web workspace)

Screens: the workspace shell (W03) and W05 Dashboard, W06 Students, W07 Classes, W08 Class page, W09 Attendance, W10 Points, W11 Announcement composer, W12 School settings, W13 Fees. Part 2 (family, student, calendar, messages, feed, console, tutoring, auth) is not in this note.

### Owner decisions applied first

| Decision | What was done |
|---|---|
| Site header and shell top bar use the page padding (32 px desktop, 12 px phone) | `components/site-header.tsx` (`px-3 md:px-8`, also the scrolling pill row under it and the `fluid` variant, which lost its own `sm:px-6`), `app-shell/school-shell.tsx` and `console/platform-shell.tsx` top bars. |
| `size="sm"` buttons are 40 px | `min-h-11` removed from the 26 `Button size="sm"` tags that still carried it (attendance cards and staff, ID cards, governance, timetable, lesson plans, curriculum picker, groups, reviews, lessons, console, one family button). 0 remain. CLAUDE.md no longer says 44 px for `sm`. |
| Grey `secondary` badges that are statuses get a tone | "expires soon" and "ends soon" (`warning`), "needs decision" (`warning`), "not reviewed" (retention, `warning`), "archived" (question banks, bank detail, console banks, `info`), quiz "closed" (`info`), attendance dashboard taken (`success`) / not taken (`warning`), class absence reports submitted (`warning`) / acknowledged (`success`), points "needs work" (`warning`, report and skills), fee plan / discount / assignment / item active (`success`), roll-over job completed (`success`), student "transferred" (`info`), settings value source (`SourceBadge`: the default is grey, any other level soft brand, as in the design), fee status badges (see W13). Tags stay grey (class names, staff type, language code, role, channel). |
| Cards that mix a table with other content become sections | `school/consent-views` `StudentConsentCard` (state tiles, an `h3`, the table, a button) is now a section with an `h2`. The other table cards in the workspace folders are small summary cards or student-facing (`student-points-view`, part 2) or the import mapping (not in the designs): left. |
| `rounded-full` buttons and pills follow the new radii | one scripted pass over `components/school`, `attendance`, `points`, `announcements`, `fees`, `app-shell` and the workspace pages (files `family-*` left to part 2): see "Sweep" below. Circles remain only for avatars, count badges, point bubbles, step numerals, colour swatches and decoration. |
| "Cancel" and "Back" under forms | unchanged. |

### Sweep (all workspace folders, 168 files)

A class-string scanner replaced, inside `className` literals: `rounded-2xl|3xl|xl` by `rounded-lg` (surfaces) or `rounded-md` (a class string with a height, `size-` or horizontal padding is a control), `rounded-full` on filter chips and radio pills (`min-h-9..11`) by `rounded-md`, on tags and progress tracks by `rounded-sm`, kept on count badges, dots, avatars and swatches; every `shadow-xs|sm|md|lg` removed (302 class strings); the leftover hover lifts (`hover:-translate-y-0.5`) removed. 51 inline tinted messages (`rounded-lg bg-destructive/10 p-3 text-sm ... text-destructive`, `bg-muted p-3`, ...) became `<Notice tone=... role=... data-testid=...>` with the same text and attributes (danger, neutral, info, warning, success); the composer's urgent warning (with the siren icon) and its problem list are `Notice`s too. 34 `<TableCell className="text-end ...">` became `<TableNumberCell>` (fees, attendance, points, school). Announcement `TypeBadge` is a tone `Badge` (normal grey, important warning, urgent and safety destructive; the icon stays, the dot is hidden).

### Per screen

| Screen | What changed | Differs from the design (and why) |
|---|---|---|
| **W03 Shell** | Top bar padding (above). Sidebar, school tile, soft active item, bell and profile chip were done in phase 2 and match the frame. | The design's sidebar groups are flat as in the app; nothing to do. The top bar keeps `bg-background/90` with blur (design: the page colour with a hairline). |
| **W05 Dashboard** | Welcome banner `rounded-lg` with the heading-face `text-title1` title and the role as a `rounded-sm` tag (was `rounded-3xl`, `text-3xl`, capsule). Count tiles are overline label over a `text-numeral` heading-face value, flat, with a border change on hover (the icon chips, the lift and the shadow are gone). Quick actions: an overline heading with a hairline to the right, `rounded-lg` rows, soft tone chips (`TILE_TONES`, not the old palette scales), no lift. Checklist: card with a heading-face title, "5 of 6 done" in callout, an 8 px `rounded-sm` track, 48 px rows; "setup complete" is a soft success card. Teacher "My classes" heading in the heading face. `TONES` (palette scales) removed. | The design shows the three counts without icons: followed (the unit test that counted SVGs still passes through the quick-action icons). The design has no "setup complete" or teacher variant that differs structurally; those were restyled by the same rules. |
| **W06 Students** | Rows `rounded-lg` with a hairline, a border change on hover, name in the heading face, student number in the body face with tabular figures (was monospace). | The code shows a label above each filter select; the design's filter bar has none (it uses the placeholder). Kept the labels (accessibility, and `SelectField` is shared). "Load more" and the empty and error states are the shared components and match. |
| **W07 Classes** | `ClassCard`: `rounded-lg`, flat, a border change on hover, the band in the class colour with `readableOn` text, no decorative circle, 48 px `rounded-md` icon tile, heading-face name, callout subtitle, the teacher-role tag is soft brand ("Lead teacher", was grey). The "Only my classes" switch label is `text-label`. | The grid of the code is `xl:grid-cols-3` like the design. The design's cards have different heights per card (their content); the code cards in a row stretch, which looks the same on the page. |
| **W08 Class page** | `ClassBanner`: `rounded-lg`, flat, the back link is a `rounded-md` button (was a capsule), the icon tile is `rounded-lg` 80 px, heading-face `text-title1` title, the student count is a `rounded-md` tag. The page container is `pageContainerClass("wide")` (was `mx-auto max-w-5xl`, centred, narrower than every other workspace page). Tabs: the class tab triggers lose their own 3 px rounded underline and brand label: the shared line tab is dark and bold with a 2 px primary underline, the icon of the active tab is brand. The archived note and the points hints are `Notice`s. Points tab: toolbar `rounded-lg` card with the total in a circle, the wall is a `primary-soft` `rounded-lg` panel with `rounded-lg` student tiles (no lift, no shadow), name in the heading face, the selection mark is a `rounded-sm` box, bubbles stay circles (`bg-points-positive` / `bg-points-needs-work` with dark text). | The design's tile avatars are 80 px squares; the code's `StudentAvatar` is 84 px (the same component as elsewhere; left). |
| **W09 Attendance** | Segmented tabs span the page and share the width (`min-w-fit` instead of `flex-none`); the date bar's arrow buttons are the 48 px icon default (were `size-11`); the totals are overline over a heading-face numeral on `rounded-lg` tiles; class names in the table are heading-face links; counts are `TableNumberCell`s; taken / not taken are `success` / `warning` badges. | The design's "Reports", "Periods", "Staff" and "Cards" tabs are the same tabs; their content (other W09 frames: Reports, Staff off) got the generic sweep only (radii, notices, number cells), not a layout pass. |
| **W10 Points** | Tabs hug their labels (`max-w-full`, not `w-full`) as in the design; the report's "needs work" tag is amber; its table, summary tiles and CSV button come from the earlier phases. | The design's Skills and Add-skill dialog frames were not compared one by one (generic sweep only). |
| **W11 Composer** | Numbered cards (`FormCard`) get a round numeral again (the design draws circles; phase 2 had made it a rounded square); the urgent warning and problem list are `Notice`s; type choice, chips and radios take the new radii; the type badge is a tone `Badge`. | The composer already matched the design's structure (cancel link, four numbered cards, review button). The "Leave warning" frame draws an app dialog but the code uses the browser's own `beforeunload` prompt (as the design's own note says); nothing to do. |
| **W12 School settings** | Module cards: 40 px `primary-soft` icon tile, heading-face title, callout count line; setting titles in the heading face; section links hover to `raised`; "own" count and the source badges follow the design (School brand, Default grey). | The design shows setting keys in the body face; the code keeps them in monospace (they are identifiers). |
| **W13 Fees** | `ToneBadge` is a tone `Badge` with a dot: good `success`, warn `warning`, bad `destructive`, neutral `secondary`; invoice "issued" and "partly paid" are `info`; totals and balances are `TableNumberCell`s; active plan / discount / assignment / item is `success`. The fee section tabs (soft active pill) were already as designed. | **The design shows "Past due" in red and "Partly paid" in amber. The code's rule (`invoiceTone`, test-backed: "never red for an invoice that is merely unpaid") makes overdue `warning` and partly paid / issued `info`: followed the code.** |

### Left alone (and why)

- Layouts of the secondary frames of each section (empty, loading, error, dialogs): they use the shared components (`EmptyNotice`, `LoadingRows`, `ErrorNotice`, `FormDialog`) which phase 2 restyled; no per-frame comparison was possible without a browser.
- `focus-visible:ring-[3px] ring-ring/50` on about 15 workspace controls: a focus style from before phase 2 (the primitives use a 2 px ring with an offset); it is visible and accessible, only not uniform. A `ring-2 ring-offset-2` pass is a small sweep for later.
- Student- and family-facing files that sit in the same folders (`fees/family-*`, `announcements/inbox-view` was swept, `points/student-*`, `grading/*`): part 2.
- Class roster, teacher list, import and the many sub-screens of the sidebar (timetable, library, feed, ...): they get the sweep only.

## Checks

| Command | Result |
|---|---|
| `npm run lint -w school-web` | pass |
| `npm run typecheck -w school-web` | pass |
| `npx vitest run` in `apps/web` | pass, 355 files, 4,194 tests |
| `npm run build -w school-web` | pass, "CSP: 723 prerendered shells checked, every inline script is allowed" |

No browser, simulator or screenshot of the running app was possible here (as in phases 2 and 3a): each screen was compared with its Figma frame and checked by the type checker, the unit tests and the build only. A pass at 390 and 1440 px in both themes is still needed, especially the dashboard tiles, the class page tabs, the segmented tabs of attendance and points, and every page where a `Notice` replaced a one-line message.

## Open questions for the owner

1. **Overdue invoices**: red "Past due" (design) or amber (the code's rule, kept)? Changing it means changing `invoiceTone` and its test.
2. **Filter labels**: the design's filter bars have no visible labels; keep them (accessibility), or make them screen-reader only on the filter bars of the lists?
3. **Focus ring**: do the remaining `ring-[3px] ring-ring/50` controls (about 15) move to the primitives' 2 px ring with an offset?
4. **`SourceBadge`** now shows any non-default level as soft brand (also in the platform console, which shares it): fine?
5. **Student avatar 84 px** on the points wall against the design's 80 px: align the one prop?

## Phase 3b part 2 (web, other areas)

Screens: W01 Landing, W02 Sign in, W03 Student sign-in, W04 Invitation (marketing and auth-stage shells), W14 Calendar, W15 Messages, W16 Feed, W17 Portfolio item, W18 to W24 (family home, child page, family fees, student home, student points, quiz runner, account), W25 and W26 tutor directory and profile, W27 to W30 platform console, W31 to W33 shared states, dialogs and the signed-in phone menus. Same rule as part 1: visual only, every behaviour, permission check, prop, i18n key and test is kept. Nothing in the backend, the catalogs, the API client or `apps/mobile` changed.

### Sweep (all part-2 folders, 270 files, plus the signed-in route pages)

Folders: `components/{marketing,auth,invite,calendar,messaging,feed,portfolio,family,student,points,quizzes,account,tutoring,tutor-directory,tutor-inquiries,tutors,console,grading,moderation,safeguarding}` and `app/[locale]`. A class-string scanner (the same rules as part 1) replaced, inside string literals:

- `rounded-2xl|3xl|xl|[2rem]` by `rounded-lg` (surfaces) or `rounded-md` (a string with a height, `size-`, `min-w-` or horizontal padding is a control); the side variants (`rounded-e-xl`) the same way. A second pass moved every converted surface that had only got `rounded-md` through its padding back to `rounded-lg`.
- `rounded-full` by `rounded-md` on chips, filter pills and buttons, `rounded-sm` on tags and progress tracks. **Kept as circles**: avatars and initials (`PersonBadge`, `AuthorAvatar`, the account photo and its placeholder, the invitation and feed story avatars), count badges (`min-w-5/6`), point bubbles, step numerals (quiz question jumper, tutor requirement steps), colour swatches, the story ring, and pure decoration (`pointer-events-none`: the feed banner's shapes).
- every `shadow-xs|sm|md|lg|xl` and the leftover hover lifts and scales removed (41 class strings; the landing mock-ups are flat too).
- about 70 inline tinted messages (`rounded-lg bg-destructive/10 p-3 text-sm ...`, `bg-muted/60`, `bg-success/10`, ...) became `<Notice tone=... role=... data-testid=...>` with the same text and attributes; 12 more files with a leading warning icon (the issued-code, parent-code, print-sheet, bulk-code, card and publish dialogs, plus the calendar truncation note) became warning or danger `Notice`s without their own icon. Calendar `event-detail` had a local `Notice` function (an icon in a tinted box): replaced by the shared one. Left as they were: a quoted user note in the family absence report (it is content, not a notice), `import-review`'s failure box (a title and body inside one tinted box) and list items that are tinted rows rather than messages.
- 25 `<TableCell className="text-end ...">` of the console (reconciliation, SMS delivery, support sessions, health, audit, school payouts) became `TableNumberCell`.
- `ring-[3px] ring-ring/50` (and `/60`, plain, `has-[:focus-visible]`) moved to `ring-2 ring-ring ring-offset-2 ring-offset-background` in **every** folder (62 files, workspace included, so none is left): a control that also set `focus-visible:border-ring` (the message composer, the inquiry composer, the SMS select) now uses `focus-visible:border-2 focus-visible:border-ring` like the `Input` primitive, and the inset ring of the calendar's segmented control stays inset.
- page titles: every `<h1 className="text-2xl|3xl font-bold">` is `text-title1`; `h2`/`h3` with `text-xl font-bold` are `text-title2`, with `text-lg font-bold|semibold` `text-heading`; the console's `font-extrabold` headings and tile titles are `font-heading text-heading|title2`; big counts (SMS delivery, health) are `text-numeral`; the grading result figures and the tutor subscription price are `font-heading text-title2 tabular-nums`.
- statuses that relied on the solid brand fill got a tone: `default` badges of active / ok / up / success / published / acknowledged / granted / open / graded / ready statuses are `success` (quizzes, grading period and class results, family consent and absence reports, console users, support sessions, support session account and events, audit outcome, SMS config readiness, health, data-governance approvals, tutor service "active"); the school `StatusBadge` is active `success`, onboarding `info`, suspended `destructive`, archived `outline`. Tags and types stay grey or soft brand.
- palette scales: the console's `SECTION_TONES` (and so the overview tiles, the marketplace tiles and every page icon of the console) use the soft status fills (`primary-soft`/`brand`, `info-soft`, `warning-soft`, `success-soft`, `danger-soft`, `raised`) instead of the legacy grape/sky/sunshine/meadow/coral/slate scales; the landing's role picker, features, audience, trust strip and safety band do too. Only the landing's mock content (photo tiles, avatar tones, event dates) keeps palette scales: the brief allows fixed colours for mock content.
- filter and toggle chips (about 40 sites in feed, portfolio, grading, announcements, tutoring, messaging review, moderation, the calendar): selected is `primary-soft` with a 2 px primary border and brand text, unselected `raised` with a 1.5 px control border (the phase-2 chip look); the calendar's Month/Week/Agenda switch is the segmented control (raised track, 1.5 px strong border, solid primary selected segment).

### Per screen

| Screen | What changed | Differs from the design (and why) |
|---|---|---|
| **W01 Landing** | Hero without the gradient and the three blurred blobs; eyebrow is the overline style in brand; headline in the heading face at 56/60 from `lg`; the picture is a `primary-soft` `rounded-lg` panel with unrotated, flat mock cards; role picker is a 2x2 grid of left-aligned cards with a 44 px tile (primary-soft; the student tile is the highlight amber as in the design), heading-face role names, callout hints, overline title. Feature rows: panels and tags are the soft tones (primary, info, warning, success; attendance is raised with a white tag), decorative circles removed. "Who it is for": heading left-aligned, cards on the page colour with a hairline, 56 px primary-soft tiles, success check circles instead of green tiles. Safety band: flat solid primary, no circles, items on a 10 % white fill, white icon tiles with a primary icon. Trust strip tile primary-soft. CTA band `rounded-lg` soft brand. Header links are callout / medium with a raised hover; footer on the card colour with overline group titles; `Brand` mark is `rounded-md`, wordmark in the heading face. | The design's mock-ups are drawn with soft palette tones; the code's mock-ups (`mock-cards.tsx`) keep the legacy palette scales for their photo tiles and avatar tones. The design's hero shows the Student role tile in amber only; the code follows. The footer's feature links in the code are the feature tags (the design's note about "Features / Who it is for / Safety" is its own known difference). |
| **W02 to W04 Auth stage** | Panel: solid brand, overline eyebrow, display headline in the heading face, the four trust lines as outlined check circles (no icon tiles), no blobs, the product peek unrotated; the form side is the flat page colour (no gradient, no phone blob). `AuthCardTitle`: the icon tile (48 px, `primary-soft`) sits beside the title (`text-title1`) and the help line, as in the design (was stacked). "Other ways to sign in" is the overline style; the emergency line is a white card. Invitation, parent-code and student-code pages take the radii, notices and focus ring. | The design's brand panel shows a skeleton card; the code shows the real product peek (`StoryMock`/`EventMock`), it is the same component as the landing's. The password-step "sign in with a code instead" is a ghost link in both. |
| **W14 Calendar** | View switch and filters as above; entries, day grid, agenda and detail take the new radii; cancel/occurrence/meeting notes are `Notice`s; the detail's local note box is the shared `Notice`. | The design draws the month grid cells with event "pills" in tone fills; the code's `entry.tsx` already draws them with the source colours and a 4 px start border, unchanged. |
| **W15 Messages** | Rows, tabs, bubbles (`rounded-lg`), pills and the composer follow the radii; composer focus is the 2 px border; the safeguarding banner and the review screens' pills are `rounded-sm` tags; the reviewer's tab chips use the chip look. | The design's unread count is a small circle: kept (count badge). |
| **W16 Feed** | Banner `rounded-lg` with the heading-face `text-title1` title (its three decorative circles stay, the design draws them too); tabs, post cards, composer and approvals take the radii and chips; the media grid and story strip keep their circles (story ring). | The design's story ring is a 2 px primary ring on a square avatar; the code's is a circle (kept: avatar). |
| **W17 Portfolio item** | Item card, detail, review dialog and consent notices take the radii and `Notice`s; the audience chips use the chip look. | None found. |
| **W18 to W20 Family** | Home: "My children" title is `text-title1`; the consent banner is a warning-soft bar (`border-s-4`, like `Notice`); the child card's name is `text-title2`. Child page and fees take the radii and tone badges. | Fee status tones were done in part 1 (`invoiceTone`, never red for unpaid). |
| **W21, W22 Student** | The home is the feed banner and feed (part 1); points tabs and the quiz screens take the radii and chips. | None new. |
| **W23 Quiz runner** | Question jumper circles stay circles (step numerals); notices and the attempt title use the new type. | The design's runner has a sticky progress bar; the code's progress is a text line: left. |
| **W24 Account** | Title `text-title1`; the avatar stays a circle; change-password and "your data" notices are `Notice`s. | None. |
| **W25, W26 Tutors** | Filter chips and choice chips use the chip look; profile cards, reviews and notices take the radii; tutor workspace (`components/tutors`) notices are `Notice`s; the "verified" and "active" statuses are `success`. | None found. |
| **W27 to W30 Console** | Overview tiles: 40 px tone tile (soft status fills), heading-face title, callout description, flat, a border change on hover, the arrow no longer nudges; the same tile in the marketplace overview; user, audit, health, support and SMS screens use tone badges and number cells; `StatusBadge` tones; headings in the heading face. | The design's overview lists 12 sections; the code shows the ones the permissions allow (as the design's "few permissions" frame also does). |
| **W31 to W33 States and dialogs** | `RequirePermission` and `NothingHere` (heading-face title, raised icon tile), the 404 page's numeral in the heading face, the issued-code, parent-code, bulk-code and print dialogs show their warning as a `Notice`. | **The design draws `EmptyNotice` (the "Empty with action" and "Not switched on" frames) with a dashed border; the shared component has a solid hairline (phase 2).** Left as is: the same component serves part 1's screens, which were compared with solid. The phone menus are `SiteHeader`/`AppHeader` pill rows (phase 2). |

### Left alone (and why)

- Layouts of the secondary frames (loading, empty, error, dialogs) of each section: they use the shared components that phase 2 restyled; no per-frame comparison was possible without a browser.
- `import-review.tsx`'s failure box (a notice with a title and a second line), the tutor-slot buttons, the points wall and import-bit selected states (solid primary, a selection mark rather than a chip), and `quiz-list`'s "continue" link (solid primary): kept.
- `components/exams`, `assignments`, `library`, `timetable`, `home`, `lessons`, `reviews`, `groups`, `idcards`: not in the list of screens; they got only the focus-ring change (shared files) and the family route pages' radii through the `app/[locale]` sweep.
- The marketing mock-ups' palette tones (see W01).

## Checks (part 2)

| Command | Result |
|---|---|
| `npm run lint -w school-web` | pass |
| `npm run typecheck -w school-web` | pass |
| `npx vitest run` in `apps/web` | pass, 355 files, 4,194 tests |
| `npm run build -w school-web` | pass, "CSP: 723 prerendered shells checked, every inline script is allowed" |

No browser, simulator or screenshot of the running app was possible (as in earlier phases): each area was compared with its Figma frame and checked with the type checker, the unit tests and the build only.

## Open questions for the owner (part 2)

1. **`EmptyNotice` dashed or solid?** W31 draws a dashed border for the empty and "not switched on" states; phase 2 made it solid and part 1's frames (W06 etc.) matched solid. One change in `components/console/states.tsx` decides it for the whole app.
2. **Landing mock-ups**: move `mock-cards.tsx` from the palette scales to the soft status tones too (the design does), or keep the colourful photo tiles?
3. **Student avatar circles vs squares**: avatars in feed authors, person badges and the account page are circles (the task says circles for avatars) while `StudentAvatar` and `Avatar` are rounded squares since phase 2: align one way?
4. **Chips with a check**: the phase-2 chip shows a check on a selected chip; the web chips have the fill and border only. Add the check icon (about 40 sites)?
5. **Quiz runner progress bar** of W23 is not in the code.

## Phase 3b part 3 (web, finish)

Last web slice of phase 3b: the four owner decisions and the folders that parts 1 and 2 had left with only the focus-ring change. Same rule as before: visual only, every behaviour, permission check, prop, i18n key, `data-testid` and test is kept. Nothing in the backend, the catalogs, the API client or `apps/mobile` changed. Commits: chips with a check, avatars, landing mock-ups, the remaining-folders sweep, the source guard and CLAUDE.md.

### Owner decisions applied

| Decision | What was done |
|---|---|
| 1. Avatars are rounded squares everywhere | `feed/author.tsx` (`AuthorAvatar`: radius 8, 12 from 56 px), the feed story strip (the "add story" slot and the viewed/unviewed ring are 64 px rounded squares, `rounded-xl`, inner picture `rounded-lg`), `messaging/person-name.tsx` (`PersonBadge`), the account photo and its placeholder (128 px, `rounded-xl`), the invitation page's child initial, the landing mock avatars. `StudentAvatar` already was a square, but its "12 from 56 px" branch used `rounded-lg` for both sizes (a typo of phase 2): now `rounded-xl` from 56 px. The initials tiles take `bg-primary-soft` instead of `bg-primary/10`. Circles stay for count badges, point bubbles, dots, step numerals and swatches (see the count below). |
| 2. Selected chips carry a check icon | New `components/ui/chip.tsx`: `<ChipCheck selected />` renders a `CheckIcon` (16 px, `aria-hidden`, `data-slot="chip-check"`) before the label, nothing when not selected. 47 chip sites use it: the filter and choice chips of announcements, assignments, grading, portfolio, feed, calendar, fees, curriculum, exams, report cards, tutoring, messaging review, moderation (`ChipGroup`, case priority) and the analytics range bar, plus the library content-mode radios, the booking time slots and the class-mastery student picker. `aria-pressed` / `aria-checked` are untouched. The chip tag is `inline-flex items-center justify-center gap-2` so the icon sits beside the label; the old `rounded-full border` pills (assignments, exams, fees, report cards, curriculum, calendar weekdays, analytics) became `rounded-md border-[1.5px]` with the phase-2 look. Not given a check: the seven checkbox/radio `label` chips (the native control already marks the choice: audience builder, composer timing, material choice, feed timing, contribution confirm, class form), the numbered jumpers of the exam and quiz runners (step numerals), the weekday strip of tutoring booking (a date tile, solid primary), and the `Button variant="default"/"outline"` toggles (`aria-pressed` buttons of fees reports, SMS window, audit, award sheet), which are buttons and not chips. |
| 3. Landing mock-ups use the soft tones | `marketing/mock-cards.tsx`: avatar tones are primary, info, warning, success, highlight and danger soft fills with their text tones; the flat "photos", calendar dates and present/absent tags use the same; the point bubbles use `bg-points-positive` with dark text. No palette scale remains in any component (`grape|sky|sunshine|meadow|coral|slate` appear only in the brand mark's SVG fill and in the `StatTile` tone names). Still mock-ups only: no photo, no person. |
| 4. `EmptyNotice` stays solid, no quiz progress bar | Nothing changed. |

### The sweep (remaining folders)

Folders: `exams`, `assignments`, `library`, `timetable`, `home`, `lessons`, `reviews`, `groups`, `idcards`, plus the ones the owner's grep found: `curriculum`, `lesson-plans`, `reportcards`, `fees` (family and statement pages), `verify`, `school-billing`, `payouts`, `settlements`, `notifications`, `governance`, `analytics`, `reports`, `media`, `school`, and the route pages. Same scanner rules as parts 1 and 2:

- radii: 334 class strings in 144 files (`rounded-2xl|3xl|xl` to `rounded-lg` for surfaces and `rounded-md` for controls, icon tiles and thumbnails; a second pass moved the surfaces that had a `min-h-11` or a padding back to `rounded-lg`); every shadow (`shadow-xs|sm|md|lg`) and hover lift removed; the leftover `rounded-full` pills, tags and progress tracks became `rounded-md` / `rounded-sm` (timer, tags, level meter, upload, download, timetable and report progress tracks).
- 133 `Notice`s in total in this slice (tinted `p`/`div`/`section` messages and their warning boxes, with `role`, `data-testid` and text unchanged; a leading icon is kept through `icon={...}`, a retry button through `action`): danger for errors, warning for held, locked or consent gates (`GateNotice` of feed and portfolio keep their `h3`), success for "marked", "done" and "no problems", neutral for hints. Problem lists (`ul role="alert"`) are a `Notice` around the list. Left as they were: content boxes (descriptions, reflections, access codes, venue and address reveals, quoted notes: they are content, not messages), grouped control panels with a muted fill, `section`s with `aria-labelledby` (attendance conflict panel, locked roll, suspected-card alerts, portfolio collection and item notes), the dashed empty boxes and `import-review`'s failure box.
- status badges: assignment status, attempt and due badges, lesson plan status and decision, report card status, download job status, governance status and hold, curriculum version, ID card state (staff, family, panel) and template, exam state (open), question and bank status, live exam state, timetable coverage, version and generation status take `success`, `info`, `warning` or `destructive`; tags, visibility labels and "inactive" stay grey or outline.
- numbers: school payouts (3 amount cells) and the analytics report tables are `TableNumberCell` (the `NUMBER_CELL` constant is gone), the announcements report's "failed" count too. Money and counts shown as figures use the heading face: `font-heading text-title2` or `text-heading` (family and credit balances, payment and receipt amounts, group and lesson prices, tutor wallet, billing plan and amount, import and points totals, the feed rail counts), `text-numeral` for the three biggest.
- titles: 43 `h1`/`h2`/`h3` with `text-xl|2xl|3xl|lg` plus a bold weight (fees pages, QR attendance pages, class detail, announcement detail, billing, payouts, print sheets, the exam title) are `text-title1`, `text-title2` or `text-heading`; the tutor profile and the curriculum progress headings too.
- the library, grading admin, ID cards and feed tab rows drop their own 3 px rounded underline and brand label: they use the shared line tab like the class page tabs.
- the staff attendance report's monthly/daily switch is the segmented control (raised track, 1.5 px strong border, solid primary selected segment).

### Final count of old radii and shadows (`components/` and `app/`, tests excluded)

| Pattern | Count | Where and why it stays |
|---|---|---|
| `shadow-xs|sm|md|lg|xl` | 0 | (`shadow-none` on a few cards is a reset, not a shadow). |
| `rounded-2xl`, `rounded-3xl` | 0 | |
| `rounded-[...]` | 2 | `idcards/id-card-face.tsx`: the printed card is 85.6 x 54 mm and the photo 22 x 28 mm, radii in millimetres (3 mm, 1.5 mm). |
| `rounded-xl` | 7 | `ui/dialog.tsx` (radius 12 is the dialog's, phase 2); avatars from 56 px: `StudentAvatar`, `feed/author.tsx`, two story-strip tiles (64 px), two account photo tiles (128 px). |
| `rounded-full` | 41 | 13 count badges (`min-w-5|6`: bell, messages, announcements, family, student and sidebar navs, conversation row, inbox, group filters, settings "own" count), 9 decoration circles (`pointer-events-none`: school dashboard banner, class banner, feed banner, the design draws them), 3 dots (attendance cards alert, notification unread, the badge dot), 7 step numerals (form card, import steps, quiz and exam jumpers, tutor requirement steps, term and grade sequence numbers), 3 swatches and pickers (skill colour, emoji/colour field, grade colour), 2 point bubbles (class points total and per-student bubble), 2 landing mock bubbles ("+1" and score), 2 in `ui/switch` (track and thumb). No avatar is a circle any more. |

`lib/new-look-source.test.ts` now fails the build on a shadow, a hover lift or scale, `rounded-2xl|3xl`, an arbitrary radius outside the printed card, and a `rounded-xl` outside the five allowed files. `components/ui/new-look.test.tsx` tests `ChipCheck`.

### Differences left from the designs (still no visual check in a browser)

- Selected chips show the check before the label and so are about 20 px wider than unselected ones: a row of chips can reflow when the selection moves (the design has the same behaviour).
- The notices in dense rows (the tutor inquiry thread, announcement acknowledgement, the exam page error with its retry) use the standard `Notice` padding (12/16 px) where the old tinted boxes had 8 to 10 px.
- The exam runner's `RunnerNotice` (offline, kept answers, time up) is the shared neutral `Notice` with its own icon; the exam runner's timer and question jumpers are unchanged apart from the radius.
- The big money figures use `text-title2` or `text-heading`, not the design's 34 px `text-numeral`, except where a tile shows a single total; the designs do not draw these pages (W-frames exist for the workspace, family fees and student points only).
- Pages that have no Figma frame (exams, assignments, library, timetable, home lessons, groups, ID cards, curriculum, lesson plans, report cards, reviews) follow the rules, not a frame; the print sheets and the printed card are unchanged apart from title type sizes.

## Checks (part 3)

| Command | Result |
|---|---|
| `npm run lint -w school-web` | pass (no errors, no warnings) |
| `npm run typecheck -w school-web` | pass (run once before the last class-string edits of the tab rows, headings and numerals; `next build` type-checks again and passes) |
| `npx vitest run` in `apps/web` | pass, 356 files, 4,200 tests (one more file: `lib/new-look-source.test.ts`, 4 tests; one more test: `ChipCheck`) |
| `npm run build -w school-web` | pass, "CSP: 723 prerendered shells checked, every inline script is allowed" |

No browser, simulator or screenshot of the running app was possible (as in earlier parts).

## Open questions for the owner (part 3)

1. **Chips without a check**: label chips with a native checkbox or radio keep the control as their mark (no extra check). Add the icon there too (the control would then be shown twice)?
2. **Neutral `Notice` for hints** (class hints, "no sessions yet", "nothing to show"): many are calm hints that could stay plain text. They are now a grey bar notice like the design's neutral tone; keep, or return the ones that only say "there is nothing here" to plain muted text?
3. **Print and QR pages** (`attendance/qr/*-print`, `idcards/id-card-print`, `school/print-sheet`, `parent-code-print`) take the new title sizes (`text-title1`/`title2`); check them in print preview, the sheets are paper layouts.
4. **Segmented switch of the staff attendance report** uses the calendar's segmented look at a smaller size (40 px): align with the 44 px calendar switch?
5. **The week strip of tutoring booking** and the points wall selection keep a solid primary selected state (a date tile and a selection mark, not chips): fine?
