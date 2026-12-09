import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { fk } from "@/lib/fees/queries";
import { isValidPeriod, type ArrearsReport, type ReceiptRegister, type ReportAccess, type StudentStatementReport } from "@/lib/fees/reports";
import { RegisterReportView } from "./report-register";
import { StatementReportView } from "./report-statement";
import { ReportsView } from "./reports-view";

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
const STUDENT = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";

function render(ui: React.ReactNode, seed: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={["school.fees.report"]} isTeacher={false} isStaff>
          {ui}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const page = <T,>(data: T) => ({ pages: [data], pageParams: [undefined] });

const access = (patch: Partial<ReportAccess> = {}): ReportAccess => ({ scope: "SCHOOL", campuses: [], today: "2026-12-08", timeZone: "UTC", ...patch });

const totals = (currencyCode: string, outstandingMinor: number) => ({
  currencyCode,
  outstandingMinor,
  notDueMinor: 0,
  days1To30Minor: outstandingMinor,
  days31To60Minor: 0,
  days61To90Minor: 0,
  daysOver90Minor: 0,
  invoices: 1,
  students: 1,
});

const arrears: ArrearsReport = {
  asOf: "2026-12-08",
  scope: "CAMPUS",
  totals: [totals("USD", 6_000), totals("EUR", 100)],
  items: [
    {
      invoiceId: "inv-1",
      invoiceNumber: "INV-2026-000001",
      studentId: STUDENT,
      studentName: "Abebe Kebede",
      issueDate: "2026-11-01",
      dueDate: "2026-11-20",
      currencyCode: "USD",
      totalMinor: 10_000,
      paidMinor: 4_000,
      openMinor: 6_000,
      daysOverdue: 18,
      bucket: "DAYS_1_30",
    },
  ],
};

describe("the fee reports", () => {
  it("says what a campus sees, keeps currencies apart and links a student by id only", () => {
    const html = render(<ReportsView />, (client) => {
      client.setQueryData(fk.reportAccess("sch-1"), access({ scope: "CAMPUS", campuses: [{ id: "c1", name: "North" }] }));
      client.setQueryData(fk.report("sch-1", "arrears"), page(arrears));
    });
    expect(html).toContain("These reports cover only the students of: North.");
    expect(html).toContain("$60.00");
    expect(html).toContain("€1.00");
    expect(html).not.toContain("$61.00");
    expect(html).toContain(`href="/s/sunrise/fees/reports/students/${STUDENT}"`);
    expect(html).toContain("1 to 30 days past due");
    expect(html).toContain("Download CSV");
  });

  it("lists voided numbers and warns when the API reports a missing one", () => {
    const register: ReceiptRegister = {
      year: 2026,
      years: [2026],
      scope: "SCHOOL",
      receipts: 2,
      voidedReceipts: 1,
      firstNumber: "RCT-2026-000001",
      lastNumber: "RCT-2026-000003",
      missingNumbers: 1,
      totals: [{ currencyCode: "USD", issuedMinor: 100, voidedMinor: 200 }],
      items: [
        {
          receiptId: "r-2",
          sequence: 2,
          number: "RCT-2026-000002",
          issuedAt: "2026-12-01T10:00:00Z",
          studentId: STUDENT,
          studentName: "Abebe Kebede",
          method: "CASH",
          currencyCode: "USD",
          amountMinor: 200,
          status: "VOIDED",
          voidReasonCode: "DUPLICATE",
        },
      ],
    };
    const html = render(<RegisterReportView campusOnly={false} />, (client) => {
      client.setQueryData(fk.report("sch-1", "register", { year: null }), page(register));
    });
    expect(html).toContain("RCT-2026-000002");
    expect(html).toContain("Voided");
    expect(html).toContain("Numbers without a receipt: 1.");
    expect(html).not.toContain("No number is missing.");
  });

  it("shows a statement's figures as the API sent them", () => {
    const statement: StudentStatementReport = {
      studentId: STUDENT,
      studentName: "Abebe Kebede",
      asOf: "2026-12-08",
      scope: "SCHOOL",
      totals: [{ currencyCode: "USD", invoicedMinor: 15_000, paidMinor: 9_000, outstandingMinor: 6_000, overdueMinor: 6_000, receivedMinor: 9_500, creditMinor: 500 }],
      invoices: [],
      movements: [{ date: "2026-12-01", kind: "PAYMENT", number: "RCT-2026-000001", method: "CASH", currencyCode: "USD", amountMinor: 9_500, voided: true }],
    };
    const html = render(<StatementReportView studentId={STUDENT} />, (client) => {
      client.setQueryData(fk.report("sch-1", "statement", { studentId: STUDENT }), statement);
    });
    expect(html).toContain("$150.00");
    expect(html).toContain("$5.00");
    expect(html).toContain("Voided");
  });

  it("accepts the API's default and refuses a reversed or too long period", () => {
    expect(isValidPeriod({ from: "", to: "" })).toBe(true);
    expect(isValidPeriod({ from: "2026-01-01", to: "2026-12-31" })).toBe(true);
    expect(isValidPeriod({ from: "2026-02-01", to: "2026-01-01" })).toBe(false);
    expect(isValidPeriod({ from: "2024-01-01", to: "2026-01-01" })).toBe(false);
  });
});
