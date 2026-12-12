# As built: M49w-tutor, the tutor's payout screens on the web and a tutor withdrawing their own request

Branch `m49w/tutor-payouts` (11 December 2026), on top of M49 (PR #256). Design: `docs/Tutor_Marketplace.md` 4.6, 5, 6.5; decision D60 (a payout is a recorded
transfer). Backend rules: `apps/backend/.../tutoring/README.md` ("Wallet payouts and reports", item 5); schema: `docs/Database_Design.md` 4.43; threat T-496.
Ships **off** with the marketplace: nothing here moves money.

## What exists

- **Backend**
  - `POST /api/v1/tutoring/wallet/payouts/{payoutId}/withdraw` (note: the tutor's payout endpoints live under `/tutoring/wallet`, so the path is the
    wallet's, not `/tutoring/payouts`). The tutor takes their own request back **only while it is REQUESTED**; the new state is **WITHDRAWN**
    (`withdrawn_at`). Migration `V63_01__payout_withdraw.sql` (provisional number, renumber at merge): the status CHECK, `withdrawn_at` with
    `(status = 'WITHDRAWN') = (withdrawn_at is not null)`, a CHECK that a withdrawn row was never touched by finance, and the transition trigger
    (REQUESTED to WITHDRAWN only). `Payouts.withdraw`: ownership first (another tutor's id, an unknown id: 404 `tutoring.payout_not_found`; a caller
    without a tutor profile: 404 `tutor.profile_not_found`), then the request's row lock and the tutor's wallet lock (the module's order), so against
    finance's first approval exactly one wins (the loser is 409 `tutoring.payout_invalid_state`). No ledger entry (the ledger is written only at PAID and
    FAILED), no notice (the tutor acted), audited as `tutoring.payout.withdraw` (ids, amount, currency), rate limited with the existing
    `tutoring-payout-write` bucket (CLOSED). A repeat on a withdrawn request answers it unchanged (a lost answer), writes nothing more. `PayoutView` gains
    `withdrawnAt`; finance's queue can filter `status=WITHDRAWN` and can do nothing with such a request (every step is 409).
  - `GET /api/v1/tutoring/wallet/payout-terms` (new, read only): `{ countryCode, currencyCode, minimumMinor, availableMinor }`: the currency of the tutor's
    country (the only one payouts are made in), `tutoring.payout_min_minor` of the country, and the most that may be asked for now (the ledger's available
    balance less an open request, never below 0; the request re-checks under the lock). The web needed it: the API gave the minimum only inside a 422.
  - Tests: `PayoutsTest#aTutorWithdrawsOnlyTheirOwnRequestWhileItIsRequested` (404s, withdraw, repeat, one audit row, no ledger row, no notice, available at
    once, finance's 409s, UNDER_REVIEW/APPROVED/PAID are 409, the DB refuses every other way into the state), `PayoutConcurrencyTest#aWithdrawalRacingTheFirstApprovalHasExactlyOneWinner`
    (five rounds), the terms in the same test, `AuthorizationMatrixTest.payoutCases()` (two new cases: owner tutor 200, everybody else 404), docs regenerated.
- **Web** (`apps/web`): `lib/payouts/{types,queries,rules,send}.ts`, `components/payouts/{payouts-panel,request-card,requests-card,accounts-card,account-dialog}.tsx`,
  catalog namespace `payouts` (en and am), wired into the tutor hub's **Wallet** tab (`components/lessons/tutor-wallet-tab.tsx`: balances, then Request a
  payout, My payout requests, Payout accounts, then the ledger; the old "payouts arrive later" note and `lessons.wallet.payoutsLater` are gone). The console's
  payout filter gained WITHDRAWN (`console.marketplace.payouts.status.WITHDRAWN`).
  - **Payout accounts** (`accounts-card.tsx`, `account-dialog.tsx`): the list shows method, the number masked (`****1234`, never anything else), the holder and what the
    status means in words (UNVERIFIED "being checked", VERIFIED, REJECTED with the reason from the closed catalog list); Remove asks first and shows the API's
    refusal (`tutoring.payout_account_in_use`). Add: bank or wallet from `GET .../payout-methods` (the country's enabled ones), holder name (2 to 100), account
    number checked by the method's own pattern before sending (`accountNumberProblem`; the pattern is never shown, only a plain hint "digits only, 10 to 16 in all" when
    it has that common shape) and the API checks again.
  - **Request a payout** (`request-card.tsx`): offered only when it can work (`requestState`: no open request, a verified account, available at least the minimum), else one
    sentence says why. The currency is the terms' (no choice), the amount is parsed with the currency's decimals and held to the minimum and the available amount; the account is
    chosen among the verified ones. `useTutorMutation` gives one `Idempotency-Key` per body, kept only while the same body is retried after a lost answer. The API's refusals
    (409 open request, exceeds balance, unverified account, 422 below minimum, currency) are shown with `problem.detail`, and the terms, requests and wallet are read again after
    any outcome.
  - **My payout requests** (`requests-card.tsx`): newest first, keyset paged; each row has the amount, method and masked number, the asked time (the person's zone and calendar), a
    state chip and a plain-words sentence (`summaryOf`: requested, in review, "a second person must also approve", approved, paid, declined, returned, withdrawn), a timeline of steps
    (`timelineOf`: asked, approved by platform finance, paid, or where it stopped), the reason as catalog text from the closed lists (`REJECTED`, `FAILED`; an unknown code reads
    "no reason is given", never the raw code), the transfer reference once paid, and **Withdraw request** while REQUESTED (confirm dialog; 409 shown in the API's words and the list read again).
  - A tutor never sees who at finance acted (the API strips staff ids; a test asserts the screen shows none).

## Decisions taken here (to confirm)

1. **Withdraw only while REQUESTED.** Once a finance person took the request in (Review or Approve) the money is already being handled and the transfer may be on its way, so the
   tutor asks finance to reject it instead. A new state WITHDRAWN (not a REJECTED with a reason): a rejection is finance's act, and the console and the tutor's words differ.
2. **A repeated withdraw is 200** (the answer to the first may have been lost), unlike finance's steps, which are 409 on a repeat.
3. **`GET .../payout-terms`** rather than adding the minimum to the wallet answer (the wallet is the lessons module's and has no notion of a country's settings).
4. The tutor's screen does not show the second-approval **threshold**, only the sentence once a first person has approved.

## Conventions for `CLAUDE.md` (the coordinator folds them in)

*Tutor payouts (`components/payouts`, `lib/payouts`, M49w):* the screens live in the tutor hub's Wallet tab; show or hide controls only from what the API sent (`GET .../payout-terms`,
the accounts' `status`, the requests' `status`), the pure rules in `lib/payouts/rules.ts` only save a round trip and the API's `problem.detail` is shown for every refusal. **The
typed account number** lives in `AccountDialog`'s state only: it is the variable of a `useMutation(oneShotOptions(...))` (`gcTime: 0`, no retry) sent through `sendThrough`, which
resets the mutation after a success and after a failure (a canary test with a real `MutationObserver` in `lib/payouts/send.test.ts`), the field is `autoComplete="off"`, not a
password field, and the account create call is not idempotent (no `Idempotency-Key`); the number is never in a URL, query key, storage, title, toast or log (`components/payouts/privacy.test.ts`).
A payout request carries an `Idempotency-Key` per body (`useTutorMutation`). Payout data lives under the `payouts` query root for `PAYOUT_GC_MS` (three minutes). Withdraw is offered
only for REQUESTED (`canWithdraw`), through a confirm dialog.

## Review fixes (Opus review of PR #261)

1. The tutor's view of a payout carries `secondApprovalRequired` only once a first approval was given (otherwise false), so asking and withdrawing cannot reveal the second-approval threshold (`PayoutsTest#aLargePayoutNeedsASecondDifferentApproverAndNobodyActsOnTheirOwn`).
2. A refused withdraw stays readable: the list is read again only when the dialog is closed (`lib/payouts/withdraw.ts`: `withdrawOptions`, `closeWithdraw`; no `onError` refresh), and focus goes to the row (`tabIndex={-1}`) once the row loses its Withdraw button (`lib/payouts/withdraw.test.ts`, real `MutationObserver`).
3. V63 (edited in place): the "untouched" CHECK of a WITHDRAWN row covers every finance field (reviewed, approved, second approval, paid, transfer reference, rejected and its reason, failed and its reason); a trigger forbids changing `withdrawn_at` once set.
4. The data export of a tutor includes `withdrawnAt`; `GET .../payout-terms` is rate limited (`tutoring-payout-read`, 120 per 10 minutes, fails closed, listed in `RateLimitCallersTest`).

## Not done / follow-ups

- The phone screens of payouts (the API is ready).
- The live check at 390 and 1440 px, both themes and languages, against a running API (nothing in the marketplace has been clicked through yet); the Amharic texts are a first draft
  and need native review.
- The transfer reference is shown to the tutor once PAID (it is the tutor's own payout; useful against a bank statement): confirm that is wanted.
- Payload budget: `npm run sizes -w school-web -- --check` passes with the existing budgets (the `payouts` namespace is part of the shared catalog; no budget was raised).

## Checks run

Backend: `PayoutsTest` (8), `PayoutConcurrencyTest`, `MarketplaceReportsTest`, `ModularityTest`, `MessagesTest`, `RateLimitCallersTest`, `AppendOnlyTablesTest` and the full `AuthorizationMatrixTest` (1,175 cases) pass; `openapi:export`, `codegen` and `authz:matrix` regenerated. Web: `npm run lint`, `tsc --noEmit`, the whole vitest suite (311 files), `packages/i18n` tests and `npm run build -w school-web` pass.
