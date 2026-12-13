# Phone: tutor search as one bar (13 Dec 2026)

Owner-requested change to "Find a tutor" (`components/tutor-directory/search-filters.tsx`). Presentation only: what is typed still
lives in the component's state (never a route or storage), the filter sheet and every filter are unchanged, and a search is still
sent only by an action of the person (the keyboard's Search key, or the search icon in the field): searches are counted by the API.

- One row instead of a card with a label, a help text and three buttons: the words field (a search icon at its end, the
  placeholder "Subject, tutor or headline") and a round Filters button. With filters set, the button is tinted and shows how many
  are set (`activeFilterCount`, the same count as before). "Clear filters" appears under the row only when a word or a filter is
  set. The query's error is announced and shown under the row.
- The long hint ("a subject, a tutor's name or words of a headline (at least 2 characters)") is now the field's spoken hint
  (`accessibilityHint`), no longer a visible line.
- New catalog key: `mobile.tutoring.find.placeholder` (English and an Amharic draft that needs native review).

Checked on the iOS simulator: the bar renders and the Filters button opens the sheet. Not checked on screen: the count badge and
"Clear filters" (taps inside the sheet did not register through the simulator script), Android, the light theme, large text.
