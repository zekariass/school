import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { fk, type CashSession } from "@/lib/fees/queries";
import { CashSessionDetail } from "./cash-session-detail";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));
vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useFormatInstant: () => (instant: string | Date) => String(instant),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: { currencyCode: "USD" } as never };
const ID = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";

const session = (patch: Partial<CashSession> = {}): CashSession => ({
  id: ID,
  cashierId: "me",
  cashierName: "Sara Bursar",
  currencyCode: "USD",
  openingFloatMinor: 5_000,
  status: "OPEN",
  openedAt: "2026-12-01T08:00:00Z",
  paymentCount: 2,
  pendingCount: 0,
  acceptedAtOnceCount: 0,
  cashMinor: 30_000,
  expectedMinor: 35_000,
  changedSinceCount: false,
  counts: [],
  singlePerson: false,
  ...patch,
});

const counted = {
  id: "count-1",
  attempt: 1,
  expectedMinor: 35_000,
  countedMinor: 34_000,
  differenceMinor: -1_000,
  differenceReasonCode: "WRONG_CHANGE" as const,
  countedAt: "2026-12-01T17:00:00Z",
  countedBy: "other",
  countedByName: "Sara Bursar",
};

function show(data: CashSession, permissions: string[]) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(fk.cashSession(SCHOOL.id, ID), data);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="me" permissions={permissions} isTeacher={false} isStaff>
          <CashSessionDetail sessionId={ID} />
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("one cash session", () => {
  it("offers the count to its cashier only, with the API's expected amount", () => {
    const mine = show(session(), ["school.fees.read", "school.fees.record"]);
    expect(mine).toContain("Count and close");
    expect(mine).toContain("$350.00");
    expect(mine).not.toContain("Sign off");
    expect(show(session({ cashierId: "other" }), ["school.fees.read", "school.fees.record"])).not.toContain("Count and close");
  });

  it("shows the difference with its reason and offers the decision on a waiting count", () => {
    const html = show(session({ status: "CLOSED", cashierId: "other", counts: [counted] }), ["school.fees.read", "school.fees.verify"]);
    expect(html).toContain("-$10.00");
    expect(html).toContain("Wrong change was given");
    expect(html).toContain("Sign off");
    expect(html).toContain("Send back");
  });

  it("lets a verifier count for an absent cashier, and says who counted and why", () => {
    const open = show(session({ cashierId: "other" }), ["school.fees.read", "school.fees.verify"]);
    expect(open).toContain("Close for the cashier");
    expect(show(session(), ["school.fees.read", "school.fees.verify"])).not.toContain("Close for the cashier");
    const counts = [{ ...counted, countedByName: "Mimi Manager", absenceReasonCode: "CASHIER_LEFT" as const }];
    const closed = show(session({ status: "CLOSED", cashierId: "other", counts }), ["school.fees.read"]);
    expect(closed).toContain("Mimi Manager");
    expect(closed).toContain("The cashier has left");
  });

  it("says when a payment changed after the sign-off", () => {
    const signed = [{ ...counted, decision: "SIGNED_OFF" as const, decidedByName: "Mimi Manager" }];
    const html = show(session({ status: "SIGNED_OFF", counts: signed, changedSinceCount: true }), ["school.fees.read"]);
    expect(html).toContain("after the sign-off");
  });

  it("says when the session changed since the count, and flags a single person", () => {
    const html = show(session({ status: "CLOSED", counts: [counted], changedSinceCount: true, singlePerson: true }), ["school.fees.read"]);
    expect(html).toContain("rejected or voided after the count");
    expect(html).toContain("One person both counted and decided");
    expect(html).not.toContain(">Sign off<");
  });
});
