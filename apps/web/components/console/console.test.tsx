import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { P } from "@/lib/console/permissions";
import { queryKeys, type AuditEntry } from "@/lib/console/queries";
import type { AuditFilterValues } from "@/lib/console/audit-filters";
import { AuditScreen, entryDetails } from "./audit-view";
import { ConsoleProvider } from "./console-context";
import { PlatformNav } from "./platform-nav";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: (zone?: string) => (instant: string) => `${instant} [${zone ?? "none"}]`,
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/platform/audit-log",
  useRouter: () => ({ replace: () => undefined }),
}));
vi.mock("next/navigation", () => ({ useSearchParams: () => new URLSearchParams() }));

const en = messages.en;
const ACTOR = "3f2a9c1e-5b7d-4e8a-9a01-0c2d4e6f8a10";
const SCHOOL = "a1b2c3d4-e5f6-4789-8abc-def012345678";
const TARGET = "0badc0de-0000-4000-8000-000000000001";

function entry(over: Partial<AuditEntry> = {}): AuditEntry {
  return {
    id: 1,
    occurredAt: "2026-12-01T08:30:00Z",
    action: "user.locked",
    outcome: "SUCCESS",
    actorUserId: ACTOR,
    actorRoles: ["PLATFORM_ADMIN"],
    schoolId: SCHOOL,
    targetType: "USER",
    targetId: TARGET,
    requestId: "req-1",
    ip: "203.0.113.9",
    userAgent: "Mozilla/5.0",
    changes: { before: { status: "ACTIVE" }, after: { status: "LOCKED" } },
    metadata: { reasonCode: "ABUSE" },
    ...over,
  } as AuditEntry;
}

function screen(filters: AuditFilterValues, seed: AuditEntry[] | "error" | undefined, zone = "Europe/Berlin") {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  if (seed === "error") {
    client
      .getQueryCache()
      .build(client, { queryKey: queryKeys.audit(filters) })
      .setState({ status: "error", error: new Error("boom"), fetchStatus: "idle", fetchFailureCount: 1 } as never);
  } else if (seed) {
    client.setQueryData(queryKeys.audit(filters), { pages: [{ items: seed, nextCursor: "next" }], pageParams: [undefined] });
  }
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <QueryClientProvider client={client}>
        <AuditScreen filters={filters} timeZone={zone} onApply={() => undefined} />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the audit-log viewer", () => {
  it("shows time, action, outcome, actor with roles, school and target of each entry", () => {
    const html = screen({}, [entry()]);
    expect(html).toContain("2026-12-01T08:30:00Z [Europe/Berlin]");
    expect(html).toContain("user.locked");
    expect(html).toContain("SUCCESS");
    expect(html).toContain(ACTOR.slice(0, 8));
    expect(html).toContain("PLATFORM_ADMIN");
    expect(html).toContain(SCHOOL.slice(0, 8));
    expect(html).toContain("USER");
    expect(html).toContain(TARGET.slice(0, 8));
    // The full ids are in the tooltip and the accessible name, to be pressed to filter.
    expect(html).toContain(`title="${ACTOR}"`);
  });

  it("collapses changes and metadata as JSON and shows no address or browser", () => {
    const html = screen({}, [entry()]);
    expect(html).toMatch(/<details(?![^>]*\sopen)/);
    expect(html).toContain("&quot;changes&quot;");
    expect(html).toContain("&quot;reasonCode&quot;: &quot;ABUSE&quot;");
    expect(html).toContain("font-mono");
    expect(html).not.toContain("203.0.113.9");
    expect(html).not.toContain("Mozilla");
  });

  it("offers no details for an entry without changes or metadata, and no export", () => {
    const bare = entry({ changes: undefined, metadata: undefined, requestId: undefined });
    expect(entryDetails(bare)).toBeNull();
    const html = screen({}, [bare]);
    expect(html).not.toContain("<details");
    expect(html.toLowerCase()).not.toContain("csv");
    expect(html.toLowerCase()).not.toContain("export");
  });

  it("marks the active quick filter and fills the form from the filters", () => {
    const html = screen({ actionPrefix: "safeguarding.", schoolId: SCHOOL }, []);
    expect(html).toMatch(/aria-pressed="true"[^>]*>safeguarding\.</);
    expect(html).toMatch(/aria-pressed="false"[^>]*>moderation\./);
    expect(html).toContain('value="safeguarding."');
    expect(html).toContain(`value="${SCHOOL}"`);
    for (const chip of ["safeguarding.", "moderation.", "user.", "support."]) expect(html).toContain(`>${chip}<`);
  });

  it("says in which zone times are picked and shows the from and to as that zone's wall clock", () => {
    const html = screen({ from: "2026-12-01T08:30:00.000Z", to: "2026-12-01T17:00:00.000Z" }, [], "Europe/Berlin");
    expect(html).toContain("Times are picked and shown in Europe/Berlin.");
    expect(html).toContain('value="2026-12-01T09:30"');
    expect(html).toContain('value="2026-12-01T18:00"');
  });

  it("states its empty and error cases", () => {
    expect(screen({}, [])).toContain(en.console.audit.empty);
    // (the apostrophe of the sentence is HTML-escaped in the markup)
    expect(screen({}, "error")).toContain("load this. Please try again.");
  });

  it("offers more entries from the next cursor", () => {
    expect(screen({}, [entry()])).toContain(en.console.loadMore);
  });
});

function nav(permissions: string[], orientation: "vertical" | "horizontal" = "vertical") {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <ConsoleProvider permissions={permissions} userId="u-1">
        <PlatformNav orientation={orientation} />
      </ConsoleProvider>
    </NextIntlClientProvider>,
  );
}

describe("the platform navigation", () => {
  it("shows only the sections the person's permissions open, under their group", () => {
    const html = nav([P.auditRead, P.moderationManage]);
    expect(html).toContain(en.console.nav.audit);
    expect(html).toContain(en.console.nav.moderation);
    expect(html).not.toContain(en.console.nav.schools);
    expect(html).not.toContain(en.console.nav.safeguarding);
    expect(html).toContain(en.console.nav.groups.safety);
    expect(html).toContain(en.console.nav.groups.operations);
    expect(html).not.toContain(en.console.nav.groups.configuration);
  });

  it("shows just the overview without any console permission, and marks the current page", () => {
    const html = nav([]);
    expect(html).toContain(en.console.nav.overview);
    expect(html).not.toContain("<section");
    expect(nav([P.auditRead])).toContain('aria-current="page"');
  });

  it("is one flat row on a narrow screen", () => {
    const html = nav([P.auditRead, P.schoolRead], "horizontal");
    expect(html).toContain(en.console.nav.audit);
    expect(html).toContain(en.console.nav.schools);
    expect(html).not.toContain("<h2");
  });
});

describe("the console look", () => {
  it("styles the current page as the soft brand row, like the school sidebar", () => {
    const html = nav([P.auditRead]);
    expect(html).toMatch(/<a[^>]*(aria-current="page"[^>]*class="[^"]*|class="[^"]*)bg-primary-soft font-semibold text-brand/);
    expect(html).toContain("rounded-md");
    expect(html).not.toContain("rounded-full");
    expect(html).not.toContain("bg-primary text-primary-foreground");
  });

  it("has an icon and a tone for every section, so a new section cannot ship without one", async () => {
    const { SECTIONS } = await import("@/lib/console/permissions");
    const { SECTION_ICONS, SECTION_TONES } = await import("./section-icons");
    for (const s of SECTIONS) {
      expect(SECTION_ICONS[s.id], s.id).toBeDefined();
      expect(SECTION_TONES[s.id], s.id).toBeTruthy();
    }
  });
});
