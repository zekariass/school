# Concept 2 – brief for drawing a module

You draw one module of **Concept 2**, the alternative design of the School mobile app, in Figma. Concept 1 already shows every screen and state; Concept 2 redraws the same screens and states in a new visual language. Read this brief fully before the first call.

## Files and ids

- Figma file key `EsQasbTw6sp22toDsPTgC2`. Use the session id you are given on every Figma call.
- Load the skills `figma:figma-use` and `figma:figma-generate-design` (Skill tool) before the first `use_figma` call, and pass `skillNames: "figma-use,figma-generate-design"`.
- **Helpers:** `docs/design/mobile/figma-prelude-c2.js` (worktree `/Users/zekarias/Desktop/PROJECTS/school-wt-design`). Paste the whole file verbatim at the top of every drawing script, after `const PAGE='<your C2 page id>';`. Read its comments: they document every helper (screen, finish, section, sheet, alertOver, bottomBar, group, surface, block, grid2/fitGrid, btn/hug, field, notice, row, pill, chip, slot, avatar, badge, emptyI, entryTile, segmented, iconTile, tabHeader, mixed, spinner).
- Ids of C2 components and the first sections: `docs/design/mobile/figma-state-c2.json`. Concept 1 ids: `docs/design/mobile/figma-state.json`. The screen list with what each screen must show: `docs/design/mobile/README.md` (section 3, "Must show"), details in `docs/design/mobile/catalogue/`.
- Look at the finished first set to match it: pages `C2 03 Sign-in and onboarding` (73:13) and `C2 04 Homes and navigation` (73:14), components on `C2 02 Components` (73:12), the cover `C2 00 Cover` (73:10).

## Never

- Never touch Concept 1 pages (`00`–`15`) except to read them. Never use a Concept 1 variable, style or component in a Concept 2 frame (no `Latin/*` styles, no collections 2:76/2:103, no components outside page 73:12).
- Never invent copy. Every word comes from `packages/i18n/messages/en.json` (search it with python/jq; sample data such as names, classes, times and amounts may be taken from the Concept 1 frame). No section header, body line or button label that the app does not have. If a Concept 1 frame shows a sentence, check it against en.json and use the catalog's exact words.
- Never add or remove a feature, action, field or state. Same screens, roles, navigation, actions and states as Concept 1 (and the app). You may rearrange how information is presented.
- No country, currency or phone prefix (amounts without currency, neutral place names), no photographs, no realistic children, no mascot, nothing copied from ClassDojo. Picture placeholders are flat mock shapes.
- Never delete nodes you did not create. Never push or commit anything.

## How to work

1. **Read Concept 1 first** (read-only call): switch to the Concept 1 page of your module, list each section and its frames (names), and the visible texts of each frame (skip icon glyph texts: TEXT nodes whose parent is an INSTANCE named `icon`). Keep the output compact (truncate long texts, then look up full sentences in en.json). For layout questions read the screen's code in `apps/mobile/src` (the README row gives the route).
2. **Create your page** if it does not exist: name it `C2 <NN> <module name>` (for example `C2 05 Classroom`) and move it right after the last C2 page (`figma.root.insertChild(index, page)`). Set its background to `{r:0.043,g:0.047,b:0.063}`.
3. **Draw one screen per call**: all states of that screen ID that Concept 1 has (same state names, without Concept 1's Light, Amharic, 200% and Android check frames), then `await section('<ID> <Screen name>', frames)`. Frame names: `<ID> <Screen name> / <State>`. One section per screen ID, stacked down the page in the order of the README.
4. **Screenshot every section** right after drawing it (`get_screenshot` on the section id) and look at it critically: clipped or overlapping text, a bar or home indicator in the wrong place, empty boxes, wrong colours, uneven grids, anything that looks unlike the first set. Fix it, then screenshot again. A section is done only when its screenshot is clean.
5. When a pattern repeats across screens of your module (a roll row, a post card, a message bubble, a fee line...), **make a component** on page 73:12: name `C2 <Name>`, variants for its states, text properties for its texts, everything bound to C2 variables and C2/* styles, a `description`. After every `resize()` on an auto-layout component set the hugging axis back to `AUTO` (resize fixes it). Place it below the lowest node on that page with a label text above it (Inter Bold 20, colour {r:.69,g:.71,b:.76}, name `label`). Report its id.

## The Concept 2 visual language

- Frame 393 wide, min 852 tall, dark only. Side margin 12 (`inset/screen`): content is 369 wide. Gap 24 between blocks, 8 inside a block, 16 inside forms.
- **Tab roots** (Classes, Home, Feed, Points, Messages, Calendar, Profile) use `tabHeader(title,{subtitle,eyebrow})` as `o.header` and `o.tab:[role, tab]`. **Pushed screens** use `o.nav:'Back'` (or `'Close'` for modals) plus a bold `o.title:{title, subtitle, eyebrow}`; put the screen's own title in `o.title`, the nav title only when the app shows one in the native header and there is no big title.
- **Type:** Display 38 (sign-in and big moments), Title 1 30 (page titles), Title 2 24 (card and sheet titles), Heading 20, Body 17, Body strong 17, Callout 15 (secondary lines), Label 16, Caption 13, Overline 12 uppercase (section headers via `sect()`/`block()`), Numeral 34 (stats, totals, amounts that matter), Code 28.
- **Lists:** `group()` of `row()`s (icon tile, avatar or none, chevron), hairline dividers. Cards: `surface()`; a highlighted card gets an accent bar (`surface(name,12,'border/primary')`). Tile-like doors and classes go in a two-column `grid2()` + `fitGrid()`.
- **Buttons:** Primary for the main action (full width, at the end of the form or in a `bottomBar()` when it must stay in view), Secondary for the second action, Destructive for removals, Tertiary text links hug their label (`hug()`). Medium size inside cards and sheets.
- **States:** errors and offline are `notice()` (Danger, Warning...), empty lists `emptyI()`, loading `spinner()`, status words `pill()`.
- **Sheets:** `sheet(f,title,sub)` returns its content frame (dark 60% scrim, surface, radius 12 top). Native alerts: `alertOver(f,'Default'|'Destructive',{Title,Body,Cancel,Action})`.
- **Colour:** only C2 tokens. Violet `bg/primary` for primary actions and selection, `bg/primary-soft` tiles with `text/brand` icons, amber `bg/accent` only for student highlights, status tones with their soft backgrounds. Class colours are school data (fixed fill on the class mark, text black or white by contrast). No shadows, no gradients.
- Icons: Material Symbols Sharp names (the Android names the app passes), 24 in rows and buttons, 20 inline, 32 in empty states.
- Numbers that matter (points, totals, amounts, percentages, times of lessons) in Schibsted Grotesk (`Numeral`, `Title 2`, or the font of `Heading`), labels beside them in Caption/Overline.

## Gotchas (learned the hard way)

- Page context resets every call: the prelude switches to `PAGE`. Instance sublayers of nodes cloned in the same call are not loaded; clone in one call, edit in the next.
- `resize()` sets both sizing modes to FIXED: set `primaryAxisSizingMode`/`counterAxisSizingMode` back to `AUTO` where the node should hug.
- `layoutSizingHorizontal='FILL'` only after the node is appended to an auto-layout parent; `'HUG'` only on auto-layout frames and text.
- Material Symbols icons are TEXT nodes inside `C2 Icon` instances: when you restyle texts in a frame, skip texts whose parent is an INSTANCE named `icon`.
- A nested instance inside an instance cannot be resized by the API; use HUG.
- Absolute children (tab bar, home indicator, bottom bar, sheet, scrim) are placed by `section()`/`repin()` at the final frame height; call `repin(frame)` again if you change a frame's height later.
- Never call `figma.notify`. Return the ids of everything you create.

## Report back

When the module is done, reply with: the page id; for each screen ID its section id, number of frames and the state names; components created (name and id); every sentence you could not find in en.json and what you did; anything left undone and why; and the defects you found in your screenshots and fixed. Keep it short and factual.
