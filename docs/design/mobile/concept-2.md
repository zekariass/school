# Mobile app – Alternative Design, Concept 2

Concept 2 is a second visual direction for the whole mobile app, drawn **beside** Concept 1 in the same Figma file so the two can be compared. Concept 1 (pages `00`–`15`) is unchanged.

- Figma file: [School mobile app](https://www.figma.com/design/EsQasbTw6sp22toDsPTgC2), pages after the separator **"———— Alternative Design – Concept 2 ————"**: `C2 00 Cover`, `C2 01 Foundations`, `C2 02 Components`, `C2 03 Sign-in and onboarding`, `C2 04 Homes and navigation` (more pages follow per module).
- Node ids: `figma-state-c2.json`. Helpers pasted into every script: `figma-prelude-c2.js`.
- Scope: the same 139 screens, roles, navigation, copy (`packages/i18n/messages/en.json`) and features as Concept 1 and the app. Only the visual language changes. Dark theme only in this phase.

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

| Set | Screens | Frames | Status |
|---|---|---|---|
| Foundations and components | n/a | 25 components, foundations board, cover with side-by-side comparison | drawn, waiting for review |
| Sign-in and onboarding | AUTH-01 to AUTH-09 | 41 (every state of Concept 1, without the check frames) | drawn, waiting for review |
| Homes and profile | HOME-T1, HOME-G1, HOME-S1, HOME-X1 | 16 | drawn, waiting for review |
| All other modules | CLASS … SET, sheets and states | – | after the user's go |

## Notes for the review

- Fonts: Schibsted Grotesk and Inter are open-licence fonts the app would load (expo-font); Amharic would use Noto Sans Ethiopic at the same sizes (not drawn yet).
- Buttons with an icon keep the icon at the start and the label centred (the label must fill the button to wrap); text-only Tertiary buttons hug their label and align with the content edge.
- Class colours on tiles are school data (`readableOn` picks black or white), not theme colours.
