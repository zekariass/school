import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { P } from "@/lib/console/permissions";
import { lk } from "@/lib/lessons/queries";
import { DECISION_REASONS, PLATFORM_CANCEL_REASONS, type PlatformBooking, type PlatformRefund } from "@/lib/lessons/types";
import { ConsoleProvider } from "./console-context";
import { OpsBookingDetail } from "./lessons-booking-detail";
import { RescheduleDialog } from "./lessons-reschedule-dialog";
import { OpsBookingsView } from "./lessons-bookings-view";
import { OpsRefundsView, RecordDialog, RefundRow } from "./lessons-refunds-view";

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
  usePathname: () => "/platform/tutoring/bookings",
  useRouter: () => ({ replace: () => undefined, push: () => undefined }),
}));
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
const BOOKING = "7c3f2e74-3333-4444-8555-666677778888";
const TUTOR = "5a1f0c52-1111-4222-8333-444455556666";
const FAMILY = "9e51a496-5555-4666-8777-88889999aaaa";
const LEARNER = "8d40f385-4444-4555-8666-777788889999";

const booking = (over: Partial<PlatformBooking> = {}): PlatformBooking => ({
  id: BOOKING,
  status: "CONFIRMED",
  tutorId: TUTOR,
  bookedBy: FAMILY,
  learnerId: LEARNER,
  startsAt: "2026-12-12T09:00:00.000Z",
  endsAt: "2026-12-12T10:00:00.000Z",
  timeZone: "Africa/Nairobi",
  priceMinor: 250000,
  currencyCode: "KES",
  countryCode: "KE",
  commissionBps: 1500,
  mediaFormat: "VIDEO",
  ...over,
});

const refund = (over: Partial<PlatformRefund> = {}): PlatformRefund => ({
  id: "c1d2e3f4-aaaa-4bbb-8ccc-ddddeeeeffff",
  bookingId: BOOKING,
  status: "REQUESTED",
  amountMinor: 250000,
  currencyCode: "KES",
  reasonCode: "CANCELLED_BY_FAMILY",
  requestedAt: "2026-12-11T08:00:00.000Z",
  secondPersonRequired: false,
  ...over,
});

function render(node: React.ReactNode, seed: (client: QueryClient) => void = () => undefined, permissions: string[] = [P.tutoringManage, P.tutoringFinance]) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <QueryClientProvider client={client}>
        <ConsoleProvider permissions={permissions} userId="u-1">
          {node}
        </ConsoleProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const infinite = <T,>(items: T[]) => ({ pages: [{ items }], pageParams: [undefined] });

describe("the bookings list", () => {
  const seed = (items: PlatformBooking[]) => (client: QueryClient) => client.setQueryData(lk.opsBookings({}), infinite(items));

  it("lists bookings by state with ids, time in the display zone and money, and no name", () => {
    const html = render(<OpsBookingsView />, seed([booking(), booking({ id: "b2c3d4e5-0000-4000-8000-000000000002", status: "DISPUTED", dispute: { status: "OPEN", reasonCode: "TUTOR_ABSENT" } })]));
    expect(html.match(/data-testid="ops-booking-row"/g)).toHaveLength(2);
    expect(html).toContain("7c3f2e74");
    expect(html).toContain("5a1f0c52");
    expect(html).toContain("12:00 PM to 01:00 PM");
    expect(html).toContain("2,500.00");
    expect(html).toContain(en.lessons.status.DISPUTED);
    expect(html).toContain(en.lessons.ops.row.dispute);
    expect(html).toContain(`href="/platform/tutoring/bookings/${BOOKING}"`);
    // The full ids and every other field stay out of a row.
    expect(html).not.toContain(FAMILY);
    expect(html).not.toContain(LEARNER);
  });

  it("filters by state and by who cancelled", () => {
    const html = render(<OpsBookingsView />, seed([]));
    expect(html).toContain('data-testid="ops-filter-status"');
    expect(html).toContain('data-testid="ops-filter-cancelled"');
    expect(html).toContain(esc(en.lessons.ops.bookings.empty));
    for (const status of ["HELD", "CONFIRMED", "REFUNDED"]) expect(html).toContain(`data-testid="ops-filter-status-${status}"`);
    for (const who of ["FAMILY", "TUTOR", "PLATFORM"]) expect(html).toContain(`data-testid="ops-filter-cancelled-${who}"`);
  });

  it("opens for either tutoring permission and shows nothing to anybody else", () => {
    expect(render(<OpsBookingsView />, seed([booking()]), [P.tutoringManage])).toContain("ops-bookings");
    expect(render(<OpsBookingsView />, seed([booking()]), [P.tutoringFinance])).toContain("ops-bookings");
    const none = render(<OpsBookingsView />, seed([booking()]), [P.billingManage, P.auditRead]);
    expect(none).toContain('data-testid="nothing-here"');
    expect(none).not.toContain("7c3f2e74");
  });
});

describe("one booking", () => {
  const seed = (b: PlatformBooking) => (client: QueryClient) => client.setQueryData(lk.opsBooking(BOOKING), b);

  it("shows the ids, the money, the cancellation, the refund and the family's dispute note as plain text", () => {
    const html = render(
      <OpsBookingDetail bookingId={BOOKING} />,
      seed(
        booking({
          status: "DISPUTED",
          settlement: "PENDING",
          tutorCancellations: 2,
          cancellation: { byRole: "TUTOR", reasonCode: "TUTOR_UNAVAILABLE", at: "2026-12-11T08:00:00.000Z" },
          refund: { id: "r", status: "REQUESTED", amountMinor: 250000, currencyCode: "KES" },
          dispute: { status: "OPEN", reasonCode: "NOT_AS_DESCRIBED", note: "The tutor <b>left</b> early" },
        }),
      ),
    );
    expect(html).toContain(FAMILY);
    expect(html).toContain(LEARNER);
    expect(html).toContain("commission 15 %");
    expect(html).toContain('data-testid="ops-tutor-cancellations"');
    expect(html).toContain('data-testid="ops-dispute-note"');
    // The note is escaped text, never markup.
    expect(html).toContain("The tutor &lt;b&gt;left&lt;/b&gt; early");
    expect(html).toContain(en.lessons.cancelledBy.TUTOR);
    expect(html).toContain('data-testid="ops-refund-line"');
  });

  it("shows the settlement, a dispute's outcome and the decision reason in the catalog's words, never as raw codes", () => {
    const html = render(
      <OpsBookingDetail bookingId={BOOKING} />,
      seed(booking({ status: "REFUNDED", settlement: "TUTOR_ABSENT", dispute: { status: "DECIDED", outcome: "REFUNDED", reasonCode: "TUTOR_ABSENT", decisionReason: "NO_FAULT_FOUND" } })),
    );
    expect(html).toContain("the tutor was absent");
    expect(html).toContain("the lesson was refunded");
    expect(html).toContain(en.lessons.ops.detail.decisionReasons.NO_FAULT_FOUND);
    expect(html).not.toMatch(/TUTOR_ABSENT<|NO_FAULT_FOUND<|: REFUNDED/);
    // A code the app does not know yet reads as "another reason" and never as the code.
    const other = render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking({ status: "REFUNDED", dispute: { status: "DECIDED", outcome: "REFUNDED", decisionReason: "SOMETHING_NEW" } })));
    expect(other).toContain(en.lessons.ops.detail.decisionReasons.OTHER);
    expect(other).not.toContain("SOMETHING_NEW");
  });

  it.each([
    ["CONFIRMED", ["ops-cancel"], ["ops-refund", "ops-decide-completed"]],
    ["IN_PROGRESS", ["ops-cancel"], ["ops-refund", "ops-decide-completed"]],
    ["COMPLETED", ["ops-refund"], ["ops-cancel", "ops-decide-completed"]],
    ["DISPUTED", ["ops-decide-completed", "ops-decide-refunded"], ["ops-cancel", "ops-refund"]],
    ["REFUNDED", [], ["ops-cancel", "ops-refund", "ops-decide-completed", "ops-actions"]],
  ] as const)("offers operations the right actions for %s", (status, shown, hidden) => {
    const html = render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking({ status })));
    for (const id of shown) expect(html, id).toContain(`data-testid="${id}"`);
    for (const id of hidden) expect(html, id).not.toContain(`data-testid="${id}"`);
  });

  it("offers Move only for a confirmed lesson that has not started and was moved fewer than five times, and says how often it was moved", () => {
    const later = { startsAt: "2099-01-05T09:00:00.000Z", endsAt: "2099-01-05T10:00:00.000Z" };
    const moved = render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking({ ...later, rescheduleCount: 2 })));
    expect(moved).toContain('data-testid="ops-move"');
    expect(moved).toContain(en.lessons.ops.detail.moveButton);
    expect(moved).toContain("moved 2 times");
    expect(render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking({ ...later, rescheduleCount: 1 })))).toContain("moved 1 time");
    expect(render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking({ ...later })))).not.toContain('data-testid="ops-moved"');
    // not at the limit, not once it started, not in another state, not for finance alone
    expect(render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking({ ...later, rescheduleCount: 5 })))).not.toContain('data-testid="ops-move"');
    expect(render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking()))).not.toContain('data-testid="ops-move"');
    for (const status of ["IN_PROGRESS", "COMPLETED", "DISPUTED", "CANCELLED", "REFUNDED"] as const) {
      expect(render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking({ ...later, status }))), status).not.toContain('data-testid="ops-move"');
    }
    expect(render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking({ ...later })), [P.tutoringFinance])).not.toContain('data-testid="ops-move"');
  });

  it("gives finance alone no way to act on a booking, only to read it", () => {
    const html = render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking({ status: "CONFIRMED" })), [P.tutoringFinance]);
    expect(html).toContain("ops-booking-detail");
    expect(html).not.toContain("ops-actions");
  });

  it("shows nothing without a tutoring permission", () => {
    expect(render(<OpsBookingDetail bookingId={BOOKING} />, seed(booking()), [P.auditRead])).toContain('data-testid="nothing-here"');
  });
});

describe("the move dialog", () => {
  const dialog = (error: string | null = null) => (
    <RescheduleDialog booking={{ startsAt: "2099-01-05T09:00:00.000Z", endsAt: "2099-01-05T10:30:00.000Z" }} pending={false} error={error} onSubmit={() => undefined} onClose={() => undefined} />
  );

  it("picks the start on the display place's clock, names that zone, shows the lesson's own length and a reason", () => {
    const html = render(dialog());
    expect(html).toContain('type="datetime-local"');
    expect(html).toContain("Picked on the clock of Africa/Nairobi.");
    expect(html).toContain("Length: 90 minutes (it does not change).");
    expect(html).toContain('data-testid="reason-select"');
    // no field for the length, the price or a note: only the start and a reason from the list
    expect(html).not.toContain("<textarea");
    expect(html).not.toContain('type="number"');
  });

  it("shows the API's refusal in its own words", () => {
    const html = render(dialog("That time is not offered for this lesson."));
    expect(html).toContain('role="alert"');
    expect(html).toContain("That time is not offered for this lesson.");
  });
});

describe("the reason dialog", () => {
  const dialog = (error: string | null) => (
    <LessonReasonDialog title="Cancel" confirmLabel="Cancel the lesson" reasonLabel="Reason" codes={PLATFORM_CANCEL_REASONS} codeText={(code) => en.lessons.reasons.cancel[code]} pending={false} error={error} onSubmit={() => undefined} onClose={() => undefined} />
  );

  it("shows the API's refusal in its own words (a lesson of the operator's own, a wrong state)", () => {
    const html = render(dialog("Nobody decides about their own lesson."));
    expect(html).toContain('role="alert"');
    expect(html).toContain("Nobody decides about their own lesson.");
    expect(html).toContain('data-testid="reason-select"');
  });

  it("has a closed list of reasons for each decision, and a decision list for disputes", () => {
    expect(PLATFORM_CANCEL_REASONS).toEqual(["SAFETY", "TUTOR_SUSPENDED", "PLATFORM_ERROR", "TECHNICAL_PROBLEM", "OTHER"]);
    expect(DECISION_REASONS).toContain("NO_FAULT_FOUND");
    for (const code of DECISION_REASONS) expect(code).toMatch(/^[A-Z][A-Z0-9_]{1,39}$/);
    expect(render(dialog(null))).not.toContain('role="alert"');
  });
});

describe("the refund queue", () => {
  const seed = (items: PlatformRefund[], status = "REQUESTED") => (client: QueryClient) => client.setQueryData(lk.opsRefunds(status), infinite(items));

  it("lists refunds with their amount, lesson, reason and state, and the next step for each", () => {
    const html = render(<OpsRefundsView />, seed([refund()]));
    expect(html).toContain("2,500.00");
    expect(html).toContain("7c3f2e74");
    expect(html).toContain("Cancelled by the family");
    expect(html).not.toContain("CANCELLED_BY_FAMILY");
    expect(html).toContain('data-testid="refund-approve"');
    expect(html).not.toContain('data-testid="refund-record"');
  });

  it("offers to record an approved refund, shows a recorded one with its reference and the second-person rule", () => {
    const approved = render(<RefundRow refund={refund({ status: "APPROVED", secondPersonRequired: true })} />);
    expect(approved).toContain('data-testid="refund-record"');
    expect(approved).toContain(en.lessons.ops.refundRow.secondPerson);
    expect(approved).not.toContain('data-testid="refund-approve"');
    const done = render(<RefundRow refund={refund({ status: "RECORDED", returnReference: "MPESA-QX12" })} />);
    expect(done).toContain("MPESA-QX12");
    expect(done).not.toContain('data-testid="refund-record"');
    expect(done).not.toContain('data-testid="refund-approve"');
  });

  it("asks for the reference in the API's allowed characters", () => {
    const html = render(<RecordDialog refund={refund({ status: "APPROVED" })} onClose={() => undefined} />);
    expect(html).toContain('data-testid="refund-reference-input"');
    expect(html).toContain('maxLength="100"');
    expect(html).toContain(esc(en.lessons.ops.record.referenceHint));
  });

  it("is for finance only", () => {
    const html = render(<OpsRefundsView />, seed([refund()]), [P.tutoringManage]);
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain("refund-approve");
  });
});
