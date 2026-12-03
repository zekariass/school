import { parseMoney } from "./money";
import type { InvoiceStatus, ManualPaymentMethod, ManualPaymentRequest, ManualPaymentStatus } from "./queries";

/**
 * The pure rules of the money screens (M31b). Nothing here computes what is owed or how money is allocated: amounts,
 * balances, allocations and credits come from the API, and the API refuses what does not fit. These helpers only turn what a
 * person typed into a request and say which buttons the state of a record offers.
 */

/** The statuses in which an invoice still asks for money (the API refuses a payment on any other). */
const OPEN_INVOICE: ReadonlySet<InvoiceStatus> = new Set<InvoiceStatus>(["ISSUED", "PARTIALLY_PAID", "OVERDUE"]);

export const invoiceTakesPayment = (status: InvoiceStatus) => OPEN_INVOICE.has(status);

export type PaymentAction = "verify" | "reject" | "void";

/**
 * The decisions a recorded payment's state offers. Who may take them, and that it must be a person other than the recorder,
 * is the API's rule: it is never derived here.
 */
export function manualPaymentActions(status: ManualPaymentStatus): PaymentAction[] {
  if (status === "PENDING") return ["verify", "reject"];
  if (status === "VERIFIED") return ["void"];
  return [];
}

export interface RecordForm {
  invoiceId: string;
  method: ManualPaymentMethod;
  amount: string;
  receivedOn: string;
  reference: string;
  allowCredit: boolean;
}

export const emptyRecordForm = (today: string, invoiceId = ""): RecordForm => ({
  invoiceId,
  method: "CASH",
  amount: "",
  receivedOn: today,
  reference: "",
  allowCredit: false,
});

export type RecordErrors = Partial<Record<"amount" | "receivedOn" | "reference", "required" | "amount" | "date" | "future" | "tooLong">>;

/** The API's own limit on a cheque or slip number. */
export const REFERENCE_MAX = 60;

/**
 * The request for the typed form, or what to show beside the fields. `currency` is the school's (the API records in it and
 * never takes one from the client). Whether the amount fits what the student owes is the API's decision
 * (`fee.amount_exceeds_balance`), not checked here.
 */
export function buildRecordRequest(
  form: RecordForm,
  { studentId, currency, today }: { studentId: string; currency: string; today: string },
): { request: ManualPaymentRequest; errors: null } | { request: null; errors: RecordErrors } {
  const errors: RecordErrors = {};
  const amountMinor = parseMoney(form.amount, currency);
  if (form.amount.trim() === "") errors.amount = "required";
  else if (amountMinor === null || amountMinor <= 0) errors.amount = "amount";
  if (!/^\d{4}-\d{2}-\d{2}$/.test(form.receivedOn)) errors.receivedOn = "date";
  else if (form.receivedOn > today) errors.receivedOn = "future";
  // A cash payment has no cheque or slip number: whatever was typed before switching to cash is not sent.
  const reference = form.method === "CASH" ? "" : form.reference.trim();
  if (reference.length > REFERENCE_MAX) errors.reference = "tooLong";
  if (Object.keys(errors).length > 0 || amountMinor === null) return { request: null, errors };
  return {
    request: {
      studentId,
      ...(form.invoiceId ? { invoiceId: form.invoiceId } : {}),
      method: form.method,
      amountMinor,
      receivedOn: form.receivedOn,
      ...(reference ? { reference } : {}),
      allowCredit: form.allowCredit,
    },
    errors: null,
  };
}
