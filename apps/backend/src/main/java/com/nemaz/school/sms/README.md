# sms module: conventions

Production delivery of sign-in codes (and invitation and notice texts). Operator and administrator steps: `docs/ops/sms-provider-adapter.md`,
Runbook section 18; as built: `docs/as-built/sms-production-delivery.md`.

- Every text goes through `SmsDispatcher` (country configuration from the database, `SmsGate`, providers in order). Never call an adapter
  from anywhere else, never send around the gate.
- **Fail closed.** Every limiter call here is `FailureMode.CLOSED`; the one `OPEN` bucket (`sms-ledger-refusals`) only samples ledger rows of
  refusals and never lets a message through. A new limit goes into `SmsGate` and `RateLimitCallersTest`.
- **A number is a setting with a safe bound.** New limit: a definition in `R__20_definitions.sql` with `minimum`/`maximum` as the bound, an entry in
  `SmsLimitKeys` (same numbers; `SmsSettingsTest` compares), a name in `console.sms.limits.names` (en and am) and `LIMIT_NAMES` (web). The
  guard (`SmsSettingsGuard`) repeats the bound and holds the cross rules.
- **No secret, code, text or full number** in a log, audit row, event, error, API answer or the ledger. Provider text becomes a code through
  `ErrorCodes.fromProvider`; records that hold a number or text override `toString`. `SmsNoLeakTest` is the canary: extend it with a new surface.
- **Credentials are names** (`SCHOOL_SMS_SECRET_*`) resolved by `SmsSecrets` at send time. Tests replace the bean with `TestSmsSecrets`.
- **Outbound URLs** pass `OutboundUrlPolicy` when saved and when used (https, an operator-listed host, no internal address, no redirect).
- **A new adapter** implements `communications.SmsAdapter` (`failed` is a rejection, `transientFailure` is retryable), validates its configuration
  without echoing a value (`validate` returns codes), is built in `ProviderRegistry`, and gets a mock-server test.
- **The ledger is append-only.** Rows are written only by `DeliveryLedger`; only `SmsRetention` deletes (through the database function `purge_sms_delivery_attempts`, U-52).
- **identity must not depend on this module.** The two settings the sign-in request path reads are duplicated there on purpose.
