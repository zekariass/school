# Concept 2 – brief for the checks per module

Concept 2 (pages `C2 03` … `C2 14`, ids in `docs/design/mobile/figma-state-c2.json`) is complete in Dark. Add a **checks section at the end of each page C2 03 to C2 13**, as Concept 1 did on its pages (look at Concept 1's section "CLASS checks: Light, Amharic, 200% text" on page `05 Classroom` 2:146 for the idea). Read `concept-2-brief.md` first (rules, gotchas, helpers); this file adds the check-specific method.

## Which screens (copy the source frames by name; ids are in the sections of figma-state-c2.json)

| Page | Screen A | Screen B |
|---|---|---|
| C2 03 Sign-in and onboarding | `AUTH-01 Sign in (phone) / Default` | `AUTH-02 Enter your code / Typing` |
| C2 04 Homes and navigation | `HOME-T1 Classes (teacher) / Default` | `HOME-G1 My children (guardian) / Default` |
| C2 05 Classroom | `CLASS-02 … / Default` | `CLASS-10 … / Form` |
| C2 06 Attendance | `ATT-01 … / Manager` | `ATT-01 … / Correct a record (sheet)` |
| C2 07 Learning | `ASG-04 … / Teacher reviews` | `QUIZ-03 … / In progress` |
| C2 08 Feed and portfolio | `FEED-01 … / Parent, Feed` | `PORT-03 … / Photo` |
| C2 09 Communication | `MSG-02 … / Default` | `CAL-03 … / Form` |
| C2 10 Family and fees | `FEE-02 … / Default` | `FAM-02 … / Report an absence (sheet)` |
| C2 11 Tutors: families | `TD-06 … / Profile` | `TD-06 … / Request a home lesson (sheet)` |
| C2 12 Tutors: tutor side and classroom | `TS-08 … / Balances and payouts` | `TS-03 … / New class (sheet)` |
| C2 13 Profile and settings | `SET-02 … / Set a password` | `SET-02 … / Change, with errors` |

## The three checks (Concept 2 is dark only in this phase, so there is no Light check)

Each page gets one section named `<page short name> checks: Amharic, 200% text, Android 360` placed below the page's last section, holding six frames in this order: A Amharic, A 200% text, A Android 360, B Amharic, B 200% text, B Android 360. Name them `<source frame name> / Amharic` (or `/ Text 200%`, `/ Android 360`). Above each frame put a short label (`<ID> Amharic`, `<ID> Text 200%`, `<ID> Android 360`) in `C2/Heading`, `text/secondary`, so labels never overlap.

**Two calls per page, never one:** call 1 clones the six frames into the new section (instance sublayers of clones are not loaded in the same call); call 2 loads the page (`await figma.setCurrentPageAsync(page)`) and edits them. Return the texts you need from call 1.

1. **Amharic** — translate interface text with the catalogs, never by guessing:
   - In call 1 return the distinct `characters` of every TEXT node in the Amharic clones, skipping icon glyphs (TEXT whose parent is an INSTANCE named `icon`, and the font family `Material Symbols Sharp`).
   - Save them as a JSON list in your scratchpad and run `python3 docs/design/mobile/tools/am_map.py <file>` (worktree `/Users/zekarias/Desktop/PROJECTS/school-wt-design`). It prints `{english: amharic}` for catalog strings only; sample data (names, dates, amounts, class names) stays as typed. Read the map and drop any entry that is clearly wrong.
   - In call 2 set each mapped text and apply the matching `C2 Ethiopic/<style>` text style (same name after the slash as the node's C2 style; load font `Abyssinica SIL` Regular). Abyssinica SIL is a stand-in for Noto Sans Ethiopic (single weight).
   - Then look at the screenshot: Amharic is longer; nothing may be clipped or overlap.
2. **200% text** — the app's caps (`apps/mobile/src/lib/a11y/font-scale.ts`): title styles (C2/Display, Title 1, Title 2, Numeral) ×1.5; Heading ×1.8; reading and control text (Body, Body strong, Callout, Label, Caption, Overline, Button, Button small) ×2; dense text in fixed cells (code slots, pills, chips, tab labels of feed tabs, badges) ×1.3. Scale `lineHeight` by the same factor. **Do not scale** the native chrome: `C2 Status bar`, `C2 Nav bar` title, `C2 Tab bar` (tab labels), `C2 Home indicator`. Setting fontSize on a styled text clears its style link: fine for check frames only.
   - Let the frame grow (it hugs, min 852); then `repin(frame)` so bars, sheets and the home indicator end at the bottom. A sheet frame grows to the sheet height.
   - Look at the screenshot critically and record every real reflow problem (a label that does not wrap, a button cut, overlapping rows, a bar that collides). Fix only problems of the **check frame's** construction (e.g. a fixed-height box you built); a problem that comes from a component is a finding: list it in the report with the component name, do not change the component.
3. **Android 360** — resize the clone to 360 wide (`frame.resize(360, frame.height)` then restore the vertical hug: `primaryAxisSizingMode='AUTO'`, `minHeight=852`), set absolute children (tab bar, bottom bar, sheet, scrim, home indicator) to width 360 and repin. Content that fills reflows. Record anything that clips or wraps badly.

## Contrast measurement (once, after all pages)

For the 22 source frames, measure the contrast of every visible TEXT node (skip icon glyphs) against the colour actually behind it (walk up the parents to the first solid fill; for text on a filled instance use that fill). WCAG AA: 4.5:1 for text under 18.66 px bold / 24 px regular, 3:1 for large text. Report the count of texts checked and every failure (frame, text, ratio). Do not change colours.

## Report back

Per page: the section id and the six frame ids; the Amharic strings left untranslated (not in the catalog: sample data is fine); the 200% findings (component and what happens) and the 360 findings; what you fixed in the check frames. Then the contrast result. Do not edit `figma-state-c2.json`, do not commit, never touch Concept 1 pages.
