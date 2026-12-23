# Website design: shells, building blocks, page types and the pages to draw

Research for the website part of the Concept 2 redesign (see `docs/design/mobile/concept-2.md`). The website is `apps/web` (Next.js 16, Tailwind 4, shadcn/ui "new-york" in `components/ui`). It has **241 `page.tsx` files** (`find apps/web/app -name page.tsx`). We do not draw 241 pages: we draw the **shells**, the **building blocks**, one frame per **page type**, and about 30 real **example pages**; the tokens and shared components then carry every other page.

Everything below was read from the code on branch `design/mobile-inventory` (December 2026). Counts come from `grep`/`find` over `apps/web/app` and `apps/web/components` (test files excluded) and are marked "about" where a file can mention a name without using it. Two things are **not** in the code yet and are part of the redesign: the web loads **Nunito** (not Schibsted Grotesk / Inter), and every radius, height and shadow is the Concept 1 "soft and round" set (section 5).

---

## 1. Shells and navigation

Tailwind default breakpoints are used (no custom `screens`): `sm` 640, `md` 768, `lg` 1024, `xl` 1280. Usage of the prefixes in `app` + `components`: `sm:` 489, `lg:` 111, `md:` 58, `xl:` 30. The root layout (`app/[locale]/layout.tsx`) is only `<html>` + providers; each frame below comes from a route-group layout or from a shell component the page renders.

| Shell | Used by (pages) | File(s) | Contains | Responsive behaviour |
|---|---|---|---|---|
| **Marketing** | `(marketing)`: landing `/`, `/status` (2) | `app/[locale]/(marketing)/layout.tsx`, `components/marketing/marketing-header.tsx`, `marketing-footer.tsx` | Sticky header `h-16`, `max-w-6xl`: `Brand`, anchor links (Features, Roles, Safety), `HeaderControls` (language, calendar, theme: shown here because nobody is signed in), "Sign in" button. `<main id="main">` is full width, each section brings its own container. Footer. | Anchor links from `md`; below `md` only brand + controls + button. |
| **Auth stage** | `(auth)` sign-in, student-code; `(invite)` connect, invite/{token}, verify/{token} (5) | `(auth)/layout.tsx`, `(invite)/layout.tsx`, `components/auth/auth-stage.tsx` | `SiteHeader fluid` (full width), then `AuthStage`: left brand panel (`bg-primary`, 44 % width, `max-w-2xl`: headline, value proposition, four trust points, a cut-off product mock of `StoryMock`/`EventMock`), right the form card (`Card max-w-md`, `AuthCardTitle`). `(auth)` adds `EmergencyLine` under the form. | Brand panel from `lg`; below `lg` only the form on a soft tinted gradient with one decorative circle. The product mock shows only when the viewport is at least 760 px high. |
| **Signed-in bar + column** (`SiteHeader`, `AppHeader`) | About 72 signed-in pages outside the workspace and console: student pages, messages, announcements, calendar, tutoring, tutor area, account, notifications, feed/portfolio deep links | `components/site-header.tsx`, `app-header.tsx`, `header-controls.tsx`, `user-menu.tsx` | Sticky bar, min `h-16`, `max-w-7xl` (`fluid` = full width): `Brand`, the person's **navigation pills** (`nav` slot), announcements link, messages link, `NotificationBell`, `UserMenu` (avatar chip with name and role; menu holds calendar, tutors, account, `PreferenceMenu` for language / calendar / theme, sign-out). `AppHeader` chooses the pills: guardian-only account gets `FamilyNav`, student account gets `StudentNav`, everybody else none. Each page then draws its own `<main>`. | Pills sit in their own horizontally scrolling row under the bar until `xl`; from `xl` they sit beside the brand and wrap to a second line. Announcement/message shortcuts are left out (`compact`) when pills carry them. User name hidden below `md`; brand text hidden below 400 px. |
| **Family frame** | `/family/**` (25 pages) | `components/family/family-shell.tsx`, `family-nav.tsx` | `SiteHeader` with `FamilyNav` (13 pill slots: My children, Portfolio, Assignments, Grades, Exams, Report cards, Library, Fees, Announcements, Messages, Calendar, Find a tutor, Consent; several appear only when the API says the feature is on; unread badges on Announcements and Messages) and `<main>` `max-w-3xl`, `wide` (`max-w-7xl`) for the family home. | As above. |
| **Student pages** | `/student-app`, `/points`, `/portfolio`, `/assignments`, `/timetable`, `/quizzes`, `/exams`, `/grades`, `/progress`, `/documents`, `/library`, `/id-card`, `/messages`, `/calendar` (about 21 with detail pages) | `AppHeader` + `components/student/student-nav.tsx` | Pills: Home, Points, Portfolio, Work, Timetable, Quizzes, Exams, Results, Progress, Report cards, Library, Messages, Calendar, ID card (each only where the school has the feature). Column `max-w-4xl` (points), `max-w-6xl` (home feed), `max-w-3xl` (others). | As above. |
| **Other single columns** | per area | `components/announcements/announcements-shell.tsx`, `messaging/messages-shell.tsx`, `feed/linked-shell.tsx` (`max-w-3xl`); `calendar/calendar-shell.tsx`, `tutoring/tutoring-page.tsx` (`max-w-6xl`); `tutors/tutor-shell.tsx` (`max-w-4xl`) | Same bar, different `<main>` width. The `<main>` classes in use: `max-w-3xl` (17), `max-w-4xl` (10), `max-w-6xl` (5), `max-w-2xl` (5), `max-w-5xl` (2), `max-w-lg` (1). There is **no shared width token** for this family of pages. | |
| **School workspace** | `/s/{school}/**` (**92** pages) | `app/[locale]/(app)/s/[school]/layout.tsx`, `components/app-shell/school-shell.tsx`, `sidebar-nav.tsx` | Left **sidebar** `w-64` (`bg-card`, `border-e`): `Brand`, school name tile (soft `bg-accent/60` card with a primary school icon), vertical nav of up to **34 items** (`NavId`: dashboard, classes, students, teachers, import, academic, settings, features, families, attendance, points, feed, portfolio, announcements, messages, message review, moderation, safeguarding, concern, calendar, fees, timetable, lesson plans, library, curriculum, ID cards, grading, question banks, report cards, policies, data governance, downloads, billing), pill items (`rounded-full`, min 44 px, active = `bg-accent text-accent-foreground` with primary icon, unread badge `bg-destructive` on Messages). Top bar `h-16` sticky with the controls (bell, account menu). `<main>` is `p-4 md:p-8`; print hides the chrome. Items shown depend on permissions and on features that ship off. | Sidebar from `md` (768). Below `md` the sidebar disappears: brand in the top bar and the same items as one horizontal scrolling pill row under it. |
| **Page frame inside the workspace** | Every workspace page | `components/school/page-header.tsx` | `pageContainerClass("wide")` = `max-w-6xl`, `("narrow")` = `max-w-4xl`, `flex flex-col gap-6`, **left-aligned (never `mx-auto`)**. `<PageHeader icon title description actions>`: soft `bg-accent` 44 px icon tile (the sidebar icon of the section), `h1 text-2xl font-bold`, one help line, actions on the right (wrap below on narrow). 94 files use `PageHeader`, 74 use the container. | Header wraps at `flex-wrap`. |
| **Section frames** | Fees (20 pages), messages in the workspace, class page | `components/fees/fees-shell.tsx` (tab row of up to 15 sections in this order: invoices, payments, cash, receipts, credit, reports, runs, schedules, structures, assignments, discounts, items, plans, payouts, roles, with a count badge on Credit; "not switched on" notice), `messaging/messages-frame.tsx` (`max-w-3xl`, **centred**: an exception to the left-aligned rule), `school/class-banner.tsx` + `class-tabs.tsx` | Pill-style secondary navigation (`FeesShell`), `ClassBanner` in the class's own colour with 15 line tabs. | Tab rows scroll horizontally. |
| **Platform console** | `/platform/**` (**44** pages) | `app/[locale]/(platform)/platform/layout.tsx`, `components/console/platform-shell.tsx`, `platform-nav.tsx`, `lib/console/permissions.ts` | Same frame as the workspace: `w-64` sidebar, "Platform console" tile (shield icon), overview item + sections under four group headings (configuration, safety, operations, billing; uppercase `text-xs` headings), 25 `SECTIONS` entries, each shown only when `/me` carries one of its permissions; same top bar; `<main>` `p-4 md:p-8`. | `md` like the workspace. Unknown to people without console access (404). |
| **Not found, error** | `[...rest]` catch-all, `not-found.tsx`, `error.tsx`, `global-error.tsx`, `/no-access` | `app/[locale]/not-found.tsx`, `error.tsx`, `app/global-error.tsx` | Centred message (`max-w-md`) with "go home". | |

Navigation facts a designer needs: every nav item is an icon + label pill, active state is the **soft brand tint** (`bg-accent text-accent-foreground`, icon in `text-primary`), hover `bg-muted`; targets are at least 44 px; item names come from `nav.*`; the family, student and workspace navigation only decides which links show (the API authorises every page). Language, calendar system and theme are in the account menu once signed in (`PreferenceMenu`), in the bar on public pages.

---

## 2. Shared building blocks

Counts are "files that import or mention it" (about). "Looks now" is the class string or token the code uses; this is what the redesign changes.

### 2.1 Primitives (`apps/web/components/ui`, shadcn)

| Block | File | Looks now | Files |
|---|---|---|---|
| Button | `ui/button.tsx` | 6 variants (default, destructive, outline, secondary, ghost, link), sizes `default h-11`, `sm h-9`, `lg h-12`, `icon size-11`, `xs`/`icon-xs` (`h-6`), `rounded-xl`, `text-base font-semibold`, 3 px focus ring `ring-ring/50`. Secondary is **amber** (`sunshine-300`). | 400 |
| Input / Textarea | `ui/input.tsx`, `textarea.tsx` | `h-11 rounded-xl border-input px-4 shadow-xs`, `text-base md:text-sm`, 3 px focus ring, `aria-invalid` ring in destructive. Border colour is `slate-500` for 3:1. | 176 / 74 |
| Select | `ui/select.tsx` (Radix), wrapper `SelectField` in `components/school/fields.tsx` | trigger `h-11 rounded-xl`, `size="sm"` `h-9 rounded-lg` for dense filters, popover `rounded-xl shadow-md`. `SelectField` adds label + hint + error and the `NONE` sentinel. | 37 |
| Switch, Label, DropdownMenu, Separator | `ui/switch.tsx`, `label.tsx`, `dropdown-menu.tsx`, `separator.tsx` | Radix defaults restyled; dropdown items `rounded-lg min-h-10`. Separator is unused. | 13 / 12 / 10 / 0 |
| Card | `ui/card.tsx` | `rounded-2xl border bg-card py-6 shadow-sm`, `gap-6`, header/content `px-6`, `CardAction` slot. Also hand-built cards: `rounded-2xl border bg-card p-3 shadow-xs` as clickable list rows (about 141 files). | 138 |
| Badge | `ui/badge.tsx` | `rounded-full px-2 py-0.5 text-xs font-medium`, variants default / secondary / destructive / outline / ghost / link. | 122 |
| Tabs | `ui/tabs.tsx` | Two looks: **segmented** (`default`: `bg-muted rounded-lg p-[3px]`, `h-9`) and **line** (`variant="line"`, brand underline). The class page (`ClassTabTrigger`, 15 tabs, 12 high, 3 px primary underline) and the feed tabs use `line`; attendance, points and other hubs use the segmented list with `min-h-10` overrides. | 33 |
| Dialog | `ui/dialog.tsx` | `rounded-3xl p-6 sm:p-7 shadow-xl`, `max-w-lg`, overlay `bg-black/50 blur 2px`, 44 px round close button, title `text-xl font-extrabold`, `DialogIcon` (`size-12 rounded-2xl` soft tile; tones brand, danger), footer stacks on phone, row from `sm`. | 45 |
| Table | `ui/table.tsx` | Bare: container `overflow-x-auto`, `text-sm`, header `h-10 font-medium`, cells `p-2 whitespace-nowrap`, row `border-b hover:bg-muted/50`. No sorting, no card-on-phone variant. Used for reports, audit, health, fee ledgers (fees 20, console 13, attendance 5, school 3). | 47 (+ 13 raw `<table>`) |
| Skeleton | `ui/skeleton.tsx` | pulse block; used for page/Suspense fallbacks and `LoadingRows`. | 108 |
| Toast | `ui/sonner.tsx` | Sonner; toasts must be generic sentences (no child data). | about 122 |
| Icons | `lucide-react` | Line icons, `size-4` to `size-7`; every section has one (sidebar, `SECTION_ICONS`, `ICONS` in `class-tabs.tsx`). Concept 2 on mobile uses Material Symbols Sharp, so the web needs a mapping decision. | 558 |

### 2.2 Composed blocks (feature-agnostic)

| Block | File | What it is / looks now | Files |
|---|---|---|---|
| `PageHeader`, `pageContainerClass` | `school/page-header.tsx` | See section 1. Also used by the console. | 94 / 74 |
| `FormDialog` | `school/form-dialog.tsx` | Modal form: `DialogIcon` + title + description, fields, inline `role="alert"` error box (`bg-destructive/10 rounded-2xl`), footer Cancel (outline) + Save (spinner while pending). `noValidate`, pages validate themselves. | 156 |
| `ConfirmDialog` | `school/confirm-dialog.tsx` | Warning/question icon tile, title, description, destructive or brand confirm button, optional `hideCancel`. | 113 |
| `FormField` | `console/form-field.tsx` | Label + one control + hint + error, wired with `aria-describedby`; error text `text-sm font-medium text-destructive`. Despite the folder it is used everywhere. | 173 |
| `FormCard` | `school/form-card.tsx` | Numbered step of a long form: `rounded-3xl border bg-card p-5 shadow-xs`, round primary number, `text-lg font-extrabold` title, hint. Only the announcement composer (and tests) use it. | 4 |
| `StatTile` + `TILE_TONES` | `school/stat-tile.tsx` | `Card` with a 44 px soft tone chip (grape, sky, sunshine, meadow, coral; light 100 / dark 900 backgrounds), `text-2xl font-extrabold tabular-nums` value, muted label. | 21 |
| `EmptyNotice` | `console/states.tsx` | Dashed `rounded-3xl` box, 56 px soft icon tile, one sentence (`max-w-md`), optional action. `role="status"`. | 213 |
| `ErrorNotice`, `ProblemNotice` | `console/states.tsx`, `console/problem-notice.tsx` | `bg-destructive/10` rounded box with the API's own sentence (+ Retry button / `Retry-After` seconds). `role="alert"`. | 287 / 26 |
| `LoadingRows`, `LoadMore` | `console/states.tsx` | N skeleton rows `h-12 rounded-xl` with an `sr-only` status; "Load more" outline button for keyset lists. | 303 / many |
| `StatusBadge` (several) | `console/status-badge.tsx` and about 8 feature-local copies | Status text in a `Badge` (ONBOARDING secondary, ACTIVE default, SUSPENDED destructive, ARCHIVED outline). | 57 |
| `Avatar` / `StudentAvatar`, `MediaImage` | `school/student-avatar.tsx`, `media/media-image.tsx`, `media/image-uploader.tsx` | Round avatar (48 px in lists) from a media id or a generated config; `MediaImage` = plain `<img>` from a signed URL with a variant (THUMB 256, SMALL 640, MEDIUM viewer only). | 31 / 37 |
| `Brand`, `BrandMark` | `components/brand.tsx` | Purple rounded tile with open book and a small sun, name `font-extrabold`. | header of every shell |
| `NotificationBell`, `UserMenu`, `PreferenceMenu`, `LocaleSwitcher`, `ThemeToggle`, `CalendarToggle` | `components/notifications`, `user-menu.tsx`, `preference-menu.tsx`, ... | Header controls (icon buttons 44 px). | every shell |
| `CodeSlots`, `PasswordInput`, `AuthCardTitle`, `EmergencyLine`, `QrScanner` | `components/auth/*` | Code entry over one real input; sign-in card title (icon tile + `h1`); emergency text line. | 5 / sign-in pages |
| Class look: `ClassBanner`, `ClassCard`, `ClassTabTrigger` | `school/class-banner.tsx`, `class-card.tsx`, `class-tabs.tsx` | Banner and card take the **class's own colour**, text black or white via `readableOn`; decorative circles `bg-current opacity-10`; `rounded-3xl`. | class pages |
| Feed look: `FeedBanner`, `FeedColumns`, `FeedTabs`, `PostCard`, `StoryStrip` | `components/feed/*` | `FeedBanner` = `bg-primary` hero `rounded-2xl` with circles; `FeedColumns` = grid `15rem | 1fr | 20rem` from `xl` (rail drops under the centre at `lg`, stack below); `FeedTabs` = line tabs Feed / Photos / Activities / Achievements. | feed screens |
| Dashboard welcome banner | `app/.../s/[school]/page.tsx` | `bg-primary` `rounded-3xl` hero with circles, text `text-primary-foreground`. | 1 |
| Clickable list row / tile | repeated inline | `flex min-h-16 items-center gap-3 rounded-2xl border bg-card p-3 shadow-xs hover:border-primary/40`, leading avatar/icon, truncating text, trailing chevron (rtl-flipped). Used for students, classes quick actions, console sections. There is **no shared `ListRow` component**: this is the main candidate for extraction. | 141 files contain the card pattern |

Gaps worth a component in the redesign (today copied inline): list row, section header with overline + hairline (Concept 2), notice with tones (info, success, warning, error: today only error is shared; success/warning are inline `bg-success/10`, `bg-warning/15`), data table with phone fallback, segmented/filter bar.

---

## 3. Page types

The 241 pages grouped by what they are (classification by route and purpose; the sum is 241). "Shell" uses the names of section 1.

| # | Page type | Pages (about) | Shell | Building blocks | Representative routes |
|---|---|---|---|---|---|
| T1 | **Dashboard / home / overview** | 7 | workspace, console, family, student, tutor | `PageHeader`, `StatTile` or stat `Card`, quick-action tiles, checklist card, welcome banner, section tiles, `Card` + `Table` (health) | `/s/{school}`, `/platform`, `/family`, `/student-app`, `/platform/health` |
| T2 | **List / table with filters** (index pages; many are hubs with tabs) | 81 (workspace 30, platform 17, family 11, tutoring 14, student/other 9) | workspace (30), console (17), signed-in bar (34) | `PageHeader`, `SelectField` filters + `Input` search, row list (`ul` of clickable cards) or `Table`, `Badge`, `LoadMore`, `EmptyNotice`, `LoadingRows`, `ErrorNotice`, create button + `FormDialog` | `/s/{school}/students`, `/s/{school}/classes` (class cards), `/s/{school}/fees` (FeesShell tabs), `/platform/schools`, `/family/fees` |
| T3 | **Detail page** (one record, often tabbed or sectioned) | 63 (workspace 22, platform 11, family 12, tutoring 10, student/other 8) | same shells as the list | `PageHeader` or `ClassBanner`, back link, `Card` sections, `Badge`/`StatusBadge`, action buttons -> `FormDialog`/`ConfirmDialog`, `Table` for lines, `MediaImage` | `/s/{school}/classes/{classId}` (15 tabs), `/s/{school}/fees/invoices/{invoiceId}`, `/platform/support/{sessionId}`, `/portfolio/items/{schoolId}/{itemId}`, `/tutor-directory/{tutorId}` |
| T4 | **Settings / configuration** | 22 (workspace 11, platform 7, account/other 4) | workspace narrow, console, bar | `pageContainerClass("narrow")`, search + own-only filter, grouped `Card`s with `Switch`/`Input`/`SelectField`, Save/Reset per value, `Badge` "default" | `/s/{school}/settings`, `/s/{school}/features`, `/platform/feature-flags`, `/account` |
| T5 | **Messaging / inbox / notification list** | 18 (messages 12, announcements 2, notifications 2, tutor inquiries 2) | `MessagesShell` or workspace messages frame (`max-w-3xl`) | Section tabs (`MessagesNav`), conversation rows with unread badge, `message-bubble`, composer, dialogs (members, settings), `LoadMore` | `/messages`, `/messages/{id}`, `/s/{school}/messages`, `/announcements` |
| T6 | **Report / analytics / export** | 9 | workspace, console | Summary `StatTile` row, filter bar, `Table`, export buttons, jobs list | `/s/{school}/fees/reports`, `/platform/audit-log`, `/platform/release-gates`, `/platform/reconciliation` |
| T7 | **Form: create / edit / multi-step** (full pages) | 8 | workspace narrow, bar | `FormCard` steps (composer), `FormField`s, summary + confirm steps (announcement preview then publish), file upload | `/s/{school}/announcements/new`, `/s/{school}/import/new`, `/platform/schools/new`, `/tutoring/book/{tutorId}/{serviceId}` |
| T8 | **Calendar / timetable** | 7 | `CalendarShell` (`max-w-6xl`), workspace | Month/week/day grid, agenda list, event dialog, scope + recurrence fields, Gregorian/Ethiopian toggle, time-zone note | `/calendar`, `/s/{school}/calendar`, `/s/{school}/timetable`, `/timetable` |
| T9 | **Feed** | 4 (+ feed tabs inside the class page, the family home and the student home) | workspace, `LinkedShell` | `FeedBanner`, `FeedColumns`, `FeedTabs`, `PostCard`, `StoryStrip`, composer, gate notice, approvals queue | `/s/{school}/feed`, `/s/{school}/feed/approvals`, `/feed/posts/{schoolId}/{postId}` |
| T10 | **Print sheet** (login codes, parent codes, cards) | 5 | none (chrome hidden by `print:`) | `print-sheet.tsx`, `QrCode`, card grids | `/s/{school}/id-cards/print`, `.../login-codes/print` |
| T11 | **Full-screen code display** (rotating QR) | 2 | workspace | Large QR black on white, countdown, live list | `/s/{school}/classes/{classId}/attendance-code` |
| T12 | **Runner** (quiz attempt, exam sitting, online lesson room) | 3 | student bar, tutoring | Question card, timer, progress, full-width column | `/quizzes/{schoolId}/{quizId}/attempts/{attemptId}`, `/tutoring/classroom/{bookingId}` |
| T13 | **Sign-in, code and invitation forms** | 5 | auth stage | Card `max-w-md`, `AuthCardTitle`, `CodeSlots`, phone field with country, password step, QR scan, countdown/resend | `/sign-in`, `/student-code`, `/invite/{token}`, `/connect`, `/verify/{token}` |
| T14 | **Public marketing** | 2 | marketing | Hero + role picker + product mock-ups, trust strip, features, audience, safety band, CTA band, footer; `/status` = a small `Card` list | `/`, `/status` |
| T15 | **Utility and state pages** | 5 (+ not-found, error) | bar | `EmptyNotice`, redirect (`/children` redirects to `/family`), payment return, school picker | `/no-access`, `/schools`, `/payments/return`, `[...rest]` |

Check: 7 + 81 + 63 + 22 + 18 + 9 + 8 + 7 + 4 + 5 + 2 + 3 + 5 + 2 + 5 = 241.

Notes on the table: by area the 241 are workspace 92, platform 44, family 25, tutors 30 (15 in `/tutor`, `/tutor-directory`, `/tutor-inquiries` + 15 in `/tutoring`), public 8 (marketing 2, auth and invite 5, the 404 catch-all), student pages about 21 and other signed-in pages about 21 (account 3, messages 6, announcements 2, calendar 2, feed deep links 2, notifications, safety, school picker, no-access, payment return, the `/children` redirect). Every list or detail page follows the same skeleton (header, filter row, list, load more, empty/error/loading), which is why a handful of frames cover most pages.

**States every type needs** (all already in the code, none designed beyond Concept 1): loading (`LoadingRows` / `Skeleton`), empty (`EmptyNotice` with next action), error with retry (`ErrorNotice`), the API's problem sentence (`ProblemNotice`, 429 with wait), "not switched on" (feature off: fees, timetable, library, grading, ID cards, billing), "no access" (`RequirePermission`), consent-gate notice (`GateNotice` in feed and portfolio), a 404 shown as "nothing here" (safeguarding, support, moderation).

---

## 4. Example pages to design (30)

Each frame: **light and dark**, 1440 px wide, plus a 390 px phone frame for the shell of that area (once per shell, not per page). Copy comes from `packages/i18n/messages/en.json` (23,123 lines; the namespace is the first key to read). "Who" is who sees the page (API decides; the menu only hides).

### Public and sign-in (shells: marketing, auth stage)

| # | Route | Who | Shows | States / extras | Copy namespace |
|---|---|---|---|---|---|
| 1 | `/` landing | anyone | Hero (headline, role picker, floating product mock-ups: story card, event card, points bubble, message bubbles), trust strip, features, audience by role, safety band, CTA band, footer | Nav anchors, both languages, both themes; rules: mock-ups only, no photos, no claims | `marketing`, `app`, `nav` |
| 2 | `/sign-in` | anyone | Auth stage; phone step (country picker, phone) -> code step (`CodeSlots`, countdown, resend) -> optional password step; "other ways" link to student code | Wrong code, rate limited (`Retry-After`), emergency line | `auth` |
| 3 | `/student-code` | a child with a class code or QR | Code input / camera scan on `AuthStage` | Camera permission asked on button, wrong/expired code (one generic sentence) | `auth` (`studentCode`) |
| 4 | `/invite/{token}` | an invited parent | Contact step (phone or e-mail) -> code step -> name and language -> done / open the app | Expired link, not found, already signed in, rate limited | `invite` |

### School workspace (shell: workspace sidebar; frame `pageContainerClass`)

| # | Route | Who | Shows | States / extras | Copy namespace |
|---|---|---|---|---|---|
| 5 | `/s/{school}` dashboard | school admins (counts + checklist), teachers (My classes) | Welcome banner, three stat cards (students, teachers, classes), quick actions (permission-gated), setup checklist with progress bar, or "setup complete" | Loading skeleton, error, teacher-only view with class cards | `dashboard`, `school.dashboard` |
| 6 | `/s/{school}/students` | admins, teachers (own) | Search, three filters (class, grade, status), two-column list of person rows (avatar, name, number, class badges, status), Load more, "Add student" | Empty and empty-filtered, error, add-student `FormDialog` | `school.students` |
| 7 | `/s/{school}/classes` | admins; teachers ("mine" switch) | Search, filters (year, grade, status), "mine" `Switch`, grid of `ClassCard` (class colour band, teachers, counts), create | Empty, archived card (dimmed), colour contrast with any class colour | `school.classes` |
| 8 | `/s/{school}/classes/{classId}` | teachers and admins of the class | `ClassBanner` (class colour, icon, name, grade, year, counts) + 15 line tabs (Points, Toolkit, Attendance, Absences, Feed, Portfolio, Assignments, Curriculum, Grades, Roster, Teachers, Groups, Codes, Consent, Settings); draw Points (student tiles with point bubbles) and Roster | Tab row scrolling on a phone, archived note, tabs hidden by permission/feature | `school.classDetail`, `school.points`, `school.roster` |
| 9 | `/s/{school}/attendance` | attendance readers/managers, teachers (own classes) | Page header + segmented tabs Today / Reports / Per period / Staff / Cards; today dashboard per class and roll call; reports; staff tab (never for teachers); cards tab with warning dot | Roll not taken, offline-style conflicts are on the class tab, "not enabled", cards alert | `school.attendance`, `school.attendanceQr` |
| 10 | `/s/{school}/points` | points readers/managers | Tabs Report / Skills / Badges; report with school-wide totals (school and home never summed); skill and badge managers with icon pickers | Empty skills, leaderboard off | `school.points`, `school.badges` |
| 11 | `/s/{school}/announcements/new` | announcement managers, class leads (own classes) | Long form of four numbered `FormCard`s (type, content with language tabs and translations, audience, channels / acknowledge / schedule), counter, draft -> preview count -> confirm -> publish/schedule | Plain-text rule, field errors, "needs confirmation", 429, leave-warning | `school.announcements`, `school.announcements.composer` |
| 12 | `/s/{school}/settings` | `school.settings.manage` | Search + "own only" filter, sections per module (points, attendance, feed, ...), each setting with default badge, Save only when changed, Reset only when the school set it; links to numbers, leads | No matches, saved toast, invalid value | `school.settings` |
| 13 | `/s/{school}/fees` and `/fees/reports` (+ invoice detail) | fee readers, managers, report holders | `FeesShell` header + tab row; invoices list with filters; reports (arrears, collections, cash book, register) with `StatTile` row + `Table`; invoice detail with lines, discounts, installments, payments | "Fees not switched on", credit-waiting count badge, cancel invoice `ConfirmDialog` | `school.fees` (`reports`, `invoice`) |

### Calendar, messages, feed, portfolio (cross-area)

| # | Route | Who | Shows | States / extras | Copy namespace |
|---|---|---|---|---|---|
| 14 | `/calendar` (and `/s/{school}/calendar`) | every signed-in person | Toolbar (today, previous/next, month/week/day, Gregorian/Ethiopian), month grid with items placed in their own zone, agenda list, filters (school, child), event dialog (scope, recurrence, RSVP, parent meetings) | Empty range, truncated, offline-like load failure, zone differs note | `family.calendar`, `school.calendar` |
| 15 | `/messages` and `/messages/{id}` (workspace: `/s/{school}/messages`) | staff, guardians, students (no directory) | Section tabs (Inbox, Groups, Scheduled, Blocked), conversation rows with unread badge; thread with bubbles, read-only observer notice, composer, members dialog | Closed/observer (no composer), student view, "not allowed" generic, unsent-message warning | `school.messaging` |
| 16 | `/s/{school}/feed` (also the family home and student home feeds) | staff; guardians; students | `FeedBanner`, tabs Feed / Photos / Activities / Achievements, story strip, post cards with media grid, right rail from `xl`, composer | Consent gate notice, media withheld, pending approvals, no posts | `school.feed` (`redesign`, `schoolPage`) |
| 17 | `/portfolio/items/{schoolId}/{itemId}` (list: `/portfolio`, gallery: `/s/{school}/portfolio`) | the student, reviewers, guardians (own child) | Item card with media viewer (MEDIUM), status and audience badges, reflection, feedback, history panel, comments, review dialog (narrow audience) | Media withheld, consent gate, pending review, archived | `school.portfolio` |

### Guardian and student (shells: signed-in bar with family or student pills)

| # | Route | Who | Shows | States / extras | Copy namespace |
|---|---|---|---|---|---|
| 18 | `/family` | guardian (or account with no role yet) | Title, consent-needed banner, **family feed in three columns** (children list, feed, rail), child cards (classes, teachers, points link), waiting requests, connect-code card | Empty (no child yet), pending links, error | `family` |
| 19 | `/family/children/{studentId}` | guardian | One child: classes, teachers, school/home points, attendance and absence reports, portfolio link, permissions | Custody-restricted link (not shown), academics not allowed | `family` (`points`, `attendance`, `absence`) |
| 20 | `/family/fees` and `/family/fees/invoices/{invoiceId}` | guardian with invoices | Open total, invoices per child, next due, pay (mobile money / card methods from the API), receipts, credit | Nothing open, past due, payment return result | `family.fees` |
| 21 | `/student-app` | student | Greeting banner + class feed, student pills | No school yet, messaging pill hidden | `family.points` (`studentHello`) |
| 22 | `/points` | student | Tabs School / Home / Badges / Attendance, totals, timeline | No points, home vs school separate, undo shown | `family.points` |
| 23 | `/quizzes/{schoolId}/{quizId}/attempts/{attemptId}` | student | Full-width runner: question, options, progress, timer, submit | Time up, offline/retry, review after | `school.quizzes` |
| 24 | `/account` | any signed-in person | Profile and sign-in settings cards (name, phone, e-mail, password link, notification preferences link, data saver, language/calendar/theme) | Saved, errors, `mustChangePassword` step | `account` |

### Tutoring (shell: signed-in bar, `max-w-6xl`)

| # | Route | Who | Shows | States / extras | Copy namespace |
|---|---|---|---|---|---|
| 25 | `/tutor-directory` | guardians, adults allowed by capabilities | Search filters (area picker, mode, age, rate, ordering), chips, tutor cards (photo, verified, rate, main place), results count | Directory not open to this person, no results, "ordering" note | `tutorDirectory` |
| 26 | `/tutor-directory/{tutorId}` | same | Tutor profile (photo, bio, years, services, reviews, verification), booking bar | Not verified, service list, home-lesson address is hidden until revealed | `tutorDirectory` (`profile`), `tutorServices`, `reviews` |

### Platform console (shell: console sidebar)

| # | Route | Who | Shows | States / extras | Copy namespace |
|---|---|---|---|---|---|
| 27 | `/platform` | any console permission holder | Header + grid of section tiles (icon in a tone, name, one line) limited to the person's permissions | Few permissions (fewer tiles) | `platform`, `console.nav`, `console.overview` |
| 28 | `/platform/users` | `platform.users.search` | One exact criterion (phone / e-mail / id), masked result card, lock history, lock dialog (reason + note), "Open support view" dialog | No match, 429, locked account, nothing stored in the URL | `console.users` |
| 29 | `/platform/support/{sessionId}` | `platform.support.view` | Time-boxed read-only account view with countdown to `expiresAt`, allow-listed sections as tables/cards, "ended or not yours" | Countdown reaching zero, ended | `console.support` |
| 30 | `/platform/audit-log` and `/platform/health` | `audit.read`; `platform.health.read` | Audit: filter form (UTC/zone-aware dates, ids, codes), table, collapsed JSON, load more. Health: three readiness cards + publications and jobs tables, 60 s refresh | Empty audit, error, "needs attention" vs "all clear" | `console.audit`, `console.health` |

Drawn once, not per page: the **empty / loading / error / "not switched on" / no-access / 404** frames (section 3 note); the **dialog set** (`FormDialog` with an error, `ConfirmDialog` destructive and neutral, the issued-code dialog); the **three navigation shells at 390 px**.

Not drawn but follow a type: timetable editor (T8), import wizard (T7), safeguarding and moderation queues (T2/T3, same frame as lists and detail, with the "nothing here" 404), fee ledgers (T2), tutor-side pages (T2/T3), platform lists (T2), print sheets (T10).

---

## 5. Design tokens today

**Source of truth** `packages/design-tokens/src/tokens.ts` (TypeScript, no imports; also executed directly by Node type stripping). It holds:

- `palette`: scales 50-900 for `meadow` (green), `sunshine` (amber), `grape` (purple), `coral`, `sky`, `slate` (50-950) and `white`.
- `colors.light` / `colors.dark`: 24 semantic roles named as shadcn does (background, foreground, card, popover, primary, secondary, muted, accent, destructive, success, warning, info, border, input, ring + foregrounds) plus `pointsPositive`, `pointsNeedsWork`.
- `radii` (sm 8, md 12, lg 16, xl 20, 2xl 28, full), `spacing` (4-pt scale), `minTouchTarget` 44, `typography` (Nunito + Noto Sans Ethiopic, size scale xs 12 to 4xl 36, weights up to 800), `shadows` (card, raised).

**How it reaches the web.** `scripts/build-css.ts` (`npm run codegen`, checked in CI by `codegen:check`) writes `packages/design-tokens/generated/theme.css`: an `@theme { --color-<palette>-<step>, --radius-*, --font-*, --text-*, --shadow-* }` block, `:root { --background ... }` for light, `.dark { ... }` for dark, and `@theme inline { --color-primary: var(--primary) ... }` so Tailwind classes (`bg-primary`, `text-muted-foreground`, `border-border`, `bg-points-positive`) follow the variables. `apps/web/app/globals.css` imports Tailwind, `tw-animate-css`, then `@school/design-tokens/theme.css`, declares `@custom-variant dark (&:is(.dark *))`, sets `--radius: 0.75rem` for shadcn and **overrides** `--radius-sm/md/lg/xl` as `radius-4/-2/0/+4` px (so effectively sm 8, md 10, lg 12, xl 16; 2xl stays 28 from the tokens; `rounded-3xl` is Tailwind's 24; check in the browser before relying on these numbers), and sets `--font-sans` from the `next/font` variables (`--font-nunito`, `--font-ethiopic`, plus Ethiopic system fallbacks). The generated folder is committed and never edited by hand. Mobile imports the same module directly (`apps/mobile/src/lib/theme/*`, `typography.ts`, `tab-bar-style.ts`, `contrast.test.ts`).

**Light and dark.** Light: page `slate-50`, cards white, text `slate-900`, primary `grape-600` (#7C3AED) with white text, accent (soft brand) `grape-100`/`grape-800`, secondary amber `sunshine-300`, destructive `coral-700`, field border `slate-500`. Dark: page `slate-950`, cards `slate-900`, text `slate-50`, primary `grape-400` with `slate-950` text, accent `grape-900`/`grape-100`, borders `slate-800`. Mechanics: `lib/theme.ts` holds `THEME_STORAGE_KEY = "school.theme"` and `THEME_INIT_SCRIPT`, an inline script in `<head>` (allowed by hash in the CSP, so its text must not change without updating `lib/server/csp.ts` inputs) that toggles the `dark` class on `<html>` before first paint from `light | dark | system`; `components/theme-provider.tsx` keeps it in sync; the toggle is in `theme-toggle.tsx` / `PreferenceMenu`. Only about 21 files carry `dark:` utilities (the primitives and `TILE_TONES`); everything else relies on the variables.

**Typography on the web.** `app/[locale]/layout.tsx` loads `Nunito` (latin, preloaded) and `Noto_Sans_Ethiopic` (not preloaded; `unicode-range` pulls it in for Amharic, with Nyala/Kefa/Abyssinica as stand-ins). Headings are plain weights on `text-2xl font-bold` (page title), `text-3xl/4xl font-extrabold` (banners), `text-lg font-extrabold` (section titles). No Schibsted Grotesk or Inter anywhere in code.

**Contrast test** `packages/design-tokens/src/contrast.test.ts` (uses `contrast.ts`: `contrastRatio`, `blend`): for light and dark it requires 4.5:1 for 20 text pairs (foreground/background, card, popover, muted-foreground on background/card/muted, primary-foreground on primary, accent, destructive and so on, plus primary/destructive/success/warning/info as text on background and card), AA on tinted surfaces (`primary` at 5 % and 10 %, `destructive`, `success`, `info` at 10 %, `warning` at 10/15/20 % as a 3:1 graphic) with `foreground` and `muted-foreground` text on each tint, 3:1 for `input` border, `ring`, `primary` and `destructive` fills on background and card, dark text on the points bubbles, and focus ring on background, card and muted. Mobile has its own pair checks (`apps/mobile/src/lib/theme/contrast.test.ts`, `lib/a11y/contrast.test.ts`, with known-debt pairs asserted to still fail). **A token change therefore goes in `tokens.ts` only**, then `npm run codegen`, then fix whatever those tests report on both web and mobile in the same change.

### Gap from Concept 2 (what a token plan must decide)

| Concept 2 on mobile | Web today | Where it changes |
|---|---|---|
| Violet `#6C4BFF` solid, white text 5.1:1; graphite surfaces `#0B0C10` / `#14161C` / `#1C1F27`; amber only for student highlights; status tones with soft fills | `grape-600` `#7C3AED`, slate surfaces, amber `secondary` button variant, soft `accent` tint for active nav | `tokens.ts` palette/colors; `secondary` role; nav active style |
| Schibsted Grotesk Bold headings, Inter UI text (Amharic: Noto Sans Ethiopic) | Nunito + Noto Sans Ethiopic | `typography.fontFamily`, `layout.tsx` `next/font`; **payload budget** `apps/web/payload-budget.json` and the low-data rule (two Latin fonts cost bytes; keep Ethiopic unpreloaded) |
| Controls 56 px, radius 6; cards radius 8; flat with hairline borders (no shadows) | Controls `h-11` (44 px: 623 uses of `h-11`), `rounded-xl` (494) and `rounded-2xl` (648) and `rounded-3xl` (84); `shadow-xs/sm/md/lg/xl` about 96 uses | `radii`, `button.tsx`, `input.tsx`, `select.tsx`, `card.tsx`, `dialog.tsx`, `badge.tsx`; many inline classes (`rounded-2xl border bg-card p-3 shadow-xs`) must follow through a shared row/tile component |
| 1.5 px input border at 3.6:1, 2 px focus/error | 1 px `input`, 3 px ring `ring-ring/50` | `input` token and the focus-ring rule (contrast test requires 3:1) |
| Wide layouts | Columns `max-w-3xl` to `7xl`, workspace `max-w-6xl` / `4xl` | Section 1 widths; decide one width scale |
| Section overline + hairline rule, grouped lists with inset dividers | `h2 text-lg font-semibold` headings, separate cards | new `SectionHeader`, `ListRow` |
| Material Symbols Sharp, 24 px | lucide line icons | icon set decision (558 files import lucide) |
| 56 px controls, 44 px minimum target | `minTouchTarget` 44 (`@school/design-tokens`) and CLAUDE.md rule "44 px for primary actions, 24 px minimum for standalone links" | keep 44 as the floor |
| Dark first (Light, Amharic, 200 % not drawn) | Light default, system-follow dark | The web needs Light drawn as well |

---

## 6. Constraints from `CLAUDE.md` the design must respect

Visual and structural rules (the code-side ones, such as CSP, BFF and cookies, are out of scope here):

1. **Brand colour is purple** (decision D43). Change it only in `packages/design-tokens/src/tokens.ts`, never per component. Colours come only from theme tokens and palette; the points bubble uses `bg-points-positive` / `bg-points-needs-work` with dark text (never the brand colour, never red). A class's own colour (banner, card) is school data: text black or white by `readableOn` (highest contrast), decoration `aria-hidden`.
2. **No country literals** (D42): no Ethiopia, birr, +251, Amharic-only lists in code or in drawn sample data; calendar systems, zones, languages, phone rules, policy and safety text come from the API. Sample data in frames must be neutral. Content languages are the school's `country.languageCodes`.
3. **Landing page rules:** public and static; all copy from `marketing.*`; illustrations are mock-ups built from theme colours and icons, **no photographs, no real or realistic children, no mascot, nothing copied from ClassDojo**, each `aria-hidden`; **no statistic or customer claim**, every line describes a built feature; one `h1`, labelled sections, working anchors; check both languages and both themes at **390 and 1440 px**.
4. **Targets and accessibility (WCAG 2.2 AA):** icon-only controls need a name; every field a label (`FormField`); standalone links/buttons at least 24 px, **primary actions 44 px**; tab/pill/nav targets 44 px; text 4.5:1, controls and focus ring 3:1 in light and dark (contrast tests); nothing animates outside `prefers-reduced-motion` (use `motion-safe:`); loading and empty states are `role="status"`; errors beside the field with `role="alert"`.
5. **Page frame:** every school-admin page sits in `pageContainerClass("wide" | "narrow")` (wide for lists, tables, overviews; narrow for forms and settings), **left-aligned, never `mx-auto`**, and opens with `<PageHeader icon>` using the sidebar icon of the section. Console sections need an entry in `SECTIONS`, `SECTION_ICONS`, `SECTION_TONES`. Quick actions and tiles show only with their permission.
6. **Navigation look:** active item = soft brand tint (`bg-accent text-accent-foreground`) with a primary icon; keep every target at least 44 px; pills stay on one row that scrolls on a phone; theme tokens only. Language, calendar and theme live in the account menu, not the bar (public pages keep them in the bar).
7. **Dialogs and forms:** modal forms are `FormDialog` (pass an `icon`), confirmations `ConfirmDialog`; never restyle a dialog per screen; controls share one shape; every close/cancel label from the catalog; a dialog's decoration is `aria-hidden`; field error beside the field.
8. **Lists and states:** an empty list is `EmptyNotice` with `icon` and an `action` saying what to do next; a row of key numbers is `StatTile`s; a long form is numbered `FormCard`s; show the API's localized `problem.detail`, 429 with `Retry-After`; do not invent explanations.
9. **Privacy shown in the design:** no child names, notes, codes, tokens or search terms in anything that looks like a URL, title, toast or breadcrumb; titles of private pages are static sentences; login codes and QR secrets appear only in dialogs or print sheets drawn as one-time; photos only through `MediaImage` variants (THUMB/SMALL in lists, MEDIUM only in a viewer); a withheld photo has its own state; HOME and school points are never summed.
10. **Student-facing and safeguarding:** student messaging and contributions are off until a school asks (design the "hidden" state of the pill, not a disabled button); a student never gets a people picker; moderation and safeguarding show a plain 404 "nothing here" to people without the right, and list/detail text is plain, with no links or markup.
11. **Languages and RTL-safe layout:** English and Amharic catalogs with identical keys (Amharic needs taller lines, Noto Sans Ethiopic); use logical properties (`ms-`/`ps-`/`start-`/`end-`, `rtl:` chevron flips are in place); keep `family.*` messages plural-free (shared with the phone).
12. **Low data:** list thumbnails stay THUMB, no heavy fonts in the first load beyond the Latin set, no animation that needs assets; sound is synthesized, not files.
13. **Signed-in shell structure** stays: bar with brand, person's navigation in `nav`, bell, profile chip; a page serving several kinds of people uses `AppHeader`; the workspace and console keep sidebar + top bar; print pages hide chrome.

---

## 7. Suggested order of work

1. Decide the web tokens together with mobile (section 5 table) in `tokens.ts`; run `npm run codegen` and the contrast tests; add Schibsted Grotesk and Inter to `layout.tsx` and check `npm run sizes -w school-web`.
2. Draw in Figma: foundations (variables Light + Dark), then the shared blocks of section 2 (Button, Input/Select, Card, Badge, Tabs line + segmented, Dialog, Table, `PageHeader`, `FormField`, `EmptyNotice`, `ErrorNotice`, nav pill rows, list row, section header, stat tile, tone notice).
3. Draw the six shells (marketing, auth stage, signed-in bar with family and student pills, workspace, console, at 1440 and 390 px).
4. Draw the 30 examples of section 4 in Light and Dark.
5. Implement tokens + `components/ui` + the shared composed blocks first (every page follows), then the shells, then the examples; run `npm run lint typecheck test`, the contrast tests and `npm run build -w school-web`.
