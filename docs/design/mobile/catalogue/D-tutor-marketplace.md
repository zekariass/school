# Group D: Tutor marketplace (apps/mobile), as built on origin/main (PRs #281 and #283 merged)

All paths are under `apps/mobile/src`. 35 route screens: tutor-directory 19, tutor-inquiries 4, tutor-services 10, tutor-classroom 2 (plus 4 `_layout` files).

## 0. Cross-cutting

**Access and roles**
- Mobile has three role shells: guardian, teacher, student. There is no "tutor" role; a tutor is a user with a tutor profile using the teacher or guardian shell.
- `app/_layout.tsx` guards `tutor-directory` with `Stack.Protected` for `activeRole === 'guardian'` only.
- `tutor-inquiries`, `tutor-services`, `tutor-classroom` sit under `Protected guard={signedIn}`: any role shell can reach them; API capabilities decide what is shown.
- Entry cards: guardian Home (`app/(guardian)/home.tsx`) has `TutorDirectoryEntry` ("Tutors"), `TutorInquiriesEntry` ("Tutor conversations"), `TutorServicesEntry` ("My tutoring services", quiet). Teacher Classes tab has `TutorServicesEntry` only. Students get no entry card (notification or deep link only).
- Notification routes (`lib/notifications/routes.ts`, `lib/tutoring/notifications.ts`, `lib/groups/notifications.ts`): family booking notice -> lesson; family group notice -> enrolment; family place notice -> place; tutor lesson notice -> tutor Lessons list; wallet/payout notice -> Wallet; group-section notice -> section; group-class review notice -> tutor Group classes; inquiry notice -> `/tutor-inquiries/{id}`. Only a checked UUID is used from the path.

**Gates**
- `DirectoryGate` (directory capabilities): hidden (404, `tutor.directory_disabled`, `enabled=false`) -> "Not available / This isn't available right now"; loading -> spinner, or "needs a connection" when paused; error -> banner + Retry; `mayUse=false` -> sentence "Only adults whose account has been verified can use the tutor directory. Your account isn't verified yet."; open -> screen.
- `TutorGate`: needs `enabled && hasProfile`; 404/403 -> "nothing here".
- Inquiry screens: own gate from inquiry capabilities (`mayInquire`, `isTutor`, `familyNotice`).

**Standard state components**
- `NothingHere`: help-circle icon, "Not available".
- `NeedsConnection`: wifi-off icon, "You need a connection. Connect to the internet to see tutors", ghost Retry.
- `Failure`: transport error -> NeedsConnection; else `ProblemBanner` with the API's words + Retry.
- Reads are `networkMode:'online'` (offline = "needs a connection"). Sensitive writes (hold, address, venue, payout account, review, join, cancel) are `networkMode:'always'`: fail at once offline, never queued. Everything memory only.

**Look**
- Segment pills: horizontal scroll row, min height 44, full radius; active = `accent` fill + primary icon; inactive = `muted`.
- Lesson status pill: outlined, full radius; green (CONFIRMED, IN_PROGRESS, COMPLETED), red (CANCELLED, DISPUTED), grey otherwise. Word carries meaning.
- `Card`: radius 2xl, shadow in light mode, 1px border in dark.
- `Sheet`: bottom modal, max 85% height, title, scroll body, optional pinned footer under a top border, `avoidKeyboard`.
- `ChoiceField`: bordered field (caption label + current value); tap opens a nested Sheet of radio rows (first row "Any"/custom none label).
- `ChipSelect`: wrapped chips; multi-select shows a checkmark.
- Prices/totals/refunds are always the API's figures; the phone computes none.

**Privacy**
- Routes hold ids only (confirm route also holds start instant + minutes; enrol route holds class id + weekly time id). Titles are fixed words.
- Home address, HOME venue and payout account number are shown/typed only under screenshot protection; auto-hide after 2 min, on background, focus loss, unmount.
- Ratings drawn only when the API sends them.

## 1. Tutors area (guardian shell) `/tutor-directory/*`

Stack header title "Tutors", `HeaderBack`. Family list screens use `TutoringPage` (scroll screen inside DirectoryGate + segment row). Segment pills in order (en labels): Find a tutor, Group classes, My lessons, Saved, Learners (key is "children"). My lessons / My group classes / My home requests all highlight "My lessons"; `LessonsSwitch` moves between them.

### 1.1 Find a tutor — `/tutor-directory` (index)
- Roles: guardian shell + API `enabled && mayUse`.
- Purpose: search verified, listed tutors.
- Layout top to bottom:
  - Muted intro (this tab only): "Find a tutor for one-to-one lessons or a group class, online or at home."
  - Segment row.
  - Search bar row: full-radius text field, placeholder "Subject or tutor name", search-icon button at its end (search sent only by keyboard Search key or that icon); round 52pt Filters button with count badge (accent fill + primary border when filters set); inline destructive error for query too short/long.
  - Removable chips row, label "Filters in use": accent pills with x icon (removes that filter and re-searches) + "Clear filters" link. If only words typed, just the "Clear filters" link.
  - "How results are ordered": collapsible row (info icon, chevron) opening a Card with numbered API factors ("Match to your search words", "Recently updated listings", "Daily rotation among equals") and, if `paidPlacement=false`, "Nobody can pay to be shown higher." Drawn only if API sent known factors.
  - Results list of TutorCards; ghost "Show more".
- Tutor card (whole card opens profile; name is the link, heart its own button): 52pt photo (or person mark); name + verified seal only if VERIFIED; "From {amount} for {n} min" in primary (else informative rate "From X per hour" or "No rate given"); heart Save at right; one-line headline; tags (max 2 subject tags in brand tint with level range, "+N", icon-only kind tags video/audio/home); row of rating (only if API sent it, never zero) and "Years of experience: N"; caption "Available: Mon, Tue" / "Available every day" + areas; "Not accepting new learners" only when `acceptingLearners===false`. "Recently booked" not on card.
- Filter sheet ("Filters"), footer: primary "Show tutors", ghost "Clear filters". Collapsible sections with numeric count badges:
  - Subject and level (open by default; only if curriculum data): Subject, Level ChoiceFields (level list follows subject's version).
  - Lessons (open by default): "How lessons happen" chips Online / At home (clearable; At home reveals cascading Area ChoiceFields "Area", "Within {name}" with "All", and hides classroom group); "Video or audio" chips Video / Audio only; "Kind of lesson" One to one / Group (Group note: "Shows tutors with a group class open for enrolment. The classes themselves are under Group classes."); "Lesson length" chips "45 min" (only if API lists lengths).
  - Price (only if country currency known): "Lowest price (ETB)", "Highest price (ETB)" decimal fields, note "For one lesson of the chosen length, or per 60 minutes."; force-opens on error.
  - When: Day, "Free from", "Free until" ChoiceFields + note "Times of day are the tutor's own." or "Choose both times, or neither."
  - More: "Learner's age" chips (Primary, Lower secondary, Upper secondary, Adult); "Teaching language" ChoiceField; switch "Only tutors accepting new learners".
- States: loading; offline; error banner (next-page failure retries next page); 404 -> nothing here; empty: "No tutors found" + "No tutors are listed yet. Please check again later." / filtered "No tutor matches these filters. Remove one or try other words." + ghost "Clear filters". Identical search re-sent does nothing unless last failed (searches are counted).
- Navigates: profile; other tabs.

### 1.2 Group classes (search) — `/tutor-directory/group-classes`
- 403 `tutoring.group_classes_disabled` -> EmptyState "Not open yet / Group classes are not open in your country yet."
- Layout: a Card with TextField "Search group classes" (hint "A subject, a topic or a word from the title"), primary "Search", row of ghost "Filters ({n} set)" and "Clear"; horizontal subject chip row (first "All subjects"; tapping searches at once); "Filters in use" removable chips (subject, "Tutor: {name}", age group, at home, places left); GroupClassCards; "Show more".
- Filter sheet "Filters", footer "Show classes" + "Clear": Level, Subject, "Who is it for?" chips (adults or an age group; note "A class is for adults or for one group of children, never both."), switch "At home", "Video or audio" (hidden when At home), "Price of one class" min/max (hidden when At home), "Day and time" (day, from, until), switch "Only classes with places left".
- Group class card: 140pt picture; title (tap target); caption "{amount} per class · {n} min · For adults/For children: …" (no price for class at a place); subject; for a place: "Held in {area}" + "paid directly to the tutor"/"price arranged" line; tutor line (photo, name, verified tag); link "Only this tutor's classes" (narrows search); "Choose a time to enrol" (home: "…to ask for a place") with pills of next weekly times (full = disabled) + zone caption; primary "View the class".
- States: loading, offline, error, "Not open yet", empty ("No group classes" + body or filtered body + ghost "Clear"), Show more.
- Navigates: `/tutor-directory/group-class/{id}`; time pill goes straight to the enrol route.

### 1.3 My lessons — `/tutor-directory/lessons`
- Layout: SegmentedControl Upcoming | Past; one scrolling chip row only when useful: lesson-kind chips (Online lessons / Home requests / Group classes) then a divider then "Show lessons of" child chips ("All learners" + each child; only with more than one learner); lesson rows.
- Row: 72pt accent date tile (weekday + time in viewer zone); status pill + primary tag "Today"/"Tomorrow"; tutor name (heading); "For {name}"; date line; "Online, with video · 45 min"; chevron. Under the row: primary "Join the lesson" when window open (from 10 min before, `canJoin`) or caption "You can join from ten minutes before the start."
- States: loading, offline, error; empty upcoming "No lessons coming up / When you book a lesson it appears here." + ghost "Find a tutor"; empty past "No past lessons yet / Lessons that are over appear here."; Show more.
- Lesson statuses shown: Waiting for payment (HELD), Hold ran out (EXPIRED), Booked (CONFIRMED), In progress, Completed, Under review (DISPUTED), Cancelled, Refunded.

### 1.4 Saved — `/tutor-directory/saved`
- Same TutorCards for saved tutors who are in the directory now (a tutor who leaves drops out, returns when listed again). States: loading, offline, error, empty (heart icon "No saved tutors yet / Tap the heart on a tutor to keep them here."), Show more.

### 1.5 Learners (My children) — `/tutor-directory/children`
- Sections: "You"; "From your school" (hint "These come from your school's records and can't be changed here.", read-only); "Added by you". Learner card: first name heading, caption "Age: 9 · Grade: 4", ghost Edit (if changeable), destructive Remove (if deletable; native Alert "Remove this child?" / "The child is taken off your list. A child with a lesson still ahead cannot be removed." Cancel/Remove; refusal banner "We couldn't remove this child."). Primary "Add a child", or caption "You can add up to {max} children." at the limit.
- LearnerSheet ("Add a child"/"Edit child"): "First name" (hint "A first name only."), "Month of birth" ChoiceField (default "Not chosen"), "Year of birth" number, "Grade (optional)" ChoiceField (only if curriculum levels exist), caption "Tutors see only the first name, the age and the grade of a child they teach.", inline field errors, failure banner, primary Save, ghost Cancel. Retry keeps its Idempotency-Key.
- States: loading, offline, error, empty "No children yet / Add a child to book lessons for them…".

### 1.6 Tutor profile — `/tutor-directory/{tutorId}`
- Roles: guardian shell + directory open. Scrolling profile + fixed bottom action bar.
- Header: 128pt photo; name (title); "Verified" tag if VERIFIED; "Years of experience: N"; "Accepting new learners"/"Not accepting new learners" only if API sent `acceptingLearners`; RatingSummary (stars, average, "N reviews", "recently booked" trend line) only if API sent a rating.
- Under header: ghost Save (becomes "Saved"; failure caption in API words) and ghost Share (only if `EXPO_PUBLIC_WEB_URL` set; link holds tutor id only); headline (heading).
- Section Cards: About (bio folded to 5 lines, "Read more/Show less"); Lessons (per service: kind line Online with video/audio only/At your home, description, price lines "45 min: ETB 300", HOME note "Payment for home lessons is arranged directly with the tutor, not through this platform.", learner ages, "Book at least N h ahead · up to N days ahead", "Comes to: …", travel text; empty "This tutor has no lessons to book yet."); Subjects and grades (expandable per level with +/- icon, "Other subjects"); Education and Certifications (VERIFIED only: title, institution, "Degree · 2018"; never a document); Languages; Places (areas only, never an address; "Main place"); Usual weekly times ("Mon 09:00 – 12:00", zone caption, "These are usual times, not bookings."); Reviews (only while a rating exists; ReviewCards with stars, date, "Parent · level · subject", plain words, "Edited by its author.", tutor reply, "Report this review"; Show more).
- Below sections: Home request info card (if an active HOME service: "Request a home lesson", how it works, "Comes to" areas, "Ask at least N hours ahead", payment note, ghost "My home requests" -> `/tutor-directory/home-requests`); ghost "Report this profile" (ReportSheet, target TUTOR_PROFILE).
- Bottom booking bar (card colour, top border, safe-area padded; drawn only when there is an action). `barLayout`:
  - online: price line "From {amount} for {n} min" above row [compact ghost "Message tutor"] [primary "Book a lesson"].
  - home: row [compact ghost "Message tutor"] [primary "Request a home lesson"]; caption above when service `canBook` is off with API block reason ("This tutor can't be booked yet. You can still message them." / "Booking is not open yet. You can message the tutor now." / "This tutor has not yet met the requirements to teach children, so can't be booked for a child yet." / "The tutor has paused this lesson for now." / "Booking is not open yet because payments are switched off.").
  - both: price line, then [ghost "More options"] [primary "Book a lesson"].
  - message (nothing bookable but messaging allowed): single full-width secondary "Message tutor".
  - none: no bar.
- "Message tutor" offered only if inquiry capabilities `mayStart` (not a tutor, family notice present) and tutor not `acceptingLearners=false`.
- Sheets from here: Booking sheet, More options sheet, Home request sheet (nested inside More options when opened there), ReportSheet.
- States: loading, offline, error; 404 (tutor left the directory) -> "nothing here" and no bar, even over data in memory.

**Booking sheet** ("Book a lesson", pinned footer)
- Body: "Lesson" chips (if >1 online service; else plain label); "Length" chips ("45 min · ETB 300"); week strip (44pt left/right arrows "Earlier week"/"Later week", disabled at today / booking horizon; seven columns weekday + day number in display calendar in a 34pt circle; selected = primary fill; past/no-slot days dimmed and disabled; on a muted rounded strip); times fetched only when service `canBook`: spinner, error banner, "No free times this week. Try another week."; for the chosen day a day label and times grouped Morning (<12:00), Afternoon (12:00–17:00), Evening (>=17:00) in viewer zone, each group a caption + wrapped radio time pills (min 84 wide, 44 tall; chosen = primary fill); captions "Times are in {zone}." and "The tutor's own time zone is {zone}." when different; ghost "Message tutor" at the end (closes sheet first).
- Footer: caption = block reason if service can't be booked, else "Choose a time to continue.", after a pick "Thu 10 Dec, 2:30 PM · 45 min"; primary "Continue" disabled until a time is chosen and no block.
- Continue closes sheet and pushes the confirm route (ids, start instant, minutes only).

**More options sheet** ("More options"): Home request button (+ block caption), secondary "Message tutor"; the home request sheet is mounted inside it.

**Home request sheet** ("Request a home lesson", avoidKeyboard)
- Description, payment note, caption "You don't give your address now. You are asked for it only after the tutor accepts."; "Who is the lesson for?" radio learners (spinner while loading, "Add the child the lesson is for." if none, ghost "Add a child" opening LearnerSheet inside this sheet, required error); "Your area" ChoiceField (only areas tutor covers; hint "This is the area you live in, not your address."); "Times that suit you" (1–5 time rows, see section 6); "What the learner needs (optional)" multiline with limit and hint "Please don't write your address here."
- Failure banner; if API says a request exists: ghost "See your open request". Buttons: primary "Send the request", ghost Cancel. `networkMode:'always'`, Idempotency-Key per unchanged body. Success -> `/tutor-directory/home-requests/{id}`. Clock re-read at send.

### 1.7 Confirm lesson (hold) — `/tutor-directory/book/{tutorId}/{serviceId}?start=&minutes=`
- Bad params -> "nothing here", no request.
- Card "Your lesson": tutor name, kind, "45 min", "Price: {amount}". Card "Schedule": date/time in viewer zone, zone caption, tutor-zone caption, ghost "Change" (back). "Who is the lesson for?" radio learners (auto-selected only if exactly one), minor note "This is a lesson for a child. You stay the booking adult and can watch the lesson.", ghost "Add a child" (LearnerSheet). Caption "Choose who the lesson is for." Primary "Hold this time and go to payment" + hint "The time is held for you while you pay. Nothing is charged until you pay."
- Sheets: FamilyNoticeSheet, LearnerSheet.
- States: loading, offline, load failure; hold error banner; taken slot "Somebody else took this time. Choose another one." + secondary "Choose another time"; 429 "Please wait {n} seconds and try again."; offline fails at once.
- Success: `router.replace` to the lesson page.
- FamilyNoticeSheet: API title; intro "Please read this and accept it before you book. The lesson's audio and video pass through a video provider."; API text; primary "I accept"; ghost Cancel. Accepting sends that version then re-asks the hold. Reused for group enrolment in "class" wording.

### 1.8 Lesson detail — `/tutor-directory/lesson/{bookingId}`
- Card: status pill, tutor name, "Lesson reference: …", kind, "For {name}" (or "For a learner who is no longer listed"), date/time, zone, length, price.
- Pay card while HELD: "Pay to confirm the lesson", big countdown mm:ss (destructive in last minute), hint, primary "Pay {amount}" (disabled unless `canPay`) -> native Alert "Pay on the payment page" (Cancel/Continue) -> provider page in in-app browser -> lesson payment status route. Other pay states: "The hold ran out" (EXPIRED; "nothing was charged"; button "Choose a time" -> tutor profile); "Checking your time" (local countdown at zero, server still HELD).
- Join card when CONFIRMED/IN_PROGRESS: "The lesson"; window open -> primary "Join the lesson" (+ ghost "Watch the lesson" when `canObserve`); else "You can join from {time}." / "You can join from ten minutes before the start." / "The lesson is over."; caption "The lesson is not recorded."
- Destructive "Cancel the lesson" (`canCancel`); ghost "View the receipt" (CONFIRMED, IN_PROGRESS, COMPLETED, DISPUTED, CANCELLED, REFUNDED); Cancelled card (CANCELLED/REFUNDED: "This lesson was cancelled", by you/tutor/platform, reason); Refund card ("A refund is owed to you. Finance will return the money." / "Finance approved the refund…" / "The money was returned to you." + API amount); Dispute card ("Your report", reason, "We are looking at it." or "Decided: the lesson counts as given." / "Decided: you get your money back."); ghost "Report a problem with the lesson" (`canDispute`); Review panel (section 6); ghost "Report this lesson" (paid statuses).
- Sheets:
  - Cancel sheet: "Cancel this lesson?", body "A cancellation before the free period ends returns the full amount. Platform finance returns the money.", "Free cancellation until {time}.", reason chips (My plans changed, The lesson is no longer needed, The learner is unwell, A technical problem, Another reason), destructive "Cancel the lesson" (disabled until reason) + ghost "Keep the lesson". `networkMode:'always'`.
  - Dispute sheet: "Report a problem", "Tell us what went wrong. Platform operations read this and decide.", reason chips (The tutor did not come, The lesson was cut short, A technical problem, Not what was described, A problem with the tutor's conduct, Another problem), multiline "More details (optional)" max 1,000, primary "Send" (needs reason), ghost Cancel.
  - RateSheet, WithdrawSheet, ReportSheet.
- States: loading, offline, error, 404 "nothing here"; all held/paid/cancelled/refunded/disputed handled as above.

### 1.9 Lesson payment status — `/tutor-directory/lesson-payment/{paymentId}?bookingId=`
- Shared `PaymentStatus` (fees component) with lesson words. Non-UUID ids -> unknown-payment card ("We can't tell which payment this was").
- Centered Card: 64pt icon tile, heading + body per outcome, "Amount of this payment: …". Outcomes: succeeded "Payment confirmed"; pending "Not confirmed yet"; review "This payment is being checked" (do not pay again); failed "The payment did not go through"; cancelled "The payment was not completed"; reversed "This payment was reversed".
- Buttons: ghost "Check again" (pending/failed/cancelled); primary "Back to the lesson" (dismissTo); ghost "My lessons".
- Server asked on arrival and on app foreground; provider redirect never trusted. Offline: "we will confirm and show it when it is paid"; never claims a result. Loading: inline alert row "Checking with the payment service".

### 1.10 Lesson receipt — `/tutor-directory/receipt/{bookingId}`
- Card "Receipt for {reference}" + hint "What you paid for this lesson." + label/value rows: Receipt number, Lesson reference, Kind of lesson, Tutor, When (with zone), Length, Amount paid (heading), Paid on, Paid with, Payment reference, The lesson (status), Refund. Names no child. Ghost "Share receipt" (plain text, system share sheet), caption "This receipt does not name the child.", ghost "Back to the lesson".
- States: 404 `tutoring.receipt_not_found` -> "This lesson has no receipt: no payment of yours was recorded for it." + back; other 404 -> nothing here; loading, offline, error.

### 1.11 My home requests — `/tutor-directory/home-requests`
- LessonsSwitch SegmentedControl "Online lessons | Home requests | Group classes" (Home/Group appear only once the family has at least one request/enrolment; current page always shown); payment note "Payment is arranged directly with the tutor. Nothing is paid or charged through this platform for home lessons."; clearable status chips (Waiting for the tutor, Accepted, Declined, Other times proposed, Completed, Cancelled); rows (pressable bordered cards): status chip, "With {tutor}", "for {name}", "Agreed: {when}"/"Proposed: {when}"/"You asked for: {when}", zone caption.
- States: loading, offline, error; empty (house icon, "My home requests", body or filtered body, ghost "Find a tutor" when unfiltered); Show more.

### 1.12 Home request detail (family) — `/tutor-directory/home-requests/{requestId}`
- Card: status chip, "Home lesson with {tutor}", status sentence (REQUESTED "Waiting for the tutor to answer. They have until {until}."; ACCEPTED "The tutor accepted. Give your address so they know where to come." / "…and you gave the address."), "For" first name (or learner-unavailable text), "What you wrote", times list ("Times you asked for" / "The tutor proposes" / "Agreed times").
- PROPOSED: Card "The tutor proposes other times" with tickable time choices, primary "Accept" (ticked times), destructive "Decline" (reason flow); if only cancel allowed: "Cancel the request".
- ACCEPTED + `canGiveAddress`: AddressForm Card. ACCEPTED + `canReadAddress` + address given: AddressReveal Card + "You can read the address until {until}."
- DECLINED/CANCELLED: Card "This request is over" with who ended it + reason. COMPLETED: "This home lesson arrangement is complete." Payment note always. Destructive "Cancel the request" (REQUESTED/ACCEPTED, `canCancel`).
- ReasonAction sheet: title, optional description, radio list "Why?" (Not available then, Outside the area I cover, I don't teach that subject, The times don't fit, I changed my mind, I found another tutor, I can't make it, Another reason; family/tutor lists differ), destructive confirm, error.
- Address form: "Give your address"/"Change your address"; body "Only this tutor sees it, only now that they accepted, and it is erased when the arrangement ends."; multiline "Address" (hint "Plain text, 5 to 300 characters."); primary "Send the address"/"Replace the address"; "The address was saved. The tutor can see it now." Typed text cleared on app background; mutation reset after every outcome.
- Address reveal: Card with pin icon, "Address", hidden caption "The address is hidden. Show it only when you need it.", primary "Show the address"; shown = muted box with address, note "It is shown for a short time and is not kept on this device. Show it again when you need it.", ghost "Hide the address". Screenshot block via CaptureGuard rendered once shown (not a fail-closed pre-lock). Auto-hide at 2 min (or earlier window), background, focus loss, unmount; late answer dropped; never cached/logged.
- States: request that waits re-read every minute; 404 "nothing here"; loading, offline, error.

### 1.13 Group class detail — `/tutor-directory/group-class/{classId}`
- Scroll content + fixed bottom `ClassBar`. Content: 200pt picture, title, "{amount} per class", subject, description; home class: "Held in {area}" + informative price line + home note (no money); Card "The tutor" (tutor line, ghost "See the tutor's profile", "Message tutor"); Card "About this class" ("{n}-minute weekly class", "Meets every week online.", audience, "Up to {n} learners", sessions info); online: Card "Room rules" ("In the online room you see and hear only the tutor. Other learners are not shown, and there is no chat." / "Classes are not recorded…" / "The camera and the microphone start off…"); home: Card "How a class at a place works" + venue explanation.
- Bottom bar: price left (not for home class), primary "Select a weekly time" right.
- Weekly-time sheet "Select a weekly time": zone caption; time blocks (weekday+clock heading, weekday, "First class: {date}", "Places left: {n}" or destructive "Full", online only "Total for all classes ({n}): {amount}" and "{amount} per class", zone note) each with primary "Enrol" ("Ask for a place" for home), disabled when full; 3 blocks first then ghost "See more time options"; none -> "No weekly time is open for enrolment right now."
- States: 404 "nothing here", offline, load error, loading. Navigates: enrol route.

### 1.14 Enrol / request a place — `/tutor-directory/group-class/{classId}/enrol?section={id}`
- Bad params -> nothing here, no request. Online class -> `EnrolView`; class at a home -> `RequestPlaceView`.
- EnrolView: Card "The class" (title, ages, per-class price, tutor line); Card "Your weekly time" (weekday+clock, zone, "First class: {date}", "Number of classes: N", "Total: {amount}" from API, ghost "Change"); blocked state "This weekly time is full."/"…no longer open for enrolment." + secondary "Choose another time"; "Who takes part?" radio of only age-eligible learners, ineligible ones as captions with reason ("…is an adult, and this class is for children."/"…is under 18, and this class is for adults."), minor note, ghost "Add a child" (children's class) or ghost "Add myself" (adult class, adult not yet a learner); hold error banner (already enrolled -> secondary "See the place you already have"; 429 "Try again in {n} seconds."); caption "You pay for every class of this time now, in one payment. There is no automatic charging later."; primary "Hold my place and go to payment" + hold note. FamilyNoticeSheet (group wording). Success -> replace to enrolment page.
- RequestPlaceView: class + area (never the venue), weekly time with "Change", "Who takes part?", primary "Send request", note "The tutor sees only the first name, age group and grade…". No payment, no total. Success -> replace to place page.

### 1.15 My group classes — `/tutor-directory/group-enrolments`
- LessonsSwitch; SegmentedControl Upcoming | Past; enrolment rows: status pill (Place held, Hold ran out, Booked, Finished, Cancelled, Refunded), class title, "With {tutor}", "For {name}", "Next class: {when}", "Classes taught: N of M", primary "Join the class" when next class `canJoin`. Below: family's requests/places in classes at a home (chip, class, tutor, child, area, first class, ghost Withdraw / End this place).
- States: loading, offline, error; empty "No group classes coming up / Find a group class and choose a weekly time to enrol." + ghost "Find a group class" (past: "No past group classes"); places refusal while home classes off shows nothing.

### 1.16 Enrolment detail — `/tutor-directory/group-enrolments/{enrolmentId}`
- Card: status pill, class title, "With {tutor}", "For {name}", first class weekday/clock/zone/date, section status, "Classes taught: N of M", "Paid for the whole time: {amount}" once paid.
- Pay step while HELD: "Pay for the class", countdown, primary "Pay {amount}" (disabled unless `canPay`), native Alert "Go to the payment page?" (Cancel/Continue); "The hold ran out" (+ "Check the payment" if a payment started, "Choose a time again"); "We're checking your payment".
- "Your place is booked. You will get a reminder before each class." when paid.
- "The classes": per-session bordered row: "Class {n}", date/time, state pill (Coming up, Taught, The tutor did not come, Cancelled), pills "Not paid"/"Refunded"; dispute lines ("You reported a problem…", "…decided in your favour: this class is refunded.", "…this class stands as held."); ghost "Report a problem with this class" (`canDispute`); primary "Join the class" + ghost "Watch the class" while `canJoin`, else "Joining opens at {when}." / "Joining opens a few minutes before the class." Captions: host-only room, "Classes are not recorded."
- Destructive "Cancel my place" (`canCancel`); Cancelled/Refunded Card (who, why, "refunded late", kept classes count); refunds Card ("Owed back:", "Approved by finance:", "Returned:"); ghost "Receipt" (CONFIRMED/COMPLETED/CANCELLED/REFUNDED), "See the class", "Report a problem" (not HELD/EXPIRED); Review panel.
- Sheets: Cancel sheet (refund figure re-read as it opens: "Checking what would come back…" spinner; confirm stays disabled until fresh; then "You get back about {amount}, as of now…" or "no class is far enough away…"; reason chips; destructive "Cancel my place"; ghost "Keep my place"; `networkMode:'always'`); Dispute sheet (reason chips + optional note max 1,000, "You can report a problem with this class until {until}."); ReportSheet (target TUTOR_PROFILE; no group target yet).
- States: loading, offline, error, 404 "nothing here".

### 1.17 Group payment status — `/tutor-directory/group-payment/{paymentId}?enrolmentId=`
- Same PaymentStatus with class words; buttons "Back to the place/enrolment" (dismissTo enrolment) and "My group classes". Bad ids -> unknown card.

### 1.18 Group receipt — `/tutor-directory/group-receipt/{enrolmentId}`
- Card with hint + rows: receipt number (GRC-…), reference (GRP-…), class, tutor, first class (+zone), classes paid, amount, paid on, provider, provider reference, status. Ghost "Share receipt", ghost "Back". 404 `tutoring.receipt_not_found` -> "no receipt" text; other 404 -> nothing here. No learner name.

### 1.19 Group place (class at a home) — `/tutor-directory/group-places/{placeId}`
- Card: place chip, class title, "With {tutor}", "For {name}", first class + zone; REQUESTED "Your request was sent. The tutor accepts or declines; if they do not answer in time it ends by itself." + "The tutor answers by {when}"; ACCEPTED "The tutor accepted this place. Show the place below when you need to find the class."
- Venue reveal Card (only for accepted place the API lets this adult read): pin icon, "Where the class is held", "The place is hidden. Show it only when you need it.", primary "Show the place". Order: screenshot protection first, fail closed ("The place can't be shown safely on this phone right now, so nothing was opened. Please try again later."), then read. Shown: muted box, note "It is shown for a short time and is not kept on this phone. Screenshots are blocked while it is shown.", ghost "Hide the place". Auto-hide 2 min/background/focus loss/unmount.
- Closed: Card "This place has ended" (who, reason, "Nothing was paid, so nothing is refunded."). "Classes" list. Ghost "View the class". Destructive "Withdraw the request" / "End this place".
- Sheet: PlaceReasonSheet (reason radio list + confirmation; `networkMode:'always'`). No money shown anywhere. States: loading, offline, error, 404.

## 2. Tutor inquiries `/tutor-inquiries/*`
Header titles: index "Tutor conversations"; `[inquiryId]` "Conversation with a tutor"; `new/[tutorId]` "Contact a tutor"; blocked "People you blocked". `HeaderBack` on all (a notification can open the conversation first). Nothing persisted.

### 2.1 Inquiry list — `/tutor-inquiries`
- Roles: any signed-in shell; no tutor inquiries at all (child account 404) -> "nothing here" + Back.
- FlatList. Header: muted intro ("Your conversations with tutors, newest first." / tutor: "The families who wrote to you. You can reply, close a conversation or block a person.") + ghost "People you blocked". Row: 44pt accent circle with graduation cap; title = tutor name (family) or "Parent"/"Learner" (tutor); detail "age band · subject"; state "Open"/"Closed"; right: time + primary unread badge; bold title when unread. No message preview. Pull to refresh; auto refresh while socket is down.
- States: loading; offline ("Tutor conversations are read online and nothing of them is kept on the phone."); error; next-page failure "We couldn't load more." + Retry; empty "No conversations yet" + "When you contact a tutor from the tutor directory, the conversation is here." (tutor: "When a family writes to you, the conversation is here.") + primary "Find a tutor" (family only).

### 2.2 Conversation — `/tutor-inquiries/{inquiryId}`
- Header right: 44pt "..." button -> "Conversation" sheet.
- Heading (tutor name or Parent/Learner) + caption "age band · subject · Open/Read only/Closed".
- Notice bar: primary-bordered card, shield icon, API notice title, "Draft text: still waiting for review." (if version says draft), 3 lines of text, "Read the notice" link -> Sheet with full notice (API text; phone writes none).
- Optional destructive problem line. Inverted message list: bubbles max 86% wide (mine accent right; theirs card + border left with sender in primary), plain text, no links, time; contact-detail-like messages carry the API's notice text under them; hidden message = dashed italic "This message was hidden."; pending (memory-only outbox) bubbles "Sending…"/"Not sent. Tap to try again."/"Not sent yet. Trying again…" with "Try again"/"Delete"; older pages load on scroll up (failure: ghost "We couldn't load older messages. Tap to try again."); first-load spinner / error / "No messages yet."
- Footer: if open (`canPost`, not closed) reply composer (multiline max height 132, send button, count near limit, plain text only); else muted bar "This conversation is read only for now." or closed note ("You blocked this person. The conversation is closed." / "You closed this conversation. No more messages can be sent." / "This conversation is closed. No more messages can be sent.").
- Sheets/dialogs: "Conversation" sheet (ghost "Report this tutor's profile" family side only; ghost "Close conversation" if `canClose`; destructive "Block" if `canBlock`; ghost "People you blocked"); Close and Block each native Alert (Cancel + destructive; "Close this conversation?" / "Nobody can send more messages in it." ; "Block this person?" / "The conversation will close, and no new one can be started between you two until you lift the block. They are only told that it was closed."); "Message options" sheet (ghost "Report this message"; tap or long-press a bubble); ReportSheet (TUTOR_PROFILE or MESSAGE); leave guard Alert "Unsent messages / Messages that were not sent will be deleted if you leave." (Stay / Leave and delete).
- States: first load spinner or offline "You need a connection"; 404/403 -> nothing here + Back; other errors -> Failure. Marked read ~600 ms after newest message visible; screen readers told who wrote a new message. A blocked person only sees "closed".

### 2.3 Contact a tutor — `/tutor-inquiries/new/{tutorId}`
- Needs `mayInquire`, not `isTutor`, family notice present; else "nothing here" + Back (no form drawn).
- Title "Message to {name}"; intro (tutor sees only who it is for, age group, subject and message; no child's name or school); notice Card (API title/text, destructive "Draft text…" if draft, checkbox row "I have read this notice"; tick counts only for the version in force); "Who is it for?" radio rows "For my child"/"For myself (an adult learner)"; age-group radios after role chosen ("Your child's age group"/"Age group"); optional "Subject (optional)" ChoiceField of tutor's listed subjects ("Not sure yet"); multiline "Your message" (min height 140, hint "Plain text only. Links and attachments can't be sent.", count "{n} / {max}"); problem lines; failure line (API words, or "There is no connection. Nothing was sent. Try again when you are online."; 429 adds wait); primary "Send message".
- Leave guard Alert "Leave without sending? / Your message has not been sent and will be lost." (Keep writing / Leave). Success -> replace to conversation. States: loading, errors, 404.

### 2.4 Blocked people — `/tutor-inquiries/blocked`
- Intro "People you blocked in tutor conversations, shown by role only."; Card per block ("Tutor"/"Person", "Blocked {date}", ghost "Lift block"). States: loading, offline, error; empty (hand icon "Nobody blocked" / "People you block in a tutor conversation are listed here."); lift failure line.

## 3. Tutor's own area `/tutor-services/*`
Stack header "My services" on all (time-off titled "Time off"), `HeaderBack`. Each tab screen: `ScreenBand` (icon, title "My services", per-screen subtitle) + `TutorAreaTabs` pills. Pill order (en): Services, Lessons, Group classes, Reviews, Home requests, Wallet, Verification. Conditional: Home requests only if services answer says home is on (or open on it); Group classes only once the API lets the tutor read classes; Reviews only when API says reviews are on. All inside `TutorGate` (`enabled && hasProfile`), else "nothing here".

### 3.1 My services — `/tutor-services`
- Subtitle "The lessons you offer, their prices and your time off." "Listing is free" Card when `listingMode==='FREE'`. Intro "Switch on the kinds of lesson you offer. Families can book only what is switched on."
- Card of four switch rows: One to one, online / One to one, at the learner's home / Group classes, online / Group classes, at home. Group switches always disabled ("Set up group classes in the Group classes tab."). Home switch off with reason "Home lessons are not open yet." or "Add a place you teach at on the website first." Turn on -> Service sheet; turn off -> Alert "Delete this service? / Families can no longer book it."
- Service Card per service: kind line + Active/Paused label, subjects, description, price lines, "notice · horizon · buffer" rules; ghost Edit, ghost Pause/Resume, destructive Delete (Alert). Ghost "Time off" -> `/tutor-services/time-off`.
- Service sheet: titles "Offer lessons online"/"Offer lessons at home"/"Edit …". Fields: Classroom chips Video/Audio only (read-only text when editing); Description (multiline, "reviewed by the platform" hint); Subjects chips (from tutor's own profile) and Learners' ages chips + hint; price field per allowed length ("Price for 45 minutes") with API price-floor hint; home: Places chips + Travel text; number fields Notice (hours), Booking horizon (days), Buffer (minutes) with range hints. Refusals inline: below-floor (API floor amount) or missing FX rate; else banner. Buttons Save, Cancel. Retry keeps Idempotency-Key.
- States: loading, offline, error.

### 3.2 Lessons (tutor) — `/tutor-services/lessons`
- Subtitle "Your paid lessons." SegmentedControl Upcoming | Past. Lesson Card: status pill, learner first name heading, "Age band · Grade", date/time/zone, "Online, with video · 45 min", reference, "Cancelled by the tutor · {reason}"; primary "Start the lesson" when window open (-> classroom `host=1`); destructive "Cancel the lesson" (`canCancel`); ghost "Report this lesson" (paid statuses).
- Tutor cancel sheet: "Cancel this lesson?" "The family is refunded in full and the cancellation counts on your record.", reason chips, destructive confirm, ghost "Keep the lesson".
- States: loading, offline, error; empty "No lessons coming up / A lesson appears here once a family has booked and paid." (past "No past lessons yet"); Show more. Learner = first name + age band + grade only; no family/payment info; no per-lesson detail page.

### 3.3 Group classes (tutor) — `/tutor-services/group-classes`
- Subtitle "Your classes and their weekly times." Hint "Small classes that meet every week…"; primary "New class". Card per class: status pill (Draft, Waiting for review, Published, Archived), title, caption "subject · audience · Learners: 4 to 8 · …", price per class (not for home class); in-review caption "Waiting for review. Families can't find this class until a reviewer approves its words and picture…"; returned caption "A reviewer returned this class to your drafts. Reason: …"; "Weekly times" list of pressable rows (section pill, rhythm, "Classes: N · Places taken: N · Paid: N"); buttons ghost Edit, primary "Send for review", secondary "Add a weekly time", destructive "Archive" (Alert "Archive this class? / No new weekly times can be added. Weekly times that are running go on.").
- Class sheet ("New group class"/"Edit the class"): hint about separate review + "A long description is easier to write on the website; everything here works on the phone too."; Title (length hint), Description (multiline), Subject ChoiceField ("Choose one of your subjects"), "Where is it taught?" chips Online / At a place (not changeable later) with Area ChoiceField ("Families see only the area…"), Classroom Video/Audio chips (online), "Who is the class for?" chips Children / Adults (+ "Children's age groups" chips; hint: never both), "Price of one class per learner ({currency})" (optional informative price for a place; floor error), "Length of a class" chips, "Fewest learners"/"Most learners" number fields, picture field (take/choose one photo; note "Show nobody but yourself. Never a child or any identifiable learner."), review warning "Changing the title, the description or the picture sends the class back to review…"; buttons "Create the class"/"Save changes", Cancel.
- States: 403 `tutoring.group_classes_disabled` -> "Not open yet / Group classes are not open in your country yet."; empty "No group classes yet / Create your first class to open a weekly time for families."; loading, offline, error.

### 3.4 Weekly time (tutor) — `/tutor-services/group-sections/{sectionId}`
- Card: section pill (Draft, Open for enrolment, Will run, Full, Running, Finished, Cancelled), "From {date}, {time}", zone, "Number of classes: N", per-class price + total (online only), "Places taken: N of M (paid: P)" (home: "Places accepted: N of M"), minimum, deadline.
- Home class only: Venue card: text field "Address or meeting place" (hint "Plain text, 5 to 300 characters."), "Save the place"/"Replace the place", Show-the-place reveal (fail-closed capture protection, 2-min auto-hide, "Each time it is shown is recorded."); "Give where you teach this time first. A weekly time cannot be published without it." Typed venue cleared on app background.
- Buttons: primary "Publish the weekly time" (draft; disabled until venue for home), ghost Edit (draft only), ghost "Move the deadline" (once). "The classes" list (state pill, attended count, primary "Start the class" online when `canJoin`). Home class: requests and places rows (first name, age band, grade, state) with Accept / Decline / "Remove from the class" (confirmation sheets with reasons). Online class: roster "Learners", "Paid: N · Held: N", rows first name · age band · grade + place state; no family, payment, contact, surname. Destructive "Cancel the weekly time".
- Sheets: weekly-time form ("Add a weekly time"/"Edit the weekly time": DateStepper "Date of the first class", "Start time" ChoiceField (quarter hours), "Number of classes" 1–52, switch "Set an enrolment deadline" -> "Last day to enrol" stepper + "Last time to enrol" ChoiceField, zone caption, "Add the time"/"Save changes", Cancel); Move the deadline (stepper + time, "You can move the enrolment deadline once…"); Cancel the weekly time (reason chips, destructive confirm, "Keep").
- States: loading, offline, error, 404.

### 3.5 Reviews (tutor) — `/tutor-services/reviews`
- Subtitle "What families said about your lessons"; hint "A review shows only a parent or a learner, the curriculum level or age group and the subject: never who wrote it."
- Summary states: off -> "Reviews are not open yet" (star icon); not public -> Card "Not shown yet" ("…once at least {min} different families have reviewed you…"; no count/reviews sent); public -> Card stars + average + "Reviews: N" + "Families see your rating and these reviews on your profile."
- Review cards (stars, date, "Parent · level · subject", plain text, "Edited by its author.", the one reply) with ghost "Reply" (while `canReply`) and ghost "Report this review" (ReportSheet TUTOR_REVIEW).
- Reply sheet: "Reply to this review", "Your reply is public, next to the review. You can reply once and cannot change it afterwards.", multiline (max 1,000, count hint), "Post reply"/Cancel; `networkMode:'always'`.
- States: loading, offline, error, empty "No reviews yet", Show more.

### 3.6 Home requests (tutor) — `/tutor-services/home-requests`
- Subtitle "Families asking you to come to a learner's home." Hint "…You see the learner's first name, age and grade, never who the family is." Payment note; clearable status chips; rows: status chip, learner first name (or "Request" when ended/withheld), "Age band · Grade", "Agreed/You proposed/Asked for: {when}", zone.
- States: empty "No home requests yet." (filtered "No requests in this state."), loading, offline, error.

### 3.7 Home request detail (tutor) — `/tutor-services/home-requests/{requestId}`
- Card: status chip, "Home lesson request", "Please answer by {until}."/"The time to answer has run out.", "Learner" (first name · age band · grade, or "Not shown once a request has ended."), "Family's area" (API area name or "Inside an area you cover"), "What the family wrote", times.
- `canAccept`: Card "Accept" with tickable asked-for times (all ticked) + primary "Accept". Other buttons per capabilities: ghost "Propose other times" (`canPropose`, once), destructive "Decline" (reason flow), primary "Mark as completed" (`canComplete`), destructive "Cancel" (reason flow). PROPOSED: "You proposed other times. The family has not answered yet." ACCEPTED: `canReadAddress` + address shared -> AddressReveal (tutor): hidden caption adds "Each time it is shown is recorded.", "Asked by {name}" (requesting adult's given name appears only here), same 2-min/background/focus/capture rules; else "The family has not given the address yet. You will be told when they do."; "You can read the address until {until}." DECLINED/CANCELLED closed Card; completed line; payment note always.
- Sheets: Propose ("Propose other times", 1–5 time rows, lengths from tutor's home service, "You can propose other times only once.", "Send the proposal"); Complete ("Mark this as completed?" "Do this once the last lesson has taken place. The address is erased."); reason sheets for Decline/Cancel (tutor reason lists).
- States: loading, offline, error, 404.

### 3.8 Wallet — `/tutor-services/wallet`
- Subtitle "What you earned from lessons." Card per currency (code heading; rows Available, "Pending (inside the dispute period)", "The platform's commission", "Paid out so far"; all API figures). Empty "Nothing earned yet / Your earnings appear here after your first completed lesson."
- PayoutsPanel (3 Cards):
  - Request a payout: facts (Currency, "Smallest payout", "Available now"), "Pay to" ChoiceField of verified accounts (or fixed single account), "Amount ({currency})" with hint "From X up to Y.", confirm line "You are asking for {amount} to be paid to {account}.", primary "Request payout"; blocked captions replace the form ("You already have a payout request that is not finished…", "Add a payout account and wait until platform finance has verified it…", "Not enough is available yet…"); "Open request" chip with amount; success "Your request was sent. Platform finance will review it."; unknown-state line; `networkMode:'always'`, Idempotency-Key.
  - My payout requests: rows with amount heading, "To {method} {last} · asked {when}", status chip (Requested, In review, Approved, Paid, Declined, Returned, Withdrawn), summary sentence, reason for declined/failed, "Transfer reference: …" when paid, vertical timeline (done/current/todo/stopped steps), ghost "Withdraw request" while only requested -> sheet "Take this request back?" (confirm, close); Show more.
  - Payout accounts: rows "{method} ••••1234", holder, status chip (Being checked, Verified, Not accepted) + meaning, ghost Remove (sheet "Remove this account?"); ghost "Add an account". Screenshot protection acquired BEFORE the sheet exists; if it can't be turned on the form does not open: "This screen can't be protected from screenshots on this phone, so the account form can't be opened." Lock released on close.
  - Add-account sheet: "Add a payout account", body "Money is paid to a bank account or mobile wallet in your name…", "Bank or wallet" ChoiceField (country methods), "Name on the account" (hint "As it is written at the bank or wallet. Finance compares it with your name."), "Account number" (visible text field with autofill/suggestions/spell-check/copy menu off; digits hint exact or range), "Add account"/Cancel. Number cleared when app leaves foreground; `networkMode:'always'`.
- Ledger: heading "Entries"; rows label + date left, signed amount right: Earning (pending), Commission, Earning released, Reversal (refund), Commission returned, Payout, Payout returned, Other entry; empty "No entries yet."; Show more.
- States: loading, offline, error banner (per card).

### 3.9 Verification — `/tutor-services/verification`
- Subtitle "Your documents and when they expire". Hint; stage Card ("Add your documents" / "Waiting for review" / "More is needed" / "Verified" / "Not verified" / "Suspended") with reason ("The document was incomplete." / "…could not be read." / "…did not match your details." / "…has expired." …); locked caption "Your documents are being reviewed. You can change them when the review is done."
- Requirement Card per document: name; "Required · Needed before you can teach children · Valid 12 months from the date on it"; state tag (No document yet / Waiting for review / Accepted / Expired / Not accepted); "Expires {date}"/"Expired {date}"; "expired, upload a new one" hint; rejection reason; when allowed ghost "Choose a photo"/"Replace with another photo"/"Upload a new one" + ghost "Take a photo" (JPEG shrunk, uploaded straight to storage, never shown back; error "We couldn't upload that photo. Please try again."). When `canSubmit`: hint + primary "Send for review".
- States: empty "Nothing is asked yet", loading, offline, error, submit failure banner.

### 3.10 Time off — `/tutor-services/time-off`
- Reached from "Time off" button on Services (not a tab). Intro "Days, or hours of one day, when nobody can book you. No reason is asked or kept." Card "Add time off": DateSteppers From/To (To hidden for hours), chip toggle "Only some hours of one day" revealing "From time"/"Until time" ChoiceFields + "Times are in your own time zone.", destructive problem line, primary "Add time off". Rows: date or range, hours or "Whole days", destructive Delete -> Alert "Delete this time off? / Those times can be booked again."
- States: empty "No time off / Days you add here are not offered to families.", loading, offline, error.

## 4. Classroom `/tutor-classroom/*`
Layout: title "Lesson"; no back button, no swipe back; any way out ends the seat.

### 4.1 Lesson classroom — `/tutor-classroom/{bookingId}` (optional `host=1` tutor, `watch=1` observing adult)
- Non-UUID -> nothing here. API gives (or refuses) the seat. Phases: intro -> joining -> connecting -> in -> left; plus failed, update.
- Intro: Card "Before you join": "When you join, you enter the lesson room with the tutor. Your camera and microphone stay off until you turn them on."; captions "The lesson is not recorded.", "Your phone asks for permission to use the camera or the microphone only when you turn one on, and only while you are in the lesson." (watch: "You watch as an observer. You cannot speak or show a video."), "There is no chat, file sharing or screen sharing in the lesson."; primary "Join the lesson"/"Watch the lesson"/"Start the lesson" (tutor); ghost "Back"; ghost "Report this lesson" (family side). Failure area (API banner; hint "You can join from ten minutes before the start." for not-open).
- Connecting: inline alert row spinner + "Connecting to the lesson".
- In room: "People in the lesson" tiles (video track or name + mic on/off marker; audio lesson draws no video); "Waiting for the others to join."; footer row: ghost "Turn the microphone on/off", ghost "Turn the camera on/off" (observer gets neither; audio lessons no camera), destructive "Leave the lesson"; media-problem caption "We could not turn that on. Check that this app may use the camera and the microphone in your phone settings." No chat/files/polls/screen share by construction; mic and camera start off. Seat ends on Leave, focus loss, 30 s background, unmount.
- Simulated provider: "Practice room" placeholder ("There is no video or sound.").
- Left: Card "You left the lesson / If you left by mistake, you can join again until the lesson ends.", primary "Back to my lessons", ghost "Report this lesson" (family).
- Update: Card "Update the app to join / This version of the app cannot open the lesson room. Update the app from the store, then join again." + ghost back (build without room kit, e.g. Expo Go).
- Back goes to `/tutor-services/lessons` (tutor) or `/tutor-directory/lessons` (family).

### 4.2 Group classroom — `/tutor-classroom/group/{sessionId}` (`host=1` / `watch=1`)
- Same screen, group form, host-centred: learner/observer seats see and hear only the host; tiles labelled "The tutor"; "Waiting for the tutor."; intro adds "You are the host of this class. Learners and watchers see and hear only you." (tutor) / "You watch as an adult: you see and hear only the tutor…" / "You see and hear only the tutor. Other learners are not shown, and there is no chat." Back -> `/tutor-services/group-classes` (tutor) or `/tutor-directory/group-enrolments` (family). No "Report this lesson". No `canObserve` flag for group sessions: Watch follows Join and refusals appear in API words.

## 5. Shared payment status
`components/fees/payment-status.tsx` is used by 1.9 and 1.17 (described there).

## 6. Shared building blocks
- Time-row field (home request, propose): 1–5 bordered rows: "Time {n}" label, DateStepper "Date", "Start" ChoiceField (quarter hours, "Choose a start"), "Length" chips (minutes from API), per-row destructive problem line, ghost "Remove time {n}" when >1 row, "Add another time" below; zone caption "Times are in your time zone: …" and notice hours.
- Learner choice row: bordered radio row with custom dot, name ("You" for self), "Age: 9 · Grade: 4".
- Review panel (lesson/enrolment pages): drawn only per API `review` state (absent when reviews off). Write card "How was it?", "Only the adult who paid can review a completed lesson or class, once.", "You can review until {date}.", primary "Rate this lesson"/"Rate this class". Own review card: "Your review", stars, "{n} out of 5", text, warning box "This review is not shown to other families at the moment." (hidden), "You changed this review once.", tutor reply muted box, "You can change it once, until {date}.", ghost "Edit review" (`canEdit`), destructive "Withdraw review" (`canWithdraw`); withdrawn: "You withdrew this review." Rate sheet: "Rate this lesson"/"Rate this class"/"Edit your review"; star picker of five 44pt radios with 32pt stars; "Choose a rating from 1 to 5 stars."; multiline "Your words (optional)" with code-point count (max 1,000) and hint "Please do not write names, phone numbers or other contact details."; failure banner; "Send review"/"Save changes"; Cancel; `networkMode:'always'`; unchanged edit just closes. Withdraw sheet "Withdraw your review?" (removes words and reply, out of the count), destructive confirm + keep.
- ReportSheet targets: TUTOR_PROFILE, TUTOR_REVIEW, TUTORING_LESSON, MESSAGE.

## 7. End-to-end journeys
**A. Find tutor -> book online lesson -> pay -> join:** Guardian Home "Tutors" card -> Find a tutor (search, filter sheet, removable chips, ordering row) -> tutor card -> profile -> bar "Book a lesson" -> Booking sheet (lesson kind, length, week strip, time pill under Morning/Afternoon/Evening, Continue) -> Confirm screen (schedule, learner or "Add a child", "Hold this time and go to payment"; family notice sheet if required) -> Lesson detail (Waiting for payment + countdown) -> "Pay {amount}" -> native Alert -> provider page in in-app browser -> lesson payment status (server-confirmed) -> "Back to the lesson" (Booked) -> from 10 min before: "Join the lesson"/"Watch the lesson" -> classroom intro -> Join -> room -> Leave -> left screen. After: Rate, receipt, Report a problem, Report this lesson. Side paths: hold ran out -> "Choose a time"; Cancel sheet with free-until time and reason.
**B. Home lesson request:** profile (home bar or More options) -> Request sheet (child, area, 1–5 times, requirements; no address, no price) -> request detail "Waiting for the tutor" -> (tutor may propose other times: accept/decline) -> after accept, family gives address (form) -> later "Show the address" (protected, 2-min) -> Completed or closed. No money through platform.
**C. Group class enrol:** Group classes tab -> class card (or time pill directly) -> class page -> "Select a weekly time" sheet -> Enrol. Online: enrol screen (age-matched learners) -> "Hold my place and go to payment" -> enrolment page -> Pay -> group payment status -> classes list with Join/Watch -> Cancel (fresh refund figure), receipt, per-class dispute, review. Home class: "Send request" -> place page -> tutor answers -> "Show the place" (protected). No payment.
**D. Inquiry:** profile "Message tutor" (family only) -> Contact form (notice tick, who for, age group, subject, message) -> conversation (outbox retry, "..." menu: report profile, close, block; blocked list). Tutor sees same list with role labels only.
**E. Tutor side:** Teacher Classes tab or guardian Home "My tutoring services" -> Services (switches, Service sheet with price floor, pause/resume/delete) -> Time off -> Lessons (Start the lesson host room, cancel) -> Group classes (New class -> Send for review -> Add weekly time -> Publish -> Start the class) -> Home requests (accept/propose/decline, address reveal, complete) -> Wallet (balances, ledger, add payout account under screenshot protection, request payout, timeline, withdraw) -> Reviews (one reply, report) -> Verification (upload photos per requirement, send for review).

## 8. Could not determine
- Exact values of UI primitives (Button, Card, Text, Tag) and design tokens (`components/ui`, `@school/design-tokens`): treat button variants as primary/secondary/ghost/destructive.
- Whether a student-account learner can really get a classroom seat (routes not role-guarded; API decides).
- Whether a teacher-only tutor sees the inquiry list entry (card is on guardian Home only; notification opens it for anyone).
- Amharic copy not read; some `mobile.groups.home.*` and payout strings read only in part.
- Note: Learners tab key is "children" but en label is "Learners"; tutor search (pill search bar + round filter button + chips under bar) differs from group-class search (Card with field, Search button, Filters/Clear row, subject chips).
