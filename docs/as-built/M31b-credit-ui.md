**As built: M31b follow-up, the screens for using and returning a student's fee credit (8 December 2026, web and phone).** Follow-up 1 of `M31b-credit.md` (owner decision D47). Branch `m31b-credit-ui/screens`. Ships switched off with the `fees` feature. No backend, migration or generated-client change.

- **Web, school workspace:**
  - The credit panel of a student's statement shows the API's balance, what waits for a second person (`pendingMinor`) and what is free (`availableMinor`), the movements (all four kinds, linked to the use, the return and the invoice) and, for `school.fees.record`, "Pay from credit" and "Return to the family". The "not available yet" note is gone.
  - An open invoice offers "Pay from credit" to a bursar while the API says the student has credit free in its currency.
  - The use dialog: an open invoice and an amount. The return dialog: method, amount, day (the school's), reference (required unless cash). Both send an `Idempotency-Key`; nothing moves until a second person decides.
  - A new section `/s/{slug}/fees/credit` (tab "Credit", `school.fees.read`): uses and returns, opening on the waiting ones; filter by status and by student (`?studentId=`, `?view=returns`: ids and codes only).
  - `/fees/credit/applications/{id}` and `/fees/credit/returns/{id}`: approve or verify, reject, void (a reason code with no default), the single-person flag.
- **Web, guardian:** `/family/fees/credits` and `/family/fees/credits/{studentId}` (balance and movements, nothing to act on), reached from the fees page when the API sends a credit, and from the notices (`/fees/credits/{studentId}` in `lib/notifications/deep-link.ts`).
- **Phone, guardian:** `/fees/credits` (`?studentId=`), reached from the fees screen when the API sends a credit and from the notices (`lib/notifications/routes.ts`). View only; memory only under the `fees` query root.
- **Rules (added by the implementer):**
  - No amount, balance or allocation is computed on a client. What is typed becomes minor units (`parseMoney`); whether it fits is the API's answer, shown in its words (`fee.second_person_required` with the existing help line, `fee.credit_insufficient`, `fee.credit_more_than_open`, `fee.credit_in_use`). The only comparison is "free is above zero", to offer a button.
  - Decisions follow the record's state and the viewer's permission; the two-person rule stays the API's. Decisions carry no `Idempotency-Key`; a ref guard (`use-once.ts`) stops a double click, and a refusal re-reads the fee data.
  - The reason lists offered are narrowed per flow (`lib/fees/credit.ts`): no "not returned" or "transfer failed" for a use, no "wrong invoice" for a return. The API accepts one list for both.
  - A reversal says which kind it takes back when that movement is among those sent.
- **Tests:** `apps/web/lib/fees/credit.test.ts`, credit cases in `components/fees/payments.test.tsx`, extended catalog and deep-link tests; on the phone extended keys, catalog and route tests (the existing privacy source scans cover the new files).
- **Not verified:** nothing was run in a browser, on a simulator or against a running API; no production web build. The Amharic texts need native-speaker review.
- **API gaps (follow-ups for part C):**
  1. Staff views name only who requested or recorded; who approved, verified, rejected or voided is an id.
  2. There is no list of students holding credit and a bursar cannot search students: credit is found through a statement or an invoice (the queue covers what waits).
  3. A student's credit movements carry the invoice's id but not its number (the guardian view has both).
  4. The invoice view does not say what is open less the waiting payments and uses, so the use dialog shows the invoice's balance and the API may answer `fee.credit_more_than_open`.
  5. `pendingMinor` and `availableMinor` are optional in the contract.
  6. No count of waiting uses and returns for a badge on the tab.
- **Conventions for `CLAUDE.md` (web and mobile, Fees paragraphs):** credit screens show the API's `balanceMinor`, `pendingMinor` and `availableMinor` and compute nothing; `Idempotency-Key` only on requesting a use and recording a return; the reference of a return lives in component state and TanStack memory only; guardians (web and phone) only look.
