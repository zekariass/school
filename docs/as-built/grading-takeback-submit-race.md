# Grading: take-back outside a plan, and writes racing a submission

- `ResultService.unpublish`: an assessment that is not part of a plan no longer resets the PUBLISHED period lines of its class, subject and
  period when a counting plan exists for that group (taken under the group's advisory lock, like the marklist and period workflows). The
  marklist, its lines and its results stay as published; without a plan the M18a behaviour is unchanged.
- `MarklistService.submit` locks the plan's assessment rows (`for update`, ordered by id, after the marklist and before the plan row) before
  it recomputes. A mark write holds its assessment's lock and reads the marklist's status after taking it, so either the write finishes first
  and its mark is in the submitted lines, or it starts later and is refused with `grading.marklist_locked`.
- `ResultService.apply`: the UPDATE of a stored result carries `version` and `status = 'DRAFT'`; no row means the entry is a CONFLICT
  (`grading.result_changed`, the same outcome the sync and offline path already shows), nothing is overwritten.
- Tests: `MarklistWorkflowTest` (take-back outside the plan, a write in flight during the submission, the version/status guard).
- A marklist take-back returns every non-draft result and period line of the group (FINAL as well as PUBLISHED) to DRAFT, as a reopen does, so
  a blank row that a submission made FINAL can be marked again. `AssignmentGradeFlow.write` answers 409 with the conflict's code
  (`grading.result_changed`) when a result moved on, so the assignment's grade and the gradebook never differ silently.
- `MarklistService.submit` selects the plan's assessment ids again once it holds the plan row; a different set (an assessment joined the
  plan meanwhile) is a retryable 409 `grading.plan_changed`.
- In a group without a plan, `ResultService.unpublish` and the period take-back (`PeriodGradeService.unpublish`) recompute the class's period
  results (`PeriodResultService.recomputeIfAny`).
