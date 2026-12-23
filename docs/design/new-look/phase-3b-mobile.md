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

---

# Part 2 (learning, feed, portfolio, communication)

Same branch (`design/new-look-screens-mobile`). Source: Figma sections ASG, GRD, PRG, QUIZ, EXAM, TT, PLAN, LIB, FEED, PTS, PORT, MSG, ANN, NOTIF, CAL (the dark frames; the principal frames of each family were compared, the rest follow from them). Only `apps/mobile` changed. No behaviour, privacy rule, i18n key, capability check or test changed; no catalog key was added or removed; no new copy.

## Shared changes

| Piece | Change |
|---|---|
| `feed/chips.tsx` (`Chips`, 34 call sites) | The horizontal, scrolling single-choice row now renders `ChoiceChip` (40 pt, raised, 1.5 px border; chosen: soft fill, 2 px primary, check). It still scrolls and is still a `radiogroup`. |
| `calendar/toggle-chips.tsx` | Same: `ChoiceChip` with `role="checkbox"` (the source chips), still scrolling. |
| Status pills | `assignments/state-badge`, `lesson-plans/status-badge`, `portfolio/status-badge`, announcement `TypeBadge`, quiz/exam state, lesson status: all `Tag` with a status tone (soft fill, dot, the word). |
| Section titles | `SectionLabel` (overline and rule) replaces the `heading` line over a group: work groups, subjects, attempts, roster, history, comments, photos, instructions, RSVP, announcement filters ("Show"/"Order", the existing `filter.label`/`sort.label` words). |
| Notices | Banners, inline errors and gates are `Notice`s: pending hand-ins, offline, time up, publish error, messaging safeguarding/observer banners (`Banner` keeps its custom icon over the notice look), calendar offline and truncated, post notices, composer picker errors. |
| Radii | About 60 `radii.xl` (12) card surfaces became `radiusRoles.card` (8), pills and circles that were controls `radiusRoles.control` (6); circles kept only for counters, progress bars and the exam timer. |
| Native header | Pushed screens that carry their own page title (`ScreenBand`) set `headerTitle: ''` in their stack (assignments, grading, progress, quizzes, exams, family exams, timetable, lesson plans index, messages lists, announcements, feed approvals and my posts, portfolio lists, notifications); `title` stays for screen readers, the back button stays. Screens without an in-page title (attempt, exam sitting, conversation, post, story, compose modals, library, events) keep the native title. |

## Per family

**Learning.** *Assignments (ASG-01..04):* work cards are cards with the subject/type line and a state `Tag` on the first line, a bold title, the deadline (red when overdue), "more time" and the chevron; groups are section labels; the hand-in outbox is a card with a warning border (danger when refused) and Send now / Give up side by side; the pending banner is a warning `Notice`; the assignment page shows title and meta, then the deadline, late rule, attempts and instructions in one card. *Results (GRD):* the overall period result has a primary border, period grades and results use a caption label over the value, subjects are section labels; the mark entry is a header (type · status overline, title, "Out of … · n of m marked"), a result `Notice` and one grouped list of students with the mark at the end (chevron only when the API lets the person write), the publish button and its message as `Notice`s; the class assessment cards carry a status tag. *Progress (PRG):* help text is an info `Notice`, level counts are tone tags, level meter steps are 24x6, evidence cards read "Source · code". *Quizzes (QUIZ):* state tag on the card, the paper's title is Title 1 with the attempt line under it, answers are choice rows (raised, 1.5 px, chosen: soft fill, 2 px primary, brand text), time-up and submit errors are danger `Notice`s; the top bar stays the stack (time, answered, saved). *Exams (EXAM):* state tag, intro with heading, offline/other-device/time-up as `Notice`s. *Timetable (TT):* the week is a frame per day with rows divided by hairlines, a 3 px bar per lesson (status colour when changed), status `Tag`s, a "Today" tag, a framed week switcher, changes as a warning `Notice`, the empty week as an `EmptyState`. *Lesson plans (PLAN):* scope is a `SegmentedControl`, plan rows have a 4 px start edge in the status colour and a chevron. *Library (LIB):* the Resources/Collections switch is a `SegmentedControl`; resource and collection rows are 8 px cards.

**Feed and points.** The feed header has no coloured band any more: the school tile, eyebrow, title with the switch, the bell and the person's picture on the page colour; the tabs are one raised bar of four equal tabs (selected solid primary); posts are separate cards (hairline, radius 8, 12 pt between them) instead of full-width rows; author and meta stay on one line with ellipsis; the role is a neutral `Tag`; family contribution and status are tags; notices are `Notice`s; reactions are 6 px chips (chosen: soft fill, 2 px primary); stories are rounded squares; the announcement banner and student rows follow. The composer: contribution info `Notice`, "Photos" section label, take-photo / choose side by side, offline as a warning `Notice`. Points: badges are the amber highlight tiles with dark text; the home-points amount picker is `ChoiceChip`s.

**Portfolio.** Item cards use the status `Tag`; the item page puts status, hint, audience and dates in one card, the teacher's note in a primary-bordered card, withheld pictures and confirmation as warning `Notice`s, section labels for description, reflection, kind words, history; the student's list has collections and featured work side by side; the capture note is an info `Notice`; own comments are soft brand.

**Communication.** Messages: New message and More are two equal buttons, child groups are section labels, More is a `ListGroup` of rows with icons, conversation rows are cards (unread: 1.5 px primary border), own bubbles are solid primary with white text, others the raised surface, an unsent message is a primary bubble with its status and Try again / Delete under it. Announcements: type and state are tags above the title, urgent and safety keep a coloured border (1.5 px), the urgent note is a danger `Notice`. Notifications: a page title (`ScreenBand`), unread rows with a primary border, the urgent tag. Calendar: the nav arrows are raised 6 px buttons, source chips are `ChoiceChip`s, the offline note is a warning `Notice` with Try again, the RSVP answers are 6 px choices, day circles of the repeat builder are 6 px squares.

## Differences left (code kept, or no copy to draw)

- Feed header: the school logo is initials (as before; the API has no logo), the design's "school switcher" chevron is the child/class switcher only when there are several.
- Notification rows have no per-type icon tile: the design has one per type and the code has no type-to-icon table (a catalogue of type codes would be needed).
- Library: the page has no title in the page body (the native header keeps "Library"); the design has none either way, only a search and chips.
- Messages: the design's emoji row in the message options sheet and the "Report a problem" radio list are the existing sheets (restyled only by the shared `Sheet`); the conversation title stays in the native header.
- Quiz review, announcement compose, event form, message start/new-group and the portfolio compose form: only the shared pieces (`Chips`, `Notice`, tags, radii) changed; their section layout follows the code.
- Exam runner: top bar, progress and timer pill unchanged apart from the close button (6 px) and notices; the design's "Leave the exam?" dialog is the native `Alert`.
- Calendar: the Month/Week/List switch is above the chips as before; the design pairs it with "Today" on one row (it already is) and puts the title in a nav bar (here a heading between the arrows).
- Points tab: donut, legend and timeline are as before (no design change needed beyond the badges).
- Part 1's open question 7 applies again: nothing was seen on a simulator or device.

## Checks

| Command | Result |
|---|---|
| `npm run lint -w school-mobile` | pass, no warnings |
| `npm run typecheck -w school-mobile` | pass |
| `npm run test -w school-mobile` | pass, 301 files (2 skipped), 3,143 tests (20 skipped): no new tests (no logic changed); source scans (a11y, low data, privacy), catalog and persistence tests pass |

## Open questions

1. **Header titles:** `headerTitle: ''` on about 30 routes hides the native title where the page has its own; the design's back-only header matches. Confirm, or keep the native title on the stacks where the page title is Title 1.
2. **Feed post cards** are now separate cards (as in the design) instead of full-width rows with a divider: a longer scroll for the same number of posts.
3. **Notification icons per type** need a product decision on the type list.
4. **Visual check** at 390 pt, largest font size, light and dark: especially the timetable day frames, the feed tabs, the messages bubbles (white text on the primary fill) and the stacked chips rows.

---

# Part 3 (family, fees, tutoring, settings, forms)

Same branch (`design/new-look-screens-mobile`). Source: Figma sections FAM, FEE, DOC, TD, INQ, TS, ROOM, SET, SH and the six forms QUIZ-04, ANN-04, CAL-03, MSG-04, MSG-05, PORT-03 (dark frames; the principal frame of each family was compared, the rest follow from them). Only `apps/mobile` (and one sentence of `CLAUDE.md`) changed. No behaviour, privacy rule (memory-only data, protected address reveal, sealed tokens, payout accounts masked), payment rule, capability check, accessibility rule, i18n key or test changed; no catalog key was added or removed; no new copy.

## New shared pieces (`components/ui`)

| Piece | What it is |
|---|---|
| `RadioRow` | One option of an exclusive list in a sheet or form (transcript purpose, report reason, learner, area, class): a full-width 48 pt row with a round mark, the label and an optional line; the chosen one has the soft brand fill and a 2 px primary border. Replaces about ten hand-made radio rows (`LearnerChoice` of the lesson, group enrolment and place request is now one). |
| `DividedFrame` | Rows in one framed surface with a hairline between them (invoice lines, instalments and totals, wallet figures and ledger, switches of the services, notification switches, channel switches, service status). |
| `ListRow` `initials` | The person's initials in the soft tile instead of an icon (new message, class students). |
| `SettingsSection` (`components/account`) | Overline and rule, one line of help and the controls under it, with no card around them. |

## Per family

**Family (FAM-01..03).** Child page: back-only header, avatar, name and school under it, doors as before (`ActionTiles`), "home points given" is a success `Notice`, "Back" of the not-found state is secondary. Attendance: page title, "Report sent" success `Notice`, the history is a `ListGroup` (status tile, date and class, the status word in its colour), no-access is a neutral `Notice`; the absence sheet has `ChoiceChip` reasons, a raised bordered day stepper and a danger `Notice` for the form errors. Consent: back-only header, `ScreenBand` title with the subtitle, the child's name in Title 2 with the school under it, an info `Notice` ("recorded for Liya only"), one card per item (a 2 px red border when the text changed, the decision with its icon and colour, Allow and Don't allow side by side, Withdraw alone as secondary), "Your own agreements" as a section label.

**Fees and documents (FEE-01..07, DOC-01).** Fees: back-only header, title and subtitle, Receipts and Credit as one `ListGroup`, "Show the invoices of" as a section label over wrapping `ChoiceChip`s, what is still to pay as cards with a 2 px primary (red when part is late) border and the amount at display size, invoices as cards (red 2 px border when overdue) with a status `Tag`. Invoice: title and child line, status tag and dates on one row, the pay card with a 2 px primary border, "Pay ... securely" primary, instalment buttons secondary, the shield line in muted; lines, instalments and totals are three framed groups under section labels; the "go to the payment page" sheet carries the leave-the-app text as an info `Notice`. Payment status: a 56 pt tone tile (green, amber, red, neutral) in a centred card, Title 2, "Check again" and the way back as buttons under the card. Receipts, credit and the voided notice follow. Documents: a card with an icon tile per document, "Open or share PDF" secondary, requests with a status tag, the request sheet's purposes as `RadioRow`s.

**Tutors for families (TD-01..19, INQ-01..04).** The segments of the area (and the tutor's own area) are 40 pt bordered pills, the active one solid primary with white text (the design's look; the web nav keeps the soft one). Search: raised 56 pt field and filter button (soft fill and primary border when filters are set), "Filters in use" as a section label over removable chips, filter sections without a frame (title in the heading face, count in a soft square, a hairline), the sheet footer is Clear filters and Show tutors side by side, the nested choice is `RadioRow`s. Tutor card: 8 px card with a hairline, rounded-square photo (the placeholder is brand-tinted), price in brand text. Profile: Save and Share secondary, "accepting" in green, expandable levels on the raised fill. Booking sheet: slots are 40 pt chips (chosen: solid primary), the week strip is a raised bordered frame. Lesson page: the pay card has a 2 px primary border, the expired hold and the refund card an amber one, cancelled lines as one muted sentence. Status pills of lessons, group places, home requests and payouts are `Tag`s. Inquiries: own bubbles solid primary with white text, the others raised, rounded-square list icon, the closed notice a neutral `Notice`, the first-message radios `RadioRow`.

**Tutor side and classroom (TS-01..10, ROOM-01..02).** Services: the four switches are one framed group, each service a card with Edit and Pause side by side and Delete destructive, "listing is free" an info `Notice`. Wallet: Available as a primary-bordered card at display size (the currency code only when there are several), the other balances and the ledger as framed groups (earnings in green), payout accounts and requests under section labels, each account and payout a card. Classroom: "People in the lesson" over tiles in two columns (initials tile, name, a microphone icon), controls secondary, Leave destructive.

**Settings (SET-01..03).** Sections are `SettingsSection`s (profile photo card, language, theme and calendar segments, the data-saver card with its switch, password card, notifications with a success `Notice`, "What to be notified about" as framed switch rows per category, quiet hours card, communication channels, role switch); About is a `ListGroup` (versions, Service status row with a chevron); Sign out is secondary. Service status is one framed list of label and value rows. The change-password form is on the page (no card).

**Forms.** Quiz review: the card edge is green or red from the API's verdict (4 px start edge, 1.5 px border), the question is the heading, the score Title 2. Announcement compose: section labels (kind, who receives it, options, when), `CheckRow` is a bordered row with a radio or check mark, the three options are one framed group of switch rows, offline and "nobody" are notices, the send sheet's urgent text a danger `Notice`. Event form: the page title is Title 1 under a back-only header, kind/type/repeat have section labels, the steppers are one raised bordered bar (double arrows, single arrows, value), all-day and "ask people to answer" are framed rows, the "before you save" lines are warning `Notice`s, the class and student pickers' options are `RadioRow`s. New message: contacts, students and guardians are one `ListGroup` with initials tiles and section labels ("Liya's teachers", "Write to a guardian of ...", "Write to the student"). New group: kind chips, student rows with an initials tile and a check mark (soft fill and 2 px border when chosen), the safeguarding line a warning `Banner`. Portfolio compose: take and choose photo secondary, file rows on the 6 px radius, offline as a warning `Notice`. Report sheet (SH-01): reasons as `RadioRow`s, offline and failure as `Notice`s, the safety text an info `Notice`. Also `RadioRow` / `ChoiceChip` for the home-request reasons, the guardian's relationship and the phone country pickers.

## Differences left (code kept, or no copy / logic to draw)

- Status tags of lessons, places, home requests and payouts use only the code's three tones (good, bad, other): the design's amber "waiting" is neutral here (a tone table per status would be new logic).
- The design's double-arrow day stepper in the absence sheet (week jumps) is not drawn: the code's `DateStepper` steps by one day.
- Pay buttons carry no lock icon (the `Button` has no icon slot); the swap icon of "Choose another student" and the camera/photo icons of the portfolio buttons are not drawn either.
- Wallet: the design's icon tiles in "Request a payout" (smallest payout, available now) are not drawn; the request card keeps its rows.
- TD-01: the filter button's count badge is the brand colour (the design shows red).
- TD-02/TS-03 group class cards: the picture, tutor line and time chips follow the code; the design's time pills are 40 pt chips here.
- TD-06: the bottom bar keeps "More options" and "Book a lesson" as the code lays them out (owner decision); "Report this profile" stays the ghost link of the contact section.
- ROOM: tiles show initials (and the name in a small label); the host-only room draws the same tile for the tutor. The "Update the app" and "Left the lesson" screens keep the plain card and buttons.
- MSG-04: the student state's native "New message" header title is blank here (`headerTitle: ''` for the whole route), the empty-state card carries the words.
- SET-01: the section icons were dropped (the design has overlines only); the "Choose from library" button has no leading icon.
- Quiz review shows the quiz title and the attempt line (the code's strings); the design shows "Attempt 1" as the title.
- Native `Alert`s (cancel a report, confirm a decision, remove, delete, mark all present) stay native.
- Nothing was seen on a simulator or device (see part 1, open question 7).

## Screen IDs

Fully redone = layout, hierarchy and the shared pieces; shared pieces only = the screen took `Button`, `Notice`, `Tag`, `ChoiceChip`, `EmptyState`, `Sheet` and the radii of part 2 or the sweep (secondary instead of ghost, `RadioRow`, `Tag` statuses) and its section layout follows the code.

| ID | Status |
|---|---|
| FAM-01 Child page | fully redone (header, notice, section label; doors and points views were already new) |
| FAM-02 Child attendance | fully redone |
| FAM-03 Consent | fully redone |
| FEE-01 Fees | fully redone |
| FEE-02 Invoice (with the pay sheet) | fully redone |
| FEE-03 Payment status | fully redone |
| FEE-04 Payment return | shared pieces only (a redirecting spinner) |
| FEE-05 Receipts | fully redone |
| FEE-06 Receipt | fully redone |
| FEE-07 Credit | fully redone |
| DOC-01 Documents | fully redone |
| TD-01 Find a tutor | fully redone |
| TD-02 Group classes | shared pieces only (segments, chips, cards; filters unchanged) |
| TD-03 My lessons | shared pieces only (list rows, tags, date tile) |
| TD-04 Saved | shared pieces only (tutor cards) |
| TD-05 Learners | fully redone (section labels, secondary Edit; learner sheet on shared pieces) |
| TD-06 Tutor profile (and its sheets) | fully redone |
| TD-07 Confirm lesson | fully redone (`RadioRow` learners, section label; family notice sheet on shared pieces) |
| TD-08 Lesson | fully redone |
| TD-09 Lesson payment status | fully redone (shares `PaymentStatus` with FEE-03) |
| TD-10 Lesson receipt | shared pieces only |
| TD-11 My home requests | shared pieces only (tags, cards) |
| TD-12 Home request | shared pieces only (tags, address reveal on the raised fill) |
| TD-13 Group class | shared pieces only |
| TD-14 Enrol or request a place | shared pieces only (`RadioRow` learners) |
| TD-15 My group classes | shared pieces only |
| TD-16 Enrolment | shared pieces only |
| TD-17 Group payment status | fully redone (shares `PaymentStatus`) |
| TD-18 Group receipt | shared pieces only |
| TD-19 Group place | shared pieces only |
| INQ-01 Tutor conversations | fully redone (rows) |
| INQ-02 Inquiry | fully redone |
| INQ-03 Contact a tutor | shared pieces only (`RadioRow` choices) |
| INQ-04 Blocked people | shared pieces only |
| TS-01 My services | fully redone |
| TS-02 Lessons (tutor) | shared pieces only |
| TS-03 Group classes (tutor) | shared pieces only |
| TS-04 Weekly time | shared pieces only |
| TS-05 Reviews | shared pieces only |
| TS-06 Home requests (tutor) | shared pieces only |
| TS-07 Home request (tutor) | shared pieces only |
| TS-08 Wallet | fully redone |
| TS-09 Verification | shared pieces only |
| TS-10 Time off | shared pieces only |
| ROOM-01 Lesson classroom | fully redone |
| ROOM-02 Group classroom | fully redone (same view, host-only tiles) |
| SET-01 Settings | fully redone |
| SET-02 Change or set password | fully redone (form on the page) |
| SET-03 Service status | fully redone |
| QUIZ-04 Quiz review | fully redone |
| ANN-04 Announcement compose | fully redone |
| CAL-03 Event form | fully redone |
| MSG-04 New message | fully redone |
| MSG-05 New group | fully redone |
| PORT-03 Portfolio compose | shared pieces only (secondary buttons, notices, file rows) |
| SH-01 Report sheet | fully redone |
| SH-04 Booking and More options | fully redone |
| SH-05 Filter sheet and choice field | fully redone |
| SH-06 Learner and family notice sheets | shared pieces only |
| SH-07 Cancel, dispute, rate sheets | shared pieces only (secondary cancel) |
| SH-08 Request, withdraw, place reason sheets | shared pieces only (`RadioRow` reasons, secondary cancel) |
| SH-09 Pay sheet | fully redone |
| SH-10 Mark and award sheets | done in part 1 |
| SH-11 Absence report sheet | fully redone |
| SH-12 Pickers (period, audience, schedule, relationship, phone country) | relationship and phone country are `ChoiceChip`s, the calendar pickers `RadioRow`s; the others unchanged |
| SH-13 Confirm sheet | native `Alert`s, unchanged |
| SH-02, SH-03 | out of this part (viewers, consent gate: parts 1 and 2) |

## Checks

| Command | Result |
|---|---|
| `npm run lint -w school-mobile` | pass, no warnings |
| `npm run typecheck -w school-mobile` | pass |
| `npm run test -w school-mobile` | pass, 301 files (2 skipped), 3,143 tests (20 skipped): no new tests (no logic changed); the source scans (a11y, low data, privacy), catalog and persistence tests pass |

## Open questions

1. **Segments in the Tutors area:** solid primary as in the design, while the signed-in shell and the web nav use the soft brand pill. Keep the two looks?
2. **Status tones:** add a tone per lesson, place and request status (amber for waiting) as a small pure table with a test, or keep the three-tone rule?
3. **Ghost to secondary:** about 65 `ghost` buttons became `secondary` (cancel, keep, back, retry, receipt, watch, edit, pause...). "Show more", "Add a child", "Read more" and the report links stay links.
4. **Visual check** at 390 pt, largest font size, light and dark: especially the payment status tiles, the classroom tile grid, the wallet cards and the stacked chips of the filter sheet.
