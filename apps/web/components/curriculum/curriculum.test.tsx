import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ConsoleProvider } from "@/components/console/console-context";
import { SchoolProvider } from "@/components/school/school-context";
import { ck } from "@/lib/curriculum/queries";
import { platformSource, schoolSource } from "@/lib/curriculum/source";
import type { Adoption, Level, Mastery, Objective, PlatformVersion, SchoolVersion, Subject, Topic } from "@/lib/curriculum/types";
import { familyKeys } from "@/lib/family/queries";
import { sk } from "@/lib/school/queries";
import { ChildProgressLink } from "./child-progress-link";
import { ClassMasteryTab } from "./class-mastery-tab";
import { CurriculumView } from "./curriculum-view";
import { FamilyProgress } from "./family-progress";
import { ImportPanel } from "./import-panel";
import { LevelMeter } from "./level-meter";
import { ObjectivePicker } from "./objective-picker";
import { SchoolCurriculumView } from "./school-curriculum-view";
import { StudentProgress } from "./student-progress";
import { VersionView } from "./version-view";
import { versionRules } from "@/lib/curriculum/versions";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string | Date) => `at ${String(instant)}`,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({ MediaImage: ({ alt }: { alt: string }) => <span>{alt}</span> }));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/platform/curriculum",
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "Africa/Nairobi", country: { languageCodes: ["en", "am"] } as never };
const TC = messages.en.console.curriculum;
const TS = messages.en.school.curriculum;

interface Options {
  permissions?: string[];
  schoolPermissions?: string[];
  seed?: (client: QueryClient) => void;
}

function render(ui: React.ReactNode, { permissions = ["platform.curriculum.manage"], schoolPermissions = [], seed = () => undefined }: Options = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  const html = renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <ConsoleProvider permissions={permissions} userId="u1">
          <SchoolProvider school={SCHOOL} userId="u1" permissions={schoolPermissions} isTeacher isStaff={false}>
            {ui}
          </SchoolProvider>
        </ConsoleProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
  return html.replace(/&#x27;/g, "'");
}

const system = { id: "sys1", code: "NAT", name: "National syllabus", countryCode: "KE" };
const systemDetail = { ...system, active: true, rowVersion: 1, versionCount: 2 };
const platformVersion = (over: Partial<PlatformVersion> = {}): PlatformVersion => ({
  id: "ver1",
  name: "Syllabus 2026",
  versionLabel: "2026",
  status: "DRAFT",
  effectiveFrom: "2026-09-01",
  rowVersion: 1,
  levelCount: 2,
  subjectCount: 3,
  topicCount: 4,
  objectiveCount: 5,
  educationSystem: system,
  ...over,
});
const infinite = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: null }], pageParams: [undefined] });
const level = (id: string, name: string, sequence: number): Level => ({ id, code: `L${sequence}`, name: { en: name }, sequence });
const subject = (id: string, name: string): Subject => ({ id, code: id.toUpperCase(), name: { en: name } });
const objective = (id: string, over: Partial<Objective> = {}): Objective => ({
  id,
  code: "4.2.1",
  description: { en: "Add fractions with like denominators" },
  levelId: "l1",
  subjectId: "s1",
  topicId: "t1",
  versionId: "ver1",
  objectiveType: "OBJECTIVE",
  topicTitle: { en: "Fractions" },
  ...over,
});
const topic = (id: string, over: Partial<Topic> = {}): Topic => ({ id, levelId: "l1", subjectId: "s1", sequence: 1, title: { en: "Fractions" }, hasChildren: false, objectiveCount: 2, ...over });

function seedVersion(client: QueryClient, version: PlatformVersion) {
  client.setQueryData(ck.version(version.id), version);
  client.setQueryData(platformSource.keys.levels(version.id), [level("l1", "Grade 4", 1)]);
  client.setQueryData(platformSource.keys.subjects(version.id), [subject("s1", "Mathematics")]);
  client.setQueryData(platformSource.keys.topics(version.id, {}), infinite([topic("t1")]));
  client.setQueryData(ck.imports(version.id), []);
}

describe("the platform curriculum list", () => {
  const seed = (client: QueryClient) => {
    client.setQueryData(ck.systems, infinite([systemDetail]));
    client.setQueryData(ck.versions({ educationSystemId: "", status: "" }), infinite([platformVersion(), platformVersion({ id: "ver2", name: "Syllabus 2020", versionLabel: "2020", status: "RETIRED", effectiveTo: "2026-08-31" })]));
  };

  it("lists the systems and the versions with their status and counts, each version a link by id", () => {
    const html = render(<CurriculumView />, { seed });
    expect(html).toContain("National syllabus");
    expect(html).toContain('href="/platform/curriculum/versions/ver1"');
    expect(html).toContain('href="/platform/curriculum/versions/ver2"');
    expect(html).toContain(TC.versionStatus.DRAFT);
    expect(html).toContain(TC.versionStatus.RETIRED);
    expect(html).toContain("2 levels, 3 subjects, 5 objectives");
    expect(html).toContain('data-testid="curriculum-new-system"');
  });

  it("counts one of something in the singular", () => {
    const html = render(<CurriculumView />, {
      seed: (client) => {
        client.setQueryData(ck.systems, infinite([systemDetail]));
        client.setQueryData(ck.versions({ educationSystemId: "", status: "" }), infinite([platformVersion({ levelCount: 1, subjectCount: 1, objectiveCount: 1 })]));
      },
    });
    expect(html).toContain("1 level, 1 subject, 1 objective");
  });

  it("shows nothing but the unknown-page sentence without the permission", () => {
    const html = render(<CurriculumView />, { seed, permissions: ["platform.tutors.review"] });
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain("National syllabus");
  });
});

describe("one version", () => {
  it("lets a draft be edited, activated, deleted and imported into", () => {
    const html = render(<VersionView versionId="ver1" />, { seed: (c) => seedVersion(c, platformVersion()) });
    expect(html).toContain('data-testid="curriculum-edit-version"');
    expect(html).toContain('data-testid="curriculum-activate-version"');
    expect(html).toContain('data-testid="curriculum-delete-version"');
    expect(html).toContain('data-testid="curriculum-add-level"');
    expect(html).toContain('data-testid="curriculum-add-subject"');
    expect(html).not.toContain('data-testid="curriculum-readonly"');
    expect(html).not.toContain('data-testid="curriculum-retire-version"');
    expect(html).toContain("Grade 4");
    expect(html).toContain("Mathematics");
  });

  it("explains why an active version is read-only and offers only a copy, a retirement and the small edit", () => {
    const html = render(<VersionView versionId="ver1" />, { seed: (c) => seedVersion(c, platformVersion({ status: "ACTIVE" })) });
    expect(html).toContain('data-testid="curriculum-readonly"');
    expect(html).toContain(TC.version.readOnly.ACTIVE);
    expect(html).toContain('data-testid="curriculum-clone-version"');
    expect(html).toContain('data-testid="curriculum-retire-version"');
    expect(html).toContain('data-testid="curriculum-edit-version"');
    for (const hidden of ["curriculum-activate-version", "curriculum-delete-version", "curriculum-add-level", "curriculum-add-subject"]) expect(html).not.toContain(`data-testid="${hidden}"`);
    // the content is still shown, only not editable
    expect(html).toContain("Grade 4");
  });

  it("allows nothing but a copy of a retired version", () => {
    const html = render(<VersionView versionId="ver1" />, { seed: (c) => seedVersion(c, platformVersion({ status: "RETIRED", effectiveTo: "2026-12-31" })) });
    expect(html).toContain(TC.version.readOnly.RETIRED);
    expect(html).toContain('data-testid="curriculum-clone-version"');
    for (const hidden of ["curriculum-edit-version", "curriculum-activate-version", "curriculum-retire-version", "curriculum-delete-version"]) expect(html).not.toContain(`data-testid="${hidden}"`);
  });

  it("will not activate an empty draft and says what is missing", () => {
    const html = render(<VersionView versionId="ver1" />, { seed: (c) => seedVersion(c, platformVersion({ objectiveCount: 0 })) });
    expect(html).toContain('data-testid="curriculum-activation-blocked"');
    expect(html).toMatch(/<button[^>]*disabled[^>]*data-testid="curriculum-activate-version"|<button[^>]*data-testid="curriculum-activate-version"[^>]*disabled/);
  });

  it("is the unknown-page sentence without the permission", () => {
    const html = render(<VersionView versionId="ver1" />, { permissions: [], seed: (c) => seedVersion(c, platformVersion()) });
    expect(html).toContain('data-testid="nothing-here"');
  });
});

describe("the import panel", () => {
  const languages = ["en"];

  it("offers the file, the check and the commit for a draft (the commit waits for a clean check)", () => {
    const html = render(<ImportPanel version={platformVersion()} rules={versionRules("DRAFT")} languages={languages} />, { seed: (c) => seedVersion(c, platformVersion()) });
    expect(html).toContain('data-testid="curriculum-import-file"');
    expect(html).toContain('data-testid="curriculum-import-check"');
    expect(html).toMatch(/<button[^>]*disabled[^>]*data-testid="curriculum-import-commit"|<button[^>]*data-testid="curriculum-import-commit"[^>]*disabled/);
    expect(html).toContain(TC.import.checkFirst);
    expect(html).not.toContain('data-testid="curriculum-import-report"');
  });

  it("takes no import into an active version and says so", () => {
    const html = render(<ImportPanel version={platformVersion({ status: "ACTIVE" })} rules={versionRules("ACTIVE")} languages={languages} />, { seed: (c) => seedVersion(c, platformVersion({ status: "ACTIVE" })) });
    expect(html).toContain('data-testid="curriculum-import-draft-only"');
    expect(html).not.toContain('data-testid="curriculum-import-file"');
  });

  it("lists the commits made so far with the start of the file's hash, never a file", () => {
    const html = render(<ImportPanel version={platformVersion()} rules={versionRules("DRAFT")} languages={languages} />, {
      seed: (c) => {
        seedVersion(c, platformVersion());
        c.setQueryData(ck.imports("ver1"), [{ id: "r1", fileSha256: "0123456789abcdef0123456789abcdef", importedAt: "2026-12-01T10:00:00Z", rowCount: 120, counts: {} }]);
      },
    });
    expect(html).toContain('data-testid="curriculum-import-history"');
    expect(html).toContain("0123456789ab");
    expect(html).toContain("120 rows");
  });
});

describe("the school's curriculum page", () => {
  const sysChoice = { id: "sys1", code: "NAT", name: "National syllabus", countryCode: "KE", selected: true };
  const schoolVersion = (id: string, over: Partial<SchoolVersion> = {}): SchoolVersion => ({ id, name: `Syllabus ${id}`, versionLabel: id, status: "ACTIVE", effectiveFrom: "2026-01-01", effectiveToday: true, educationSystem: system, ...over });
  const adoption = (id: string, version: SchoolVersion, over: Partial<Adoption> = {}): Adoption => ({ id, version, adoptedFrom: "2026-01-01", current: true, ...over });

  const seedOn = (client: QueryClient) => {
    client.setQueryData(ck.capabilities(SCHOOL.id), { enabled: true, canBrowse: true, canManage: true, canRecordMastery: false, masteryScopes: [] });
    client.setQueryData(ck.systemChoices(SCHOOL.id), [sysChoice]);
    client.setQueryData(ck.adoptions(SCHOOL.id), [adoption("a1", schoolVersion("v1")), adoption("a0", schoolVersion("v0"), { current: false, adoptedTo: "2025-12-31" })]);
    client.setQueryData(ck.schoolVersions(SCHOOL.id), [schoolVersion("v1"), schoolVersion("v2")]);
    client.setQueryData(ck.schoolLevels(SCHOOL.id, "v1"), [level("l1", "Grade 4", 1)]);
    client.setQueryData(ck.schoolSubjects(SCHOOL.id, "v1"), [subject("cs1", "Mathematics")]);
    client.setQueryData(ck.mappings(SCHOOL.id), {
      gradeLevels: [{ id: "g1", name: "Class Four", sequence: 4, academicLevelId: "l1", versionId: "v1" }, { id: "g2", name: "Class Five", sequence: 5 }],
      subjects: [{ id: "sj1", name: "Maths" }],
    });
  };

  it("shows the system, the version the school follows, the history and the mapping rows", () => {
    const html = render(<SchoolCurriculumView />, { schoolPermissions: ["school.curriculum.manage"], seed: seedOn });
    expect(html).toContain('data-testid="school-curriculum"');
    expect(html).toContain(TS.system.title);
    expect(html.match(/data-testid="curriculum-adoption"/g)).toHaveLength(1);
    expect(html).toContain(TS.adoption.history);
    expect(html).toContain('data-testid="curriculum-adopt"');
    expect(html.match(/data-testid="curriculum-mapping-row"/g)).toHaveLength(3);
    expect(html).toContain("1 of 2 matched");
    expect(html).toContain("Class Four");
  });

  it("says the curriculum is off when the school has it off", () => {
    const html = render(<SchoolCurriculumView />, {
      schoolPermissions: ["school.curriculum.manage"],
      seed: (c) => c.setQueryData(ck.capabilities(SCHOOL.id), { enabled: false, canBrowse: false, canManage: false, canRecordMastery: false, masteryScopes: [] }),
    });
    expect(html).toContain(TS.off);
    expect(html).not.toContain('data-testid="curriculum-adopt"');
  });

  it("is the no-access notice without the permission", () => {
    const html = render(<SchoolCurriculumView />, { schoolPermissions: [], seed: seedOn });
    expect(html).not.toContain('data-testid="school-curriculum"');
    expect(html).toContain(messages.en.school.common.noAccessTitle);
  });
});

describe("the objective picker", () => {
  const oneVersion = (client: QueryClient) => {
    client.setQueryData(ck.schoolVersions(SCHOOL.id), [{ id: "ver1", name: "Syllabus", versionLabel: "2026", status: "ACTIVE", effectiveFrom: "2026-01-01", effectiveToday: true, educationSystem: system }]);
    client.setQueryData(ck.schoolSubjects(SCHOOL.id, "ver1"), [subject("s1", "Mathematics")]);
    client.setQueryData(ck.schoolLevels(SCHOOL.id, "ver1"), [level("l1", "Grade 4", 1)]);
  };

  it("shows what is chosen, the search box and the filters", () => {
    const html = render(<ObjectivePicker schoolId={SCHOOL.id} selected={[objective("o1")]} onChange={() => undefined} />, { seed: oneVersion });
    expect(html).toContain('data-testid="curriculum-picker"');
    expect(html).toContain('data-testid="curriculum-picker-search"');
    expect(html).toContain("Add fractions with like denominators");
    expect(html).toContain("Chosen objectives: 1 of 50");
  });

  it("says there is nothing to choose from when the school has no version in force", () => {
    const html = render(<ObjectivePicker schoolId={SCHOOL.id} selected={[]} onChange={() => undefined} />, {
      seed: (c) => c.setQueryData(ck.schoolVersions(SCHOOL.id), [{ id: "x", name: "Old", versionLabel: "1", status: "RETIRED", effectiveFrom: "2020-01-01", effectiveToday: false, educationSystem: system }]),
    });
    expect(html).toContain(TS.picker.noVersions);
    expect(html).not.toContain('data-testid="curriculum-picker-search"');
  });

  it("browses the tree of the school's version", () => {
    const source = schoolSource(SCHOOL.id);
    const html = render(<ObjectivePicker schoolId={SCHOOL.id} selected={[]} onChange={() => undefined} mode="single" />, {
      seed: (c) => {
        oneVersion(c);
        c.setQueryData(source.keys.topics("ver1", {}), infinite([topic("t1")]));
      },
    });
    // single mode names the choice in the singular
    expect(html).toContain(TS.picker.chosenTitleOne);
  });
});

describe("a student's progress", () => {
  const mastery = (id: string, level: Mastery["level"], over: Partial<Mastery> = {}): Mastery => ({ id, level, decidedAt: "2026-11-30T09:00:00Z", objective: objective(`o-${id}`), ...over });
  const seed = (rows: Mastery[]) => (client: QueryClient) => client.setQueryData(ck.mastery(SCHOOL.id, "st1", null), infinite(rows));

  it("lists the level of each objective in words and the date, and the teacher's note only when the API sent it", () => {
    const html = render(<StudentProgress schoolId={SCHOOL.id} studentId="st1" />, { seed: seed([mastery("m1", "PROFICIENT", { basisNote: "Solid on fractions" }), mastery("m2", "EMERGING")]) });
    expect(html.match(/data-testid="mastery-row"/g)).toHaveLength(2);
    expect(html).toContain(TS.level.PROFICIENT);
    expect(html).toContain(TS.level.EMERGING);
    expect(html).toContain("Recorded at 2026-11-30T09:00:00Z");
    expect(html.match(/data-testid="mastery-note"/g)).toHaveLength(1);
    expect(html).toContain("Solid on fractions");
    // no recording control for a reader who was not offered it
    expect(html).not.toContain('data-testid="record-mastery-open"');
  });

  it("never shows a note the API withheld (a guardian or the student)", () => {
    const html = render(<StudentProgress schoolId={SCHOOL.id} studentId="st1" />, { seed: seed([mastery("m1", "MASTERED")]) });
    expect(html).not.toContain('data-testid="mastery-note"');
    expect(html).not.toContain(TS.progress.teacherNote);
  });

  it("offers recording only when the screen was told the teacher may", () => {
    const html = render(<StudentProgress schoolId={SCHOOL.id} studentId="st1" canRecord />, { seed: seed([]) });
    expect(html).toContain('data-testid="record-mastery-open"');
    expect(html).toContain(TS.progress.masteryEmpty);
  });

  it("keeps the evidence behind its own tab: it is not read until asked", () => {
    const html = render(<StudentProgress schoolId={SCHOOL.id} studentId="st1" />, { seed: seed([mastery("m1", "DEVELOPING")]) });
    expect(html).toContain('data-testid="progress-tab-evidence"');
    expect(html).not.toContain('data-testid="evidence-list"');
  });

  it("draws the five steps and always the level in words", () => {
    const html = render(<LevelMeter level="DEVELOPING" />);
    expect(html).toContain(TS.level.DEVELOPING);
    expect(html.match(/bg-primary/g)).toHaveLength(2);
    expect(html.match(/bg-muted/g)).toHaveLength(2);
  });
});

describe("the class curriculum tab", () => {
  const rosterRow = (id: string, name: string) => ({ studentId: id, displayName: name, givenName: name, status: "ACTIVE" });
  const seed = (client: QueryClient) => {
    client.setQueryData(sk.classRoster(SCHOOL.id, "c1"), [rosterRow("st1", "Amina"), rosterRow("st2", "Bekele")]);
  };
  const cls = (over: Record<string, unknown> = {}) => ({ id: "c1", myMembership: "TEACHER", myTeacherRole: "LEAD", ...over }) as never;

  it("lists the roster as buttons and asks for a choice before showing a child", () => {
    const html = render(<ClassMasteryTab cls={cls()} />, { seed });
    expect(html.match(/data-testid="mastery-student"/g)).toHaveLength(2);
    expect(html).toContain("Amina");
    expect(html).toContain(TS.classTab.pick);
    expect(html).not.toContain('data-testid="student-progress"');
  });
});

describe("a guardian's view", () => {
  const child = (studentId: string, canViewAcademics: boolean, name = "Amina") => ({
    studentId,
    givenName: name,
    displayName: `${name} K`,
    permissions: { canViewAcademics },
    schools: [{ schoolId: SCHOOL.id, schoolName: "Sunrise", schoolSlug: "sunrise", classes: [] }],
  });
  const seedChildren = (children: unknown[]) => (client: QueryClient) => client.setQueryData(familyKeys.children, { children, pendingLinks: [] });

  it("shows the progress of the one child the guardian may see, without a note control", () => {
    const html = render(<FamilyProgress />, {
      seed: (c) => {
        seedChildren([child("k1", true), child("k2", false, "Hana")])(c);
        c.setQueryData(ck.mastery(SCHOOL.id, "k1", null), infinite([{ id: "m1", level: "PROFICIENT", decidedAt: "2026-11-30T09:00:00Z", objective: objective("o1") }]));
      },
    });
    expect(html).toContain('data-testid="family-progress"');
    expect(html).toContain(TS.level.PROFICIENT);
    expect(html).not.toContain("Hana");
    expect(html).not.toContain('data-testid="record-mastery-open"');
    expect(html).not.toContain('data-testid="mastery-note"');
  });

  it("asks a guardian of several children to choose first", () => {
    const html = render(<FamilyProgress />, { seed: seedChildren([child("k1", true), child("k2", true, "Hana")]) });
    expect(html).toContain('data-testid="progress-child-k1"');
    expect(html).toContain('data-testid="progress-child-k2"');
    expect(html).toContain(messages.en.family.progress.pick);
    expect(html).not.toContain('data-testid="student-progress"');
  });

  it("says so when no child's progress may be seen", () => {
    const html = render(<FamilyProgress />, { seed: seedChildren([child("k1", false)]) });
    expect(html).toContain(messages.en.family.progress.noChildren);
  });

  describe("the link on the child's page", () => {
    const link = (seed: (c: QueryClient) => void) => render(<ChildProgressLink schoolIds={[SCHOOL.id]} studentId="k1" name="Amina" />, { seed });

    it("is offered once the API said the school shows progress", () => {
      const html = link((c) => c.setQueryData(ck.availability(SCHOOL.id, "k1"), { progressAvailable: true }));
      expect(html).toContain('data-testid="child-progress-link"');
      expect(html).toContain("Amina");
    });

    it("is not offered while the school has the curriculum off, and not before the API answered", () => {
      expect(link((c) => c.setQueryData(ck.availability(SCHOOL.id, "k1"), { progressAvailable: false }))).not.toContain("child-progress-link");
      expect(link(() => undefined)).not.toContain("child-progress-link");
    });
  });
});
