import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { pk, type StudentPoints } from "@/lib/points/queries";
import { StudentPointsTabs } from "./student-points-tabs";

// The badges list links to the certificate page, through next-intl's Link.
vi.mock("@/i18n/navigation", () => ({ Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => <a href={href} {...rest}>{children}</a> }));

const section = { total: 12, positiveTotal: 14, needsWorkTotal: 2, categories: [] };
const points = { displayName: "Abel", school: section, home: section, badges: [] } as unknown as StudentPoints;
const schools = [
  { schoolId: "s1", schoolName: "Riverside", studentId: "k1" },
  { schoolId: "s2", schoolName: "Hillside", studentId: "k2" },
];

function render(list = schools.slice(0, 1), locale: "en" | "am" = "en") {
  const client = new QueryClient();
  for (const s of list) client.setQueryData(pk.student(s.schoolId, s.studentId), points);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]}>
      <QueryClientProvider client={client}>
        <StudentPointsTabs schools={list} />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the student's points page", () => {
  it("offers school points, home points, badges and attendance as tabs, in either language", () => {
    for (const locale of ["en", "am"] as const) {
      const html = render(schools.slice(0, 1), locale);
      expect(html.match(/role="tab"/g)).toHaveLength(4);
    }
    const html = render();
    for (const label of ["School", "Home", "Badges", "Attendance"]) expect(html).toContain(label);
  });

  it("opens on the school points and keeps home points, badges and attendance out of the page until picked", () => {
    const html = render();
    expect(html).toContain('data-testid="school-points-section"');
    expect(html).not.toContain('data-testid="home-points-section"');
    expect(html).not.toContain('data-testid="attendance-history"');
  });

  it("asks which school only when the student belongs to several", () => {
    expect(render()).not.toContain('role="combobox"');
    expect(render(schools)).toContain('role="combobox"');
  });

  it("says so when there is no school", () => {
    expect(render([])).toContain("not");
  });
});
