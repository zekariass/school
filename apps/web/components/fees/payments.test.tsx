import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import {
  fk,
  type Credit,
  type CreditApplication,
  type CreditReturn,
  type GuardianCredit,
  type GuardianInvoiceDetail,
  type GuardianReceipt,
  type ManualPayment,
  type Receipt,
  type Statement,
} from "@/lib/fees/queries";
import type { PaymentStatusView } from "@/lib/payments/queries";
import { CreditApplicationDetail, CreditReturnDetail } from "./credit-detail";
import { CreditListView } from "./credit-list";
import { CreditPanel } from "./credit-panel";
import { FamilyCredits } from "./family-credit";
import { FamilyInvoice } from "./family-fees";
import { FamilyReceipt } from "./family-receipts";
import { PaymentDetail } from "./payment-detail";
import { PaymentReturn, ReturnOutcome } from "./payment-return";
import { PaymentsView } from "./payments-view";
import { ReceiptDetail } from "./receipt-detail";
import { RecordPayment } from "./record-payment";
import { StatementView } from "./statement-view";

const search = vi.hoisted(() => ({ value: "" }));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/s/sunrise/fees",
  useRouter: () => ({ push: () => undefined }),
}));
vi.mock("next/navigation", () => ({ useSearchParams: () => new URLSearchParams(search.value) }));
vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useFormatInstant: () => (instant: string | Date) => String(instant),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: { currencyCode: "USD" } as never };
const ID = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";
const OTHER = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f02";

function render(ui: React.ReactNode, options: { permissions?: string[]; seed?: (client: QueryClient) => void } = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  options.seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={options.permissions ?? []} isTeacher={false} isStaff>
          {ui}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const page = <T,>(items: T[]) => ({ pages: [{ items }], pageParams: [undefined] });

const manual = (patch: Partial<ManualPayment> = {}): ManualPayment => ({
  id: ID,
  studentId: "st-1",
  studentName: "Abebe Kebede",
  method: "CHEQUE",
  amountMinor: 125_000,
  currencyCode: "USD",
  receivedOn: "2026-12-01",
  reference: "CHQ-7",
  allowCredit: false,
  status: "PENDING",
  recordedBy: "u2",
  recordedByName: "Sara Bursar",
  recordedAt: "2026-12-01T08:00:00Z",
  singlePerson: false,
  ...patch,
});

const receipt = (patch: Partial<Receipt> = {}): Receipt => ({
  id: ID,
  number: "RCT-2026-000001",
  studentId: "st-1",
  studentName: "Abebe Kebede",
  method: "CASH",
  amountMinor: 130_000,
  currencyCode: "USD",
  allocatedMinor: 125_000,
  creditMinor: 5_000,
  lines: [
    { type: "INVOICE", invoiceId: OTHER, invoiceNumber: "INV-2026-0001", installmentNo: 2, amountMinor: 125_000 },
    { type: "CREDIT", amountMinor: 5_000 },
  ],
  status: "ISSUED",
  issuedAt: "2026-12-01T09:00:00Z",
  manualPaymentId: OTHER,
  contentSha256: "ab12",
  ...patch,
});

const guardianInvoice = (patch: Partial<GuardianInvoiceDetail> = {}): GuardianInvoiceDetail => ({
  id: ID,
  number: "INV-2026-0001",
  schoolId: "sch-1",
  schoolName: "Sunrise",
  studentId: "st-1",
  studentName: "Abebe Kebede",
  currencyCode: "USD",
  issueDate: "2026-09-01",
  dueDate: "2026-09-15",
  subtotalMinor: 125_000,
  discountMinor: 0,
  totalMinor: 125_000,
  paidMinor: 25_000,
  balanceMinor: 100_000,
  status: "PARTIALLY_PAID",
  canPay: true,
  lines: [],
  installments: [
    { id: "i1", number: 1, dueDate: "2026-09-15", amountMinor: 25_000, paidMinor: 25_000 },
    { id: "i2", number: 2, dueDate: "2026-10-15", amountMinor: 100_000, paidMinor: 0 },
  ],
  ...patch,
});

describe("the verification queue", () => {
  const seed = (client: QueryClient) => client.setQueryData(fk.manualPayments("sch-1", { status: "PENDING" }), page([manual()]));

  it("opens on the payments that wait, with the API's amount in its own currency", () => {
    const html = render(<PaymentsView />, { permissions: ["school.fees.read"], seed });
    expect(html).toContain("Abebe Kebede");
    expect(html).toContain("$1,250.00");
    expect(html).toContain("Waiting for verification");
    expect(html).not.toContain("Record a payment");
  });

  it("offers recording only to those who may record", () => {
    const html = render(<PaymentsView />, { permissions: ["school.fees.read", "school.fees.record"], seed });
    expect(html).toContain("/s/sunrise/fees/payments/new");
  });
});

describe("one recorded payment", () => {
  const show = (payment: ManualPayment, permissions: string[]) =>
    render(<PaymentDetail paymentId={ID} />, {
      permissions: ["school.fees.read", ...permissions],
      seed: (client) => client.setQueryData(fk.manualPayment("sch-1", ID), payment),
    });
  const buttons = (html: string) => [...html.matchAll(/<button[^>]*>(?:<svg.*?<\/svg>)?([^<]+)<\/button>/g)].map((m) => m[1]);

  it("offers verify and reject while it waits, to a verifier", () => {
    expect(buttons(show(manual(), ["school.fees.verify", "school.fees.void"]))).toEqual(["Verify", "Reject"]);
  });

  it("offers void once verified, to those who may void, and links the receipt", () => {
    const html = show(manual({ status: "VERIFIED", receiptId: OTHER }), ["school.fees.verify", "school.fees.void"]);
    expect(buttons(html)).toEqual(["Void"]);
    expect(html).toContain(`/s/sunrise/fees/receipts/${OTHER}`);
  });

  it("offers a bursar no decision", () => {
    expect(buttons(show(manual(), ["school.fees.record"]))).toEqual([]);
  });

  it("offers nothing on a rejected or voided one, and names the reason code in words", () => {
    const html = show(manual({ status: "REJECTED", rejectedAt: "2026-12-02T08:00:00Z", rejectionCode: "NOT_RECEIVED" }), ["school.fees.verify", "school.fees.void"]);
    expect(buttons(html)).toEqual([]);
    expect(html).toContain("The money did not arrive");
  });

  it("says when one person did both", () => {
    expect(show(manual({ singlePerson: true }), [])).toContain("One person both recorded and decided");
  });
});

describe("a receipt and a student's credit", () => {
  it("shows the lines the API sent, the credit kept and, to staff, why it was voided", () => {
    const html = render(<ReceiptDetail receiptId={ID} />, {
      permissions: ["school.fees.read"],
      seed: (client) => client.setQueryData(fk.receipt("sch-1", ID), receipt({ status: "VOIDED", voidedAt: "2026-12-02T08:00:00Z", voidReasonCode: "BOUNCED" })),
    });
    expect(html).toContain("Invoice INV-2026-0001, instalment 2");
    expect(html).toContain("Kept as credit");
    expect(html).toContain("$1,300.00");
    expect(html).toContain("The cheque bounced");
    // a voided receipt can still be printed: its pages say that it is void
    expect(html).toContain("Download PDF");
  });

  it("shows a guardian a voided receipt without any reason", () => {
    const mine: GuardianReceipt = {
      id: ID,
      number: "RCT-2026-000001",
      schoolId: "sch-1",
      schoolName: "Sunrise",
      studentId: "st-1",
      studentName: "Abebe Kebede",
      method: "CHEQUE",
      amountMinor: 125_000,
      currencyCode: "USD",
      allocatedMinor: 125_000,
      creditMinor: 0,
      lines: [{ type: "INVOICE", invoiceId: OTHER, invoiceNumber: "INV-2026-0001", amountMinor: 125_000 }],
      status: "VOIDED",
      issuedAt: "2026-12-01T09:00:00Z",
      voidedAt: "2026-12-02T08:00:00Z",
    };
    const html = render(<FamilyReceipt receiptId={ID} />, { seed: (client) => client.setQueryData(fk.familyReceipt(ID), mine) });
    expect(html).toContain("This receipt was voided");
    expect(html).toContain(`/family/fees/invoices/${OTHER}`);
    expect(html).not.toMatch(/bounced|reason/i);
    expect(html).toContain("Download PDF");
  });

  const credit: Credit = {
    studentId: "st-1",
    balances: [{ currencyCode: "USD", balanceMinor: 5_000, pendingMinor: 2_000, availableMinor: 3_000 }],
    entries: [
      { id: "c2", kind: "APPLIED", amountMinor: -1_000, currencyCode: "USD", createdAt: "2026-12-02T09:00:00Z", creditApplicationId: OTHER, invoiceId: ID },
      { id: "c1", kind: "OVERPAYMENT", amountMinor: 6_000, currencyCode: "USD", createdAt: "2026-12-01T09:00:00Z" },
    ],
  };
  const panel = (permissions: string[], data: Credit = credit) =>
    render(<CreditPanel studentId="st-1" />, { permissions, seed: (client) => client.setQueryData(fk.credit("sch-1", "st-1"), data) });

  it("shows the balance, what waits and what is free as the API sent them, with the movements", () => {
    const html = panel(["school.fees.read"]);
    expect(html).toContain("Credit held: $50.00");
    expect(html).toContain("Waiting for a second person: $20.00");
    expect(html).toContain("Free to use or return: $30.00");
    expect(html).toContain("Used to pay an invoice");
    expect(html).toContain(`/s/sunrise/fees/credit/applications/${OTHER}`);
    expect(html).not.toContain("<button");
  });

  it("offers a bursar to use or return it only while the API says something is free", () => {
    const html = panel(["school.fees.read", "school.fees.record"]);
    expect(html).toContain("Pay from credit");
    expect(html).toContain("Return to the family");
    const held = panel(["school.fees.read", "school.fees.record"], {
      ...credit,
      balances: [{ currencyCode: "USD", balanceMinor: 5_000, pendingMinor: 5_000, availableMinor: 0 }],
    });
    expect(held).not.toContain("<button");
  });
});

describe("a use and a return of credit", () => {
  const use: CreditApplication = {
    id: ID,
    studentId: "st-1",
    studentName: "Abebe Kebede",
    invoiceId: OTHER,
    invoiceNumber: "INV-2026-0001",
    amountMinor: 3_000,
    currencyCode: "USD",
    status: "PENDING",
    requestedBy: "u2",
    requestedByName: "Sara Bursar",
    requestedAt: "2026-12-01T08:00:00Z",
    singlePerson: false,
  };
  const returned: CreditReturn = {
    id: ID,
    studentId: "st-1",
    studentName: "Abebe Kebede",
    method: "MOBILE_MONEY",
    amountMinor: 3_000,
    currencyCode: "USD",
    returnedOn: "2026-12-01",
    reference: "TX-9",
    status: "PENDING",
    recordedBy: "u2",
    recordedByName: "Sara Bursar",
    recordedAt: "2026-12-01T08:00:00Z",
    singlePerson: false,
  };
  const showUse = (permissions: string[], patch: Partial<CreditApplication> = {}) =>
    render(<CreditApplicationDetail applicationId={ID} />, {
      permissions,
      seed: (client) => client.setQueryData(fk.creditApplication("sch-1", ID), { ...use, ...patch }),
    });
  const showReturn = (permissions: string[], patch: Partial<CreditReturn> = {}) =>
    render(<CreditReturnDetail returnId={ID} />, {
      permissions,
      seed: (client) => client.setQueryData(fk.creditReturn("sch-1", ID), { ...returned, ...patch }),
    });
  const buttons = (html: string) => [...html.matchAll(/<button[^>]*>(?:<svg.*?<\/svg>)?([^<]*)<\/button>/g)].map((m) => m[1]);

  it("offers the decisions of the state to those with the permission", () => {
    expect(buttons(showUse(["school.fees.verify"]))).toEqual(["Approve", "Reject"]);
    expect(buttons(showUse(["school.fees.void"]))).toEqual([]);
    expect(buttons(showUse(["school.fees.void"], { status: "APPLIED" }))).toEqual(["Void"]);
    expect(buttons(showReturn(["school.fees.verify"]))).toEqual(["Verify", "Reject"]);
    expect(buttons(showReturn(["school.fees.void"], { status: "VERIFIED" }))).toEqual(["Void"]);
    expect(buttons(showReturn(["school.fees.verify", "school.fees.void"], { status: "REJECTED" }))).toEqual([]);
  });

  it("shows the record as the API sent it, with the reason of a void", () => {
    expect(showReturn([])).toContain("TX-9");
    expect(showReturn([], { status: "VOIDED", voidedAt: "2026-12-02T08:00:00Z", voidReasonCode: "TRANSFER_FAILED" })).toContain("The transfer failed");
    expect(showUse([])).toContain("INV-2026-0001");
    expect(showUse([], { status: "APPLIED", approvedByName: "Dawit Manager", approvedAt: "2026-12-02T08:00:00Z" })).toContain("Dawit Manager · ");
  });

  it("opens the list on what waits", () => {
    const html = render(<CreditListView />, {
      seed: (client) => client.setQueryData(fk.creditApplications("sch-1", { status: "PENDING" }), page([use])),
    });
    expect(html).toContain("Abebe Kebede");
    expect(html).toContain(`/s/sunrise/fees/credit/applications/${ID}`);
  });
});

describe("a guardian's view of the credit", () => {
  const account: GuardianCredit = {
    studentId: "st-1",
    studentName: "Abebe Kebede",
    schoolId: "sch-1",
    schoolName: "Sunrise",
    currencyCode: "USD",
    balanceMinor: 5_000,
    entries: [
      { id: "c3", kind: "REVERSAL", amountMinor: 1_000, createdAt: "2026-12-03T09:00:00Z", reversesId: "c2" },
      { id: "c2", kind: "RETURNED", amountMinor: -1_000, createdAt: "2026-12-02T09:00:00Z", returnMethod: "CASH", returnedOn: "2026-12-02" },
      { id: "c1", kind: "APPLIED", amountMinor: -500, createdAt: "2026-12-01T09:00:00Z", invoiceId: OTHER, invoiceNumber: "INV-2026-0001" },
    ],
  };

  it("shows the balance and the movements the API sent, and nothing to act on", () => {
    const html = render(<FamilyCredits />, { seed: (client) => client.setQueryData(fk.familyCredits(), [account]) });
    expect(html).toContain("Credit held: $50.00");
    expect(html).toContain("Cash, returned on 2026-12-02");
    expect(html).toContain("Takes back: Returned to the family");
    expect(html).toContain(`/family/fees/invoices/${OTHER}`);
    expect(html).not.toContain("<button");
  });
});

describe("the cashier's desk", () => {
  const statement: Statement = {
    studentId: ID,
    studentName: "Abebe Kebede",
    currencyCode: "USD",
    totals: { totalMinor: 125_000, paidMinor: 25_000, balanceMinor: 100_000, overdueMinor: 0 },
    invoices: [],
  };
  const seed = (client: QueryClient) => client.setQueryData(fk.statement("sch-1", ID), statement);

  it("is closed to those who may not record", () => {
    search.value = `studentId=${ID}`;
    const html = render(<RecordPayment />, { permissions: ["school.fees.read"], seed });
    expect(html).not.toContain("Check and record");
    search.value = "";
  });

  it("shows the open balance the API sent and the school's currency on the amount field", () => {
    search.value = `studentId=${ID}`;
    const html = render(<RecordPayment />, { permissions: ["school.fees.read", "school.fees.record"], seed });
    expect(html).toContain("Open balance: $1,000.00");
    expect(html).toContain("Amount received (USD)");
    expect(html).toContain("Check and record");
    search.value = "";
  });

  it("is reached from a student's statement", () => {
    const html = render(<StatementView studentId={ID} />, { permissions: ["school.fees.read", "school.fees.record"], seed });
    expect(html).toContain(`/s/sunrise/fees/payments/new?studentId=${ID}`);
  });
});

describe("paying an invoice", () => {
  const show = (invoice: GuardianInvoiceDetail) =>
    render(<FamilyInvoice invoiceId={ID} />, { seed: (client) => client.setQueryData(fk.familyInvoice(ID), invoice) });

  it("offers paying the invoice and the open instalment when the API says canPay", () => {
    const html = show(guardianInvoice());
    expect(html).toContain("Pay online");
    expect(html).toContain("Still to pay: $1,000.00");
    expect(html).toContain("Pay instalment 2 only");
    expect(html).not.toContain("Pay instalment 1 only");
  });

  it("offers nothing without canPay", () => {
    expect(show(guardianInvoice({ canPay: false }))).not.toContain("Pay online");
  });

  it.each(["PAID", "CANCELLED", "VOID"] as const)("offers nothing on a %s invoice", (status) => {
    expect(show(guardianInvoice({ status }))).not.toContain("Pay online");
  });

  it("offers nothing when nothing is left to pay", () => {
    expect(show(guardianInvoice({ balanceMinor: 0 }))).not.toContain("Pay online");
  });
});

describe("the return from checkout", () => {
  const view = (patch: Partial<PaymentStatusView> = {}): PaymentStatusView => ({
    id: ID,
    payableType: "SCHOOL_INVOICE",
    payableId: OTHER,
    providerCode: "SIMULATED",
    status: "PENDING",
    needsReview: false,
    amountMinor: 100_000,
    currencyCode: "USD",
    initiatedAt: "2026-12-03T08:00:00Z",
    expiresAt: "2026-12-03T08:30:00Z",
    ...patch,
  });
  const show = (patch: Partial<PaymentStatusView>) =>
    render(<ReturnOutcome view={view(patch)} invoiceId={OTHER} error={null} checking={false} onCheck={() => undefined} />);

  it("claims nothing before the server has answered", () => {
    const html = render(<PaymentReturn />);
    expect(html).not.toContain("Payment confirmed");
  });

  it("claims success only for a payment the server stored as succeeded", () => {
    expect(show({ status: "SUCCEEDED" })).toContain("Payment confirmed");
    for (const patch of [{ status: "PENDING" }, { status: "INITIATED" }, { status: "FAILED" }, { status: "CANCELLED" }, { status: "SUCCEEDED", needsReview: true }]) {
      expect(show(patch)).not.toContain("Payment confirmed");
    }
  });

  it("offers another check while it is not settled, and none once it is", () => {
    expect(show({ status: "PENDING" })).toContain("Check again");
    expect(show({ status: "SUCCEEDED" })).not.toContain("Check again");
    expect(show({ needsReview: true })).not.toContain("Check again");
    expect(show({ needsReview: true })).toContain("Do not pay again");
  });

  it("never reads the address it was opened with", () => {
    const source = readFileSync(fileURLToPath(new URL("./payment-return.tsx", import.meta.url)), "utf8");
    expect(source).not.toMatch(/useSearchParams|searchParams|window\.location|URLSearchParams/);
  });
});
