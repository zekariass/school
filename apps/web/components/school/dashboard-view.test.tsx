import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { SP } from "@/lib/school/access";
import { sk } from "@/lib/school/queries";
import { DashboardView, quickActions } from "./dashboard-view";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: {} as never };
const COUNTS = { students: 24, teachers: 2, classes: 2, gradeLevels: 1, subjects: 3, hasCurrentYear: true };

function render(permissions: string[], counts: Partial<typeof COUNTS> = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(sk.summary(SCHOOL.id), { ...COUNTS, ...counts });
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={permissions} isTeacher={false} isStaff>
          <DashboardView />
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the administrator dashboard", () => {
  const all = [SP.read, SP.students, SP.staff, SP.classManage, SP.attendanceRead, SP.announcementsManage, SP.importManage];

  it("shows the three counts with icons and links only where the person may go", () => {
    const html = render(all);
    expect(html).toMatch(/data-testid="stat-students"[^>]*>24</);
    expect(html).toContain('href="/s/sunrise/students"');
    const limited = render([SP.read]);
    expect(limited).toMatch(/data-testid="stat-students"[^>]*>24</);
    expect(limited).not.toContain('href="/s/sunrise/students"');
    expect(html.match(/<svg/g)!.length).toBeGreaterThanOrEqual(3);
  });

  it("offers a quick action only with its permission", () => {
    const ids = (p: string[]) => quickActions("/s/x", new Set(p)).map((a) => a.id);
    expect(ids(all)).toEqual(["attendance", "announce", "addStudent", "import"]);
    expect(ids([SP.read])).toEqual([]);
    expect(ids([SP.attendanceManage, SP.students])).toEqual(["attendance", "addStudent"]);
    expect(render([SP.read])).not.toContain("Quick actions");
    expect(render(all)).toContain("Quick actions");
  });

  it("shows the checklist with a progress bar while setup is unfinished", () => {
    const html = render(all, { subjects: 0, teachers: 0 });
    expect(html).toContain('role="progressbar"');
    expect(html).toContain('aria-valuenow="4"');
    expect(html).toContain("Add subjects");
    expect(html).not.toContain('data-testid="setup-complete"');
  });

  it("collapses the checklist into one line once everything is done", () => {
    const html = render(all);
    expect(html).toContain('data-testid="setup-complete"');
    expect(html).not.toContain('role="progressbar"');
    expect(html).not.toContain("Add subjects");
  });
});
