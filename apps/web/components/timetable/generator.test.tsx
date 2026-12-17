import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { nameIndex } from "@/lib/timetable/lookups";
import {
  tk,
  type BellPeriod,
  type BellSchedule,
  type Capabilities,
  type Entry,
  type GenerationJob,
  type GenerationSummary,
  type TeacherAvailability,
  type Version,
} from "@/lib/timetable/queries";
import type { ClassView, Subject } from "@/lib/school/queries";
import { AvailabilityPanel } from "./availability-panel";
import { GenerationPanel } from "./generation-panel";
import { GridEditor } from "./grid-editor";
import { VersionEditor } from "./version-editor";

vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children }: { href: string; children: React.ReactNode }) => <a href={href}>{children}</a>,
  useRouter: () => ({ push: () => undefined }),
}));

const QUIET = { defaultOptions: { queries: { retryOnMount: false } } };
const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: { languageCodes: ["en"] } as never };
const G = messages.en.school.timetable.generator;

function page(client: QueryClient, node: React.ReactNode) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={[]} isTeacher={false} isStaff={false}>
          {node}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const unescape = (html: string) => html.replaceAll("&#x27;", "'").replaceAll("&amp;", "&").replaceAll("&quot;", '"');

const version = { id: "v1", status: "DRAFT", name: "Autumn", entryCount: 3, bellScheduleId: "b1", academicYearId: "y1" } as Version;

function job(over: Partial<GenerationJob>): GenerationJob {
  return {
    id: "j1",
    versionId: "v1",
    status: "QUEUED",
    existing: "KEEP_LOCKED",
    timeLimitSeconds: 20,
    seed: 1,
    weekdays: [1, 2, 3, 4, 5],
    progress: 0,
    cancelRequested: false,
    queuedAt: "2026-12-16T10:00:00Z",
    ...over,
  };
}

function summary(over: Partial<GenerationSummary>): GenerationSummary {
  return {
    requiredLessons: 14,
    keptLessons: 1,
    placedLessons: 13,
    unplacedLessons: 1,
    splitDoubles: 0,
    lessonsWithoutTeacher: 0,
    skippedRequirements: 0,
    penalty: { total: 40, classGaps: 10, teacherGaps: 6, spread: 8, teacherBalance: 16 },
    initialPenalty: 100,
    elapsedMillis: 900,
    timeLimitReached: false,
    seed: 1,
    unplaced: [],
    ...over,
  };
}

const withJobs = (jobs: GenerationJob[]) => {
  const client = new QueryClient(QUIET);
  client.setQueryData(tk.generationJobs(SCHOOL.id, "v1"), jobs);
  return client;
};

const panel = (client: QueryClient, draft = true) => unescape(page(client, <GenerationPanel version={version} draft={draft} onGenerate={() => undefined} />));

describe("the generation panel", () => {
  it("offers the first run on a draft and explains why a published timetable has none", () => {
    const html = panel(withJobs([]));
    expect(html).toContain(G.panel.empty);
    expect(html).toContain(G.panel.generate);
    const published = panel(withJobs([]), false);
    expect(published).toContain(G.panel.emptyNotDraft);
    expect(published).not.toContain(G.panel.generate);
  });

  it("shows the progress of a running generation with its phase and a Cancel button", () => {
    const html = panel(withJobs([job({ status: "RUNNING", phase: "improve", progress: 62 })]));
    expect(html).toContain(G.panel.status.RUNNING);
    expect(html).toContain(G.panel.phase.improve);
    expect(html).toContain('role="progressbar"');
    expect(html).toContain('aria-valuenow="62"');
    expect(html).toContain(G.panel.cancel);
    expect(html).not.toContain(G.panel.again);
  });

  it("says that a stop was asked for while the run winds down", () => {
    const html = panel(withJobs([job({ status: "RUNNING", phase: "construct", progress: 10, cancelRequested: true })]));
    expect(html).toContain(G.panel.cancelling);
  });

  it("shows the result: the numbers, the score, and each group of lessons left out with its reason in words", () => {
    const html = panel(
      withJobs([
        job({
          status: "COMPLETED",
          progress: 100,
          summary: summary({
            splitDoubles: 1,
            lessonsWithoutTeacher: 2,
            unplaced: [
              { classId: "c1", className: "5A", subjectId: "s1", subjectName: "Maths", teacherId: "t1", teacherName: "Abebe Kebede", lessons: 1, reason: "TEACHER_OVERLOADED", a: 6, b: 5 },
              { classId: "c2", className: "6B", subjectId: "s2", subjectName: "Lab science", lessons: 2, reason: "NO_ROOM", a: 4, b: 0 },
            ],
          }),
        }),
      ]),
    );
    expect(html).toContain('data-testid="stat-placed"');
    expect(html).toMatch(/data-testid="stat-placed">13</);
    expect(html).toMatch(/data-testid="stat-unplaced">1</);
    expect(html).toContain("Penalty 40");
    expect(html).toContain("removed 60%");
    expect(html).toContain(G.result.unplacedTitle);
    expect(html).toContain("5A · Maths: 1 lesson");
    expect(html).toContain("Abebe Kebede has 6 lessons a week but is available for only 5 periods.");
    expect(html).toContain("6B · Lab science: 2 lessons");
    expect(html).toContain("No room of the needed type fits this class");
    expect(html).toContain("1 double period was placed as two single lessons.");
    expect(html).toContain("2 lessons have no teacher in their requirement");
    expect(html).toContain(G.panel.again);
    // the worst causes the school can fix come first
    expect(html.indexOf("Abebe Kebede has 6")).toBeLessThan(html.indexOf("No room of the needed type"));
  });

  it("a complete run says so and lists nothing", () => {
    const html = panel(withJobs([job({ status: "COMPLETED", progress: 100, summary: summary({ unplacedLessons: 0, placedLessons: 14, unplaced: [] }) })]));
    expect(html).toContain(G.result.complete);
    expect(html).not.toContain(G.result.unplacedTitle);
  });

  it("a failed run shows the reason for the code, and the draft is said to be unchanged", () => {
    const html = panel(withJobs([job({ status: "FAILED", failureCode: "no_requirements" })]));
    expect(html).toContain('role="alert"');
    expect(html).toContain(G.panel.failures.no_requirements);
    const unknown = panel(withJobs([job({ status: "FAILED", failureCode: "something_new" })]));
    expect(unknown).toContain(G.panel.failures.internal);
  });
});

describe("locking lessons in the grid", () => {
  const periods: BellPeriod[] = [
    { id: "p1", periodNo: 1, kind: "LESSON", startsAt: "08:00:00", endsAt: "08:45:00", labels: {} },
    { id: "p2", periodNo: 2, kind: "LESSON", startsAt: "08:50:00", endsAt: "09:35:00", labels: {} },
  ];
  const entries: Entry[] = [
    { id: "e1", classId: "c1", subjectId: "s1", periodId: "p1", weekday: 1, versionId: "v1", teachers: [], locked: true },
    { id: "e2", classId: "c1", subjectId: "s1", periodId: "p2", weekday: 2, versionId: "v1", teachers: [], locked: false },
  ];
  const lookups = {
    classes: [{ id: "c1", name: "5A" } as ClassView],
    subjects: [{ id: "s1", name: "Maths" } as Subject],
    teachers: [],
    rooms: [],
  };
  const names = nameIndex(lookups);
  const render = (props: { editable: boolean; lockable?: boolean }) =>
    unescape(page(new QueryClient(QUIET), <GridEditor version={version} periods={periods} entries={entries} lookups={lookups} names={names} {...props} />));

  it("offers a lock on each lesson of a draft when the generator is on, pressed for a locked one", () => {
    const html = render({ editable: true, lockable: true });
    expect(html).toContain('aria-label="Unlock the Maths lesson"');
    expect(html).toContain('aria-label="Lock the Maths lesson in place"');
    expect(html.match(/aria-pressed="true"/g)).toHaveLength(1);
    expect(html.match(/aria-pressed="false"/g)).toHaveLength(1);
  });

  it("offers no lock while the generator is off, and none in a published timetable", () => {
    expect(render({ editable: true })).not.toContain("in place");
    const published = render({ editable: false, lockable: true });
    expect(published).not.toContain("in place");
    expect(published).not.toContain("Unlock the Maths");
    // a locked lesson still shows that it is locked
    expect(published).toContain("Locked lesson");
  });
});

describe("a teacher's availability", () => {
  const schedule = {
    id: "b1",
    name: "Default",
    status: "ACTIVE",
    defaultSchedule: true,
    frozen: false,
    periods: [
      { id: "p1", periodNo: 1, kind: "LESSON", startsAt: "08:00:00", endsAt: "08:45:00", labels: {} },
      { id: "pb", periodNo: 2, kind: "BREAK", startsAt: "08:45:00", endsAt: "09:00:00", labels: {} },
      { id: "p3", periodNo: 3, kind: "LESSON", startsAt: "09:00:00", endsAt: "09:45:00", labels: {} },
    ],
  } as BellSchedule;
  const lookups = { classes: [], subjects: [], teachers: [{ id: "t1", name: "Abebe Kebede" }], rooms: [] };

  it("shows the lesson periods against the weekdays with the saved marks pressed, and Save off until something changes", () => {
    const client = new QueryClient(QUIET);
    client.setQueryData(tk.schedules(SCHOOL.id), [schedule]);
    const saved: TeacherAvailability = { teacherId: "t1", displayName: "Abebe Kebede", unavailable: [{ weekday: 1, periodNo: 3 }, { weekday: 4 }] };
    client.setQueryData([...tk.availability(SCHOOL.id), "t1"], [saved]);
    const html = unescape(page(client, <AvailabilityPanel lookups={lookups} />));
    expect(html).toContain('data-testid="availability-grid"');
    expect(html).not.toContain("Period 2"); // the break is not a lesson period
    expect(html).toContain('aria-label="Monday, Period 3"');
    expect(html).toContain('aria-label="Thursday: the whole day"');
    // Monday period 3 and Thursday (whole day) are marked; Thursday's period buttons are disabled by the whole day
    expect(html.match(/aria-pressed="true"/g)?.length).toBeGreaterThanOrEqual(3);
    expect(html).toMatch(/<button[^>]*disabled=""[^>]*>(?:<svg[\s\S]*?<\/svg>)?Save<\/button>/);
    expect(html).toContain("2 marks");
  });

  it("says so when there are no teachers", () => {
    const html = unescape(page(new QueryClient(QUIET), <AvailabilityPanel lookups={{ ...lookups, teachers: [] }} />));
    expect(html).toContain(G.availability.noTeachers);
  });
});

describe("the timetable editor and the generator switch", () => {
  const caps = (generatorEnabled: boolean): Capabilities => ({ enabled: true, canManage: true, timeZone: "UTC", generatorEnabled });
  const client = (generatorEnabled: boolean) => {
    const c = new QueryClient(QUIET);
    c.setQueryData(tk.capabilities(SCHOOL.id), caps(generatorEnabled));
    c.setQueryData(tk.version(SCHOOL.id, "v1"), version);
    return c;
  };

  it("offers Generate and the Generation tab on a draft only when the school switched the generator on", () => {
    const on = unescape(page(client(true), <VersionEditor versionId="v1" />));
    expect(on).toContain(messages.en.school.timetable.editor.generate);
    expect(on).toContain(messages.en.school.timetable.editor.tabs.generation);
    const off = unescape(page(client(false), <VersionEditor versionId="v1" />));
    expect(off).not.toContain(messages.en.school.timetable.editor.tabs.generation);
    expect(off).not.toContain(`>${messages.en.school.timetable.editor.generate}<`);
  });
});
