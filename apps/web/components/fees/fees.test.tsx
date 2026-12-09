import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { ApiRequestError } from "@/lib/api-error";
import { fk, type Invoice, type InvoiceSummary, type Run } from "@/lib/fees/queries";
import { sk } from "@/lib/school/queries";
import { FamilyFees, FamilyInvoice } from "./family-fees";
import { FeesShell } from "./fees-shell";
import { InvoiceDetail } from "./invoice-detail";
import { InvoicesView } from "./invoices-view";
import { RunDetail } from "./run-detail";
import { StudentSelect } from "./student-select";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/s/sunrise/fees",
  useRouter: () => ({ push: () => undefined }),
}));
vi.mock("next/navigation", () => ({ useSearchParams: () => new URLSearchParams() }));
vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useFormatInstant: () => (instant: string | Date) => String(instant),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: { currencyCode: "USD" } as never };
const USD = "USD";
const ID = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";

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

const summary = (patch: Partial<InvoiceSummary> = {}): InvoiceSummary => ({
  id: ID,
  number: "INV-2026-0001",
  studentId: "st-1",
  studentName: "Abebe Kebede",
  issueDate: "2026-09-01",
  dueDate: "2026-09-15",
  totalMinor: 125_000,
  paidMinor: 25_000,
  balanceMinor: 100_000,
  currencyCode: USD,
  status: "PARTIALLY_PAID",
  ...patch,
});

const invoice = (patch: Partial<Invoice> = {}): Invoice => ({
  ...summary(),
  discountMinor: 5_000,
  subtotalMinor: 130_000,
  openAfterPendingMinor: 100_000,
  lines: [{ id: "l1", description: "Tuition", quantity: 1, unitAmountMinor: 130_000, discountMinor: 5_000, totalMinor: 125_000 }],
  installments: [
    { id: "i1", number: 1, dueDate: "2026-09-15", amountMinor: 62_500, paidMinor: 25_000 },
    { id: "i2", number: 2, dueDate: "2026-10-15", amountMinor: 62_500, paidMinor: 0 },
  ],
  ...patch,
});

const run = (patch: Partial<Run> = {}): Run => ({
  id: ID,
  feeStructureId: "fs-1",
  billingCycle: "MONTHLY",
  billingKey: "MONTH|2026-12",
  issueDate: "2026-12-02",
  trigger: "MANUAL",
  dryRun: false,
  status: "QUEUED",
  awaitingApproval: true,
  studentsConsidered: 30,
  invoicesCreated: 0,
  invoicesSkipped: 0,
  exceptionsCount: 0,
  ...patch,
});

describe("the fees frame", () => {
  const readOnly = ["school.fees.read"];

  it("says fees are not switched on while the API answers fee.feature_disabled", () => {
    const html = render(<FeesShell>body</FeesShell>, { permissions: readOnly, seed: (c) => c.setQueryData(fk.availability(SCHOOL.id), false) });
    expect(html).toContain("Fees are not switched on");
    expect(html).not.toContain("body");
    expect(html).not.toContain('aria-label="Fee sections"');
  });

  it("shows the sections once the school has the feature, the roles tab only with the staff permission", () => {
    const seed = (c: QueryClient) => c.setQueryData(fk.availability(SCHOOL.id), true);
    const reader = render(<FeesShell>body</FeesShell>, { permissions: readOnly, seed });
    expect(reader).toContain("body");
    expect(reader).toContain('href="/s/sunrise/fees/runs"');
    expect(reader).not.toContain('href="/s/sunrise/fees/roles"');
    const staff = render(<FeesShell>body</FeesShell>, { permissions: [...readOnly, "school.staff.manage"], seed });
    expect(staff).toContain('href="/s/sunrise/fees/roles"');
    expect(staff.match(/aria-current="page"/g)).toHaveLength(1);
  });

  it("shows nothing of fees to somebody without the permission", () => {
    const html = render(<FeesShell>body</FeesShell>, { permissions: [] });
    expect(html).not.toContain("body");
    expect(html).toContain("isn&#x27;t available to you");
  });
});

describe("the invoice list", () => {
  it("shows each invoice with its amounts in the invoice's own currency, linked to the invoice and the statement", () => {
    const html = render(<InvoicesView />, {
      seed: (c) => c.setQueryData(fk.invoices(SCHOOL.id, {}), page([summary(), summary({ id: "inv-2", number: "INV-2026-0002", status: "OVERDUE", paidMinor: 0, balanceMinor: 125_000 })])),
    });
    expect(html).toContain("$1,250.00");
    expect(html).toContain("$1,000.00");
    expect(html).toContain(`href="/s/sunrise/fees/invoices/${ID}"`);
    expect(html).toContain('href="/s/sunrise/fees/students/st-1"');
    expect(html).toContain("Partly paid");
    expect(html).toContain("Past due");
  });

  it("says what to expect when there is nothing yet", () => {
    const html = render(<InvoicesView />, { seed: (c) => c.setQueryData(fk.invoices(SCHOOL.id, {}), page([])) });
    expect(html).toContain("No invoices yet");
  });

  it("leaves the student filter out, with no refusal on the page, for finance staff who may not list students", () => {
    const key = sk.studentList(SCHOOL.id, { picker: true, anyStatus: false, q: "" });
    const refusal = new ApiRequestError(403, { code: "student.access_denied", detail: "You are not allowed to do this for this student." } as never);
    const build = (c: QueryClient) => {
      c.setQueryData(fk.invoices(SCHOOL.id, {}), page([]));
      c.getQueryCache()
        .build(c, { queryKey: key })
        .setState({ status: "error", error: refusal, errorUpdateCount: 1, errorUpdatedAt: 1 });
    };
    const filter = render(<InvoicesView />, { seed: build });
    expect(filter).not.toContain("You are not allowed to do this for this student.");
    expect(filter).not.toContain('type="search"');
    const form = render(<StudentSelect label="Student" value={null} onChange={() => undefined} />, { seed: build });
    expect(form).toContain("Your role cannot search students by name.");
  });
});

describe("one invoice", () => {
  const seed = (data: Invoice) => (c: QueryClient) => c.setQueryData(fk.invoice(SCHOOL.id, ID), data);

  it("shows lines, a discount as an amount, instalments and the balance", () => {
    const html = render(<InvoiceDetail invoiceId={ID} />, { permissions: ["school.fees.read"], seed: seed(invoice()) });
    expect(html).toContain("Tuition");
    expect(html).toContain("-$50.00");
    expect(html).toMatch(/data-testid="invoice-balance"[^>]*>.*\$1,000\.00/);
    expect(html).toContain("2026-10-15");
  });

  it("offers Cancel only to a manager and only while nothing is paid", () => {
    const unpaid = invoice({ status: "ISSUED", paidMinor: 0, balanceMinor: 125_000 });
    expect(render(<InvoiceDetail invoiceId={ID} />, { permissions: ["school.fees.read", "school.fees.manage"], seed: seed(unpaid) })).toContain("Cancel invoice");
    expect(render(<InvoiceDetail invoiceId={ID} />, { permissions: ["school.fees.read"], seed: seed(unpaid) })).not.toContain("Cancel invoice");
    expect(render(<InvoiceDetail invoiceId={ID} />, { permissions: ["school.fees.read", "school.fees.manage"], seed: seed(invoice()) })).not.toContain("Cancel invoice");
  });
});

describe("one run", () => {
  const structures = (c: QueryClient) => c.setQueryData(fk.structures(SCHOOL.id, { picker: true, status: "ANY" }), { items: [{ id: "fs-1", name: "Grade 1" }] });
  const seed = (data: Run) => (c: QueryClient) => {
    c.setQueryData(fk.run(SCHOOL.id, ID), data);
    structures(c);
  };
  const manage = ["school.fees.read", "school.fees.manage"];

  it("offers Approve and Cancel to a manager while a manual run waits, with the API deciding who the second person is", () => {
    const html = render(<RunDetail runId={ID} />, { permissions: manage, seed: seed(run()) });
    expect(html).toContain("Approve and run");
    expect(html).toContain("Cancel run");
    expect(html).toContain("waiting for approval");
    expect(html).toContain("Grade 1");
    expect(render(<RunDetail runId={ID} />, { permissions: ["school.fees.read"], seed: seed(run()) })).not.toContain("Approve and run");
  });

  it("offers Bill for real on a finished dry run and counts what a real run would make", () => {
    const html = render(<RunDetail runId={ID} />, {
      permissions: manage,
      seed: seed(run({ dryRun: true, status: "DONE", awaitingApproval: false, invoicesCreated: 27, invoicesSkipped: 3, exceptionsCount: 2 })),
    });
    expect(html).toContain("Bill for real");
    expect(html).toContain("Invoices it would make");
    expect(html).toMatch(/data-testid="run-created"[^>]*>27</);
    expect(html).not.toContain("Approve and run");
  });

  it("links a finished real run to its invoices", () => {
    const html = render(<RunDetail runId={ID} />, { permissions: manage, seed: seed(run({ status: "DONE", awaitingApproval: false, invoicesCreated: 27 })) });
    expect(html).toContain(`href="/s/sunrise/fees?runId=${ID}"`);
  });
});

describe("the guardian's fees", () => {
  const guardian = (c: QueryClient) => {
    c.setQueryData(["family", "children"], {
      children: [
        { studentId: "st-1", givenName: "Abebe", displayName: "Abebe Kebede", permissions: { canViewFees: true } },
        { studentId: "st-2", givenName: "Sara", displayName: "Sara Kebede", permissions: { canViewFees: false } },
      ],
    });
    c.setQueryData(fk.familyBalances, [
      { studentId: "st-1", studentName: "Abebe Kebede", schoolId: "sch-1", schoolName: "Sunrise", currencyCode: USD, outstandingMinor: 100_000, overdueMinor: 0, openInvoices: 1, canPay: true, nextDueDate: "2026-09-15" },
    ]);
    c.setQueryData(fk.familyInvoices(undefined), page([{ ...summary(), schoolId: "sch-1", schoolName: "Sunrise" }]));
  };

  it("shows what is open and the invoices, in the invoice's currency, with no way to pay yet", () => {
    const html = render(<FamilyFees />, { seed: guardian });
    expect(html).toContain("Still to pay");
    expect(html).toMatch(/data-testid="family-balance-st-1"[^>]*>.*\$1,000\.00/);
    expect(html).toContain('href="/family/fees/invoices/' + ID + '"');
    expect(html).toContain("Sunrise");
    expect(html).not.toMatch(/\bPay\b/);
    // one child can see fees: no filter row
    expect(html).not.toContain("Show the invoices of");
  });

  it("never adds money of two currencies", () => {
    const html = render(<FamilyFees />, {
      seed: (c) => {
        guardian(c);
        c.setQueryData(fk.familyBalances, [
          { studentId: "st-1", studentName: "A", schoolId: "s1", schoolName: "One", currencyCode: "USD", outstandingMinor: 1000, overdueMinor: 0, openInvoices: 1, canPay: false },
          { studentId: "st-3", studentName: "C", schoolId: "s3", schoolName: "Three", currencyCode: "EUR", outstandingMinor: 2000, overdueMinor: 0, openInvoices: 1, canPay: false },
        ]);
      },
    });
    expect(html).toContain('data-testid="family-total-USD"');
    expect(html).toContain('data-testid="family-total-EUR"');
  });

  it("shows an invoice with its lines and no discount reason", () => {
    const html = render(<FamilyInvoice invoiceId={ID} />, {
      seed: (c) => c.setQueryData(fk.familyInvoice(ID), { ...invoice(), schoolId: "sch-1", schoolName: "Sunrise" }),
    });
    expect(html).toContain("Tuition");
    expect(html).toContain("-$50.00");
    expect(html).not.toMatch(/Sibling|Scholarship|Hardship|reason/i);
  });
});
