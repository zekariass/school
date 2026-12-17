# UX-tutoring-web: web tutor marketplace polish (as built, December 2026)

Branch `ux/tutoring-web`, web only (the phone is another agent's slice). Follows a UX review of the tutor directory, profile, group classes and hub against a
competitor's marketplace (a benchmark only: nothing of its brand, copy or look). No API change, no migration, no new endpoint, no switch. Rules kept: a search is
sent by a button and counted, cards show only what the API sent, nothing about a search, a tutor or a class goes into an address, storage, a title, a toast or a log.

## What changed

1. **Bar at the foot of a phone screen** (`components/tutoring/panel-action-bar.tsx`). `lg:hidden print:hidden`, padded by `env(safe-area-inset-bottom)`; shows "From X" (the
   existing `tutoring.price.from`, the lowest individual online price the API sent) and one button that scrolls to the panel and focuses it (`goToPanel`: `scrollIntoView`
   with `behavior` `auto` under `prefers-reduced-motion`, then `focus({ preventScroll: true })`; no hash, no router). The panel is the `aside` with
   `id="action-panel" tabIndex={-1} scroll-mt-24`. The bar steps aside (an `IntersectionObserver`) while the panel itself is on screen, so it never covers the panel's buttons;
   the page gets `ACTION_BAR_PAGE_PADDING` so nothing is hidden at the end. Tutor profile: "Book a lesson" for an online service, else "Request a home lesson" (home-only
   tutor, no price), none for a tutor with no panel. Group class page: "Select a weekly time" with the price per class (not for a class at a place, none without a weekly time).
2. **Directory filters.** `FilterFooter` (`components/tutoring/filter-footer.tsx`) is a sticky footer of the rail (desktop) and of the folded panel (phone): Search with the
   number of set filters ("Search (3)", words count as one, same number on the Filters toggle) and Clear. Used by the directory and the group filters. The directory's filter
   state moved to the page (`use-filters.ts`, `useDirectoryFilters`) so a chip can empty its field. Chips (`search-chips.tsx`, pure ids/removal in `lib/tutor-directory/chips.ts`)
   are built from **the search that was sent**, never from what is typed since; removing one runs the same counted search again without it, exactly as the group page
   already did (a chip is the person's own press), and takes the filter out of the form too. The group page renders its chips through the shared `ActiveFilterChips`
   (the old `Removable`/`AgeChip` are gone). After a search the results heading (`tabIndex={-1}`) takes focus on a phone (below `lg`, where the form folds) and always after a chip
   removal, and a polite `role="status"` line (screen-reader only) says "Tutors shown: N" / "Classes shown: N" (the number loaded, not a total; nothing for zero, the
   empty notice speaks) (`use-results-announcement.ts`).
3. **Cards and ordering.** `activeWeek` is no longer shown on a card. `OrderingNote` is one compact line: the factors inline (shortened wording), then the no-paid-placement
   sentence when the API says `paidPlacement: false`. `TutorCard` takes `headingLevel` (default `h2`, saved page; the directory passes `h3` under the results' `h2`).
4. **Profile.** Bio folds to six lines behind Read more / Show less (`aria-expanded`, `aria-controls`) when `bioNeedsFold` (more than 360 characters or more than six lines; a
   guess from the text because the server cannot measure). The rating in the header is a button (`RatingSummary onOpenReviews`) that scrolls to and focuses the reviews card
   (`PROFILE_REVIEWS_ID`; no hash). "Places" is left out unless the tutor lists a place, teaches in person or has a HOME service (`showsPlaces`). "Usual weekly times" is hidden
   while a booking panel is on the page (`showAvailability`); the tutor's own preview (`ProfileView` in `preview-card.tsx`) keeps everything.
5. **Group class card times.** The card's weekly-time chips lead to `enrolHref(classId, sectionId)` (the API's card carries the weekly time's `id` and `seatsLeft`); a full
   time, or one without an id, is plain text. `GroupClassCardModel.nextTimes` is now `{ label, sectionId, full }[]`.
6. **Buttons.** The confirm and enrol "Next" says what it does ("Hold this time and continue to payment" / "Hold my place and continue to payment"). The pay confirmation and the
   payment flow are untouched.
7. **Copy** (see the list in the PR/report): the "nothing is booked or paid" note is true for both kinds of tutor; the time hints say which zone the API applies; clearer labels;
   shorter subtitle and notes; My lessons' empty state has a second action to Group classes; the class "About" facts no longer use the same icon twice.
8. **Tutor hub tabs** are one row that scrolls sideways below `md` (it wraps again from `md`); triggers stay 44 px.

## Decisions

- **Time zone of the "Day and time" filters (read from the backend).** The directory compares the window with the tutor's weekly availability rows
  (`TutorDirectoryService`: `av.start_time < :timeTo and av.end_time > :timeFrom`, wall-clock times in the tutor's own zone, no conversion), so the directory copy "the tutor's own time"
  was true and is now explicit about the zone. The group search compares `s.start_time` (the weekly time's wall-clock in the class's own zone, `GroupDirectoryService`), so the
  group filter's old hint "Times are in your time zone" was **wrong**; it now says the class's own zone and that the cards show the viewer's time.
- **Years of experience** is "{years}-year experience": the key is shared with the phone and a plural form is not allowed there, and "{years} years' experience" would read "1 years'".
- **Chips come from the sent search** (not the draft) in the directory; the group page's chips still come from its draft, as before (not changed, to keep that page's behaviour).
- **Chip removal re-searches** because the group page already does and a chip is a button; it is one counted search per press, never automatic.
- Removed keys: `tutorDirectory.activeWeek` (no user left), `tutoring.groups.activeFilters` and `removeFilter` (replaced by `tutoring.filterChips.*`); the phone read none of them.

## Not done, and what could not be checked

- Nothing skipped. Not checked in a real browser (no device here): the sticky footer's behaviour inside the page's scroll container, the bar over iOS Safari's toolbar, and focus
  landing after a search are covered by source and render tests only.
- A bio shorter than the threshold but wide on a phone may still run past six lines (no measuring); it is then clamped by nothing and shown whole, which is harmless.
