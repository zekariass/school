import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { SP } from "@/lib/school/access";
import { fk, type Post } from "@/lib/feed/queries";
import { ApprovalsView } from "./approvals-view";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string | Date) => String(instant),
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/s/sunrise/feed/approvals",
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: {} as never };

function pending(over: Partial<Post>): Post {
  return {
    id: "p1",
    schoolId: "sch-1",
    scope: "CLASS",
    classId: "c1",
    status: "PENDING_APPROVAL",
    postType: "POST",
    author: { role: "GUARDIAN" },
    body: "A photo of our reading corner",
    media: [],
    tags: [],
    reactionCounts: {},
    rights: {},
    commentCount: 0,
    createdAt: "2026-12-01T08:00:00Z",
    ...over,
  } as Post;
}

function render(posts: Post[], permissions: string[] = [SP.feedManage]) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(fk.pending(SCHOOL.id), { pages: [{ items: posts, nextCursor: null }], pageParams: [undefined] });
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={permissions} isTeacher={false} isStaff>
          <ApprovalsView />
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the approval queue", () => {
  it("shows how many are waiting and marks each card as waiting", () => {
    const html = render([pending({ id: "a" }), pending({ id: "b" })]);
    expect(html).toContain("2 contributions are waiting");
    expect(html.match(/data-testid="pending-card"/g)).toHaveLength(2);
    expect(html.match(/Waiting for approval/g)).toHaveLength(2);
    expect(render([pending({ id: "a" })])).toContain("1 contribution is waiting");
  });

  it("gives a text-only contribution a plain line and still offers approve and reject", () => {
    const html = render([pending({})]);
    expect(html).toContain('data-testid="approve"');
    expect(html).toContain('data-testid="reject"');
    expect(html).not.toContain('data-testid="consent-status"');
  });

  it("says when the photos have no tags yet, with an icon and as a note", () => {
    const html = render([pending({ media: [{ mediaId: "00000000-0000-4000-8000-000000000001", kind: "IMAGE", position: 0 }] as never })]);
    expect(html).toContain('data-testid="consent-status"');
    expect(html).toContain('role="note"');
    expect(html).toContain("<svg");
  });

  it("shows a friendly empty state without the count", () => {
    const html = render([]);
    expect(html).toContain('role="status"');
    expect(html).toContain("Nothing is waiting for approval.");
    expect(html).not.toContain('data-testid="waiting-count"');
  });
});
