# Phone screen polish: tutor list, My lessons, family home (13 Dec 2026)

Owner-requested design pass on three phone screens, checked on the iOS simulator against the marketplace demo. Layout only: every
control still comes from the API's flags, nothing new is fetched, stored or derived.

- **Tutor list** (`components/tutor-directory/tutor-card.tsx`): a compact card, about three tutors per screen. Header: a 52 pt
  photo, the name with the VERIFIED seal (`VerifiedSeal`, labelled for screen readers), the rating, the starting price; the heart
  at the end. Then the headline in two lines, subjects as brand-tinted tags (before, they looked like languages), the kinds of
  lesson as icon-only tags (`Tag iconOnly`, the word is the spoken label), and one line with the years of experience, days and
  areas (languages are on the profile, with their level). "Not accepting new learners" shows only when so. The whole card opens the profile (for screen readers the card
  is not one element: the name is the link and the heart its own button); the card's buttons are gone ("Choose tutor", whose key
  is removed, and "Message tutor": the profile has the booking bar and the contact section). The "how results are ordered"
  explanation is folded under one line (`index.tsx`, still the API's factors in its order, including "nobody can pay to be shown
  higher").
- **Tutors area frame**: the band shows on "Find a tutor" only (the other segments go straight to their content under the
  screen title); the segment row scrolls the active pill into view.
- **My lessons** (`components/lessons/my-lessons-view.tsx`): each row has a tile with the weekday and time (calendar-free, in
  the viewer's zone), a "Today"/"Tomorrow" tag (`lessonDayLabel` over `dayLabelOf` in `lib/lessons/rules.ts`, civil date in the viewer's zone, only
  for a lesson that can still happen: HELD, CONFIRMED or IN_PROGRESS, never an expired, cancelled, refunded, disputed or
  completed one; tested in `day-label.test.ts`), and under it Join when open or "You can join from ten minutes before the start". The reference stays
  in the row's spoken label and on the lesson. The child filter has an "All children" chip.
- **Family home** (`app/(guardian)/home.tsx`, `components/family/child-card.tsx`): an open consent decision is a warning row
  (`NeedsAnswer`) that says what it is and leads to it, on the screen and per child; the child card shows "Linked as Mother"
  instead of a bare "Mother" under the child's name, classes as tags, and "See points" as a small button beside the name. The
  tutor entries use the new `quiet` style of `EntryCard` (the teacher's own tutor-services entry stays prominent).
- New UI primitive `Tag`/`TagRow` (`components/ui/tag.tsx`): a read-only pill (neutral or brand tint, optional icon), theme
  tokens only.
- Removed catalog key: `mobile.tutoring.choose`. New catalog keys: `mobile.lessons.list.today|tomorrow|allChildren`, `mobile.family.linkedAs` (English and an Amharic draft that
  needs native review).

Not done: a "Today" strip on the family home (it would need the bookings query there), Android check, a light-theme check.
