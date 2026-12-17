**As built: U-13 follow-up 2, change-password screens and password sign-in (15 December 2026, web and phone; branch `u13/change-password`).**
Follow-up 2 of [U-13](U-13.md). No backend, API, migration or generated-client change: `POST /auth/password`, `PUT /me/password` and
`GET /me.mustChangePassword`/`hasPassword` already existed. **Not in this slice:** switching `school.auth.password.enforce-must-change`
on (default false; the owner decides, see below), e-mail sign-in codes (U-28), a "forgot password" flow (none exists: students ask the
school, adults sign in with a code).

- **Why password sign-in is part of it:** no client offered `POST /auth/password` (U-28 had it as "later"), so a student whose school
  set a username and password (`students.password_login.enabled`, student page "Set password") could not use it, and the forced change
  could never be reached. Both clients now offer it as another way in.
- **Web sign-in** (`app/[locale]/(auth)/sign-in/sign-in-form.tsx`): a third "Sign in with a password" button under "Other ways" opens a
  password step (username, phone or e-mail; password with a show button; "Sign in with a code instead"). It posts to the new Route Handler
  `app/api/auth/password/route.ts`: `guardOrigin()`, a 4 KB body limit, the whitelist `lib/server/password-sign-in-input.ts` (exactly
  `{ identifier, password, country? }`; identifier trimmed, 1 to 254; password as typed, 1 to 128; country only `^[A-Z]{2}$`), no
  session and no `Idempotency-Key`, the API's failure relayed unchanged (one 400 `auth.invalid_credentials` for every refusal, 429 with
  `Retry-After`), tokens only into the httpOnly cookies, `{ ok: true }` to the browser. `auth/password` was already in the BFF's
  token-issuing list. Tested in `route.test.ts` (origin, whitelist, forwarded body and headers, cookies, relay, no logging).
- **Required change, web:** the signed-in layout `app/[locale]/(app)/layout.tsx` renders `PasswordChangeRequired`
  (`components/account/password-change-required.tsx`) **instead of the page** while `/me.mustChangePassword`: the address stays the page
  asked for and a full reload after the change opens it; sign-out is offered. Only managed (student) accounts get an administrator-set
  password (`PasswordCredential.initial`/`resetByAdmin`), and they live under `(app)`; `(platform)` has no gate.
- **Voluntary change, web:** a "Password" card on `/account` opens `/account/password` (`components/account/password-view.tsx`): set a
  first password (no current one) or change it; after a first password the API may answer 403 `auth.reauthentication_required` (sign-in
  older than its window) and the form offers "Sign in again" (sign-out, then sign-in returning to `/account/password`).
- **The form** (`components/account/change-password-form.tsx`, web; `components/account/change-password-form.tsx`, phone): current
  (only with `hasPassword`), new, again. Local checks are the shared pure `@school/validation/password` (`checkPasswordChange`: required,
  12 to 128 like `PasswordPolicy`, not the same as the current, the two equal, never trimmed; `passwordProblemField`: the API's
  `password.current_invalid` beside the current field, other `password.*` beside the new one, anything else for the whole form). The
  API's `problem.detail` is what is shown. `PUT /me/password` goes through a mutation with `gcTime: 0` and **no `Idempotency-Key`**;
  passwords live in component state only (never a URL, storage, the query cache, a toast or a log). Password fields have a labelled
  show/hide button and `autocomplete` `current-password`/`new-password`.
- **Phone:** sign-in has a third option tile "Password" opening `app/(auth)/password-sign-in.tsx` (same fields; refusals mapped by the
  pure `passwordSignInMessageFor` in `lib/auth/auth-problems.ts`: one sentence `mobile.passwordSignIn.errors.invalid`, the shared rate-limit
  countdown, inactive and network texts; the password is cleared after a refusal). The sign-in method `password` is remembered
  (`lib/session/sign-in-method.ts`), so an ended session returns to the password screen. The session keeps `mustChangePassword` from
  `/me` (`SessionProfile`, set in `establish`, cleared by the new `passwordChanged()` which also updates the `me` query and invalidates
  every query, since the API may have refused them while the change was required). While it is set the root navigator shows
  `PasswordRequired` (`components/account/password-required.tsx`): a full-screen `Modal` over every screen (Android back does nothing,
  sign-out is offered; `animationType` follows reduce motion). Settings has a "Password" section opening `app/change-password.tsx`.
- **Messages:** `auth.passwordField.*`, `auth.passwordSignIn.*`, `account.password.*` (shared, plural-free), `mobile.signIn.passwordTile*`,
  `mobile.passwordSignIn.errors.invalid`; English and an **Amharic draft that needs native-speaker review** (U-09).
- **Checks:** web route test (10), render test of the form and the required screen (3), `@school/validation` password tests (8), phone
  session reducer and sign-in method tests, `passwordSignInMessageFor` tests; full web (3,904) and phone (2,871) suites, both typechecks,
  lint, the catalog tests and the phone source scans (accessibility, privacy).
- **Not done / follow-ups:**
  1. **Switch the enforcement on** (`school.auth.password.enforce-must-change: true` in the deployed profiles, or the default in
     `IdentityProperties`; `MustChangePasswordTest` and the shared test context then need the default stated). Both clients already show
     the change step whenever `/me` says so; enforcement matters for an old app version or a direct API caller.
  2. **Browser pass** (Playwright, 1440 px, English, demo school): the administrator set Abel Tesfaye's password through the API; on
     `/en/sign-in` "Sign in with a password", a wrong password (the one generic sentence, the field cleared), the right one (lands on
     `/en/student-app` showing "Choose your own password" instead of the page), a short password (the local check), one holding the name
     (the API's `password.contains_personal_info` beside the new field), a good one (the student home opens), then `/account` →
     "Change password". The API's password rate limit (per identifier and address) also showed as the "Try again in" countdown. **Not
     walked:** the phone screens on the simulator, Amharic, the dark theme, 390 px. (The demo web server had to be restarted: its file
     watcher had kept a stale compiled layout.)
  3. A client-side reaction to a 403 `auth.password_change_required` met mid-session (an administrator resets the password while the
     person is signed in: the API revokes their sessions anyway, so they sign in again and meet the gate).
