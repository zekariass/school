# MK: narrower side padding on every phone screen (20 to 12 to 11 points)

Phone only, no API, catalog or migration change.

- The space between content and the left and right edge of the phone is one constant, `SCREEN_INSET` in `apps/mobile/src/lib/theme/layout.ts`:
  11 points: the 20 (`spacing[5]`) it was, less 40% (12), less another 10% (10.8, rounded to a whole point). The shared `Screen` (`components/ui/screen.tsx`) uses it, and so does every screen that sets
  its own edge: list content, the messaging inbox, the feed (list, header, tabs and the posts that bleed to the edge), compose forms, the
  class attendance and points screens, the exam and quiz runners, the booking bar and the tutor inquiry screens (39 files).
- A whole-box `padding: spacing[5]` on a screen keeps its 20 points above and below and narrows only the sides.
- Not changed: the inner padding of cards, banners and sheets (`Card`, `ClassBanner`, balance card, `Sheet`, the timer panel), padding of chips,
  buttons and message bubbles, and the vertical space. The Back button in a stack header is drawn by the system navigation bar and keeps its own inset.
- Guard: `lib/theme/layout.test.ts` fails when a screen edge is written as `spacing[5]` again (only `Sheet` and the timer panel are exempt).
- Checked on the iOS simulator (My classes, Messages, class 5A): content, bands and cards share one edge (checked at 12 points, before the last 10%). Not checked: Android, the
  light theme, large text, and every other screen one by one.
