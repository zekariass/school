# Phone feed polish (13 Dec 2026)

Owner-requested design pass on the phone feed, checked on the iOS simulator with the marketplace demo (guardian Almaz). Layout
only: reactions, comments, sharing and the four tabs still come from the API exactly as before; nothing new is fetched, stored or
filtered on the phone. Before, the first post started near the bottom of the first screen; now it starts about half way down.

- **Header** (`components/feed/feed-header.tsx`): the title ("All children", a class) at heading size instead of title size, a
  shorter band, a 40 pt school mark. **Tabs** (`feed-tabs.tsx`): 44 pt high with a smaller icon (still icon over label: four
  tabs side by side leave no room for icon beside label).
- **Announcement** (`announcement-card.tsx`): a slim banner, the title on one line and "kind · from · day" under it, the unread
  dot and a chevron; the spoken label is unchanged.
- **Stories** (`story-strip.tsx`): 56 pt circles; the first word of the author's name under the circle (the tile's spoken label
  keeps the whole name).
- **Sharing** (guardian feed, `app/(guardian)/feed.tsx`): one slim "Share with the class" bar with "My posts" as a small link
  beside it, instead of two full-width buttons.
- **Post card** (`post-card.tsx`): Pinned and Activity sit inline under the author with small icons (a family contribution and
  a status other than published keep their own row); the comment pill is the icon with the count (icon only at zero); "Comments
  are off" is a muted icon labelled for screen readers in the reaction row. **Reactions** (`reaction-bar.tsx`): 36 pt pills
  with a 4 pt hit slop (44 pt targets), so the four reactions and the comment pill share one row.
- Removed catalog key: `mobile.feed.comment` (no longer shown).

Shared by every role's feed (guardian, teacher, student): the header, tabs, announcement banner, stories and post card. Not
checked: Android, the light theme, the teacher and student feeds on the simulator.
