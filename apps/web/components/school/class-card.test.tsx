import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import type { ClassView } from "@/lib/school/queries";
import { ClassCard } from "./class-card";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));
vi.mock("./school-context", () => ({ useSchool: () => ({ school: { id: "s1", slug: "riverside", name: "Riverside" } }) }));

const cls = (over: Partial<ClassView> = {}) =>
  ({
    id: "c1",
    name: "Grade 4B",
    color: "#7C3AED",
    icon: "📚",
    gradeLevelName: "Grade 4",
    academicYearName: "2018 E.C.",
    studentCount: 28,
    teacherCount: 0,
    status: "ACTIVE",
    myMembership: "TEACHER",
    myTeacherRole: "CO_TEACHER",
    ...over,
  }) as ClassView;

const render = (c: ClassView) =>
  renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={new QueryClient()}>
        <ClassCard cls={c} />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );

describe("the class card", () => {
  it("is one link to the class with a band in the class colour, the name and the counts", () => {
    const html = render(cls());
    expect(html.match(/<a /g)).toHaveLength(1);
    expect(html).toContain('href="/s/riverside/classes/c1"');
    expect(html).toMatch(/data-testid="class-card-band"[^>]*style="[^"]*#7C3AED[^"]*color:\s*#ffffff/i);
    expect(html).toContain("Grade 4B");
    expect(html).toContain("Grade 4 · 2018 E.C.");
    expect(html).toContain("28 students");
  });

  it("uses dark text on a light class colour and white on a dark one", () => {
    expect(render(cls({ color: "#FDE68A" }))).toMatch(/class-card-band[^>]*color:\s*#000000/i);
    expect(render(cls({ color: "#334155" }))).toMatch(/class-card-band[^>]*color:\s*#ffffff/i);
  });

  it("shows the teacher's role and marks an archived class", () => {
    expect(render(cls())).toContain("Co-teacher");
    const archived = render(cls({ status: "ARCHIVED" }));
    expect(archived).toContain("opacity-70");
  });
});
