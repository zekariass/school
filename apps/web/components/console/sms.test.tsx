import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { P } from "@/lib/console/permissions";
import { smk, type SmsAlert, type SmsCountry, type SmsOverview, type SmsProvider, type SmsSummary } from "@/lib/console/sms";
import { ConsoleProvider } from "./console-context";
import { SmsCountries, SmsLimits, SmsProviders } from "./sms-config";
import { SmsDelivery } from "./sms-delivery";
import { SmsView } from "./sms-view";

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
  usePathname: () => "/platform/sms",
  useRouter: () => ({ replace: () => undefined, push: () => undefined }),
}));

const en = messages.en;
const SECRET = "SCHOOL_SMS_SECRET_GATEWAY_TOKEN";

const limits = (extra: object = {}) => [
  { key: "sms.budget.hourly", value: 250, min: 1, max: 5000, defaultValue: 300, perCountry: true, ...extra },
  { key: "sms.budget.daily", value: 2000, min: 1, max: 50000, defaultValue: 2000, perCountry: true },
  { key: "sms.per_country_per_minute", value: 60, min: 1, max: 300, defaultValue: 60, perCountry: true },
  { key: "sms.per_prefix_per_hour", value: 40, min: 1, max: 200, defaultValue: 40, perCountry: true },
];

function country(over: Partial<SmsCountry> = {}): SmsCountry {
  return { countryCode: "AA", name: "Aland", countryEnabled: true, signinEnabled: true, providerIds: ["gw"], senderId: "SCHOOL", ready: true, problems: [], limits: limits(), ...over } as SmsCountry;
}

function provider(over: Partial<SmsProvider> = {}): SmsProvider {
  return {
    id: "gw",
    kind: "HTTP_GATEWAY",
    displayName: "Main gateway",
    enabled: true,
    config: { url: "https://gw.example.org/send", headers: { Authorization: `Bearer {secret:${SECRET}}` } },
    webhookMode: "NONE",
    missingSecrets: [],
    problems: [],
    ready: true,
    updatedAt: "2026-12-01T00:00:00Z",
    ...over,
  } as SmsProvider;
}

function overview(over: Partial<SmsOverview> = {}): SmsOverview {
  return {
    providers: [provider()],
    countries: [country()],
    limits: [
      { key: "sms.signin.codes_per_phone_per_hour", value: 5, min: 1, max: 10, defaultValue: 5, perCountry: false },
      { key: "sms.signin.resend_cooldown_seconds", value: 30, min: 20, max: 600, defaultValue: 30, perCountry: false },
    ],
    denyPrefixes: ["+979", "+25399"],
    baselineDenyPrefixes: ["+979"],
    ...over,
  } as SmsOverview;
}

function render(ui: React.ReactNode, seed: (client: QueryClient) => void = () => undefined, permissions: string[] = [P.smsRead, P.smsManage]) {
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

describe("the countries tab", () => {
  it("shows each country's switch, its providers in order, the sender id and its limits with their bounds", () => {
    const html = render(<SmsCountries overview={overview()} canManage />);
    expect(html).toContain('data-country="AA" data-ready="true"');
    expect(html).toContain("Aland");
    expect(html).toContain("Main gateway");
    expect(html).toContain('value="SCHOOL"');
    expect(html).toContain(en.console.sms.limits.names.sms_budget_hourly);
    expect(html).toContain("Allowed from 1 to 5000; standard 300.");
    expect(html).toContain('value="250"');
    // nothing changed yet: no Save
    expect(html).not.toContain(`>${en.console.sms.save}<`);
  });

  it("says why a country that is on is not ready, in sentences", () => {
    const html = render(<SmsCountries overview={overview({ countries: [country({ ready: false, problems: ["provider_not_ready:gw", "no_provider"] })] })} canManage />);
    expect(html).toContain('data-ready="false"');
    expect(html).toContain("Provider gw is not ready");
    expect(html).toContain(en.console.sms.problems.no_provider);
    expect(html).toContain(en.console.sms.countries.notReady);
  });

  it("is read-only without the manage permission", () => {
    const html = render(<SmsCountries overview={overview()} canManage={false} />);
    expect(html).toContain("disabled");
    expect(html).not.toContain(en.console.sms.countries.addButton);
    expect(html).not.toContain("Move Main gateway earlier");
  });

  it("offers an unused provider to add and orders the used ones with buttons that have names", () => {
    const html = render(<SmsCountries overview={overview({ providers: [provider(), provider({ id: "other", displayName: "Other gateway" })] })} canManage />);
    expect(html).toContain("Other gateway");
    expect(html).toContain("Move Main gateway earlier");
    expect(html).toContain("Remove Main gateway");
    expect(html).toContain(en.console.sms.countries.addButton);
  });
});

describe("the providers tab", () => {
  it("names the credentials that are missing and shows only names, never a value", () => {
    const html = render(<SmsProviders overview={overview({ providers: [provider({ ready: false, missingSecrets: [SECRET] })] })} canManage />);
    expect(html).toContain('data-provider="gw" data-ready="false"');
    expect(html).toContain(en.console.sms.providers.missingSecrets);
    expect(html).toContain(SECRET);
    expect(html).toContain(en.console.sms.providers.notReady);
    expect(html).toContain(en.console.sms.providers.newTitle);
  });

  it("shows no creation form to a reader", () => {
    const html = render(<SmsProviders overview={overview()} canManage={false} />);
    expect(html).not.toContain(en.console.sms.providers.newTitle);
  });

  it("invites the first provider when there is none", () => {
    expect(render(<SmsProviders overview={overview({ providers: [] })} canManage />)).toContain(en.console.sms.providers.empty);
  });
});

describe("the limits tab", () => {
  it("shows every platform limit with its safe bound and the deny list with its baseline", () => {
    const html = render(<SmsLimits overview={overview()} canManage />);
    expect(html).toContain("Allowed from 20 to 600; standard 30.");
    expect(html).toContain("Allowed from 1 to 10; standard 5.");
    expect(html).toContain("+25399");
    expect(html).toContain("Baseline: +979");
  });
});

describe("the delivery tab", () => {
  const summary = (alerts: SmsAlert[] = []): SmsSummary =>
    ({
      since: "2026-12-09T00:00:00Z",
      hours: 24,
      counts: [
        { providerId: "gw", countryCode: "AA", eventType: "SEND", status: "ACCEPTED", count: 9 },
        { providerId: "gw", countryCode: "AA", eventType: "SEND", status: "REJECTED", count: 1 },
        { providerId: "gw", countryCode: "AA", eventType: "RECEIPT", status: "DELIVERED", count: 3 },
        { providerId: "gw", countryCode: "AA", eventType: "RECEIPT", status: "UNDELIVERED", count: 1 },
      ],
      errors: [{ providerId: "gw", countryCode: "AA", errorCode: "invalid_number", count: 1 }],
      openAlerts: alerts,
    }) as SmsSummary;
  const seed = (s: SmsSummary) => (client: QueryClient) => client.setQueryData(smk.summary(24), s);

  it("shows the totals, the delivery rate, the per-provider table and the failure codes without any number or code", () => {
    const html = render(<SmsDelivery overview={overview()} canManage />, seed(summary()));
    expect(html).toContain('data-testid="sms-total-accepted"');
    expect(html).toContain("75% of the texts with a final receipt were delivered.");
    expect(html).toContain("invalid_number");
    expect(html).toContain(en.console.sms.alerts.none);
  });

  it("lists open alerts with what each means and an acknowledge button for managers only", () => {
    const alert = { id: "a1", kind: "BUDGET_HOURLY", countryCode: "AA", firstSeenAt: "2026-12-10T05:00:00Z", lastSeenAt: "2026-12-10T06:00:00Z", occurrences: 3 } as SmsAlert;
    const manager = render(<SmsDelivery overview={overview()} canManage />, seed(summary([alert])));
    expect(manager).toContain(en.console.sms.alerts.kind.BUDGET_HOURLY);
    expect(manager).toContain(en.console.sms.alerts.meaning.BUDGET_HOURLY);
    expect(manager).toContain(en.console.sms.alerts.acknowledge);
    const reader = render(<SmsDelivery overview={overview()} canManage={false} />, seed(summary([alert])));
    expect(reader).toContain(en.console.sms.alerts.kind.BUDGET_HOURLY);
    expect(reader).not.toContain(en.console.sms.alerts.acknowledge);
  });
});

describe("the page", () => {
  const seedOverview = (client: QueryClient) => client.setQueryData(smk.overview, overview());

  it("shows the test button to a manager and not to a reader", () => {
    expect(render(<SmsView />, seedOverview)).toContain(en.console.sms.test.button);
    expect(render(<SmsView />, seedOverview, [P.smsRead])).not.toContain(en.console.sms.test.button);
  });

  it("shows nothing at all, not even what the page is for, to a person without the permission", () => {
    const html = render(<SmsView />, seedOverview, [P.healthRead]);
    expect(html).not.toContain(en.console.sms.title);
    expect(html).not.toContain(en.console.sms.subtitle);
  });
});
