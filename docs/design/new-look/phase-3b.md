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
