import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { familyKeys } from "@/lib/family/queries";
import { navItems, type SchoolAccess } from "@/lib/school/access";
import { tk, type BellPeriod, type Capabilities, type ClassCoverage, type Entry, type Lesson, type Version, type Week } from "@/lib/timetable/queries";
import { nameIndex } from "@/lib/timetable/lookups";
import type { ClassView, Subject } from "@/lib/school/queries";
import { ClashNotice } from "./clash-notice";
import { CoverageView } from "./coverage-view";
import { FamilyTimetable, FamilyTimetableLink } from "./family-timetable";
import { GridEditor } from "./grid-editor";
import { TimetableView } from "./timetable-view";
import { UnavailableNotice } from "./unavailable-notice";
import { WeekDays } from "./week-view";

// The display calendar needs the place providers of the real app: a plain formatter stands in for it.
vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));

// next-intl's navigation helpers need Next's runtime; the screens only use `Link` for plain anchors.
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children }: { href: string; children: React.ReactNode }) => <a href={href}>{children}</a>,
  useRouter: () => ({ push: () => undefined }),
}));

const QUIET = { defaultOptions: { queries: { retryOnMount: false } } };
const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: { languageCodes: ["en"] } as never };
const T = messages.en.school.timetable;

function page(opts: { teacher?: boolean; client?: QueryClient }, node: React.ReactNode) {
  const client = opts.client ?? new QueryClient(QUIET);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={[]} isTeacher={!!opts.teacher} isStaff={false}>
          {node}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const withCaps = (caps: Capabilities) => {
  const client = new QueryClient(QUIET);
  client.setQueryData(tk.capabilities(SCHOOL.id), caps);
  return client;
};

const unescape = (html: string) => html.replaceAll("&#x27;", "'").replaceAll("&amp;", "&");

describe("the timetable page", () => {
  it("says the timetable is off, and offers nothing else, while the school has not switched it on", () => {
    const html = unescape(page({ client: withCaps({ enabled: false, canManage: true, timeZone: "UTC", generatorEnabled: false }) }, <TimetableView />));
    expect(html).toContain(T.gate.off);
    expect(html).not.toContain('data-testid="tab-');
  });

  it("gives readers their lessons and the class week only", () => {
    const html = page({ teacher: true, client: withCaps({ enabled: true, canManage: false, timeZone: "UTC", generatorEnabled: false }) }, <TimetableView initialDate="2026-12-02" />);
    expect(html).toContain('data-testid="tab-my"');
    expect(html).toContain('data-testid="tab-class"');
    expect(html).not.toContain('data-testid="tab-setup"');
    expect(html).not.toContain('data-testid="tab-versions"');
  });

  it("gives the people who build the timetable the builder's tabs as well", () => {
    const html = page({ client: withCaps({ enabled: true, canManage: true, timeZone: "UTC", generatorEnabled: false }) }, <TimetableView initialDate="2026-12-02" />);
    for (const tab of ["my", "class", "teachers", "rooms", "changes", "versions", "setup"]) expect(html).toContain(`data-testid="tab-${tab}"`);
  });

  it("shows exactly the lessons the API sent for the week", () => {
    const client = withCaps({ enabled: true, canManage: false, timeZone: "UTC", generatorEnabled: false });
    const week: Week = { from: "2026-11-30", to: "2026-12-06", timeZone: "UTC", truncated: false, lessons: [lesson({ id: "a@2026-12-01", date: "2026-12-01", subjectName: "Physics" })] };
    client.setQueryData(tk.my(SCHOOL.id, "2026-11-30", "2026-12-06", null), week);
    const html = page({ teacher: true, client }, <TimetableView initialDate="2026-12-02" />);
    expect(html).toContain("Physics");
    expect(html).toContain("08:00–08:45");
  });
});

function lesson(over: Partial<Lesson>): Lesson {
  return {
    classId: "c1",
    className: "5A",
    date: "2026-12-01",
    endAt: "2026-12-01T08:45:00Z",
    endsAt: "08:45:00",
    entryId: "e1",
    id: "e1@2026-12-01",
    periodId: "p1",
    periodLabels: {},
    periodNo: 1,
    startAt: "2026-12-01T08:00:00Z",
    startsAt: "08:00:00",
    status: "SCHEDULED",
    subjectId: "s1",
    subjectName: "Maths",
    teachers: [{ teacherId: "t1", displayName: "Abebe Kebede", role: "LEAD" }],
    timeZone: "UTC",
    versionId: "v1",
    weekday: 2,
    ...over,
  };
}

describe("a week of lessons", () => {
  const render = (lessons: Lesson[], displayZone?: string) =>
    unescape(
      page({}, <WeekDays from="2026-11-30" to="2026-12-06" lessons={lessons} today="2026-12-02" showClass displayZone={displayZone} />),
    );

  it("shows each day of the school week, the weekend only with a lesson, and marks today", () => {
    const html = render([lesson({})]);
    expect(html).toContain("Monday");
    expect(html).toContain("Friday");
    expect(html).not.toContain("Saturday");
    expect(html).toContain(T.week.today);
    expect(render([lesson({ id: "s", date: "2026-12-05", weekday: 6 })])).toContain("Saturday");
  });

  it("says what changed, with the substitute instead of the timetable's teacher, and strikes a cancelled lesson", () => {
    const substituted = render([lesson({ id: "x", status: "SUBSTITUTED", substituteName: "Sara Tadesse" })]);
    expect(substituted).toContain("Sara Tadesse");
    expect(substituted).not.toContain("Abebe Kebede");
    const html = render([
      lesson({ id: "y", status: "CANCELLED", subjectName: "Chemistry", startsAt: "09:00:00", endsAt: "09:45:00" }),
      lesson({ id: "z", status: "ROOM_CHANGED", roomName: "Lab 2", startsAt: "10:00:00", endsAt: "10:45:00" }),
    ]);
    expect(html).toContain(T.week.status.CANCELLED);
    expect(html).toContain("line-through");
    expect(html).toContain("Lab 2");
    expect(html).toContain(T.week.status.ROOM_CHANGED);
  });

  it("names the lesson's zone only when it is not the zone the page shows", () => {
    const berlin = lesson({ timeZone: "Europe/Berlin" });
    expect(render([berlin], "UTC")).toContain("Europe/Berlin");
    expect(render([berlin], "Europe/Berlin")).not.toContain("Europe/Berlin");
  });
});

describe("the builder's grid", () => {
  const periods: BellPeriod[] = [
    { id: "p1", periodNo: 1, kind: "LESSON", startsAt: "08:00:00", endsAt: "08:45:00", labels: {} },
    { id: "pb", periodNo: 2, kind: "BREAK", startsAt: "08:45:00", endsAt: "09:00:00", labels: {} },
    { id: "p3", periodNo: 3, kind: "LESSON", startsAt: "09:00:00", endsAt: "09:45:00", labels: {} },
  ];
  const entries: Entry[] = [
    { id: "e1", classId: "c1", subjectId: "s1", periodId: "p1", weekday: 1, versionId: "v1", teachers: [{ teacherId: "t1", displayName: "Abebe Kebede", role: "LEAD" }], locked: false },
  ];
  const lookups = {
    classes: [{ id: "c1", name: "5A", subjectIds: ["s1"] } as ClassView],
    subjects: [{ id: "s1", name: "Maths" } as Subject],
    teachers: [{ id: "t1", name: "Abebe Kebede" }],
    rooms: [],
  };
  const names = nameIndex(lookups);
  const version = { id: "v1", status: "DRAFT", name: "Autumn", entryCount: 1 } as Version;
  const render = (editable: boolean) => unescape(page({}, <GridEditor version={version} periods={periods} entries={entries} lookups={lookups} names={names} editable={editable} />));

  it("offers a plus in every free lesson cell of a draft, and opens the lessons that are there", () => {
    const html = render(true);
    expect(html).toContain('data-testid="grid-lesson"');
    expect(html).toContain("draggable");
    // 2 lesson periods x 5 days = 10 cells, one holds the lesson
    expect(html.match(/Add a lesson on/g)).toHaveLength(9);
  });

  it("shows a break as a band, not as cells that take lessons", () => {
    const html = render(true);
    expect(html).toContain(T.grid.kinds.BREAK);
  });

  it("changes nothing in a published timetable: no plus, no dragging, no buttons on lessons", () => {
    const html = render(false);
    expect(html).toContain("Maths");
    expect(html).not.toContain("Add a lesson on");
    expect(html).not.toContain("draggable");
  });
});

describe("clashes", () => {
  const entries: Entry[] = [{ id: "e1", classId: "c1", subjectId: "s1", periodId: "p1", weekday: 2, roomId: "r1", versionId: "v", teachers: [], locked: false }];
  const names = nameIndex({
    classes: [{ id: "c1", name: "5A" } as ClassView],
    subjects: [{ id: "s1", name: "Maths" } as Subject],
    teachers: [{ id: "t1", name: "Abebe Kebede" }],
    rooms: [{ id: "r1", name: "Lab 1" } as never],
  });
  const periods: BellPeriod[] = [{ id: "p1", periodNo: 1, kind: "LESSON", startsAt: "08:00:00", endsAt: "08:45:00", labels: {} }];

  it("says which class, teacher or room is in the way, and when", () => {
    const html = unescape(
      renderToStaticMarkup(
        <NextIntlClientProvider locale="en" messages={messages.en}>
          <ClashNotice
            clashes={[{ kind: "CLASS", entryId: "e1" }, { kind: "TEACHER", entryId: "e1", teacherId: "t1" }, { kind: "ROOM", entryId: "e1" }, { kind: "ROOM", entryId: "gone" }]}
            entries={entries}
            periods={periods}
            names={names}
          />
        </NextIntlClientProvider>,
      ),
    );
    expect(html).toContain("5A already has Maths then (Tuesday, Period 1).");
    expect(html).toContain("Abebe Kebede is already teaching 5A then (Tuesday, Period 1).");
    expect(html).toContain("Lab 1 is already used by 5A then (Tuesday, Period 1).");
    expect(html).toContain(T.clash.generic.ROOM);
  });

  it("renders nothing without clashes", () => {
    const html = renderToStaticMarkup(
      <NextIntlClientProvider locale="en" messages={messages.en}>
        <ClashNotice clashes={[]} entries={entries} periods={periods} names={names} />
      </NextIntlClientProvider>,
    );
    expect(html).toBe("");
  });

  it("warns about a teacher marked unavailable, by period or for the whole day, and offers what it is given", () => {
    const html = unescape(
      renderToStaticMarkup(
        <NextIntlClientProvider locale="en" messages={messages.en}>
          <UnavailableNotice
            unavailable={[{ teacherId: "t1", weekday: 2, periodNo: 1 }, { teacherId: "t1", weekday: 3 }, { teacherId: "gone", weekday: 4, periodNo: 9 }]}
            periods={periods}
            names={names}
          >
            <button type="button">Place it anyway</button>
          </UnavailableNotice>
        </NextIntlClientProvider>,
      ),
    );
    expect(html).toContain('data-testid="unavailable-notice"');
    expect(html).toContain(T.unavailable.title);
    expect(html).toContain("Abebe Kebede is marked unavailable on Tuesday, Period 1.");
    expect(html).toContain("Abebe Kebede is marked unavailable on Wednesday.");
    // a teacher or a period the screen does not know is still said, in plain words
    expect(html).toContain("A teacher is marked unavailable on Thursday, Period 9.");
    expect(html).toContain("Place it anyway");
  });

  it("renders nothing when nobody is unavailable", () => {
    const html = renderToStaticMarkup(
      <NextIntlClientProvider locale="en" messages={messages.en}>
        <UnavailableNotice unavailable={[]} periods={periods} names={names} />
      </NextIntlClientProvider>,
    );
    expect(html).toBe("");
  });
});

describe("coverage", () => {
  const rows: ClassCoverage[] = [
    { classId: "a", className: "5A", complete: true, lessonsWithoutTeacher: 0, subjects: [{ subjectId: "s", subjectName: "Maths", required: 4, placed: 4, maxPerDay: 2, busiestDay: 1, overMaxPerDay: false, doubleMissing: false, status: "COMPLETE" }] },
    { classId: "b", className: "4B", complete: false, lessonsWithoutTeacher: 2, subjects: [{ subjectId: "s", subjectName: "Science", required: 4, placed: 1, maxPerDay: 2, busiestDay: 1, overMaxPerDay: false, doubleMissing: true, status: "SHORT" }] },
  ];
  const render = () =>
    unescape(
      renderToStaticMarkup(
        <NextIntlClientProvider locale="en" messages={messages.en}>
          <CoverageView rows={rows} pending={false} error={undefined} onRetry={() => undefined} />
        </NextIntlClientProvider>,
      ),
    );

  it("lists the classes that still need work first, with the API's numbers", () => {
    const html = render();
    expect(html.indexOf("4B")).toBeLessThan(html.indexOf("5A"));
    expect(html).toContain("1 of 4");
    expect(html).toContain(T.coverage.rowStatus.SHORT);
    expect(html).toContain(T.coverage.issues.DOUBLE_MISSING);
  });

  it("sums the tiles", () => {
    const html = render();
    expect(html).toMatch(/data-testid="coverage-missing">3</);
    expect(html).toMatch(/data-testid="coverage-no-teacher">2</);
  });
});

describe("the family timetable", () => {
  const child = {
    studentId: "kid-1",
    displayName: "Hana",
    givenName: "Hana",
    linkId: "l",
    primary: true,
    relationshipType: "MOTHER" as const,
    permissions: { canViewAcademics: true } as never,
    schools: [{ schoolId: "sch-9", schoolName: "Moon", schoolSlug: "moon", classes: [] }],
  };
  const clientWith = (caps?: Capabilities) => {
    const client = new QueryClient(QUIET);
    client.setQueryData(familyKeys.children, { children: [child], pending: [] });
    if (caps) client.setQueryData(tk.capabilities("sch-9"), caps);
    return client;
  };
  const render = (client: QueryClient, node: React.ReactNode) =>
    unescape(
      renderToStaticMarkup(
        <NextIntlClientProvider locale="en" messages={messages.en}>
          <QueryClientProvider client={client}>{node}</QueryClientProvider>
        </NextIntlClientProvider>,
      ),
    );

  it("says a school that has not switched the timetable on has nothing to show", () => {
    const html = render(clientWith({ enabled: false, canManage: false, timeZone: "UTC", generatorEnabled: false }), <FamilyTimetable />);
    expect(html).toContain(T.family.off);
  });

  it("offers the link on a child's page only when the school has the timetable on", () => {
    const link = (caps?: Capabilities) => render(clientWith(caps), <FamilyTimetableLink schoolIds={["sch-9"]} studentId="kid-1" />);
    expect(link({ enabled: true, canManage: false, timeZone: "UTC", generatorEnabled: false })).toContain('href="/family/timetable?child=kid-1"');
    expect(link({ enabled: false, canManage: false, timeZone: "UTC", generatorEnabled: false })).toBe("");
    expect(link()).toBe("");
  });

  it("shows the child's week once the school has it on", () => {
    const client = clientWith({ enabled: true, canManage: false, timeZone: "UTC", generatorEnabled: false });
    client.setQueryData(tk.my("sch-9", "2026-11-30", "2026-12-06", "kid-1"), {
      from: "2026-11-30",
      to: "2026-12-06",
      timeZone: "UTC",
      truncated: false,
      lessons: [lesson({ subjectName: "Geography" })],
    } satisfies Week);
    // the child's own week is asked for by student id (a guardian never reads a teacher's other classes)
    const html = render(client, <FamilyTimetable initialDate="2026-12-02" />);
    expect(html).toContain("Geography");
  });
});

describe("the workspace menu", () => {
  const access = (over: Partial<SchoolAccess>): SchoolAccess => ({ permissions: new Set<string>(), isTeacher: false, isStaff: false, isStudent: false, ...over });

  it("shows the timetable only to people who work at the school, and only when the school has it on", () => {
    expect(navItems(access({ isTeacher: true }), { timetableEnabled: true })).toContain("timetable");
    expect(navItems(access({ isStaff: true }), { timetableEnabled: true })).toContain("timetable");
    expect(navItems(access({ permissions: new Set(["school.timetable.manage"]) }), { timetableEnabled: true })).toContain("timetable");
    expect(navItems(access({ isTeacher: true }), { timetableEnabled: false })).not.toContain("timetable");
    expect(navItems(access({ isTeacher: true }))).not.toContain("timetable");
    expect(navItems(access({}), { timetableEnabled: true })).not.toContain("timetable");
  });
});
