# End-to-end walk of school life, family and money (branch `e2e/school-money`)

An agent used a running copy of the platform in a headless browser (Playwright, desktop 1440 px and phone 390 px, some
pages in Amharic) with every role of one seeded school, and fixed what broke. Nothing was added: no feature, no migration,
no API change. The environment was the local stack with its own database, Redis index, storage bucket and ports; the
payment provider was the simulated one, completed through a small control class that exists only in that environment and
is not in the repository.

## What was walked

- **Sign-in and families:** one-time-code sign-in of every role (web), student class code, guardian invitation by SMS
  link, parent code at `/connect`, approval and rejection of a link, consent decisions, roster import (CSV with errors,
  warnings, a formula-looking name, an Amharic name; problem report; skip-and-import).
- **School life:** roll by hand (all-present, changes only, conflicts), a parent's absence report and its
  acknowledgement, rotating class code with a student check-in and the live list, removal and closing, printed
  attendance cards and a card scan, staff attendance, attendance reports and CSV, points (award, undo, home points),
  class feed post with a photo and the photo-consent gate, story, parent contribution and its approval, comments,
  reactions, messages between a parent and a teacher (live), announcements with acknowledgement and delivery report,
  calendar event with answers, parent meeting, student portfolio item and its review, tutor directory (profile,
  verification, listing, search), reports and moderation case (read, hide), safeguarding concern and incident (notes,
  status, guardians told), data requests (copy, erasure with school and platform decisions), platform console pages,
  user search, support view, system health.
- **Money:** bursar, two finance managers and a school administrator; fee items, payment plan, structure, assignment
  of a grade, a discount, a monthly schedule (second person), dry run and a manual run (second person), invoices, a
  cash payment above what was owed (credit kept), its verification by a second person, receipts and their PDFs, the QR
  check of a valid and a voided receipt (English and Amharic), a voided cheque, credit use and a return (second person),
  the refusal to void a payment whose credit was spent, online payment with the simulated provider (paid, failed,
  cancelled, repeated, an invoice already paid, another guardian's payment), fee reports and their CSV files (figures
  checked against the invoices), the guardian's fee, receipt and credit pages.

## What was fixed (one commit each)

Web: the family and student menu no longer widens the page at 1440 px; children with the same first name get their full
name on pickers; bursars and finance managers no longer see a refusal error where they cannot search students; the
student statement says its figures are of open invoices; the attendance hint says what each save button records; a
student is offered no messages while student messaging is off; a form cannot be sent while its photo or file is still
uploading; event invitations can be answered; shortened ids show the end of the id (UUIDv7 starts alike); data request
modules and school role codes are named in words; a closed class or staff code stops asking the API for codes; the
notification of a family connection to check opens the families page (it opened a page that does not exist).

API: an adult who gives no name when accepting an invitation is named in the language they chose; Amharic fee notices and
errors call an invoice an invoice (they said receipt); tutor document names follow the language of the app.

Seed: class icons are emoji.

## What was not checked

Cashier sessions (not on main), real payment providers, the phone apps, the camera scan of a QR code (the codes were
decoded from screenshots and sent as the app would), push notifications and e-mail, ClamAV scanning, the nightly
analytics job with data (its figures are computed overnight; the release-gates screen was seen empty), retention
jobs, other countries, dark theme, and the academic modules (grading, exams, timetable, lesson plans, library),
which another walk covers.
