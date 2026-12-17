# MK: redesigned sign-in screens on the phone

Phone only (and two catalog groups). No API, auth logic, route or migration change: every screen keeps its requests, rate-limit handling,
failure texts and the rules of `CLAUDE.md` (the code is never in a URL, storage or query key; the safety line stays on the sign-in and
student screens; a wrong code of a child still reads as one generic failure).

- **New pieces** (`apps/mobile/src/components/auth`): `AuthHero` (rounded brand-colour panel with the soft round shapes, an icon tile beside the title and a
  line of help; a screen may pass the secondary colour), `OptionTile` (icon, short title, one line; the screen-reader label stays the full old sentence)
  and `CodeSlots` (one box per character drawn over ONE real, labelled, invisible input: keyboard, paste and the one-time-code suggestion work on a
  single field; the boxes are hidden from screen readers; the active box has the focus ring; an error shows under it and is announced).
- **Sign-in** (`(auth)/sign-in.tsx`): the hero, the phone number and "Send code" in one card, then "Got a code from school?" with two tiles (student class
  code, parent code) instead of two stacked buttons, the safety line, and the links in one row. The whole screen, safety line included, fits a
  phone screen without scrolling.
- **Code step** (`(auth)/verify.tsx`): a message icon, the destination, six boxes, the countdown, "Sign in", resend and "Use a different number".
- **Student** (`(auth)/student-code.tsx`): a yellow hero, the scanner with corner brackets (the frame colour still shows found / not a code), an
  "Or type your code" divider and the typed code in a card. **Parent** (`parent-code.tsx`): the hero and the field in a card.
- New catalog keys `mobile.signIn.otherWays|studentTile|studentTileHint|parentTile|parentTileHint` (English and an **Amharic draft that needs
  native-speaker review**).
- Checked on the iOS simulator, dark theme: sign-in, the code step (digits fill the boxes, the active box moves), the student screen and the parent
  screen. Not checked: Android, the light theme, large text sizes, the real camera, an error state of the code boxes.
