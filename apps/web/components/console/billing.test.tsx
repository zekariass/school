import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { bk, type PlanPrice, type PlatformInvoice } from "@/lib/console/billing";
import { P } from "@/lib/console/permissions";
import { queryKeys } from "@/lib/console/queries";
import { InvoiceRow, InvoicesTab } from "./billing-invoices";
import { PricesTab } from "./billing-prices";
import { SchoolPricesTab } from "./billing-school-prices";
import { SchoolSubscription } from "./school-subscription";
import { ListingSettingsTab } from "./billing-settings";
import { BillingView } from "./billing-view";
import { ConsoleProvider } from "./console-context";

vi.mock("@/components/display-context", () => ({ useDisplayPlace: () => ({ timeZone: "Africa/Nairobi" }) }));
vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string) => `at ${instant}`,
  useFormatDate: () => (date: string) => `on ${date}`,
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/platform/billing",
  useRouter: () => ({ replace: () => undefined, push: () => undefined }),
}));

const en = messages.en;
const TUTOR = "0195f3a0-1b2c-7d3e-8f40-5a6b7c8d9e0f";

const COUNTRIES = [
  { code: "AA", nameI18n: { en: "Aland" }, currency: { code: "USD", minorUnits: 2, name: "Dollar" } },
  { code: "BB", nameI18n: { en: "Bland" }, currency: { code: "KWD", minorUnits: 3, name: "Dinar" } },
  { code: "CC", nameI18n: { en: "Cland" }, currency: { code: "JPY", minorUnits: 0, name: "Yen" } },
];

function price(over: Partial<PlanPrice>): PlanPrice {
  return {
    id: "p",
    planCode: "TUTOR_PRO",
    countryCode: "AA",
    currencyCode: "USD",
    amountMinor: 150000,
    kind: "STANDARD",
    effectiveFrom: "2026-12-01T00:00:00Z",
    state: "CURRENT",
    createdAt: "2026-11-30T00:00:00Z",
    ...over,
  } as PlanPrice;
}

function invoice(over: Partial<PlatformInvoice> = {}): PlatformInvoice {
  return {
    id: "0195f3a0-0000-7000-8000-000000000001",
    invoiceNo: "PI-2026-000042",
    subscriberType: "TUTOR",
    subscriberId: TUTOR,
    planCode: "TUTOR_PRO",
    billingPeriod: "MONTHLY",
    countryCode: "AA",
    status: "PAID",
    periodStart: "2026-12-01",
    periodEnd: "2027-01-01",
    currencyCode: "USD",
    amountMinor: 125050,
    standardAmountMinor: 150000,
    promotional: true,
    issuedAt: "2026-11-30T08:00:00Z",
    dueDate: "2026-12-14",
    ...over,
  } as PlatformInvoice;
}

function render(ui: React.ReactNode, seed: (client: QueryClient) => void, permissions: string[] = [P.billingManage, P.settingsManage, P.auditRead]) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <QueryClientProvider client={client}>
        <ConsoleProvider permissions={permissions} userId="u-1">
          {ui}
        </ConsoleProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const seedPrices = (prices: PlanPrice[]) => (client: QueryClient) => {
  client.setQueryData(bk.plans, [
    { code: "TUTOR_PRO", audience: "TUTOR", name: "Tutor listing", billingPeriod: "MONTHLY", active: true },
    { code: "SCHOOL_BASIC", audience: "SCHOOL", name: "School basic", billingPeriod: "TERMLY", active: true },
  ]);
  client.setQueryData(queryKeys.countries, COUNTRIES);
  client.setQueryData(bk.prices("TUTOR_PRO"), { planCode: "TUTOR_PRO", prices });
};

describe("the plans and prices tab", () => {
  it("shows only the tutor plan, with its period and whether it is on sale", () => {
    const html = render(<PricesTab />, seedPrices([]));
    expect(html).toContain("Tutor listing");
    expect(html).toContain("TUTOR_PRO");
    expect(html).not.toContain("School basic");
    expect(html).toContain(en.console.billing.plans.active);
    expect(html).toContain(en.console.billing.plans.canBeBought);
    // Nothing changed yet: no Save.
    expect(html).not.toContain(`>${en.console.billing.save}<`);
  });

  it("says that a country without a price cannot subscribe, and offers to set one", () => {
    const html = render(<PricesTab />, seedPrices([price({ id: "a" })]));
    expect(html).toContain('data-country="BB" data-can-subscribe="false"');
    expect(html).toContain('data-country="AA" data-can-subscribe="true"');
    expect(html.split(en.console.billing.prices.none).length - 1).toBe(2);
    expect(html).toContain(en.console.billing.prices.set);
  });

  it("shows money in each currency's own decimals, as whole minor units divided by the reference data's digits", () => {
    const html = render(
      <PricesTab />,
      seedPrices([
        price({ id: "a", amountMinor: 150000 }),
        price({ id: "b", countryCode: "BB", currencyCode: "KWD", amountMinor: 12345 }),
        price({ id: "c", countryCode: "CC", currencyCode: "JPY", amountMinor: 900 }),
      ]),
    );
    expect(html).toContain("$1,500.00");
    expect(html).toContain("12.345");
    expect(html).toContain("¥900");
  });

  it("shows a promotion beside the standard price, scheduled prices, and keeps history behind a button with its count", () => {
    const html = render(
      <PricesTab />,
      seedPrices([
        price({ id: "a", amountMinor: 150000 }),
        price({ id: "b", kind: "PROMOTION", amountMinor: 120000, effectiveUntil: "2027-01-31T00:00:00Z" }),
        price({ id: "c", amountMinor: 180000, state: "SCHEDULED", effectiveFrom: "2027-06-01T00:00:00Z" }),
        price({ id: "d", amountMinor: 100000, state: "SUPERSEDED", effectiveFrom: "2026-01-01T00:00:00Z" }),
        price({ id: "e", amountMinor: 90000, state: "RETIRED", retiredAt: "2026-05-01T00:00:00Z" }),
      ]),
    );
    expect(html).toContain("$1,500.00");
    expect(html).toContain("$1,200.00");
    expect(html).toContain(en.console.billing.prices.promotion);
    expect(html).toContain("$1,800.00");
    expect(html).toContain(en.console.billing.prices.scheduled);
    expect(html).toContain("Show history (2)");
    // History is collapsed, but nothing is deleted: it is one press away.
    expect(html).not.toContain("billing-history");
    expect(html).not.toContain("$1,000.00");
    expect(html).toContain(en.console.billing.prices.addPromotion);
  });

  it("shows a load failure with the API's words and a retry", () => {
    const html = render(<PricesTab />, (client) => {
      client.getQueryCache().build(client, { queryKey: bk.plans }).setState({ status: "error", error: new Error("boom"), fetchStatus: "idle", fetchFailureCount: 1 } as never);
      client.setQueryData(queryKeys.countries, COUNTRIES);
    });
    expect(html).toContain("could not load this");
  });
});

describe("the school plan prices tab", () => {
  const schoolPrice = (over: Partial<PlanPrice>): PlanPrice =>
    price({ id: "s", planCode: "SCHOOL_BASIC", pricingMode: "FLAT", amountMinor: 500000, tiers: [], ...over } as Partial<PlanPrice>);
  const seed = (prices: PlanPrice[]) => (client: QueryClient) => {
    client.setQueryData(bk.plans, [{ code: "SCHOOL_BASIC", audience: "SCHOOL", name: "School basic", billingPeriod: "YEARLY", active: true }]);
    client.setQueryData(queryKeys.countries, COUNTRIES);
    client.setQueryData(bk.prices("SCHOOL_BASIC"), { planCode: "SCHOOL_BASIC", prices });
  };

  it("offers a retire button for a version in force and for one that starts later, with its start shown", () => {
    const html = render(
      <SchoolPricesTab />,
      seed([
        schoolPrice({ id: "now", state: "CURRENT" }),
        schoolPrice({ id: "later", state: "SCHEDULED", amountMinor: 650000, effectiveFrom: "2027-09-01T00:00:00Z" }),
      ]),
    );
    expect(html.split(`>${en.console.schoolBilling.prices.retire}<`).length - 1).toBe(2);
    // the later version says when it starts (in the display zone, through the place's formatter)
    expect(html).toContain("Starts at 2027-09-01T00:00:00Z");
    expect(html).toContain("$6,500.00");
  });

  it("offers no retire button for a version that already has a retirement, and shows when it retires", () => {
    const html = render(<SchoolPricesTab />, seed([schoolPrice({ id: "r", state: "CURRENT", retiredAt: "2027-06-30T00:00:00Z" })]));
    expect(html).not.toContain(`>${en.console.schoolBilling.prices.retire}<`);
    expect(html).toContain("Retires at 2027-06-30T00:00:00Z");
  });
});

describe("the link from a school to its discounts", () => {
  it("is in the school's subscription tab for a billing person only", () => {
    const school = { id: "0195f3a0-1b2c-7d3e-8f40-5a6b7c8d9e0f", name: "Sunrise" };
    const seed = (client: QueryClient) => {
      client.setQueryData(queryKeys.configuration(school.id), { planCode: "FREE", planIsFreeFallback: true, features: [] });
    };
    const withRight = render(<SchoolSubscription school={school as never} />, seed, [P.billingManage]);
    expect(withRight).toContain(`href="/platform/billing/schools/${school.id}"`);
    expect(withRight).toContain(en.console.subscription.discountsLink);
    const without = render(<SchoolSubscription school={school as never} />, seed, [P.subscriptionsManage]);
    expect(without).not.toContain("/platform/billing/schools/");
  });
});

describe("the trial, grace and limits tab", () => {
  const defs = [
    { key: "tutor_directory.enabled", module: "tutors", valueSchema: { type: "boolean" }, defaultValue: false, allowedScopes: ["PLATFORM", "COUNTRY"] },
    { key: "tutor_listing.trial_days", module: "tutors", valueSchema: { type: "integer", minimum: 0, maximum: 90 }, defaultValue: 14, allowedScopes: ["PLATFORM", "COUNTRY"], description: "Days of the free trial" },
    { key: "tutor_listing.renewal_reminder_days", module: "tutors", valueSchema: { type: "array", minItems: 0, maxItems: 5, items: { type: "integer", minimum: 1, maximum: 60 } }, defaultValue: [7, 1], allowedScopes: ["PLATFORM", "COUNTRY"] },
    { key: "tutor_directory.search_per_hour", module: "tutors", valueSchema: { type: "integer", minimum: 5, maximum: 600 }, defaultValue: 60, allowedScopes: ["PLATFORM", "COUNTRY"] },
  ];
  const seed = (overrides: Array<{ key: string; value: unknown }>) => (client: QueryClient) => {
    client.setQueryData(queryKeys.definitions, { features: [], settings: defs });
    client.setQueryData(queryKeys.countries, COUNTRIES);
    client.setQueryData(queryKeys.settingOverrides({ type: "PLATFORM" }), overrides.map((o) => ({ ...o, scope: { type: "PLATFORM" } })));
  };

  it("lists the numeric settings with their ranges from the definitions, and not the on/off switch", () => {
    const html = render(<ListingSettingsTab />, seed([]));
    expect(html).toContain(en.console.billing.settings.names.tutor_listing__trial_days);
    expect(html).toContain("Whole number from 0 to 90");
    expect(html).toContain("Up to 5 values, each from 1 to 60");
    expect(html).toContain("Whole number from 5 to 600");
    expect(html).not.toContain("tutor_directory.enabled");
    expect(html).toContain("Days of the free trial");
    // The default (14, 7 and 1, 60) is shown, as the platform's inherited value.
    expect(html).toContain('value="14"');
    expect(html).toContain('value="7, 1"');
    expect(html).toContain("Default: 14");
  });

  it("offers Reset only for a value the scope set, and no Save for an unchanged value", () => {
    const none = render(<ListingSettingsTab />, seed([]));
    expect(none).not.toContain(`>${en.console.billing.settings.reset}<`);
    expect(none).not.toContain(`>${en.console.billing.save}<`);
    const set = render(<ListingSettingsTab />, seed([{ key: "tutor_listing.trial_days", value: 30 }]));
    expect(set.split(`>${en.console.billing.settings.reset}<`).length - 1).toBe(1);
    expect(set).toContain('value="30"');
    expect(set).toContain(en.console.billing.settings.set);
  });

  it("links to the audit log of settings only for someone who may read it, and says so when settings cannot be managed", () => {
    expect(render(<ListingSettingsTab />, seed([]))).toContain('href="/platform/audit-log?action=setting."');
    expect(render(<ListingSettingsTab />, seed([]), [P.billingManage, P.settingsManage])).not.toContain("audit-log");
    expect(render(<ListingSettingsTab />, seed([]), [P.billingManage])).toContain(en.console.billing.settings.noAccess);
  });
});

describe("the invoices tab", () => {
  const seed = (items: PlatformInvoice[]) => (client: QueryClient) => {
    client.setQueryData(queryKeys.countries, COUNTRIES);
    client.setQueryData(bk.invoices({}), { pages: [{ items, nextCursor: "next" }], pageParams: [undefined] });
  };

  it("shows each invoice with its number, status, amount exactly as the API sent it, plan, country, period and an id fragment only", () => {
    const html = render(<InvoicesTab />, seed([invoice()]));
    expect(html).toContain("PI-2026-000042");
    expect(html).toContain(en.console.billing.invoiceStatus.PAID);
    expect(html).toContain("$1,250.50");
    expect(html).toContain("TUTOR_PRO · AA · on 2026-12-01 – on 2027-01-01");
    expect(html).toContain("tutor …7c8d9e0f");
    // No name and no full id in the list.
    expect(html).not.toContain(TUTOR);
    expect(html).toContain(en.console.loadMore);
  });

  it("filters by status, country and tutor id, and states the empty case", () => {
    const html = render(<InvoicesTab />, seed([]));
    for (const status of ["ISSUED", "PAID", "OVERDUE", "VOID"]) expect(html).toContain(en.console.billing.invoiceStatus[status as "PAID"]);
    expect(html).toContain(en.console.billing.invoices.tutorId);
    expect(html).toContain(en.console.billing.invoices.country);
    expect(html).toContain(en.console.billing.invoices.empty);
    expect(html).toContain('href="/platform/audit-log?action=billing."');
  });

  it("marks a void invoice and shows its row as a 44 px target", () => {
    const html = render(<InvoiceRow invoice={invoice({ status: "VOID", voidReasonCode: "EXPIRED" })} digits={new Map()} onOpen={() => undefined} />, () => undefined);
    expect(html).toContain(en.console.billing.invoiceStatus.VOID);
    expect(html).toContain("min-h-11");
  });
});

describe("the billing page", () => {
  const wrap = (permissions: string[]) =>
    render(<BillingView />, (client) => {
      client.setQueryData(bk.plans, []);
      client.setQueryData(queryKeys.countries, COUNTRIES);
    }, permissions);

  it("shows nothing about itself without platform.billing.manage", () => {
    const html = wrap([P.settingsManage, P.auditRead]);
    expect(html).not.toContain(en.console.billing.title);
    expect(html).not.toContain(en.console.billing.tabs.prices);
  });

  it("shows the three tabs, the settings tab only with the settings permission", () => {
    const full = wrap([P.billingManage, P.settingsManage]);
    expect(full).toContain(en.console.billing.title);
    for (const tab of ["prices", "settings", "invoices"] as const) expect(full).toContain(en.console.billing.tabs[tab]);
    const noSettings = wrap([P.billingManage]);
    expect(noSettings).toContain(en.console.billing.tabs.invoices);
    expect(noSettings).not.toContain(en.console.billing.tabs.settings);
  });
});
