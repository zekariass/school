# New look, phase 1: foundations

Branch `design/new-look-foundations`. Source of the design: `docs/design/mobile/concept-2.md`, `figma-state-c2.json` (`lightPalette`) and `docs/design/web/concept-2-web-brief.md` in the design worktree. Phase 1 changes **tokens, fonts and the mobile type scale only**; no component or screen is restyled (phases 2 and 3). The apps look different already, because every component reads the tokens: that is the point of a foundation, and it also means the screens are now a mix until phase 2/3 (see "Known gaps").

## What changed

| Area | Change |
|---|---|
| `packages/design-tokens/src/tokens.ts` | New role colours (light and dark), 13 new roles, radii 4/6/8/12, flat shadows, control heights and border widths, font stacks (Inter, Schibsted Grotesk, Noto Sans Ethiopic), `typeScale` (the `C2/` text styles). Legacy `palette` scales kept (components still use `bg-meadow-100` etc.; phase 2/3 move them to the soft tones). |
| `scripts/build-css.ts`, `generated/theme.css` | Generated: new colour variables (`--raised`, `--brand`, `--primary-soft`, ...), `--font-heading`, and the named styles as Tailwind text utilities (`text-title1`, `text-body`, `text-overline` ... with line height, weight and tracking). |
| `contrast.test.ts`, `tokens.test.ts` | Every relevant pair at AA in light and dark (see below); tests for the new values. |
| Web `layout.tsx`, `globals.css` | `next/font` loads Inter and Schibsted Grotesk (variable, Latin) instead of Nunito, keeps Noto Sans Ethiopic; `--font-heading`; `h1`..`h4` use `font-heading font-bold`; `--radius` is `var(--radius-lg)` and the `calc()` overrides are gone, so Tailwind `rounded-sm/md/lg/xl` are 4/6/8/12. |
| Web, 192 files | Mechanical `text-primary` to `text-brand` (see "Decision" below). |
| Mobile fonts | `@expo-google-fonts/inter` (400, 500, 600, 700) and `@expo-google-fonts/schibsted-grotesk` (700, 800) replace Nunito in `app.json` and `package.json`; Noto Sans Ethiopic gains Medium (500). iOS PostScript names were read from the font files (`Inter-Regular`, `SchibstedGrotesk-ExtraBold`, `NotoSansEthiopic-Medium`, ...). |
| Mobile type | `lib/theme/typography.ts`: variants `display`, `title` (Title 1), `title2`, `heading`, `body`, `callout`, `label`, `caption`, `overline`, `button` from `typeScale`; headings Schibsted Grotesk, text Inter, Amharic Noto Sans Ethiopic (script of the language, with +0.1 leading as before); overline is uppercase with +8% tracking. `lib/a11y/font-scale.ts` has caps for the new variants. `ui/text.tsx`: `tone="primary"` now paints `brand`, new `tone="tertiary"`, headings (`display`, `title`, `title2`, `heading`) get the header role. `theme.cardShadow` is `undefined` while the look is flat. |

## Token mapping (old to new)

Names of the shadcn-style roles are unchanged.

| Role | Light old | Light new | Dark old | Dark new |
|---|---|---|---|---|
| background | #F8FAFC | #F5F6F8 | #020617 | #0B0C10 |
| foreground | #0F172A | #0E1116 | #F8FAFC | #F5F6F8 |
| card, popover | #FFFFFF | #FFFFFF | #0F172A | #14161C |
| primary | #7C3AED | #5B3BF0 | #A78BFA | #6C4BFF |
| primaryForeground | #FFFFFF | #FFFFFF | #020617 | #FFFFFF |
| secondary (was yellow) | #FCD34D | #EEF0F4 (raised) | #FBBF24 | #1C1F27 (raised) |
| secondaryForeground | #0F172A | #0E1116 | #020617 | #F5F6F8 |
| muted | #F1F5F9 | #EEF0F4 | #1E293B | #1C1F27 |
| mutedForeground | #475569 | #4A5160 | #94A3B8 | #B0B6C3 |
| accent (soft brand) | #EDE9FE | #ECE8FF | #4C1D95 | #211A45 |
| accentForeground | #5B21B6 | #4A2DD6 | #EDE9FE | #AE9BFF |
| destructive | #B83A28 | #B91C1C | #FC8370 | #FF6B6B |
| destructiveForeground | #FFFFFF | #FFFFFF | #020617 | #0B0C10 |
| success / warning / info (text tones) | #047860 / #B45309 / #0369A1 | #13703F / #8A5300 / #155FA8 | #34D3A4 / #FBBF24 / #38BDF8 | #3DD68C / #FFB547 / #5AB4FF |
| border | #E2E8F0 | #E1E4EA | #1E293B | #2D313C |
| input (control border) | #64748B | #7F8796 | #64748B | #6F7687 |
| ring | #8B5CF6 | #5B3BF0 | #A78BFA | #8F75FF |
| pointsPositive, pointsNeedsWork | unchanged (meadow 500, coral 500; dark meadow 400, coral 400): green and warm, dark text, never brand or red | | | |

New roles (same name in both modes): `raised`, `pressed`, `primaryPressed`, `primarySoft` (= `accent`), `brand` (brand-coloured text and icons, = `accentForeground`), `successSoft`, `warningSoft`, `dangerSoft`, `infoSoft`, `borderStrong`, `tertiaryForeground` (third text level), `highlight` and `highlightForeground` (amber, student highlights only), `successFill`, `warningFill`, `dangerFill`, `infoFill`, `neutralFill` (dots, progress, icons), `scrim`. Light values come from `lightPalette` in `figma-state-c2.json`; dark values from the list in the task (the JSON has no Dark values). Dark fills and the dark `neutralFill` are not in the Figma notes: they are the dark text tones (neutral = tertiary text), see open questions.

Other tokens: radii `sm 4, md 6, lg 8, xl 12, 2xl 12, full` (was 8, 12, 16, 20, 28; web's effective scale was 8/10/12/16 through `--radius: 0.75rem`), plus `radiusRoles` (`tag 4, control 6, card 8, sheet 12`); `controlHeights` (56 / 48 / 40); `borderWidths` (1 / 1.5 / 2); `minTouchTarget` stays 44 (the CLAUDE.md accessibility rule); `shadows` are `none`.

## Decision: `text-primary` became `text-brand`

The dark primary (#6C4BFF) is a button fill with white text (5.1:1). As text on the dark page it is 3.8:1, so the old rule "`text-primary` for links, ghost buttons and active items" would have broken AA in dark. The design's brand text colour is `brand` (#AE9BFF dark, #4A2DD6 light, 6 to 8:1), so every `text-primary` in `apps/web` (not `text-primary-foreground`) is now `text-brand`, in its own commit. Mobile: `Text tone="primary"` paints `brand`; the 47 uses of `tone="primary"` follow through that change; about 190 other places in mobile code write `color: colors.primary` (text or icon) and were left for phase 3 (see below).

## Contrast

`packages/design-tokens/src/contrast.test.ts` (153 tests with `tokens.test.ts`) checks, in light and dark:

- 4.5:1 text: foreground, card, popover, muted, primary-foreground on primary and primary-pressed, secondary, accent, destructive, highlight pairs; `brand`, `destructive`, `success`, `warning`, `info` on page and card; all four text levels (foreground, muted, tertiary, brand) on page, card and raised; brand, status and body text on every soft background; foreground, muted and brand on `pressed`; tinted surfaces (`primary/5`, `/10`, status `/10`) with their own text.
- 3:1 non-text: input border on page, card and raised; focus ring on page, card, raised and muted; primary and destructive fills; the five status fills on page and card; primary against primary-soft.
- Hairlines (`border`, `borderStrong`) are asserted to stay quieter than a control border (they are decorative).

**No colour value had to be adjusted**; every Figma value passed as given. One exception to report: **light `tertiaryForeground` (#626A78) on `pressed` (#E2E5EB) is 4.3:1**, so the third text level is not asserted on `pressed` (only on page, card and raised, as the design notes say). Mobile `src/lib/a11y/contrast.test.ts` got the new pairs (brand text, tertiary, soft tones, fills, pressed button, highlight); its `KNOWN_DEBT` list is unchanged and still asserted to fail (light needs-work caption on a card, the two light points bubbles on the page). `lib/theme/contrast.test.ts` (`readableOn`) passes unchanged.

## Fonts and payload

Web (`npm run build -w school-web`, fonts fetched from Google at build time):

| File | Size |
|---|---|
| Inter variable, Latin (preloaded) | 48,260 B |
| Schibsted Grotesk variable, Latin (preloaded) | 46,864 B |
| Preloaded for a first paint | 95,124 B (about 93 KB) |
| Latin-ext, Cyrillic, Greek, Vietnamese files of Inter, Latin-ext of Schibsted | 10 to 85 KB each, fetched only when a character needs them (`unicode-range`) |
| Noto Sans Ethiopic (unchanged, not preloaded) | 198,028 B + two small Latin files |

The previous Nunito Latin preload was roughly 35 to 39 KB (read from an earlier build in the main checkout, approximate), so the first-paint font weight rises by about 55 to 60 KB. Both new faces are variable, so all weights come from one file each (no per-weight files); I did not list weights. Generated CSS: `3bipnzklbjitq.css` 124,803 B raw. `font-display: swap` with next/font's size-adjusted fallbacks is unchanged.

`payload-budget.json` measures first-load **JavaScript** per route, which this phase does not change (class-name swaps only), and the budget was **not touched**. However `npm run sizes -w school-web -- --check` prints "No route was measured" on this tree: `scripts/route-sizes.mjs` expects `page_client-reference-manifest.js` as `... = {json}`, and Next 16.4.6 now writes a compact script (`const p0 = ...; const m = {...}`), so the JSON match fails silently. This is independent of my change (I did not touch the script or Next); the script needs a fix in its own change. Until then the budget check is not effective.

Mobile: the embedded fonts are now Inter 4 files (~343 KB each as TTF), Schibsted Grotesk 2 files (~101 KB each), Noto Sans Ethiopic 5 files instead of 4, minus 4 Nunito files. Native app size grows by roughly 1.4 MB of TTF (Inter static files are large); a variable font or subsetting would cut that (open question).

## Checks run

| Command | Result |
|---|---|
| `npm run lint / typecheck / test -w @school/design-tokens`, `codegen:check` | pass (153 tests) |
| `npm run typecheck`, `lint`, `test -w school-web` | pass (353 files, 4161 tests) |
| `npm run build -w school-web` (includes the CSP shell check) | pass, "723 prerendered shells checked" |
| `npm run typecheck`, `lint`, `test -w school-mobile` | pass (300 files, 3093 tests, 20 skipped) |
| `npm run codegen` | no diff after the commit (`api-client` unchanged) |
| `sizes --check` | not effective, see above |

Not done: no run in a browser, simulator or device (no screenshots), no native prebuild, so the font family names on iOS and Android are derived from the file name tables and from the way the old Nunito entries were derived, and should be confirmed on a device build. No Amharic check on a device.

## Known gaps for phases 2 and 3

- **Web:** components still carry their old shapes (`rounded-full` buttons and chips, `h-9/h-10` controls, `shadow-*`, `bg-secondary` used as the old yellow secondary button, which is now raised grey). Tone tiles (`bg-meadow-100`, `text-sky-700`, `bg-grape-900` ...) still use the legacy palette scales, which keep their old colours (so "grape" is no longer the brand colour). Dark `text-brand` replaces text uses; `fill-primary`, `border-primary`, `ring-primary` are graphics and pass 3:1.
- **Mobile:** about 190 uses of `color: colors.primary` (text or icon) will read 3.8:1 on the dark page until they use `colors.brand`; components still use `radii.full`, `radii.xl`, `radii['2xl']` (now 12 or circle), `minTouchTarget` heights and the old `label`/`caption` assumptions (e.g. `feed/post-card.tsx` takes `theme.text('heading').fontFamily` as "bold" and now gets Schibsted Grotesk Bold for inline bold text: switch it to the Inter Bold face in phase 3). The Android notification colour `#059673` in `app.json` is the old meadow green. The tab bar picks up tokens through `useTabBarProps` (not edited).
- `TextVariant` `title` is Title 1 (30/36 Bold, was 30 ExtraBold in Nunito); existing screens keep their variants and change size and face only.

## Open questions for the owner

1. **Dark fills** (`successFill` etc., `neutralFill`) are not in the Figma notes: I used the dark text tones and `#8A91A0` for neutral. Confirm or send the Dark values.
2. **Light tertiary on pressed is 4.3:1** (design value). Darken `tertiaryForeground` to about #5D6573, or never place tertiary text on a pressed row?
3. **`secondary`**: the design maps it to the raised grey (done). Web's `Button variant="secondary"` and badges that were yellow become grey now; is that wanted before phase 2 redraws them?
4. **`text-primary` to `text-brand` sweep** on the web: accepted in this phase, or should it wait for phase 2 (the cost of waiting is 3.8:1 link text in dark)?
5. **Mobile font size**: embed static Inter files (current, ~1.4 MB) or move to variable fonts / a subset?
6. **`radii.full`** stays for circles (avatars, dots, progress); capsule buttons and chips are a phase 2/3 change per component.
7. `route-sizes.mjs` needs a fix for the Next 16.4 manifest format; should I do it in a separate change?
