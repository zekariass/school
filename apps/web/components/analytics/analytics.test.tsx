import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ConsoleProvider } from "@/components/console/console-context";
import { PlatformNav } from "@/components/console/platform-nav";
import { ReleaseGatesScreen } from "@/components/console/release-gates-view";
import { SchoolProvider } from "@/components/school/school-context";
import { SchoolNumbersScreen } from "@/components/school/school-numbers";
import { analyticsKeys } from "@/lib/analytics/queries";
import type { ReleaseGateReport } from "@/lib/analytics/shape";
import { ApiRequestError } from "@/lib/api-error";
import { P } from "@/lib/console/permissions";
import { queryKeys } from "@/lib/console/queries";
import { RangeBar } from "./range-bar";
import { ReleaseGateTables } from "./report-tables";

vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string) => `<${date}>`,
  useFormatInstant: () => (instant: string) => instant,
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/platform/release-gates",
  useRouter: () => ({ replace: () => undefined }),
}));
vi.mock("next/navigation", () => ({ useSearchParams: () => new URLSearchParams() }));

const en = messages.en;
const SCHOOL = "a1b2c3d4-e5f6-4789-8abc-def012345678";

const report: ReleaseGateReport = {
  from: "2026-11-23",
  to: "2026-12-06",
  weeks: [
    {
      weekStart: "2026-11-23",
      weekEnd: "2026-11-29",
      schoolsReporting: 2,
      metrics: [
        { metric: "classes.created", count: 12 },
        { metric: "import.completed", dimension: "STUDENTS", count: 3 },
      ],
      rates: [{ rate: "sync.success_rate", type: "RATIO", numerator: 19, denominator: 20, value: 0.95 }],
    },
    {
      weekStart: "2026-11-30",
      weekEnd: "2026-12-06",
      schoolsReporting: 3,
      metrics: [
        { metric: "classes.created", count: 1234 },
        { metric: "attendance.completion_seconds", count: 4, sum: 600 },
      ],
      rates: [
        { rate: "sync.success_rate", type: "RATIO", numerator: 0, denominator: 0 },
        { rate: "attendance.mean_completion_seconds", type: "MEAN_SECONDS", numerator: 600, denominator: 4, value: 150 },
      ],
    },
  ],
};

function wrap(node: React.ReactNode, client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } })) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

function failed(client: QueryClient, key: readonly unknown[], error: unknown) {
  client
    .getQueryCache()
    .build(client, { queryKey: key })
    .setState({ status: "error", error, fetchStatus: "idle", fetchFailureCount: 1 } as never);
}

describe("the release-gate tables", () => {
  it("shows the rates as the API sent them with the numbers behind them", () => {
    const html = wrap(<ReleaseGateTables report={report} showSchools />);
    expect(html).toContain("Offline sync success");
    expect(html).toContain("95%");
    expect(html).toContain("19 of 20");
    expect(html).toContain("2m 30s");
    expect(html).toContain("4 measured");
    // A rate without a value (nothing to measure) is not turned into 0 %.
    expect(html).toContain("nothing to measure");
    expect(html).not.toContain(">0%<");
  });

  it("has one column per ISO week with its Monday and a spoken range", () => {
    const html = wrap(<ReleaseGateTables report={report} showSchools />);
    expect(html).toContain("2026-W48");
    expect(html).toContain("2026-W49");
    expect(html).toContain("&lt;2026-11-23&gt;");
    expect(html).toContain("Week from &lt;2026-11-23&gt; to &lt;2026-11-29&gt;");
    expect(html).toContain('scope="col"');
    expect(html).toContain('scope="row"');
  });

  it("groups the counts by area, names the dimension and marks a missing week with a dash, not a zero", () => {
    const html = wrap(<ReleaseGateTables report={report} showSchools />);
    expect(html).toContain("Adoption");
    expect(html).toContain("Classes created");
    expect(html).toContain("1,234");
    expect(html).toContain("Roster imports completed");
    // A code the app has no word for is shown as the API sent it.
    expect(html).toContain("STUDENTS");
    expect(html).toContain("No figure for this week");
    expect(html).toContain("600s in total".replace("600s", "10m"));
  });

  it("names the roles and ways it knows", () => {
    const named: ReleaseGateReport = {
      ...report,
      weeks: [{ ...report.weeks[0]!, metrics: [{ metric: "announcement.read", dimension: "GUARDIAN", count: 5 }, { metric: "guardian.link.completed", dimension: "INVITE_LINK", count: 2 }], rates: [] }],
    };
    const html = wrap(<ReleaseGateTables report={named} showSchools={false} />);
    expect(html).toContain("Guardians");
    expect(html).toContain("Invitation link");
    expect(html).toContain("Family engagement");
  });

  it("shows how many schools reported only for the platform total", () => {
    expect(wrap(<ReleaseGateTables report={report} showSchools />)).toContain("Schools with figures");
    expect(wrap(<ReleaseGateTables report={report} showSchools={false} />)).not.toContain("Schools with figures");
  });

  it("explains the roll time as a rough measure, and only where it is shown", () => {
    expect(wrap(<ReleaseGateTables report={report} showSchools />)).toContain("rough measure");
    const without: ReleaseGateReport = { ...report, weeks: [{ ...report.weeks[0]!, metrics: [{ metric: "classes.created", count: 1 }], rates: [] }] };
    expect(wrap(<ReleaseGateTables report={without} showSchools />)).not.toContain("rough measure");
  });

  it("shows an unknown metric under its own name, never a missing key", () => {
    const odd: ReleaseGateReport = { ...report, weeks: [{ ...report.weeks[0]!, metrics: [{ metric: "future.metric", dimension: "SOMETHING", count: 2 }], rates: [] }] };
    const html = wrap(<ReleaseGateTables report={odd} showSchools={false} />);
    expect(html).toContain("future.metric");
    expect(html).toContain("SOMETHING");
    expect(html).toContain("Other");
  });

  it("says so when there are no figures", () => {
    const html = wrap(<ReleaseGateTables report={{ ...report, weeks: [] }} showSchools />);
    expect(html).toContain('role="status"');
    expect(html).toContain("There are no figures for these weeks yet");
  });
});

describe("the gate cards", () => {
  it("shows each rate's newest value with a verdict in words and the proposed target", () => {
    const html = wrap(<ReleaseGateTables report={report} showSchools />);
    expect(html).toContain("Gates at a glance");
    // 95% sync success meets "at least 95%" (inclusive); 2m 30s is above the 2 minute upper bound.
    expect(html).toContain("Meets target");
    expect(html).toContain("Below target");
    expect(html).toContain("proposed target: at least 95%");
    expect(html).toContain("proposed target: at most 2m");
    expect(html).toContain("1 of 2 measured rates meet their proposed target");
    expect(html).toContain("sets no numbers");
  });

  it("draws the trend as a labelled image with a dashed target line and no animation", () => {
    const html = wrap(<ReleaseGateTables report={report} showSchools />);
    expect(html).toContain('role="img"');
    expect(html).toContain("Weekly trend line (weeks with a value: 1)");
    expect(html).toContain("stroke-dasharray");
    expect(html).not.toContain("animate");
  });

  it("keeps the tables as the accessible form of the same figures", () => {
    const html = wrap(<ReleaseGateTables report={report} showSchools />);
    expect(html.indexOf("Gates at a glance")).toBeLessThan(html.indexOf("Rates"));
    expect(html).toContain("19 of 20");
  });

  it("says nothing to measure when no rate has a value, and shows no cards without rates", () => {
    const none: ReleaseGateReport = { ...report, weeks: [{ ...report.weeks[1]!, rates: [{ rate: "sync.success_rate", type: "RATIO", numerator: 0, denominator: 0 }] }] };
    const html = wrap(<ReleaseGateTables report={none} showSchools />);
    expect(html).toContain("Nothing to measure");
    expect(html).toContain("No rate has a value to judge yet.");
    const bare: ReleaseGateReport = { ...report, weeks: [{ ...report.weeks[1]!, rates: [] }] };
    expect(wrap(<ReleaseGateTables report={bare} showSchools />)).not.toContain("Gates at a glance");
  });
});

describe("the console screen", () => {
  const filters = {};

  function screen(seed: ReleaseGateReport | "loading" | Error) {
    const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
    client.setQueryData(queryKeys.schools({ picker: true }), { items: [{ id: SCHOOL, name: "Hillside School" }], nextCursor: null });
    if (seed instanceof Error) failed(client, analyticsKeys.platform(filters), seed);
    else if (seed !== "loading") client.setQueryData(analyticsKeys.platform(filters), seed);
    return wrap(<ReleaseGatesScreen filters={filters} today="2026-12-02" onApply={() => undefined} />, client);
  }

  it("shows the tables, the school filter and the week range", () => {
    const html = screen(report);
    expect(html).toContain("<h1");
    expect(html).toContain("Release gates");
    expect(html).toContain("Only counts and rates are shown here");
    expect(html).toContain("School");
    expect(html).toContain("All schools");
    expect(html).toContain("First week");
    expect(html).toContain("Last week");
    expect(html).toContain("Last 8 weeks");
    expect(html).toContain("Offline sync success");
  });

  it("announces loading as a status", () => {
    const html = screen("loading");
    expect(html).toContain('role="status"');
    expect(html).toContain("Loading…");
  });

  it("shows the API's own sentence for a failure and the wait of a 429", () => {
    const problem = { type: "about:blank", title: "Too many requests", status: 429, detail: "Please slow down." } as never;
    const html = screen(new ApiRequestError(429, problem, 30));
    expect(html).toContain('role="alert"');
    expect(html).toContain("Please slow down.");
    expect(html).toContain("Try again in 30 seconds.");
  });

  it("falls back to a generic sentence when the failure had no problem body", () => {
    const html = screen(new Error("boom"));
    expect(html).toContain("We couldn&#x27;t load the release-gate figures.");
    expect(html).not.toContain("boom");
  });
});

describe("the school's own page", () => {
  const school = { id: SCHOOL, slug: "hillside", name: "Hillside", timezone: "Africa/Nairobi", country: {} as never };

  function page(seed: ReleaseGateReport | Error) {
    const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
    if (seed instanceof Error) failed(client, analyticsKeys.school(SCHOOL, {}), seed);
    else client.setQueryData(analyticsKeys.school(SCHOOL, {}), seed);
    return wrap(
      <SchoolProvider school={school} userId="u" permissions={["school.settings.manage"]} isTeacher={false} isStaff={false}>
        <SchoolNumbersScreen schoolId={SCHOOL} range={{}} today="2026-12-02" onApply={() => undefined} />
      </SchoolProvider>,
      client,
    );
  }

  it("shows the school's own figures without the platform's school count", () => {
    const html = page(report);
    expect(html).toContain("Your numbers");
    expect(html).toContain("Offline sync success");
    expect(html).not.toContain("Schools with figures");
  });

  it("opens with the newest week's counts as stat tiles and the tally of rates meeting their target", () => {
    const html = page(report);
    expect(html).toContain("This week at a glance");
    expect(html).toContain("Week 2026-W49");
    expect(html).toContain("Rates meeting their proposed target");
    expect(html).toContain("1 of 2");
  });

  it("shows the empty notice and no tiles when there are no figures", () => {
    const html = page({ ...report, weeks: [] });
    expect(html).toContain("There are no figures for these weeks yet");
    expect(html).not.toContain("This week at a glance");
  });

  it("shows the API's sentence when the school may not read them", () => {
    const problem = { type: "about:blank", title: "Not found", status: 404, detail: "We couldn't find that." } as never;
    const html = page(new ApiRequestError(404, problem));
    expect(html).toContain("We couldn&#x27;t find that.");
  });
});

describe("the range bar", () => {
  it("offers presets and the default hint, and marks the active preset", () => {
    const html = wrap(<RangeBar today="2026-12-02" from="2026-W42" to="2026-W49" onApply={() => undefined} />);
    expect(html).toContain("Last 4 weeks");
    expect(html).toContain("Last 26 weeks");
    expect(html).toContain('aria-pressed="true"');
    expect(html).toContain("Showing 2026-W42 to 2026-W49.");
    expect(html).toContain("Back to the default");
  });

  it("shows the default range and no reset when nothing is chosen", () => {
    const html = wrap(<RangeBar today="2026-12-02" onApply={() => undefined} />);
    expect(html).toContain("Showing the last 8 weeks.");
    expect(html).not.toContain("Back to the default");
    expect(html).not.toContain('aria-pressed="true"');
  });

  it("warns about a range of more than 26 weeks", () => {
    const html = wrap(<RangeBar today="2026-12-02" from="2026-W10" to="2026-W49" onApply={() => undefined} />);
    expect(html).toContain("Choose at most 26 weeks.");
  });
});

describe("the console navigation", () => {
  function nav(permissions: string[]) {
    return wrap(
      <ConsoleProvider permissions={permissions} userId="u">
        <PlatformNav orientation="vertical" />
      </ConsoleProvider>,
    );
  }

  it("lists Release gates only for platform.analytics.read", () => {
    expect(nav([P.analyticsRead])).toContain("Release gates");
    expect(nav([P.analyticsRead])).toContain('href="/platform/release-gates"');
    expect(nav([P.healthRead])).not.toContain("Release gates");
  });
});
