# SMS delivery: sign-in codes, invitations, announcements and the adapters

The platform sends SMS for three things: **sign-in codes** (one-time codes, the invitation code of a guardian), **invitation and welcome
texts**, and **announcements** (off in every school, urgent and safety types only once a school switches them on). All of them go
through one engine, the `sms` module, which is provider neutral: nothing in the code names a provider or a country as a rule. What
the platform administrator configures lives in the database (console: Platform, SMS), what only the operator may decide lives in the
environment, and a credential is never stored: the database holds the **name** of an environment variable.

```
OtpSignInService / InvitationSignInService / StaffService / GuardianLinkService / InvitationService
        │ system.SmsSender  (school.sms.provider=routed)
        ▼
RoutedSmsSender ──► SmsDispatcher ──► SmsGate (deny list, caps, rates, budgets: fail closed)
                         │                  │ refused: ledger row SKIPPED / THROTTLED, alert, no send
                         ▼
     country configuration (sms_country_config) ──► providers in order (sms_providers)
                         │  retry transient failures, then the next provider; never after a rejection
                         ▼
          GatewaySmsAdapter  |  AfricasTalkingSmsAdapter   (both implement communications.SmsAdapter)
                         │
                         ▼
        ledger (sms_delivery_attempts, append-only) ◄── signed delivery receipts (POST /api/v1/sms/receipts/{providerId})

Announcements: communications.SmsAdapterRegistry ──► RoutedSmsAdapter ("*") ──► the same SmsDispatcher
```

`school.sms.provider=console` (the log; refused in production, allowed in staging only with `SCHOOL_SMS_ALLOW_CONSOLE=true`) remains
for development and for a staging site that has no SMS. A deployed profile with `routed` refuses to start when a country enabled for
sign-in has no working provider configuration (names only in the message; first start of a new deployment: Runbook section 18.2).

## What is data and what is environment

| In the database (platform administrator, console or `PUT /api/v1/platform/sms/...`) | In the environment (operator) |
|---|---|
| providers: kind, display name, enabled, configuration, webhook mode | `SCHOOL_SMS_PROVIDER=routed` |
| per country: sign-in enabled, providers in order (fallback), sender id | `SCHOOL_SMS_SECRET_*`: the credentials, one variable each |
| limits and budgets (settings `sms.*`, platform and country scope) | `SCHOOL_SMS_GATEWAY_ALLOWED_HOSTS`: the hosts a gateway may call |
| deny list of number prefixes (setting `sms.deny_prefixes`) | `SCHOOL_SMS_DEFER_CONFIG_CHECK` (first start only), `SCHOOL_SMS_LEDGER_RETENTION` |

A credential reference must match `SCHOOL_SMS_SECRET_[A-Z0-9_]{1,40}`: no other variable of the deployment (the database password, a
signing key) can be named, so a mistaken or hostile configuration cannot make a provider send one somewhere.

## The two adapters

Both implement `com.nemaz.school.communications.SmsAdapter`. The contract was extended, not forked: `SmsResult` gained `retryable`
(a transient failure: a timeout, a 5xx, a throttle of the provider) and `cost` (what the provider reported); `SmsResult.failed(code)`
is still a clear rejection and `SmsResult.transientFailure(code)` is new. An adapter never throws for a provider error, never retries
on its own (the dispatcher does), never follows a redirect, bounds the answer it reads to 64 KiB, and never logs or stores the number
or the text.

### Generic HTTP gateway (`HTTP_GATEWAY`), configured by data

```json
{
  "url": "https://sms.example-gateway.org/v2/send",
  "method": "POST",
  "headers": { "Authorization": "Bearer {secret:SCHOOL_SMS_SECRET_GATEWAY_TOKEN}" },
  "bodyFormat": "JSON",
  "bodyTemplate": "{\"to\": \"{to}\", \"text\": \"{text}\", \"from\": \"{sender}\", \"ref\": \"{ref}\"}",
  "toFormat": "E164",
  "successStatuses": [200, 202],
  "successJsonPath": "$.status", "successJsonValues": ["queued", "accepted"],
  "messageIdJsonPath": "$.data.id",
  "errorCodeJsonPath": "$.error.code",
  "transientStatuses": [408, 425, 429, 500, 502, 503, 504],
  "connectTimeoutMs": 3000, "readTimeoutMs": 8000,
  "receipt": { "messageIdJsonPath": "$.id", "statusJsonPath": "$.state",
               "deliveredValues": ["DELIVERED"], "failedValues": ["FAILED", "UNDELIVERED"], "errorCodeJsonPath": "$.reason" }
}
```

- Placeholders: `{to}` (E.164, or digits only with `"toFormat": "DIGITS"`), `{text}`, `{sender}` (the country's sender id) and `{ref}`
  (one reference per message, the same for every call of it). Values are encoded for where they land: a JSON string, a form value or
  a URL component. **A credential appears only in a header**, as one secret reference with an optional fixed scheme word
  (`Bearer {secret:SCHOOL_SMS_SECRET_NAME}`, `ApiKey {secret:...}`): a secret in the URL or the body, a literal value in a header,
  or the number or text in a header is refused when the provider is saved (only `Accept`, `Accept-Language`, `User-Agent` and
  `X-Api-Version` may carry a short literal). The console never shows a header value that is not a reference. A placeholder that is
  not in this list is refused when the provider is saved.
- `bodyFormat` is `JSON`, `FORM` (`to={to}&msg={text}`) or `NONE` (a `GET` with the values in the URL).
- Success is the status code plus, when `successJsonPath` is set, one of `successJsonValues` at that path. **Only 425, 429 and 503**
  ("not now", nothing was queued) are retried at the same provider and then handed to the next one. Any other 5xx (500, 502, 504, 501...)
  and a 408 can come from a front end that already queued the text: they are ambiguous (never retried at that provider, at most one other
  provider is tried), so one person does not get three or four billed copies. `transientStatuses` lists failure statuses (408, 425, 429,
  5xx) and may not overlap `successStatuses`; whatever it lists, only 425, 429 and 503 are retried. A clear rejection (a 4xx, or a 2xx whose path says no) is not retried and not handed on.
  401 and 403 are `auth_failed`: a failure of the account, so the next provider is tried without a retry. A 2xx whose body cannot be
  read is never retried (the message may have been sent): `unparseable_response`. A **timeout or a broken connection after the request
  was written** is ambiguous (`SmsResult.ambiguousFailure`): it is never retried at that provider and at most one other provider is
  tried, so a person may get the same code twice, never a stream of them; only a failure before anything could have been sent (the
  connection could not be made, no free worker) is retried.
- The error code and the message id of an answer are reduced: a provider's error token is mapped through a closed vocabulary
  (anything else is `provider_error`), a message id must be a short plain token and is dropped when it contains a credential the
  request carried, and a cost must look like a currency and an amount.
- A configuration with a key the kind does not know is refused, and a key named like a credential (`key`, `token`, `secret`, `password`,
  `auth`, `signature`) in the URL query or the body must be a placeholder, never a literal. An enabled provider whose stored
  configuration no longer validates (a hand-written row) is not used at all.
- The URL must be `https` and its host must be listed in `SCHOOL_SMS_GATEWAY_ALLOWED_HOSTS`; an address that is loopback, private,
  link-local or unique-local is refused when the provider is saved and again at every send.

### Africa's Talking (`AFRICASTALKING`)

```json
{ "username": "my-account", "apiKeySecretRef": "SCHOOL_SMS_SECRET_AT_API_KEY", "sandbox": false }
```

`POST https://api.africastalking.com/version1/messaging` (sandbox host with `"sandbox": true`; `baseUrl` may point at a proxy and is
checked like any provider URL), `apiKey` header, form body `username`, `to`, `message` and `from` (the country's sender id, optional).
Recipient `statusCode` 100/101/102 is accepted (message id and cost kept); 401 risk hold, 403 invalid number, 404 unsupported number,
406 blacklisted and 502 rejected by gateway are clear rejections; 402 invalid sender id and 405 insufficient balance are failures of
the account (next provider); 407, 500 and 501 inside a parsed answer are transient (the answer says nothing was taken); HTTP 429 and 503
are transient; any other HTTP 5xx and 408 are ambiguous; HTTP 401 is `auth_failed`. Delivery reports are
form posts (`id`, `status`, `failureReason`): `Success` is DELIVERED, `Failed`, `Rejected` and `Expired` are UNDELIVERED. The provider
does not sign them, so receipts for it use the shared-token mode behind a proxy that adds the header (below), or stay off.

## Sign-in controls (security critical, all fail closed)

| Control | Where | Value |
|---|---|---|
| Same answer for a known number, an unknown one, a throttled send and a resend inside the cooldown | `OtpSignInService`, `InvitationSignInService` | the answer never depends on the account or on the controls below |
| Resend cooldown per number and flow | `AuthRateLimits.smsRequest`, before any account is looked up | `sms.signin.resend_cooldown_seconds` (30, never below 20): a request inside it is answered as usual, no new code is made, the earlier code stays valid |
| Requests per client address (`ClientRequests.ip()`) | `AuthRateLimits.smsRequest` | `sms.signin.per_address_per_hour` (12, never above 30), 429 over it |
| Codes per number per hour (every flow together) | `SmsGate` | `sms.signin.codes_per_phone_per_hour` (5, never above 10) |
| Texts of any kind per number per hour | `SmsGate` | `sms.max_per_phone_per_hour` (8, never above 20) |
| Texts per prefix (country calling code and the first three digits) per hour | `SmsGate` | `sms.per_prefix_per_hour` (40, never above 200; country override) |
| Texts per country per minute | `SmsGate` | `sms.per_country_per_minute` (60, never above 300; country override) |
| Hourly and daily budget per country | `SmsGate`, counted in Redis and again in the ledger, **per provider call** (a retry or the next provider is charged too) | `sms.budget.hourly` (300, max 5000), `sms.budget.daily` (2000, max 50000); used up: nothing is sent to that country until the window ends and an alert is raised |
| Shares of the country's rate and budgets | `SmsGate` | sign-in codes of existing accounts may use all of it; invitation codes and invitation texts together at most `sms.share.invite_percent` (30), announcements at most `sms.share.notice_percent` (30); the two together stay at 80 or less, so an anonymous flood or a large announcement can never use the part kept for people who have an account |
| Code requests by SMS per invitation | `AuthRateLimits.inviteKeySms` | `sms.invite.per_key_per_day` (5, max 20) whatever the destinations |
| IPv6 callers | `AuthRateLimits.smsRequest` | the address cap counts the /64 and, again, the /48 (4 times the cap) |
| Number type | `SmsDispatcher` | only mobile numbers (or a range that may be mobile or fixed) are texted; premium rate, shared cost, toll free, VoIP, personal, pager, UAN and fixed lines are refused (`number_type_denied`) |
| Deny list | `SmsGate`, first | `sms.deny_prefixes`: the baseline of premium, shared-cost, satellite and international-network ranges can be extended, never reduced |
| Allowed countries | `SmsDispatcher` | an ENABLED country with `signin_enabled` and a ready provider; anything else is refused |
| Redis unreachable | everywhere above | nothing is sent (503 on the request path, a THROTTLED row and a `LIMITER_UNAVAILABLE` alert on the send path) |

Every number is a platform (and, where noted, country) setting, and any change to an `sms.*` setting, through the SMS screen or the general
settings API, needs `platform.sms.manage` at PLATFORM scope (a country administrator is refused, `sms.manage_required`). The schema of each definition carries its **safe bound** and
`SmsSettingsGuard` repeats it and adds the cross rules (daily budget not below the hourly one, the deny-list baseline): a value weaker
than the bound is refused for everybody, a platform administrator included. A value found in the table outside its bound (a row
written by hand) is pulled back to the bound when read.

## Ledger and receipts

`sms_delivery_attempts` is append-only (a trigger refuses UPDATE and DELETE; the retention job `sms.retention` deletes rows older than
`school.sms.ledger-retention`, 180 days by default, with the transaction-local escape hatch). One SEND row per provider call or per
message that never reached a provider (status ACCEPTED, REJECTED, FAILED_TRANSIENT, FAILED_PROVIDER, SKIPPED, THROTTLED) and one
RECEIPT row per final delivery report (DELIVERED, UNDELIVERED). It holds the country, the provider, the purpose, a **masked** number
and its prefix, the provider's message id, a short error code (a provider's own text is reduced to a plain token or to
`provider_error`), the cost the provider reported and the time. Never the code, the text or the full number.

Receipts: `POST /api/v1/sms/receipts/{providerId}`, public. The provider row says how a receipt proves itself (`webhookMode`):
`HMAC_SHA256` (hex or base64 of the HMAC-SHA256 of the raw body with the shared secret, in the header named by `webhookHeader`,
optionally prefixed `sha256=`) or `TOKEN_HEADER` (the shared secret itself in that header, for a provider that cannot sign, behind a
proxy that adds the header). The secret is the value of the variable named by `webhookSecretRef`. The signature is checked in constant
time before anything is parsed; an unknown provider, one without a webhook and a missing secret are the same 404; a wrong or missing
signature is 401; a valid receipt is appended once (a replay is a no-op); a receipt for a message the platform does not know is
ignored. Register `https://<API_HOST>/api/v1/sms/receipts/<providerId>` at the provider.

## Checklist for a provider

1. **Account, billing and limits.** Per-country sender capability, throughput, cost per message, a spending alert at the provider. The
   platform's budgets are a second line of defence, not the first.
2. **Sender ids.** Most countries need a registered alphanumeric sender id or a short code, often per use case. Record per country what
   is registered and put it in the country's configuration (`senderId`, 3 to 11 letters or digits, or a number).
3. **Templates and pre-approval.** Where the country or the operator needs pre-approved texts, get exactly the texts of `auth.otp.sms`,
   `auth.invite_otp.sms`, `guardian.invite.sms`, `guardian.welcome.sms`, `staff.welcome.sms` and `announcement.sms.text` approved, in both
   languages, and keep them within one segment (Amharic is UCS-2: 70 characters per segment).
4. **Credentials.** One `SCHOOL_SMS_SECRET_*` variable per credential in `/opt/school/.env` (Runbook section 6), never in the repository.
5. **Opt-outs.** The provider's STOP keyword must reach `SmsOptOuts.optOut(phoneE164)` through an inbound webhook; the platform
   already checks opt-outs before every announcement SMS. (Sign-in codes are transactional and are not opt-out.)
6. **Legal and consent.** Transactional SMS to parents needs a lawful basis and, in several countries, registration with the regulator
   or the operator; the content of announcements is limited to the school's name and the title.
7. **Tests.** The adapter tests run against a mock HTTP server on the machine (`SmsAdaptersTest`); record the provider's real answers
   as fixtures if they differ from the documented ones.
8. **Rollout.** Run the console's test message (to your own number), then switch one pilot country on with low budgets
   (Runbook section 18).

## What the platform already does for announcements

- Opt-outs (the person's and the provider's) are checked before every SMS, urgent or not.
- Caps per announcement and per school day are counted under a lock, so concurrent announcements cannot overshoot them.
- A non-urgent text waits for the end of the recipient's quiet hours; urgent and safety texts do not.
- A crash never sends twice: rows are claimed (`SENDING`) before the call; one still claimed after 15 minutes becomes FAILED
  `interrupted` and is never retried by the announcement code. (Within one send the dispatcher retries only transient failures.)
- Withdrawing an announcement cancels texts that have not been sent.
- Announcement SMS use the same country configuration, providers, limits and ledger as sign-in codes (`RoutedSmsAdapter`).
