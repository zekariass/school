import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { StudentNav } from "@/components/student/student-nav";
import { FamilyNav } from "@/components/family/family-nav";
import { ak } from "@/lib/assignments/queries";
import { familyKeys } from "@/lib/family/queries";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/assignments",
}));

const hrefs = (html: string) => [...html.matchAll(/href="([^"]+)"/g)].map((m) => m[1]);

function render(ui: React.ReactNode, seed: (client: QueryClient) => void = () => undefined) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{ui}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const EMPTY_PAGE = { items: [], nextCursor: null };

describe("the work pill of a student", () => {
  const schools = [{ schoolId: "sch-1", studentId: "stu-1" }];

  it("is not offered before the API has answered, or when no school has assignments on", () => {
    expect(hrefs(render(<StudentNav schools={schools} />))).not.toContain("/assignments");
    expect(hrefs(render(<StudentNav />))).toEqual(["/student-app", "/points", "/portfolio", "/messages", "/calendar"]);
  });

  it("is offered, after the portfolio, once a school answered the list", () => {
    const html = render(<StudentNav schools={schools} />, (c) => c.setQueryData(ak.probe("sch-1", "stu-1"), EMPTY_PAGE));
    expect(hrefs(html)).toEqual(["/student-app", "/points", "/portfolio", "/assignments", "/messages", "/calendar"]);
    expect(html).toContain("Assignments");
    expect(html.match(/aria-current="page"/g)).toHaveLength(1);
  });
});

describe("the work pill of a guardian", () => {
  const child = (studentId: string, canViewAcademics: boolean) => ({ studentId, givenName: "A", displayName: "A B", permissions: { canViewAcademics }, schools: [{ schoolId: "sch-1", schoolName: "S", schoolSlug: "s", classes: [] }] });

  it("is offered only once a child's school answered", () => {
    const seed = (c: QueryClient) => c.setQueryData(familyKeys.children, { children: [child("k1", true)], pendingLinks: [] });
    expect(hrefs(render(<FamilyNav />, seed))).not.toContain("/family/assignments");
    const html = render(<FamilyNav />, (c) => {
      seed(c);
      c.setQueryData(ak.probe("sch-1", "k1"), EMPTY_PAGE);
    });
    expect(hrefs(html)).toEqual(["/family", "/family/portfolio", "/family/assignments", "/announcements", "/messages", "/calendar", "/family/consent"]);
  });

  it("does not ask about a child whose academics the guardian may not see", () => {
    const html = render(<FamilyNav />, (c) => {
      c.setQueryData(familyKeys.children, { children: [child("k2", false)], pendingLinks: [] });
      c.setQueryData(ak.probe("sch-1", "k2"), EMPTY_PAGE);
    });
    expect(hrefs(html)).not.toContain("/family/assignments");
  });
});
