import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { pyk } from "@/lib/payouts/queries";
import type { Payout, PayoutAccount, PayoutMethod, PayoutTerms } from "@/lib/payouts/types";
import { metaQuery } from "@/lib/meta-query";
import { AccountDialog } from "./account-dialog";
import { AccountsCard } from "./accounts-card";
import { PayoutsPanel } from "./payouts-panel";
import { RequestCard } from "./request-card";

vi.mock("@/components/calendar-preference", () => ({ useFormatDate: () => (date: string) => date, useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"] }) }));
vi.mock("@/components/display-context", () => ({
  useDisplayPlace: () => ({ countryCode: "KE", timeZone: "Africa/Nairobi", defaultCalendar: "gregorian", calendars: ["gregorian"], languageCodes: ["sw"], defaultLanguageCode: "sw", phoneCountryCode: "+254" }),
}));
// A dialog's content is drawn in a portal that a static render does not reach: its form is drawn in place.
vi.mock("@/components/school/form-dialog", () => ({
  FormDialog: ({ title, error, children }: { title: string; error?: string | null; children: React.ReactNode }) => (
    <form aria-label={title} data-testid="dialog">
      {children}
      {error ? <p role="alert">{error}</p> : null}
    </form>
  ),
}));

const en = messages.en;
const esc = (text: string) => text.replace(/'/g, "&#x27;");

function render(node: React.ReactNode, seed?: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(metaQuery.queryKey, {
    apiVersion: "v1",
    emailDeliveryAvailable: true,
    buildVersion: "t",
    defaultCountry: "KE",
    serverTime: "2026-12-10T00:00:00Z",
    service: "api",
    supportedLocales: ["en"],
    countries: [{ code: "KE", name: "Kenya", phoneCountryCode: "+254", defaultTimezone: "Africa/Nairobi", defaultLanguageCode: "sw", defaultCalendarCode: "GREGORIAN", currencyCode: "KES", languageCodes: ["sw"], calendarCodes: ["GREGORIAN"] }],
  });
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const infinite = <T,>(items: T[]) => ({ pages: [{ items }], pageParams: [undefined] });
const problem = (status: number, detail: string) => new ApiRequestError(status, { type: "about:blank", title: "x", detail, status } as never);

const terms = (over: Partial<PayoutTerms> = {}): PayoutTerms => ({ countryCode: "KE", currencyCode: "KES", minimumMinor: 100000, availableMinor: 500000, ...over });
const account = (over: Partial<PayoutAccount> = {}): PayoutAccount =>
  ({ id: "a1", tutorId: "t", methodCode: "TEST_BANK", methodName: "Test Bank", kind: "BANK", countryCode: "KE", holderName: "Amina Wanjiru", accountMasked: "****4321", status: "VERIFIED", removed: false, ...over }) as PayoutAccount;
const payout = (over: Partial<Payout> = {}): Payout =>
  ({ id: "p1", tutorId: "t", accountId: "a1", accountMasked: "****4321", methodName: "Test Bank", countryCode: "KE", amountMinor: 200000, currencyCode: "KES", status: "REQUESTED", secondApprovalRequired: false, requestedAt: "2026-12-11T09:00:00.000Z", ...over }) as Payout;
const method: PayoutMethod = { code: "TEST_BANK", countryCode: "KE", kind: "BANK", name: "Test Bank", accountPattern: "^[0-9]{10,16}$", enabled: true, sortOrder: 0 };

const seedPanel = (opts: { terms?: PayoutTerms; accounts?: PayoutAccount[]; payouts?: Payout[] } = {}) => (client: QueryClient) => {
  client.setQueryData(pyk.terms, opts.terms ?? terms());
  client.setQueryData(pyk.accounts, opts.accounts ?? [account()]);
  client.setQueryData(pyk.requests, infinite(opts.payouts ?? []));
  client.setQueryData(pyk.methods, [method]);
};

describe("the request form", () => {
  it("shows the country's currency, the minimum and what is available, and the verified account to pay into", () => {
    const html = render(<PayoutsPanel />, seedPanel());
    expect(html).toContain('data-testid="request-currency"');
    expect(html).toMatch(/data-testid="request-currency"[^>]*>.*KES/);
    expect(html).toContain("1,000.00");
    expect(html).toContain("5,000.00");
    expect(html).toContain('data-testid="request-account"');
    expect(html).toContain('data-testid="request-amount"');
    expect(html).toContain(esc(en.payouts.request.submit));
    expect(html).toContain('autoComplete="off"');
    expect(html).not.toContain("payout-request-blocked");
  });

  it("is not offered while a request is open, and says why", () => {
    const html = render(<PayoutsPanel />, seedPanel({ payouts: [payout()] }));
    expect(html).toContain('data-state="open"');
    expect(html).toContain(esc(en.payouts.request.blocked.open));
    expect(html).not.toContain('data-testid="request-send"');
    expect(html).toContain('data-testid="payout-request-open"');
  });

  it("is not offered without a verified account, and says what to do", () => {
    for (const accounts of [[], [account({ status: "UNVERIFIED" })], [account({ status: "REJECTED", rejectReasonCode: "NAME_MISMATCH" })]]) {
      const html = render(<PayoutsPanel />, seedPanel({ accounts }));
      expect(html).toContain('data-state="noAccount"');
      expect(html).toContain(esc(en.payouts.request.blocked.noAccount));
      expect(html).not.toContain('data-testid="request-send"');
    }
  });

  it("says how much is needed when there is too little, with the amounts the API sent", () => {
    const html = render(<PayoutsPanel />, seedPanel({ terms: terms({ availableMinor: 60000 }) }));
    expect(html).toContain('data-state="notEnough"');
    expect(html).toContain("1,000.00");
    expect(html).toContain("600.00");
    expect(html).not.toContain('data-testid="request-send"');
    // a negative balance after a refund is available 0: also "not enough"
    expect(render(<PayoutsPanel />, seedPanel({ terms: terms({ availableMinor: 0 }) }))).toContain('data-state="notEnough"');
  });

  it("shows the API's own sentence when the figures cannot be loaded", () => {
    const html = render(<RequestCard open={undefined} />, (client) => {
      client.getQueryCache().build(client, { queryKey: pyk.terms }).setState({ status: "error", fetchStatus: "idle", error: problem(503, "Payouts are unavailable right now."), errorUpdateCount: 1 });
      client.setQueryData(pyk.accounts, [account()]);
    });
    expect(html).toContain("Payouts are unavailable right now.");
    expect(html).not.toContain('data-testid="request-send"');
  });

  it("asks nothing before the terms are known", () => {
    const html = render(<RequestCard open={undefined} />);
    expect(html).not.toContain('data-testid="request-send"');
    expect(html).toContain('role="status"');
  });
});

describe("my payout requests", () => {
  it("shows each request with its state in words and a timeline", () => {
    const html = render(<PayoutsPanel />, seedPanel({ payouts: [payout({ id: "p1" }), payout({ id: "p2", status: "PAID", paidAt: "2026-12-12T09:00:00.000Z", approvedAt: "2026-12-11T10:00:00.000Z", transferReference: "TRX-42" })] }));
    expect(html.match(/data-testid="payout-row"/g)).toHaveLength(2);
    expect(html).toContain("2,000.00");
    expect(html).toContain(esc(en.payouts.summary.requested));
    expect(html).toContain(esc(en.payouts.summary.paid));
    expect(html).toContain("Test Bank ****4321");
    expect(html).toContain("TRX-42");
    expect(html).toContain('data-step="requested"');
    expect(html).toContain('data-step="approved"');
    expect(html).toContain("December 11, 2026");
  });

  it("offers Withdraw for a request that is only requested and for no other", () => {
    const statuses = ["UNDER_REVIEW", "APPROVED", "PAID", "REJECTED", "FAILED", "WITHDRAWN"] as const;
    const only = render(<PayoutsPanel />, seedPanel({ payouts: [payout()] }));
    expect(only.match(/data-testid="withdraw-payout"/g)).toHaveLength(1);
    expect(only).toContain(esc(en.payouts.withdraw.button));
    for (const status of statuses) {
      expect(render(<PayoutsPanel />, seedPanel({ payouts: [payout({ status })] })), status).not.toContain('data-testid="withdraw-payout"');
    }
  });

  it("explains a declined request and a transfer that came back with the catalog's words", () => {
    const rejected = render(<PayoutsPanel />, seedPanel({ payouts: [payout({ status: "REJECTED", rejectedAt: "2026-12-11T12:00:00.000Z", rejectReasonCode: "BALANCE_CHANGED" })] }));
    expect(rejected).toContain(esc(en.payouts.rejectReason.BALANCE_CHANGED));
    expect(rejected).toContain(esc(en.payouts.summary.rejected));
    const failed = render(<PayoutsPanel />, seedPanel({ payouts: [payout({ status: "FAILED", failedAt: "2026-12-13T12:00:00.000Z", failReasonCode: "WRONG_ACCOUNT", paidAt: "2026-12-12T12:00:00.000Z" })] }));
    expect(failed).toContain(esc(en.payouts.failReason.WRONG_ACCOUNT));
    expect(failed).toContain(esc(en.payouts.summary.failed));
    // a reason the catalog does not know reads as "no reason is given", never the raw code
    const unknown = render(<PayoutsPanel />, seedPanel({ payouts: [payout({ status: "REJECTED", rejectedAt: "2026-12-11T12:00:00.000Z", rejectReasonCode: "BRAND_NEW_CODE" })] }));
    expect(unknown).toContain(esc(en.payouts.rejectReason.OTHER));
    expect(unknown).not.toContain("BRAND_NEW_CODE");
  });

  it("says a withdrawn request was taken back by the tutor, and that a second person still has to approve a large one", () => {
    const withdrawn = render(<PayoutsPanel />, seedPanel({ payouts: [payout({ status: "WITHDRAWN", withdrawnAt: "2026-12-11T09:30:00.000Z" })] }));
    expect(withdrawn).toContain(esc(en.payouts.summary.withdrawn));
    expect(withdrawn).toContain(esc(en.payouts.status.WITHDRAWN));
    const second = render(<PayoutsPanel />, seedPanel({ payouts: [payout({ status: "UNDER_REVIEW", secondApprovalRequired: true, approvedAt: "2026-12-11T10:00:00.000Z" })] }));
    expect(second).toContain(esc(en.payouts.summary.underReviewSecond));
  });

  it("says there are none when there are none, and never shows who at finance acted", () => {
    const html = render(<PayoutsPanel />, seedPanel());
    expect(html).toContain(esc(en.payouts.requests.empty));
    const row = render(<PayoutsPanel />, seedPanel({ payouts: [payout({ status: "PAID", approvedBy: "11111111-1111-4111-8111-111111111111", paidBy: "22222222-2222-4222-8222-222222222222", paidAt: "2026-12-12T09:00:00.000Z", transferReference: "R-1" })] }));
    expect(row).not.toContain("11111111-1111-4111-8111-111111111111");
    expect(row).not.toContain("22222222-2222-4222-8222-222222222222");
  });
});

describe("payout accounts", () => {
  it("shows the number masked, the holder, and what each status means", () => {
    const html = render(<AccountsCard />, (client) => {
      client.setQueryData(pyk.accounts, [
        account({ id: "a1", status: "VERIFIED" }),
        account({ id: "a2", status: "UNVERIFIED", accountMasked: "****1111" }),
        account({ id: "a3", status: "REJECTED", accountMasked: "****2222", rejectReasonCode: "NAME_MISMATCH" }),
      ]);
    });
    expect(html.match(/data-testid="payout-account"/g)).toHaveLength(3);
    expect(html).toContain("****4321");
    expect(html).toContain("****1111");
    expect(html).toContain("Amina Wanjiru");
    expect(html).toContain(esc(en.payouts.accountStatus.VERIFIED.meaning));
    expect(html).toContain(esc(en.payouts.accountStatus.UNVERIFIED.meaning));
    expect(html).toContain(esc(en.payouts.accountStatus.REJECTED.meaning));
    expect(html).toContain(esc(en.payouts.accountReject.NAME_MISMATCH));
    expect(html.match(/data-testid="remove-account"/g)).toHaveLength(3);
    expect(html).toContain('data-testid="add-account"');
  });

  it("does not show a removed account, and says what to do when there is none", () => {
    const html = render(<AccountsCard />, (client) => client.setQueryData(pyk.accounts, [account({ removed: true })]));
    expect(html).not.toContain("payout-account\"");
    expect(html).toContain(esc(en.payouts.accounts.empty));
    expect(html).toContain('data-testid="add-account"');
  });

  it("shows a failed load in the API's words with a retry", () => {
    const html = render(<AccountsCard />, (client) => {
      client.getQueryCache().build(client, { queryKey: pyk.accounts }).setState({ status: "error", fetchStatus: "idle", error: problem(503, "Accounts are unavailable right now."), errorUpdateCount: 1 });
    });
    expect(html).toContain("Accounts are unavailable right now.");
    expect(html).toContain('role="alert"');
  });
});

describe("the add-account dialog", () => {
  it("asks for the bank or wallet, the holder and the number, and asks the browser not to remember the number", () => {
    const html = render(<AccountDialog onClose={() => undefined} />, seedPanel());
    expect(html).toContain('data-testid="account-method"');
    expect(html).toContain('data-testid="account-holder"');
    expect(html).toMatch(/<input[^>]*data-testid="account-number"/);
    const number = /<input[^>]*data-testid="account-number"[^>]*>|<input[^>]*autoComplete="off"[^>]*data-testid="account-number"[^>]*>/.exec(html)?.[0] ?? "";
    expect(number).toContain('autoComplete="off"');
    expect(number).toContain('autoCorrect="off"');
    expect(number).toContain('spellCheck="false"');
    expect(number).not.toContain('type="password"');
    expect(number).not.toContain("value=\"1");
    expect(html).toContain(esc(en.payouts.account.numberHint));
  });
});
