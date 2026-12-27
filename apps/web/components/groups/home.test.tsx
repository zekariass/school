import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { gk } from "@/lib/groups/queries";
import type { ClassMine, GroupClass, GroupClassCard, GroupPlace, SectionMine } from "@/lib/groups/types";
import { metaQuery } from "@/lib/meta-query";
import { dk } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities } from "@/lib/tutor-directory/types";
import { tgk } from "@/lib/tutoring/queries";
import type { Learner } from "@/lib/tutoring/types";
import { tk } from "@/lib/tutors/queries";
import type { TutorProfile } from "@/lib/tutors/types";
import { GroupClassesView } from "@/components/tutoring/group-classes-view";
import { ClassBody } from "./class-detail-view";
import { ClassFormDialog } from "./class-form-dialog";
import { EnrolView } from "./enrol-view";
import { PlaceBody } from "./place-detail";
import { PlacesList } from "./places-list";
import { RequestPlace } from "./request-place";
import { TutorSectionDetail } from "./tutor-section-detail";
import { VenueReveal } from "./venue-reveal";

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
vi.mock("@/components/media/image-uploader", () => ({ ImageUploader: () => <span data-testid="uploader" /> }));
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
const SECTION = "7c3f2e74-3333-4444-8555-666677778888";
const PLACE = "8d40f385-4444-4555-8666-777788889999";
const LEARNER = "ab62b5a7-6666-4777-8888-99990000bbbb";
const AREA = "9e51a496-5555-4666-8777-88889999aaaa";
const USER = "0c1f2a3b-4444-4555-8666-777788889999";
const FIRST = "2026-12-15T13:00:00.000Z"; // 16:00 in Nairobi (GMT+3)
const NOW = Date.parse("2026-12-11T10:00:00.000Z");
const SECRET = "Bole Medhanialem, house 12, behind the blue gate";

const caps = (over: Partial<DirectoryCapabilities> = {}): DirectoryCapabilities => ({ enabled: true, mayUse: true, countryCode: "KE", maxPageSize: 20, lessonDurations: [30, 60], ordering: { factors: ["RELEVANCE"], paidPlacement: false }, ...over });
const area = { id: AREA, name: { en: "Westlands", sw: "Westlands" } };
const time = (over: Record<string, unknown> = {}) => ({ id: SECTION, firstSessionAt: FIRST, startTime: "16:00:00", timeZone: "Africa/Nairobi", seatsLeft: 3, sessionCount: 4, currencyCode: "KES", enrolmentDeadline: "2026-12-14T13:00:00.000Z", ageGroups: ["PRIMARY"], ...over });
const tutor = { id: TUTOR, displayName: "Amina W.", verified: true };

const homeClass = (over: Partial<GroupClass> = {}): GroupClass =>
  ({ id: CLASS, title: "Maths club at home", description: "A small group near you.", subjectName: "Maths", ageGroups: ["PRIMARY"], sessionMinutes: 60, minLearners: 2, maxLearners: 6, currencyCode: "KES", deliveryMode: "HOME", area, tutor, weeklyTimes: [time()], ...over }) as GroupClass;

const homeCard = (over: Partial<GroupClassCard> = {}): GroupClassCard =>
  ({ id: CLASS, title: "Maths club at home", subjectName: "Maths", ageGroups: ["PRIMARY"], currencyCode: "KES", sessionMinutes: 60, maxLearners: 6, deliveryMode: "HOME", area, tutor, weeklyTimes: [time()], relevance: 0, ...over }) as GroupClassCard;

const learner = (over: Partial<Learner> = {}): Learner => ({ id: LEARNER, kind: "OWN", firstName: "Sara", ageYears: 9, minor: true, gradeLabel: "Grade 4", ...over });

const place = (over: Partial<GroupPlace> = {}): GroupPlace =>
  ({
    id: PLACE,
    status: "REQUESTED",
    learner: { id: LEARNER, firstName: "Sara" },
    tutor: { id: TUTOR, displayName: "Amina W." },
    classId: CLASS,
    classTitle: "Maths club at home",
    sectionId: SECTION,
    sectionStatus: "OPEN",
    dayOfWeek: 2,
    startTime: "16:00:00",
    timeZone: "Africa/Nairobi",
    sessionCount: 2,
    area,
    currencyCode: "KES",
    sessions: [
      { id: "s1", seq: 1, startsAt: FIRST, endsAt: "2026-12-15T14:00:00.000Z", status: "SCHEDULED" },
      { id: "s2", seq: 2, startsAt: "2026-12-22T13:00:00.000Z", endsAt: "2026-12-22T14:00:00.000Z", status: "SCHEDULED" },
    ],
    answerBy: "2026-12-14T13:00:00.000Z",
    capabilities: { canCancel: true, canReadVenue: false },
    ...over,
  }) as GroupPlace;

function render(node: React.ReactNode, seed?: (client: QueryClient) => void) {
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
  const errors: Error[] = [];
  const body = (
    <NextIntlClientProvider locale="en" messages={messages.en} onError={(error) => errors.push(error)}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>
  );
  const html = renderToStaticMarkup(body).replace(/\u00a0/g, " ");
  const real = errors.filter((error) => !error.message.startsWith("ENVIRONMENT_FALLBACK"));
  if (real.length > 0) throw new Error(real.map((error) => error.message).join("\n"));
  return html;
}

const infinite = <T,>(items: T[]) => ({ pages: [{ items }], pageParams: [undefined] });
const seedGate = (client: QueryClient) => client.setQueryData(dk.capabilities, caps());

describe("a class at a place: what a family reads", () => {
  it("shows the area and 'arranged with the tutor' when the tutor gave no price, and never a total or a payment", () => {
    const html = render(<ClassBody data={homeClass()} />);
    expect(html).toContain('data-testid="home-area"');
    expect(html).toContain("Held in Westlands");
    expect(html).toContain(esc(en.groupClasses.home.priceArranged));
    expect(html).toContain(esc(en.groupClasses.home.paymentNote));
    expect(html).not.toContain('data-testid="class-price"');
    expect(html).not.toContain('data-testid="time-total"');
    expect(html).not.toContain(esc(en.groupClasses.detail.hostOnly));
    expect(html).not.toContain(esc(en.groupClasses.detail.notRecorded));
    expect(html).toContain(esc(en.groupClasses.detail.venueAfterAccept));
    // the way in is a request, not an enrolment
    expect(html).toContain(esc(en.groupClasses.detail.requestPlace));
    expect(html).toContain(`href="/tutoring/group-classes/${CLASS}/enrol?section=${SECTION}"`);
  });

  it("has the bar below lg for a class at a place, with no price in it", () => {
    const html = render(<ClassBody data={homeClass({ pricePerSessionMinor: 125000, weeklyTimes: [time({ pricePerSessionMinor: 125000 })] as never })} />);
    const start = html.indexOf('data-testid="panel-action-bar"');
    expect(start).toBeGreaterThan(0);
    const bar = html.slice(html.lastIndexOf("<div", start), html.indexOf("</div>", start));
    expect(bar).toContain(esc(en.groupClasses.detail.timesTitle));
    expect(bar).not.toContain("1,250.00");
  });

  it("shows an informative price as 'paid directly to the tutor'", () => {
    const html = render(<ClassBody data={homeClass({ pricePerSessionMinor: 125000, weeklyTimes: [time({ pricePerSessionMinor: 125000 })] as never })} />);
    expect(html).toContain("About KES 1,250.00 per class, paid directly to the tutor.");
  });

  it("draws a home class on a card with its area and the payment line, and no 'per class' price", () => {
    const html = render(<GroupClassesView />, (client) => {
      seedGate(client);
      client.setQueryData(gk.search({}), infinite([homeCard({ pricePerSessionMinor: 125000, weeklyTimes: [time({ pricePerSessionMinor: 125000 })] as never })]));
      client.setQueryData(dk.curriculum, { subjects: [], levels: [] });
    });
    expect(html).toContain('data-testid="group-card-home"');
    expect(html).toContain("Held in Westlands");
    expect(html).toContain("About KES 1,250.00 per class, paid directly to the tutor");
    expect(html).not.toContain("KES 1,250.00 per class ·");
    // the search can ask for classes at a place
    expect(html).toContain(esc(en.tutoring.groups.filters.whereOption.HOME));
  });

  it("asks for a place instead of paying: no family notice, no total, 'Send request' and the sentence that nothing is paid", () => {
    const html = render(<EnrolView link={{ classId: CLASS, sectionId: SECTION }} />, (client) => {
      seedGate(client);
      client.setQueryData(gk.detail(CLASS), homeClass());
      client.setQueryData(tgk.learners, { items: [learner()] });
    });
    expect(html).toContain('data-testid="group-request"');
    expect(html).toContain(esc(en.groupClasses.home.request.send));
    expect(html).toContain(esc(en.groupClasses.home.paymentNote));
    expect(html).toContain("Sara");
    expect(html).not.toContain('data-testid="group-enrol"');
    expect(html).not.toContain(esc(en.groupClasses.enrol.paidInFull));
    expect(html).not.toContain(esc(en.groupClasses.enrol.next));
  });

  it("tells a request apart from an online enrolment by the class's delivery only", () => {
    const html = render(<RequestPlace classId={CLASS} sectionId={SECTION} />, (client) => {
      client.setQueryData(gk.detail(CLASS), homeClass({ weeklyTimes: [time({ seatsLeft: 0 })] as never }));
      client.setQueryData(tgk.learners, { items: [learner()] });
    });
    expect(html).toContain('data-testid="request-blocked-full"');
  });
});

describe("a place of the family", () => {
  it("says the request waits, names the answer-by time and offers to withdraw, with no venue", () => {
    const html = render(<PlaceBody place={place()} />);
    expect(html).toContain('data-testid="place-waiting"');
    expect(html).toContain('data-testid="place-answer-by"');
    expect(html).toContain(esc(en.groupClasses.home.place.withdraw));
    expect(html).not.toContain('data-testid="venue-reveal"');
    expect(html).toContain(esc(en.groupClasses.home.priceArranged));
    expect(html).toContain("Sara");
  });

  it("offers 'Show the place' for an accepted place, hidden until pressed, and never prints the venue in the page", () => {
    const html = render(<PlaceBody place={place({ status: "ACCEPTED", capabilities: { canCancel: true, canReadVenue: true } })} />);
    expect(html).toContain('data-testid="venue-reveal"');
    expect(html).toContain('data-shown="no"');
    expect(html).toContain('data-testid="venue-show"');
    expect(html).not.toContain('data-testid="venue-text"');
    expect(html).toContain(esc(en.groupClasses.home.place.cancel));
  });

  it("follows the API's capability: no venue block when the API did not allow it, none for an ended place, and no cancel button", () => {
    const ended = render(<PlaceBody place={place({ status: "CANCELLED", capabilities: { canCancel: false, canReadVenue: false }, closure: { byRole: "TUTOR", reasonCode: "NOT_AVAILABLE", at: "2026-12-12T10:00:00Z" } })} />);
    expect(ended).not.toContain('data-testid="venue-reveal"');
    expect(ended).not.toContain('data-testid="place-cancel"');
    expect(ended).toContain('data-testid="place-closure"');
    expect(ended).toContain(esc(en.groupClasses.home.place.closedBy.TUTOR));
    expect(ended).toContain(esc(en.groupClasses.home.reasons.NOT_AVAILABLE));
    expect(ended).toContain(esc(en.groupClasses.home.place.nothingPaid));
  });

  it("shows the venue only inside the reveal when it was asked for (tests start it shown), hidden from print", () => {
    const html = render(<VenueReveal target={{ kind: "family", placeId: PLACE }} shown={{ venue: SECRET, readableUntil: undefined }} />);
    expect(html).toContain('data-shown="yes"');
    expect(html).toContain(SECRET);
    expect(html).toContain("print:hidden");
    expect(html).toContain('data-testid="venue-hide"');
    const hidden = render(<VenueReveal target={{ kind: "tutor", sectionId: SECTION }} />);
    expect(hidden).not.toContain(SECRET);
    expect(hidden).toContain(esc(en.groupClasses.home.venue.hiddenTutor));
  });

  it("lists requests and places under the family's group classes, and nothing when there is none", () => {
    const html = render(<PlacesList scope="UPCOMING" />, (client) => client.setQueryData(gk.places("UPCOMING"), infinite([place(), place({ id: "8d40f385-4444-4555-8666-77778888aaaa", status: "ACCEPTED" })])));
    expect(html).toContain('data-testid="places-section"');
    expect(html.match(/data-testid="place-list-row"/g)).toHaveLength(2);
    expect(html).toContain(`href="/tutoring/group-places/${PLACE}"`);
    expect(html).toContain("Held in Westlands");
    expect(render(<PlacesList scope="UPCOMING" />, (client) => client.setQueryData(gk.places("UPCOMING"), infinite([])))).not.toContain("places-section");
  });
});

describe("a class at a place: what the tutor does", () => {
  const profile = { subjects: [{ id: "ts1", subjectName: "Maths" }] } as unknown as TutorProfile;
  const homeView = { currencyCode: "KES", durations: [30, 60], floors: [], homeEnabled: true, services: [{ deliveryMode: "HOME", status: "ACTIVE", locations: [{ area }] }] };

  it("offers where it is taught only where home tutorials are on, and an area from the tutor's own home services", () => {
    const withHome = render(<ClassFormDialog view={homeView as never} profile={profile} userId={USER} onClose={() => undefined} />);
    expect(withHome).toContain('data-testid="class-delivery"');
    expect(withHome).toContain(esc(en.groupClasses.tutor.form.deliveryOption.HOME));
    const without = render(<ClassFormDialog view={{ ...homeView, homeEnabled: false } as never} profile={profile} userId={USER} onClose={() => undefined} />);
    expect(without).not.toContain('data-testid="class-delivery"');
  });

  it("edits a class at a place with an area and an optional price, and no classroom format", () => {
    const mine: ClassMine = { id: CLASS, title: "Maths club", description: "Together", subjectId: "ts1", deliveryMode: "HOME", area, ageGroups: ["PRIMARY"], sessionMinutes: 60, minLearners: 2, maxLearners: 6, status: "DRAFT", currencyCode: "KES" };
    const html = render(<ClassFormDialog mine={mine} view={homeView as never} profile={profile} userId={USER} onClose={() => undefined} />);
    expect(html).toContain('data-testid="class-area"');
    expect(html).toContain(esc(en.groupClasses.tutor.form.areaHint));
    expect(html).not.toContain(esc(en.groupClasses.tutor.form.media));
    expect(html).not.toContain('data-testid="class-delivery"');
    expect(html).toContain(esc(en.groupClasses.tutor.form.homePrice.replace("{currency}", "KES")));
  });

  const section = (over: Partial<SectionMine> = {}): SectionMine =>
    ({
      id: SECTION,
      classId: CLASS,
      status: "OPEN",
      deliveryMode: "HOME",
      venueGiven: true,
      firstSessionOn: "2026-12-15",
      startTime: "16:00:00",
      timeZone: "Africa/Nairobi",
      sessionCount: 2,
      enrolmentDeadline: "2026-12-14T13:00:00.000Z",
      currencyCode: "KES",
      minLearners: 2,
      maxLearners: 6,
      seatsTaken: 1,
      confirmed: 1,
      sessions: [{ id: "s1", seq: 1, startsAt: FIRST, endsAt: "2026-12-15T14:00:00.000Z", status: "SCHEDULED", learnersAttended: 0, canJoin: false }],
      roster: [],
      places: [
        { placeId: PLACE, firstName: "Sara", ageBand: "AGE_6_TO_9", gradeLabel: "Grade 4", status: "REQUESTED", answerBy: "2026-12-14T13:00:00.000Z" },
        { placeId: "8d40f385-4444-4555-8666-77778888aaaa", firstName: "Omar", ageBand: "AGE_10_TO_12", status: "ACCEPTED" },
      ],
      canCancel: true,
      deadlineMovable: false,
      ...over,
    }) as SectionMine;
  const seed = (s: SectionMine) => (client: QueryClient) => {
    client.setQueryData(gk.mySection(SECTION), s);
    client.setQueryData(gk.myClass(CLASS), { id: CLASS, title: "Maths club", sessionMinutes: 60 });
  };

  it("shows the requests and places by first name, age band and grade, with Accept and Decline on a request and Remove on a place", () => {
    const html = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section()));
    expect(html).toContain('data-testid="tutor-places"');
    expect(html.match(/data-testid="place-row"/g)).toHaveLength(2);
    expect(html).toContain("Sara");
    expect(html).toContain("Omar");
    expect(html.match(/data-testid="place-accept"/g)).toHaveLength(1);
    expect(html.match(/data-testid="place-decline"/g)).toHaveLength(1);
    expect(html.match(/data-testid="place-remove"/g)).toHaveLength(1);
    expect(html).toContain('data-testid="place-answer-by"');
    // no money, no roster of enrolments, no classroom
    expect(html).not.toContain('data-testid="roster"');
    expect(html).not.toContain('data-testid="host-join"');
    expect(html).not.toContain('data-testid="session-attended"');
    expect(html).toContain(esc(en.groupClasses.home.paymentNote));
  });

  it("keeps the venue behind 'Show the place' and offers to change it while the time is not over", () => {
    const html = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section()));
    expect(html).toContain('data-testid="venue-reveal"');
    expect(html).toContain('data-shown="no"');
    expect(html).toContain('data-testid="venue-form"');
    expect(html).toContain('data-testid="venue-input"');
    expect(html).toMatch(/autocomplete="off"/i);
    expect(html).toMatch(/spellcheck="false"/i);
    expect(html).not.toContain(SECRET);
    const ended = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section({ status: "CANCELLED", venueGiven: false, canCancel: false, cancellation: { byRole: "TUTOR", reasonCode: "OTHER", at: "2026-12-12T10:00:00Z" } })));
    expect(ended).not.toContain('data-testid="venue-form"');
    expect(ended).not.toContain('data-testid="venue-reveal"');
    expect(ended).toContain(esc(en.groupClasses.tutor.section.cancelledHomeNote));
  });

  it("does not let a draft be published before its venue is given", () => {
    const draft = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section({ status: "DRAFT", venueGiven: false, canCancel: false, places: [] })));
    expect(draft).toContain('data-testid="publish-needs-venue"');
    expect(draft).toMatch(/<button[^>]*disabled[^>]*data-testid="publish-section"/);
    const ready = render(<TutorSectionDetail sectionId={SECTION} now={NOW} />, seed(section({ status: "DRAFT", venueGiven: true, canCancel: false, places: [] })));
    expect(ready).not.toContain('data-testid="publish-needs-venue"');
  });
});
