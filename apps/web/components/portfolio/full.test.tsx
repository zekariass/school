import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import type { MyChild } from "@/lib/family/queries";
import { pfk, type PortfolioCapabilities, type PortfolioCollection, type PortfolioFeedback, type PortfolioItem } from "@/lib/portfolio/queries";
import { ClassCollections } from "./class-collections";
import { CollectionDetail } from "./collection-detail";
import { FamilyCollections } from "./family-collections";
import { FeedbackPanel } from "./feedback-panel";
import { HistoryPanel } from "./history-panel";
import { ItemDetail } from "./item-detail";
import { StudentPortfolio } from "./student-portfolio";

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

const pages = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: undefined }], pageParams: [undefined] });

const caps = (over: Partial<PortfolioCapabilities> = {}): PortfolioCapabilities => ({
  captureClassIds: [],
  itemTypes: ["TEXT"],
  unsupportedItemTypes: [],
  maxVisibility: "GUARDIANS",
  ...over,
});

const item = (over: Partial<PortfolioItem> = {}): PortfolioItem => ({
  id: "i1",
  schoolId: "sch-1",
  student: { studentId: "s1", displayName: "Amina Bekele" },
  itemType: "TEXT",
  title: "A poem",
  status: "APPROVED",
  visibility: "GUARDIANS",
  effectiveVisibility: "GUARDIANS",
  createdByRole: "STUDENT",
  media: [],
  capabilities: {},
  ...over,
});

const collection = (over: Partial<PortfolioCollection> = {}): PortfolioCollection => ({
  id: "col1",
  schoolId: "sch-1",
  student: { studentId: "s1", displayName: "Amina Bekele" },
  title: "Term one",
  collectionType: "PROJECT",
  status: "APPROVED",
  visibility: "GUARDIANS",
  effectiveVisibility: "GUARDIANS",
  itemCount: 1,
  items: [item()],
  capabilities: {},
  ...over,
});

const detail = (data: PortfolioCollection, selfStudentId?: string) =>
  render(<CollectionDetail schoolId="sch-1" collectionId={data.id} selfStudentId={selfStudentId} />, (c) => c.setQueryData(pfk.collection("sch-1", data.id), data));

describe("a collection", () => {
  it("gives a guardian the work and nothing to do: no controls, no history", () => {
    const html = detail(collection());
    expect(html).toContain("Term one");
    expect(html).toContain("A poem");
    expect(html).toContain('href="/portfolio/items/sch-1/i1"');
    expect(html).not.toContain("portfolio-collection-actions");
    expect(html).not.toContain("portfolio-history");
  });

  it("offers the student what the capabilities say, with the teacher's note", () => {
    const html = detail(collection({ status: "CHANGES_REQUESTED", reviewNote: "Add one more", capabilities: { canEdit: true, canSubmit: true, canDelete: true } }), "s1");
    expect(html).toContain("Add one more");
    expect(html).toContain("portfolio-collection-action-edit");
    expect(html).toContain("Send again for review");
    expect(html).not.toContain("portfolio-collection-action-review");
    expect(html).toContain("portfolio-history");
  });

  it("offers a reviewer the review of a submitted collection", () => {
    const html = detail(collection({ status: "SUBMITTED", capabilities: { canReview: true, canDelete: true } }));
    expect(html).toContain("portfolio-collection-action-review");
    expect(html).not.toContain("portfolio-collection-action-submit");
  });
});

const feedback = (over: Partial<PortfolioFeedback> = {}): PortfolioFeedback => ({
  id: "f1",
  authorName: "Mr Dawit",
  body: "Strong opening",
  rubricTitle: "Writing",
  score: 6,
  maxScore: 8,
  scores: [{ criterionId: "c1", criterionTitle: "Ideas", levelId: "l1", levelLabel: "Good", points: 3, maxPoints: 4, weight: 1, comment: "Clear" }],
  status: "PUBLISHED",
  createdAt: "2026-12-01T08:00:00Z",
  ...over,
});

const panel = (data: PortfolioItem, list: PortfolioFeedback[]) => render(<FeedbackPanel item={data} />, (c) => c.setQueryData(pfk.feedback("sch-1", data.id), pages(list)));

describe("formal feedback", () => {
  it("shows the note and the rubric snapshot with no controls to a family", () => {
    const html = panel(item({ feedbackCount: 1 }), [feedback()]);
    for (const text of ["Mr Dawit", "Strong opening", "Writing", "Ideas", "Good", "3 of 4", "Clear", "Score: 6 of 8"]) expect(html).toContain(text);
    expect(html).not.toContain("portfolio-feedback-new");
    expect(html).not.toContain("portfolio-feedback-edit");
    expect(html).not.toContain("portfolio-feedback-retract");
  });

  it("offers writing, changing and withdrawing only when the API says so", () => {
    const html = panel(item({ capabilities: { canGiveFeedback: true } }), [feedback({ mine: true, canEdit: true, canRetract: true })]);
    expect(html).toContain("portfolio-feedback-new");
    expect(html).toContain("portfolio-feedback-edit");
    expect(html).toContain("portfolio-feedback-retract");
  });
});

describe("featured work on the item page", () => {
  const page = (data: PortfolioItem) => render(<ItemDetail schoolId="sch-1" itemId={data.id} />, (c) => c.setQueryData(pfk.item("sch-1", data.id), data));

  it("keeps the class feature as it was for a school without the full portfolio", () => {
    const html = page(item({ capabilities: { canFeature: true } }));
    expect(html).toContain("portfolio-action-feature");
    expect(html).not.toContain("portfolio-action-feature-school");
    expect(html).not.toContain("portfolio-feedback");
  });

  it("names a school feature and offers its holders to lower it", () => {
    const html = page(item({ featured: true, featuredScope: "SCHOOL", capabilities: { canFeature: true, canFeatureForSchool: true } }));
    expect(html).toContain("Featured for the school");
    expect(html).toContain("portfolio-action-feature-class");
    expect(html).not.toContain('data-testid="portfolio-action-feature-school"');
  });

  it("shows the scope of a feature in the history as words, not as a code", () => {
    const html = render(<HistoryPanel schoolId="sch-1" itemId="i1" />, (c) =>
      c.setQueryData(pfk.history("sch-1", "i1"), [{ id: "h1", action: "FEATURED", actorRole: "TEACHER", note: "SCHOOL", createdAt: "2026-12-01T08:00:00Z" }]),
    );
    expect(html).toContain("For the whole school");
    expect(html).not.toContain(">SCHOOL<");
  });
});

describe("the student's page", () => {
  const student = (data: PortfolioCapabilities) =>
    render(<StudentPortfolio schools={[{ schoolId: "sch-1", schoolName: "Sunrise", studentId: "s1" }]} />, (c) => c.setQueryData(pfk.capabilities("sch-1"), data));

  it("has no collections tab until the school has the full portfolio", () => {
    expect(student(caps({ studentMayCreate: true }))).not.toContain("tab-portfolio-collections");
    expect(student(caps({ studentMayCreate: true, fullEnabled: true, studentMayCurate: true }))).toContain("tab-portfolio-collections");
  });
});

describe("the class page", () => {
  const classPart = (reviewer: boolean) =>
    render(<ClassCollections classId="c1" reviewer={reviewer} />, (c) => {
      c.setQueryData(pfk.collectionQueue("sch-1", "c1"), pages([collection({ status: "SUBMITTED" })]));
      c.setQueryData(pfk.classShowcase("sch-1", "c1"), pages([item({ featured: true, featuredScope: "CLASS" })]));
    });

  it("lists the collections to review for a reviewer, linking inside the workspace, and the showcase", () => {
    const html = classPart(true);
    expect(html).toContain('href="/s/sunrise/portfolio/collections/col1"');
    expect(html).toContain("1 piece of work");
    expect(html).toContain('href="/s/sunrise/portfolio/items/i1"');
  });

  it("has no queue for someone who is not a reviewer", () => {
    expect(classPart(false)).not.toContain("portfolio-collection-queue");
  });
});

describe("the family's view", () => {
  const children = [{ studentId: "s1", givenName: "Amina", displayName: "Amina Bekele", schools: [{ schoolId: "sch-1", schoolName: "Sunrise" }] }] as unknown as MyChild[];

  it("shows nothing for a school without the full portfolio", () => {
    expect(render(<FamilyCollections childrenShown={children} />, (c) => c.setQueryData(pfk.capabilities("sch-1"), caps()))).toBe("");
  });

  it("lists the approved collections the API gives", () => {
    const html = render(<FamilyCollections childrenShown={children} />, (c) => {
      c.setQueryData(pfk.capabilities("sch-1"), caps({ fullEnabled: true }));
      c.setQueryData(pfk.collections("sch-1", "s1"), pages([collection()]));
    });
    expect(html).toContain('href="/portfolio/collections/sch-1/col1"');
    expect(html).toContain("Term one");
  });
});
