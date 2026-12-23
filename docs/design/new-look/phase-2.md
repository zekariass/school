# New look, phase 2: shared components

Branch `design/new-look-components`, stacked on `design/new-look-foundations` (phase 1, note `phase-1.md`). Source of the design: `docs/design/mobile/concept-2.md` and `docs/design/web/concept-2-web-brief.md` (design worktree). Phase 2 restyles the **shared primitives and composed blocks** only; every public prop and behaviour is kept, screens are untouched (phase 3) except where a screen hard-coded something a component now replaces and a test required it (listed under "Outside the components").

## Owner decisions applied

| Decision | What was done |
|---|---|
| Dark status fills = dark text tones | Kept as in phase 1. |
| Darker light `tertiaryForeground` | `#626A78` to `#5D6573` (4.9:1 on `pressed`, the pair is asserted in `packages/design-tokens/src/contrast.test.ts` and in mobile `lib/a11y/contrast.test.ts`). `generated/theme.css` regenerated. |
| `text-primary` to `text-brand` sweep | Accepted (phase 1, web). Mobile now too: every `colors.primary` used as a **text or icon colour** (`color:` styles and `tintColor` of symbols, 51 files: text and icons in the screens, `headerTintColor`, the tab bar's selected tint, icon, and label, `ActionTiles` primary tone, the payout timeline, the messaging safety banner, the announcement row tone) is `colors.brand`; `colors.primary` stays for fills, borders, selection colours, switch tracks, spinners and pull-to-refresh (graphics). |
| Android notification colour | `app.json` `expo-notifications` `color`: `#059673` to `#5B3BF0`. The splash `backgroundColor` (`#059673`, `expo-splash-screen` plugin) was **not** in the decision and is unchanged (open question 1). |
| Left for phase 3 / the owner | `feed/post-card.tsx` inline bold font, the screens' layouts, `scripts/route-sizes.mjs`, the font size question and the payload budget: untouched. |

## Mobile (`apps/mobile`)

The look of the controls is decided by **pure functions in `src/lib/theme/controls.ts`** (`buttonLook`, `fieldLook`, `noticeLook`, `tagLook`, `avatarRadius`, `hitSlopFor`, `SCRIM_OPACITY`); the components only apply them, so `controls.test.ts` checks the real pairs for contrast in light and dark (41 tests). `useAppTheme()` gained `radiusRoles`, `controlHeights` and `borderWidths`.

| Component | Before | After |
|---|---|---|
| `ui/button` | 52 pt min height, fully round (`radii.full`), 1 px border, label 16/24 semibold, scale 0.98 on press, ghost = outlined, secondary = yellow, destructive = outlined red on transparent | `size` prop (`large` 56 default, `medium` 48, `dense` 40 with `hitSlop` to a 44 pt target), radius 6, label `button` style (17/22 bold) that wraps and grows the button, no press scale. Primary solid `primary` (pressed `primaryPressed`), secondary `raised` with a 1.5 px `borderStrong`, ghost text only in `brand` (pressed `raised`), destructive `dangerSoft` with a 1.5 px `destructive` border. Variants and `fullWidth` unchanged (ghost still stretches by default; the design hugs it, left to the screens). |
| `ui/text-field` | 52 pt, radius 16 (`lg`), `card` fill, 1 px `input` border (2 px on error), no focus state | 56 pt, radius 6, `raised` fill, 1.5 px `input` border, 2 px `ring` border when focused (the padding gives back the 0.5 px so the text does not move), 2 px `destructive` on error; label above (semibold), helper/error below; placeholder `tertiaryForeground`. `onFocus`/`onBlur` of the caller still run. |
| `ui/card` | radius 28, padding 20, soft shadow (light) or 1 px border (dark) | radius 8, padding 16, `card` fill, 1 px hairline border in both modes, flat. |
| `ui/sheet` | `background` fill, radius 28, 40 % `foreground` scrim, 44x5 grabber, `heading` title | `card` fill, radius 12, 60 % `scrim` (`SCRIM_OPACITY`), 36x4 grabber in `borderStrong`, title in `title2` with a 44 pt close button on `raised` (label `common.close`; shown with a title). Footer rule kept. |
| `ui/segmented-control` | `muted` capsule track, 4 px padding, capsule segments | `raised` track, radius 6, 1.5 px `borderStrong`, 3 px padding; segments radius 4, 44 pt; the selected one is solid `primary` with white text in the bold `button` style. |
| `ui/tag` | capsule, `muted` or `accent` fill | radius 4; tones `neutral`, `primary` plus the new `success`, `warning`, `danger`, `info` (soft fill, tone text, **a dot** in the tone's solid fill). Icon-only form unchanged. |
| `ui/empty-state` | 104 pt round tile, text centred on the page | an icon tile (56 pt, radius 6, `primarySoft`, `brand` icon), heading, body and optional action together on a `card` surface (hairline, radius 8). |
| `ui/notice` (new) | (none: `ProblemBanner` drew its own box) | `Notice` with tones `neutral/info/success/warning/danger`: soft fill, 4 px bar of the tone's fill on the start side, radius 4, tone icon, title (tone text colour), sentence, optional `action`. |
| `problem-banner` | `muted` box with a red border, radius 20 | a danger `Notice` (same props, same alert role, announcement and error code). |
| `band.tsx` `ScreenBand`, `tab-header` | a primary-coloured band with round shapes, a 44 pt icon tile, white title, `onBand` buttons | **no band**: an optional overline, the title in `title` (30/36 bold), a `callout` subtitle, buttons at the end. `icon` becomes a 40 pt `primarySoft` tile with a `brand` icon on stacked screens; `TabHeader` does not draw it (tab roots have none). A caller that passes `background` still gets a filled header. New optional `overline`. `BandShapes` stays for the class banner, balance card, auth hero and feed header (phase 3). |
| `notification-bell`, `announcements-button` | 44 pt bare icon in `primary` | 48 pt button, radius 6, `raised` fill, `brand` icon; `onBand` keeps the bare white icon for the primary-coloured feed header. Badge unchanged (a counter circle). |
| `avatar` | circle | rounded square: radius 8, 12 from 56 pt (`avatarRadius`). |
| `tutoring/chips` `ChipSelect` | capsule, 44 pt, primary fill when selected, check only for multiple | 40 pt (44 pt target by `hitSlop`), radius 6, `raised` fill and 1.5 px `input` border; selected: `primarySoft`, 2 px `primary` border, **check** and `brand` text, single or multiple. |
| `tab-bar-style` | selected tint, icon and label in `primary` | `brand` (the design's brand text colour); test updated. |

Not changed on purpose: `ClassBanner`, `class-card`, `ActionTiles` shape, `Tint`, the other ~680 `Button` call sites (they pick up the new look through the component), `radii.full` in screens.

## Web (`apps/web`)

`cn()` (`lib/utils.ts`) now uses `extendTailwindMerge` and knows the named text styles (`text-title1`, `text-callout`, `text-overline`, ...). Without it `text-overline text-muted-foreground` was read as two colours and the style dropped (found by a test). `lib/utils.test.ts` also checks that the list matches the styles in `generated/theme.css`.

| Component | Before | After |
|---|---|---|
| `ui/button` | `rounded-xl`, `h-11`, `text-sm/base semibold`, `whitespace-nowrap`, `shadow-xs` on outline, ring `ring-[3px]/50`; ghost = hover tint; secondary = yellow | `rounded-md`, `min-h-12` (48) default, `lg` 56, `sm` 40, `icon` 48, `icon-sm` 40, `icon-lg` 56; label `text-button` bold that wraps (`whitespace-normal`); `default` solid primary (hover `primary-pressed`), `outline` and `secondary` raised with a 1.5 px `border-border-strong`, `ghost` `text-brand` with a raised hover, `destructive` `bg-danger-soft` + destructive border, `link` unchanged; focus ring 2 px `ring` with a 2 px offset; no shadow. Note: callers with `className="min-h-11"` or `h-11` keep their own height (class merge), so those buttons stay 44 until the screens are redone. |
| `ui/input`, `textarea` | `h-11`, `rounded-xl`, transparent fill, 1 px border, `shadow-xs`, 3 px ring | `h-12`, `rounded-md`, `raised` fill, `border-[1.5px] border-input`, focus `border-2 border-ring`, `aria-invalid` `border-2 border-destructive`, placeholder `tertiary-foreground`, no shadow, `text-base` at every width. |
| `ui/select` | trigger as input, content `rounded-xl shadow-md`, items `rounded-sm` | trigger as input (`size="sm"` 40); content `rounded-lg` with a hairline, no shadow; items 40 px, radius 6; group labels overline. |
| `ui/card` | `rounded-2xl shadow-sm`, title `font-semibold` | `rounded-lg`, no shadow, title in the heading face (`text-heading` bold). |
| `ui/dialog` | `rounded-3xl`, `bg-background`, `shadow-xl`, 50 % black scrim with blur, 512 px, close `rounded-full` 44, title `text-xl font-extrabold`, `DialogIcon` `rounded-2xl` | `rounded-xl` on `bg-card`, no shadow, `bg-scrim/60` without blur, 560 px (`sm:max-w-140`), close `rounded-md bg-raised` 44, title `font-heading text-title2`, description `text-callout`, `DialogIcon` 48 `rounded-md` `primary-soft`/`danger-soft`. |
| `ui/badge` | capsule, solid primary or destructive, `text-white` | `rounded-sm`, `default` soft brand, `secondary` raised, new `success`, `warning`, `info` and `destructive` as soft tone with a **dot** (`before:`), `outline` strong border. |
| `ui/tabs` | `default` a muted capsule with a white active segment, `line` a foreground underline | `default` = segmented control (raised track, 1.5 px strong border, selected segment solid primary, white, bold), `line` = page tabs (bold dark active tab, 2 px primary underline at the bottom edge); triggers 44 px. |
| `ui/table` | no frame, `h-10` header, 8 px cells | bordered surface (`rounded-lg border bg-card`), raised header with overline labels, 56 px body rows, 16 px cell padding, row hover `pressed`, selected row `primary-soft`. (Tables that sit inside a `Card` will show a double frame until phase 3 removes the outer one.) |
| `ui/switch`, `skeleton`, `label`, `dropdown-menu` | shadow on the switch, `bg-accent` skeleton (now the brand tint), 14 px label, `rounded-xl shadow-md/lg` menus | switch flat with a 2 px offset ring; skeleton `bg-pressed`; label 16 px semibold; menus `rounded-lg`, no shadow, 40 px items radius 6, destructive item on `danger-soft`. |
| `ui/notice` (new) | (none) | `Notice`: tones `neutral/info/success/warning/danger`, soft fill, 4 px `border-s-4` bar, radius 4, decorative tone icon, optional title and action. |
| `console/problem-notice`, `console/states` `ErrorNotice`, dialogs' errors | red tint boxes with different radii | one danger `Notice` each (`role="alert"` and texts kept; `ErrorNotice` keeps its retry button as the notice's action). |
| `console/states` `EmptyNotice`, `LoadingRows` | dashed `rounded-3xl` box, 56 px round tile; 48 px skeleton rows | solid `rounded-lg` surface card, 56 px `rounded-md` `primary-soft` tile; 56 px skeleton rows. |
| `school/page-header` | 44 px `rounded-2xl` tile, `text-2xl font-bold` title | 40 px `rounded-md` `primary-soft` tile with a brand icon, `text-title1` (30/36), `text-callout` subtitle. |
| `school/form-dialog`, `confirm-dialog`, `console/form-field` | inline red boxes; hint `text-sm`; gap 6 | danger `Notice`; hint and error `text-callout`; gap 8. |
| `school/form-card` | `rounded-3xl`, round numeral | `rounded-lg`, 32 px `rounded-md` numeral, heading face. |
| `school/stat-tile` | icon chip with a **palette scale** per tone (`bg-grape-100 ... dark:`), `text-2xl extrabold` value | tones are the soft fills and text tones (`TILE_TONES` now `bg-primary-soft text-brand`, `bg-info-soft text-info`, ...), overline label above a `text-numeral` heading-face value, flat card. |
| `app-shell/sidebar-nav`, `console/platform-nav`, `family-nav`, `student-nav`, `tutoring-tabs`, `fees-shell`, `home/lessons-switch`, `console/marketplace-parts` | capsule rows, `bg-accent text-accent-foreground` | 44 px rows with radius 6; active `bg-primary-soft font-semibold text-brand` with a brand icon, inactive `font-medium text-muted-foreground` hovering to `raised`; group labels overline. |
| `app-shell/school-shell`, `console/platform-shell` | `rounded-2xl` school/console tile | `rounded-lg` `primary-soft` tile with a `rounded-md` primary icon. |
| Header controls (`notification-bell`, `theme-toggle`, `calendar-toggle`, `locale-switcher`, `announcements-link`, `messages-link`, `user-menu`, `preference-menu`) | `rounded-xl`/`rounded-full`, 44 px | 48 px bell, `rounded-md` triggers, `rounded-lg` menus with `rounded-md` items; profile chip `rounded-md` with a rounded-square (`rounded-lg`) initial tile in `primary-soft`/`brand`. |
| `school/student-avatar` | circle | rounded square: radius 8, 12 from 56 px. |
| Count badges (`bg-destructive ... text-white`, 8 places) | white text on the red fill (2.4:1 in dark) | `text-destructive-foreground` (passes in both modes). |

### Outside the components

Tests that pinned the old classes were updated (`console.test`, `marketplace.test`, `family-nav.test`, `type-tile.test`, `stat-tile.test`, `dialog.test`). `TILE_TONES` is used by `fees-ui` and `announcements/type-badge`, which therefore leave the legacy palette scales too. No page was edited.

## CLAUDE.md lines changed

- Web conventions, "UI primitives are shadcn/ui": the new rules (flat, radii by role, button sizes and variants, `Notice`, `Badge`, `Tabs`, `Table`, `text-brand`).
- "Signed-in shell": the active item is `bg-primary-soft text-brand font-semibold`, a brand icon, a 6 px row.
- "Forms and dialogs": inputs, selects and text areas are `rounded-md` and 48 px (was `rounded-xl` and 44 px) with the raised fill and the 1.5/2 px borders; dialogs `rounded-xl` with the 60 % scrim.
- "Platform console": soft-fill `PlatformNav` (was soft-pill).
- Mobile: new bullet "Shared components (new look, phase 2)"; "Tab bar look" uses `colors.brand`; "Headers and class page (U-44)": `TabHeader` is the plain header, no band.

## Tests and checks

| Command | Result |
|---|---|
| `npm run codegen:check` (`@school/design-tokens`, `@school/api-client`) | pass (`theme.css` regenerated for the tertiary colour; api-client unchanged) |
| design-tokens, i18n, validation, calendar, api-client: `lint`, `typecheck`, `test` | pass (design-tokens 153 tests with the new `tertiary` on `pressed` assertion; i18n 18; validation 73; calendar 212; api-client 6) |
| Web `lint` | pass, no warnings |
| Web `tsc --noEmit` | pass (about 9 minutes cold on this machine: 2,913 files, 10.9 M instantiations; not caused by this change) |
| Web `vitest run` | pass, 355 files, 4,193 tests (new: `components/ui/new-look.test.tsx` 27 tests, `lib/utils.test.ts` 4) |
| Web `npm run build -w school-web` (includes the type check and the CSP shell check) | pass, "723 prerendered shells checked, every inline script is allowed"; the generated CSS contains every new utility (`text-overline`, `bg-scrim`, `max-w-140`, `before:bg-danger-fill`, ...) |
| Mobile `lint` (`expo lint`), `tsc --noEmit` | pass |
| Mobile `vitest run` | pass, 301 files (2 skipped), 3,142 tests (new: `lib/theme/controls.test.ts` 41 tests; the a11y contrast test has four more pairs) |

Not run: `sizes --check` (the script does not measure anything on Next 16.4, see phase 1), a browser, the simulator or a device (no screenshots).


## Open questions for the owner

1. **Splash background** (`app.json`, `expo-splash-screen`, `#059673`) is still the old meadow green; the decision covered the notification colour only. Change it to the brand `#5B3BF0` (or to the page colour) in phase 3?
2. **Ghost buttons hug their label in the design**, but 450 call sites rely on the full-width default; I kept `fullWidth` true. Phase 3 should decide per screen (or switch the default for ghost).
3. **Web buttons with an explicit `min-h-11`/`h-11`** (about 60 call sites) stay 44 px instead of 48; a bulk removal is a phase 3 sweep.
4. **Tables inside cards** show two frames now (the table carries its own surface as in the design). Phase 3 should drop the outer card or use `Table` bare.
5. **Numbers right-aligned in the heading font** (web tables): the `TableCell` cannot know which cells are numbers; screens add `text-end font-heading tabular-nums` (a `TableNumberCell` helper could be added).
6. **Status pills** in the screens still use whatever `Badge`/`Tag` variants they chose (`destructive`, `secondary`, `default`); those now render as soft tones, which changes e.g. "default" from solid to soft brand. Check in the phase 3 review that no status relies on a solid fill.
7. **Mobile count badges** (bell, announcements) stay circles; the design's badge radius is 4 for labels, not counters. OK?
8. **No visual check** (browser, simulator, screenshots) was possible here: the work is checked by the unit tests, the contrast tests and the type checker only. A pass on a device and in the browser at 390 and 1440 px in both themes is needed before merging.
