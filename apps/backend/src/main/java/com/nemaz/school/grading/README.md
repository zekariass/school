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

## Not here (yet)

Question banks, exam sittings and integrity signals (M42, which builds on the quiz tables), the removal of evidence of results that were taken back (M16b), the link from a
graded assignment (M17), and every web and phone screen. (Assessment plans, marklists, period results,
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
    refuse a group that has a plan (`grading.marklist_required`).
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
21. **Official documents (M41)** read results only through `grading.PublishedResults` (implemented by `PublishedResultsReader`): PUBLISHED
    rows, one student at a time. Its standing answers the student's own competition rank by the rules of rule 18 **whatever the
    school's rank visibility is** (owner decision D50 prints it on the transcript); a caller without such a decision asks
    `familiesSeeRank` first. It is not an access check and must never feed a list.
