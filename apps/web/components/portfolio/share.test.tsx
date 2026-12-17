import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { pfk, type PortfolioItem } from "@/lib/portfolio/queries";
import { GateNotice } from "./gate-notice";
import { ItemDetail } from "./item-detail";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string | Date) => `at ${String(instant)}`,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/portfolio",
  useRouter: () => ({ push: () => undefined, back: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "Africa/Nairobi", country: {} as never };

function render(ui: React.ReactNode, seed: (client: QueryClient) => void = () => undefined) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={[]} isTeacher isStaff={false}>
          {ui}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const item = (over: Partial<PortfolioItem> = {}): PortfolioItem => ({
  id: "i1",
  schoolId: "sch-1",
  student: { studentId: "s1", displayName: "Amina Bekele" },
  itemType: "PHOTO",
  title: "A paper boat",
  status: "APPROVED",
  visibility: "CLASS",
  effectiveVisibility: "CLASS",
  createdByRole: "STUDENT",
  media: [],
  capabilities: {},
  ...over,
});

const page = (data: PortfolioItem) => render(<ItemDetail schoolId="sch-1" itemId={data.id} />, (c) => c.setQueryData(pfk.item("sch-1", data.id), data));

describe("sharing an item to the class story (U-26)", () => {
  it("offers the button only when the item's own capabilities say so", () => {
    expect(page(item({ capabilities: { canShareToStory: true, canArchive: true } }))).toContain("portfolio-action-share");
    expect(page(item({ capabilities: { canArchive: true } }))).not.toContain("portfolio-action-share");
    // a student's own item page never carries the control: the API sends canShareToStory false
    expect(page(item({ capabilities: { canShareToStory: false } }))).not.toContain("portfolio-action-share");
  });

  it("says that the work is on the story, to whoever the API told", () => {
    const shared = { postId: "p1", classId: "c1", sharedAt: "2026-12-10T08:00:00Z" };
    const html = page(item({ sharedToStory: shared, capabilities: { canArchive: true } }));
    expect(html).toContain("portfolio-shared");
    expect(html).toContain("Shared to the class story on at 2026-12-10T08:00:00Z");
    expect(page(item())).not.toContain("portfolio-shared");
  });
});

describe("the consent gate for a sharer", () => {
  it("names the children without consent and advises waiting for the school, with no way to untag", () => {
    const html = render(
      <GateNotice error={{ kind: "consent_missing", students: [{ studentId: "s2", displayName: "Bethlehem" }] }} audience="sharer" onUntag={() => undefined} />,
    );
    expect(html).toContain("Bethlehem");
    expect(html).toContain("Nothing was shared");
    expect(html).not.toContain("portfolio-gate-untag");
  });

  it("asks for the sharer's own statement when nobody else is tagged", () => {
    const html = render(<GateNotice error={{ kind: "confirmation_required" }} audience="sharer" confirmed={false} onConfirmChange={() => undefined} />);
    expect(html).toContain("portfolio-gate-confirm");
    expect(html).toContain("I confirm that no child without media consent appears in these pictures.");
  });
});
