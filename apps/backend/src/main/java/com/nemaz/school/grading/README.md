# Grading module (`com.nemaz.school.grading`, M18a, M18b)

Grading schemes, rubrics, assessments, results, the gradebook, period grades and their publication to students and guardians, shipped
**switched off**. Rule sources: `docs/Database_Design.md` §4.22 ("As built (M18a)"), spec §25 and §26, `docs/Spec_Review.md` R-15, D25, D26,
D42, D45, `docs/as-built/M18a.md` and `docs/as-built/M18b.md` (the quiz engine). The graded-assignment link (M17) and M40 (plans,
marklists, ranks, amendments) build on these tables.

## Switches

| What | Where |
|---|---|
| Feature flag `grading` (default **off**; entitled from `SCHOOL_BASIC`, so a school needs a plan and a flag) | `R__20_definitions.sql`, `R__30_subscription_plans.sql` (`-- t1 grading`) |
| Permissions `school.grading.read` (read every class) and `school.grading.manage` (schemes, rubrics, any class, unpublishing): platform, country, organization and school administrators | `Permissions.SCHOOL_GRADING_READ|MANAGE`, `R__40_roles_permissions.sql` |
| Settings `grading.absent_counts_as_zero` (default on), `grading.notify_on_publish` (default on) | `R__20_definitions.sql` |
| Notification type `RESULTS_PUBLISHED` (generic text: the school's name only) | `R__50_notification_types.sql`, both message bundles |
| Country templates (data keyed by country code) | `R__80_grading_templates.sql` |

A school without the flag answers 403 `grading.feature_disabled` (after the permission checks, so the flag is not revealed to strangers);
`GET /schools/{id}/grading/capabilities` says `enabled=false` for menus.

## Rules every change must keep

1. **Who grades a class** (`GradingAccess.classRights`, one place): an ACTIVE LEAD or CO_TEACHER (every subject of the class and
   assessments of no subject), an ACTIVE SUBJECT_TEACHER (the subjects of their own `class_teachers` rows only), `school.grading.manage`
   (any class, write) and `school.grading.read` (any class, read). **An assistant, a student, a guardian and a class manager without those
   have no access to marks.** What a subject teacher may not read is answered 404 as if it did not exist (an assessment, a period line); what a
   reader may read but not write is 403 `grading.subject_not_allowed`; a student of the class is 403 `grading.not_allowed`; anyone who cannot
   see the school or class is 404.
2. **Unpublished marks are for graders only.** `FamilyViews` is the only reader of families: it returns rows of the child where the result and
   its assessment are PUBLISHED (or the period line is), after `GradingAccess.familyStudent` (the student themself while ACTIVE in the school,
   or a guardian with an ACTIVE, not custody-restricted link allowing academics, read on every request; D39: the guardian also while the
   child is TRANSFERRED). Never a classmate's mark, an average, a count of the class or a rank. A new family read goes through `familyStudent`
   and filters on PUBLISHED in the same SQL.
3. **A published assessment (or period line) cannot change** (409 `grading.assessment_published`, `grading.period_grades_published`):
   amendments with a reason and a second approver are M40. Only `school.grading.manage` takes results back (`unpublish`, with a reason code
   kept in the audit entry); that returns the assessment's results to DRAFT and the period lines of its subject and period to DRAFT.
4. **The bulk write answers every entry on its own** (`ResultService.write`): SAVED, UNCHANGED (same content: a retry is harmless), CONFLICT
   (the stored `version` differs from `expectedVersion`: nothing is overwritten, the current result comes back) or REJECTED (a code). The
   assessment row is locked for the request. Scores have at most two decimals and lie between 0 and the maximum; with a rubric the score is
   computed (level points times the criterion's weight, summed) and every criterion needs one level. The band label is computed when the mark
   is written and stored with it (`grade_label`): a later change of a scheme never rewrites what a family was told.
5. **Schemes are data** (D42): the country templates come from the seed (`R__80`) and are read through `CountryResolver`; nothing in Java names a
   country. The effective scheme of an assessment is its own, else the school's default, else the country's default template; a mark is scaled
   to the scheme's scale (`score / maxScore * maxValue`) and belongs to the band with the highest minimum at or below it.
6. **Period grades are computed from the marks, never by deltas** (`PeriodGradeService.recompute`): the weighted mean of
   `score / maxScore * 100` over the assessments of the class, subject and period with a weight above zero that are being graded or
   published; excused is left out, absent counts as 0 unless `grading.absent_counts_as_zero` is off; a student with nothing counted has no
   score. Two decimals, half up, once at the end. The teacher's override (0 to 100 with a reason code) survives a recomputation. Publishing
   recomputes first and needs every weighted assessment of the period published.
7. **Children's data:** marks, feedback, rubric comments, teacher comments and names never go to logs, events, audit metadata or
   notifications: the audit entries carry ids, counts and codes; `GradesPublished` carries ids and the time; the notification carries the
   school's name only; the request and view records redact their `toString`. `GradingNoTextLeakTest` is the canary.
8. **Audit** (`grading.*`): ids, types, counts and codes only.
9. **Objectives and evidence** (M16): an assessment is tagged only through `curriculum.CurriculumTagging`; `AssessmentTargetPolicy` is its
   `CurriculumTargetPolicy` and asks `GradingAccess.findClassRights` (never a second rule). On publication the objective ids travel in
   `GradesPublished`; `AssessmentEvidenceFeed` reads the published marks itself and calls `LearningEvidence.recordEvidence` once per mark with a
   score and objective (absent, excused and blank feed nothing; the port upserts, so a repeat or a corrected mark leaves one row; off while the
   school's `curriculum` feature is off). Evidence is not mastery.

10. **Data governance (M21a):** `GradingDataSubject` exports the person's own published marks (never an unpublished or a classmate's mark) and
    erases the student's results and period grades (`GradingRecords`, the one place that removes marks for good); a school under a legal hold
    keeps them. `GradingRetention` purges the category `GRADING_RECORDS` for students whose school record ended, in a transaction that first
    reads `LegalHolds.inForce()`; its platform default is seeded in the migration (a placeholder).

11. **Quizzes (M18b), answer secrecy first.** Everything a student or guardian receives before release is a record of `QuizPaperModels`: no
    key, no per-option correctness (an option is `{id, text}`), no explanation, no verdict, no points, no `Map`/`Object`/JSON node. It is
    built by `QuizPaperQueries`, which selects no key column; the key and explanation are read only by `QuizKeyedQueries` (staff, the
    machine grader and the released review). The one student-facing endpoint with a key is `GET .../review` (`QuizReviewService`,
    `QuizReleasedModels`): it needs the quiz over and released (NEVER never; MANUAL after a teacher released it, which needs the quiz
    closed; AT_CLOSE once closed), the assessment PUBLISHED and a graded attempt of the child, checks all of it before reading a key, and
    answers one 403 `quiz.review_unavailable` for any refusal. `QuizSecrecyArchitectureTest` (reflection over the student controller's
    types plus a reading of the sources) and `QuizAnswerSecrecyTest` (canary strings through every student endpoint at every stage) fail the
    build on a leak: a new student-facing record must pass them, and a new class that names `correct_answer` or `explanation` must be
    added to the architecture test on purpose.
12. **The server's clock decides** (`QuizAttemptService`): the deadline is `min(start + time limit, closing time)`, computed at the start;
    a save or submit later than the deadline plus `school.quizzes.submit-grace-seconds` is 409 `quiz.attempt_closed` and the attempt ends
    at its deadline with what was saved (the refusal commits that, `noRollbackFor`; `QuizMaintenance` ends the attempts nobody touched).
    Start and save are idempotent by `clientOpId`; one attempt in progress per student and quiz (partial unique index plus an advisory lock).
13. **Scores reach the gradebook only through `ResultService.write`** (`QuizAttemptGrading.transfer`, after the quiz is over and every
    attempt graded); families read marks only through the published assessment. The quiz's assessment is created and deleted with the quiz
    and its maximum is the total of the points (`grading.quiz_assessment_fixed` for edits on the assessment).
14. Quiz text of children (answers, essay text, teacher feedback) and the keys never go to logs, events, audit metadata or notifications
    (`QuizNoTextLeakTest`); a question is tagged through `CurriculumTagging` (`QuizQuestionTargetPolicy`).

## Assignments that count in the gradebook (`docs/as-built/M18-assignment-link.md`)

A. **The choice** (`AssignmentLinkService`, `GET|PUT|DELETE /schools/{id}/assignments/{a}/gradebook`): a reviewing teacher of the
   assignment who may write the subject's marks makes an ASSIGNMENT assessment (or takes an existing, unpublished one of the same
   subject without a rubric). An assignment counts in at most one assessment. A subject and period that are finished (marklist
   submitted or published, period grades or period results published) take no new one.
B. **The flow** (`AssignmentGradeFlow`, the `assignments.AssignmentGradebook` SPI): group marks (per member), MISSING (absent) and
   EXCUSED become results through `ResultService.apply`, in the assignment change's own transaction, as drafts. Published or
   finalised marks are never changed from there: **409, and the assignment's change is rolled back**. A value the gradebook already
   holds is no change. Families read only what the gradebook published (rule 2): nothing here shows a mark to anybody new.
C. **Marks are never destroyed** by unlinking or deleting the assignment; only an empty assessment made from it goes with it.

## Not here (yet)

Web and phone screens of banks and exams (M42 is backend only, below), the removal of evidence of results that were taken back (M16b),
and every web and phone screen (M41 report cards are backend only, below). (Assessment plans, marklists, period results,
ranking and amendments are M40, below, rules 15 to 20.)

## M40: assessment plans, marklists, period results, ranking and amendments

Rule sources: `docs/Database_Design.md` §4.32 ("As built (M40)"), `docs/Spec_Review.md` D25 and D26, spec §134.3, `docs/as-built/M40.md`.
Nothing here changes a school that creates no plan: M18a's weights path stays as it was. Ranking is switched off by the setting
`grading.rank.visibility` (NONE; the Ethiopia seed in `R__80` says OWN as a country row, which is data).

15. **A plan** (`AssessmentPlanService`, `assessment_plans`, `assessment_plan_components`): per class, subject and period, components with weights that
    add up to exactly 100 (DRAFT is free; ACTIVE and LOCKED can never be saved otherwise), a maximum, and `drop_lowest_n` (never the only
    mark). The first result of an assessment in the plan locks it (`ResultService.lockPlan`); from then on a change needs a reason code
    and recomputes the lines. An assessment joins a component only through `PUT .../assessments/{id}/component`. The arithmetic is pure
    (`PlanMath`: excused left out, absent zero unless `grading.absent_counts_as_zero` is off, an empty component shares its weight, one
    rounding at the end by the scheme's `rounding_places` and `rounding_mode`). A plan is staff only.
16. **A marklist** (`MarklistService`, `subject_marklists`): DRAFT, SUBMITTED, (APPROVED when `grading.marklist_approval_required`),
    PUBLISHED, REOPENED. Submitting recomputes and makes the marks and lines FINAL (entry is locked: `ResultService`,
    `AssessmentService`, `PeriodGradeService` and `AssessmentPlanService` refuse with `grading.marklist_locked`); the approver holds
    `school.grading.approve` and is never the submitter (also a CHECK); publishing makes the plan's assessments, marks and lines PUBLISHED in
    one transaction and tells the family once (`GradesPublished` PERIOD; the per-assessment events are `MARKLIST_ASSESSMENT`, which feed
    the evidence and tell nobody). **An assessment of a plan is published only with its marklist**, and M18a's period publish and take-back
    refuse a group that has a plan (`grading.marklist_required`); taking back an assessment that is not part of the plan
    (`ResultService.unpublish`) leaves the period lines, the marklist and the results alone, because the plan computes those lines. A mark is
    written under its assessment's row lock and `ResultService.apply` updates a stored result only while it still has the version and the
    DRAFT status it was read with (otherwise the entry is a CONFLICT `grading.result_changed`); `MarklistService.submit` takes the plan's
    assessment locks before it recomputes, so a write in flight finishes first and is part of the submitted results, and a later one finds
    the marklist locked.
    A marklist take-back returns every non-draft result and line of the group to DRAFT, and a submission that finds the plan's assessments changed
    once it holds the plan row refuses with `grading.plan_changed`.
17. **Amendments** (`AmendmentService`, `result_amendment_requests`, append-only `result_amendments`): after PUBLISHED a change is proposed by
    a writer of the subject with a reason code and decided by another person with `school.grading.approve` (never the requester, also a CHECK);
    approval applies the change, recomputes the line and the class's period results, writes the ledger row and publishes `ResultAmended`
    (the family is told that a result in a subject changed on a date: `RESULT_AMENDED`, never a mark, a rank or the reason). The ledger
    has no foreign key to the marks (erasing a student's marks never touches it); it is purged only by `GradingRetention` in its own
    transaction. Rubric-scored marks are not amended.
18. **Period results and the rank** (`PeriodResultService`, `RankPolicy`): from the **published** lines only. The rules of rank
    visibility (D26) are in the class comment of `PeriodResultService` and in `docs/as-built/M40.md`; in short: NONE computes and shows
    nothing, STAFF shows ranks to the staff who read the whole class (a subject teacher does not), OWN also lets the student and the
    guardians read their own row (`GET /grading/period-results`, through `GradingAccess.familyStudent`); no endpoint returns families a
    list, and the staff list is in name order. A rank is never in a notification, an announcement, an audit row or an event.
19. **Reports** (`MarklistReports`): subject statistics (numbers only), the marklist and the class result sheet as CSV (audited, rate
    limited and failing closed, formulas neutralized; rank columns only where staff may see ranks). `report_jobs` (U-34) does not exist yet.
20. **Data governance:** the export holds the person's published period results (a rank only where OWN) and the amendments to their
    published results (values, labels, reason code, date; never the note or the people); the erasure removes period results and open
    proposals with the marks and keeps the amendment ledger (`LEGAL_RECORD`) until retention ends.

## M42: question banks and secure online exams

Rule sources: `docs/Database_Design.md` §4.33 ("As built (M42)"), `docs/Spec_Review.md` D23 and D24, spec §134.4, `docs/as-built/M42.md`.
**Ships off:** feature `exams` (default off; entitled from `SCHOOL_BASIC`) and `grading` are both needed (403 `exam.feature_disabled` /
`grading.feature_disabled`), permissions `school.exams.manage` and `platform.questionbank.manage`, setting
`quizzes.bank.review_required` (default off). No notification type, event or scheduled job of its own.

21. **Solutions and the paper first.** A student receives only `ExamPaperModels` and `QuizPaperModels` records; the exam classes on a
    student's path (`ExamAttemptService`, `ExamSittings`, `QuizAnswerWriter`) name no solution, verdict or points column. A bank question's
    solution is read by `BankKeyedQueries` and copied by `ExamComposer`; the answers to creates and to composing carry no content, so a
    stored idempotent response never holds a solution. `QuizSecrecyArchitectureTest` and `ExamSecrecyTest` must keep passing; a new class
    that names `correct_answer`, `explanation` or `bank_questions` is added to the architecture test on purpose.
22. **Ids at publication.** `QuizAuthoringService.publish` (opening a quiz or scheduling a sitting) gives every option and target a new
    random id and moves the key with it: clients read ids from the paper or the quiz detail after opening, never keep their own.
23. **Banks** (`BankAccess`, one place): teachers (not assistants) and `school.exams.manage`, never students, guardians or another
    school. PRIVATE is the owner only; SUBJECT_TEAM the subject's teachers and managers; SCHOOL all of them; contributing and managing a
    shared bank is narrower than reading it. Platform banks (`school_id` null) are written with `platform.questionbank.manage` and are
    read only in schools, which may copy them. Questions are versioned; only APPROVED ones are copied; any change is a new DRAFT
    version; with review required the approver is neither author nor last editor. A copy in a quiz keeps `bank_question_id` and version
    and never changes with the bank. Objective tags go through `CurriculumTagging` (`BankQuestionTargetPolicy`).
24. **A sitting** (`ExamSittingService`) turns a DRAFT quiz into an exam: one attempt, the window and duration, shuffles and release rule
    are written to the quiz and the engine publishes it. Managed by the quiz's creator, the class's lead and `school.exams.manage`
    (each needing the gradebook's right); closing it early and releasing its answers are theirs too. **Until `opens_at` the quiz exists only for them** (`ExamAccess.paperHidden`, used by
    `QuizLocator`, the quiz list and the question tag policy). Changed only before it opens; cancelled only without attempts (the quiz is
    a DRAFT again). **The quiz endpoints of a student refuse a quiz that has a sitting**, whatever the switches say.
    Capability reads and per-item flags (`canEdit`, `canApprove`, `canRemove`, `canSchedule`) come from the methods the actions use;
    clients never probe an endpoint or derive them from a role.
25. **Taking it** (`ExamAttemptService`): the student only; the deadline is the server's (`min(start + duration + extra time, closing)`);
    late is 409 `exam.attempt_closed` and recorded; the paper comes one page at a time in the attempt's own order; saves carry a growing
    sequence; the access code (digest only, returned once, guesses limited failing closed) is needed to start and to move; with
    `singleDevice` the last device holds the attempt; the optional network allowlist is checked on every paper read and write.
    Start, save, hand in and signals take an optional `attemptId` (the attempt the screen shows): when it is not the caller's
    attempt at this sitting the request is 409 `exam.attempt_changed`, checked before anything is written.
26. **Signals** are evidence for a conversation: six kinds with times, shown to the class's graders, read by no scoring code. Extra time
    and its reason code are read and written by the sitting's managers only and never reach audit metadata, events or notifications.
27. Grading, closing, releasing answers, transfer to the gradebook and publication are the quiz engine's and the gradebook's (rules 11 to
    14); a change after publication is an M40 amendment.
28. **Data governance:** the `grading` hook exports the person's attempts (an exam's questions only once its marks are published and its window is over), extra
    time and signals, and for staff their banks and question ids (never content); erasure removes the student's attempts, signals and
    extra time. `GradingRetention` purges `EXAM_INTEGRITY_RECORDS` (signals and extra time) on its own shorter period.

## M41: report cards and transcripts (what grading gives them)

29. **Official documents (M41)** read results only through `grading.PublishedResults` (implemented by `PublishedResultsReader`): PUBLISHED
    rows, one student at a time. Its standing answers the student's own competition rank by the rules of rule 18 **whatever the
    school's rank visibility is** (owner decision D50 prints it on the transcript); a caller without such a decision asks
    `familiesSeeRank` first. It is not an access check and must never feed a list.

30. **Exam notices and the exam calendar (M42 follow-up).** `ExamNotifications` tells the class's ACTIVE students (never guardians, as `QUIZ_GIVEN`) that
    an exam was scheduled, moved or cancelled (from `ExamSittingChanged`, ids only, published by `ExamSittingService` in its transaction; a move
    that changes neither the opening nor the closing publishes nothing) and, from the ShedLock job `grading.exam-notices` (`announce()`, returns
    `Integer`), that it opened and that it closed (the end is the closing time or an earlier early close). Text is the exam's title and a time in
    the class's zone, nothing else. Idempotent per person and source (`alreadyNotified`); the job writes `opened_notified_at` and
    `closed_notified_at` on the sitting and ignores moments older than six hours; both stop while `grading` or `exams` is off. Types
    `EXAM_SCHEDULED|RESCHEDULED|CANCELLED|OPENED|CLOSED`. `ExamCalendarSource` (key `EXAM_SITTING`, kind `EXAM`) is one timed item per scheduled
    sitting, filtered in SQL: students and the guardians of those students (link allowing academics; with a child filter that child only),
    the quiz's creator, the class's LEAD and `school.exams.manage` holders, and, **once the exam is open**, the class's CO_TEACHERs and the
    SUBJECT_TEACHER of its subject. Title and class name only.
31. **A guardian's list** (`ExamFamilyViews`, `GET /schools/{id}/exams/family?studentId=`): only through `GradingAccess.familyStudent` (the student's own
    id is 404; this is the guardian's list, the student has `GET /exams`), then the `exams` feature. `ExamFamilyModels` carries facts (title, time,
    state, whether the child sat it, the school's standard minutes) and two flags (`resultsPublished`, `reviewAvailable`) that only say the quiz
    engine's own released views are open; never a question, solution, code, device, signal, allowance or mark. An upcoming or open exam is listed
    only while the child is ACTIVE in the class, a past one also after they left. New fields need `QuizSecrecyArchitectureTest` and the family
    cases of `ExamSecrecyTest` to still pass.

32. **The guardian's reminder (M42 follow-up 2).** `ExamReminders` (ShedLock job `grading.exam-reminders`, `remindJob()` returns `Integer`, every minute;
    `remind()` is one pass) sends `EXAM_GUARDIAN_REMINDER` from 24 hours before an exam opens to the guardians of the class's ACTIVE students
    (ACTIVE link, not custody-restricted, `can_view_academics` and `can_receive_notifications`, read when the pass runs). Text: the exam's title and the
    opening time in the class's zone, nothing else (never a child's name). Once per guardian, exam **and opening time**: the notification source is
    a name-based id of (sitting, opening time) checked with `alreadyNotified`, and `exam_sittings.guardian_reminded_for` holds the opening time the
    sitting was last handled for, so a reschedule re-arms it; the job takes the old reminder back (`archiveForSource`, `cancelHeldBackPushes`) before it
    sends the new one, and `ExamSittingChanged` (RESCHEDULED, CANCELLED) takes it back at once. A cancelled, opened or early-closed sitting is never
    reminded; a sitting whose school has `exams` or `grading` off is left unmarked and handled when they return. Quiet hours and the guardian's choice
    to switch the type off are the type's flags (`defer_in_quiet_hours`, `user_can_disable`). Opening times are compared with
    `ExamSittingService.sameMoment` (one microsecond, the database's precision), never with `equals`.
33. **Platform banks and who browses them (follow-up 6).** A platform bank (`school_id` null) may carry `country_code` and/or `education_system_id`
    (both null = every school; a school's own banks never carry either, CHECK). A school browses, reads and copies a platform bank only when each
    non-null value equals the school's own `country_code` / `education_system_id` (`BankAccess.readableSql` and `canRead`, one rule written twice: change
    both); the platform door sees every bank. Only `platform.questionbank.manage` writes the audience (`countryCode`, `educationSystemId`,
    `clearCountry`, `clearEducationSystem`; a country or system the platform does not have, or a system of another country, is 400
    `exam.bank_scope_invalid`). `GET /platform/question-banks/{bankId}` and `/education-systems` serve the console's screens.
34. **A guardian's page for released answers** uses the quiz engine's own `GET /schools/{id}/quizzes/{quizId}/review?studentId=` and nothing new:
    the release rules of rule 21 and M18b (answers released after close, marks published, the child handed in; one 403 `quiz.review_unavailable`)
    are the only gate, and the family exam list's `reviewAvailable` is a pointer to it, never a second rule.
