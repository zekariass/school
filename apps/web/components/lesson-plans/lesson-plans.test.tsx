import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { lk } from "@/lib/library/queries";
import { ck } from "@/lib/curriculum/queries";
import { lpk } from "@/lib/lesson-plans/queries";
import type { Capabilities, Plan, PlanSummary } from "@/lib/lesson-plans/types";
import { LessonPlansView } from "./lesson-plans-view";
import { PlanDetail } from "./plan-detail";
import { PlanEditor } from "./plan-editor";

// The display calendar needs the place providers of the real app: a plain formatter stands in for it.
vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useFormatInstant: () => (instant: string | Date) => String(instant),
}));

// next-intl's navigation helpers need Next's runtime; the screens only use `Link` for plain anchors.
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children }: { href: string; children: React.ReactNode }) => <a href={href}>{children}</a>,
  useRouter: () => ({ push: () => undefined }),
}));

const QUIET = { defaultOptions: { queries: { retryOnMount: false } } };
const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: { languageCodes: ["en"] } as never };
const T = messages.en.school.lessonPlans;

function page(client: QueryClient, node: React.ReactNode) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={[]} isTeacher isStaff={false}>
          {node}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const unescape = (html: string) => html.replaceAll("&#x27;", "'").replaceAll("&amp;", "&");

const caps = (over: Partial<Capabilities> = {}): Capabilities => ({
  enabled: true,
  canCreate: false,
  canReview: false,
  canReadAll: false,
  canManage: false,
  timetableAvailable: false,
  ...over,
});

function withCaps(value: Capabilities) {
  const client = new QueryClient(QUIET);
  client.setQueryData(lpk.capabilities(SCHOOL.id), value);
  return client;
}

const SUMMARY: PlanSummary = {
  id: "plan-1",
  planLevel: "DAILY",
  title: "Halves and quarters",
  status: "DRAFT",
  ownerId: "u1",
  ownerName: "Abebe",
  classId: "c1",
  className: "5A",
  subjectId: "s1",
  subjectName: "Maths",
  academicYearId: "y1",
  planDate: "2026-12-03",
  revision: 1,
  updatedAt: "2026-12-01T08:00:00Z",
};

/** A format the code has never heard of, marked as a sample by the API. */
function plan(over: Partial<Plan> = {}, summary: Partial<PlanSummary> = {}): Plan {
  return {
    plan: { ...SUMMARY, ...summary },
    template: {
      id: "t1",
      code: "ANY_FORMAT",
      planLevel: "DAILY",
      name: { en: "Our own format" },
      source: "PLATFORM",
      sample: true,
      templateVersion: 1,
      active: true,
      isDefault: false,
      fields: [
        { key: "aim", type: "TEXT", required: true, maxLength: 100, label: { en: "What we aim at" } },
        { key: "steps", type: "ACTIVITIES", required: true, maxLength: 200, label: { en: "How the lesson goes" } },
        { key: "after", type: "LONG_TEXT", required: false, maxLength: 500, label: { en: "Afterwards" } },
      ],
    },
    content: { aim: "Share <b>fairly</b> https://example.org", steps: [{ description: "Cut an injera", minutes: 10 }] },
    version: 3,
    resources: [],
    revisions: [],
    reviews: [],
    actions: { canEdit: false, canSubmit: false, canReview: false, canArchive: false, canDelete: false },
    ...over,
  };
}

function detail(value: Plan, extra?: (client: QueryClient) => void) {
  const client = withCaps(caps({ canCreate: true }));
  client.setQueryData(lpk.plan(SCHOOL.id, value.plan.id), value);
  client.setQueryData(lpk.objectives(SCHOOL.id, value.plan.id), []);
  extra?.(client);
  return unescape(page(client, <PlanDetail planId={value.plan.id} />));
}

describe("the list page", () => {
  it("says lesson planning is off, and offers nothing else, while the school has not switched it on", () => {
    const html = unescape(page(withCaps(caps({ enabled: false, canCreate: true })), <LessonPlansView />));
    expect(html).toContain(T.gate.off);
    expect(html).not.toContain('data-testid="lesson-plans-new"');
    expect(html).not.toContain('data-testid="lesson-plans-tab-');
  });

  it("gives a teacher their own plans and the create button, and no week planning without the timetable", () => {
    const html = page(withCaps(caps({ canCreate: true })), <LessonPlansView />);
    expect(html).toContain('data-testid="lesson-plans-tab-mine"');
    expect(html).toContain('data-testid="lesson-plans-new"');
    expect(html).not.toContain('data-testid="lesson-plans-week"');
    expect(html).not.toContain('data-testid="lesson-plans-tab-review"');
  });

  it("offers week planning and the review queue when the API says so", () => {
    const html = page(withCaps(caps({ canCreate: true, canReview: true, timetableAvailable: true })), <LessonPlansView />);
    expect(html).toContain('data-testid="lesson-plans-week"');
    expect(html).toContain('data-testid="lesson-plans-tab-review"');
  });

  it("lists the plans the API sent, with ids only in the link", () => {
    const client = withCaps(caps({ canCreate: true }));
    client.setQueryData(lpk.list(SCHOOL.id, { scope: "MINE" }), { pages: [{ items: [SUMMARY] }], pageParams: [undefined] });
    const html = page(client, <LessonPlansView />);
    expect(html).toContain("Halves and quarters");
    expect(html).toContain('href="/s/sunrise/lesson-plans/plan-1"');
  });
});

describe("a plan", () => {
  it("lays the sections out from the template, as plain text, and says that a sample is not official", () => {
    const html = detail(plan());
    expect(html.indexOf("What we aim at")).toBeLessThan(html.indexOf("How the lesson goes"));
    expect(html.indexOf("How the lesson goes")).toBeLessThan(html.indexOf("Afterwards"));
    expect(html).toContain("Cut an injera");
    expect(html).toContain("10 min");
    expect(html).toContain("&lt;b&gt;fairly&lt;/b&gt;");
    expect(html).not.toContain('href="https://example.org');
    expect(html).toContain(T.sample.notice);
  });

  it("offers Print / PDF to every reader, whatever the plan's actions say", () => {
    const html = detail(plan());
    expect(html).toContain('data-testid="lesson-plan-print"');
    expect(html).toContain(T.detail.print);
  });

  it("does not call a format a sample when the API does not", () => {
    const value = plan();
    value.template.sample = false;
    expect(detail(value)).not.toContain(T.sample.notice);
  });

  it("offers exactly the actions the API allows", () => {
    const none = detail(plan());
    for (const action of ["edit", "submit", "archive", "delete"]) expect(none).not.toContain(`data-testid="lesson-plan-${action}"`);
    expect(none).not.toContain('data-testid="lesson-plan-review"');
    const author = detail(plan({ actions: { canEdit: true, canSubmit: true, canReview: false, canArchive: true, canDelete: true } }));
    for (const action of ["edit", "submit", "archive", "delete"]) expect(author).toContain(`data-testid="lesson-plan-${action}"`);
    const reviewer = detail(plan({ actions: { canEdit: false, canSubmit: false, canReview: true, canArchive: false, canDelete: false } }, { status: "SUBMITTED" }));
    expect(reviewer).toContain('data-testid="lesson-plan-approve"');
    expect(reviewer).toContain('data-testid="lesson-plan-request-changes"');
    expect(reviewer).not.toContain('data-testid="lesson-plan-edit"');
  });

  it("names the required sections still empty before a submission", () => {
    const html = detail(plan({ content: {}, actions: { canEdit: true, canSubmit: true, canReview: false, canArchive: true, canDelete: true } }));
    expect(html).toContain("Fill in before submitting: What we aim at, How the lesson goes");
  });

  it("shows submissions with their decisions and comments", () => {
    const html = detail(
      plan(
        {
          revisions: [{ revision: 1, submittedAt: "2026-12-01T08:00:00Z" }],
          reviews: [{ id: "r1", revision: 1, reviewerId: "u2", reviewerName: "Hana", decision: "CHANGES_REQUESTED", comment: "More time", decidedAt: "2026-12-02T08:00:00Z" }],
        },
        { status: "CHANGES_REQUESTED" },
      ),
    );
    expect(html).toContain("Read revision 1");
    expect(html).toContain("More time");
    expect(html).toContain("Hana");
    expect(html).toContain(T.statuses.CHANGES_REQUESTED);
  });

  it("offers objectives and library links only where the school has them", () => {
    const author = { canEdit: true, canSubmit: true, canReview: false, canArchive: true, canDelete: true };
    const off = detail(plan({ actions: author }));
    expect(off).not.toContain('data-testid="lesson-plan-objectives"');
    expect(off).not.toContain('data-testid="lesson-plan-resources"');
    const on = detail(plan({ actions: author }), (client) => {
      client.setQueryData(ck.capabilities(SCHOOL.id), { enabled: true });
      client.setQueryData(lk.capabilities(SCHOOL.id), {});
    });
    expect(on).toContain('data-testid="lesson-plan-objectives-edit"');
    expect(on).toContain('data-testid="lesson-plan-resources-edit"');
  });
});

describe("the editor", () => {
  const open = (value: Plan) => unescape(page(withCaps(caps({ canCreate: true })), <PlanEditor plan={value} onClose={() => undefined} onReload={async () => undefined} />));

  it("has one labelled card per section of the template, with what is stored, and the note about learners", () => {
    const html = open(plan());
    for (const label of ["What we aim at", "How the lesson goes", "Afterwards"]) expect(html).toContain(`aria-label="${label}"`);
    expect(html).toContain("Cut an injera");
    expect(html).toContain(T.editor.learnerNote);
    expect(html).not.toContain(T.editor.newRevisionNote);
    expect(html).not.toContain("maxLength");
  });

  it("says that saving starts a new revision when the plan was submitted", () => {
    expect(open(plan({}, { status: "APPROVED" }))).toContain(T.editor.newRevisionNote);
  });
});
