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
| AUTH-01 | Sign in (phone) | `(auth)/sign-in` | all | country picker (several countries), phone field, Send code, option tiles (Password, I'm a student, Parent code), session-ended notice, safety line, footer links; error, sending | D |
| AUTH-02 | Enter your code | `(auth)/verify` | all | 6 code slots, countdown, expired, resend cooldown, wrong code, too many attempts, network error | D |
| AUTH-03 | Password sign-in | `(auth)/password-sign-in` | all | identifier, password with show/hide, wrong details, rate limit, session-ended | D |
| AUTH-04 | Student sign-in (QR or code) | `(auth)/student-code` | S | yellow hero, camera frame (idle, success, wrong code), camera permission (ask, denied, unavailable), typed code, errors, "time to sign in again" | D |
| AUTH-05 | Invitation | `invite/[token]` | G | preview (school, child), choose phone or e-mail, code, connected; expired or used invitation | D |
| AUTH-06 | Parent code | `parent-code` | G | code slots, then the invitation flow; wrong code, rate limit | D |
| AUTH-07 | Choose your own password (modal) | shell | all | forced password change over everything, sign out | D |
| AUTH-08 | Restore offline | shell | all | offline at launch with a stored session | D |
| AUTH-09 | No app role | `(account)/no-app-role` | N | explanation, staff attendance entry where allowed, sign out | D |

### HOME: role homes and tabs (catalogue A 3.9 to 3.22, 3.32; B 2.5)

The Messages, Calendar and Feed tabs are the screens MSG-01, CAL-01 and FEED-01, drawn once with role variants.

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| HOME-T1 | Classes (teacher home) | `(teacher)/classes` | T | push prompt, offline note, today's lessons, class cards, school feed, entry cards (lesson plans, timetable, staff attendance and codes, tutoring services), empty, offline | D |
| HOME-G1 | My children (guardian home) | `(guardian)/home` | G | push prompt, child cards, fee reminder, consent prompt, waiting connection, entry cards (tutors, tutor conversations, tutoring services), "Have a parent code?"; no children | D |
| HOME-S1 | Student home | `(student)/home` | S | greeting, points summary, entry cards (my work, quizzes, exams, results, progress, calendar, portfolio, library, timetable, check in), empty | D |
| HOME-X1 | Profile tab | `(*)/profile` | T G S | avatar, name, role, links (settings, password, documents...), sign out; role variants | D |

### FAM: a guardian's child (catalogue A 3.23 to 3.25)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| FAM-01 | Child page | `child/[studentId]` | G | points (school and home, never summed), doors to attendance, work, results, progress, portfolio, timetable, fees, documents; custody-restricted hidden | D |
| FAM-02 | Child attendance | `child/[studentId]/attendance` | G | days and marks, absence report sheet | D |
| FAM-03 | Consent | `consent` | G | consent choices per child, history, saving | D |

### CLASS: the teacher's class (catalogue B 1)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| CLASS-01 | Class home | `class/[classId]` | T | class banner (class colour), action tiles, roster, queue indicator, offline | D |
| CLASS-02 | Take attendance | `class/[classId]/attendance` | T | roll with marks, slot and subject, mark sheet, save, old roll read-only, offline queue, conflict result | D |
| CLASS-03 | Attendance to check | `class/[classId]/attendance-issues` | T | conflicts (keep theirs / use mine), rejected, expired | D |
| CLASS-04 | Absence reports | `class/[classId]/absences` | T | reports from families, reason, note | D |
| CLASS-05 | Award points | `class/[classId]/points` | T | points wall, award sheet, multi-select, undo countdown, needs-work points | D |
| CLASS-06 | Classroom toolkit | `class/[classId]/toolkit` | T | the toolkit tools and their sheets | D |
| CLASS-07 | Class code | `class/[classId]/class-code` | T | rotating QR, countdown, offline warning, keep awake | D |
| CLASS-08 | Scan student cards | `class/[classId]/scan-cards` | T | camera, per-scan result, queued offline, camera permission | D |
| CLASS-09 | Add students | `class/[classId]/add-students` | T | search and pick, added | D |
| CLASS-10 | New student | `class/[classId]/new-student` | T | form, validation | D |
| CLASS-11 | Student (in class) | `class/[classId]/student/[studentId]` | T | profile at the allowed data level, actions | D |
| CLASS-12 | Student login code | `class/[classId]/student/[studentId]/code` | T | issued code and QR (once), reissue | D |
| CLASS-13 | Move student | `class/[classId]/student/[studentId]/move` | T | choose class, confirm | D |

### ATT: attendance outside a class (catalogue B 2)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| ATT-01 | Staff attendance | `staff-attendance` | T N | staff roll, correction with reason, disabled setting | D |
| ATT-02 | Check in (scan the code) | `attendance-qr/scan` | S T | camera, result sentence, online only, other schools tried | D |
| ATT-03 | Staff code | `attendance-qr/staff-code` | T N | rotating staff QR | D |
| ATT-04 | Scan staff cards | `attendance-qr/staff-cards` | T N | camera, results | D |

### Learning: assignments, results, progress, quizzes, exams, timetable, lesson plans, library (catalogue B 3 to 10)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| ASG-01 | My work | `assignments/mine` | S | due, submitted, marked, empty | D |
| ASG-02 | Child's work | `assignments/child/[studentId]` | G | as ASG-01 for one child | D |
| ASG-03 | Class assignments | `assignments/class/[classId]` | T | list per class, states | D |
| ASG-04 | One assignment | `assignments/item/[assignmentId]` | T G S | brief, submission (student), feedback, extension sheet; role variants | D |
| GRD-01 | Results | `grading/results` | G S | published results | D |
| GRD-02 | Class assessments | `grading/class/[classId]` | T | list, create | D |
| GRD-03 | Assessment marks | `grading/assessment/[assessmentId]` | T | mark entry per student | D |
| PRG-01 | Learning progress | `progress` | G S | curriculum progress | D |
| PRG-02 | Class progress | `progress/class/[classId]` | T | per outcome | D |
| QUIZ-01 | My quizzes | `quizzes/mine` | S | open, done | D |
| QUIZ-02 | Child's quizzes | `quizzes/child/[studentId]` | G | results | D |
| QUIZ-03 | Quiz attempt | `quizzes/attempt/[attemptId]` | S | questions, progress, submit | D |
| QUIZ-04 | Quiz review | `quizzes/review/[quizId]` | T G S | answers and marks | D |
| EXAM-01 | My exams | `exams/mine` | S | upcoming, available | D |
| EXAM-02 | Exam sitting | `exams/sitting/[sittingId]` | S | intro, running with timer, after | D |
| EXAM-03 | Child's exams | `family-exams/[studentId]` | G | list, unavailable | D |
| TT-01 | My lessons (week) | `timetable` | T G S | week navigation, days, changed lessons, empty week, not switched on | D |
| TT-02 | Class week | `timetable/classes/[classId]` | T G | as TT-01 for one class | D |
| PLAN-01 | Lesson plans | `lesson-plans` | T | list | D |
| PLAN-02 | One plan | `lesson-plans/[planId]` | T | content, edit | D |
| PLAN-03 | New plan | `lesson-plans/new` | T | form | D |
| LIB-01 | Library | `library` | T G S | collections, search | D |
| LIB-02 | Collection | `library/collection/[collectionId]` | T G S | resources | D |
| LIB-03 | Resource | `library/resource/[resourceId]` | T G S | viewer | D |

### FEED and PORT: feed, stories, portfolio; PTS: student points (catalogue C A, D, F)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| FEED-01 | Feed tab | `(guardian|student)/feed` | G S | feed header with school switcher, stories strip, tabs Feed/Photos/Activities/Achievements, posts, withheld media, empty, needs a connection | D |
| FEED-02 | Post | `feed/post/[postId]` | T G S | post, comments, reactions, seen count, "..." menu | D |
| FEED-03 | Class feed | `feed/class/[classId]` | T G S | as FEED-01 for one class, compose entry | D |
| FEED-04 | School feed | `feed/school/[schoolId]` | T G S | school posts | D |
| FEED-05 | My posts | `feed/my-posts` | T G S | own posts and their status | D |
| FEED-06 | Approvals | `feed/approvals` | T | pending contributions, approve or decline | D |
| FEED-07 | Composer | `feed/compose` | T G S | post, story, contribution; photos, tags, schedule, consent gate | D |
| FEED-08 | Story | `feed/story/[storyId]` + viewer | T G S | full-screen story viewer | D |
| PORT-01 | My portfolio | `portfolio/mine` | S | items by status | D |
| PORT-02 | Portfolio item | `portfolio/item/[itemId]` | T G S | item, media or withheld, review, comments, history | D |
| PORT-03 | Compose / quick capture | `portfolio/compose` | T S | text, photo, scan, drawing; audience; consent gate | D |
| PORT-04 | Collections | `portfolio/collections` | S | list | D |
| PORT-05 | Collection | `portfolio/collection/[collectionId]` | S T G | items | D |
| PORT-06 | Collection form | `portfolio/collection-form` | S | modal form | D |
| PORT-07 | Showcase | `portfolio/showcase` | T G S | featured work | D |
| PORT-08 | Review queue | `portfolio/queue/[classId]` | T | items to review, approve with narrower audience | D |
| PORT-09 | Capture picker | `portfolio/capture` | T | choose students then capture | D |
| PORT-10 | Child's portfolio | `portfolio/child/[studentId]` | G | approved items | D |
| PTS-01 | Points tab | `(student)/points` | S | school and home points apart, skills, badges | D |

### Communication: MSG, ANN, NOTIF, CAL (catalogue C B, C; A 3.26, 3.34 to 3.36)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| MSG-01 | Inbox | `(*)/messages` | T G S | conversations, unread, empty, needs a connection | D |
| MSG-02 | Conversation | `messages/[conversationId]` | T G S | messages, composer, unsent outbox, observer or closed (no composer), safeguarded notice | D |
| MSG-03 | People | `messages/[conversationId]/people` | T G S | members by role label | D |
| MSG-04 | New message | `messages/new` | T G | guardian: a child's teachers; teacher: class, student, guardian label; no picker for students | D |
| MSG-05 | New group | `messages/new-group` | T | group form | D |
| MSG-06 | Groups | `messages/groups` | T | groups | D |
| MSG-07 | Scheduled | `messages/scheduled` | T | scheduled messages | D |
| MSG-08 | Blocked people | `messages/blocked` | T G S | list, unblock | D |
| ANN-01 | Announcements | `announcements` | T G S | list, needs acknowledgement | D |
| ANN-02 | Announcement | `announcements/[announcementId]` | T G S | text, acknowledge, report | D |
| ANN-03 | My announcements | `announcements/mine` | T | drafts, scheduled, published | D |
| ANN-04 | Compose | `announcements/compose` | T | audience, type, text, preview count, confirm, schedule | D |
| ANN-05 | Who has read it | `announcements/report` | T | delivery and read counts | D |
| NOTIF-01 | Notifications | `notifications` | T G S | list, unread, empty | D |
| CAL-01 | Calendar | tabs and `events` | T G S | month grid (Gregorian or Ethiopian display), day list, sources, zone note | D |
| CAL-02 | Event | `events/[eventId]` | T G S | details, RSVP, occurrence | D |
| CAL-03 | New or edit event | `events/compose` | T G | form with explicit zone, recurrence, warning before schedule change | D |

### FEE and DOC: fees, payments, documents (catalogue C E; A 3.33)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| FEE-01 | Fees | `fees` | G | invoices per child, balance, reminders | D |
| FEE-02 | Invoice | `fees/invoice/[invoiceId]` | G | lines, pay sheet | D |
| FEE-03 | Payment status | `fees/payment/[paymentId]` | G | pending, confirmed, failed | D |
| FEE-04 | Payment return | `fees/returned` | G | back from the provider | D |
| FEE-05 | Receipts | `fees/receipts` | G | list | D |
| FEE-06 | Receipt | `fees/receipt/[receiptId]` | G | receipt | D |
| FEE-07 | Credit | `fees/credits` | G | credit balance and use | D |
| DOC-01 | Documents | `documents` | G S | report cards and transcripts | D |

### TD and INQ: tutors for families (catalogue D 1, 2)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| TD-01 | Find a tutor | `tutor-directory` | G | search bar, filter sheet with footer, removable chips, ordering note, short tutor cards, gates (off, not verified) | D |
| TD-02 | Group classes | `tutor-directory/group-classes` | G | search card, filters, class cards with time pills | D |
| TD-03 | My lessons | `tutor-directory/lessons` | G | lessons by status | D |
| TD-04 | Saved | `tutor-directory/saved` | G | saved tutors | D |
| TD-05 | Learners | `tutor-directory/children` | G | learners, learner sheet | D |
| TD-06 | Tutor profile | `tutor-directory/[tutorId]` | G | profile, reviews (only when sent), bottom action bar, booking sheet, More options sheet | D |
| TD-07 | Confirm lesson | `tutor-directory/book/...` | G | schedule, learner, family notice sheet, hold | D |
| TD-08 | Lesson | `tutor-directory/lesson/[bookingId]` | G | waiting for payment, booked, join window, completed, cancelled, disputed; cancel and dispute sheets; review | D |
| TD-09 | Lesson payment status | `tutor-directory/lesson-payment/[paymentId]` | G | pending, confirmed, failed | D |
| TD-10 | Lesson receipt | `tutor-directory/receipt/[bookingId]` | G | receipt | D |
| TD-11 | My home requests | `tutor-directory/home-requests` | G | list | D |
| TD-12 | Home request | `tutor-directory/home-requests/[requestId]` | G | waiting, proposed times, address form, protected address reveal | D |
| TD-13 | Group class | `tutor-directory/group-class/[classId]` | G | class, weekly times sheet | D |
| TD-14 | Enrol or request a place | `tutor-directory/group-class/[classId]/enrol` | G | learners, hold and pay or send request | D |
| TD-15 | My group classes | `tutor-directory/group-enrolments` | G | enrolments | D |
| TD-16 | Enrolment | `tutor-directory/group-enrolments/[enrolmentId]` | G | sessions, join, cancel, dispute, review | D |
| TD-17 | Group payment status | `tutor-directory/group-payment/[paymentId]` | G | as TD-09 | D |
| TD-18 | Group receipt | `tutor-directory/group-receipt/[enrolmentId]` | G | receipt | D |
| TD-19 | Group place (at a home) | `tutor-directory/group-places/[placeId]` | G | status, protected venue | D |
| INQ-01 | Tutor conversations | `tutor-inquiries` | G Tu | list | D |
| INQ-02 | Inquiry | `tutor-inquiries/[inquiryId]` | G Tu | conversation, "..." menu (report, close, block) | D |
| INQ-03 | Contact a tutor | `tutor-inquiries/new/[tutorId]` | G | notice tick, learner, subject, message | D |
| INQ-04 | Blocked people | `tutor-inquiries/blocked` | G Tu | list | D |

### TS and ROOM: the tutor's own area and the classroom (catalogue D 3, 4)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| TS-01 | My services | `tutor-services` | Tu | services, switches, service sheet with price floor, pause, delete | D |
| TS-02 | Lessons (tutor) | `tutor-services/lessons` | Tu | lessons, start, cancel | D |
| TS-03 | Group classes (tutor) | `tutor-services/group-classes` | Tu | classes, new class, send for review | D |
| TS-04 | Weekly time | `tutor-services/group-sections/[sectionId]` | Tu | places, venue (protected), publish, start | D |
| TS-05 | Reviews | `tutor-services/reviews` | Tu | reviews, one reply, report | D |
| TS-06 | Home requests (tutor) | `tutor-services/home-requests` | Tu | requests | D |
| TS-07 | Home request (tutor) | `tutor-services/home-requests/[requestId]` | Tu | accept, propose, decline, address reveal, complete | D |
| TS-08 | Wallet | `tutor-services/wallet` | Tu | balances, ledger, payout account (protected), request payout, timeline | D |
| TS-09 | Verification | `tutor-services/verification` | Tu | requirements, upload, send for review | D |
| TS-10 | Time off | `tutor-services/time-off` | Tu | periods, add | D |
| ROOM-01 | Lesson classroom | `tutor-classroom/[bookingId]` | G S Tu | intro, join, host, watch, in room, left | D |
| ROOM-02 | Group classroom | `tutor-classroom/group/[sessionId]` | G S Tu | as ROOM-01 | D |

### SET: account and settings (catalogue A 3.27 to 3.29)

| ID | Screen | Route | Roles | Must show | Status |
|---|---|---|---|---|---|
| SET-01 | Settings | `settings` | all | role switcher (several roles), language, theme, calendar display (two or more calendars), data saver, notifications, sign out | D |
| SET-02 | Change or set password | `change-password` | all | form, policy errors | D |
| SET-03 | Service status | `status` | all | status | D |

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
| 8 Quality review | whole file, prototype flows | n/a | partly: cover and index (page 00), 6 of 11 journeys linked (page 15); see Outstanding issues |

**Quality gate after each module:** look at every frame on screen; every colour, text and spacing value bound to a variable or style; components used instead of copies; Auto Layout on every frame and list; all states in the "Must show" column present; light mode checked by switching the variable mode; the journeys of the module linked.

## 8. Progress checklist

| Measure | Count |
|---|---|
| Screens identified | 139 |
| Screens designed | 139 (421 screen frames with their states) |
| Screens needing refinement | 0 |
| Screens not designed | 0 |
| Shared sheets and states identified | 21 |
| Components created | 68 |
| Modules completed | 12 of 12 designed (status D); none marked Q yet, see below |

### Outstanding issues

- **Figma file:** [School mobile app](https://www.figma.com/design/EsQasbTw6sp22toDsPTgC2) (created 2026-12-22). Node ids of variables, styles, components and pages are kept in `figma-state.json` next to this file; read it before drawing.
- **Fonts in Figma:** Noto Sans Ethiopic is not available in Figma, so the `Ethiopic/*` text styles use Abyssinica SIL as a stand-in (single weight). Swap the family in the styles when Noto Sans Ethiopic is added to the Figma team.
- **Icons:** the Icon component draws Material Symbols Rounded by name (the Android names the app passes to expo-symbols). iOS shows the matching SF Symbol.
- **Tints:** a tinted surface (status pill, action-tile icon tile) is a "tint" layer with layer opacity under the content, like `<Tint>` in the app; Figma instances drop the opacity of a variable-bound paint, so never use paint opacity on a bound colour.
- **Prototype links:** journeys 1, 2, 3, 6, 8 and 9 of section 6 are linked on page 15 (frames cloned there, each with a flow starting point). Journeys 4, 5, 7, 10 and 11 are not linked yet.
- **Not yet checked per module:** Light mode was checked on AUTH and HOME only (every frame is variable-bound, so the others switch too, but nobody has looked at them); Amharic was drawn for sign-in and one home per role, not for "one long form"; 150% text only on AUTH-01; 200% text nowhere. Screens stay at status D until these checks and a review pass move them to Q.
- **Sheets on screens are frames built from the variables, not instances of the Sheet component** (custom content per sheet); page 14 holds one reference of each.
- **Findings for the app, added during stage 4 and 5:** tutor-inquiry bubbles use the accent colour for one's own messages, unlike school messaging (primary); the classroom video tiles use a fixed dark surface outside the theme tokens.
- **Large text:** one frame per module at 150% (AUTH-01). The 200% check is still to do; HOME has no large-text frame yet.
- **Findings for the app (not changed in the design):** (1) the sheet scrim is `colors.foreground` at 40%, which is a light veil in Dark mode (components/ui/sheet.tsx); a dark scrim may read better. (2) In Amharic the tab labels collide ("የቀን መቁጠሪያ" is wider than a tab at 11 px). (3) At 360 px wide the band title "My classes" wraps to two lines next to the two header buttons.
- **Points to confirm in the code while drawing:** where "Staff attendance" appears for non-teachers (B 2.1); whether a student can take a classroom seat (D 8); the teacher-only tutor's entry to inquiries (D 8); internals of some components listed as partly read in each catalogue's last section.
