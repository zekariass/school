# Grading module (`com.nemaz.school.grading`, M18a)

Grading schemes, rubrics, assessments, results, the gradebook, period grades and their publication to students and guardians, shipped
**switched off**. Rule sources: `docs/Database_Design.md` §4.22 ("As built (M18a)"), spec §25 and §26, `docs/Spec_Review.md` R-15, D25, D26,
D42, D45 and `docs/as-built/M18a.md`. M18b (the quiz engine), the graded-assignment link (M17) and M40 (plans,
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

## Not here (yet)

The quiz engine and its answer-secrecy architecture test (M18b), the removal of evidence of results that were taken back (M16b), the link from a
graded assignment (M17), assessment plans, marklists, ranking and amendments (M40), report cards (M41), and
every web and phone screen.
