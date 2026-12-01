# loadtest

k6 scripts and a seed script for the feed, messaging and attendance paths (online and offline sync), plus a mixed school-morning
scenario. Everything about installing k6, seeding a disposable database, the safety guards, the budgets and how to read a run is in
[`docs/ops/Load_Testing.md`](../docs/ops/Load_Testing.md).

```
seed/     seed.sh, seed.sql, HashPassword.java   a tenant for a local or staging database (never production)
lib/      env.js (target guard, profiles, budgets), fixture.js, session.js, util.js, flows.js
scenarios/ feed.js, messaging.js, attendance.js, school-morning.js
```
