import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { hk } from "@/lib/home/queries";
import { blankRow, emptyDraft, requestProblems, type RequestContext } from "@/lib/home/rules";
import type { FamilyRequest, TutorRequest } from "@/lib/home/types";
import { metaQuery } from "@/lib/meta-query";
import { dk } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities } from "@/lib/tutor-directory/types";
import { tgk } from "@/lib/tutoring/queries";
import type { Learner, ProfileService } from "@/lib/tutoring/types";
import { AddressForm } from "./address-form";
import { AddressReveal } from "./address-reveal";
import { FamilyRequestDetail } from "./family-request-detail";
import { FamilyRequestsView } from "./family-requests-view";
import { HomeRequestPanel } from "./request-panel";
import { RequestFields } from "./request-form";
import { TutorRequestDetail } from "./tutor-request-detail";
import { TutorRequestsTab } from "./tutor-requests-tab";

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
  usePathname: () => "/tutoring/home-requests",
  useRouter: () => ({ push: () => undefined, back: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({ MediaImage: () => null }));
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
const SERVICE = "6b2e1d63-2222-4333-8444-555566667777";
const REQUEST = "7c3f2e74-3333-4444-8555-666677778888";
const LEARNER = "8d40f385-4444-4555-8666-777788889999";
const AREA = "9e51a496-5555-4666-8777-88889999aaaa";
const NOW = Date.parse("2026-12-10T06:00:00.000Z");
// 07:00 UTC is 10:00 in Nairobi (GMT+3): the person's zone, not the machine's.
const T1 = { startsAt: "2026-12-12T07:00:00.000Z", endsAt: "2026-12-12T08:00:00.000Z", durationMinutes: 60 };
const T2 = { startsAt: "2026-12-13T07:00:00.000Z", endsAt: "2026-12-13T08:30:00.000Z", durationMinutes: 90 };
const ADDRESS_CANARY = "Zz-Canary Street 99 <script>x</script> Door 4";
const WORDS_CANARY = "Zz-words-canary needs fractions help";

const caps = (over: Partial<DirectoryCapabilities> = {}): DirectoryCapabilities => ({ enabled: true, mayUse: true, countryCode: "KE", maxPageSize: 20, lessonDurations: [30, 60, 90], ordering: { factors: ["RELEVANCE"], paidPlacement: false }, ...over });
const learner = (over: Partial<Learner> = {}): Learner => ({ id: LEARNER, kind: "OWN", firstName: "Sara", ageYears: 9, minor: true, gradeLabel: "Grade 4", ...over });
const homeService = (over: Partial<ProfileService> = {}): ProfileService =>
  ({
    id: SERVICE,
    teachingType: "INDIVIDUAL",
    deliveryMode: "HOME",
    subjects: ["Maths"],
    canBook: true,
    minNoticeHours: 12,
    bookingHorizonDays: 60,
    // A home service lists the tutor's own prices as information: no home screen shows them.
    prices: [{ durationMinutes: 60, priceMinor: 250000, currencyCode: "KES" }],
    areas: [{ id: "loc1", area: { id: AREA, name: { en: "Kilimani" } }, primary: true }],
    ...over,
  }) as ProfileService;

const familyRequest = (over: Partial<FamilyRequest> = {}): FamilyRequest => ({
  id: REQUEST,
  status: "REQUESTED",
  tutorId: TUTOR,
  tutorName: "Amina W.",
  serviceId: SERVICE,
  areaId: AREA,
  learner: { id: LEARNER, kind: "OWN", firstName: "Sara", ageYears: 9, available: true },
  requirements: WORDS_CANARY,
  preferredTimes: [T1, T2],
  proposedTimes: [],
  agreedTimes: [],
  addressGiven: false,
  expiresAt: "2026-12-13T06:00:00.000Z",
  timeZone: "Africa/Nairobi",
  capabilities: { canCancel: true, canDecline: false, canAcceptProposal: false, canGiveAddress: false, canReadAddress: false },
  ...over,
});

const tutorRequest = (over: Partial<TutorRequest> = {}): TutorRequest => ({
  id: REQUEST,
  status: "REQUESTED",
  areaId: AREA,
  learner: { firstName: "Sara", ageBand: "FROM_6_TO_9", gradeLabel: "Grade 4" },
  requirements: WORDS_CANARY,
  preferredTimes: [T1, T2],
  proposedTimes: [],
  agreedTimes: [],
  addressShared: false,
  expiresAt: "2026-12-13T06:00:00.000Z",
  timeZone: "Africa/Nairobi",
  capabilities: { canAccept: true, canDecline: true, canPropose: true, canCancel: false, canComplete: false, canReadAddress: false },
  ...over,
});

function makeClient(seed?: (client: QueryClient) => void) {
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
  seed?.(client);
  return client;
}

function render(node: React.ReactNode, seed?: (client: QueryClient) => void, client = makeClient(seed)) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const infinite = <T,>(items: T[]) => ({ pages: [{ items }], pageParams: [undefined] });
const problem = (status: number, code: string, detail: string) => new ApiRequestError(status, { type: "about:blank", title: code, detail, status, code } as never);
/** Puts a failed query into the cache, as a read that the API refused would leave it. */
function fail(client: QueryClient, queryKey: readonly unknown[], error: Error) {
  client.getQueryCache().build(client, { queryKey }).setState({ status: "error", error, fetchStatus: "idle", errorUpdateCount: 1, errorUpdatedAt: Date.now() } as never);
}
const noKeys = (html: string) => expect(html).not.toMatch(/\bhome\.[A-Za-z]+\.[A-Za-z]/);

describe("the profile's panel for a home service", () => {
  const panel = (services: ProfileService[], withMessage = true) => render(<HomeRequestPanel tutorId={TUTOR} services={services} subjects={["Maths"]} acceptingLearners viewerZone="Africa/Nairobi" withMessage={withMessage} now={NOW} />, (client) => client.setQueryData(dk.capabilities, caps()));

  it("offers 'Request a home lesson', names the areas, says payment is arranged with the tutor and shows no price", () => {
    const html = panel([homeService()]);
    expect(html).toContain('data-testid="home-request-panel"');
    expect(html).toContain(en.home.panel.request);
    expect(html).toContain('data-testid="home-request-open"');
    expect(html).not.toMatch(/data-testid="home-request-open"[^>]*disabled/);
    expect(html).toContain("Kilimani");
    expect(html).toContain(esc(en.home.payment.note));
    expect(html).not.toMatch(/KES|2,500|priceMinor/);
    expect(html).toContain('href="/tutoring/home-requests"');
    noKeys(html);
  });

  it("is off, with the API's own reason, while the service cannot be asked for", () => {
    const html = panel([homeService({ canBook: false, bookingUnavailableReason: "MINORS_REQUIREMENTS_MISSING" })]);
    expect(html).toMatch(/data-testid="home-request-open"[^>]*disabled|disabled=""[^>]*data-testid="home-request-open"/);
    expect(html).toContain(esc(en.tutoring.panel.unavailable.MINORS_REQUIREMENTS_MISSING));
    expect(panel([homeService({ canBook: false })])).toContain(esc(en.tutoring.panel.cannotBook));
  });

  it("is not drawn for a tutor without a home service, and an online service is not a home panel", () => {
    expect(panel([])).toBe("");
    expect(panel([{ id: SERVICE, teachingType: "INDIVIDUAL", deliveryMode: "ONLINE", mediaFormat: "VIDEO", canBook: true } as ProfileService])).toBe("");
    expect(panel([homeService({ teachingType: "GROUP" })])).toBe("");
  });
});

describe("the request form's fields", () => {
  const ctx: RequestContext = { tutorId: TUTOR, serviceId: SERVICE, zone: "Africa/Nairobi", now: NOW, minNoticeHours: 12 };
  const fields = (draft = emptyDraft(60), learners: Learner[] = [learner()], shown = false, rows = 1) =>
    render(
      <RequestFields
        draft={{ ...draft, times: Array.from({ length: rows }, (_, i) => draft.times[i] ?? blankRow(60)) }}
        onChange={() => undefined}
        learners={learners}
        learnersLoading={false}
        areas={[{ value: AREA, label: "Kilimani" }]}
        lengths={[30, 60, 90]}
        zone="Africa/Nairobi"
        today="2026-12-10"
        minNoticeHours={12}
        problems={shown ? requestProblems(draft, ctx) : null}
        onAddChild={() => undefined}
      />,
    );

  it("has the child picker with Add a child, the area, up to five times with the zone named, and the words", () => {
    const html = fields();
    expect(html).toContain('data-testid="home-form-learner"');
    expect(html).toContain("Sara");
    expect(html).toContain('data-testid="home-form-add-child"');
    expect(html).toContain(esc(en.home.form.area));
    expect(html).toContain('role="group" aria-label="Time 1"');
    expect(html).toContain('type="date"');
    expect(html).toContain('type="time"');
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    expect(html).toContain('data-testid="home-form-requirements"');
    expect(html).not.toContain("address-input");
    expect(html).not.toMatch(/KES|price/i);
    noKeys(html);
  });

  it("limits the times to five", () => {
    expect(fields(emptyDraft(60), [learner()], false, 4)).not.toMatch(/data-testid="home-form-times-add"[^>]*disabled/);
    const five = fields(emptyDraft(60), [learner()], false, 5);
    expect(five.match(/data-testid="home-form-times-row"/g)).toHaveLength(5);
    expect(five).toMatch(/disabled=""[^>]*data-testid="home-form-times-add"/);
  });

  it("shows what is missing after a try, each next to its field", () => {
    const html = fields(emptyDraft(60), [learner()], true);
    expect(html).toContain('data-testid="home-form-learner-required"');
    expect(html).toContain(esc(en.home.form.areaRequired));
    expect(html).toContain('data-testid="home-form-times-required"');
    const rows = fields({ ...emptyDraft(60), learnerId: LEARNER, areaId: AREA, times: [{ date: "2026-12-10", time: "18:00", minutes: 60 }] }, [learner()], true);
    expect(rows).toContain('data-testid="home-form-times-tooSoon"');
    expect(rows).toContain(esc(en.home.form.timeProblem.tooSoon.replace("{hours}", "12")));
  });

  it("asks to add a child when there is none", () => {
    expect(fields(emptyDraft(60), [])).toContain('data-testid="home-form-no-learners"');
  });
});

describe("My home requests", () => {
  const seed = (items: FamilyRequest[]) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.setQueryData(hk.familyList(undefined), infinite(items));
  };

  it("lists the requests with the tutor, the child's first name, the state and the first time in the person's zone", () => {
    const html = render(<FamilyRequestsView />, seed([familyRequest(), familyRequest({ id: "b2c3d4e5-0000-4000-8000-000000000002", status: "ACCEPTED", agreedTimes: [T2] })]));
    expect(html.match(/data-testid="home-request-row"/g)).toHaveLength(2);
    expect(html).toContain("With Amina W.");
    expect(html).toContain("for Sara");
    expect(html).toContain(en.home.status.REQUESTED);
    expect(html).toContain(en.home.status.ACCEPTED);
    expect(html).toContain("10:00 AM to 11:00 AM");
    // The zone is named on every row.
    expect(html.match(/data-testid="home-row-zone"/g)).toHaveLength(2);
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    expect(html).toContain('href="/tutoring/home-requests/' + REQUEST + '"');
    expect(html).toContain(esc(en.home.list.first.agreed.split("{when}")[0]!));
    expect(html).toContain("10:00 AM to 11:30 AM");
    // The words of the family and every price stay off the list.
    expect(html).not.toContain(WORDS_CANARY);
    expect(html).not.toMatch(/KES|priceMinor/);
    // The two lists are joined by the switch, and My lessons stays lit.
    expect(html).toContain('data-testid="lessons-switch"');
    noKeys(html);
  });

  it("says what to do next when there is none, and filters by the API's own states", () => {
    const html = render(<FamilyRequestsView />, seed([]));
    expect(html).toContain(esc(en.home.list.empty));
    expect(html).toContain(en.home.list.find);
    for (const status of ["REQUESTED", "ACCEPTED", "DECLINED", "PROPOSED", "COMPLETED", "CANCELLED"] as const) expect(html).toContain(en.home.status[status]);
  });

  it("draws nothing, not even the tabs, for somebody the API does not let in", () => {
    const html = render(<FamilyRequestsView />, (client) => {
      seed([familyRequest()])(client);
      client.setQueryData(dk.capabilities, caps({ enabled: false }));
    });
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain('data-testid="home-requests"');
  });
});

describe("a request of the family", () => {
  const detail = (request: FamilyRequest, extra?: (client: QueryClient) => void) =>
    render(<FamilyRequestDetail requestId={REQUEST} now={NOW} />, (client) => {
      client.setQueryData(dk.capabilities, caps());
      client.setQueryData(hk.familyOne(REQUEST), request);
      extra?.(client);
    });

  it("waits for the tutor: the child, the tutor, the family's words and the times, Cancel, the payment line and no price", () => {
    const html = detail(familyRequest());
    expect(html).toContain("Home lesson with Amina W.");
    expect(html).toContain(en.home.status.REQUESTED);
    expect(html).toContain('data-testid="home-waiting"');
    expect(html).toContain("Sara");
    expect(html).toContain(WORDS_CANARY);
    expect(html).toContain('data-testid="home-times-preferred"');
    expect(html).toContain("10:00 AM to 11:00 AM");
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    expect(html).toContain('data-testid="home-cancel"');
    expect(html).toContain(esc(en.home.payment.note));
    expect(html).not.toContain('data-testid="address-form"');
    expect(html).not.toContain('data-testid="address-reveal"');
    expect(html).not.toMatch(/KES|priceMinor|\bpay\b/i);
    noKeys(html);
  });

  it("lets the family accept the tutor's proposed times or decline, and keeps the first request in view", () => {
    const html = detail(familyRequest({ status: "PROPOSED", proposedTimes: [T2], capabilities: { canAcceptProposal: true, canDecline: true, canCancel: true } }));
    expect(html).toContain('data-testid="home-proposal"');
    expect(html).toContain('data-testid="home-proposal-times"');
    expect(html).toContain('data-testid="home-times-proposed"');
    expect(html).toContain('data-testid="home-times-preferred"');
    expect(html).toContain('data-testid="home-proposal-accept"');
    expect(html).toContain('data-testid="home-proposal-decline"');
    // Declining a proposal is the one way out; the extra Cancel is not offered next to it.
    expect(html).not.toContain('data-testid="home-proposal-cancel"');
    expect(html).toMatch(/type="checkbox"[^>]*checked/);
  });

  it("after an acceptance asks for the address (nothing of it is shown), and says the tutor accepted", () => {
    const html = detail(familyRequest({ status: "ACCEPTED", agreedTimes: [T1], capabilities: { canCancel: true, canGiveAddress: true, canReadAddress: false } }));
    expect(html).toContain('data-testid="home-accepted"');
    expect(html).toContain('data-testid="address-form"');
    expect(html).toContain(esc(en.home.address.formTitle));
    expect(html).toContain('autoComplete="off"');
    expect(html).toContain('data-testid="home-times-agreed"');
    expect(html).not.toContain('data-testid="address-reveal"');
  });

  it("shows the address only on demand: a button, hidden, and never the address", () => {
    const client = makeClient((c) => {
      c.setQueryData(dk.capabilities, caps());
      c.setQueryData(hk.familyOne(REQUEST), familyRequest({ status: "ACCEPTED", agreedTimes: [T1], addressGiven: true, readableUntil: "2027-01-12T00:00:00.000Z", capabilities: { canCancel: true, canGiveAddress: true, canReadAddress: true } }));
    });
    const html = render(<FamilyRequestDetail requestId={REQUEST} now={NOW} />, undefined, client);
    expect(html).toContain('data-testid="address-reveal"');
    expect(html).toContain('data-shown="no"');
    expect(html).toContain('data-testid="address-show"');
    expect(html).toContain(esc(en.home.address.show));
    expect(html).not.toContain('data-testid="address-text"');
    expect(html).not.toContain(ADDRESS_CANARY);
    // Giving it again is possible too, and the page names how long it can be read.
    expect(html).toContain(esc(en.home.address.formTitleChange));
    expect(html).toContain("January 12, 2027");
    // Nothing of an address is in a query: only the request (which says only that one was given).
    const keys = client.getQueryCache().getAll().map((q) => JSON.stringify(q.queryKey));
    expect(keys.filter((key) => /address/i.test(key))).toEqual([]);
    expect(JSON.stringify(client.getQueryCache().getAll().map((q) => q.state.data))).not.toContain("Canary Street");
  });

  it("ended: says who ended it and why, in words, with no actions", () => {
    const declined = detail(familyRequest({ status: "DECLINED", closedBy: "TUTOR", reasonCode: "OUTSIDE_AREA", capabilities: {} }));
    expect(declined).toContain('data-testid="home-closed"');
    expect(declined).toContain(esc(en.home.closed.byTutor));
    expect(declined).toContain(esc(en.home.reasons.OUTSIDE_AREA));
    expect(declined).not.toContain('data-testid="home-cancel"');
    const expired = detail(familyRequest({ status: "CANCELLED", closedBy: "SYSTEM", reasonCode: "EXPIRED", capabilities: {} }));
    expect(expired).toContain(esc(en.home.closed.expired));
    const done = detail(familyRequest({ status: "COMPLETED", capabilities: {} }));
    expect(done).toContain('data-testid="home-completed"');
  });

  it("is 'nothing here' for a 404, whatever the reason", () => {
    const html = render(<FamilyRequestDetail requestId={REQUEST} now={NOW} />, (client) => {
      client.setQueryData(dk.capabilities, caps());
      fail(client, hk.familyOne(REQUEST), problem(404, "tutoring.home_request_not_found", "Not found."));
    });
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain('data-testid="home-request-detail"');
  });
});

describe("the address on demand", () => {
  it("shows the address only once it was read, and for the tutor names the requesting adult there and nowhere else", () => {
    const family = render(<AddressReveal requestId={REQUEST} role="family" shown={{ address: ADDRESS_CANARY, requesterName: undefined, readableUntil: undefined }} />);
    expect(family).toContain('data-shown="yes"');
    // It is plain text: escaped, never markup.
    expect(family).toContain("Zz-Canary Street 99 &lt;script&gt;x&lt;/script&gt; Door 4");
    expect(family).not.toContain("<script>x</script>");
    expect(family).toContain('data-testid="address-hide"');
    expect(family).toContain("print:hidden");
    expect(family).not.toContain('data-testid="address-requester"');
    const tutor = render(<AddressReveal requestId={REQUEST} role="tutor" shown={{ address: "A street 1", requesterName: "Hana", readableUntil: undefined }} />);
    expect(tutor).toContain("Asked by Hana");
  });

  it("is hidden at first with the explanation of who can read it, for each side", () => {
    expect(render(<AddressReveal requestId={REQUEST} role="family" />)).toContain(esc(en.home.address.hiddenFamily));
    const tutor = render(<AddressReveal requestId={REQUEST} role="tutor" />);
    expect(tutor).toContain(esc(en.home.address.hiddenTutor));
    expect(tutor).not.toContain("Asked by");
  });

  it("leaves the query cache empty of the address while it is shown", () => {
    const client = makeClient();
    render(<AddressReveal requestId={REQUEST} role="family" shown={{ address: ADDRESS_CANARY, requesterName: undefined, readableUntil: undefined }} />, undefined, client);
    expect(client.getQueryCache().getAll().filter((q) => JSON.stringify(q.state.data ?? null).includes("Canary"))).toEqual([]);
    expect(client.getMutationCache().getAll()).toEqual([]);
  });

  it("the address form starts empty, asks for 5 to 300 characters and says who sees it", () => {
    const html = render(<AddressForm requestId={REQUEST} given={false} />);
    expect(html).toContain(esc(en.home.address.formBody));
    expect(html).toContain(en.home.address.fieldHint.replace("{min}", "5").replace("{max}", "300"));
    expect(html).toContain(">" + "</textarea>");
    expect(html).not.toContain(ADDRESS_CANARY);
  });
});

describe("the tutor's home requests", () => {
  const seedList = (items: TutorRequest[]) => (client: QueryClient) => client.setQueryData(hk.tutorList(undefined), infinite(items));

  it("lists the learner as first name, age band and grade only, never the family, and links to the request", () => {
    const html = render(<TutorRequestsTab />, seedList([tutorRequest(), tutorRequest({ id: "b2c3d4e5-0000-4000-8000-000000000002", status: "DECLINED", learner: undefined, capabilities: {} })]));
    expect(html.match(/data-testid="tutor-home-row"/g)).toHaveLength(2);
    expect(html).toContain("Sara");
    expect(html).toContain(en.home.ageBand.FROM_6_TO_9);
    expect(html).toContain("Grade 4");
    expect(html).toContain('data-testid="tutor-home-row-zone"');
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    expect(html).toContain('href="/tutor/home-requests/' + REQUEST + '"');
    // A request that ended shows no learner at all.
    expect(html).toContain(en.home.tutorList.withheld);
    expect(html).not.toContain(WORDS_CANARY);
    expect(html).toContain(esc(en.home.payment.note));
    expect(html).not.toMatch(/KES|priceMinor/);
    noKeys(html);
  });

  it("speaks to the tutor as the tutor: the family asked, the tutor never did (walk finding)", () => {
    const html = render(<TutorRequestsTab />, seedList([tutorRequest()]));
    expect(html).not.toContain("You asked for");
    expect(html).toContain(esc(en.home.list.firstTutor.preferred.replace("{when}", "")).trim().split(":")[0]);
    const detailHtml = render(<TutorRequestDetail requestId={REQUEST} now={NOW} />, (client) => client.setQueryData(hk.tutorOne(REQUEST), tutorRequest()));
    expect(detailHtml).not.toContain("Times you asked for");
    expect(detailHtml).toContain(esc(en.home.tutor.timesKind.preferred));
  });

  it("says when there is nothing", () => {
    expect(render(<TutorRequestsTab />, seedList([]))).toContain(esc(en.home.tutorList.empty));
  });

  const detail = (request: TutorRequest, extra?: (client: QueryClient) => void) =>
    render(<TutorRequestDetail requestId={REQUEST} now={NOW} />, (client) => {
      client.setQueryData(hk.tutorOne(REQUEST), request);
      extra?.(client);
    });

  it("a new request: the learner, the area, the words, the times, accept (all ticked), decline and propose; no price", () => {
    const html = detail(tutorRequest({ areaName: "Kilimani" }));
    expect(html).toContain('data-testid="tutor-home-learner"');
    // the area is named by the API, not guessed from the tutor's places
    expect(html).toContain("Kilimani");
    expect(html).not.toContain(esc(en.home.tutor.areaInside));
    expect(detail(tutorRequest())).toContain(esc(en.home.tutor.areaInside));
    expect(html).toContain("Sara");
    expect(html).toContain(en.home.ageBand.FROM_6_TO_9);
    expect(html).toContain("Grade 4");
    expect(html).toContain(WORDS_CANARY);
    expect(html).toContain('data-testid="tutor-home-accept"');
    expect(html).toContain('data-testid="tutor-home-accept-times"');
    expect(html).toMatch(/type="checkbox"[^>]*checked/);
    expect(html).toContain('data-testid="tutor-home-decline"');
    expect(html).toContain('data-testid="tutor-home-propose"');
    expect(html).toContain('data-testid="tutor-home-answer-by"');
    expect(html).not.toContain('data-testid="tutor-home-complete"');
    expect(html).not.toContain('data-testid="address-reveal"');
    expect(html).toContain(esc(en.home.payment.note));
    expect(html).not.toMatch(/KES|priceMinor/);
    // The family is never named: the page knows nobody to name.
    expect(html).not.toMatch(/requestedBy|Asked by/);
    noKeys(html);
  });

  it("accepted: complete and cancel from the capabilities, and the address only on demand once it was shared", () => {
    const waiting = detail(tutorRequest({ status: "ACCEPTED", agreedTimes: [T1], addressShared: false, capabilities: { canComplete: true, canCancel: true, canReadAddress: false } }));
    expect(waiting).toContain('data-testid="tutor-home-complete"');
    expect(waiting).toContain('data-testid="tutor-home-cancel"');
    expect(waiting).toContain('data-testid="tutor-home-no-address"');
    expect(waiting).not.toContain('data-testid="tutor-home-accept"');
    const shared = detail(tutorRequest({ status: "ACCEPTED", agreedTimes: [T1], addressShared: true, readableUntil: "2026-12-12T10:00:00.000Z", capabilities: { canComplete: true, canCancel: true, canReadAddress: true } }));
    expect(shared).toContain('data-testid="address-reveal"');
    expect(shared).toContain('data-shown="no"');
    expect(shared).not.toContain('data-testid="tutor-home-no-address"');
    expect(shared).not.toContain("Asked by");
  });

  it("proposed: waits for the family; ended: no learner and no words", () => {
    expect(detail(tutorRequest({ status: "PROPOSED", proposedTimes: [T2], capabilities: { canCancel: true } }))).toContain('data-testid="tutor-home-proposed"');
    const ended = detail(tutorRequest({ status: "CANCELLED", learner: undefined, requirements: undefined, closedBy: "FAMILY", reasonCode: "CHANGED_MIND", capabilities: {} }));
    expect(ended).toContain('data-testid="tutor-home-learner-withheld"');
    expect(ended).toContain(esc(en.home.closed.byFamilyForTutor));
    expect(ended).toContain(esc(en.home.reasons.CHANGED_MIND));
    expect(ended).not.toContain(WORDS_CANARY);
  });

  it("is 'nothing here' for a 404", () => {
    const html = render(<TutorRequestDetail requestId={REQUEST} now={NOW} />, (client) => fail(client, hk.tutorOne(REQUEST), problem(404, "tutoring.home_request_not_found", "Not found.")));
    expect(html).toContain('data-testid="nothing-here"');
  });
});

describe("what the address key's absence looks like", () => {
  it("is one sentence, whatever the API's detail", async () => {
    const { homeProblemOf } = await import("@/lib/home/rules");
    expect(homeProblemOf(problem(503, "tutoring.encryption_unavailable", "internal detail"))).toBe("keyMissing");
    expect(en.home.problem.keyMissing).toMatch(/can't be shared yet/);
    expect(en.home.problem.notAvailable).toMatch(/isn't available/);
  });
});

describe("the services answer the tutor hub reads", () => {
  it("keeps its key for the hub and the services tab alike", () => {
    expect(tgk.services).toEqual(["tutors", "me", "services"]);
  });
});
