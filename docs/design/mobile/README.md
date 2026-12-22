# Mobile app design: screen inventory, plan and progress

This file is the source of truth for the Figma design of the mobile app (`apps/mobile`, Expo SDK 58). It lists every screen the app has on `main`, who reaches it, what the Figma file will hold, and the progress of each screen. The detailed, per-screen notes that the designs are drawn from live in `catalogue/` (read from the code on `main`, December 2026):

| Catalogue | Covers |
|---|---|
| [A-shell-auth-homes.md](catalogue/A-shell-auth-homes.md) | tokens, shell, roles, guards, tab bars, the five sign-in flows, role homes, child page, consent, notifications, settings, calendar and events, documents |
| [B-classroom-academics.md](catalogue/B-classroom-academics.md) | class page and stack, attendance (roll, conflicts, QR, staff), assignments, grading, progress, quizzes, exams, timetable, lesson plans, library |
| [C-feed-portfolio-comms-fees.md](catalogue/C-feed-portfolio-comms-fees.md) | feed, stories, approvals, messages, announcements, portfolio, fees and payments, student points |
| [D-tutor-marketplace.md](catalogue/D-tutor-marketplace.md) | tutor directory, booking, payment, lessons, group classes, home lessons, inquiries, the tutor's own area, classroom |

Rules for the design come from `CLAUDE.md` (mobile and product sections) and the specs in `docs/`. The designs must not add, remove or change features. Where the code is silent, the decision taken is written in "Assumptions".

## 1. Roles and navigation

| Role | How a person gets it | Tabs (in order) | Landing |
|---|---|---|---|
| Teacher (T) | a TEACHER membership | Classes, Messages (badge), Calendar, Profile | Classes |
| Guardian / parent (G) | a GUARDIAN membership, or an account that holds nothing yet | Home "My children", Feed, Messages (badge), Calendar, Profile | Home |
| Student (S) | a STUDENT membership (class code or QR sign-in) | Home, Feed, Points, Messages (hidden while student messaging is off), Profile | Home |
| No app role (N) | web-only staff or administrators | none: one screen | No app role |
| Tutor (Tu) | not a shell: a tutor profile, reached from cards on the teacher Classes tab and the guardian Home | (none of its own) | n/a |

Every tab screen opens with the purple band header (`TabHeader`/`ScreenBand`) with the announcements megaphone and the notification bell. Stack screens have a native header with a back chevron. An account with several roles switches role in Settings. The student has no Calendar or Portfolio tab: cards on Home open them.

## 2. Assumptions and design decisions

1. **Dark theme first, light by variable mode.** The brief asks for a dark-theme colour system. The app already ships Light, Dark and System (Settings). Every screen is drawn in Dark and bound to Figma variables with a Light and a Dark mode, so a frame switches to Light without being redrawn. The colours are the app's own tokens (`packages/design-tokens/src/tokens.ts`, brand purple "grape"); the design does not invent a new palette. A colour change goes back into `tokens.ts` (and its contrast tests), never only into Figma.
2. **Frame sizes.** iPhone 393 x 852 for every screen; an Android 360 x 800 check for the tab screens, the forms and the long lists.
3. **Language.** English copy from `packages/i18n/messages/en.json`. Amharic (Ethiopic script, taller lines) is drawn for the sign-in screens, one home per role and one long form, to prove the layouts hold. No country, currency or phone prefix is hard-coded in the designs: sample data uses neutral placeholders.
4. **Imagery.** No photographs of real or realistic children, no mascot, nothing taken from ClassDojo. People are avatars with initials; class and school photos are abstract placeholders.
5. **Accessibility.** WCAG 2.2 AA: 4.5:1 text, 3:1 controls; 44 pt touch targets; text up to 2x (one frame per module at large text); motion respects Reduce Motion.
6. **Privacy shown in the design.** Screens that the app protects (home address, HOME venue, payout account, login codes, QR codes) are drawn with their protection: the reveal button, the two-minute countdown, the "hidden in screenshots" behaviour noted on the frame. Offline screens for children's data say "needs a connection" and never show an old copy.
7. **Variants rather than duplicates.** A screen shared by roles (Calendar, Messages, Profile, Feed, Assignments, Quizzes, Results) is drawn once with role variants where the content differs, not once per role.

## 3. Figma file structure

| Page | Holds |
|---|---|
| 00 Cover and index | cover, this inventory as a linked index, legend of statuses |
| 01 Foundations | variables (colour Light/Dark, spacing, radii, touch target), text styles (Nunito + Noto Sans Ethiopic), elevation, icon set (SF Symbols / Material equivalents) |
| 02 Components | buttons, fields, chips, segmented control, tags, cards, entry cards, action tiles, band header, tab bars (3 roles), sheet, empty state, problem banner, avatar, list rows, status pills, badges, steppers, code slots, QR frame, star rating |
| 03 Sign-in and onboarding | AUTH screens and their states |
| 04 Homes and navigation | HOME screens per role, tab bars, profile |
| 05 Classroom | CLASS screens |
| 06 Attendance | ATT screens |
| 07 Learning | ASG, GRD, PRG, QUIZ, EXAM, TT, PLAN, LIB |
| 08 Feed and portfolio | FEED, PORT, PTS |
| 09 Communication | MSG, ANN, NOTIF, CAL |
| 10 Family and fees | FAM, FEE, DOC |
| 11 Tutors: families | TD, INQ |
| 12 Tutors: tutor side and classroom | TS, ROOM |
| 13 Profile and settings | SET |
| 14 Sheets, dialogs and states | every shared sheet, dialog and state, once each |
| 15 Flows | prototype links of the main journeys (section 6) |

## 4. Screen inventory

Status: `-` not designed, `D` designed, `R` designed and needs refinement, `Q` passed the quality gate. Roles: T teacher, G guardian, S student, Tu tutor, N no app role. "Catalogue" points to the detailed notes.

### AUTH: sign-in and onboarding (catalogue A 2, 3.2 to 3.8, 3.30, 3.31)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| AUTH-01 | Sign in (phone) | `(auth)/sign-in` | all | country picker (several countries), phone field, Send code, option tiles (Password, I'm a student, Parent code), session-ended notice, safety line, footer links; error, sending || Q |
| AUTH-02 | Enter your code | `(auth)/verify` | all | 6 code slots, countdown, expired, resend cooldown, wrong code, too many attempts, network error || Q |
| AUTH-03 | Password sign-in | `(auth)/password-sign-in` | all | identifier, password with show/hide, wrong details, rate limit, session-ended || Q |
| AUTH-04 | Student sign-in (QR or code) | `(auth)/student-code` | S | yellow hero, camera frame (idle, success, wrong code), camera permission (ask, denied, unavailable), typed code, errors, "time to sign in again" || Q |
| AUTH-05 | Invitation | `invite/[token]` | G | preview (school, child), choose phone or e-mail, code, connected; expired or used invitation || Q |
| AUTH-06 | Parent code | `parent-code` | G | code slots, then the invitation flow; wrong code, rate limit || Q |
| AUTH-07 | Choose your own password (modal) | shell | all | forced password change over everything, sign out || Q |
| AUTH-08 | Restore offline | shell | all | offline at launch with a stored session || Q |
| AUTH-09 | No app role | `(account)/no-app-role` | N | explanation, staff attendance entry where allowed, sign out || Q |

### HOME: role homes and tabs (catalogue A 3.9 to 3.22, 3.32; B 2.5)

The Messages, Calendar and Feed tabs are the screens MSG-01, CAL-01 and FEED-01, drawn once with role variants.

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| HOME-T1 | Classes (teacher home) | `(teacher)/classes` | T | push prompt, offline note, today's lessons, class cards, school feed, entry cards (lesson plans, timetable, staff attendance and codes, tutoring services), empty, offline || Q |
| HOME-G1 | My children (guardian home) | `(guardian)/home` | G | push prompt, child cards, fee reminder, consent prompt, waiting connection, entry cards (tutors, tutor conversations, tutoring services), "Have a parent code?"; no children || Q |
| HOME-S1 | Student home | `(student)/home` | S | greeting, points summary, entry cards (my work, quizzes, exams, results, progress, calendar, portfolio, library, timetable, check in), empty || Q |
| HOME-X1 | Profile tab | `(*)/profile` | T G S | avatar, name, role, links (settings, password, documents...), sign out; role variants || Q |

### FAM: a guardian's child (catalogue A 3.23 to 3.25)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| FAM-01 | Child page | `child/[studentId]` | G | points (school and home, never summed), doors to attendance, work, results, progress, portfolio, timetable, fees, documents; custody-restricted hidden || Q |
| FAM-02 | Child attendance | `child/[studentId]/attendance` | G | days and marks, absence report sheet || Q |
| FAM-03 | Consent | `consent` | G | consent choices per child, history, saving || Q |

### CLASS: the teacher's class (catalogue B 1)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| CLASS-01 | Class home | `class/[classId]` | T | class banner (class colour), action tiles, roster, queue indicator, offline || Q |
| CLASS-02 | Take attendance | `class/[classId]/attendance` | T | roll with marks, slot and subject, mark sheet, save, old roll read-only, offline queue, conflict result || Q |
| CLASS-03 | Attendance to check | `class/[classId]/attendance-issues` | T | conflicts (keep theirs / use mine), rejected, expired || Q |
| CLASS-04 | Absence reports | `class/[classId]/absences` | T | reports from families, reason, note || Q |
| CLASS-05 | Award points | `class/[classId]/points` | T | points wall, award sheet, multi-select, undo countdown, needs-work points || Q |
| CLASS-06 | Classroom toolkit | `class/[classId]/toolkit` | T | the toolkit tools and their sheets || Q |
| CLASS-07 | Class code | `class/[classId]/class-code` | T | rotating QR, countdown, offline warning, keep awake || Q |
| CLASS-08 | Scan student cards | `class/[classId]/scan-cards` | T | camera, per-scan result, queued offline, camera permission || Q |
| CLASS-09 | Add students | `class/[classId]/add-students` | T | search and pick, added || Q |
| CLASS-10 | New student | `class/[classId]/new-student` | T | form, validation || Q |
| CLASS-11 | Student (in class) | `class/[classId]/student/[studentId]` | T | profile at the allowed data level, actions || Q |
| CLASS-12 | Student login code | `class/[classId]/student/[studentId]/code` | T | issued code and QR (once), reissue || Q |
| CLASS-13 | Move student | `class/[classId]/student/[studentId]/move` | T | choose class, confirm || Q |

### ATT: attendance outside a class (catalogue B 2)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| ATT-01 | Staff attendance | `staff-attendance` | T N | staff roll, correction with reason, disabled setting || Q |
| ATT-02 | Check in (scan the code) | `attendance-qr/scan` | S T | camera, result sentence, online only, other schools tried || Q |
| ATT-03 | Staff code | `attendance-qr/staff-code` | T N | rotating staff QR || Q |
| ATT-04 | Scan staff cards | `attendance-qr/staff-cards` | T N | camera, results || Q |

### Learning: assignments, results, progress, quizzes, exams, timetable, lesson plans, library (catalogue B 3 to 10)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| ASG-01 | My work | `assignments/mine` | S | due, submitted, marked, empty || Q |
| ASG-02 | Child's work | `assignments/child/[studentId]` | G | as ASG-01 for one child || Q |
| ASG-03 | Class assignments | `assignments/class/[classId]` | T | list per class, states || Q |
| ASG-04 | One assignment | `assignments/item/[assignmentId]` | T G S | brief, submission (student), feedback, extension sheet; role variants || Q |
| GRD-01 | Results | `grading/results` | G S | published results || Q |
| GRD-02 | Class assessments | `grading/class/[classId]` | T | list, create || Q |
| GRD-03 | Assessment marks | `grading/assessment/[assessmentId]` | T | mark entry per student || Q |
| PRG-01 | Learning progress | `progress` | G S | curriculum progress || Q |
| PRG-02 | Class progress | `progress/class/[classId]` | T | per outcome || Q |
| QUIZ-01 | My quizzes | `quizzes/mine` | S | open, done || Q |
| QUIZ-02 | Child's quizzes | `quizzes/child/[studentId]` | G | results || Q |
| QUIZ-03 | Quiz attempt | `quizzes/attempt/[attemptId]` | S | questions, progress, submit || Q |
| QUIZ-04 | Quiz review | `quizzes/review/[quizId]` | T G S | answers and marks || Q |
| EXAM-01 | My exams | `exams/mine` | S | upcoming, available || Q |
| EXAM-02 | Exam sitting | `exams/sitting/[sittingId]` | S | intro, running with timer, after || Q |
| EXAM-03 | Child's exams | `family-exams/[studentId]` | G | list, unavailable || Q |
| TT-01 | My lessons (week) | `timetable` | T G S | week navigation, days, changed lessons, empty week, not switched on || Q |
| TT-02 | Class week | `timetable/classes/[classId]` | T G | as TT-01 for one class || Q |
| PLAN-01 | Lesson plans | `lesson-plans` | T | list || Q |
| PLAN-02 | One plan | `lesson-plans/[planId]` | T | content, edit || Q |
| PLAN-03 | New plan | `lesson-plans/new` | T | form || Q |
| LIB-01 | Library | `library` | T G S | collections, search || Q |
| LIB-02 | Collection | `library/collection/[collectionId]` | T G S | resources || Q |
| LIB-03 | Resource | `library/resource/[resourceId]` | T G S | viewer || Q |

### FEED and PORT: feed, stories, portfolio; PTS: student points (catalogue C A, D, F)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| FEED-01 | Feed tab | `(guardian|student)/feed` | G S | feed header with school switcher, stories strip, tabs Feed/Photos/Activities/Achievements, posts, withheld media, empty, needs a connection || Q |
| FEED-02 | Post | `feed/post/[postId]` | T G S | post, comments, reactions, seen count, "..." menu || Q |
| FEED-03 | Class feed | `feed/class/[classId]` | T G S | as FEED-01 for one class, compose entry || Q |
| FEED-04 | School feed | `feed/school/[schoolId]` | T G S | school posts || Q |
| FEED-05 | My posts | `feed/my-posts` | T G S | own posts and their status || Q |
| FEED-06 | Approvals | `feed/approvals` | T | pending contributions, approve or decline || Q |
| FEED-07 | Composer | `feed/compose` | T G S | post, story, contribution; photos, tags, schedule, consent gate || Q |
| FEED-08 | Story | `feed/story/[storyId]` + viewer | T G S | full-screen story viewer || Q |
| PORT-01 | My portfolio | `portfolio/mine` | S | items by status || Q |
| PORT-02 | Portfolio item | `portfolio/item/[itemId]` | T G S | item, media or withheld, review, comments, history || Q |
| PORT-03 | Compose / quick capture | `portfolio/compose` | T S | text, photo, scan, drawing; audience; consent gate || Q |
| PORT-04 | Collections | `portfolio/collections` | S | list || Q |
| PORT-05 | Collection | `portfolio/collection/[collectionId]` | S T G | items || Q |
| PORT-06 | Collection form | `portfolio/collection-form` | S | modal form || Q |
| PORT-07 | Showcase | `portfolio/showcase` | T G S | featured work || Q |
| PORT-08 | Review queue | `portfolio/queue/[classId]` | T | items to review, approve with narrower audience || Q |
| PORT-09 | Capture picker | `portfolio/capture` | T | choose students then capture || Q |
| PORT-10 | Child's portfolio | `portfolio/child/[studentId]` | G | approved items || Q |
| PTS-01 | Points tab | `(student)/points` | S | school and home points apart, skills, badges || Q |

### Communication: MSG, ANN, NOTIF, CAL (catalogue C B, C; A 3.26, 3.34 to 3.36)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| MSG-01 | Inbox | `(*)/messages` | T G S | conversations, unread, empty, needs a connection || Q |
| MSG-02 | Conversation | `messages/[conversationId]` | T G S | messages, composer, unsent outbox, observer or closed (no composer), safeguarded notice, message options, report sheet, block confirmation || Q |
| MSG-03 | People | `messages/[conversationId]/people` | T G S | members by role label || Q |
| MSG-04 | New message | `messages/new` | T G | guardian: a child's teachers; teacher: class, student, guardian label; no picker for students || Q |
| MSG-05 | New group | `messages/new-group` | T | group form || Q |
| MSG-06 | Groups | `messages/groups` | T | groups || Q |
| MSG-07 | Scheduled | `messages/scheduled` | T | scheduled messages || Q |
| MSG-08 | Blocked people | `messages/blocked` | T G S | list, unblock || Q |
| ANN-01 | Announcements | `announcements` | T G S | list, needs acknowledgement || Q |
| ANN-02 | Announcement | `announcements/[announcementId]` | T G S | text, acknowledge, report || Q |
| ANN-03 | My announcements | `announcements/mine` | T | drafts, scheduled, published || Q |
| ANN-04 | Compose | `announcements/compose` | T | audience, type, text, preview count, confirm, schedule || Q |
| ANN-05 | Who has read it | `announcements/report` | T | delivery and read counts || Q |
| NOTIF-01 | Notifications | `notifications` | T G S | list, unread, empty || Q |
| CAL-01 | Calendar | tabs and `events` | T G S | month grid (Gregorian or Ethiopian display), day list, sources, zone note || Q |
| CAL-02 | Event | `events/[eventId]` | T G S | details, RSVP, occurrence || Q |
| CAL-03 | New or edit event | `events/compose` | T G | form with explicit zone, recurrence, warning before schedule change || Q |

### FEE and DOC: fees, payments, documents (catalogue C E; A 3.33)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| FEE-01 | Fees | `fees` | G | invoices per child, balance, reminders || Q |
| FEE-02 | Invoice | `fees/invoice/[invoiceId]` | G | lines, pay sheet || Q |
| FEE-03 | Payment status | `fees/payment/[paymentId]` | G | pending, confirmed, failed || Q |
| FEE-04 | Payment return | `fees/returned` | G | back from the provider || Q |
| FEE-05 | Receipts | `fees/receipts` | G | list || Q |
| FEE-06 | Receipt | `fees/receipt/[receiptId]` | G | receipt || Q |
| FEE-07 | Credit | `fees/credits` | G | credit balance and use || Q |
| DOC-01 | Documents | `documents` | G S | report cards and transcripts || Q |

### TD and INQ: tutors for families (catalogue D 1, 2)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| TD-01 | Find a tutor | `tutor-directory` | G | search bar, filter sheet with footer, removable chips, ordering note, short tutor cards, gates (off, not verified) || Q |
| TD-02 | Group classes | `tutor-directory/group-classes` | G | search card, filters, class cards with time pills || Q |
| TD-03 | My lessons | `tutor-directory/lessons` | G | lessons by status || Q |
| TD-04 | Saved | `tutor-directory/saved` | G | saved tutors || Q |
| TD-05 | Learners | `tutor-directory/children` | G | learners, learner sheet || Q |
| TD-06 | Tutor profile | `tutor-directory/[tutorId]` | G | profile, reviews (only when sent), bottom action bar, booking sheet, More options sheet, home-lesson request sheet || Q |
| TD-07 | Confirm lesson | `tutor-directory/book/...` | G | schedule, learner, family notice sheet, hold || Q |
| TD-08 | Lesson | `tutor-directory/lesson/[bookingId]` | G | waiting for payment, booked, join window, completed, cancelled, disputed; cancel and dispute sheets; review || Q |
| TD-09 | Lesson payment status | `tutor-directory/lesson-payment/[paymentId]` | G | pending, confirmed, failed || Q |
| TD-10 | Lesson receipt | `tutor-directory/receipt/[bookingId]` | G | receipt || Q |
| TD-11 | My home requests | `tutor-directory/home-requests` | G | list || Q |
| TD-12 | Home request | `tutor-directory/home-requests/[requestId]` | G | waiting, proposed times, address form, protected address reveal, completed || Q |
| TD-13 | Group class | `tutor-directory/group-class/[classId]` | G | class, weekly times sheet || Q |
| TD-14 | Enrol or request a place | `tutor-directory/group-class/[classId]/enrol` | G | learners, hold and pay or send request || Q |
| TD-15 | My group classes | `tutor-directory/group-enrolments` | G | enrolments || Q |
| TD-16 | Enrolment | `tutor-directory/group-enrolments/[enrolmentId]` | G | sessions, join, cancel, dispute, review || Q |
| TD-17 | Group payment status | `tutor-directory/group-payment/[paymentId]` | G | as TD-09 || Q |
| TD-18 | Group receipt | `tutor-directory/group-receipt/[enrolmentId]` | G | receipt || Q |
| TD-19 | Group place (at a home) | `tutor-directory/group-places/[placeId]` | G | status, protected venue || Q |
| INQ-01 | Tutor conversations | `tutor-inquiries` | G Tu | list || Q |
| INQ-02 | Inquiry | `tutor-inquiries/[inquiryId]` | G Tu | conversation, "..." menu (report, close, block) || Q |
| INQ-03 | Contact a tutor | `tutor-inquiries/new/[tutorId]` | G | notice tick, learner, subject, message || Q |
| INQ-04 | Blocked people | `tutor-inquiries/blocked` | G Tu | list || Q |

### TS and ROOM: the tutor's own area and the classroom (catalogue D 3, 4)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| TS-01 | My services | `tutor-services` | Tu | services, switches, service sheet with price floor, pause, delete || Q |
| TS-02 | Lessons (tutor) | `tutor-services/lessons` | Tu | lessons, start, cancel || Q |
| TS-03 | Group classes (tutor) | `tutor-services/group-classes` | Tu | classes, new class, send for review || Q |
| TS-04 | Weekly time | `tutor-services/group-sections/[sectionId]` | Tu | places, venue (protected), publish, start || Q |
| TS-05 | Reviews | `tutor-services/reviews` | Tu | reviews, one reply, report || Q |
| TS-06 | Home requests (tutor) | `tutor-services/home-requests` | Tu | requests || Q |
| TS-07 | Home request (tutor) | `tutor-services/home-requests/[requestId]` | Tu | accept, propose, decline, address reveal, complete || Q |
| TS-08 | Wallet | `tutor-services/wallet` | Tu | balances, ledger, payout account (protected), request payout, timeline || Q |
| TS-09 | Verification | `tutor-services/verification` | Tu | requirements, upload, send for review || Q |
| TS-10 | Time off | `tutor-services/time-off` | Tu | periods, add || Q |
| ROOM-01 | Lesson classroom | `tutor-classroom/[bookingId]` | G S Tu | intro, join, host, watch, in room, left || Q |
| ROOM-02 | Group classroom | `tutor-classroom/group/[sessionId]` | G S Tu | as ROOM-01 || Q |

### SET: account and settings (catalogue A 3.27 to 3.29)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| SET-01 | Settings | `settings` | all | role switcher (several roles), language, theme, calendar display (two or more calendars), data saver, notifications, sign out || Q |
| SET-02 | Change or set password | `change-password` | all | form, policy errors || Q |
| SET-03 | Service status | `status` | all | status || Q |

**Total: 139 screens** (AUTH 9, HOME 4, FAM 3, CLASS 13, ATT 4, learning 24, FEED and PORT and PTS 19, communication 17, FEE and DOC 8, TD and INQ 23, TS and ROOM 12, SET 3, plus the shared sheets below). The root `index` only redirects and has no screen; `dev` is development only.

## 5. Shared sheets, dialogs and states (page 14)

Each is drawn once as a component and placed in the screens that use it.

| ID | Item | Used by |
|---|---|---|
| SH-01 | Report sheet (one for every report: post, comment, story, message, user, portfolio item, announcement, tutor profile, review, lesson) | FEED, MSG, PORT, ANN, TD, INQ, TS |
| SH-02 | Story viewer and photo viewer (full screen) | FEED, PORT |
| SH-03 | Consent-gate notices (missing consent, confirmation required) | FEED-07, PORT-03 |
| SH-04 | Booking sheet (kind, length, week strip, morning/afternoon/evening, Continue) and More options sheet | TD-06 |
| SH-05 | Filter sheet with pinned Search and Clear footer; choice field with nested sheet | TD-01, TD-02 |
| SH-06 | Learner sheet, family notice sheet | TD-05, TD-07, TD-14 |
| SH-07 | Cancel, dispute, rate, withdraw-review sheets | TD-08, TD-16 |
| SH-08 | Request sheet (home lesson), withdraw sheet, place reason sheet | TD-06, TD-12, TD-19 |
| SH-09 | Pay sheet (fees) and the confirmation before leaving for the provider | FEE-02, TD-08, TD-16 |
| SH-10 | Mark sheet, award sheet, home award sheet | CLASS-02, CLASS-05 |
| SH-11 | Absence report sheet | FAM-02 |
| SH-12 | Extension sheet, schedule picker, audience picker, period picker, relationship picker, phone country picker | ASG-04, FEED-07, ANN-04, CAL-03, AUTH-01 |
| SH-13 | Confirm sheet (generic destructive and non-destructive) | everywhere |
| ST-01 | Loading (spinner and skeleton per list type) | everywhere |
| ST-02 | Empty state (icon tile, title, body, actions) | every list |
| ST-03 | Problem banner (server words, network sentence, retry) | everywhere |
| ST-04 | Needs a connection | every memory-only screen |
| ST-05 | Not available / nothing here (404 and switched-off features) | gated screens |
| ST-06 | Permission states (camera, notifications) | AUTH-04, CLASS-08, ATT-02, push prompt |
| ST-07 | Offline note, waiting-to-send indicator | HOME-T1, CLASS |
| ST-08 | Success and toast-free confirmation (inline success text) | forms |

## 6. Journeys to link in the prototype (page 15)

All eleven are linked on page 15 (90 frames, each journey a section with its own flow starting point; the last frame leads back to the first).

1. Parent: invitation link, code, connected, home, child page, attendance, report an absence.
2. Parent: fee reminder, invoice, pay, provider, payment status, receipt.
3. Parent: tutors, search and filter, profile, book, confirm and hold, pay, lesson, join the classroom, rate.
4. Parent: home lesson request, tutor proposes times, address, reveal, completed.
5. Parent: group class, weekly time, enrol, pay, join; home group class place.
6. Teacher: Classes, class, take attendance offline, conflict, keep theirs or use mine.
7. Teacher: award points, undo; post to the class feed with photos, consent gate.
8. Teacher: compose an announcement, preview count, confirm, schedule, who has read it.
9. Student: scan the class code, home, quiz attempt, results; portfolio capture and review.
10. Messaging: new message, conversation, unsent message retried, report, block.
11. Tutor: services, verification, group class publish, wallet payout.

## 7. Stages and progress

| Stage | Contents | Screens | Status |
|---|---|---|---|
| 1 Foundation | variables (Light/Dark), text styles, spacing, radii, icons, components of page 02 | n/a | done (28 components) |
| 2 Sign-in and onboarding | AUTH | 9 | designed (incl. Light, 150% text, Android 360, Amharic) |
| 3 Homes | HOME, FAM | 7 | designed (incl. Amharic per role, Light, Android 360) |
| 4 Core modules | CLASS, ATT, learning, FEED, PORT, PTS, FEE, DOC, TD, INQ, TS, ROOM | 103 | designed |
| 5 Communication | MSG, ANN, NOTIF, CAL | 17 | designed |
| 6 Profile and settings | SET (and HOME-X1) | 3 | designed |
| 7 Sheets and states | SH, ST | 21 items | done (page 14: one specimen each, cloned from its screen) |
| 8 Quality review | whole file, prototype flows | n/a | done: cover (page 00), all 11 journeys linked (page 15), binding audit of every page, Light, Amharic and 200% text checks per module (a section at the end of pages 05 to 13), contrast measured; see Outstanding issues |

**Quality gate after each module:** look at every frame on screen; every colour, text and spacing value bound to a variable or style; components used instead of copies; Auto Layout on every frame and list; all states in the "Must show" column present; light mode checked by switching the variable mode; the journeys of the module linked.

## 8. Progress checklist

| Measure | Count |
|---|---|
| Screens identified | 139 |
| Screens designed | 139 (420 screen frames with their states, plus 59 check frames) |
| Screens needing refinement | 0 (the 9 large-text R screens moved to Q on 2026-12-22 after the component fixes, see Outstanding issues) |
| Screens not designed | 0 |
| Shared sheets and states identified | 21 |
| Components created | 68 |
| Modules completed | 12 of 12 passed the quality gate (139 screens Q) |

### Outstanding issues

- **Figma file:** [School mobile app](https://www.figma.com/design/EsQasbTw6sp22toDsPTgC2) (created 2026-12-22). Node ids of variables, styles, components and pages are kept in `figma-state.json` next to this file; read it before drawing.
- **Fonts in Figma:** Noto Sans Ethiopic is not available in Figma, so the `Ethiopic/*` text styles use Abyssinica SIL as a stand-in (single weight). Swap the family in the styles when Noto Sans Ethiopic is added to the Figma team.
- **Icons:** the Icon component draws Material Symbols Rounded by name (the Android names the app passes to expo-symbols). iOS shows the matching SF Symbol.
- **Tints:** a tinted surface (status pill, action-tile icon tile) is a "tint" layer with layer opacity under the content, like `<Tint>` in the app; Figma instances drop the opacity of a variable-bound paint, so never use paint opacity on a bound colour.
- **Prototype links:** all eleven journeys of section 6 are linked on page 15. Linking them added four states that were missing: TD-06 "Request a home lesson" sheet (`components/home/request-sheet.tsx`), TD-12 "Completed" (`family-request-detail.tsx`), MSG-02 "Report this message" sheet and "Block this person?" alert (`message-options.tsx`).
- **Checks per module (2026-12-22):** every page from 05 to 13 ends with a section "... checks: Light, Amharic, 200% text" holding two representative screens (a list and a form or sheet) three times: in Light, in Amharic (interface text from `am.json`, sample content left as typed) and with text at 200% under the app's caps (`lib/a11y/font-scale.ts`: title 1.5x, heading 1.8x, reading text 2x, dense chips 1.3x; the native header, tab bar and status bar are not scaled, as on the phone). Results:
  - **Bindings:** a scan of every page found no unbound colour in the interface; the only fixed colours are deliberate mock-ups (camera previews and scan corners, picture placeholders, the payment provider's external page, the always-dark story viewer and classroom video tiles, native switch knobs). Texts without a style are the large countdown numbers and the 150% check frames.
  - **Light:** all 18 Light frames read correctly; measured contrast of all 248 texts against their real background passes WCAG AA, and the same measurement passes in Dark.
  - **Amharic:** layouts hold in every module (longer words wrap, nothing collides except the known tab-label issue below). Judging the true size needs Noto Sans Ethiopic: the stand-in renders smaller and wider-spaced than Latin text.
  - **200% text:** reading text reflows well (cards, lists, sheets, forms grow). The first pass found shared pieces that did not reflow; they were fixed to behave as the app's code does, and the nine screens were checked again and moved to Q:
    - **Button** (`components/ui/button.tsx`): the label wraps, centred, and the button grows in height (React Native wraps by default). The variants have a fixed width with a label that fills it; screens use Fill width (`fullWidth`) or a fixed width. Buttons that hugged their label were given their former width, and a button wider than its row is clamped to the row (ASG-04 "Change the extra time" now wraps).
    - **Text field:** the label wraps.
    - **Date switcher** (`components/attendance/date-switcher.tsx`): the date wraps to at most two lines, centred (`numberOfLines={2}`).
    - **Feed header** (`feed-header.tsx`): the school name and the title stay on one line and end in an ellipsis (`numberOfLines={1}`; the title first shrinks to 0.8); the tabs card sits below the titles, so nothing collides.
    - **Feed tabs** (`feed-tabs.tsx`): labels are dense (1.3x cap), one line, and shrink to fit down to 0.75 (`adjustsFontSizeToFit`); the 200% frame shows "Achievements" shrunk.
    - **Post card:** the author and the meta line stay on one line with an ellipsis (`numberOfLines={1}`).
    - **Staff attendance rows** (`app/staff-attendance.tsx`): name and role stay on one line with an ellipsis (`numberOfLines={1}`), the status keeps its width.
    - **Screens corrected to match the app:** the quiz top bar is a stack (time, answered, saved), not a row (`attempt-paper.tsx`); the parent feed's "Share with the class" and "My posts" are a secondary and a ghost button stacked (`class-feed.tsx`); a portfolio file's buttons wrap to a new line (`file-row.tsx`, `flexWrap`); the message composer's placeholder wraps inside the input (multiline `TextInput`).
    - **Correct as drawn:** chip rows that run off the edge are horizontal scroll rows in the app (`components/feed/chips.tsx`, used by the calendar's repeat choices) and so are the tutor's section pills; side-by-side pairs with `flex: 1` (PORT-03 "Take a photo"/"Choose from library") stay side by side and grow in height, as in the app.
    - **TD-06 booking bar:** in the app "More options" keeps its full width (`fullWidth={false}`) and "Book a lesson" gets the rest, so at 200% its label breaks inside a word. The 200% frame shows the two buttons stacked as the recommended layout; see the app findings below.
  - **Pages 03 and 04** keep their earlier checks (sign-in: Light, 150% text, Android 360, Amharic; homes: Amharic per role, Light, Android 360). HOME has no large-text frame yet.
- **Sheets on screens are frames built from the variables, not instances of the Sheet component** (custom content per sheet); page 14 holds one reference of each.
- **Findings for the app, added during stage 4 and 5:** tutor-inquiry bubbles use the accent colour for one's own messages, unlike school messaging (primary); the classroom video tiles use a fixed dark surface outside the theme tokens.
- **Findings for the app (not changed in the design):** (1) the sheet scrim is `colors.foreground` at 40%, which is a light veil in Dark mode (components/ui/sheet.tsx); a dark scrim may read better. (2) In Amharic the tab labels collide ("የቀን መቁጠሪያ" is wider than a tab at 11 px). (3) At 360 px wide the band title "My classes" wraps to two lines next to the two header buttons. (4) At large text the tutor profile's booking bar (`components/tutoring/booking-bar.tsx`) squeezes "Book a lesson" next to the non-shrinking "More options" until the word breaks; stack the two buttons (or let the row wrap) when the font scale is large. (5) At 200% staff-attendance names shrink to a few letters because the status column keeps its full width; consider letting the name take two lines.
- **Points to confirm in the code while drawing:** where "Staff attendance" appears for non-teachers (B 2.1); whether a student can take a classroom seat (D 8); the teacher-only tutor's entry to inquiries (D 8); internals of some components listed as partly read in each catalogue's last section.
