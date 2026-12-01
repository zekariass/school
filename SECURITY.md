# Security policy

The School platform handles personal data of children, families and school staff. We take reports of security problems seriously and want to hear about them.

## Reporting a vulnerability

**Please do not open a public issue, pull request or discussion for a vulnerability.**

Report it privately to:

> `<security contact: owner to fill>`

Until the owner has filled in the contact above, this policy has no working reporting address; tell the owner through any channel you have that you could not reach the security contact (the repository is private, so GitHub's private vulnerability reporting is not available to outsiders).

Please include:

- what you found and where (URL, endpoint, screen, app version or commit);
- the steps to reproduce it, with the smallest request or script that shows it;
- what an attacker could do with it, and whether children's data is involved;
- your name or handle if you want credit, and whether we may contact you with questions.

Please **do not**:

- access, change, keep or share data that is not yours: stop as soon as you have shown that the problem exists;
- test against real schools, real children or real families, or with real credentials of other people;
- run denial-of-service, spam or social-engineering attacks, or attack our providers (Cloudflare, Expo, Apple, Google, the storage and SMS providers, GitHub);
- put secrets, tokens, personal data or exploit code for anyone else into a public place.

If you came across personal data of a child by accident, say so in your report, tell us what you saw in general terms only (not the data itself), and delete what you have.

## What happens next

These are the targets the project works toward; the owner confirms them with the contact above:

| Step | Target |
|---|---|
| Acknowledgement of your report | within 3 working days |
| First assessment (accepted, need more information, not a vulnerability) | within 10 working days |
| Fix or mitigation for a vulnerability that exposes children's data or lets someone act as another person | as fast as possible, normally within 14 days |
| Fix for other vulnerabilities | normally within 90 days |
| Public disclosure | after the fix is released, together with you; please wait for that, up to 90 days from the report |

We keep a record of every report and of the decision on it. Fixes are tracked in `docs/Implementation_Plan.md` (part C).

## Scope

In scope: this repository (`apps/backend`, `apps/web`, `apps/mobile`, `packages/*`, `infra`, `.github`), and the platform's own staging and production services once they exist (`<owner to fill: hostnames>`).

Out of scope: third-party services, social engineering, physical attacks, findings that need a rooted or jailbroken device or an already compromised account without a further flaw, missing headers or settings with no demonstrated impact, and results of automated scanners without a working proof.

The platform is **not yet in production** (a pilot with real schools starts after the security work of milestone M15). Until then reports are very welcome, but there is no bounty programme.

## Supported versions

| Version | Supported |
|---|---|
| `main` (current development) | yes |
| The latest released tag `vMAJOR.MINOR.PATCH`, once there is one | yes |
| Older tags and any build older than the latest release | no: update to the latest release |

Mobile apps: only the version currently in the stores is supported once the apps are published.

## Safe harbour

`<owner to fill: the owner's statement on good-faith research, for example that research which follows this policy will not be pursued, to be confirmed with counsel>`

## For maintainers

- The threat model, the ASVS level 2 checklist and the penetration test brief are in `docs/security/`.
- Automated scanning (dependency review, `npm audit`, Trivy, gitleaks, CodeQL, image scans) is described in `docs/ops/Runbook.md`, section 15, together with how to handle a finding.
- A suspected exposure of children's data follows the incident process in `docs/ops/Runbook.md`, section 12.
