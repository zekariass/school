import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { lk } from "@/lib/lessons/queries";
import { canWatch, hasReceipt, isReportableLesson, parseBookingLink, receiptHref, referenceOf, windowNeedsRefresh } from "@/lib/lessons/rules";
import type { Booking, Lesson, Receipt } from "@/lib/lessons/types";
import { metaQuery } from "@/lib/meta-query";
import { dk } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities, DirectoryProfile } from "@/lib/tutor-directory/types";
import { tgk } from "@/lib/tutoring/queries";
import type { Learner } from "@/lib/tutoring/types";
import { BookingRow } from "../console/lessons-bookings-view";
import { ConfirmView } from "./confirm-view";
import { JoinControls } from "./lesson-actions";
import { LessonBody } from "./lesson-detail";
import { LessonRow } from "./my-lessons-view";
import { ReceiptBody, ReceiptView } from "./receipt-view";
import { TutorLessonRow } from "./tutor-lessons-tab";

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
vi.mock("@/components/school/form-dialog", () => ({
  FormDialog: ({ title, children }: { title: string; children: React.ReactNode }) => (
    <form aria-label={title} data-testid="dialog">
      {children}
    </form>
  ),
}));

const en = messages.en;
const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const SERVICE = "6b2e1d63-2222-4333-8444-555566667777";
const BOOKING = "7c3f2e74-3333-4444-8555-666677778888";
const LEARNER = "8d40f385-4444-4555-8666-777788889999";
const NOW = Date.parse("2026-12-12T09:00:00.000Z");
const START = "2026-12-12T09:00:00.000Z";
const END = "2026-12-12T10:00:00.000Z";
const REFERENCE = "LSN-7K2M-9QXA";

const booking = (over: Partial<Booking> = {}): Booking => ({
  id: BOOKING,
  reference: REFERENCE,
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
  capabilities: { canCancel: true, canJoin: true, canObserve: true, canPay: false, canDispute: false, cancelFreeUntil: "2026-12-11T09:00:00.000Z", joinOpensAt: "2026-12-12T08:50:00.000Z" },
  ...over,
});

const receipt = (over: Partial<Receipt> = {}): Receipt => ({
  bookingId: BOOKING,
  bookingReference: REFERENCE,
  number: "RCT-LSN-0042",
  bookingStatus: "COMPLETED",
  tutor: { id: TUTOR, displayName: "Amina W." },
  startsAt: START,
  endsAt: END,
  timeZone: "Africa/Nairobi",
  durationMinutes: 60,
  mediaFormat: "VIDEO",
  amountMinor: 250000,
  currencyCode: "KES",
  paidAt: "2026-12-10T08:00:00.000Z",
  providerCode: "TELEBIRR",
  providerReference: "PRV-123-ABC",
  ...over,
});

const caps = (): DirectoryCapabilities => ({ enabled: true, mayUse: true, countryCode: "KE", maxPageSize: 20, lessonDurations: [30, 60], ordering: { factors: ["RELEVANCE"], paidPlacement: false }, ...({} as object) });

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
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("lesson references and receipts (pure)", () => {
  it("shows a reference only in its own shape", () => {
    expect(referenceOf(REFERENCE)).toBe(REFERENCE);
    expect(referenceOf("lsn-1234-5678")).toBe("");
    expect(referenceOf("LSN-12-5678")).toBe("");
    expect(referenceOf("<script>")).toBe("");
    expect(referenceOf(undefined)).toBe("");
  });

  it("offers a receipt and a report for a paid lesson only, never for a hold", () => {
    for (const status of ["CONFIRMED", "IN_PROGRESS", "COMPLETED", "DISPUTED", "CANCELLED", "REFUNDED"] as const) {
      expect(hasReceipt(status)).toBe(true);
      expect(isReportableLesson(status)).toBe(true);
    }
    for (const status of ["HELD", "EXPIRED", undefined] as const) {
      expect(hasReceipt(status)).toBe(false);
      expect(isReportableLesson(status)).toBe(false);
    }
    expect(receiptHref(BOOKING)).toBe(`/tutoring/lessons/${BOOKING}/receipt`);
  });

  it("watches only when the API says canObserve and the window is open", () => {
    expect(canWatch({ capabilities: { canObserve: true } }, "open")).toBe(true);
    expect(canWatch({ capabilities: { canObserve: false } }, "open")).toBe(false);
    expect(canWatch({ capabilities: {} }, "open")).toBe(false);
    expect(canWatch({ capabilities: { canObserve: true } }, "later")).toBe(false);
  });

  it("reads the booking again as the join window opens while the answer still says not yet", () => {
    const lesson = { status: "CONFIRMED" as const, endsAt: END, capabilities: { canJoin: false, joinOpensAt: "2026-12-12T08:50:00.000Z" } };
    expect(windowNeedsRefresh(lesson, Date.parse("2026-12-12T08:00:00.000Z"))).toBe(false);
    expect(windowNeedsRefresh(lesson, Date.parse("2026-12-12T08:49:30.000Z"))).toBe(true);
    expect(windowNeedsRefresh(lesson, Date.parse("2026-12-12T10:30:00.000Z"))).toBe(false);
    expect(windowNeedsRefresh({ ...lesson, capabilities: { ...lesson.capabilities, canJoin: true } }, NOW)).toBe(false);
    expect(windowNeedsRefresh({ ...lesson, status: "COMPLETED" as never }, NOW)).toBe(false);
  });
});

describe("Watch follows canObserve", () => {
  const lesson = (canObserve: boolean | undefined) => ({ id: BOOKING, status: "CONFIRMED" as const, endsAt: END, capabilities: { canJoin: true, joinOpensAt: "2026-12-12T08:50:00.000Z", ...(canObserve === undefined ? {} : { canObserve }) } });
  it("offers it when the API says so, and not otherwise, while Join stays", () => {
    expect(render(<JoinControls lesson={lesson(true)} role="family" now={NOW} />)).toContain('data-testid="watch-now"');
    for (const value of [false, undefined]) {
      const html = render(<JoinControls lesson={lesson(value)} role="family" now={NOW} />);
      expect(html).not.toContain("watch-now");
      expect(html).toContain('data-testid="join-now"');
    }
  });
});

describe("the family's lesson page", () => {
  const body = (b: Booking) => render(<LessonBody booking={b} now={NOW} />);

  it("shows the reference, a receipt link and the Report button for a paid lesson", () => {
    const html = body(booking());
    expect(html).toContain('data-testid="summary-reference"');
    expect(html).toContain(REFERENCE);
    expect(html).toContain('data-testid="lesson-receipt-link"');
    expect(html).toContain(`href="/tutoring/lessons/${BOOKING}/receipt"`);
    expect(html).toContain('data-testid="report-lesson"');
    expect(html).toContain(en.lessons.report.button);
  });

  it("offers neither a receipt nor a report for a hold, and shows no reference of another shape", () => {
    const html = body(booking({ status: "HELD", reference: "not-a-reference", capabilities: { canPay: true } }));
    expect(html).not.toContain('data-testid="lesson-receipt-link"');
    expect(html).not.toContain('data-testid="report-lesson"');
    expect(html).not.toContain("not-a-reference");
    expect(body(booking({ status: "CANCELLED" }))).toContain('data-testid="report-lesson"');
  });

  it("shows the reference in My lessons too", () => {
    expect(render(<LessonRow booking={booking()} now={NOW} />)).toContain(REFERENCE);
  });
});

describe("the tutor's lessons", () => {
  const lesson = (over: Partial<Lesson> = {}): Lesson => ({ id: BOOKING, reference: REFERENCE, status: "COMPLETED", startsAt: START, endsAt: END, durationMinutes: 60, mediaFormat: "VIDEO", learner: { firstName: "Sara", ageBand: "AGE_6_TO_9", gradeLabel: "Grade 4" } as never, capabilities: {}, ...over });
  it("shows the reference and a Report button, for a lesson that was paid", () => {
    const html = render(<TutorLessonRow lesson={lesson()} now={NOW} />);
    expect(html).toContain('data-testid="tutor-lesson-reference"');
    expect(html).toContain(REFERENCE);
    expect(html).toContain('data-testid="report-lesson"');
    expect(render(<TutorLessonRow lesson={lesson({ status: "HELD" })} now={NOW} />)).not.toContain('data-testid="report-lesson"');
  });
});

describe("the receipt", () => {
  it("shows the reference, number, tutor, time in the person's zone, amount, provider and the lesson's state, and prints", () => {
    const html = render(<ReceiptBody receipt={receipt()} />);
    expect(html).toContain('data-testid="receipt-reference"');
    expect(html).toContain(REFERENCE);
    expect(html).toContain("RCT-LSN-0042");
    expect(html).toContain("Amina W.");
    expect(html).toContain("12:00 PM to 01:00 PM");
    expect(html).toContain("Africa/Nairobi (GMT+3)");
    expect(html).toContain("2,500.00");
    // a provider this list does not know is a neutral label, never the raw code
    expect(html).toContain("Online payment");
    expect(html).not.toContain("TELEBIRR");
    expect(html).toContain("PRV-123-ABC");
    expect(html).toContain(en.lessons.status.COMPLETED);
    expect(html).toContain('data-testid="receipt-print"');
    expect(html).toContain("print:hidden");
    // The child is never named on a receipt.
    expect(html).not.toContain("Sara");
  });

  it("says what became of a refunded lesson, and names the tutor's zone when it differs", () => {
    const html = render(<ReceiptBody receipt={receipt({ bookingStatus: "REFUNDED", timeZone: "Europe/London", refund: { status: "RECORDED", amountMinor: 250000, currencyCode: "KES" } as never })} />);
    expect(html).toContain("The tutor&#x27;s time zone is");
    expect(html).toContain("A refund of");
    expect(html).toContain(en.lessons.status.REFUNDED);
  });

  const failing = (error: Error) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.getQueryCache().build(client, { queryKey: lk.receipt(BOOKING) }).setState({ status: "error", error, fetchStatus: "idle", errorUpdateCount: 1, errorUpdatedAt: Date.now() } as never);
  };
  const problem = (status: number, code: string) => new ApiRequestError(status, { type: "about:blank", title: code, detail: code, status, code } as never);

  it("is a plain sentence when the lesson has no payment of its own, and 'nothing here' for anybody else's booking", () => {
    const none = render(<ReceiptView bookingId={BOOKING} />, failing(problem(404, "tutoring.receipt_not_found")));
    expect(none).toContain('data-testid="receipt-none"');
    expect(none).toContain(en.lessons.receipt.none);
    const other = render(<ReceiptView bookingId={BOOKING} />, failing(problem(404, "tutoring.booking_not_found")));
    expect(other).toContain('data-testid="nothing-here"');
  });
});

describe("the confirm page names the tutor's zone when it differs", () => {
  const profile = (timeZone: string): DirectoryProfile =>
    ({ tutorId: TUTOR, displayName: "Amina W.", verified: true, timeZone, services: [{ id: SERVICE, teachingType: "INDIVIDUAL", deliveryMode: "ONLINE", mediaFormat: "VIDEO", subjects: ["Maths"], prices: [{ durationMinutes: 60, priceMinor: 250000, currencyCode: "KES" }], canBook: true }] }) as DirectoryProfile;
  const learner: Learner = { id: LEARNER, kind: "OWN", firstName: "Sara", ageYears: 9, minor: true, gradeLabel: "Grade 4" };
  const link = parseBookingLink({ tutorId: TUTOR, serviceId: SERVICE, start: START, minutes: "60" })!;
  const seed = (zone: string) => (client: QueryClient) => {
    client.setQueryData(dk.capabilities, caps());
    client.setQueryData(dk.profile(TUTOR), profile(zone));
    client.setQueryData(tgk.learners, { items: [learner] });
  };

  it("says it for another zone and stays quiet for the person's own", () => {
    expect(render(<ConfirmView link={link} now={NOW} />, seed("Europe/London"))).toContain("The tutor&#x27;s time zone is");
    expect(render(<ConfirmView link={link} now={NOW} />, seed("Africa/Nairobi"))).not.toContain("The tutor&#x27;s time zone is");
  });
});

describe("the console shows the reference", () => {
  it("on the row, beside the beginning of the ids", () => {
    const html = render(<BookingRow booking={{ id: BOOKING, tutorId: TUTOR, reference: REFERENCE, status: "CONFIRMED", startsAt: START, endsAt: END, priceMinor: 250000, currencyCode: "KES" } as never} />);
    expect(html).toContain('data-testid="ops-booking-reference"');
    expect(html).toContain(REFERENCE);
  });
});
