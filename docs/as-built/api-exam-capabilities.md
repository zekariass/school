**As built: exam and question-bank capability flags (follow-up to M42-web; branch `api/exam-capabilities`).** Additive API change and small web changes; no migration, setting, permission or dependency.

## API

| Where | What |
|---|---|
| `GET /schools/{schoolId}/exams/capabilities` | `enabled`, `questionBanks` (the banks' own access rule), `hasExams` (the same query as the student's exam list). 404 for a school the caller cannot see (guardians included: they have no exam door); otherwise 200, all false while off |
| `GET …/classes/{classId}/quizzes/{quizId}/sitting/capabilities` | `enabled`, `scheduled`, `canSchedule`, `canCompose`. Same access as reading the quiz as a grader, so a hidden paper stays 404 |
| `BankQuestionSummary` | `canEdit`, `canApprove`, from the same methods as the single question |
| `ExamAccommodation` | `canRemove`: the caller may write the quiz and the student has not started |

`canSchedule` is about rights and state (draft, no sitting); questions and the window are still checked when scheduling.

## Web

The menu item, the student's "Exams" pill and the quiz page read the capabilities instead of probing the bank list, the exam list and the sitting. The sitting is read only when `scheduled`. Approval ticks follow each question's `canApprove`, the "remove" button of extra time follows `canRemove`.

## Noticed, not changed

`canEdit` is false in an archived bank (as the single-question read already said), while `PUT` and retire do not check the archive themselves. Making them refuse would change behaviour.

The other gaps of M42-web (live status totals, a bank's subject and grade, which questions a compose skipped) stay.
