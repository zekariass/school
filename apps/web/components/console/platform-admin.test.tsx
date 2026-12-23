import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import type { AuditFilterValues } from "@/lib/console/audit-filters";
import {
  pak,
  type AuditActionCount,
  type HealthOverview,
  type SupportAccountView,
  type SupportOversight,
  type SupportSession,
  type UserSummary,
} from "@/lib/console/platform-admin";
import { P } from "@/lib/console/permissions";
import { AuditCounts } from "./audit-view";
import { ConsoleProvider } from "./console-context";
import { HealthPanel } from "./health-view";
import { ProblemNotice } from "./problem-notice";
import { OversightTable, SupportSessionsView } from "./support-sessions-view";
import { SupportAccountPanel, SupportSessionView } from "./support-session-view";
import { UserCard, UsersView } from "./users-view";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string) => instant,
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/platform/users",
  useRouter: () => ({ push: () => undefined, replace: () => undefined }),
}));

const en = messages.en;
const SESSION = "5e55d0c0-0000-4000-8000-000000000001";
const USER = "0badc0de-0000-4000-8000-000000000002";
const AGENT = "a9e47000-0000-4000-8000-000000000003";

function page(node: React.ReactNode, permissions: string[] = [], client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } })) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <QueryClientProvider client={client}>
        <ConsoleProvider permissions={permissions} userId="u-me">
          {node}
        </ConsoleProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const user = (over: Partial<UserSummary> = {}): UserSummary => ({
  id: USER,
  displayName: "Sam Example",
  accountType: "STANDARD",
  status: "ACTIVE",
  createdAt: "2026-01-05T09:00:00Z",
  maskedPhone: "+49 *** *** 820",
  maskedEmail: "s***@example.com",
  platformRoles: [],
  secondFactor: false,
  ...over,
});

describe("the users screen", () => {
  it("offers exactly one criterion at a time and no list", () => {
    const html = page(<UsersView />, [P.usersSearch]);
    expect(html).toContain(en.console.users.searchBy);
    expect(html).toContain(en.console.users.hint.phone);
    // One text input for the criterion (the select is not an input), no table, no result before a search.
    expect(html.match(/<input/g)?.length).toBe(1);
    expect(html).not.toContain("<table");
    expect(html).not.toContain(en.console.users.noMatch);
  });

  it("shows the masked result with status, creation time and platform roles", () => {
    const html = page(<UserCard user={user({ platformRoles: ["PLATFORM_MODERATOR"] })} onStatus={() => undefined} />, [P.usersSearch]);
    expect(html).toContain("Sam Example");
    expect(html).toContain("+49 *** *** 820");
    expect(html).toContain("s***@example.com");
    expect(html).toContain(en.console.users.status.ACTIVE);
    expect(html).toContain("2026-01-05T09:00:00Z");
    expect(html).toContain("PLATFORM_MODERATOR");
  });

  it("offers lock, unlock and the support view only with the matching permissions", () => {
    const view = (permissions: string[], u = user()) => page(<UserCard user={u} onStatus={() => undefined} />, permissions);
    const searchOnly = view([P.usersSearch]);
    expect(searchOnly).not.toContain(en.console.users.lock);
    expect(searchOnly).not.toContain(en.console.users.openSupport);
    expect(searchOnly).not.toContain(en.console.users.history.show);

    const moderator = view([P.usersSearch, P.usersLock]);
    expect(moderator).toContain(en.console.users.lock);
    expect(moderator).toContain(en.console.users.history.show);
    expect(moderator).not.toContain(en.console.users.openSupport);

    const agent = view([P.usersSearch, P.supportView]);
    expect(agent).toContain(en.console.users.openSupport);
    expect(agent).not.toContain(en.console.users.lock);

    // A locked account offers unlock instead of lock.
    const locked = view([P.usersSearch, P.usersLock], user({ status: "LOCKED" }));
    expect(locked).toContain(en.console.users.unlock);
    expect(locked).not.toContain(en.console.users.lock);
  });

  it("offers the second-factor reset only to platform administrators and only for an account that has one (U-51)", () => {
    const view = (permissions: string[], u = user()) => page(<UserCard user={u} onStatus={() => undefined} />, permissions);
    const withFactor = user({ secondFactor: true });
    expect(view([P.usersSearch, P.usersLock], withFactor)).not.toContain(en.secondFactor.console.reset);
    expect(view([P.usersSearch, P.usersMfaReset], user())).not.toContain(en.secondFactor.console.reset);
    const admin = view([P.usersSearch, P.usersMfaReset], withFactor);
    expect(admin).toContain(en.secondFactor.console.reset);
    expect(admin).toContain(en.secondFactor.console.badge);
  });
});

describe("the API's refusals are shown as the API worded them", () => {
  const problem = (status: number, code: string, detail: string, retryAfter?: number) =>
    new ApiRequestError(status, { type: "about:blank", title: "t", status, code, detail } as never, retryAfter);

  it.each([
    [403, "user.lock_not_allowed", "Only a platform administrator may lock platform staff."],
    [409, "user.cannot_lock_self", "You cannot lock your own account."],
    [409, "user.already_locked", "This account is already locked."],
    [409, "user.not_locked", "This account is not locked."],
    [409, "user.not_lockable", "This account cannot be locked in its current state."],
    [409, "user.last_platform_admin", "The last platform administrator cannot be locked."],
  ])("%s %s", (status, code, detail) => {
    const html = page(<ProblemNotice error={problem(status, code, detail)} fallback="fallback" />);
    expect(html).toContain(detail);
    expect(html).toContain('role="alert"');
    expect(html).not.toContain("fallback");
    expect(html).not.toContain(code);
  });

  it("adds the wait of a 429", () => {
    const html = page(<ProblemNotice error={problem(429, "user.search_rate_limited", "Too many searches.", 42)} fallback="x" />);
    expect(html).toContain("Too many searches.");
    expect(html).toContain("Try again in 42 seconds.");
  });

  it("falls back to a generic sentence without a problem body", () => {
    expect(page(<ProblemNotice error={new Error("boom")} fallback="We couldn't save." />)).toContain("We couldn&#x27;t save.");
  });
});

function accountView(over: Partial<SupportAccountView> = {}, expiresAt = new Date(Date.now() + 20 * 60_000).toISOString()): SupportAccountView {
  return {
    session: { id: SESSION, expiresAt },
    account: {
      id: USER,
      displayName: "Sam Example",
      accountType: "STANDARD",
      status: "ACTIVE",
      createdAt: "2026-01-05T09:00:00Z",
      lastSignInAt: "2026-11-30T07:00:00Z",
      maskedPhone: "+49 *** *** 820",
      maskedEmail: "s***@example.com",
      preferredLanguage: "en",
      homeCountry: "DE",
    },
    lock: { locked: true, latestAction: "LOCK", latestActionAt: "2026-11-29T10:00:00Z", latestReasonCode: "ABUSE" },
    memberships: [
      {
        schoolId: "5c4001ee-0000-4000-8000-000000000004",
        schoolName: "Sunrise Academy",
        roleCodes: ["GUARDIAN"],
        guardian: { linkedChildren: 2, links: [{ status: "ACTIVE", count: 2 }, { status: "PENDING", count: 1 }] },
      },
      { schoolName: "Hilltop School", roleCodes: ["TEACHER"], staff: { staffType: "TEACHER", status: "ACTIVE" } },
    ],
    otherRoles: [{ roleCode: "COUNTRY_ADMIN", scopeLevel: "COUNTRY" }],
    devices: [
      { platform: "IOS", appVersion: "1.4.0", signInMethod: "OTP", startedAt: "2026-11-30T07:00:00Z", lastSeenAt: "2026-11-30T08:00:00Z", pushRegistered: true, sessionActive: true, sessionExpiresAt: "2026-12-30T07:00:00Z" },
    ],
    recentActivity: [{ action: "auth.sign_in", occurredAt: "2026-11-30T07:00:00Z", outcome: "SUCCESS", relation: "ACTOR", schoolId: "5c4001ee-0000-4000-8000-000000000004" }],
    notificationDeliveries: [
      { notificationType: "announcement.published", channel: "PUSH", status: "FAILED", createdAt: "2026-11-30T09:00:00Z", failureCode: "DEVICE_NOT_REGISTERED" },
    ],
    ...over,
  };
}

describe("the support view", () => {
  it("shows the account exactly as returned and a countdown", () => {
    const html = page(<SupportAccountPanel view={accountView()} seconds={1781} />);
    expect(html).toContain("29:41");
    expect(html).toContain('role="timer"');
    for (const text of [
      "Sam Example",
      "+49 *** *** 820",
      "s***@example.com",
      "2026-11-30T07:00:00Z",
      "Sunrise Academy",
      "Hilltop School",
      "GUARDIAN",
      "COUNTRY_ADMIN",
      "iOS".toUpperCase(),
      "1.4.0",
      "auth.sign_in",
      "announcement.published",
      "DEVICE_NOT_REGISTERED",
      en.console.users.reasonCode.ABUSE,
    ]) {
      expect(html.toLowerCase(), text).toContain(text.toLowerCase());
    }
    // A guardian's links are counts, never children.
    expect(html).toContain("linked children: 2");
    expect(html).toContain("active 2");
    expect(html).toContain("waiting 1");
    expect(html).toContain("Read-only. No messages, posts or children");
  });

  it("renders no field the API did not send", () => {
    const minimal = accountView({ memberships: [], otherRoles: [], devices: [], recentActivity: [], notificationDeliveries: [], lock: { locked: false } });
    const html = page(<SupportAccountPanel view={minimal} seconds={30} />);
    expect(html).toContain(en.console.support.view.noMemberships);
    expect(html).toContain(en.console.support.view.noDevices);
    expect(html).toContain(en.console.support.view.noActivity);
    expect(html).toContain(en.console.support.view.noDeliveries);
    expect(html).toContain(en.console.support.view.notLocked);
    // Controls only when a handler is given.
    expect(html).not.toContain(en.console.support.view.close);
  });

  it("marks the last minute", () => {
    expect(page(<SupportAccountPanel view={accountView()} seconds={45} />)).toContain("text-destructive");
    expect(page(<SupportAccountPanel view={accountView()} seconds={61} />)).not.toContain('data-testid="countdown"><');
  });

  it("shows the seeded view while the window is open", () => {
    const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
    client.setQueryData(pak.account(SESSION), accountView());
    const html = page(<SupportSessionView sessionId={SESSION} />, [P.supportView], client);
    expect(html).toContain("Sam Example");
    expect(html).toContain(en.console.support.view.close);
  });

  it("drops the data and says so once the window has passed", () => {
    const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
    client.setQueryData(pak.account(SESSION), accountView({}, new Date(Date.now() - 1000).toISOString()));
    const html = page(<SupportSessionView sessionId={SESSION} />, [P.supportView], client);
    expect(html).toContain(en.console.support.ended);
    expect(html).not.toContain("Sam Example");
    expect(html).not.toContain("+49");
    expect(html).not.toContain(en.console.support.view.close);
  });

  it("answers a 404 with the same sentence whatever the reason, and no detail", () => {
    const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
    client
      .getQueryCache()
      .build(client, { queryKey: pak.account(SESSION) })
      .setState({
        status: "error",
        error: new ApiRequestError(404, { type: "about:blank", title: "t", status: 404, code: "support.session_not_found", detail: "Somebody else's view." } as never),
        fetchStatus: "idle",
        fetchFailureCount: 1,
      } as never);
    const html = page(<SupportSessionView sessionId={SESSION} />, [P.supportView], client);
    expect(html).toContain(en.console.support.endedOrNotYours);
    expect(html).not.toContain("Somebody else");
  });
});

describe("the support section", () => {
  const session = (over: Partial<SupportSession> = {}): SupportSession => ({
    id: SESSION,
    targetUserId: USER,
    reasonCode: "SIGN_IN_PROBLEM",
    openedAt: "2026-12-01T10:00:00Z",
    expiresAt: "2026-12-01T10:30:00Z",
    ...over,
  });

  it("lists my open views with a way back in, and the oversight list only with audit.read", () => {
    const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
    client.setQueryData(pak.mySessions, [session()]);
    const agent = page(<SupportSessionsView />, [P.supportView], client);
    expect(agent).toContain(en.console.support.mine.title);
    expect(agent).toContain(`/platform/support/${SESSION}`);
    expect(agent).not.toContain(en.console.support.oversight.title);

    const admin = page(<SupportSessionsView />, [P.supportView, P.auditRead], client);
    expect(admin).toContain(en.console.support.oversight.title);

    const auditOnly = page(<SupportSessionsView />, [P.auditRead], client);
    expect(auditOnly).not.toContain(en.console.support.mine.title);
    expect(auditOnly).toContain(en.console.support.oversight.title);
  });

  it("shows reason code, reason text as plain text, state and read count in the oversight table", () => {
    const row: SupportOversight = {
      id: SESSION,
      agentId: AGENT,
      agentDisplayName: "Agent Smith",
      targetUserId: USER,
      reasonCode: "NOTIFICATIONS",
      reason: "Parent says no pushes <b>arrive</b>",
      state: "EXPIRED",
      readCount: 7,
      openedAt: "2026-12-01T10:00:00Z",
      expiresAt: "2026-12-01T10:30:00Z",
    };
    const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
    client.setQueryData(pak.oversight({}), { pages: [{ items: [row], nextCursor: "n" }], pageParams: [undefined] });
    const html = page(<OversightTable filters={{}} zone="UTC" />, [P.auditRead], client);
    expect(html).toContain("Agent Smith");
    expect(html).toContain(AGENT.slice(0, 8));
    expect(html).toContain(USER.slice(0, 8));
    expect(html).toContain(en.console.support.reasonCode.NOTIFICATIONS);
    expect(html).toContain("&lt;b&gt;arrive&lt;/b&gt;");
    expect(html).toContain(en.console.support.state.EXPIRED);
    expect(html).toContain(">7<");
    expect(html).toContain(en.console.loadMore);
  });
});

describe("system health", () => {
  const overview = (over: Partial<HealthOverview> = {}): HealthOverview => ({
    generatedAt: "2026-12-01T10:00:00Z",
    readiness: { database: "UP", redis: "DOWN", objectStorage: "UP" },
    jobs: [
      { name: "notifications.deliver", running: false, runsTotal: 120, failuresTotal: 0, lastOutcome: "SUCCESS", lastStartedAt: "2026-12-01T09:59:00Z", lastFinishedAt: "2026-12-01T09:59:03Z", lastDurationMs: 2400 },
      { name: "imports.purge", running: false, runsTotal: 4, failuresTotal: 2, lastOutcome: "FAILURE", lastErrorClass: "java.sql.SQLTransientException", lastDurationMs: 850 },
      { name: "feed.expire", running: false, runsTotal: 0, failuresTotal: 0 },
    ],
    eventPublications: { incomplete: 3, oldestIncompleteAt: "2026-12-01T08:00:00Z" },
    failedDeliveries: [
      { channel: "PUSH", last24Hours: 5, last7Days: 12 },
      { channel: "EMAIL", last24Hours: 0, last7Days: 1 },
    ],
    imports: { failedLast7Days: 1 },
    sms: { last24Hours: [{ providerId: "gw", countryCode: "AA", status: "ACCEPTED", count: 4 }], openAlerts: [{ kind: "BUDGET_HOURLY", count: 1, lastSeenAt: "2026-12-10T06:00:00Z" }] },
    ...over,
  });

  it("shows readiness, jobs, publications, deliveries and imports", () => {
    const html = page(<HealthPanel health={overview()} />);
    expect(html).toContain(en.console.health.attention);
    expect(html).toContain(en.console.health.state.DOWN);
    expect(html).toContain("notifications.deliver");
    expect(html).toContain("2.4 s");
    expect(html).toContain("850 ms");
    expect(html).toContain("java.sql.SQLTransientException");
    expect(html).toContain(en.console.health.jobStateValue.never);
    expect(html).toContain(en.console.health.jobStateValue.failing);
    expect(html).toContain("2026-12-01T08:00:00Z");
    expect(html).toContain("PUSH");
    expect(html).toContain(">12<");
    // The failing job comes before the healthy one.
    expect(html.indexOf("imports.purge")).toBeLessThan(html.indexOf("notifications.deliver"));
  });

  it("says all is clear when it is", () => {
    const quiet = overview({
      readiness: { database: "UP", redis: "UP", objectStorage: "UP" },
      jobs: [],
      eventPublications: { incomplete: 0 },
      failedDeliveries: [],
      imports: { failedLast7Days: 0 },
      sms: { last24Hours: [], openAlerts: [] },
    });
    expect(page(<HealthPanel health={quiet} />)).toContain(en.console.health.allClear);
  });
});

describe("the safeguarding counts of the audit viewer", () => {
  it("shows the counts per action and outcome", () => {
    const filters: AuditFilterValues = { actionPrefix: "safeguarding." };
    const rows: AuditActionCount[] = [
      { action: "safeguarding.incident.read", success: 9, denied: 2, failure: 0, total: 11 },
      { action: "safeguarding.incident.list", success: 4, denied: 0, failure: 1, total: 5 },
    ];
    const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
    client.setQueryData(pak.auditCounts({ actionPrefix: "safeguarding." }), rows);
    const html = page(<AuditCounts filters={filters} />, [P.auditRead], client);
    expect(html).toContain(en.console.audit.counts.title);
    expect(html).toContain("safeguarding.incident.read");
    expect(html).toContain(">11<");
    expect(html).toContain(en.console.audit.counts.hintDefault);
  });
});
