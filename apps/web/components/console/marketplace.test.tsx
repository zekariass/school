import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import type { components } from "@school/api-client";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { mk, type ListingRun, type Payout, type PayoutAccount, type TutoringReport } from "@/lib/console/marketplace";
import { P } from "@/lib/console/permissions";
import { queryKeys } from "@/lib/console/queries";
import { ConsoleProvider } from "./console-context";
import { GroupSections, HomeRequestRow, MarketplaceClassesView } from "./marketplace-classes";
import { MarketplaceOverview } from "./marketplace-overview";
import { AccountNumberReveal, AccountRow, PayoutRequests, PayoutRow } from "./marketplace-payouts";
import { MarketplaceReportsView, ReportBody } from "./marketplace-reports";
import { FloorResult, SettingGroups } from "./marketplace-settings";
import { MarketplaceSubscriptionsView, MarketplaceTutorHistory } from "./marketplace-subscriptions";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string) => `at ${instant}`,
  useFormatDate: () => (date: string) => `on ${date}`,
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"] }),
}));
vi.mock("@/components/display-context", () => ({
  useDisplayPlace: () => ({ countryCode: "KE", timeZone: "Africa/Nairobi", defaultCalendar: "gregorian", calendars: ["gregorian"], languageCodes: ["sw"], defaultLanguageCode: "sw", phoneCountryCode: "+254" }),
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/platform/marketplace/payouts",
  useRouter: () => ({ replace: () => undefined, push: () => undefined }),
}));

type Definition = components["schemas"]["SettingDefinitionResponse"];

const en = messages.en;
const m = en.console.marketplace;
const esc = (text: string) => text.replace(/&/g, "&amp;").replace(/'/g, "&#x27;").replace(/"/g, "&quot;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
const ME = "0195f3a0-0000-7000-8000-0000000000aa";
const TUTOR = "0195f3a0-1b2c-7d3e-8f40-5a6b7c8d9e0f";
const OTHER = "0195f3a0-0000-7000-8000-0000000000bb";
const ALL = [P.tutoringManage, P.tutoringFinance, P.settingsManage, P.billingManage, P.auditRead];

function render(node: React.ReactNode, seed: (client: QueryClient) => void = () => undefined, permissions: string[] = ALL) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false, retry: false } } });
  seed(client);
  const html = renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <QueryClientProvider client={client}>
        <ConsoleProvider permissions={permissions} userId={ME}>
          {node}
        </ConsoleProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
  return { html, client };
}
const infinite = <T,>(items: T[]) => ({ pages: [{ items }], pageParams: [undefined] });

describe("the frame and the landing page", () => {
  it("shows a tile only for the pages the person may open, and the related pages with their own permission", () => {
    const ops = render(<MarketplaceOverview />, undefined, [P.tutoringManage]).html;
    expect(ops).toContain('data-testid="marketplace-tile-subscriptions"');
    expect(ops).toContain('data-testid="marketplace-tile-classes"');
    expect(ops).not.toContain('data-testid="marketplace-tile-payouts"');
    expect(ops).not.toContain('data-testid="marketplace-tile-settings"');
    expect(ops).toContain('href="/platform/tutoring/bookings"');
    expect(ops).not.toContain('href="/platform/tutoring/refunds"');
    expect(ops).not.toContain('href="/platform/billing"');

    const all = render(<MarketplaceOverview />).html;
    for (const page of ["settings", "subscriptions", "payouts", "classes", "reports"]) expect(all).toContain(`data-testid="marketplace-tile-${page}"`);
    expect(all).toContain('href="/platform/tutoring/refunds"');
    expect(all).toContain('href="/platform/billing"');
  });

  it("is the page of an unknown address for anybody without operations or finance", () => {
    const html = render(<MarketplaceOverview />, undefined, [P.settingsManage, P.billingManage]).html;
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain("marketplace-tile");
  });

  it("marks the current page in the row of pages, with soft pills", () => {
    const html = render(<MarketplaceOverview />).html;
    expect(html).toMatch(/<a href="\/platform\/marketplace\/payouts" aria-current="page" class="[^"]*bg-primary-soft font-semibold text-brand/);
    expect(html).toContain(m.tabs.reports);
  });

  it("is the one way into the group classes: a link to the full list of weekly times, which links back", () => {
    const html = render(<MarketplaceClassesView />).html;
    expect(html).toContain('data-testid="all-weekly-times"');
    expect(html).toContain('href="/platform/tutoring/groups"');
    expect(html).toContain(esc(m.classes.allTimes));
  });

  it("keeps the payouts page from operations alone", () => {
    const html = render(<MarketplaceClassesView />, undefined, [P.tutoringFinance]).html;
    expect(html).toContain('data-testid="nothing-here"');
  });
});

// --- payouts --------------------------------------------------------------------------------------------------------

const payout = (over: Partial<Payout> = {}): Payout => ({
  id: "0195f3a0-0000-7000-8000-000000000001",
  tutorId: TUTOR,
  accountId: "0195f3a0-0000-7000-8000-000000000002",
  accountMasked: "••••6789",
  methodName: "Bank A",
  countryCode: "KE",
  amountMinor: 1250000,
  currencyCode: "KES",
  status: "REQUESTED",
  secondApprovalRequired: false,
  requestedAt: "2026-12-10T08:00:00Z",
  availableMinor: 300000,
  ...over,
});

describe("the payout queue", () => {
  it("lists requests with the amount in the currency's decimals, the masked account, what is still available and the steps", () => {
    const { html } = render(<PayoutRequests />, (c) => c.setQueryData(mk.payouts({ status: "REQUESTED" }), infinite([payout()])));
    expect(html.match(/data-testid="payout-row"/g)).toHaveLength(1);
    expect(html).toContain("12,500.00");
    expect(html).toContain("••••6789");
    expect(html).toContain('data-testid="payout-available"');
    expect(html).toContain("3,000.00");
    expect(html).toContain(`…${TUTOR.slice(-8)}`);
    expect(html).not.toContain(TUTOR);
    for (const step of ["review", "approve", "reject"]) expect(html).toContain(`data-testid="payout-${step}"`);
    expect(html).not.toContain('data-testid="payout-paid"');
    for (const status of ["REQUESTED", "UNDER_REVIEW", "APPROVED", "PAID", "REJECTED", "FAILED", "WITHDRAWN"]) expect(html).toContain(`data-testid="payout-filter-status-${status}"`);
  });

  it("says when nothing waits", () => {
    const { html } = render(<PayoutRequests />, (c) => c.setQueryData(mk.payouts({ status: "REQUESTED" }), infinite([])));
    expect(html).toContain(m.payouts.empty);
  });

  it("offers the second approval to a second person only, and never an approval of one's own payout", () => {
    const second = payout({ status: "UNDER_REVIEW", approvedBy: OTHER, approvedAt: "2026-12-10T09:00:00Z", secondApprovalRequired: true });
    const a = render(<PayoutRow payout={second} />).html;
    expect(a).toContain('data-testid="payout-secondApprove"');
    expect(a).toContain('data-testid="payout-second"');
    const mine = render(<PayoutRow payout={{ ...second, approvedBy: ME }} />).html;
    expect(mine).not.toContain('data-testid="payout-secondApprove"');
    expect(mine).toContain('data-testid="payout-reject"');
    const own = render(<PayoutRow payout={payout({ tutorId: ME })} />).html;
    expect(own).not.toContain('data-testid="payout-approve"');
    expect(own).not.toContain('data-testid="payout-review"');
  });

  it("records the transfer of an approved payout and marks a paid one as came back, showing the reference", () => {
    expect(render(<PayoutRow payout={payout({ status: "APPROVED" })} />).html).toContain('data-testid="payout-paid"');
    const paid = render(<PayoutRow payout={payout({ status: "PAID", transferReference: "TRX-44", paidAt: "2026-12-11T08:00:00Z" })} />).html;
    expect(paid).toContain('data-testid="payout-failed"');
    expect(paid).toContain("TRX-44");
    expect(paid).toContain(m.payouts.status.PAID);
  });
});

const account = (over: Partial<PayoutAccount> = {}): PayoutAccount => ({
  id: "0195f3a0-0000-7000-8000-000000000003",
  tutorId: TUTOR,
  methodCode: "BANK_A",
  methodName: "Bank A",
  kind: "BANK",
  countryCode: "KE",
  holderName: "A. Holder",
  accountMasked: "••••6789",
  status: "UNVERIFIED",
  createdAt: "2026-12-09T08:00:00Z",
  removed: false,
  ...over,
});

describe("the full number of a payout account", () => {
  it("is not read or rendered until the button is pressed, and is never in the query cache", () => {
    const { html, client } = render(<AccountRow account={account()} />);
    expect(html).toContain('data-testid="account-show"');
    expect(html).toContain(m.accounts.show);
    expect(html).toContain('data-testid="account-masked"');
    expect(html).not.toContain('data-testid="account-full-number"');
    expect(html).not.toContain('data-testid="account-hide"');
    // Nothing was asked for: no query holds a number, and no mutation ran.
    expect(client.getQueryCache().getAll().some((q) => JSON.stringify(q.queryKey).includes("number"))).toBe(false);
    expect(client.getMutationCache().getAll()).toHaveLength(0);
  });

  it("is offered only while the account is undecided", () => {
    expect(render(<AccountRow account={account({ status: "VERIFIED", verifiedAt: "2026-12-10T08:00:00Z" })} />).html).not.toContain('data-testid="account-reveal"');
    expect(render(<AccountRow account={account({ status: "REJECTED", rejectReasonCode: "NAME_MISMATCH" })} />).html).not.toContain('data-testid="account-reveal"');
    expect(render(<AccountRow account={account({ removed: true })} />).html).not.toContain('data-testid="account-reveal"');
    const undecided = render(<AccountRow account={account()} />).html;
    expect(undecided).toContain('data-testid="account-verify"');
    expect(undecided).toContain('data-testid="account-reject"');
  });

  it("says that the opening is recorded", () => {
    expect(render(<AccountNumberReveal accountId="a" />).html).toContain(esc(m.accounts.revealNote));
  });
});

// --- listing runs ---------------------------------------------------------------------------------------------------

const run = (over: Partial<ListingRun> = {}): ListingRun => ({
  subscriptionId: "0195f3a0-0000-7000-8000-000000000010",
  tutorId: TUTOR,
  countryCode: "KE",
  planCode: "TUTOR_PRO",
  status: "ACTIVE",
  periodStart: "2026-12-01T00:00:00Z",
  periodEnd: "2027-01-01T00:00:00Z",
  graceEndsAt: "2027-01-08T00:00:00Z",
  visibility: "VISIBLE",
  verificationStatus: "VERIFIED",
  ...over,
});

describe("the listing runs", () => {
  const seed = (items: ListingRun[]) => (c: QueryClient) => c.setQueryData(mk.runs({}), infinite(items));

  it("lists each tutor's run with ids, codes and dates, its directory visibility and a link to the history", () => {
    const { html } = render(<MarketplaceSubscriptionsView />, seed([run(), run({ subscriptionId: "s2", status: "SUSPENDED", visibility: "SUSPENDED" })]));
    expect(html.match(/data-testid="listing-run"/g)).toHaveLength(2);
    expect(html).toContain(`href="/platform/marketplace/subscriptions/${TUTOR}"`);
    expect(html).toContain(m.subscriptions.visibility.VISIBLE);
    expect(html).toContain(m.subscriptions.status.SUSPENDED);
    expect(html).toContain(en.tutors.status.verification.VERIFIED);
    expect(html).toContain("at 2027-01-01T00:00:00Z");
    expect(html).toContain('data-testid="renewal-manual"');
  });

  it("offers operations extend and suspend on a live run and reinstate on a suspended one", () => {
    const { html } = render(<MarketplaceSubscriptionsView />, seed([run(), run({ subscriptionId: "s2", status: "SUSPENDED" })]));
    expect(html.match(/data-testid="run-extend"/g)).toHaveLength(1);
    expect(html.match(/data-testid="run-suspend"/g)).toHaveLength(1);
    expect(html.match(/data-testid="run-reinstate"/g)).toHaveLength(1);
  });

  it("lets finance read without acting", () => {
    const { html } = render(<MarketplaceSubscriptionsView />, seed([run(), run({ subscriptionId: "s2", status: "SUSPENDED" })]), [P.tutoringFinance]);
    expect(html).toContain('data-testid="listing-run"');
    expect(html).not.toContain('data-testid="run-extend"');
    expect(html).not.toContain('data-testid="run-reinstate"');
  });

  it("shows a tutor's history: runs, the acts with their reason and note as plain text, and the invoices", () => {
    const { html } = render(<MarketplaceTutorHistory tutorId={TUTOR} />, (c) =>
      c.setQueryData(mk.history(TUTOR), {
        tutorId: TUTOR,
        runs: [run()],
        actions: [
          {
            id: "x",
            subscriptionId: "s",
            action: "EXTEND",
            reasonCode: "SERVICE_OUTAGE",
            note: "Outage <b>day</b>",
            days: 3,
            statusBefore: "PAST_DUE",
            statusAfter: "ACTIVE",
            periodEndBefore: "2026-12-01T00:00:00Z",
            periodEndAfter: "2026-12-04T00:00:00Z",
            actedBy: OTHER,
            actedAt: "2026-12-02T00:00:00Z",
          },
        ],
        invoices: [
          {
            id: "i",
            invoiceNo: "PI-2026-000042",
            subscriberType: "TUTOR",
            planCode: "TUTOR_PRO",
            billingPeriod: "MONTHLY",
            countryCode: "KE",
            status: "PAID",
            periodStart: "2026-12-01",
            periodEnd: "2027-01-01",
            currencyCode: "KES",
            amountMinor: 150000,
            issuedAt: "2026-11-30T08:00:00Z",
            dueDate: "2026-12-14",
          },
        ],
      }),
    );
    expect(html).toContain(m.history.action.EXTEND);
    expect(html).toContain(m.subscriptions.reasons.SERVICE_OUTAGE);
    expect(html).toContain("Outage &lt;b&gt;day&lt;/b&gt;");
    expect(html).toContain("PI-2026-000042");
    expect(html).toContain("1,500.00");
    expect(html).toContain('data-testid="listing-run"');
    // The history's own runs do not link to themselves.
    expect(html).not.toContain('data-testid="run-history-link"');
  });
});

// --- classes --------------------------------------------------------------------------------------------------------

describe("group classes and home requests", () => {
  it("lists weekly times with day and time in their own zone, places and money, and offers a cancellation", () => {
    const { html } = render(<GroupSections />, (c) =>
      c.setQueryData(
        mk.sections({}),
        infinite([
          { id: "0195f3a0-0000-7000-8000-000000000020", tutorId: TUTOR, countryCode: "KE", dayOfWeek: 1, startTime: "16:00:00", timeZone: "Africa/Nairobi", status: "OPEN", seatsTaken: 3, minLearners: 2, maxLearners: 8, pricePerSessionMinor: 50000, currencyCode: "KES", sessionCount: 6, firstSessionOn: "2026-12-14" },
          { id: "0195f3a0-0000-7000-8000-000000000021", tutorId: TUTOR, status: "CANCELLED" },
        ]),
      ),
    );
    expect(html.match(/data-testid="group-section"/g)).toHaveLength(2);
    expect(html).toContain("Monday at 16:00 (Africa/Nairobi)");
    expect(html).toContain("500.00");
    expect(html).toContain("on 2026-12-14");
    expect(html).toContain(m.classes.sectionStatus.OPEN);
    expect(html.match(/data-testid="section-cancel"/g)).toHaveLength(1);
    // The details (sessions, enrolments) are read only when asked for.
    expect(html).not.toContain('data-testid="section-detail"');
  });

  it("shows a home request by ids, codes and times only", () => {
    const html = render(
      <HomeRequestRow
        request={{ id: "0195f3a0-0000-7000-8000-000000000030", tutorId: TUTOR, requestedBy: OTHER, countryCode: "KE", status: "DECLINED", reasonCode: "OUTSIDE_AREA", createdAt: "2026-12-01T08:00:00Z", closedAt: "2026-12-02T08:00:00Z", closedBy: "TUTOR" }}
      />,
    ).html;
    expect(html).toContain(en.home.status.DECLINED);
    expect(html).toContain(en.home.reasons.OUTSIDE_AREA);
    expect(html).toContain(`…${OTHER.slice(-8)}`);
    expect(html).not.toContain(OTHER);
  });
});

// --- settings -------------------------------------------------------------------------------------------------------

const def = (key: string, valueSchema: unknown, defaultValue: unknown, allowedScopes: Definition["allowedScopes"] = ["PLATFORM", "COUNTRY"]): Definition =>
  ({ key, module: "tutoring", valueSchema, defaultValue, allowedScopes, description: `About ${key}` }) as Definition;

const DEFINITIONS = {
  features: [],
  settings: [
    def("tutoring.enabled", { type: "boolean" }, false),
    def("tutoring.commission_enabled", { type: "boolean" }, true),
    def("tutoring.commission_bps", { type: "integer", minimum: 0, maximum: 5000 }, 1500),
    def("classroom.cost.fx.KES", { type: ["number", "null"], minimum: 0.000001, maximum: 1000000000 }, null, ["PLATFORM"]),
    def("tutor_listing.mode", { type: "string", enum: ["FREE", "PAID"] }, "PAID"),
    def("tutor_listing.trial_days", { type: "integer", minimum: 0, maximum: 90 }, 14),
    def("tutoring.payout_min_minor", { type: "integer", minimum: 0, maximum: 1000000000000 }, 10000),
    def("tutoring.durations", { type: "array", minItems: 1, maxItems: 8, items: { type: "integer", minimum: 5, maximum: 480 } }, [30, 60]),
  ],
};

describe("the marketplace settings", () => {
  const seed = (own: { key: string; value: unknown }[] = []) => (c: QueryClient) => {
    c.setQueryData(queryKeys.definitions, DEFINITIONS);
    c.setQueryData(queryKeys.settingOverrides({ type: "PLATFORM" }), own);
  };

  it("groups the keys into sections with their own titles, and puts every defined key in one", () => {
    const { html } = render(<SettingGroups scope={{ type: "PLATFORM" }} />, seed());
    for (const id of ["commission", "listing", "money", "lessons", "switches"] as const) {
      expect(html).toContain(`data-testid="market-group-${id}"`);
      expect(html).toContain(esc(m.settings.groups[id].title));
    }
    expect(html.match(/data-testid="market-setting"/g)).toHaveLength(DEFINITIONS.settings.length);
    expect(html).toMatch(/data-key="classroom.cost.fx.KES" data-group="commission"/);
    expect(html).toMatch(/data-key="tutoring.payout_min_minor" data-group="money"/);
    expect(html).toContain("Exchange rate of KES");
    expect(html).toContain(m.settings.names.tutoring__commission_bps.replace(/'/g, "&#x27;"));
  });

  it("states that renewal is manual and never automatic, and links to the plan prices", () => {
    const { html } = render(<SettingGroups scope={{ type: "PLATFORM" }} />, seed());
    expect(html).toContain('data-testid="market-renewal-statement"');
    expect(html).toContain(esc(m.settings.renewalStatement));
    expect(html).toContain('href="/platform/billing"');
    const noBilling = render(<SettingGroups scope={{ type: "PLATFORM" }} />, seed(), [P.tutoringFinance, P.settingsManage]).html;
    expect(noBilling).toContain(esc(m.settings.renewalStatement));
    expect(noBilling).not.toContain('href="/platform/billing"');
  });

  it("shows the floor and ceiling from the definition, what is set here and what is a default", () => {
    const { html } = render(<SettingGroups scope={{ type: "PLATFORM" }} />, seed([{ key: "tutoring.commission_bps", value: 1200 }]));
    expect(html).toContain(en.console.billing.settings.range.replace("{min}", "0").replace("{max}", "5000"));
    expect(html).toContain('value="1200"');
    expect(html).toContain(en.console.billing.settings.set);
    expect(html).toContain(en.console.billing.settings.inheritsDefault);
    // An exchange rate may be left empty.
    expect(html).toContain(esc(m.settings.emptyIsUnset));
  });

  it("leaves out what a country cannot set, and shows what it inherits from the platform", () => {
    const { html } = render(<SettingGroups scope={{ type: "COUNTRY", countryCode: "KE" }} />, (c) => {
      c.setQueryData(queryKeys.definitions, DEFINITIONS);
      c.setQueryData(queryKeys.settingOverrides({ type: "COUNTRY", countryCode: "KE" }), []);
      c.setQueryData(queryKeys.settingOverrides({ type: "PLATFORM" }), [{ key: "tutoring.commission_bps", value: 1000 }]);
    });
    expect(html).not.toContain('data-key="classroom.cost.fx.KES"');
    expect(html).toContain(en.console.billing.settings.inheritsPlatform);
    expect(html).toContain('value="1000"');
  });

  it("offers the price-floor sample under the commission, with the lesson lengths of the settings", () => {
    const { html } = render(<SettingGroups scope={{ type: "PLATFORM" }} />, seed());
    expect(html).toContain('data-testid="price-floor"');
    expect(html).toContain(esc(m.floor.calculate));
  });

  it("shows the floor in the country's currency, or why there is none, with its inputs", () => {
    const floor = render(
      <FloorResult
        preview={{ countryCode: "KE", currencyCode: "KES", minorUnits: 2, mediaFormat: "VIDEO", minutes: 60, payingLearners: 1, ratePerMinuteMicro: 2000, safetyFactorPct: 150, commissionBps: 1500, commissionEnabled: true, costCurrency: "USD", exchangeRate: 130.5, costMicro: 360000, floorMinor: 31320 }}
      />,
    ).html;
    expect(floor).toContain('data-testid="price-floor-amount"');
    expect(floor).toContain("313.20");
    expect(floor).toContain("$0.002");
    expect(floor).toContain("15 %");
    const none = render(<FloorResult preview={{ countryCode: "KE", currencyCode: "KES", unavailableReason: "FX_RATE_MISSING", commissionEnabled: true, commissionBps: 1500 }} />).html;
    expect(none).toContain(esc(m.floor.unavailable.FX_RATE_MISSING));
    expect(none).not.toContain('data-testid="price-floor-amount"');
  });
});

// --- report ---------------------------------------------------------------------------------------------------------

const REPORT: TutoringReport = {
  from: "2026-11-01",
  to: "2026-11-30",
  generatedAt: "2026-12-01T00:00:00Z",
  visibleListings: 42,
  processingCostBps: 250,
  counts: [
    { metric: "marketplace.tutors.registered", count: 7 },
    { metric: "marketplace.runs.status", dimension: "ACTIVE", count: 20 },
    { metric: "marketplace.classroom.seconds", dimension: "INDIVIDUAL_VIDEO", count: 10, sum: 36000 },
  ],
  money: [
    { currencyCode: "KES", familyPaymentsCount: 3, familyPaymentsMinor: 750000, commissionMinor: 112500, providerCostEstimatedMinor: 1000, contributionMinor: 111500, exchangeRate: 130.5 },
    { currencyCode: "ETB", familyPaymentsCount: 1, familyPaymentsMinor: 50000, commissionMinor: 7500 },
  ],
  classroom: { costCurrency: "USD", estimatedCostMicro: 1_200_000, reconciledCostMicro: 0, includedMinutesVideo: 10000, includedMinutesAudio: 10000 },
};

describe("the marketplace report", () => {
  it("asks for nothing until the person shows it, and offers the CSV", () => {
    const { html, client } = render(<MarketplaceReportsView />);
    expect(html).toContain(esc(m.reports.pick));
    expect(html).toContain('data-testid="report-csv"');
    expect(html).toContain('data-testid="report-from"');
    expect(client.getQueryCache().getAll().filter((q) => q.queryKey[0] === "marketplace" && q.state.fetchStatus === "fetching")).toHaveLength(0);
  });

  it("shows the key counts as tiles, classroom minutes, and money per currency, saying where no exchange rate is set", () => {
    const { html } = render(<ReportBody report={REPORT} />);
    expect(html).toContain('data-testid="report-visible"');
    expect(html).toMatch(/data-testid="report-tutorsRegistered">7</);
    expect(html).toContain(m.reports.classroom.INDIVIDUAL_VIDEO);
    expect(html).toContain("minutes: 600");
    expect(html).toContain(m.subscriptions.status.ACTIVE);
    expect(html.match(/data-testid="report-money"/g)).toHaveLength(2);
    expect(html).toContain("7,500.00");
    expect(html).toContain('data-testid="report-rate-missing"');
    expect(html).toContain(esc(m.reports.money.rateMissing.replace("{currency}", "ETB")));
    expect(html).toContain("$1.20");
  });
});
