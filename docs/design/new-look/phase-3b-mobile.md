# New look, phase 3b (mobile, part 1): sign-in, homes, classroom, attendance

Branch `design/new-look-screens-mobile`, stacked on phase 3a (`phase-3a.md`). Source of the design: Figma file `EsQasbTw6sp22toDsPTgC2` (sections AUTH-01..09, HOME-T1/G1/S1/X1, CLASS-01..13, ATT-01..04; dark frames were compared) and `docs/design/mobile/concept-2.md`. Only `apps/mobile` (and one sentence of `CLAUDE.md`) changed. Behaviour, offline/outbox rules, privacy rules, i18n keys and tests are untouched: this is layout and hierarchy. No new copy was written and no catalog key was added or removed.

## New shared pieces (`components/ui`)

| Piece | What it is |
|---|---|
| `SectionLabel` | Uppercase overline followed by a hairline rule (the design's section header). |
| `ListGroup` + `ListRow` | One framed surface (card fill, hairline, radius 8) with inset dividers between rows; a row is an icon tile (40, `primarySoft`, brand icon), a title, a hint and a chevron. Each row draws the divider above itself and the group clips the first one, so a row that renders nothing (a link not offered to this person) leaves no gap; when no row shows anything the frame and its `label` are not drawn (measured with `onLayout`). |
| `ChoiceChip` | 40 pt chip (44 pt by `hitSlop`), raised fill, 1.5 px border; chosen: `primarySoft`, 2 px primary border, check, brand text. Used for slots, statuses, minutes, durations, the toolkit mode and presets. |
| `EntryCard` / `EntryDoors` (`components/grading/entry-card.tsx`) | The entry of a home screen is now a one-row group in its own frame; inside `EntryDoors` it is a two-column door tile; `highlight` is the amber card ("Scan the class code", `colors.highlight`). |
| `ClassCard` `layout="tile"` / `"row"` + `ClassGrid` | Class tiles in two columns (badge, chevron, name, lines, an optional `tag`), or a row of a `ListGroup` (student home). |

`EmptyState` (phase 2) is now left-aligned at the top of the space with a **neutral** tile (`raised`, muted icon) as in every design frame; it was centred in the middle with a brand tile. This changes all ~130 uses at once (see "Differences").

## Per screen

### AUTH-01 Sign in (`(auth)/sign-in`)
No coloured hero: a brand row (soft tile with the app icon and `app.name`), Title 1, callout subtitle (`AuthHero`, now without panel or icon prop). The phone field, country picker, request error (`ProblemBanner`) and Send code sit on the page (no card). "Got a code from school?" is a `SectionLabel` over a `ListGroup` of three `ListRow`s (student, parent code, password); the three kept their accessibility labels. The session-ended message is an info `Notice` with a "Done" action. `SignInSafetyLine` is a card with a shield icon, title and text. Footer links are left-aligned.
Differences: the design's "Service status" / "Language and appearance" labels are the existing `marketing.statusLink` / `mobile.signIn.settingsLink` strings (same words).

### AUTH-02 Enter your code (`(auth)/verify`)
Header is back only; `ScreenBand` title, an icon tile with the "we sent a code" sentence, `CodeSlots`, a clock line with the countdown, Sign in (primary), "Send a new code (in N s)" as a secondary button, "Use a different number" as a hugging link. Refusals are `Notice`s under the boxes (`CodeSlots.error` renders a `Notice`; new `errorTone`: a rate limit is `warning` and leaves the boxes neutral, a wrong or expired code is `danger` and turns them red). "We've sent a new code" is a success `Notice` above the boxes; an expired code is shown as the danger notice (it was a caption).

### AUTH-03 Password sign-in, AUTH-06 Parent code, AUTH-04 Student sign-in
Plain page titles and fields on the page, notices for session-ended, wrong details (danger) and rate limit (warning), "Sign in with a code instead" as a secondary button with the "forgot" help line above it (question icon). The student screen lost the yellow hero; camera frame corners are 4 px with the status colours, the permission/denied/unavailable states are one card with a camera or camera-off icon, "Or type your code" is a `SectionLabel`, the typed field is left-aligned (it was centred).
Differences: the design's Show/Hide password link has an eye icon, the code has none (the button keeps its text only).

### AUTH-05 Invitation (`components/family/invite-flow`)
Preview is a card: school initials tile, "Connect with {child}" (Title 2), the body and the relationship as a `Tag`. Failures are danger `Notices`, "already signed in" an info `Notice`, "new code sent" a success `Notice`; the invitation that cannot be used is an icon card plus a Done button.
Differences: the design's "INVITATION" overline has no catalog key, so it is not drawn. The loading state stays a text line (no spinner added).

### AUTH-07 Choose your own password (`account/password-required`)
Page title and the form on the page, sign out as a hugging ghost button. The design's sign-out icon is not drawn.

### AUTH-08 Restore offline, AUTH-09 No app role
Offline: left-aligned warning tile, Title 1, body, Try again (primary) and Sign out (secondary). No app role: `ScreenBand` title and body, a "signed in as" card with an initials tile, a `ListGroup` (staff attendance row, Settings row), a destructive Sign out button.
Differences: the design splits "SIGNED IN AS" (overline) from the name; the catalog string is one sentence (`mobile.noAppRole.signedInAs`), so it is shown whole.

### HOME-T1 Classes (teacher)
`TabHeader`, `OfflineNote` first (now a warning `Notice`: "Offline" with "Saved copy. 2 hours ago"), the push prompt (a brand-tinted card: icon tile, title, text, Allow notifications and Not now side by side), "My lessons" row, **Today's lessons** (section label, hint, list with time column, 3 px status bar and a `Tag` pill: success "Roll taken", warning "Take attendance", info "You are covering"), lesson plans and tutoring rows, **Classes** as a two-column grid of `ClassCard` tiles (archived as a neutral `Tag`), school news and "My announcements" as rows, and a **Staff attendance** group (staff attendance row, scan/show staff code, scan staff cards; label and frame only when a row shows).
Differences: lesson plans and tutoring services are two frames, not one (each entry decides on its own whether it shows); the school-news group has no section label (the existing feed row and the announcements row are both rows of one group); the school name is on the feed row only when several schools exist, as before.

### HOME-G1 My children (guardian)
Warning `Notice` for the open consent decision (the whole notice is the button, action word in the warning colour), fee card (icon tile, rows with name left and amount right, overdue in red, Pay now), child cards (avatar, name in Title 2, school row with icon, class `Tag`s, teachers, consent as a success `Tag`, "See points" as a secondary button at the bottom), pending card with a warning border and `Tag`, tutor entries as rows, "Have a parent code?" secondary (primary when there are no children).
Differences: the design's chevron at the top right of a child card is not drawn (the card is not itself a link; points open through the button).

### HOME-S1 Student home
Amber "Scan the class code" card (`EntryCard highlight`), two-column doors for calendar, portfolio, library, my work, quizzes, exams, results, progress (`EntryDoors`), "My lessons" row, **My classes** as a group of class rows. The point summary and greeting are unchanged (the design's header already matched `TabHeader`).

### HOME-X1 Profile
Header with the avatar and name, **School(s)** group of rows, library/report-card rows, a Settings row and a destructive Sign out. Before the profile loads: the role title, the help line and a Settings row.
Differences: the role is shown as the subtitle text, not as a `Tag` (`TabHeader` takes a string).

### CLASS-01 Class home
`ClassBanner` is a card: the class colour is the 4 px start edge and the badge (56), the name in Title 2, grade and year, then the student and teacher lines. `ActionTiles` are flat doors on the card surface with one soft brand tile (the per-tile tones are ignored, `tone` kept in the type). QR, announcement and portfolio actions are one `ListGroup`; "waiting to send" is a warning `Tag`; "Attendance to check" a destructive button; Add students / Add a new student side by side (secondary); **Students** label, offline note, roster grid (two initials now), print hint card, archived and not-found notices.
Differences: CLAUDE.md said the banner takes the class colour with `readableOn` text: the design puts the colour on the edge and the badge only, so the text is the page's own; the rule line was changed to say so.

### CLASS-02 Take attendance
Back-only header with `ScreenBand` (Attendance / class name), date switcher with raised bordered arrows and `ChoiceChip` slots, status line as `Tag`s (Everything is sent / Offline / N waiting), class code and scan rows in a group, counts as tone `Tag`s, the roll as **one grouped list** (avatar 40, name, hint, status icon and word, "..." button) with a 4 px amber start bar for queued marks, lock/stale/synthetic as `Notice`s, a sticky bar for "Mark all present (n)", student sheet with `ChoiceChip` statuses and minutes.
Differences: the design's "Mark everyone present?" dialog is still the native `Alert` (the design draws an iOS-style alert, which it is); LEFT_EARLY has a `primary` tag (the design shows no such count).

### CLASS-03 Attendance to check, CLASS-04 Absence reports
Cards with a 1.5 px status border and a thicker start edge (amber: choose, red: refused), inner raised rows for each clash, Keep theirs / Use mine and Keep all / Use all as medium buttons in a row, Open the roll / Dismiss side by side. Absence cards: name and status `Tag`, dates, reason `Tag`, the note, amber edge while waiting; decline sheet unchanged.

### CLASS-05 Award points
Title row with the mute and timer buttons (48 pt, raised, bordered), Whole class (primary, radius 6) and Select, the wall without the brand wash and with rounded-square avatars and a green/warm bubble with dark text, selecting ring in primary, a sticky bar for "Award selected (n)" and Cancel, the undo bar as a card with a raised Undo button, failed awards as danger `Notice`s with Done. The award sheet: points as `ChoiceChip`s, **Skills** / **Needs work** labels, flat tiles with the name left and the points right (green, or the warning colour for needs-work, never red).
Differences: the skill's icon is no longer on the tile (the design has none; `CategoryIcon` stays for the home award sheet); the "Offline, award dropped" frame is the existing `FailureBanners`.

### CLASS-06 Classroom toolkit
Title, the four-way `SegmentedControl` (phase 2), timer: mode and preset `ChoiceChip`s, a 56 pt clock on a bordered card, Pause / Reset / +1 min on one row, Big clock secondary; picker: smaller avatar, Pick another and Start over; groups: Fewer/More bordered steppers (56, radius 6), Make groups primary, save as primary plus a success notice; routines: a grouped list, a progress bar, square checkboxes.
Differences: group cards still show small avatars with first names (the design lists names as text).

### CLASS-07 Class code, CLASS-08 Scan student cards, ATT-03 Staff code, ATT-04 Scan staff cards
Page titles; setup is a card plus `ChoiceChip` groups that wrap (they scrolled sideways); failures are `Notice`s; the shown screen has Title 2, the QR (radius 8, black on white as before), the countdown bar, notices from the shared `Notice` (running low, offline, clock off), **Checked in: n** as a section label over one framed list with Late `Tag`s, destructive Close. Scanner: Offline `Tag`, chips, camera with a 4 px frame and radius 8, permission card with a camera icon, result rows as soft tone rows with a 4 px bar (`ResultBanner`: success/late/info/warning/error fills), tally text, a section label.
Differences: the design pins "Close the code" at the bottom of the screen; it follows the content here (a sticky bar would need the scroll layout of the screen to change).

### CLASS-09 Add students, CLASS-10 New student, CLASS-11 Student, CLASS-12 Login code, CLASS-13 Move
Add students: title, search, "Selected: n" with Select all, rows with a primary border and soft fill when chosen, a bar at the bottom with the submit button, an empty state with the New student button. New student: title with the intro as subtitle. Student: 72 pt avatar, name, class, a bordered table (label column, value) and the private note under it, buttons as before. Login code: confirm card, a Title 2 name, the QR, the code at 32 pt, an amber "shown only once" `Notice`. Move: title and intro, `ClassGrid` of tiles, a not-found empty state.
Differences: the design's "Student not found" page keeps the native header title ("Student"); here the header shows the first name when known.

### ATT-01 Staff attendance, ATT-02 Check in
Staff roll: title and school name, date switcher, read-only `Notice`, saved message as a success `Notice`, a group of rows (status icon, name, job title, status word and minutes, chevron), the staff sheet with `ChoiceChip`s. Check in: title and subtitle, camera, result row, Done.

## What the code has that the design does not, and the reverse

- The design shows no per-tile tone, no list of group members with avatars, no lesson-plan/tutoring joined frame: the code's behaviour is kept and the look follows the design where it can.
- The mark-all dialog, the remove/close confirmations and the move confirmation are native `Alert`s.
- No invented copy: where the design has an overline the catalog lacks (INVITATION, SIGNED IN AS), it is left out.

## CLAUDE.md

- "Headers and class page (U-44)": the banner is a card with the class colour on its edge and badge; doors are flat; rows are grouped.
- "Shared components": one sentence on the phase 3b pieces (back-only header plus `ScreenBand`, `SectionLabel`, `ListGroup`/`ListRow`, `ChoiceChip`, left-aligned `EmptyState`, `Tag` and `Notice`).

## Checks

| Command | Result |
|---|---|
| `npm run lint -w school-mobile` | pass, no warnings |
| `npm run typecheck -w school-mobile` | pass |
| `npm run test -w school-mobile` | pass, 301 files (2 skipped), 3,143 tests (20 skipped): no new tests (no logic changed); the source scans (a11y, low data), catalog and persistence tests pass |

Not run: the simulator or a device (no screenshots of the result); the work was compared with the Figma frames and checked by the type checker, the lint and the unit tests only.

## Open questions

1. **EmptyState** changed globally (left-aligned, neutral tile, at the top). Right for every screen, or only where the design shows it (a few full-screen "nothing here" pages in the design are centred in the old version)?
2. **ClassBanner text colour:** the design drops the coloured panel; the earlier rule (text by `readableOn` on the class colour) now applies only to the badge. Confirm.
3. **Tab roots with a native header**: none here; the pushed screens set `headerTitle: ''` and carry the title in the page. A screen reader still gets the title as the screen's name (`title` kept).
4. **Entry rows** of one home (lesson plans, tutoring) are separate frames because each entry hides itself; joining them needs a shared "which entries show" hook per role.
5. **Sticky "Close the code" / "Mark all present"**: the roll has its sticky bar; the class/staff code screens do not. Add one?
6. **Emojis/icons**: the design uses a different icon for several rows (e.g. "My announcements"); SF Symbols were chosen by meaning.
7. **No visual check** on a simulator or device: needed at 390 pt and at the largest font size, light and dark, before merging (especially the `ListGroup` empty detection, the roll rows and the points wall).
