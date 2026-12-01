# As-built notes of parallel tracks

While several tracks run in parallel (`docs/Implementation_Plan.md` B2a, decision D45), an agent does **not** edit part B of the plan or `CLAUDE.md`. Instead it adds one file here per delivered slice, named `M<n><slice>.md` (for example `M16a.md`), using the template of A5 in the plan:

```markdown
**As built: M<n><slice> <title> (<date>, <backend only | web | mobile>).** Steps <list> of the milestone; <what is not in this slice>.
- **Migration / module:** `V<major>_<nn>__<name>.sql`; module `<name>` (public API: ...).
- **API:** endpoints with permissions and error codes.
- **Rules:** the decisions that matter, including every "added by the implementer" choice.
- **Settings, permissions, notification types, feature flag** (everything ships off).
- **Tests:** what is covered (counts, matrices, abuse cases).
- **Not done / follow-ups:** each item the coordinator adds to part C.
- **Conventions for `CLAUDE.md`:** the short paragraph the module needs, if any (the module README holds the full rules).
```

The coordinator folds each note into the plan (status row, "As built" under the milestone, part C) and the conventions into `CLAUDE.md` in one documentation PR after the slice is merged, then deletes nothing: the file stays as the record.
