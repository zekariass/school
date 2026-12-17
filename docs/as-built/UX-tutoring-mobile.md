# UX pass on the phone's tutor marketplace (branch `ux/tutoring-mobile`)

Scope: `apps/mobile` and the `mobile.*` keys of `packages/i18n`. No API change, no web change, no new dependency. Written from a UX review
against a competitor (benchmark only). Not run on a simulator or device: checked by lint, typecheck and the vitest suites only.

## What changed

1. **One bar for the profile's actions** (`components/tutoring/booking-bar.tsx`, pure `lib/tutoring/bar.ts`). The bar is present whenever
   there is an action: online services show the price line, "Book a lesson" and a compact "Message tutor"; a HOME-only tutor shows
   "Request a home lesson" (with the `canBook` reason above it when off) and the message; a tutor with both shows "Book a lesson" and
   "More options" (a sheet with the home request and the message); a tutor with no service but a messaging right shows the message alone.
   Messaging has one name ("Message tutor"): the "Contact this tutor" card is gone, `ContactSection` keeps only "Report this profile" (the
   first-message form already carries the "what the tutor will see" statement). `HomeRequestCard` keeps the information and "My home
   requests"; its button moved to `HomeRequestButton` (same file), which mounts the existing `HomeRequestSheet` (no address is handled
   there, so no capture lock is involved). Opened from "More options" the request sheet is mounted inside that sheet (rule: a second modal
   goes inside the sheet). `useMayMessage` is the one rule behind `MessageTutorButton` and the bar's layout.
2. **Filter sheets** (`components/ui/sheet.tsx` gets an optional `footer`, fixed under the scroll). The tutor and group filter sheets put
   "Show tutors/classes" and "Clear" in it and set `avoidKeyboard`, so the price fields are not hidden by the iOS keyboard. The tutor filters
   are collapsible sections (`components/tutoring/filter-section.tsx`): Subject and level and Lessons open; Price, When and More (age,
   language, only accepting) collapsed, each with the number of its filters set; a section with a price or time problem stays open. The
   group filter list stays flat (it is short).
3. **Shorter tutor card**: one-line headline, at most two subject tags and "+N" (`firstWithMore`), rating and years side by side, the name is
   a link named "{name}, open profile", the days/areas line is one line. "Recently booked" is not on the card any more (it is on the profile);
   the rating still appears only when the API sent it.
4. **Search consistency**: tutor search has removable active-filter chips under the bar (`lib/tutor-directory/filter-chips.ts`: one chip per
   price range or time window, an area only for home lessons) and an empty state that offers "Clear filters" only when something is set and
   says so in its own words. The chip row and chip (`components/tutoring/removable-chip.tsx`) are shared with the group search. The badge of the
   Filters button now counts what the chips count (a price range counts once).
5. **Group class card**: a weekly-time chip goes straight to enrol (or "request a place" for a class at a home) with that time: the existing
   `enrolParams(classId, timeId)`, ids only. A full time is disabled. "Only this tutor's classes" is a small text link.
6. **Duplicate heading**: the band on "Find a tutor" is gone (the stack header already says "Tutors"); the one-line intro stays as muted text.
7. **Booking sheet**: Continue and a one-line summary (day, time, length; or the reason / "Choose a time") are in the sheet's footer; times are
   grouped Morning (before 12:00) / Afternoon (12:00-16:59) / Evening in the viewer's zone (`groupByPartOfDay`, display only) inside one
   `radiogroup` of `radio` chips; day cells of the week strip have `hitSlop` and are named by the whole date (weekday, number, month, in the
   person's calendar).
8. **Labels**: "Hold this time and go to payment" (lessons) and "Hold my place and go to payment" (group classes).
9. **Smaller**: the save heart is outline when not saved and filled in the primary colour when saved (no error colour); the bio folds to five lines
   with an accessible "Read more" when long (`isLongText`, a length heuristic, not a measure); My lessons folds the kind switch (online / home /
   groups, only when there is more than one) and the learner filter into one scrolling chip row (`useLessonKinds` in `components/home/lessons-switch.tsx`;
   the segmented `LessonsSwitch` of the other two lists is unchanged); the "My children" segment is "Learners" (so is "All learners").
10. **Copy**: see the key list in the report. Internal wording removed, count labels reworded plural-free ("{count} places left"), long notices
    shortened with every safety and legal statement kept (not recorded, provider named in the notice, tutor checks for children, venue shared only
    after accepting and only with the adult of an accepted place, payment arranged directly for home lessons).

## Decisions

- The empty state's "Clear filters" remounts `SearchFilters` with a new key rather than lifting its draft state: the draft, the chips and the sheet all start clean.
- Active chips show what the results were asked with (`applied`), not edits still open in the sheet; a chip's cross clears that filter from the applied
  draft and asks again. Removing "How lessons happen" also drops the area.
- Subject and level names on the chips come from the cached curriculum reference data (`useCurriculum`), which the sheet loaded when the filter was set.

## Skipped / not done

- Nothing skipped. `tutorDirectory.*` shared keys are untouched (listed in the report for the web).
