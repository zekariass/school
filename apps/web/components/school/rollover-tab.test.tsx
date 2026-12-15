import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { SP } from "@/lib/school/access";
import { sk } from "@/lib/school/queries";
import type { RolloverJob } from "@/lib/school/rollover";
import { RolloverTab } from "./rollover-tab";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string) => instant.slice(0, 10),
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children }: { href: string; children: React.ReactNode }) => <a href={href}>{children}</a>,
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: {} as never };
const YEAR_OLD = { id: "y1", name: "2026/27", startsOn: "2026-09-01", endsOn: "2027-07-01", status: "ACTIVE", current: true };
const YEAR_NEW = { id: "y2", name: "2027/28", startsOn: "2027-09-01", endsOn: "2028-07-01", status: "PLANNED", current: false };

function job(status: RolloverJob["status"], id = `job-${status}`): RolloverJob {
  return {
    id,
    status,
    fromYearId: "y1",
    toYearId: "y2",
    copyLeadTeacher: false,
    createdAt: "2027-07-02T08:00:00Z",
    planned: { classesToCreate: 2, classesToReuse: 0, conflicts: 0, graduating: 3, heldBack: 1, promoted: 20, skippedStudents: 0, sourceClasses: 2 },
    result: { classesCreated: 1, classesReused: 0, graduated: 0, heldBack: 0, promoted: 9, sourceClassesDone: 1 },
  };
}

function render(years: unknown[], jobs: RolloverJob[] = []) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false, staleTime: Infinity } } });
  client.setQueryData(sk.years(SCHOOL.id), years);
  client.setQueryData(sk.grades(SCHOOL.id), []);
  client.setQueryData(["school", SCHOOL.id, "rollovers"], jobs);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={[SP.academic]} isTeacher={false} isStaff>
          <RolloverTab />
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the year-end rollover tab", () => {
  it("asks for the new year first when only one year exists", () => {
    const html = render([YEAR_OLD]);
    expect(html).toContain("Add the new school year");
    expect(html).not.toContain("Show the plan");
  });

  it("waits for the new year before showing the plan", () => {
    const html = render([YEAR_OLD, YEAR_NEW]);
    expect(html).toContain("Choose the years");
    expect(html).toContain(">From<");
    expect(html).toContain(">To<");
    // No "To" year yet: the button is there but disabled, and nothing is planned.
    expect(html).toMatch(/<button[^>]*disabled=""[^>]*>[\s\S]*?Show the plan/);
    expect(html).not.toContain("Check the plan");
  });

  it("lists earlier moves and offers to continue one that stopped half way, never a mere or replaced preview", () => {
    const html = render([YEAR_OLD, YEAR_NEW], [job("COMMITTING"), job("COMPLETED"), job("PREVIEWED"), job("CANCELLED")]);
    expect(html).toContain("Earlier moves");
    expect(html).toContain("Stopped before it finished");
    expect(html).toContain("Done");
    expect(html).not.toContain(">Planned<");
    expect(html).not.toContain(">Replaced<");
    expect(html.match(/>Continue</g)?.length).toBe(1);
    expect(html).toContain("9 moved up, 0 repeated, 0 graduated");
  });
});
