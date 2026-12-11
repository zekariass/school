import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { lk } from "@/lib/lessons/queries";
import { parseBookingLink } from "@/lib/lessons/rules";
import type { Booking, FamilyNotice, JoinTicket, Lesson, Wallet, WalletEntry } from "@/lib/lessons/types";
import { metaQuery } from "@/lib/meta-query";
import { dk } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities, DirectoryProfile } from "@/lib/tutor-directory/types";
import { tgk } from "@/lib/tutoring/queries";
import type { Learner } from "@/lib/tutoring/types";
import { ClassroomView, Stage } from "./classroom-view";
import { ConfirmView } from "./confirm-view";
import { JoinControls } from "./lesson-actions";
import { LessonDetail } from "./lesson-detail";
import { MyLessonsView } from "./my-lessons-view";
import { PayPanel } from "./pay-panel";
import { TutorLessonsTab } from "./tutor-lessons-tab";
import { TutorWalletTab } from "./tutor-wallet-tab";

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
  usePathname: () => "/tutoring/lessons",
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
const BOOKING = "7c3f2e74-3333-4444-8555-666677778888";
const LEARNER = "8d40f385-4444-4555-8666-777788889999";
const NOW = Date.parse("2026-12-10T10:00:00.000Z");
const START = "2026-12-12T09:00:00.000Z";
const END = "2026-12-12T10:00:00.000Z";
// 09:00 UTC is 12:00 (noon) in Nairobi (GMT+3): the person's zone, not the machine's.
const LINK = parseBookingLink({ tutorId: TUTOR, serviceId: SERVICE, start: START, minutes: "60" })!;

const caps = (over: Partial<DirectoryCapabilities> = {}): DirectoryCapabilities => ({ enabled: true, mayUse: true, countryCode: "KE", maxPageSize: 20, lessonDurations: [30, 60], ordering: { factors: ["RELEVANCE"], paidPlacement: false }, ...over });

const profile = (service: Record<string, unknown> = {}): DirectoryProfile =>
  ({
    tutorId: TUTOR,
    displayName: "Amina W.",
    verified: true,
    services: [
      {
        id: SERVICE,
        teachingType: "INDIVIDUAL",
        deliveryMode: "ONLINE",
        mediaFormat: "VIDEO",
        subjects: ["Maths"],
        prices: [
          { durationMinutes: 60, priceMinor: 250000, currencyCode: "KES" },
          { durationMinutes: 30, priceMinor: 140000, currencyCode: "KES" },
        ],
        canBook: true,
        ...service,
      },
    ],
  }) as DirectoryProfile;

const learner = (over: Partial<Learner> = {}): Learner => ({ id: LEARNER, kind: "OWN", firstName: "Sara", ageYears: 9, minor: true, gradeLabel: "Grade 4", ...over });

const booking = (over: Partial<Booking> = {}): Booking => ({
  id: BOOKING,
  status: "CONFIRMED",
  tutor: { id: TUTOR, displayName: "Amina W." },
  learner: { id: LEARNER, firstName: "Sara" },
  startsAt: START,
  endsAt: END,
  durationMinutes: 60,
  priceMinor: 250000,
  currencyCode: "KES",
  mediaFormat: "VIDEO",
  timeZone: "Africa/Nairobi",
  capabilities: { canCancel: true, canJoin: false, canObserve: true, canPay: false, canDispute: false, cancelFreeUntil: "2026-12-11T09:00:00.000Z", joinOpensAt: "2026-12-12T08:50:00.000Z" },
  ...over,
});

function render(node: React.ReactNode, seed?: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(metaQuery.queryKey, {
    apiVersion: "v1",
    buildVersion: "t",
    defaultCountry: "KE",
    serverTime: "2026-12-10T00:00:00Z",
    service: "api",
    supportedLocales: ["en"],
    countries: [{ code: "KE", name: "Kenya", phoneCountryCode: "+254", defaultTimezone: "Africa/Nairobi", defaultLanguageCode: "sw", defaultCalendarCode: "GREGORIAN", currencyCode: "KES", languageCodes: ["sw"], calendarCodes: ["GREGORIAN"] }],
  });
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const infinite = <T,>(items: T[]) => ({ pages: [{ items }], pageParams: [undefined] });
const problem = (status: number, code: string, detail: string) => new ApiRequestError(status, { type: "about:blank", title: code, detail, status, code } as never);
const nextDisabled = (html: string) => /<button[^>]*disabled=""[^>]*data-testid="confirm-next"/.test(html);

describe("the confirm page", () => {
  const seed = (learners: Learner[], service: Record<string, unknown> = {}) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.setQueryData(dk.profile(TUTOR), profile(service));
    client.setQueryData(tgk.learners, { items: learners });
  };

  it("shows the lesson: tutor, kind, day and time in the person's zone with the zone named, length and price", () => {
    const html = render(<ConfirmView link={LINK} now={NOW} />, seed([learner(), learner({ id: "l2", firstName: "Ben" })]));
    expect(html).toContain("Amina W.");
    expect(html).toContain('data-kind="ONLINE_VIDEO"');
    expect(html).toContain("12:00 PM to 01:00 PM");
    expect(html).toContain("December 12, 2026");
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    expect(html).toContain(esc(en.lessons.confirm.minutes.replace("{minutes}", "60")));
    expect(html).toContain("2,500.00");
    expect(html).toContain('href="/tutor-directory/' + TUTOR + '"');
    expect(html).toContain(en.lessons.confirm.change);
  });

  it("offers the child picker with Add a child, and no child is chosen for the person when there are several", () => {
    const html = render(<ConfirmView link={LINK} now={NOW} />, seed([learner(), learner({ id: "l2", firstName: "Ben", kind: "SELF", minor: false, ageYears: 40 })]));
    expect(html.match(/data-testid="learner-choice"/g)).toHaveLength(2);
    expect(html).toContain("Sara");
    expect(html).toContain(`Ben (${en.lessons.confirm.you})`);
    expect(html).toContain('data-testid="confirm-add-child"');
    expect(html).not.toMatch(/type="radio"[^>]*checked/);
    expect(nextDisabled(html)).toBe(true);
  });

  it("asks to add a child when there is none, and cannot go on", () => {
    const html = render(<ConfirmView link={LINK} now={NOW} />, seed([]));
    expect(html).toContain('data-testid="confirm-no-learners"');
    expect(html).toContain(esc(en.lessons.confirm.noLearners));
    expect(nextDisabled(html)).toBe(true);
  });

  it("chooses the only child and says what being under 18 means for the booking", () => {
    const html = render(<ConfirmView link={LINK} now={NOW} />, seed([learner()]));
    expect(html).toMatch(/type="radio"[^>]*checked/);
    expect(html).toContain('data-testid="confirm-minor"');
    expect(html).toContain("Sara is under 18");
    expect(nextDisabled(html)).toBe(false);
    const adult = render(<ConfirmView link={LINK} now={NOW} />, seed([learner({ kind: "SELF", minor: false, ageYears: 40, firstName: "Mia" })]));
    expect(adult).not.toContain('data-testid="confirm-minor"');
  });

  it("shows the family notice when the hold asked for it, holds back Next and keeps the child chosen", () => {
    const notice: FamilyNotice = { versionId: "9e51a496-5555-4666-8777-88889999aaaa", versionLabel: "2026-12", title: "Online lessons and your privacy", content: "Audio and video pass through a provider.", accepted: false };
    const html = render(<ConfirmView link={LINK} now={NOW} initial={{ noticeNeeded: true, problem: "notice" }} />, (client) => {
      seed([learner()])(client);
      client.setQueryData(lk.notice, notice);
    });
    expect(html).toContain('data-testid="family-notice"');
    expect(html).toContain("Online lessons and your privacy");
    expect(html).toContain("Audio and video pass through a provider.");
    expect(html).toContain('data-testid="notice-accept"');
    expect(nextDisabled(html)).toBe(true);
    expect(html).toMatch(/type="radio"[^>]*checked/);
  });

  it("shows a taken time in the API's words and leads back to the times", () => {
    const html = render(<ConfirmView link={LINK} now={NOW} initial={{ problem: "slotTaken", holdError: problem(409, "tutoring.slot_taken", "That time was just booked by someone else.") }} />, seed([learner()]));
    expect(html).toContain('data-testid="confirm-problem-slotTaken"');
    expect(html).toContain("That time was just booked by someone else.");
    expect(html).toContain(en.lessons.confirm.slotTakenAction);
    expect(html).toContain('href="/tutor-directory/' + TUTOR + '"');
  });

  it("shows another refusal in the API's words, with the wait on a 429", () => {
    const limited = new ApiRequestError(429, { type: "about:blank", title: "x", detail: "Too many attempts.", status: 429, code: "tutoring.rate_limited" } as never, 42);
    const html = render(<ConfirmView link={LINK} now={NOW} initial={{ problem: "rateLimited", holdError: limited }} />, seed([learner()]));
    expect(html).toContain("Too many attempts.");
    expect(html).toContain(esc(en.console.retryAfter.replace("{seconds}", "42")));
  });

  it("blocks a time that has passed, a service that cannot be booked and a service that is gone", () => {
    expect(render(<ConfirmView link={LINK} now={Date.parse("2026-12-12T09:00:01.000Z")} />, seed([learner()]))).toContain('data-testid="confirm-blocked-passed"');
    const off = render(<ConfirmView link={LINK} now={NOW} />, seed([learner()], { canBook: false, bookingUnavailableReason: "PAYMENTS_OFF" }));
    expect(off).toContain('data-testid="confirm-blocked-cannotBook"');
    expect(off).toContain(esc(en.tutoring.panel.unavailable.PAYMENTS_OFF));
    expect(nextDisabled(off)).toBe(true);
    const gone = render(<ConfirmView link={{ ...LINK, serviceId: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa" }} now={NOW} />, seed([learner()]));
    expect(gone).toContain('data-testid="confirm-blocked-serviceGone"');
  });

  it("draws nothing for an address that is not a booking, and nothing for somebody the API does not let in", () => {
    expect(render(<ConfirmView link={null} />, seed([learner()]))).toContain('data-testid="nothing-here"');
    const closed = render(<ConfirmView link={LINK} now={NOW} />, (client) => {
      seed([learner()])(client);
      client.setQueryData(dk.capabilities, caps({ mayUse: false }));
    });
    expect(closed).not.toContain("lesson-confirm");
    expect(closed).not.toContain("tutoring-tabs");
  });

  it("keeps a child's name out of the address and the page title (the link holds ids, an instant and a length)", () => {
    const html = render(<ConfirmView link={LINK} now={NOW} />, seed([learner()]));
    for (const match of html.matchAll(/href="([^"]*)"/g)) expect(match[1]).not.toContain("Sara");
  });
});

describe("the pay step", () => {
  const held = (over: Partial<Booking> = {}) => booking({ status: "HELD", holdExpiresAt: "2026-12-10T10:15:00.000Z", capabilities: { canPay: true, canCancel: false, canJoin: false }, ...over });

  it("counts the hold down from holdExpiresAt and offers Pay with the amount", () => {
    const html = render(<PayPanel booking={held()} now={Date.parse("2026-12-10T10:03:00.000Z")} />);
    expect(html).toContain('data-testid="hold-countdown"');
    expect(html).toContain(">12:00<");
    expect(html).toContain('role="timer"');
    expect(html).toContain('data-testid="pay-now"');
    expect(html).toContain("2,500.00");
    expect(html).not.toContain("hold-last-minute");
  });

  it("warns in the last minute", () => {
    const html = render(<PayPanel booking={held()} now={Date.parse("2026-12-10T10:14:30.000Z")} />);
    expect(html).toContain('data-testid="hold-last-minute"');
    expect(html).toContain(">0:30<");
  });

  it("explains a hold that ran out and offers to start again, with no way to pay", () => {
    const late = render(<PayPanel booking={held()} now={Date.parse("2026-12-10T10:15:01.000Z")} />);
    expect(late).toContain('data-testid="hold-expired"');
    expect(late).toContain(esc(en.lessons.pay.expiredBody));
    expect(late).toContain('href="/tutor-directory/' + TUTOR + '"');
    expect(late).not.toContain('data-testid="pay-now"');
    const api = render(<PayPanel booking={booking({ status: "EXPIRED" })} now={NOW} />);
    expect(api).toContain('data-testid="hold-expired"');
  });

  it("draws nothing for a lesson that is already paid", () => {
    expect(render(<PayPanel booking={booking()} now={NOW} />)).toBe("");
  });
});

describe("a lesson's page", () => {
  const seed = (b: Booking) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.setQueryData(lk.booking(BOOKING), b);
  };

  it("shows a booked lesson: summary in the person's zone, not recorded, Join not yet on, Cancel", () => {
    const html = render(<LessonDetail bookingId={BOOKING} now={NOW} />, seed(booking()));
    expect(html).toContain('data-testid="lesson-booked"');
    expect(html).toContain("Lesson with Amina W.");
    expect(html).toContain("12:00 PM to 01:00 PM");
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    expect(html).toContain('data-testid="not-recorded"');
    expect(html).toContain('data-state="later"');
    expect(html).toContain('data-testid="join-later"');
    expect(html).toContain('data-testid="cancel-lesson"');
    expect(html).not.toContain('data-testid="pay-panel"');
  });

  it("turns Join on from ten minutes before and links the classroom by the booking's id only", () => {
    const html = render(<LessonDetail bookingId={BOOKING} now={Date.parse("2026-12-12T08:50:00.000Z")} />, seed(booking()));
    expect(html).toContain('data-state="open"');
    // Plain anchors with the language, not client-side links: the classroom's CSP and Permissions-Policy belong to its own document.
    expect(html).toMatch(new RegExp(`<a [^>]*href="/en/tutoring/classroom/${BOOKING}"`));
    expect(html).toMatch(new RegExp(`<a [^>]*href="/en/tutoring/classroom/${BOOKING}\\?watch=1"`));
    expect(html).not.toContain('data-testid="join-later"');
  });

  it("offers a dispute only while the API says the window is open", () => {
    const done = booking({ status: "COMPLETED", capabilities: { canDispute: true, disputeUntil: "2026-12-14T09:00:00.000Z" } });
    expect(render(<LessonDetail bookingId={BOOKING} now={NOW} />, seed(done))).toContain('data-testid="dispute-lesson"');
    expect(render(<LessonDetail bookingId={BOOKING} now={NOW} />, seed(booking({ status: "COMPLETED", capabilities: { canDispute: false } })))).not.toContain('data-testid="dispute-lesson"');
  });

  it("shows who cancelled and why, and how far the refund is", () => {
    const cancelled = booking({ status: "CANCELLED", cancellation: { byRole: "TUTOR", reasonCode: "TUTOR_UNAVAILABLE", at: "2026-12-11T08:00:00.000Z" }, refund: { id: "r", status: "REQUESTED", amountMinor: 250000, currencyCode: "KES" }, capabilities: {} });
    const html = render(<LessonDetail bookingId={BOOKING} now={NOW} />, seed(cancelled));
    expect(html).toContain(en.lessons.cancelledBy.TUTOR);
    expect(html).toContain(en.lessons.reasons.cancel.TUTOR_UNAVAILABLE);
    expect(html).toContain('data-refund="REQUESTED"');
    expect(html).toContain("2,500.00");
    const returned = render(<LessonDetail bookingId={BOOKING} now={NOW} />, seed({ ...cancelled, status: "REFUNDED", refund: { id: "r", status: "RECORDED", amountMinor: 250000, currencyCode: "KES", recordedAt: "2026-12-11T12:00:00.000Z" } }));
    expect(returned).toContain('data-refund="RECORDED"');
    expect(returned).toContain("was returned to you");
    expect(returned).not.toContain('data-testid="join-controls"');
  });

  it("shows a dispute under review without a way to dispute again", () => {
    const html = render(<LessonDetail bookingId={BOOKING} now={NOW} />, seed(booking({ status: "DISPUTED", dispute: { status: "OPEN", reasonCode: "TUTOR_ABSENT" }, capabilities: {} })));
    expect(html).toContain('data-testid="lesson-dispute"');
    expect(html).toContain(en.lessons.dispute.open);
    expect(html).not.toContain('data-testid="dispute-lesson"');
  });

  it("leaves a learner's age out of what the family reads here, and offers the receipt link of a paid lesson (M46b)", () => {
    const html = render(<LessonDetail bookingId={BOOKING} now={NOW} />, seed(booking()));
    expect(html).toContain('data-testid="lesson-receipt-link"');
    expect(html).not.toMatch(/ageYears|\b9 years\b/);
  });
});

describe("my lessons", () => {
  const seed = (items: Booking[], learners: Learner[] = [learner()]) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.setQueryData(tgk.learners, { items: learners });
    client.setQueryData(lk.list("UPCOMING", undefined), infinite(items));
  };

  it("lists the upcoming lessons with the tutor, the child, the time in the person's zone and a status chip", () => {
    const html = render(<MyLessonsView now={NOW} />, seed([booking(), booking({ id: "b2", status: "HELD", holdExpiresAt: "2026-12-10T10:15:00.000Z" })]));
    expect(html.match(/data-testid="lesson-row"/g)).toHaveLength(2);
    expect(html).toContain("With Amina W.");
    expect(html).toContain("for Sara");
    expect(html).toContain("12:00 PM to 01:00 PM");
    expect(html).toContain(en.lessons.status.CONFIRMED);
    expect(html).toContain(en.lessons.status.HELD);
    expect(html).toContain(`href="/tutoring/lessons/${BOOKING}"`);
    expect(html).toContain('data-testid="tutoring-tabs"');
  });

  it("puts Join on a paid lesson only", () => {
    const html = render(<MyLessonsView now={Date.parse("2026-12-12T08:55:00.000Z")} />, seed([booking(), booking({ id: "b2", status: "HELD" })]));
    expect(html.match(/data-testid="join-now"/g)).toHaveLength(1);
  });

  it("says what to do when there is nothing yet, and filters per child only when there are several", () => {
    const empty = render(<MyLessonsView now={NOW} />, seed([]));
    expect(empty).toContain(esc(en.lessons.list.emptyUpcoming));
    expect(empty).toContain('href="/tutor-directory"');
    expect(empty).not.toContain("lessons-learner");
    const two = render(<MyLessonsView now={NOW} />, seed([], [learner(), learner({ id: "l2", firstName: "Ben" })]));
    expect(two).toContain('data-testid="lessons-learner"');
    expect(two).toContain("Ben");
  });

  it("draws nothing, not even the tabs, for somebody the API does not let in", () => {
    const html = render(<MyLessonsView now={NOW} />, (client) => {
      seed([booking()])(client);
      client.setQueryData(dk.capabilities, caps({ enabled: false }));
    });
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain("Amina W.");
  });
});

describe("join controls", () => {
  const lesson = { id: BOOKING, status: "CONFIRMED" as const, endsAt: END, capabilities: { canJoin: false, canObserve: true, joinOpensAt: "2026-12-12T08:50:00.000Z" } };

  it("is disabled with the opening time before it opens, on during the lesson and gone after it", () => {
    const before = render(<JoinControls lesson={lesson} role="family" now={Date.parse("2026-12-12T08:00:00.000Z")} />);
    expect(before).toContain('data-testid="join-later"');
    expect(before).toContain("Joining opens at");
    expect(before).toContain("11:50 AM");
    expect(render(<JoinControls lesson={lesson} role="family" now={Date.parse("2026-12-12T09:10:00.000Z")} />)).toContain('data-testid="join-now"');
    expect(render(<JoinControls lesson={lesson} role="family" now={Date.parse("2026-12-12T10:01:00.000Z")} />)).toBe("");
  });

  it("offers Watch to the family only, and Start to the tutor", () => {
    const open = Date.parse("2026-12-12T09:00:00.000Z");
    expect(render(<JoinControls lesson={lesson} role="family" now={open} />)).toContain('data-testid="watch-now"');
    const tutor = render(<JoinControls lesson={lesson} role="tutor" now={open} />);
    expect(tutor).not.toContain("watch-now");
    expect(tutor).toContain(en.lessons.join.hostNow);
  });
});

describe("the classroom", () => {
  const ticket: JoinTicket = { provider: "SIMULATED", role: "LEARNER", roomRef: "room-1", token: "SECRET-SEAT-TOKEN-123", expiresAt: "2026-12-12T10:15:00.000Z" };

  it("explains before joining that the lesson is not recorded, and asks for the seat only when the person presses Join", () => {
    const html = render(<ClassroomView bookingId={BOOKING} watch={false} />);
    expect(html).toContain('data-testid="not-recorded"');
    expect(html).toContain(esc(en.lessons.classroom.notRecorded));
    expect(html).toContain('data-testid="classroom-join"');
    expect(html).not.toContain("classroom-stage");
  });

  it("goes back with a whole document load: to My lessons for a family, to the tutor's lessons tab for a tutor", () => {
    const family = render(<ClassroomView bookingId={BOOKING} watch={false} />);
    expect(family).toMatch(/<a [^>]*href="\/en\/tutoring\/lessons"/);
    expect(family).toContain(en.lessons.classroom.back);
    const tutor = render(<ClassroomView bookingId={BOOKING} watch={false} host />);
    expect(tutor).toMatch(/<a [^>]*href="\/en\/tutor\/lessons"/);
    expect(tutor).toContain(en.lessons.classroom.backTutor);
  });

  it("is entered by the tutor with a plain link that says where Back goes", () => {
    const html = render(<JoinControls lesson={{ id: BOOKING, status: "CONFIRMED", endsAt: END, capabilities: { canJoin: true } }} role="tutor" now={NOW} />);
    expect(html).toMatch(new RegExp(`<a [^>]*href="/en/tutoring/classroom/${BOOKING}\\?host=1"`));
  });

  it("says Watch when the person came to watch", () => {
    expect(render(<ClassroomView bookingId={BOOKING} watch />)).toContain(en.lessons.classroom.watch);
  });

  it("shows a placeholder room that says it is simulated, with Leave and Report, and never the token", () => {
    const html = render(<Stage ticket={ticket} bookingId={BOOKING} onLeave={() => undefined} />, (client) => client.setQueryData(lk.booking(BOOKING), booking()));
    expect(html).toContain('data-testid="simulated-room"');
    expect(html).toContain(en.lessons.classroom.simulatedTitle);
    expect(html).toContain('data-testid="classroom-leave"');
    expect(html).toContain('data-testid="classroom-report"');
    expect(html).not.toContain("SECRET-SEAT-TOKEN-123");
    expect(html).toContain("01:15 PM");
  });

  it("gives the tutor's seat no report button", () => {
    const html = render(<Stage ticket={{ ...ticket, role: "HOST" }} bookingId={BOOKING} onLeave={() => undefined} />);
    expect(html).toContain('data-role="HOST"');
    expect(html).not.toContain("classroom-report");
  });
});

describe("the tutor's lessons", () => {
  const lesson = (over: Partial<Lesson> = {}): Lesson => ({
    id: BOOKING,
    status: "CONFIRMED",
    startsAt: START,
    endsAt: END,
    durationMinutes: 60,
    mediaFormat: "VIDEO",
    timeZone: "Africa/Nairobi",
    learner: { firstName: "Sara", ageBand: "AGE_6_TO_9", gradeLabel: "Grade 4" },
    capabilities: { canCancel: true, canJoin: false, joinOpensAt: "2026-12-12T08:50:00.000Z" },
    ...over,
  });
  const seed = (items: Lesson[]) => (client: QueryClient) => client.setQueryData(lk.tutorList("UPCOMING"), infinite(items));

  it("shows a learner as first name, age band and grade, and nothing else", () => {
    const html = render(<TutorLessonsTab now={NOW} />, seed([lesson()]));
    expect(html).toContain("Sara");
    expect(html).toContain(en.lessons.ageBand.AGE_6_TO_9);
    expect(html).toContain("Grade 4");
    expect(html).toContain("12:00 PM to 01:00 PM");
    expect(html).not.toMatch(/birth|surname|phone|address/i);
  });

  it("lets the tutor join as the host and cancel a paid lesson", () => {
    const html = render(<TutorLessonsTab now={Date.parse("2026-12-12T08:55:00.000Z")} />, seed([lesson()]));
    expect(html).toContain(en.lessons.join.hostNow);
    expect(html).toContain('data-testid="cancel-lesson"');
    expect(html).not.toContain("watch-now");
  });

  it("offers nothing on a lesson that is over, and says when there are none", () => {
    expect(render(<TutorLessonsTab now={NOW} />, seed([lesson({ status: "COMPLETED", capabilities: {} })]))).not.toContain('data-testid="cancel-lesson"');
    expect(render(<TutorLessonsTab now={NOW} />, seed([]))).toContain(esc(en.lessons.tutor.emptyUpcoming));
  });
});

describe("the tutor's wallet", () => {
  const wallet: Wallet = { balances: [{ currencyCode: "KES", pendingMinor: 212500, availableMinor: 500000, commissionTotalMinor: 37500, payoutsTotalMinor: 0 }] };
  const entries: WalletEntry[] = [
    { id: "e1", entryType: "EARNING_PENDING", amountMinor: 212500, currencyCode: "KES", createdAt: "2026-12-11T08:00:00.000Z" },
    { id: "e2", entryType: "REVERSAL", amountMinor: 100000, currencyCode: "KES", createdAt: "2026-12-11T09:00:00.000Z" },
    { id: "e3", entryType: "COMMISSION", amountMinor: 37500, currencyCode: "KES", createdAt: "2026-12-11T09:00:00.000Z" },
  ];

  it("shows the balances per currency, the history with signs, and says payouts come later", () => {
    const html = render(<TutorWalletTab />, (client) => {
      client.setQueryData(lk.wallet, wallet);
      client.setQueryData(lk.walletEntries, infinite(entries));
    });
    expect(html).toContain('data-currency="KES"');
    for (const key of ["pending", "available", "commission", "payouts"]) expect(html).toContain(`data-testid="wallet-${key}"`);
    expect(html).toContain("2,125.00");
    expect(html).toContain("5,000.00");
    expect(html).toContain('data-testid="payouts-later"');
    expect(html).toContain(esc(en.lessons.wallet.payoutsLater));
    expect(html).toContain("+");
    expect(html).toMatch(/-<!-- -->|-KES|-\s?KES|>-/);
    expect(html.match(/data-testid="wallet-entry"/g)).toHaveLength(3);
    expect(html).not.toMatch(/<button|request payout/i);
  });

  it("says nothing has been earned when there is nothing", () => {
    const html = render(<TutorWalletTab />, (client) => {
      client.setQueryData(lk.wallet, { balances: [] });
      client.setQueryData(lk.walletEntries, infinite([]));
    });
    expect(html).toContain(esc(en.lessons.wallet.empty));
    expect(html).toContain(esc(en.lessons.wallet.historyEmpty));
  });
});
