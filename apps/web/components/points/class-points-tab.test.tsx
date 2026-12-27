import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { pk } from "@/lib/points/queries";
import type { ClassView } from "@/lib/school/queries";
import { ClassPointsTab } from "./class-points-tab";

vi.mock("@/components/school/school-context", () => ({
  useSchool: () => ({ school: { id: "s1", slug: "riverside" }, permissions: new Set<string>() }),
}));
vi.mock("./points-provider", () => ({ usePointsFeedback: () => ({ muted: false, setMuted: () => undefined, reducedMotion: false }) }));
vi.mock("@/i18n/navigation", () => ({ Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => <a href={href} {...rest}>{children}</a> }));
vi.mock("@/components/school/student-avatar", () => ({ StudentAvatar: ({ name }: { name: string }) => <span data-testid="avatar">{name[0]}</span> }));

const cls = (over: Partial<ClassView> = {}) =>
  ({ id: "c1", name: "Grade 5A", status: "ACTIVE", myMembership: "TEACHER", myTeacherRole: "LEAD", ...over }) as ClassView;

const student = (id: string, displayName: string, total: number) => ({ studentId: id, displayName, total, accessLevel: "BASIC" });

function render(c: ClassView, students = [student("a", "Abel Tadesse", 7), student("b", "Samuel Alem", -2), student("c", "Hana Negese", 0)], canPrintCertificates = false) {
  const client = new QueryClient();
  client.setQueryData(pk.overview("s1", "c1"), {
    academicYearId: "y1",
    classId: "c1",
    settings: { badgesEnabled: true, leaderboardEnabled: false, needsWorkEnabled: true, undoWindowSeconds: 120 },
    students,
    total: 5,
    canPrintCertificates,
  });
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <ClassPointsTab cls={c} />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the class wall", () => {
  it("shows every student on a card with a point bubble, sorted by name, inside the wall panel", () => {
    const html = render(cls());
    expect(html).toContain('data-testid="class-wall"');
    expect(html.match(/data-testid="student-card"/g)).toHaveLength(3);
    expect(html.indexOf("Abel Tadesse")).toBeLessThan(html.indexOf("Hana Negese"));
    expect(html.indexOf("Hana Negese")).toBeLessThan(html.indexOf("Samuel Alem"));
    expect(html.match(/data-testid="point-bubble"/g)).toHaveLength(3);
  });

  it("colours a bubble green for points and warm coral below zero, with dark text on both", () => {
    const html = render(cls());
    const bubbles = [...html.matchAll(/data-testid="point-bubble"[^>]*class="([^"]+)"[^>]*>(-?\d+)</g)];
    const byValue = Object.fromEntries(bubbles.map((m) => [m[2], m[1]]));
    expect(byValue["7"]).toContain("bg-points-positive");
    expect(byValue["-2"]).toContain("bg-points-needs-work");
    expect(byValue["0"]).toContain("bg-points-positive");
    for (const classes of Object.values(byValue)) expect(classes).toContain("text-slate-950");
  });

  it("shows the class total with the toolbar actions a teacher of the class has", () => {
    const html = render(cls());
    expect(html).toContain('data-testid="class-total"');
    expect(html).toContain("Class total: 5 points · 3 students");
    expect(html).toContain('data-testid="award-whole-class"');
    expect(html).toContain('data-testid="select-mode"');
    expect(html).toContain('data-testid="mute-toggle"');
  });

  it("is read-only for an archived class: no award actions, the cards are disabled", () => {
    const html = render(cls({ status: "ARCHIVED" }));
    expect(html).not.toContain('data-testid="award-whole-class"');
    expect(html).not.toContain('data-testid="select-mode"');
    expect(html.match(/data-testid="student-card"[^>]*disabled/g)).toHaveLength(3);
  });

  it("says so, and shows no wall, to somebody who may not use points in this class", () => {
    const html = render(cls({ myMembership: undefined, myTeacherRole: undefined }));
    expect(html).not.toContain("student-card");
    expect(html).toContain(messages.en.school.points.notForYou);
  });

  it("offers 'Print certificates' only when the API says the class may print them, as a link with ids only", () => {
    const on = render(cls(), undefined, true);
    expect(on).toContain('data-testid="print-certificates"');
    expect(on).toContain('href="/s/riverside/classes/c1/certificates"');
    expect(render(cls(), undefined, false)).not.toContain("print-certificates");
  });

  it("offers a name search only in a class larger than twelve, with every student still on the wall", () => {
    expect(render(cls())).not.toContain('data-testid="wall-search"');
    const big = Array.from({ length: 13 }, (_, i) => student(`s${i}`, `Student ${String(i).padStart(2, "0")}`, i));
    const html = render(cls(), big);
    expect(html).toContain('data-testid="wall-search"');
    expect(html).toContain(messages.en.school.points.search);
    expect(html).toMatch(/<label[^>]*for="([^"]+)"[^>]*>[^<]*Search by name/);
    expect(html.match(/data-testid="student-card"/g)).toHaveLength(13);
    expect(html).not.toContain('data-testid="wall-no-match"');
  });
});
