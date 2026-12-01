import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import type { ClassCardModel } from "@/lib/school/class-view";
import { ClassBanner } from "./class-banner";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));

const card = (over: Partial<ClassCardModel> = {}): ClassCardModel => ({
  id: "c1",
  name: "Grade 5A",
  icon: "🔬",
  color: "#FDE68A",
  grade: "Grade 5",
  year: "2018 E.C.",
  studentCount: 24,
  teacherCount: 2,
  archived: false,
  myTeacherRole: "LEAD",
  ...over,
});

const render = (c: ClassCardModel) =>
  renderToStaticMarkup(<ClassBanner card={c} backHref="/s/riverside/classes" backLabel="All classes" studentsLabel="24 students" archivedLabel="Archived" />);

describe("the class banner", () => {
  it("is the one h1 of the page, with the name, grade and year, the student count and a way back", () => {
    const html = render(card());
    expect(html.match(/<h1[ >]/g)).toHaveLength(1);
    expect(html).toContain("Grade 5A");
    expect(html).toContain("Grade 5 · 2018 E.C.");
    expect(html).toContain("24 students");
    expect(html).toContain('href="/s/riverside/classes"');
    expect(html).toContain("All classes");
  });

  it("takes the class's own colour and picks black or white text by contrast", () => {
    expect(render(card({ color: "#FDE68A" }))).toMatch(/background-color:\s*#FDE68A;\s*color:\s*#000000/i);
    expect(render(card({ color: "#7C3AED" }))).toMatch(/background-color:\s*#7C3AED;\s*color:\s*#ffffff/i);
    expect(render(card({ color: "#10B98A" }))).toMatch(/color:\s*#000000/i);
  });

  it("marks an archived class and hides the decoration from assistive technology", () => {
    expect(render(card({ archived: true }))).toContain("Archived");
    expect(render(card())).not.toContain("Archived");
    expect(render(card()).match(/aria-hidden="true"/g)!.length).toBeGreaterThanOrEqual(4);
  });

  it("shows no grade line when the class has neither a grade nor a year", () => {
    const html = render(card({ grade: null, year: null }));
    expect(html).not.toContain("·");
  });
});
