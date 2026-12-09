**As built: the demo school seed, `npm run seed:demo` (9 Dec 2026, branch `dev/seed-demo`, no feature, no migration, no public API change).**

One repeatable command builds *Sunrise Demo Academy* in a database of its own: the highest plan, every feature flag, the settings the features need and sample data in every built area, through the public HTTP API only. What it contains is listed in `README.md` ("Demo data") and `docs/Handover.md` section 5.1; the code is `scripts/dev/seed-demo.mjs` plus one module per area in `scripts/dev/demo/` (`cast.mjs` holds every name and number, all invented; phones are in the `+251 9111 2xxxx` range of the other development seeds).

## Decisions

- **Reuse of `seed:local`:** its API client moved to `scripts/dev/lib/seed-client.mjs` (sign-in with the one-time codes of the API log, one session per phone, an optional session file so a second run does not use up the 5 codes per phone and 30 per address an hour). `seed-local.mjs` uses it and behaves as before. `lib/files.mjs` makes the pictures (flat illustrations, never a photograph or a person) and PDFs it uploads, so the repository holds no binary asset.
- **Safety:** refuses a non-local API, the standard development API (port 8180) and the database `school` (the one SQL step checks the name of its database and that the school the API just made is in it).
- **The one SQL statement:** enabling a country's payment provider is data without an endpoint (Runbook 16.4); the seed inserts the row of the simulated provider for the default country, as the earlier browser walks did by hand. Everything else is the API.
- **A local-only control in the API:** `payments.infrastructure.LocalSimulatedCheckoutController` (`POST /api/v1/dev/simulated-payments/{providerReference}/{succeed|fail|cancel}`) lets the seed play the payer, because the simulated provider has no checkout page. It exists only in the `local` profile while `school.payments.simulated.enabled` is on (every deployed profile refuses that), needs a signed-in caller, is `@Hidden` from the OpenAPI document, and has a unit test (`LocalSimulatedCheckoutControllerTest`).
- **Idempotent by probes:** each step first looks for what it makes (by title or state) and skips if present; a step that fails is reported at the end and does not stop the others. Class codes, shown once by the API, are kept in `node_modules/.cache/seed-demo/state.json` (git-ignored, mode 600) so later steps can sign in as students.
- **Two people for every second signature:** report cards and transcripts can only be signed by a school administrator, so the demo has a deputy administrator.

## Found while building it (not changed)

- A student can be marked in a class only for days after joining, and nothing back-dates a membership: no earlier rolls can be seeded.
- Invoices stay `ISSUED` whatever the period's due date; `OVERDUE` is set by the nightly job.
- Linking an assignment to the gradebook, and sending a quiz's scores, is refused once the subject's marklist is submitted or published, so the demo creates assignments and quizzes before the marklists.
- Media rules differ by purpose (`GET /media/policies`): ASSIGNMENT, SUBMISSION, PORTFOLIO, LIBRARY and ID_PHOTO take a SCHOOL context, POST and STORY a CLASS or SCHOOL one.
- The student's list of work shows a closed assignment the student never opened under "To do".

## Checked

A run on an empty database takes about a minute, a second run changes nothing, and the main screens of the administrator, finance manager, teacher, parent, student and platform administrator were opened in a headless browser at 1440 and 390 px (no horizontal overflow, no failed request except expected refusals). Not checked: the phone apps, push, e-mail and SMS, dark theme, Amharic.
