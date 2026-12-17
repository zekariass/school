import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { lpk } from "@/lib/lesson-plans/queries";
import type { Capabilities, LessonPlanReviewer, Template } from "@/lib/lesson-plans/types";
import { LessonPlansView } from "./lesson-plans-view";
import { ReviewerDialog } from "./reviewer-dialog";
import { FormatsPanel, LessonPlanSetupView, ReviewersPanel } from "./setup-view";
import { TemplateDialog } from "./template-dialog";

vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useFormatInstant: () => (instant: string | Date) => String(instant),
}));

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  useRouter: () => ({ push: () => undefined }),
}));

// A Radix dialog renders into a portal, which a server render does not make: the dialog's own look is tested with the dialog.
// Here only what the forms put inside it matters.
vi.mock("@/components/school/form-dialog", () => ({
  FormDialog: ({ title, description, children }: { title: string; description?: string; children: React.ReactNode }) => (
    <form>
      <h2>{title}</h2>
      <p>{description}</p>
      {children}
    </form>
  ),
}));

const QUIET ={ defaultOptions: { queries: { retryOnMount: false } } };
const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: { languageCodes: ["en", "am"] } as never };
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
const unescape = (html: string) => html.replaceAll("&#x27;", "'").replaceAll("&amp;", "&").replaceAll("&quot;", '"');

const caps = (over: Partial<Capabilities> = {}): Capabilities => ({
  enabled: true,
  canCreate: false,
  canReview: false,
  canReadAll: false,
  canManage: false,
  timetableAvailable: false,
  ...over,
});

const withCaps = (value: Capabilities) => {
  const client = new QueryClient(QUIET);
  client.setQueryData(lpk.capabilities(SCHOOL.id), value);
  return client;
};

const own: Template = {
  id: "t-own",
  code: "OUR_DAILY",
  name: { en: "Our daily plan" },
  planLevel: "DAILY",
  source: "SCHOOL",
  schoolId: SCHOOL.id,
  active: true,
  isDefault: true,
  sample: false,
  templateVersion: 3,
  fields: [
    { key: "goals", type: "LONG_TEXT", required: true, maxLength: 2000, label: { en: "Goals" } },
    { key: "steps", type: "ACTIVITIES", required: false, maxLength: 500, label: { en: "Steps" } },
  ],
};
const sample: Template = {
  ...own,
  id: "t-sample",
  code: "SAMPLE_DAILY",
  name: { en: "Daily plan (not an official format)" },
  source: "PLATFORM",
  schoolId: undefined,
  isDefault: false,
  sample: true,
  templateVersion: 1,
};

describe("the entry from the list page", () => {
  it("shows the link to formats and reviewers only when the API says canManage", () => {
    expect(page(withCaps(caps({ canCreate: true })), <LessonPlansView />)).not.toContain('data-testid="lesson-plans-setup-link"');
    const html = page(withCaps(caps({ canManage: true })), <LessonPlansView />);
    expect(html).toContain('data-testid="lesson-plans-setup-link"');
    expect(html).toContain('href="/s/sunrise/lesson-plans/setup"');
    expect(html).not.toContain('data-testid="lesson-plans-new"');
  });

  it("offers a reviewer who may not read everything the classes of the plans the API listed", () => {
    const client = withCaps(caps({ canReview: true }));
    client.setQueryData(lpk.list(SCHOOL.id, { scope: "TO_REVIEW" }), {
      pages: [{ items: [{ id: "p1", title: "Plan", classId: "c9", className: "Grade 9 (another teacher's)", planLevel: "DAILY", status: "SUBMITTED", revision: 1, updatedAt: "2026-12-01T00:00:00Z", subjectId: "s", ownerId: "o", academicYearId: "y" }] }],
      pageParams: [undefined],
    });
    // The review queue is the first tab for a reviewer who does not write; its class filter lists the class of the plan listed.
    expect(page(client, <LessonPlansView />)).toContain("Grade 9 (another teacher");
  });
});

describe("the setup page", () => {
  it("is switched off with the feature, and closed to people who may not manage", () => {
    expect(unescape(page(withCaps(caps({ enabled: false, canManage: true })), <LessonPlanSetupView />))).toContain(T.gate.off);
    const closed = unescape(page(withCaps(caps({ canCreate: true })), <LessonPlanSetupView />));
    expect(closed).toContain(T.setup.notAvailable);
    expect(closed).not.toContain('data-testid="lesson-plans-setup-tab-formats"');
  });

  it("offers the two tabs to a manager", () => {
    const html = page(withCaps(caps({ canManage: true })), <LessonPlanSetupView />);
    expect(html).toContain('data-testid="lesson-plans-setup-tab-formats"');
    expect(html).toContain('data-testid="lesson-plans-setup-tab-reviewers"');
  });
});

describe("formats", () => {
  const panel = (templates: Template[]) => {
    const client = withCaps(caps({ canManage: true }));
    client.setQueryData(lpk.allTemplates(SCHOOL.id), templates);
    return unescape(page(client, <FormatsPanel />));
  };

  it("separates the school's formats, which get new versions, from shared ones, which can only be copied", () => {
    const html = panel([own, sample]);
    expect(html).toContain("Our daily plan");
    expect(html).toContain("Version 3");
    expect(html).toContain("Sections: 2");
    expect(html.match(/data-testid="lesson-plan-template-version"/g)).toHaveLength(1);
    expect(html.match(/data-testid="lesson-plan-template-copy"/g)).toHaveLength(1);
    expect(html).toContain(T.setup.formats.ownTitle);
    expect(html).toContain(T.setup.formats.sharedTitle);
  });

  it("labels a sample as not official, in the row and in a notice", () => {
    const html = panel([sample]);
    expect(html).toContain(T.setup.formats.sample);
    expect(html).toContain(T.sample.notice);
    expect(html).toContain(T.setup.formats.ownEmpty);
  });

  it("does not call anything a sample that the API does not", () => {
    const html = panel([own]);
    expect(html).not.toContain(T.sample.notice);
    expect(html).not.toContain(T.setup.formats.sample);
  });

  it("marks sections a submission needs and lists them in the format's order", () => {
    const html = panel([own]);
    expect(html.indexOf("Goals")).toBeLessThan(html.indexOf("Steps"));
  });
});

describe("the format dialog", () => {
  const open = (mode: Parameters<typeof TemplateDialog>[0]["mode"]) => unescape(page(new QueryClient(QUIET), <TemplateDialog mode={mode} onClose={() => undefined} />));

  it("makes the next version of the school's own format with its code and kind fixed", () => {
    const html = open({ kind: "version", from: own });
    expect(html).toContain("This makes version 4");
    expect(html).toContain('value="OUR_DAILY"');
    expect(html).toContain("disabled");
    expect(html).toContain('value="Goals"');
    expect(html.match(/data-testid="lesson-plan-template-section"/g)).toHaveLength(2);
  });

  it("asks one name and heading per language of the school", () => {
    const html = open({ kind: "new" });
    expect(html).toContain("Name (English)");
    expect(html).toContain("Heading of section 1 (");
    expect(html.match(/data-testid="lesson-plan-template-section"/g)).toHaveLength(1);
  });
});

describe("reviewers", () => {
  const reviewers: LessonPlanReviewer[] = [
    { id: "r1", userId: "u1", displayName: "Hana Tesfaye", subjectId: "sub1", subjectName: "Mathematics" },
    { id: "r2", userId: "u2", displayName: "Dawit Bekele" },
  ];

  it("lists appointments under the subject they cover and offers to end each", () => {
    const client = withCaps(caps({ canManage: true }));
    client.setQueryData(lpk.reviewers(SCHOOL.id), reviewers);
    const html = page(client, <ReviewersPanel />);
    expect(html).toContain(T.setup.reviewers.allSubjects);
    expect(html).toContain("Mathematics");
    expect(html).toContain("Hana Tesfaye");
    expect(html.match(/data-testid="lesson-plan-reviewer-row"/g)).toHaveLength(2);
    expect(html.indexOf("Dawit Bekele")).toBeLessThan(html.indexOf("Hana Tesfaye"));
  });

  it("says what to do when nobody is appointed", () => {
    const client = withCaps(caps({ canManage: true }));
    client.setQueryData(lpk.reviewers(SCHOOL.id), []);
    expect(page(client, <ReviewersPanel />)).toContain("No reviewer is appointed");
  });

  it("the appoint dialog asks for a person and a subject (or every subject)", () => {
    const html = unescape(page(new QueryClient(QUIET), <ReviewerDialog current={reviewers} onClose={() => undefined} />));
    expect(html).toContain(T.setup.reviewerDialog.title);
    expect(html).toContain("Search staff");
    expect(html).toContain("Subject");
  });
});
