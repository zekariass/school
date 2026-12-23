# Mobile app – Alternative Design, Concept 2

Concept 2 is a second visual direction for the whole mobile app, drawn **beside** Concept 1 in the same Figma file so the two can be compared. Concept 1 (pages `00`–`15`) is unchanged.

- Figma file: [School mobile app](https://www.figma.com/design/EsQasbTw6sp22toDsPTgC2), pages after the separator **"———— Alternative Design – Concept 2 ————"**: `C2 00 Cover`, `C2 01 Foundations`, `C2 02 Components`, `C2 03 Sign-in and onboarding`, `C2 04 Homes and navigation` (more pages follow per module).
- Node ids: `figma-state-c2.json`. Helpers pasted into every script: `figma-prelude-c2.js`.
- Scope: the same 139 screens, roles, navigation, copy (`packages/i18n/messages/en.json`) and features as Concept 1 and the app. Only the visual language changes. Dark theme only in this phase.

## Update: the soft look (2026-12-23)

After comparing the new look with the current app on a phone, the owner found it cold and asked for it to be softer and friendlier, with the colour brought back. The code (`design/new-look-soft`) and the Figma Concept 2 pages were changed to this **soft look**; where the table below differs, the soft look wins:

- Buttons, chips, tags, badges, segmented controls and avatars are capsules or circles; fields and icon tiles radius 12, cards and list groups 20, notices and tables 16, sheets and dialogs 28.
- Headings, titles, numbers, labels, buttons and tab labels use **Nunito** (ExtraBold for titles, Bold for the rest); reading text stays Inter.
- Light: lavender-white page `#F6F5FB`, soft lavender borders. Dark: deep navy (`#0B1022` page, `#161C33` cards) instead of graphite.
- Second buttons are a pale brand tint (`secondary`, `#ECE8FF` / `#221B48`) with brand text and no border.
- Tab screens open with the purple band again, the class page with the class colour, icons sit on soft coloured tiles, conversations are plain rows with a round coloured mark and an unread dot.
- The values live in `packages/design-tokens/src/tokens.ts` and the Figma collections `C2 Color` and `C2 Layout` (new variables `bg/secondary`, `text/on-secondary`).

## Direction

| | Concept 1 | Concept 2 |
|---|---|---|
| Side margin | 20 px | 12 px (`inset/screen`), content 369 px on a 393 px phone |
| Page title | Nunito ExtraBold 30 in a coloured band | Schibsted Grotesk Bold 30, left-aligned, no band; Display 38 for sign-in |
| Reading text | Nunito 16 | Inter 17 |
| Labels / tabs | 14 / 11 | 16 / 12 |
| Section start | none | uppercase overline (12 px, +8 % tracking) with a hairline rule |
| Button | 52 px, fully round | 56 px (48 px Medium), radius 6, bold label that wraps |
| Text field | 52 px, radius 16, 1 px | 56 px, radius 6, 1.5 px input border (3.6:1), 2 px focus/error |
| Cards and lists | radius 28, soft shadow | radius 8, hairline border, flat; grouped lists with inset dividers |
| Icons | Material Symbols Rounded | Material Symbols Sharp (Medium), 24 px |
| Colour | navy surfaces, lavender, yellow | graphite surfaces (`#0B0C10` → `#14161C` → `#1C1F27`), solid violet `#6C4BFF` (white text 5.1:1), amber `#FFC53D` only for student highlights; status tones with soft fills |

All Concept 2 values are variables of the collections **C2 Color** (mode Dark) and **C2 Layout**, and the **C2/** text styles; no Concept 1 variable, style or component is used in a Concept 2 frame. Contrast of the palette was checked before drawing: every text colour passes AA on canvas, surface and raised (lowest: tertiary text 5.2:1 on raised).

Native parts stay native and only change colour: status bar, tab bar (`NativeTabs` through `useTabBarProps`: brand tint, soft violet Android indicator) and alerts.

## Components (page `C2 02 Components`)

Icon, Status bar, Home indicator, Button (4 variants × 2 sizes × 4 states), Text field (5 states), Nav bar, Page title, Section header, Tab item, Tab bar (teacher, guardian, student), List row (icon, avatar, none), Notice (5 tones), Status pill (6 tones), Badge, Chip, Avatar (rounded square), Code slot, Segment, Empty state, System alert, Tab header, Push prompt, Lesson row, Class tile, Entry tile.

## Status

Complete on 2026-12-23: **114 components and 461 frames**, every screen of the inventory (139) and every shared sheet and state (21), dark theme. An audit of every Concept 2 frame found no Concept 1 text style, variable or component.

| Page | Screens | Frames |
|---|---|---|
| C2 03 Sign-in and onboarding | AUTH-01 to 09 | 39 |
| C2 04 Homes and navigation | HOME-T1, G1, S1, X1 | 16 |
| C2 05 Classroom | CLASS-01 to 13 | 48 |
| C2 06 Attendance | ATT-01 to 04 | 17 |
| C2 07 Learning | ASG, GRD, PRG, QUIZ, EXAM, TT, PLAN, LIB | 65 |
| C2 08 Feed and portfolio | FEED-01 to 08, PTS-01, PORT-01 to 10 | 52 |
| C2 09 Communication | MSG-01 to 08, ANN-01 to 05, NOTIF-01, CAL-01 to 03 | 55 |
| C2 10 Family and fees | FAM-01 to 03, FEE-01 to 07, DOC-01 | 37 |
| C2 11 Tutors: families | TD-01 to 19, INQ-01 to 04 | 64 |
| C2 12 Tutors: tutor side and classroom | TS-01 to 10, ROOM-01, 02 | 27 |
| C2 13 Profile and settings | SET-01 to 03 | 6 |
| C2 14 Sheets, dialogs and states | SH-01 to 13, ST-01 to 08 (mostly clones of the Concept 2 screens) | 35 |

How it was made: the design system and the first set by hand, the other modules by one agent per module following `concept-2-brief.md`, one at a time, each section screenshotted and reviewed. Each agent mirrored Concept 1's states; where Concept 1 and the app differ, the app won, and Concept 1 sentences that are not in the catalog were replaced by catalog sentences (notification texts come from the backend bundle).

### Differences from Concept 1 worth knowing

- States added because the app or the README's "Must show" has them: PORT-02 history, ANN-02 "confirm again", CAL-03 "before you save", TD-03 past lessons, TD-06 More options, TD-16 cancel/report/review, TD-17 not confirmed, INQ-02 options, ST-01 skeletons and ST-06 notification permission (the app has no skeleton screens today: a proposal).
- Followed the app over Concept 1: quiz top bar stacked; exam sitting as `exam-runner.tsx`; feed tabs, header and share buttons as the feed code; observers without composer; ATT-02 amber for "not a check-in code"; several titles are the stack header "Tutors".
- Not drawn yet: Light, Amharic and 200 % text checks, and the linked journeys (page 15 of Concept 1).

### Findings for the app (seen while drawing)

- At large text the tutor profile's booking bar squeezes "Book a lesson" (see Concept 1 notes); the staff attendance names truncate hard.
- The app has no skeleton loading states; ST-01 proposes them.

## Notes for the review

- Fonts: Schibsted Grotesk and Inter are open-licence fonts the app would load (expo-font); Amharic would use Noto Sans Ethiopic at the same sizes (not drawn yet).
- Buttons with an icon keep the icon at the start and the label centred (the label must fill the button to wrap); text-only Tertiary buttons hug their label and align with the content edge.
- Class colours on tiles are school data (`readableOn` picks black or white), not theme colours.
