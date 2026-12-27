import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { GROUPS_OPS_GC_MS, gk } from "@/lib/groups/queries";
import { parseEnrolLink } from "@/lib/groups/rules";
import type { ClassMine, GroupClass, GroupClassCard, GroupEnrolment, PlatformEnrolment, PlatformGroupDispute, PlatformSection, SectionMine } from "@/lib/groups/types";
import { lk } from "@/lib/lessons/queries";
import type { FamilyNotice } from "@/lib/lessons/types";
import { metaQuery } from "@/lib/meta-query";
import { dk } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities } from "@/lib/tutor-directory/types";
import { tgk } from "@/lib/tutoring/queries";
import type { Learner } from "@/lib/tutoring/types";
import { tk } from "@/lib/tutors/queries";
import type { TutorProfile } from "@/lib/tutors/types";
import { P } from "@/lib/console/permissions";
import { ConsoleProvider } from "@/components/console/console-context";
import { OpsGroupDisputeDetail } from "@/components/console/groups-dispute-detail";
import { OpsGroupDisputesView } from "@/components/console/groups-disputes-view";
import { OpsGroupEnrolmentDetail } from "@/components/console/groups-enrolment-detail";
import { OpsGroupSectionDetail } from "@/components/console/groups-section-detail";
import { OpsGroupSectionsView } from "@/components/console/groups-sections-view";
import { RefundRow } from "@/components/console/lessons-refunds-view";
import { GroupClassesView } from "@/components/tutoring/group-classes-view";
import { ClassroomView } from "@/components/lessons/classroom-view";
import { ClassBody, ClassDetailView } from "./class-detail-view";
import { ClassFormDialog } from "./class-form-dialog";
import { EnrolView } from "./enrol-view";
import { EnrolmentDetail } from "./enrolment-detail";
import { EnrolmentsView } from "./enrolments-view";
import { SectionFormDialog } from "./section-dialogs";
import { TutorGroupsTab } from "./tutor-groups-tab";
import { TutorSectionDetail } from "./tutor-section-detail";

vi.mock("@/components/calendar-preference", () => ({ useFormatDate: () => (date: string) => date, useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"] }) }));
vi.mock("@/components/display-context", () => ({
  useDisplayPlace: () => ({ countryCode: "KE", timeZone: "Africa/Nairobi", defaultCalendar: "gregorian", calendars: ["gregorian"], languageCodes: ["sw"], defaultLanguageCode: "sw", phoneCountryCode: "+254" }),
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/tutoring/group-classes",
  useRouter: () => ({ push: () => undefined, back: () => undefined, replace: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({
  MediaImage: ({ mediaId, alt, variant, fallback }: { mediaId?: string; alt: string; variant: string; fallback?: React.ReactNode }) =>
    mediaId ? <span data-media={mediaId} data-variant={variant} role="img" aria-label={alt} /> : <>{fallback}</>,
}));
vi.mock("@/components/media/image-uploader", () => ({ ImageUploader: ({ purpose, context }: { purpose: string; context?: { type: string; id: string } }) => (
    <span data-testid="uploader" data-purpose={purpose} data-context-type={context?.type} data-context-id={context?.id} />
  ) }));
// A dialog's content is drawn in a portal that a static render does not reach: its form is drawn in place.
vi.mock("@/components/school/form-dialog", () => ({
  FormDialog: ({ title, error, children }: { title: string; error?: string | null; children: React.ReactNode }) => (
    <form aria-label={title} data-testid="dialog">
      {children}
      {error ? <p role="alert">{error}</p> : null}
    </form>
  ),
}));

const en = messages.en;
const esc = (text: string) => text.replace(/'/g, "&#x27;");
const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const CLASS = "6b2e1d63-2222-4333-8444-555566667777";
const USER = "0c1f2a3b-4444-4555-8666-777788889999";
const SECTION = "7c3f2e74-3333-4444-8555-666677778888";
const SECTION2 = "7c3f2e74-3333-4444-8555-666677779999";
const ENROLMENT = "8d40f385-4444-4555-8666-777788889999";
const SESSION = "9e51a496-5555-4666-8777-88889999aaaa";
const LEARNER = "ab62b5a7-6666-4777-8888-99990000bbbb";
const FAMILY = "bc73c6b8-7777-4888-8999-0000aaaa1111";
const PHOTO = "cd84d7c9-8888-4999-8aaa-1111bbbb2222";
const IMAGE = "de95e8da-9999-4aaa-8bbb-2222cccc3333";
const NOW = Date.parse("2026-12-11T10:00:00.000Z");
const FIRST = "2026-12-15T13:00:00.000Z"; // 16:00 in Nairobi (GMT+3)

const caps = (over: Partial<DirectoryCapabilities> = {}): DirectoryCapabilities => ({ enabled: true, mayUse: true, countryCode: "KE", maxPageSize: 20, lessonDurations: [30, 60], ordering: { factors: ["RELEVANCE"], paidPlacement: false }, ...over });

const time = (id: string, over: Record<string, unknown> = {}) => ({
  id,
  firstSessionAt: FIRST,
  startTime: "16:00:00",
  timeZone: "Africa/Nairobi",
  seatsLeft: 3,
  sessionCount: 4,
  pricePerSessionMinor: 125000,
  totalMinor: 500000,
  currencyCode: "KES",
  enrolmentDeadline: "2026-12-14T13:00:00.000Z",
  ...over,
});

const tutor = { id: TUTOR, displayName: "Amina W.", photoMediaId: PHOTO, verified: true, headline: "Maths for children" };

const card = (over: Partial<GroupClassCard> = {}): GroupClassCard => ({
  id: CLASS,
  title: "Multiplication boot camp",
  imageMediaId: IMAGE,
  subjectName: "Maths",
  ageGroups: ["PRIMARY", "LOWER_SECONDARY"],
  pricePerSessionMinor: 125000,
  currencyCode: "KES",
  sessionMinutes: 25,
  maxLearners: 8,
  mediaFormat: "VIDEO",
  tutor,
  weeklyTimes: [time(SECTION), time(SECTION2, { firstSessionAt: "2026-12-16T13:00:00.000Z" })],
  ...over,
});

const klass = (over: Partial<GroupClass> = {}): GroupClass => ({ ...card(), description: "Fast practice.\nEvery week.", minLearners: 2, ...over }) as GroupClass;

const learner = (over: Partial<Learner> = {}): Learner => ({ id: LEARNER, kind: "OWN", firstName: "Sara", ageYears: 9, minor: true, gradeLabel: "Grade 4", ...over });

const notice: FamilyNotice = { versionId: "v1", versionLabel: "1", title: "Before the first class", content: "The video and audio pass through a provider." } as FamilyNotice;

function render(node: React.ReactNode, seed?: (client: QueryClient) => void, permissions?: string[]) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(metaQuery.queryKey, {
    apiVersion: "v1",
    emailDeliveryAvailable: true,
    buildVersion: "t",
    defaultCountry: "KE",
    serverTime: "2026-12-10T00:00:00Z",
    service: "api",
    supportedLocales: ["en"],
    countries: [{ code: "KE", name: "Kenya", phoneCountryCode: "+254", defaultTimezone: "Africa/Nairobi", defaultLanguageCode: "sw", defaultCalendarCode: "GREGORIAN", currencyCode: "KES", languageCodes: ["sw"], calendarCodes: ["GREGORIAN"] }],
  });
  client.setQueryData(tk.languages, []);
  seed?.(client);
  // A missing message is an error here: the page must not rely on a key showing.
  const errors: Error[] = [];
  const body = (
    <NextIntlClientProvider locale="en" messages={messages.en} onError={(error) => errors.push(error)}>
      <QueryClientProvider client={client}>{permissions ? <ConsoleProvider permissions={permissions} userId="u-1">{node}</ConsoleProvider> : node}</QueryClientProvider>
    </NextIntlClientProvider>
  );
  // Prices are written with a no-break space after the currency: the tests read plain spaces.
  const html = renderToStaticMarkup(body).replace(/ /g, " ");
  // Only a missing or unformattable message fails (the environment's time-zone notice is next-intl's, not the page's).
  const real = errors.filter((error) => !error.message.startsWith("ENVIRONMENT_FALLBACK"));
  if (real.length > 0) throw new Error(real.map((error) => error.message).join("\n"));
  return html;
}

const infinite = <T,>(items: T[]) => ({ pages: [{ items }], pageParams: [undefined] });
const problem = (status: number, code: string, detail: string) => new ApiRequestError(status, { type: "about:blank", title: code, detail, status, code } as never);
const seedGate = (client: QueryClient) => client.setQueryData(dk.capabilities, caps());
/** A query that failed with the API's problem, as the page finds it on its first render (a static render never waits). */
const failWith = (client: QueryClient, key: readonly unknown[], error: ApiRequestError) =>
  client.getQueryCache().build(client, { queryKey: key }).setState({ status: "error", error, errorUpdateCount: 1, fetchFailureCount: 1, fetchStatus: "idle" } as never);

describe("the group classes tab", () => {
  const seed = (items: GroupClassCard[]) => (client: QueryClient) => {
    seedGate(client);
    client.setQueryData(gk.search({}), infinite(items));
    client.setQueryData(dk.curriculum, { subjects: [{ id: "cs", versionId: "v1", name: { en: "Mathematics" } }], levels: [{ id: "g7", versionId: "v1", sequence: 7, name: { en: "Grade 7" } }] });
  };

  it("lists the classes the API sent: approved picture as a THUMB, price per session, length, who it is for, tutor and next times in the person's zone", () => {
    const html = render(<GroupClassesView />, seed([card()]));
    expect(html).toContain('data-testid="group-class-card"');
    expect(html).toContain('data-variant="THUMB"');
    expect(html).toContain("Multiplication boot camp");
    expect(html).toContain("1,250.00");
    expect(html).toContain(esc(en.tutoring.groups.card.minutes.replace("{minutes}", "25")));
    expect(html).toContain("Primary school, Lower secondary");
    expect(html).toContain("Amina W.");
    expect(html).toContain(en.tutorDirectory.verified);
    // 13:00 UTC is 16:00 in Nairobi, on a Tuesday; the second time is the Wednesday.
    expect(html).toContain("Tue 04:00 PM");
    expect(html).toContain("Wed 04:00 PM");
    expect(html).toContain(`href="/tutoring/group-classes/${CLASS}"`);
  });

  it("has the filter column: words, subject, level, who it is for, classroom, price, day and time window, places left", () => {
    const html = render(<GroupClassesView />, seed([card()]));
    const f = en.tutoring.groups.filters;
    const d = en.tutorDirectory.filters;
    for (const label of [f.words, f.audience, f.classroom, f.seatsAvailable, d.subject, d.level, d.day, d.timeFrom, d.timeTo, d.minPrice, d.maxPrice]) expect(html).toContain(esc(label));
    expect(html).toContain('role="search"');
    // A class is for adults or for children (D64): the four age groups are the choices.
    for (const label of Object.values(en.tutorDirectory.age)) expect(html).toContain(esc(label));
    // Subject chips above the results.
    expect(html).toContain('data-testid="group-subject-chips"');
    expect(html).toContain("Mathematics");
    // Delivery is online only: no home chip.
    expect(html).not.toContain(en.tutorDirectory.filters.deliveryOption.HOME);
  });

  it("leads each weekly time chip to enrolling in that time (ids only), and shows a full time as plain text", () => {
    const html = render(<GroupClassesView />, seed([card({ weeklyTimes: [time(SECTION), time(SECTION2, { firstSessionAt: "2026-12-16T13:00:00.000Z", seatsLeft: 0 })] as never })]));
    expect(html).toContain(`href="/tutoring/group-classes/${CLASS}/enrol?section=${SECTION}"`);
    expect(html).not.toContain(`section=${SECTION2}`);
    expect(html.match(/data-testid="time-chip-link"/g)).toHaveLength(1);
    expect(html.match(/data-testid="time-chip-text"/g)).toHaveLength(1);
  });

  it("has a status line for the results and a heading that focus can land on, and no removable chip before a search", () => {
    const html = render(<GroupClassesView />, seed([card()]));
    expect(html).toMatch(/<h2[^>]*tabindex="-1"[^>]*>/);
    expect(html).toContain('data-testid="group-results-status"');
    expect(html).not.toContain('data-testid="group-active-filters"');
    // The footer of the filters keeps Search and Clear in reach.
    expect(html).toContain('data-testid="filter-footer"');
  });

  it("offers 'only this tutor's classes' on a card and shows no rating", () => {
    const html = render(<GroupClassesView />, seed([card()]));
    expect(html).toContain('data-testid="only-this-tutor"');
    expect(html.toLowerCase()).not.toMatch(/rating|stars?\b/);
  });

  it("says what to do when nothing is open, and when the platform has group classes off", () => {
    expect(render(<GroupClassesView />, seed([]))).toContain(esc(en.tutoring.groups.empty));
    const off = render(<GroupClassesView />, (client) => {
      seedGate(client);
      failWith(client, gk.search({}), problem(403, "tutoring.group_classes_disabled", "off"));
    });
    expect(off).toContain(esc(en.tutoring.groups.disabled));
    expect(off).not.toContain('data-testid="group-class-card"');
  });

  it("draws nothing, not even the tabs, for somebody the API does not let in", () => {
    const html = render(<GroupClassesView />, (client) => client.setQueryData(dk.capabilities, caps({ enabled: false })));
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain('data-testid="group-classes"');
  });

  it("keeps a search out of the page's state beyond the cache keys (ids and numbers only)", () => {
    let cache: QueryClient | undefined;
    render(<GroupClassesView />, (client) => {
      seed([card()])(client);
      cache = client;
    });
    const keys = (cache?.getQueryCache().getAll() ?? []).map((q) => JSON.stringify(q.queryKey));
    expect(keys.some((key) => key.includes("Multiplication") || key.includes("Amina"))).toBe(false);
  });
});

describe("the class page", () => {
  const seed = (data: GroupClass) => (client: QueryClient) => {
    seedGate(client);
    client.setQueryData(gk.detail(CLASS), data);
  };

  it("has the benchmark's left side: title, price, image, words, tutor with Message, About this class and the room's rules", () => {
    const html = render(<ClassDetailView classId={CLASS} />, seed(klass()));
    expect(html).toContain('data-testid="class-title"');
    expect(html).toContain("Multiplication boot camp");
    expect(html).toContain(esc(en.groupClasses.detail.pricePerSession.replace("{amount}", "KES 1,250.00")));
    expect(html).toContain('data-variant="SMALL"');
    // The words are plain text.
    expect(html).toContain("Fast practice.");
    expect(html).toContain('data-testid="class-tutor"');
    expect(html).toContain("Amina W.");
    expect(html).toContain(en.tutorDirectory.verified);
    expect(html).toContain(esc(en.groupClasses.detail.about));
    expect(html).toContain("25-minute weekly class");
    expect(html).toContain("Up to 8 learners in a class");
    expect(html).toContain("For children: Primary school, Lower secondary");
    expect(html).toContain('data-testid="class-sessions-info"');
    // D64: learners see and hear only the host; the class is not recorded.
    expect(html).toContain(esc(en.groupClasses.detail.hostOnly));
    expect(html).toContain(esc(en.groupClasses.detail.notRecorded));
  });

  it("has the sticky 'Select a weekly time' with each time's day, clock in the person's zone, next class, places left, totals and Enrol", () => {
    const html = render(<ClassDetailView classId={CLASS} />, seed(klass()));
    expect(html).toContain(esc(en.groupClasses.detail.timesTitle));
    expect(html.match(/data-testid="time-block"/g)).toHaveLength(2);
    expect(html).toContain("Every Tuesday");
    expect(html).toContain("04:00 PM to 04:25 PM");
    expect(html).toContain("Tuesday, December 15, 2026".replace("Tuesday, ", ""));
    expect(html).toContain("3 places left");
    expect(html).toContain("KES 5,000.00 for 4 classes");
    expect(html).toContain("KES 1,250.00 per class");
    expect(html).toContain(`href="/tutoring/group-classes/${CLASS}/enrol?section=${SECTION}"`);
    expect(html).toContain("lg:sticky");
    // The zone is named.
    expect(html).toContain("Africa/Nairobi (GMT+3)");
  });

  it("names the class's own zone only when its clock differs, and keeps 'See more times' for more than three", () => {
    const many = klass({ weeklyTimes: [1, 2, 3, 4, 5].map((n) => time(`7c3f2e74-3333-4444-8555-66667777000${n}`, { firstSessionAt: `2026-12-1${5 + (n % 3)}T13:00:00.000Z`, timeZone: "Europe/London" })) as never });
    const html = render(<ClassDetailView classId={CLASS} />, seed(many));
    expect(html.match(/data-testid="time-block"/g)).toHaveLength(3);
    expect(html).toContain('data-testid="more-times"');
    expect(html).toContain("See 2 more time options");
    expect(html).toContain("Europe/London");
    expect(render(<ClassDetailView classId={CLASS} />, seed(klass()))).not.toContain(esc(en.groupClasses.rhythm.classZone.split("{zone}")[0]!));
  });

  it("shows a full time as full, with Enrol off", () => {
    const html = render(<ClassDetailView classId={CLASS} />, seed(klass({ weeklyTimes: [time(SECTION, { seatsLeft: 0 })] as never })));
    expect(html).toContain('data-testid="enrol-disabled"');
    expect(html).toContain(">Full<");
    expect(html).not.toContain("enrol?section=");
  });

  it("says so when no time is open, and is 'nothing here' for a class the API does not show", () => {
    expect(render(<ClassDetailView classId={CLASS} />, seed(klass({ weeklyTimes: [] })))).toContain('data-testid="no-times"');
    const gone = render(<ClassDetailView classId={CLASS} />, (client) => {
      seedGate(client);
      failWith(client, gk.detail(CLASS), problem(404, "tutoring.group_class_not_found", "no"));
    });
    expect(gone).toContain('data-testid="nothing-here"');
    expect(gone).not.toContain('data-testid="class-title"');
  });

  it("has a bar below lg that leads to the weekly times with the price of a class, and none without a time", () => {
    const html = render(<ClassBody data={klass()} />);
    expect(html).toContain('data-testid="panel-action-bar"');
    expect(html).toMatch(/data-testid="panel-action-bar"/);
    const bar = html.slice(html.indexOf('data-testid="panel-action-bar"') - 400);
    expect(bar).toContain("lg:hidden");
    expect(bar).toContain("print:hidden");
    expect(bar).toContain(en.groupClasses.detail.timesTitle);
    expect(bar).toContain("1,250.00");
    // The panel the bar leads to is focusable and has the id.
    expect(html).toMatch(/<aside id="action-panel" tabindex="-1"/);
    expect(render(<ClassBody data={klass({ weeklyTimes: [] })} />)).not.toContain('data-testid="panel-action-bar"');
  });

  it("is a plain body without the gate (used by the page)", () => {
    expect(render(<ClassBody data={klass()} />)).toContain("Multiplication boot camp");
  });
});

describe("the confirm page", () => {
  const link = { classId: CLASS, sectionId: SECTION };
  const seed = (learners: Learner[], data: GroupClass = klass()) => (client: QueryClient) => {
    seedGate(client);
    client.setQueryData(gk.detail(CLASS), data);
    client.setQueryData(tgk.learners, { items: learners });
    client.setQueryData(lk.notice, notice);
  };
  const nextDisabled = (html: string) => /<button[^>]*disabled=""[^>]*data-testid="enrol-next"/.test(html);

  it("reads its two ids from the address and nothing else", () => {
    expect(parseEnrolLink({ classId: CLASS, section: SECTION })).toEqual(link);
    expect(render(<EnrolView link={null} />, seedGate)).toContain('data-testid="nothing-here"');
  });

  it("shows the class, the chosen time with Change, the number of classes and the total, and the learner picker", () => {
    const html = render(<EnrolView link={link} />, seed([learner(), learner({ id: "l2", firstName: "Ben" })]));
    expect(html).toContain('data-testid="enrol-class"');
    expect(html).toContain("Multiplication boot camp");
    expect(html).toContain("Every Tuesday · 04:00 PM to 04:25 PM");
    expect(html).toContain(esc(en.groupClasses.enrol.change));
    expect(html).toContain("4 classes in all");
    expect(html).toContain("KES 5,000.00 for 4 classes");
    expect(html).toContain(esc(en.groupClasses.enrol.paidInFull));
    expect(html.match(/data-testid="learner-choice"/g)).toHaveLength(2);
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    // Two learners: none is chosen for the person, so Next waits.
    expect(nextDisabled(html)).toBe(true);
    expect(html).toContain('data-testid="enrol-add-child"');
  });

  it("chooses the only eligible child and turns Next on", () => {
    const html = render(<EnrolView link={link} />, seed([learner()]));
    expect(nextDisabled(html)).toBe(false);
    expect(html).toContain('data-testid="enrol-minor"');
  });

  it("offers no learner the class does not take: an adult is left out of a children's class, with the reason", () => {
    const html = render(<EnrolView link={link} />, seed([learner(), learner({ id: "l2", kind: "SELF", firstName: "Mum", minor: false, ageYears: 40 })]));
    expect(html.match(/data-testid="learner-choice"/g)).toHaveLength(1);
    expect(html).toContain('data-testid="enrol-mismatch"');
    expect(html).toContain("Mum is an adult, and this class is for children.");
    expect(html).not.toContain(">Mum (you)<");
  });

  it("says there is no eligible learner and offers Add a child (a children's class and only an adult learner)", () => {
    const html = render(<EnrolView link={link} />, seed([learner({ id: "l2", kind: "SELF", firstName: "Mum", minor: false })]));
    expect(html).toContain('data-testid="enrol-no-eligible"');
    expect(html).toContain(esc(en.groupClasses.enrol.noEligibleChildren));
    expect(html).toContain(esc(en.groupClasses.enrol.addChild));
    expect(nextDisabled(html)).toBe(true);
  });

  it("leaves a child out of an adult class and offers 'Add myself'", () => {
    const adults = klass({ ageGroups: ["ADULT"] });
    const html = render(<EnrolView link={link} />, seed([learner()], adults));
    expect(html).toContain("Sara is under 18, and this class is for adults.");
    expect(html).toContain('data-testid="enrol-no-eligible"');
    expect(html).toContain('data-testid="enrol-add-self"');
    expect(html).not.toContain('data-testid="enrol-add-child"');
    expect(nextDisabled(html)).toBe(true);
  });

  it("blocks a time that is full or gone, and leads back to the times", () => {
    const full = render(<EnrolView link={link} />, seed([learner()], klass({ weeklyTimes: [time(SECTION, { seatsLeft: 0 })] as never })));
    expect(full).toContain('data-testid="enrol-blocked-full"');
    expect(nextDisabled(full)).toBe(true);
    expect(full).toContain(`href="/tutoring/group-classes/${CLASS}"`);
    const gone = render(<EnrolView link={link} />, seed([learner()], klass({ weeklyTimes: [time(SECTION2)] as never })));
    expect(gone).toContain('data-testid="enrol-blocked-gone"');
    expect(nextDisabled(gone)).toBe(true);
  });

  it("shows the family notice when the API asked for it, and holds Next until it is accepted", () => {
    const html = render(<EnrolView link={link} initial={{ noticeNeeded: true }} />, seed([learner()]));
    expect(html).toContain('data-testid="family-notice"');
    expect(html).toContain("The video and audio pass through a provider.");
    expect(nextDisabled(html)).toBe(true);
  });

  it("shows a full time refused at the hold in the API's words with a way back, and renews nothing silently", () => {
    const html = render(<EnrolView link={link} initial={{ problem: "sectionFull", holdError: problem(409, "tutoring.section_full", "Somebody took the last place.") }} />, seed([learner()]));
    expect(html).toContain('data-testid="enrol-problem-sectionFull"');
    expect(html).toContain("Somebody took the last place.");
    expect(html).toContain(esc(en.groupClasses.enrol.fullAction));
  });

  it("links a refused 'already enrolled' to the place the learner already has, or to the list when it is not found", () => {
    const refused = { problem: "alreadyEnrolled", holdError: problem(409, "tutoring.already_enrolled", "This learner already has a place.") } as const;
    const found = render(<EnrolView link={link} initial={refused} />, (client) => {
      seed([learner()])(client);
      client.setQueryData(gk.existing(SECTION), { items: [{ id: ENROLMENT, sectionId: SECTION, status: "HELD" }] });
    });
    expect(found).toContain('data-testid="enrol-existing"');
    expect(found).toContain(`href="/tutoring/group-enrolments/${ENROLMENT}"`);
    const missing = render(<EnrolView link={link} initial={refused} />, seed([learner()]));
    expect(missing).toContain('href="/tutoring/group-enrolments"');
    expect(missing).toContain("This learner already has a place.");
  });

  it("says when it is rate limited, with the wait the API asked for", () => {
    const html = render(<EnrolView link={link} initial={{ problem: "rateLimited", holdError: problem(429, "tutoring.rate_limited", "Too many tries.") }} />, seed([learner()]));
    expect(html).toContain("Too many tries.");
  });
});

describe("an enrolment's page", () => {
  const sessions = [
    { id: "s1", seq: 1, status: "COMPLETED", paid: true, canJoin: false, startsAt: "2026-12-08T13:00:00.000Z", endsAt: "2026-12-08T13:25:00.000Z", joinOpensAt: "2026-12-08T12:50:00.000Z" },
    { id: SESSION, seq: 2, status: "SCHEDULED", paid: true, canJoin: true, startsAt: "2026-12-11T10:05:00.000Z", endsAt: "2026-12-11T10:30:00.000Z", joinOpensAt: "2026-12-11T09:55:00.000Z" },
    { id: "s3", seq: 3, status: "SCHEDULED", paid: true, canJoin: false, startsAt: "2026-12-18T13:00:00.000Z", endsAt: "2026-12-18T13:25:00.000Z", joinOpensAt: "2026-12-18T12:50:00.000Z" },
    { id: "s4", seq: 4, status: "SCHEDULED", paid: false, canJoin: false, startsAt: "2026-12-25T13:00:00.000Z", endsAt: "2026-12-25T13:25:00.000Z", joinOpensAt: "2026-12-25T12:50:00.000Z" },
  ];
  const enrolment = (over: Partial<GroupEnrolment> = {}): GroupEnrolment =>
    ({
      id: ENROLMENT,
      status: "CONFIRMED",
      classId: CLASS,
      classTitle: "Multiplication boot camp",
      sectionId: SECTION,
      learner: { id: LEARNER, firstName: "Sara" },
      tutor: { id: TUTOR, displayName: "Amina W." },
      amountMinor: 500000,
      currencyCode: "KES",
      sessionsPaid: 3,
      timeZone: "Africa/Nairobi",
      sessions,
      capabilities: { canCancel: true, canPay: false, refundIfCancelledNowMinor: 250000 },
      refunds: [],
      ...over,
    }) as GroupEnrolment;
  const seed = (data: GroupEnrolment) => (client: QueryClient) => {
    seedGate(client);
    client.setQueryData(gk.enrolment(ENROLMENT), data);
  };

  it("shows the class, the child, the tutor, the weekly time in the person's zone, every session with its state and Join on the open one", () => {
    const html = render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seed(enrolment()));
    expect(html).toContain("Multiplication boot camp");
    expect(html).toContain('data-testid="enrolment-learner"');
    expect(html).toContain("Sara");
    expect(html).toContain("Amina W.");
    expect(html).toContain("Every Tuesday");
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    expect(html.match(/data-testid="group-session"/g)).toHaveLength(4);
    expect(html).toContain(en.groupClasses.sessionStatus.COMPLETED);
    expect(html).toContain(esc(en.groupClasses.enrolment.progress.replace("{done}", "1").replace("{total}", "3")));
    // Join (and Watch) on the open session only; a later one waits; the unpaid one has none.
    expect(html.match(/data-testid="group-join-now"/g)).toHaveLength(1);
    expect(html).toContain(`group=1`);
    expect(html).toContain(`/tutoring/classroom/${SESSION}`);
    expect(html).toContain('data-testid="group-join-later"');
    expect(html).toContain(esc(en.groupClasses.enrolment.notPaid));
    // The host-centred room is explained.
    expect(html).toContain('data-testid="room-note"');
    expect(html).toContain(esc(en.groupClasses.enrolment.hostOnly));
  });

  it("says what a cancellation would bring back, and offers it only when the API says the family may", () => {
    const html = render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seed(enrolment()));
    expect(html).toContain('data-testid="cancel-enrolment"');
    expect(render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seed(enrolment({ capabilities: { canCancel: false, canPay: false } })))).not.toContain('data-testid="cancel-enrolment"');
  });

  it("is the pay step while a hold runs: the countdown, the whole amount and Pay", () => {
    const held = enrolment({ status: "HELD", holdExpiresAt: "2026-12-11T10:14:00.000Z", capabilities: { canPay: true, canCancel: false }, sessions: [], payableId: ENROLMENT, payableType: "GROUP_ENROLMENT" });
    const html = render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seed(held));
    expect(html).toContain('data-testid="group-pay-panel"');
    expect(html).toContain("14:00");
    expect(html).toContain('role="timer"');
    expect(html).toContain("KES 5,000.00");
    expect(html).toContain('data-testid="group-pay-now"');
    expect(html).not.toContain('data-testid="group-hold-last-minute"');
    expect(html).not.toContain('data-testid="group-session"');
  });

  it("says a payment is being checked when the hold runs but the API says it cannot be paid, and never claims success", () => {
    const held = enrolment({ status: "HELD", holdExpiresAt: "2026-12-11T10:10:00.000Z", capabilities: { canPay: false }, sessions: [] });
    const html = render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seed(held));
    expect(html).toContain('data-testid="group-payment-checking"');
    expect(html).toContain(esc(en.groupClasses.pay.checkingTitle));
    expect(html).toContain('href="/payments/return"');
    expect(html).not.toContain('data-testid="group-pay-now"');
    expect(html).not.toContain(en.groupClasses.enrolmentStatus.CONFIRMED);
  });

  it("follows the API's flag for Join: a session whose answer says it cannot be joined yet waits, even if the clock has passed its opening", () => {
    const stale = enrolment({ sessions: [{ id: SESSION, seq: 1, status: "SCHEDULED", paid: true, canJoin: false, startsAt: "2026-12-11T10:05:00.000Z", endsAt: "2026-12-11T10:30:00.000Z", joinOpensAt: "2026-12-11T09:55:00.000Z" }] });
    const html = render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seed(stale));
    expect(html).toContain('data-testid="group-join-later"');
    expect(html).not.toContain('data-testid="group-join-now"');
  });

  it("warns in the last minute", () => {
    const held = enrolment({ status: "HELD", holdExpiresAt: "2026-12-11T10:00:40.000Z", capabilities: { canPay: true }, sessions: [] });
    expect(render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seed(held))).toContain('data-testid="group-hold-last-minute"');
  });

  it("explains a hold that ran out (by the clock and by the API) and offers to start again, never Pay", () => {
    const byClock = render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seed(enrolment({ status: "HELD", holdExpiresAt: "2026-12-11T09:50:00.000Z", capabilities: { canPay: true }, sessions: [] })));
    expect(byClock).toContain('data-testid="group-hold-expired"');
    expect(byClock).not.toContain('data-testid="group-pay-now"');
    expect(byClock).toContain(`href="/tutoring/group-classes/${CLASS}"`);
    const byApi = render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seed(enrolment({ status: "EXPIRED", sessions: [] })));
    expect(byApi).toContain('data-testid="group-hold-expired"');
    expect(byApi).toContain(esc(en.groupClasses.pay.expiredBody));
  });

  it("shows a cancelled enrolment with who cancelled, why, the sessions that stayed paid and the refund lines", () => {
    const html = render(
      <EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />,
      seed(
        enrolment({
          status: "CANCELLED",
          capabilities: { canCancel: false },
          keptSessions: 1,
          cancellation: { byRole: "FAMILY", reasonCode: "SCHEDULE_CHANGE", at: "2026-12-11T09:00:00.000Z" },
          refunds: [{ id: "r1", status: "REQUESTED", amountMinor: 250000, currencyCode: "KES" }, { id: "r2", status: "RECORDED", amountMinor: 125000, currencyCode: "KES" }],
        }),
      ),
    );
    expect(html).toContain('data-testid="enrolment-cancelled"');
    expect(html).toContain(esc(en.lessons.cancelledBy.FAMILY));
    expect(html).toContain(esc(en.lessons.reasons.cancel.SCHEDULE_CHANGE));
    expect(html).toContain("1 class stayed paid");
    expect(html).toContain('data-line="owed"');
    expect(html).toContain('data-line="returned"');
    expect(html).toContain("KES 2,500.00");
    expect(html).not.toContain('data-testid="cancel-enrolment"');
  });

  it("is 'nothing here' for an enrolment that is not the person's", () => {
    const html = render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, (client) => {
      seedGate(client);
      failWith(client, gk.enrolment(ENROLMENT), problem(404, "tutoring.group_enrolment_not_found", "no"));
    });
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain('data-testid="group-enrolment"');
  });
});

describe("the group classroom's wording", () => {
  it("tells an observer of a group class that they see and hear only the tutor, and a learner the room is host-centred", () => {
    const watching = render(<ClassroomView bookingId={SESSION} watch group />);
    expect(watching).toContain(esc(en.lessons.classroom.groupWatchLead));
    expect(watching).not.toContain(esc(en.lessons.classroom.watchLead));
    expect(watching).toContain('data-testid="host-centred-note"');
    const learner = render(<ClassroomView bookingId={SESSION} watch={false} group />);
    expect(learner).toContain(esc(en.lessons.classroom.groupHostOnly));
  });

  it("says class, not lesson, on the buttons and notes of a group room (walk finding), and lesson in a lesson's room", () => {
    const learner = render(<ClassroomView bookingId={SESSION} watch={false} group />);
    expect(learner).toContain(esc(en.lessons.classroom.groupJoin));
    expect(learner).toContain(esc(en.lessons.classroom.groupBack));
    expect(learner).toContain(esc(en.lessons.classroom.groupNotRecorded));
    expect(learner).not.toContain(esc(en.lessons.classroom.join));
    expect(render(<ClassroomView bookingId={SESSION} watch group />)).toContain(esc(en.lessons.classroom.groupWatch));
    const lesson = render(<ClassroomView bookingId={SESSION} watch={false} />);
    expect(lesson).toContain(esc(en.lessons.classroom.join));
    expect(lesson).not.toContain(esc(en.lessons.classroom.groupJoin));
  });
});

describe("my group classes", () => {
  const seed = (items: GroupEnrolment[]) => (client: QueryClient) => {
    seedGate(client);
    client.setQueryData(gk.enrolments("UPCOMING"), infinite(items));
  };
  const row = (over: Partial<GroupEnrolment> = {}): GroupEnrolment =>
    ({
      id: ENROLMENT,
      status: "CONFIRMED",
      classTitle: "Multiplication boot camp",
      learner: { id: LEARNER, firstName: "Sara" },
      tutor: { id: TUTOR, displayName: "Amina W." },
      sessions: [
        { id: "s1", seq: 1, status: "COMPLETED", paid: true, startsAt: "2026-12-08T13:00:00.000Z", endsAt: "2026-12-08T13:25:00.000Z" },
        { id: SESSION, seq: 2, status: "SCHEDULED", paid: true, canJoin: true, startsAt: "2026-12-11T10:05:00.000Z", endsAt: "2026-12-11T10:30:00.000Z", joinOpensAt: "2026-12-11T09:55:00.000Z" },
      ],
      ...over,
    }) as GroupEnrolment;

  it("lists the enrolments with the class, the tutor, the child's first name, the state, the next session in the person's zone, progress and Join when it is open", () => {
    const html = render(<EnrolmentsView now={NOW} />, seed([row(), row({ id: "e2", status: "HELD", sessions: [] })]));
    expect(html.match(/data-testid="enrolment-row"/g)).toHaveLength(2);
    expect(html).toContain("Multiplication boot camp");
    expect(html).toContain("With Amina W.");
    expect(html).toContain("for Sara");
    expect(html).toContain(en.groupClasses.enrolmentStatus.CONFIRMED);
    expect(html).toContain(en.groupClasses.enrolmentStatus.HELD);
    expect(html).toContain("01:05 PM to 01:30 PM");
    expect(html).toContain("1 of 2 classes taught");
    expect(html).toContain('data-testid="row-join"');
    expect(html).toContain(`group=1`);
    expect(html).toContain(`href="/tutoring/group-enrolments/${ENROLMENT}"`);
    // The three pages of "My lessons" are joined by the switch.
    expect(html).toContain('data-testid="lessons-switch"');
  });

  it("says what to do next when there is none", () => {
    const html = render(<EnrolmentsView now={NOW} />, seed([]));
    expect(html).toContain(esc(en.groupClasses.list.emptyUpcoming));
    expect(html).toContain(esc(en.groupClasses.list.find));
  });
});

describe("the tutor's group classes", () => {
  const profile = { subjects: [{ id: "ts1", subjectName: "Maths" }] } as unknown as TutorProfile;
  const mine = (over: Partial<ClassMine> = {}): ClassMine => ({
    id: CLASS,
    title: "Multiplication boot camp",
    description: "Fast practice.",
    status: "PUBLISHED",
    subjectId: "ts1",
    subjectName: "Maths",
    ageGroups: ["PRIMARY"],
    pricePerSessionMinor: 125000,
    currencyCode: "KES",
    sessionMinutes: 25,
    minLearners: 2,
    maxLearners: 8,
    mediaFormat: "VIDEO",
    imageMediaId: IMAGE,
    sections: [{ id: SECTION, status: "OPEN", firstSessionOn: "2026-12-15", startTime: "16:00:00", timeZone: "Africa/Nairobi", sessionCount: 4, seatsTaken: 3, confirmed: 2 }],
    ...over,
  });
  const services = { currencyCode: "KES", durations: [25, 30, 60] };
  const seed = (classes: ClassMine[]) => (client: QueryClient) => {
    client.setQueryData(gk.mine, classes);
    client.setQueryData(tgk.services, services);
  };

  it("lists the classes with their state, who they are for, numbers and weekly times (each a link to its page)", () => {
    const html = render(<TutorGroupsTab profile={profile} userId={USER} />, seed([mine()]));
    expect(html).toContain('data-testid="tutor-class"');
    expect(html).toContain("Multiplication boot camp");
    expect(html).toContain(en.groupClasses.classStatus.PUBLISHED);
    expect(html).toContain("For children: Primary school");
    expect(html).toContain("2 to 8 learners");
    expect(html).toContain("KES 1,250.00 per class");
    expect(html).toContain('data-variant="THUMB"');
    expect(html).toContain(`href="/tutor/group-sections/${SECTION}"`);
    expect(html).toContain("Every Tuesday");
    expect(html).toContain("3 of 8 places taken · 2 paid");
    expect(html).toContain('data-testid="add-section"');
    expect(html).toContain('data-testid="edit-class"');
    expect(html).not.toContain('data-testid="submit-class"');
  });

  it("offers Send for review for a draft, tells that a class in review is not found yet, and nothing for an archived one", () => {
    const draft = render(<TutorGroupsTab profile={profile} userId={USER} />, seed([mine({ status: "DRAFT", sections: [] })]));
    expect(draft).toContain('data-testid="submit-class"');
    expect(draft).toContain(esc(en.groupClasses.tutor.noTimes));
    const review = render(<TutorGroupsTab profile={profile} userId={USER} />, seed([mine({ status: "PENDING_REVIEW" })]));
    expect(review).toContain('data-testid="class-in-review"');
    const archived = render(<TutorGroupsTab profile={profile} userId={USER} />, seed([mine({ status: "ARCHIVED" })]));
    expect(archived).not.toContain('data-testid="edit-class"');
    expect(archived).not.toContain('data-testid="add-section"');
    expect(archived).not.toContain('data-testid="archive-class"');
  });

  it("tells that only the class waits (the listing is not touched), that running times go on, and why a class was returned to its draft (D67)", () => {
    const first = render(<TutorGroupsTab profile={profile} userId={USER} />, seed([mine({ status: "PENDING_REVIEW", everApproved: false })]));
    expect(first).toContain(esc(en.groupClasses.tutor.inReview));
    expect(first).not.toContain(esc(en.groupClasses.tutor.inReviewRunning));
    expect(first).not.toMatch(/listing (goes|is sent) back/i);
    const changed = render(<TutorGroupsTab profile={profile} userId={USER} />, seed([mine({ status: "PENDING_REVIEW", everApproved: true })]));
    expect(changed).toContain(esc(en.groupClasses.tutor.inReviewRunning));
    const returned = render(<TutorGroupsTab profile={profile} userId={USER} />, seed([mine({ status: "DRAFT", reasonCode: "IMAGE_NOT_ACCEPTED", sections: [] })]));
    expect(returned).toContain('data-testid="class-returned"');
    expect(returned).toContain(esc(en.groupClasses.tutor.reason.IMAGE_NOT_ACCEPTED));
    expect(returned).toContain('data-testid="submit-class"');
    // a reason is only shown for a draft
    expect(render(<TutorGroupsTab profile={profile} userId={USER} />, seed([mine({ status: "PUBLISHED", reasonCode: "OTHER" })]))).not.toContain('data-testid="class-returned"');
  });

  it("invites the first class when there is none", () => {
    expect(render(<TutorGroupsTab profile={profile} userId={USER} />, seed([]))).toContain(esc(en.groupClasses.tutor.empty));
  });
});

describe("the class form (D64)", () => {
  const profile = { subjects: [{ id: "ts1", subjectName: "Maths" }] } as unknown as TutorProfile;
  const view = { currencyCode: "KES", durations: [25, 30, 60], floors: [] };

  it("asks who the class is for as adults or children, with the children's age groups, and says a class is never both", () => {
    const html = render(<ClassFormDialog view={view as never} profile={profile} userId={USER} onClose={() => undefined} />);
    expect(html).toContain('data-testid="class-audience"');
    expect(html).toContain(esc(en.groupClasses.tutor.form.audienceOption.CHILDREN));
    expect(html).toContain(esc(en.groupClasses.tutor.form.audienceOption.ADULTS));
    for (const label of [en.tutorDirectory.age.PRIMARY, en.tutorDirectory.age.LOWER_SECONDARY, en.tutorDirectory.age.UPPER_SECONDARY]) expect(html).toContain(esc(label));
    // The adults' age group is not one of the children's boxes.
    expect(html.match(/type="checkbox"/g)).toHaveLength(3);
    expect(html).toContain(esc(en.groupClasses.tutor.form.audienceHint));
  });

  it("has the fields: title, description, subject, classroom, price with the currency, length, learners, and the picture with the review note", () => {
    const html = render(<ClassFormDialog view={view as never} profile={profile} userId={USER} onClose={() => undefined} />);
    const f = en.groupClasses.tutor.form;
    for (const label of [f.title, f.description, f.subject, f.media, f.minutes, f.minLearners, f.maxLearners, f.image, f.price.replace("{currency}", "KES")]) expect(html).toContain(esc(label));
    expect(html).toContain('data-purpose="GROUP_CLASS"');
    // the upload names the tutor's own account as its context (the API fills a missing one only for an avatar)
    expect(html).toContain('data-context-type="USER"');
    expect(html).toContain(`data-context-id="${USER}"`);
    // The image's review note: nobody but the tutor, no children.
    expect(html).toContain('data-testid="class-image-note"');
    expect(html).toContain(esc(f.imageNote));
  });

  it("starts an edit from the class and warns that its words go back to review", () => {
    const klassMine: ClassMine = { id: CLASS, title: "Adults' algebra", description: "x", subjectId: "ts1", ageGroups: ["ADULT"], pricePerSessionMinor: 500000, sessionMinutes: 60, minLearners: 3, maxLearners: 6, mediaFormat: "AUDIO", status: "PUBLISHED" };
    const html = render(<ClassFormDialog mine={klassMine} view={view as never} profile={profile} userId={USER} onClose={() => undefined} />);
    expect(html).toContain("Adults&#x27; algebra");
    expect(html).toContain('value="5000.00"');
    // Adults chosen: the children's boxes are not drawn.
    expect(html).not.toContain('type="checkbox"');
    expect(html).toContain(esc(en.groupClasses.tutor.form.editTitle));
  });
});

describe("a weekly time's form", () => {
  it("shows the zone, the first date with its weekday rule, the start time, the number of classes and the optional deadline", () => {
    const html = render(<SectionFormDialog classId={CLASS} today="2026-12-11" now={NOW} onClose={() => undefined} />);
    const f = en.groupClasses.tutor.sectionForm;
    expect(html).toContain('data-testid="section-zone"');
    expect(html).toContain("Africa/Nairobi");
    for (const label of [f.firstDate, f.startTime, f.sessionCount, f.deadline, f.deadlineDate, f.deadlineTime]) expect(html).toContain(esc(label));
    expect(html).toContain('min="2026-12-11"');
    expect(html).toContain(esc(f.deadlineHint));
  });
});

describe("a weekly time for its tutor", () => {
  const section = (over: Partial<SectionMine> = {}): SectionMine => ({
    id: SECTION,
    classId: CLASS,
    status: "OPEN",
    firstSessionOn: "2026-12-15",
    startTime: "16:00:00",
    timeZone: "Africa/Nairobi",
    sessionCount: 3,
    pricePerSessionMinor: 125000,
    totalMinor: 375000,
    currencyCode: "KES",
    minLearners: 2,
    maxLearners: 8,
    seatsTaken: 3,
    confirmed: 2,
    enrolmentDeadline: "2026-12-14T13:00:00.000Z",
    deadlineMovable: true,
    canCancel: true,
    sessions: [
      { id: "s1", seq: 1, status: "COMPLETED", startsAt: "2026-12-08T13:00:00.000Z", endsAt: "2026-12-08T13:25:00.000Z", learnersAttended: 2, canJoin: false },
      { id: SESSION, seq: 2, status: "SCHEDULED", startsAt: "2026-12-11T10:05:00.000Z", endsAt: "2026-12-11T10:30:00.000Z", joinOpensAt: "2026-12-11T09:55:00.000Z", canJoin: true, learnersAttended: 0 },
      { id: "s3", seq: 3, status: "SCHEDULED", startsAt: "2026-12-18T13:00:00.000Z", endsAt: "2026-12-18T13:25:00.000Z", joinOpensAt: "2026-12-18T12:50:00.000Z", canJoin: false, learnersAttended: 0 },
    ],
    roster: [
      // Extra members a careless API could send: none of them may be drawn.
      { enrolmentId: "e1", firstName: "Sara", ageBand: "AGE_6_TO_9", gradeLabel: "Grade 4", status: "CONFIRMED", attendedSessions: [1], bookedBy: FAMILY, paymentId: "pay-secret", email: "family@example.com" } as never,
      { enrolmentId: "e2", firstName: "Ben", ageBand: "AGE_10_TO_12", gradeLabel: "Grade 6", status: "HELD", attendedSessions: [] },
    ],
    ...over,
  });
  const seed = (data: SectionMine) => (client: QueryClient) => {
    client.setQueryData(gk.mySection(SECTION), data);
    client.setQueryData(gk.myClass(CLASS), mineClass());
  };
  const mineClass = (): ClassMine => ({ id: CLASS, title: "Multiplication boot camp", sessionMinutes: 25, status: "PUBLISHED" });

  it("shows the rhythm, the money, the places, the deadline and the minimum", () => {
    const html = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section()));
    expect(html).toContain("Multiplication boot camp");
    expect(html).toContain(en.groupClasses.sectionStatus.OPEN);
    expect(html).toContain("Every Tuesday · 04:00 PM to 04:25 PM");
    expect(html).toContain("KES 1,250.00 · KES 3,750.00");
    expect(html).toContain("3 of 8 places taken, 2 paid. At least 2 paid learners are needed.");
    expect(html).toContain('data-testid="section-deadline"');
    expect(html).toContain(esc(en.groupClasses.tutor.section.deadlineMovable));
    expect(html).toContain('data-testid="section-below-min-note"');
  });

  it("lists the roster as first name, age band, grade and the state of the place, with a mark per session attended", () => {
    const html = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section()));
    expect(html.match(/data-testid="roster-row"/g)).toHaveLength(2);
    expect(html).toContain("Sara");
    expect(html).toContain(en.lessons.ageBand.AGE_6_TO_9);
    expect(html).toContain("Grade 4");
    expect(html).toContain(en.groupClasses.rosterStatus.CONFIRMED);
    expect(html).toContain(esc(en.groupClasses.rosterStatus.HELD));
    expect(html).toContain(esc(en.groupClasses.tutor.section.didAttend));
    expect(html).toContain(esc(en.groupClasses.tutor.section.didNotAttend));
  });

  it("never draws a family, a payment or a contact of a roster entry", () => {
    const html = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section()));
    for (const secret of [FAMILY, "pay-secret", "family@example.com", "bookedBy", "paymentId"]) expect(html).not.toContain(secret);
  });

  it("starts the open session as the host (a whole document load to the classroom) and shows who attended", () => {
    const html = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section()));
    expect(html.match(/data-testid="host-join"/g)).toHaveLength(1);
    expect(html).toContain("host=1");
    expect(html).toContain("group=1");
    expect(html).toContain('data-testid="host-join-later"');
    expect(html).toContain("2 learner seats attended");
  });

  it("offers publish and edit for a draft only, move the deadline while the API says it can be moved, and cancel while the API says so", () => {
    const draft = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section({ status: "DRAFT", deadlineMovable: false, canCancel: false })));
    expect(draft).toContain('data-testid="publish-section"');
    expect(draft).toContain('data-testid="edit-section"');
    expect(draft).not.toContain('data-testid="move-deadline"');
    expect(draft).not.toContain('data-testid="cancel-section"');
    const open = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section()));
    expect(open).not.toContain('data-testid="publish-section"');
    expect(open).toContain('data-testid="move-deadline"');
    expect(open).toContain('data-testid="cancel-section"');
    const moved = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section({ deadlineMovable: false })));
    expect(moved).not.toContain('data-testid="move-deadline"');
  });

  it("says a cancelled time was refunded and why, and an empty roster as such", () => {
    const html = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section({ status: "CANCELLED", canCancel: false, deadlineMovable: false, roster: [], cancellation: { byRole: "PLATFORM", reasonCode: "MIN_NOT_REACHED" } })));
    expect(html).toContain('data-testid="section-cancelled"');
    expect(html).toContain(esc(en.groupClasses.tutor.section.minNotReached));
    expect(html).toContain('data-testid="roster-empty"');
  });
});

describe("the console", () => {
  const platformSection = (over: Partial<PlatformSection> = {}): PlatformSection => ({
    id: SECTION,
    classId: CLASS,
    tutorId: TUTOR,
    status: "OPEN",
    countryCode: "KE",
    firstSessionOn: "2026-12-15",
    startTime: "16:00:00",
    timeZone: "Africa/Nairobi",
    sessionCount: 4,
    pricePerSessionMinor: 125000,
    currencyCode: "KES",
    minLearners: 2,
    maxLearners: 8,
    seatsTaken: 3,
    confirmed: 2,
    tutorCancellations: 1,
    ...over,
  });
  const MANAGE = [P.tutoringManage];
  const FINANCE = [P.tutoringFinance];

  it("lists weekly times with ids, the first day in the display zone, seats and money, and no name", () => {
    const html = render(<OpsGroupSectionsView />, (client) => client.setQueryData(gk.opsSections({}), infinite([platformSection(), platformSection({ id: "b2c3d4e5-0000-4000-8000-000000000002", status: "CANCELLED", tutorCancellations: 0 })])), MANAGE);
    expect(html.match(/data-testid="ops-group-row"/g)).toHaveLength(2);
    expect(html).toContain("7c3f2e74");
    expect(html).toContain("5a1f0c52");
    expect(html).toContain("04:00 PM");
    expect(html).toContain("1,250.00");
    expect(html).toContain("3 places taken (2 paid), at least 2, at most 8");
    expect(html).toContain("1 time cancelled by the tutor");
    expect(html).toContain(`href="/platform/tutoring/groups/${SECTION}"`);
    expect(html).toContain('data-testid="ops-group-status"');
    // the way back is Marketplace > Classes, the console's one entry for group classes
    expect(html).toContain('href="/platform/marketplace/classes"');
    expect(html).toContain('data-testid="ops-groups-back"');
    expect(html).not.toContain(CLASS);
  });

  it("opens for either tutoring permission and is 'nothing here' for anyone else", () => {
    const seed = (client: QueryClient) => client.setQueryData(gk.opsSections({}), infinite([platformSection()]));
    expect(render(<OpsGroupSectionsView />, seed, FINANCE)).toContain('data-testid="ops-group-sections"');
    expect(render(<OpsGroupSectionsView />, seed, [P.auditRead])).toContain('data-testid="nothing-here"');
  });

  const detailSeed = (data: PlatformSection) => (client: QueryClient) => client.setQueryData(gk.opsSection(SECTION), data);
  const withEnrolments = platformSection({
    sessions: [{ id: "s1", seq: 1, status: "SCHEDULED", startsAt: "2026-12-15T13:00:00.000Z", endsAt: "2026-12-15T13:25:00.000Z", learnersAttended: 0 }],
    enrolments: [
      { id: ENROLMENT, status: "CONFIRMED", bookedBy: FAMILY, learnerId: LEARNER, paymentId: "pay-1", amountMinor: 500000, currencyCode: "KES", sessionsPaid: 4, keptSessions: 0, refunds: [] },
      { id: "e2e2e2e2-0000-4000-8000-000000000002", status: "CANCELLED", bookedBy: FAMILY, learnerId: LEARNER, amountMinor: 500000, currencyCode: "KES", sessionsPaid: 4, keptSessions: 1, refunds: [{ id: "r1", status: "REQUESTED", amountMinor: 375000, currencyCode: "KES" }] },
    ],
  });

  it("shows a time's ids, state, money, sessions and enrolments with refunds, and no family or child", () => {
    const html = render(<OpsGroupSectionDetail sectionId={SECTION} />, detailSeed(withEnrolments), MANAGE);
    expect(html).toContain('data-testid="ops-group-detail"');
    expect(html).toContain("7c3f2e74");
    expect(html.match(/data-testid="ops-group-enrolment"/g)).toHaveLength(2);
    expect(html).toContain("1,250.00 × 4");
    expect(html).toContain('data-line="owed"');
    expect(html).toContain("KES 3,750.00");
    // Ids stay beginnings; family, learner and payment ids never appear.
    for (const secret of [FAMILY, LEARNER, "pay-1"]) expect(html).not.toContain(secret);
  });

  it("offers cancelling the time and a live enrolment to managers, and nothing to finance alone", () => {
    const manager = render(<OpsGroupSectionDetail sectionId={SECTION} />, detailSeed(withEnrolments), MANAGE);
    expect(manager).toContain('data-testid="ops-cancel-section"');
    expect(manager.match(/data-testid="ops-cancel-enrolment"/g)).toHaveLength(1);
    const finance = render(<OpsGroupSectionDetail sectionId={SECTION} />, detailSeed(withEnrolments), FINANCE);
    expect(finance).not.toContain('data-testid="ops-cancel-section"');
    expect(finance).not.toContain('data-testid="ops-cancel-enrolment"');
    const done = render(<OpsGroupSectionDetail sectionId={SECTION} />, detailSeed({ ...withEnrolments, status: "CANCELLED", cancellation: { byRole: "PLATFORM", reasonCode: "MIN_NOT_REACHED" } }), MANAGE);
    expect(done).not.toContain('data-testid="ops-cancel-section"');
    expect(done).toContain('data-testid="ops-group-cancelled"');
  });

  it("reads once and keeps nothing: the list lives a minute, the detail none", () => {
    expect(GROUPS_OPS_GC_MS).toBe(60_000);
  });

  it("shows a group enrolment's refund in the finance queue as text, never a link to a lesson", () => {
    const html = render(<RefundRow refund={{ id: "c1d2e3f4-aaaa-4bbb-8ccc-ddddeeeeffff", groupEnrolmentId: ENROLMENT, status: "REQUESTED", amountMinor: 375000, currencyCode: "KES", reasonCode: "MIN_NOT_REACHED" }} />, undefined, [P.tutoringFinance]);
    expect(html).toContain('data-testid="refund-group"');
    expect(html).toContain("8d40f385");
    expect(html).toContain(esc(en.lessons.ops.refundRow.group));
    expect(html).not.toContain("/platform/tutoring/bookings/");
  });
});

describe("disputes of held sessions and refunds after settlement (M47c)", () => {
  const NOTE = "The tutor left early, Sara cried";
  const DISPUTE = "e0a6f9eb-aaaa-4bbb-8ccc-3333dddd4444";
  const held = (over: Record<string, unknown> = {}) => ({ id: "s1", seq: 1, status: "COMPLETED", paid: true, canJoin: false, startsAt: "2026-12-08T13:00:00.000Z", endsAt: "2026-12-08T13:25:00.000Z", ...over });
  const familyEnrolment = (sessions: Record<string, unknown>[]): GroupEnrolment =>
    ({ id: ENROLMENT, status: "CONFIRMED", classId: CLASS, classTitle: "Multiplication boot camp", sectionId: SECTION, learner: { id: LEARNER, firstName: "Sara" }, tutor: { id: TUTOR, displayName: "Amina W." }, amountMinor: 500000, currencyCode: "KES", sessionsPaid: 4, timeZone: "Africa/Nairobi", sessions, capabilities: { canCancel: false, canPay: false }, refunds: [] }) as GroupEnrolment;
  const seedFamily = (data: GroupEnrolment) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.setQueryData(gk.enrolment(ENROLMENT), data);
  };

  it("offers 'Report a problem with this class' only where the API says canDispute, and shows where a report stands", () => {
    const html = render(<EnrolmentDetail enrolmentId={ENROLMENT} now={NOW} />, seedFamily(familyEnrolment([
      held({ canDispute: true, disputeUntil: "2026-12-11T13:30:00.000Z" }),
      held({ id: "s2", seq: 2, canDispute: false, dispute: { status: "OPEN", reasonCode: "CONDUCT" } }),
      held({ id: "s3", seq: 3, canDispute: false, refunded: true, dispute: { status: "DECIDED", outcome: "REFUNDED", reasonCode: "TUTOR_ABSENT" } }),
      held({ id: "s4", seq: 4, canDispute: false }),
    ])));
    expect(html.match(/data-testid="dispute-group-session"/g)).toHaveLength(1);
    expect(html).toContain(en.groupClasses.dispute.button);
    expect(html).toContain('data-state="open"');
    expect(html).toContain(esc(en.groupClasses.dispute.open));
    expect(html).toContain(esc(en.groupClasses.dispute.decidedRefunded));
    expect(html).toContain('data-testid="session-refunded"');
  });

  it("shows the tutor that a session is disputed, never who or why", () => {
    const section: SectionMine = {
      id: SECTION, classId: CLASS, status: "RUNNING", firstSessionOn: "2026-12-08", startTime: "16:00:00", timeZone: "Africa/Nairobi", sessionCount: 2, currencyCode: "KES", deadlineMovable: false, canCancel: false, roster: [],
      sessions: [
        { id: "s1", seq: 1, status: "COMPLETED", startsAt: "2026-12-08T13:00:00.000Z", endsAt: "2026-12-08T13:25:00.000Z", learnersAttended: 2, canJoin: false, openDisputes: 1 },
        { id: "s2", seq: 2, status: "COMPLETED", startsAt: "2026-12-09T13:00:00.000Z", endsAt: "2026-12-09T13:25:00.000Z", learnersAttended: 2, canJoin: false, openDisputes: 0 },
      ],
    } as SectionMine;
    const html = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, (client) => {
      client.setQueryData(gk.mySection(SECTION), section);
      client.setQueryData(gk.myClass(CLASS), { id: CLASS, title: "Multiplication boot camp", sessionMinutes: 25, status: "PUBLISHED" } as ClassMine);
    });
    expect(html.match(/data-testid="session-disputed"/g)).toHaveLength(1);
    expect(html).toContain(en.groupClasses.tutor.section.disputed);
  });

  const dispute = (over: Partial<PlatformGroupDispute> = {}): PlatformGroupDispute => ({ id: DISPUTE, enrolmentId: ENROLMENT, sessionId: "s1", sectionId: SECTION, tutorId: TUTOR, bookedBy: FAMILY, sessionSeq: 1, sessionStartsAt: "2026-12-08T13:00:00.000Z", shareMinor: 125000, currencyCode: "KES", reasonCode: "CONDUCT", status: "OPEN", openedAt: "2026-12-09T08:00:00.000Z", released: false, reference: "GRP-ABCD-EFGH", ...over });

  it("lists group disputes with ids, the share and a state, never the family's note, for operations only", () => {
    const seed = (client: QueryClient) => client.setQueryData(gk.opsDisputes({ status: "OPEN" }), infinite([dispute()]));
    const html = render(<OpsGroupDisputesView />, seed, [P.tutoringManage]);
    expect(html.match(/data-testid="group-dispute-row"/g)).toHaveLength(1);
    expect(html).toContain('data-testid="group-disputes-oldest"');
    expect(html).toContain(`href="/platform/tutoring/group-disputes/${DISPUTE}"`);
    expect(html).toContain("1,250.00");
    expect(html).not.toContain(NOTE);
    expect(html).not.toContain(FAMILY);
    expect(render(<OpsGroupDisputesView />, seed, [P.tutoringFinance])).toContain('data-testid="nothing-here"');
  });

  it("shows the note on the dispute's own page as text and offers the two decisions while it is open", () => {
    const seed = (data: PlatformGroupDispute) => (client: QueryClient) => client.setQueryData(gk.opsDispute(DISPUTE), data);
    const open = render(<OpsGroupDisputeDetail disputeId={DISPUTE} />, seed(dispute({ note: `${NOTE} <b>bold</b>` })), [P.tutoringManage]);
    expect(open).toContain('data-testid="group-dispute-note"');
    expect(open).toContain("&lt;b&gt;bold&lt;/b&gt;");
    expect(open).toContain('data-testid="group-decide-completed"');
    expect(open).toContain('data-testid="group-decide-refunded"');
    const decided = render(<OpsGroupDisputeDetail disputeId={DISPUTE} />, seed(dispute({ status: "DECIDED", outcome: "REFUNDED", decisionReason: "CONDUCT" })), [P.tutoringManage]);
    expect(decided).not.toContain('data-testid="group-dispute-actions"');
    expect(decided).toContain(esc(en.groupClasses.disputes.detail.decidedRefunded));
  });

  it("lets finance choose only the sessions the API marks refundable; operations read without the action", () => {
    const enrolment: PlatformEnrolment = {
      id: ENROLMENT, status: "COMPLETED", bookedBy: FAMILY, amountMinor: 500000, currencyCode: "KES", sessionsPaid: 4, sectionId: SECTION, reference: "GRP-ABCD-EFGH", refunds: [],
      sessions: [
        { sessionId: "s1", seq: 1, status: "COMPLETED", shareMinor: 125000, paid: true, refunded: false, released: true, refundable: true },
        { sessionId: "s2", seq: 2, status: "COMPLETED", shareMinor: 125000, paid: true, refunded: false, released: false, disputeStatus: "OPEN", refundable: false },
        { sessionId: "s3", seq: 3, status: "TUTOR_ABSENT", shareMinor: 125000, paid: true, refunded: true, released: false, refundable: false },
        { sessionId: "s4", seq: 4, status: "SCHEDULED", shareMinor: 125000, paid: true, refunded: false, released: false, refundable: false },
      ],
    };
    const seed = (client: QueryClient) => client.setQueryData(gk.opsEnrolment(ENROLMENT), enrolment);
    const finance = render(<OpsGroupEnrolmentDetail enrolmentId={ENROLMENT} />, seed, [P.tutoringFinance]);
    expect(finance.match(/data-testid="refund-session-choice"/g)).toHaveLength(1);
    expect(finance).toContain('data-testid="refund-sessions"');
    expect(finance).toContain(en.groupClasses.refundSessions.disputed);
    const ops = render(<OpsGroupEnrolmentDetail enrolmentId={ENROLMENT} />, seed, [P.tutoringManage]);
    expect(ops).not.toContain('data-testid="refund-session-choice"');
    expect(ops).not.toContain('data-testid="refund-sessions"');
    expect(render(<OpsGroupEnrolmentDetail enrolmentId={ENROLMENT} />, seed, [P.auditRead])).toContain('data-testid="nothing-here"');
  });
});
