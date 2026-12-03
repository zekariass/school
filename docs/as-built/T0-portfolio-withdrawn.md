**As built: T0 portfolio work of students who left (3 Dec 2026, backend only; branch `t0/portfolio-withdrawn`).** The owner's decision D49 (3 December 2026) on open question 16 of `docs/Portfolio_Rules.md` (follow-up 5 of the M20 note): approved work of a student who is no longer enrolled is hidden by default from other students and staff, and each school may keep it.

- **Migration / module:** no migration (one setting definition in `R__20`, block `-- t0 portfolio work of students who left`); module `portfolio`.
- **API:** no new endpoint or error code. The summaries of the class and school galleries and showcases say what is left out. The setting is written through the existing `PUT /api/v1/platform/settings` (`school.settings.manage` for the school scope).
- **Rules** (rule book P4.9; "added by the implementer" marked):
  - One definition, `PortfolioAudience.presentedAuthor`. `viewable` applies it to the CLASS and SCHOOL audiences, so the single read, every list, the comments, objective tags, reports and the media policy agree.
  - *Added by the implementer:* "no longer enrolled" means no ACTIVE enrollment in the item's school (WITHDRAWN, TRANSFERRED, GRADUATED, SUSPENDED, PENDING).
  - *Added by the implementer:* reviewers keep their access to the item (single read, files, student portfolio, history, actions), but the four galleries and showcases list the work to nobody while the setting is off.
  - *Added by the implementer:* the class gallery and showcase follow the same rule. Withdrawal, transfer, graduation at year end and a suspension already end the class membership, which hides CLASS work from classmates; the setting does not lift that.
  - Leaving only a class changes nothing. The consent gate, the school cap and moderation apply as before; guardians already lost access (P4.4).
- **Settings, permissions, notification types, feature flag:** setting `portfolio.showcase.include_withdrawn` (SCHOOL scope like the other `portfolio.*` settings, default **false**). Nothing else.
- **Behaviour change on release:** schools that already show school-wide portfolio work stop showing the work of students who left, until they turn the setting on.
- **Tests:** `PortfolioWithdrawnStudentTest` (8: allow and deny per person before and after a real withdrawal, reviewers, the setting on and off, the consent gate, every enrollment status, a real transfer and reinstatement, leaving only the class, who may change the setting); `PortfolioSettingsTest` covers the new default.
- **Not done / follow-ups:**
  1. Web: a label and description for the setting in the school settings page (English and Amharic); today the page shows the English description of the definition.
  2. Owner to confirm the three choices marked above (also noted at open question 16).
- **Conventions for `CLAUDE.md`:** work of a student who is no longer ACTIVE in the school leaves the class and school audiences unless `portfolio.showcase.include_withdrawn` is on (`PortfolioAudience.presentedAuthor`; `viewable` and every gallery and showcase use it).
