import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { YourDataCard, KeptOnErasure, NotYetIncluded } from "@/components/account/your-data-card";
import { ConsoleProvider } from "@/components/console/console-context";
import { DataGovernanceConsoleView, PlatformRequestRow, PolicyGroupCard } from "@/components/console/data-governance-view";
import { DataGovernanceView, PolicyList, SchoolRequestRow } from "@/components/school/data-governance-view";
import { SchoolProvider } from "@/components/school/school-context";
import { familyKeys } from "@/lib/family/queries";
import { gk } from "@/lib/governance/queries";
import { PUBLIC_STATUSES, STORED_STATUSES, type DataRequest, type PlatformDataRequest, type RetentionPolicy, type SchoolDataRequest } from "@/lib/governance/types";
import { groupPolicies } from "@/lib/governance/view";
import { P } from "@/lib/console/permissions";
import { SP } from "@/lib/school/access";
import { HoldRows, StatusBadge } from "./parts";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string) => `at ${instant}`,
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));

const en = messages.en;
const ME = "11111111-1111-4111-8111-111111111111";
const CHILD = "22222222-2222-4222-8222-222222222222";
const SCHOOL_ID = "33333333-3333-4333-8333-333333333333";
const OTHER = "44444444-4444-4444-8444-444444444444";

function client() {
  return new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
}

function intl(node: React.ReactNode, c: QueryClient = client()) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <QueryClientProvider client={c}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const pages = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: null }], pageParams: [undefined] });

const request = (over: Partial<DataRequest> = {}): DataRequest => ({
  actingAs: "SELF",
  createdAt: "2026-12-01T10:00:00Z",
  id: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
  notYetSupported: [],
  status: "IN_REVIEW",
  subjectUserId: ME,
  type: "ERASURE",
  ...over,
});

describe("Your data (the account page)", () => {
  const child = { studentId: CHILD, displayName: "Sam", permissions: { canGiveConsent: true } };

  function card(account: { accountType: "STANDARD" | "MANAGED" }, requests: DataRequest[], children: unknown[] = []) {
    const c = client();
    c.setQueryData(familyKeys.children, { children, pending: [] });
    c.setQueryData(gk.mine, pages(requests));
    return intl(<YourDataCard account={{ id: ME, ...account }} />, c);
  }

  it("offers an export and an erasure to a signed-in person, and says what is always kept", () => {
    const html = card({ accountType: "STANDARD" }, []);
    expect(html).toContain('data-testid="request-export"');
    expect(html).toContain('data-testid="request-erasure"');
    expect(html).toContain(en.account.data.kept.title);
    expect(html).toContain(en.account.data.kept.items.safeguarding);
    expect(html).toContain(en.account.data.requests.empty);
  });

  it("shows a school-managed account no buttons for itself", () => {
    const html = card({ accountType: "MANAGED" }, []);
    expect(html).not.toContain('data-testid="request-export"');
    expect(html).toContain(en.account.data.managedAccount);
  });

  it("offers a guardian's account the buttons through the child's link, named by the API's display name", () => {
    const html = card({ accountType: "MANAGED" }, [request({ subjectUserId: CHILD, actingAs: "GUARDIAN" })], [child]);
    expect(html).toContain('data-testid="request-export"');
    expect(html).toContain("For Sam");
  });

  it("shows only the public status: a request on hold reads as in review, and nothing names a hold", () => {
    const html = card({ accountType: "STANDARD" }, [request({ status: "IN_REVIEW" })]);
    expect(html).toContain('data-status="IN_REVIEW"');
    expect(html).toContain(en.governance.status.public.IN_REVIEW);
    expect(html).not.toMatch(/legal hold|\bheld\b/i);
    expect(JSON.stringify(en.account.data)).not.toMatch(/legal hold|\bheld\b/i);
  });

  it("downloads a ready export from a button and says how many downloads are left", () => {
    const html = card({ accountType: "STANDARD" }, [
      request({ type: "EXPORT", status: "READY", downloadsLeft: 4, expiresAt: "2999-01-01T00:00:00Z" }),
    ]);
    expect(html).toContain('data-testid="download-export"');
    expect(html).toContain("Downloads left: 4.");
    expect(html).toContain('data-testid="cancel-request"');
  });

  it("offers no download when none is left or the request is not an export, and cancel only while it may be", () => {
    const none = card({ accountType: "STANDARD" }, [request({ type: "EXPORT", status: "READY", downloadsLeft: 0, expiresAt: "2999-01-01T00:00:00Z" })]);
    expect(none).not.toContain('data-testid="download-export"');
    const done = card({ accountType: "STANDARD" }, [request({ status: "COMPLETED", completedAt: "2026-12-02T08:00:00Z" })]);
    expect(done).not.toContain('data-testid="cancel-request"');
    expect(done).not.toContain('data-testid="download-export"');
  });

  it("gives the reason of a refusal in words and lists the modules not yet included", () => {
    const html = card({ accountType: "STANDARD" }, [request({ status: "REFUSED", refusalCode: "LEGAL_OBLIGATION", notYetSupported: ["feed", "zzz-new"] })]);
    expect(html).toContain("Reason: A legal duty to keep the data");
    expect(html).toContain('data-testid="not-yet-included"');
    expect(html).toContain(en.governance.module.feed);
    // A module the catalog does not know is shown as the API names it.
    expect(html).toContain("zzz-new");
  });

  it("has words in both languages for every module the API can name", () => {
    // governance/application/PendingModules and the `module()` of every PersonalDataHook of the API.
    const codes = ["academic", "assignments", "attendance", "audit", "authorization", "calendar", "communications", "consent", "curriculum", "engagement", "feed", "fees", "governance", "grading", "guardians", "identity", "idcards", "imports", "lessonplans", "library", "media", "messaging", "moderation", "notifications", "payments", "people", "platformadmin", "portfolio", "reportcards", "safeguarding", "sync", "system", "timetable", "tutors"];
    for (const locale of ["en", "am"] as const) {
      expect(codes.filter((code) => !(code in messages[locale].governance.module))).toEqual([]);
    }
  });

  it("keeps the plain-words list in step with the rules: six things, none of them a hold", () => {
    const html = intl(<KeptOnErasure />);
    expect(html.match(/<li>/g)).toHaveLength(6);
    expect(intl(<NotYetIncluded modules={["sync"]} />)).toContain(en.governance.module.sync);
  });
});

describe("the school's data governance page", () => {
  const SCHOOL = { id: SCHOOL_ID, slug: "sunrise", name: "Sunrise", timezone: "UTC", country: {} as never };
  const schoolRequest = (over: Partial<SchoolDataRequest> = {}): SchoolDataRequest => ({
    actingAs: "SELF",
    createdAt: "2026-12-01T10:00:00Z",
    decision: "PENDING",
    id: "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
    requestedBy: OTHER,
    status: "IN_REVIEW",
    subjectUserId: CHILD,
    type: "ERASURE",
    ...over,
  });

  function page(permissions: string[], items: SchoolDataRequest[] = []) {
    const c = client();
    c.setQueryData(gk.schoolRequests(SCHOOL_ID, "PENDING"), pages(items));
    return intl(
      <SchoolProvider school={SCHOOL} userId="u1" permissions={permissions} isTeacher={false} isStaff>
        <DataGovernanceView />
      </SchoolProvider>,
      c,
    );
  }

  it("is for holders of school.data_governance.manage only", () => {
    expect(page([SP.settings])).toContain(en.school.common.noAccessTitle.replace("'", "&#x27;"));
    expect(page([SP.settings])).not.toContain(en.school.governance.title);
    expect(page([SP.dataGovernance])).toContain(en.school.governance.title);
  });

  it("offers approve and refuse only on a request that waits for the school", () => {
    const waiting = page([SP.dataGovernance], [schoolRequest()]);
    expect(waiting).toContain('data-testid="school-approve"');
    expect(waiting).toContain('data-testid="school-refuse"');
    const decided = page([SP.dataGovernance], [schoolRequest({ decision: "REFUSED", reasonCode: "OTHER", decidedAt: "2026-12-02T09:00:00Z" })]);
    expect(decided).not.toContain('data-testid="school-approve"');
  });

  it("shows ids only, never a name, and the public status", () => {
    const html = page([SP.dataGovernance], [schoolRequest()]);
    expect(html).toContain("account 44444444");
    expect(html).toContain("About account 22222222");
    expect(html).toContain(en.governance.status.public.IN_REVIEW);
    expect(html).not.toContain(OTHER);
    expect(html).not.toContain(CHILD);
  });

  it("renders a single request row by itself", () => {
    const html = intl(
      <SchoolProvider school={SCHOOL} userId="u1" permissions={[SP.dataGovernance]} isTeacher={false} isStaff>
        <SchoolRequestRow request={schoolRequest({ actingAs: "GUARDIAN" })} />
      </SchoolProvider>,
    );
    expect(html).toContain("Filed by a guardian");
  });

  it("lists the effective policies: the period and its source, or that the data is never purged", () => {
    const html = intl(
      <PolicyList
        policies={[
          { category: "NOTIFICATIONS", module: "notifications", action: "DELETE", retentionDays: 365, source: "PLATFORM", legallyReviewed: false },
          { category: "SOMETHING_NEW", module: "x", legallyReviewed: false },
        ]}
      />,
    );
    expect(html).toContain("Kept for 365 days");
    expect(html).toContain(en.school.governance.retention.source.PLATFORM);
    expect(html).toContain(en.school.governance.retention.notReviewed);
    expect(html).toContain(en.school.governance.retention.never);
    expect(html).toContain("SOMETHING_NEW");
    expect(html).not.toContain("<input");
  });
});

describe("the platform console section", () => {
  const platformRequest = (over: Partial<PlatformDataRequest> = {}): PlatformDataRequest => ({
    actingAs: "GUARDIAN",
    approvals: [],
    attempts: 0,
    createdAt: "2026-12-01T10:00:00Z",
    downloadCount: 0,
    id: "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
    outcomes: [],
    requestedBy: OTHER,
    status: "HELD",
    subjectUserId: CHILD,
    type: "ERASURE",
    ...over,
  });

  const view = (permissions: string[]) =>
    intl(
      <ConsoleProvider permissions={permissions} userId="u1">
        <DataGovernanceConsoleView />
      </ConsoleProvider>,
    );

  it("opens only with platform.data_governance.manage and otherwise says nothing about the page", () => {
    const denied = view([P.auditRead]);
    expect(denied).toContain('data-testid="nothing-here"');
    expect(denied).not.toContain(en.console.governance.title);
    const allowed = view([P.dataGovernanceManage]);
    expect(allowed).toContain(en.console.governance.title);
    expect(allowed).not.toContain('data-testid="nothing-here"');
  });

  it("shows the stored status to the platform, HELD included, with ids only", () => {
    const html = intl(<PlatformRequestRow request={platformRequest()} />);
    expect(html).toContain(en.governance.status.stored.HELD);
    expect(html).toContain("About account 22222222");
    expect(html).toContain("filed by 44444444");
    expect(html).not.toContain(CHILD);
  });

  const policy = (over: Partial<RetentionPolicy>): RetentionPolicy => ({
    action: "DELETE",
    category: "NOTIFICATIONS",
    id: "p-platform",
    legallyReviewed: false,
    retentionDays: 365,
    scopeType: "PLATFORM",
    updatedAt: "2026-12-01T00:00:00Z",
    ...over,
  });

  it("lets the platform policy be changed but not removed, and a country or school override be both", () => {
    const [group] = groupPolicies(
      [{ code: "NOTIFICATIONS", module: "notifications", action: "DELETE" }],
      [policy({}), policy({ id: "p-country", scopeType: "COUNTRY", countryCode: "KE", retentionDays: 90 }), policy({ id: "p-school", scopeType: "SCHOOL", schoolId: SCHOOL_ID, retentionDays: 30 })],
    );
    const html = intl(<PolicyGroupCard group={group!} schools={[{ id: SCHOOL_ID, name: "Sunrise" }]} onEdit={() => undefined} onRemove={() => undefined} />);
    expect(html.match(new RegExp(en.console.governance.retention.change, "g"))).toHaveLength(3);
    expect(html.match(new RegExp(`>${en.console.governance.retention.remove}<`, "g"))).toHaveLength(2);
    expect(html).toContain("Country KE");
    expect(html).toContain("School Sunrise");
  });

  it("says that a category without a platform policy is never purged", () => {
    const [group] = groupPolicies([{ code: "NOTIFICATIONS", module: "notifications", action: "DELETE" }], []);
    const html = intl(<PolicyGroupCard group={group!} schools={[]} onEdit={() => undefined} onRemove={() => undefined} />);
    expect(html).toContain(en.console.governance.retention.noPlatformPolicy);
  });
});

describe("shared parts", () => {
  const hold = (over: Partial<Parameters<typeof HoldRows>[0]["holds"][number]> = {}) => ({
    id: "h1",
    placedAt: "2026-12-01T10:00:00Z",
    placedBy: ME,
    reasonCode: "LITIGATION" as const,
    targetId: CHILD,
    targetType: "USER" as const,
    ...over,
  });
  const rows = (holds: ReturnType<typeof hold>[], canRelease: () => boolean) =>
    intl(<HoldRows holds={holds} formatInstant={(i) => i} canRelease={canRelease} onRelease={() => undefined} />);

  it("offers to lift a hold in force that the viewer may lift, never a lifted one", () => {
    expect(rows([hold()], () => true)).toContain(en.governance.hold.lift);
    expect(rows([hold()], () => false)).not.toContain(en.governance.hold.lift);
    expect(rows([hold({ releasedAt: "2026-12-02T10:00:00Z" })], () => true)).not.toContain(en.governance.hold.lift);
  });

  it("shows a hold's note as plain text and the target by the start of its id", () => {
    const html = rows([hold({ note: "<b>case</b> 12" })], () => true);
    expect(html).toContain("&lt;b&gt;case&lt;/b&gt; 12");
    expect(html).toContain("22222222");
    expect(html).not.toContain(CHILD);
  });

  it("names every status the API can send, public and stored", () => {
    for (const status of PUBLIC_STATUSES) expect(intl(<StatusBadge kind="public" status={status} />)).toContain(en.governance.status.public[status]);
    for (const status of STORED_STATUSES) expect(intl(<StatusBadge kind="stored" status={status} />)).toContain(en.governance.status.stored[status]);
  });
});
