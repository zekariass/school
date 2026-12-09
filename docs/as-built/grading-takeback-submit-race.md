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
