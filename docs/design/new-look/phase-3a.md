# New look, phase 3a: cross-cutting screen sweeps

Branch `design/new-look-screens`, stacked on `design/new-look-components` (phase 2, `phase-2.md`). Source of the design: `docs/design/mobile/concept-2.md` and `docs/design/web/concept-2-web-brief.md` (design worktree). Phase 3a makes the **mechanical changes the design asks for on every screen**; no screen is redesigned (that is phase 3b). Nothing in the backend, the API client or the catalogs changed.

## What changed

| # | Sweep | Where | Count |
|---|---|---|---|
| 1 | Mobile side margin 12 | `SCREEN_INSET` in `apps/mobile/src/lib/theme/layout.ts` (was 11). One constant: `Screen`, list content, bands and bars already read it (122 uses). `layout.test.ts` now asserts 12 and "369 pt on a 393 pt phone". No screen hard-coded the old inset (`paddingHorizontal: 20` appears only inside `ui/button`, which is the button's own padding). | 1 constant |
| 2 | Web page padding 12 px phone / 32 px desktop | every `<main id="main">` that carried `px-4` is now `px-3 md:px-8` (41 files: the family, student, tutor, calendar, messages, announcements, portfolio, quiz shells and the `(app)` pages with their own main); the two sidebar shells (`app-shell/school-shell`, `console/platform-shell`) go from `p-4 md:p-8` to `p-3 md:p-8`. `pageContainerClass` itself has no padding (it only sets the widths 1152 and 896 and the gap), so the padding lives in the mains; content stays left-aligned where it was. The site header keeps its own `px-3 sm:px-4`. | 43 files |
| 3 | 44 to 48 px controls | `h-11` / `min-h-11` removed from `Button`, `Input`, `Textarea` and `SelectTrigger` tags (a tag scanner that understands multi-line JSX, outside `components/ui`). `data-[size=default]:h-11` on the phone-country picker's trigger removed too. The four `Input ... className="h-11 rounded-xl"` of the console payment dialogs lost `rounded-xl` as well (radius 6 is the primitive's). | **291 tags in 166 files** (more than the estimated 60: the estimate counted lines, not tags) |
| 4 | One frame around a table | 57 `<div className="[overflow-x-auto] rounded-2xl border">` wrappers whose only child was a `Table` are gone (the `Table` carries its own bordered surface and scrolls itself; a script unwrapped them and re-indented, only when the table was the sole child). Three titled cards whose content was just a state and a table became a plain section with an `h2`: the class consent list (`school/consent-views`), the import preview (`school/import/import-columns` `PreviewTable`) and the attendance history (`attendance/attendance-history`). 43 files. | 57 wrappers + 3 cards |
| 5 | `TableNumberCell` | new in `components/ui/table.tsx`: a `TableCell` that is `text-end font-heading tabular-nums` (extra classes merge, e.g. `font-bold`). Test in `components/ui/new-look.test.tsx`. Used in the fee reports (arrears, cash book, collections, register, statement: 16 cells), the attendance reports (class report 7, period report 8, staff report 1) and the points report (3). Headers keep `text-end`. | 35 cells in 9 files |
| 6 | Ghost buttons hug their label | Mobile `fullWidth={false}`: 53 sites, chosen by label (a list in the script, not by role): "use a different number" / "resend code" (`verify`), "sign in with a code instead" (`password-sign-in`), the teacher link of the student code screen, every "show more" / "load more" button (about 35), the report actions (`mobile.moderation.action`, `personAction`, the announcement report), the fees "receipts" link and the push card's "later". Web `className="... w-fit"`: 15 sites (sign-in and invitation links: resend, change number/contact, "use another"; the student-code teacher link; the report buttons of tutor inquiries, library, group enrolments, lessons, announcements, portfolio items, reviews and feed comments). The default of the component is unchanged. | 53 mobile, 15 web |
| 7 | Badge defaults | 10 `<Badge>` without a variant were reviewed. Labels that are only tags stay soft brand (grading period/overall tag, default scheme, default template, default bell schedule, plan code, "today"). Statuses that relied on the old solid fill got a tone: tutor "verified" and school "current year" (`success`), quiz "waiting" for grading (`warning`), import row "applied" (`success` for created/updated, `secondary` for unchanged/skipped). The ~57 `secondary` / `destructive` badges now render as raised grey and soft red with a dot, which is the intended status look; I did not change them. | 4 sites |
| 8 | Mobile feed post inline bold | `feed/post-card.tsx`: the headline face is `theme.text('button').fontFamily` (Inter Bold, Noto Sans Ethiopic Bold in Amharic) instead of the heading face (Schibsted Grotesk). `typography.test.ts` asserts the names and that the file no longer takes the heading family. | 1 site |

CLAUDE.md: one sentence added to the web UI-primitives line (48 px, page padding, `Table` is its own frame, `TableNumberCell`, link-like ghost buttons, mobile inset 12).

## What I left alone (and why)

- **44 px overrides that stay**: `size="sm"` and icon buttons, `h-auto min-h-11` rows, and every non-control element (links, labels, row buttons: about 330 `min-h-11`/`h-11` remain in `components` and `app`). 44 px is the documented minimum target in CLAUDE.md, and a `sm` button is 40 px by itself.
- **`rounded-full` on a few web feed buttons** (`class-feed-tab`, `school-feed-view`, `family-feed`, `pinned-announcement`, `post-card`): a per-screen shape, phase 3b.
- **Cards that hold a table and other content** (points sections with a donut and timeline, support session cards, import mapping) keep their card: the card frames a group, the table inside is not the only content.
- **Other ghost buttons** (cancel, back, retry, sign out, row actions: about 250 mobile, 85 web) keep their full width / default placement; whether "Cancel" under a form hugs or stretches is a per-screen decision.
- **Splash background** (`app.json`, `expo-splash-screen`, `#059673`): untouched, see open questions.
- **Site header padding** (`px-3 sm:px-4`) is not part of the page container; at desktop the page content is 32 px from the edge and the header content 16 px.

## Checks

| Command | Result |
|---|---|
| `npm run lint -w school-mobile`, `npm run typecheck -w school-mobile` | pass |
| `npm run test -w school-mobile` | pass, 301 files (2 skipped), 3,143 tests (20 skipped): one more than phase 2 (the post-card font test) |
| `npm run lint -w school-web` | pass |
| `npx vitest run` in `apps/web` | pass, 355 files, 4,194 tests (one more: `TableNumberCell`) |
| `npm run typecheck -w school-web` | pass |
| `npm run build -w school-web` (type check and CSP shell check) | pass, "CSP: 723 prerendered shells checked, every inline script is allowed" |

No package other than the two apps was touched (design-tokens, i18n, validation, calendar, api-client unchanged); `codegen` is not affected. Not run: a browser, a simulator or a device, so no screenshots (see open questions).

## Open questions for the owner

1. **Splash background** `#059673` in `app.json` is still the old meadow green. Brand `#5B3BF0`, or the page colour `#F5F6F8`? (Phase 2 asked the same; left as is.) **Decided (owner, 27 December 2026): brand purple `#5B3BF0`.**
2. **Site header padding** (16 px at desktop) against the 32 px page padding: align the header to 32 px as well?
3. **"Cancel" and "Back" ghost buttons** under forms (about 100 sites): hug and left-align like the link-like ones, or keep them full width? Decide the rule once, then it is another sweep.
4. **Mobile 44 px chips and `size="dense"`** were out of scope; the web `size="sm"` (40 px) buttons still carry `min-h-11` where a screen asked for it. Keep that, or move the 32 sites to 40?
5. **Tables with their own title inside a card** (points, support): convert to the sectioned form too in phase 3b?
6. **Status badges**: the `secondary` badge (now grey) is used for a few real statuses ("archived", "needs decision", "ends soon"); phase 3b should give those a tone.
7. **No visual check** in a browser or on a device: the sweeps are verified by the type checker, the unit tests and the build only. A pass at 390 and 1440 px, light and dark, is needed (especially the unwrapped tables and the three card-to-section pages, and any page whose `main` is not one of the 41 changed, e.g. pages inside `AuthStage`).
