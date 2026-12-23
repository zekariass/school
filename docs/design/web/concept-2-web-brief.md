# Website in the new look (Concept 2) – brief for drawing

> **Superseded in part (2026-12-23):** the website now follows the soft look (see `../mobile/concept-2.md`, "Update: the soft look"): capsule buttons, chips and tabs, Nunito headings, cards radius 20, tables 16, dialogs 28, pale second buttons. The radii and "no capsules" rule under Layout below describe the first, sharper drawing.

The mobile app's new visual language ("Concept 2", pages `C2 00` … `C2 15` in the Figma file) now extends to the website (`apps/web`). We draw the website's **page types, shells and about 30 example pages**, in **Light and Dark**, not all 241 pages; the code then follows through shared tokens and components. Read before the first call:

1. `docs/design/mobile/concept-2-brief.md` — rules (copy only from `packages/i18n/messages/en.json`, no invented features, no country/currency literals, no photos or realistic children, C2 assets only), the helpers file `docs/design/mobile/figma-prelude-c2.js` and the Figma gotchas. Everything there applies here; the mobile `screen()`/`section()` helpers are for 393 px phone frames — for web frames build the desktop frame yourself (see below) but reuse the prelude's token helpers (`paint`, `fill`, `stroke`, `bind`, `rad`, `txt`, `V`, `H`, `add`, `T`, `btn`, `field`, `notice`, `pill`, `chip`, `avatar`, `badge`, `sect`, `emptyI`, `group`, `surface`).
2. `docs/design/web/README.md` — the website inventory: shells, building blocks, page types and the 30 example pages with their routes, sections, states and copy namespaces.
3. Look at the finished mobile pages with `get_screenshot` (e.g. `C2 04` HOME sections, `C2 10` FEE-02, `C2 09` MSG-02) — the web must read as the same product.

Figma file key `EsQasbTw6sp22toDsPTgC2`; use the session id you are given on every call; Figma writes strictly sequential.

## Themes

The `C2 Color` collection (VariableCollectionId:73:15) has two modes, **Dark** and **Light** (ids in `docs/design/mobile/figma-state-c2.json`, `colorModes`). Build every web page frame in **Light** (the website's default): `frame.setExplicitVariableModeForCollection(collection, lightModeId)` on the page frame right after creating it. When a page is finished, clone it next to itself and set the clone's mode to Dark; name them `… / Light` and `… / Dark`. Fixed colours are only for mock content (pictures, provider pages, class colours as school data).

## Web layout

- **Frames:** desktop 1440 × min 1024 (hugging height); phone 390 wide (one phone frame per shell, not per page).
- **Shells** (see README §1): marketing; auth stage (brand panel + form card from `lg`); signed-in bar (`SiteHeader`/`AppHeader`, height 64, brand left, navigation, bell, profile chip; family/student pills as a scrolling row); school workspace (sidebar 256 wide on `bg/surface` with a hairline right border, grouped navigation with Overline group labels, items 44 tall with 20 px icons, active item `bg/primary-soft` + `text/brand` + Semi Bold; content area with a top bar); platform console (same frame as the workspace, "Platform console" tile).
- **Content:** left-aligned, never centred (`pageContainerClass`): wide pages max 1152, narrow 896; padding 32 at desktop, 12 on phone (same side margin as the mobile app). Section gap 32, block gap 16.
- **Page header** (web `PageHeader`): 40 px icon tile (`bg/primary-soft`, section icon in `text/brand`), Title 1 (30/36 Schibsted Bold), optional subtitle (Callout `text/secondary`), actions right (Primary/Secondary, Medium size).
- **Type:** the C2/* styles as on mobile; tables and dense lists use Callout (15) and Label (16); the landing hero uses Display at 56/60 (set fontSize on that instance only).
- **Controls:** 48 px (C2 Button Medium, fields) by default on the web, 40 px (chips, filters, table actions), 56 px (Large) only for the main action on auth pages and phone frames. Radius 6 for controls, 8 for cards and tables, 12 for dialogs and sheets. No pills shaped like capsules, no shadows; surfaces step canvas → surface → raised with hairline borders.
- **Tables:** container `surface` radius 8 with a hairline border; header row `bg/raised` with Overline labels; rows 56 tall, hairline dividers, numbers right-aligned in Schibsted Grotesk; row hover `bg/pressed`; on a phone a table becomes a list of rows (the app has no phone fallback today: draw it as the proposal).
- **Dialogs:** `FormDialog`/`ConfirmDialog` as a 560 wide surface, radius 12, Title 2 + close button (44 px, `bg/raised`), fields 48 px, footer actions right; 60% black scrim.
- **Stat tiles:** Overline label, Numeral value (34/38), Caption trend/hint; on `surface`.
- **Empty / error / not available:** the C2 Empty state and Notice components, same words as the app.

## Components

Make web components on the page `C2 W01 Web foundations and components` (create it) when a pattern repeats: Sidebar nav item (Active Yes/No), Sidebar group, Top bar, Web page header, Stat tile, Table header cell / Table row (variants for text, number, status, actions), Filter bar, Line tabs (tab item Active Yes/No), Form card (numbered), Dialog, Segmented tabs, Pagination ("Load more"), Toolbar. Names `C2 Web <Name>`, bound to C2 variables and C2/* styles, with descriptions; after every `resize()` restore hugging axes. Reuse mobile C2 components (buttons, fields, notices, pills, chips, avatars, empty state, list rows) — do not redraw them.

## Pages, sections and naming

Pages after `C2 15 Flows`: a divider `———— Concept 2 · Website ————`, then `C2 W01 Web foundations and components`, `C2 W02 Public and sign-in`, `C2 W03 School workspace`, `C2 W04 Calendar, messages, feed, portfolio`, `C2 W05 Family and student`, `C2 W06 Tutoring`, `C2 W07 Platform console`, `C2 W08 States and dialogs`. Background of every page {r:0.043,g:0.047,b:0.063}. One section per example page (`W<nn> <route title>`), frames `W<nn> <title> / <state> / Light|Dark`, a state label above each frame (C2/Heading, `text/secondary`), sections stacked down the page.

## Quality

Screenshot every section and fix what looks wrong (clipped or overlapping text, misaligned columns, empty boxes, contrast). Light and Dark must both read well. Copy from en.json only (report what you could not find). Return all ids. Do not edit repository files or commit; do not touch Concept 1 pages or the mobile C2 screens.
