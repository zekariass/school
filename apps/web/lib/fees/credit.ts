import { parseMoney } from "./money";
import { REFERENCE_MAX } from "./payments";
import type {
  CreditApplicationRequest,
  CreditApplicationStatus,
  CreditBalance,
  CreditRejectionReason,
  CreditReturnMethod,
  CreditReturnRequest,
  CreditReturnStatus,
  CreditVoidReason,
} from "./queries";

/**
 * The pure rules of a student's credit in use (D47). As with the other money screens, nothing here computes a balance, what is
 * free or what is open: those are the API's numbers, and the API refuses what does not fit. These helpers turn what a person
 * typed into a request and say which buttons the state of a record offers.
 */

/** The two things that can happen to a credit: it pays an invoice, or it goes back to the family. */
export type CreditFlow = "application" | "return";

export type CreditAction = "approve" | "verify" | "reject" | "void";

/** The decisions a use's state offers. Who may take them (and that it is a second person) is the API's rule. */
export function applicationActions(status: CreditApplicationStatus): CreditAction[] {
  if (status === "PENDING") return ["approve", "reject"];
  return status === "APPLIED" ? ["void"] : [];
}

export function returnActions(status: CreditReturnStatus): CreditAction[] {
  if (status === "PENDING") return ["verify", "reject"];
  return status === "VERIFIED" ? ["void"] : [];
}

/** The reason codes that make sense for each flow (the API takes one list for both). */
export const CREDIT_REJECTIONS: Record<CreditFlow, readonly CreditRejectionReason[]> = {
  application: ["WRONG_AMOUNT", "WRONG_STUDENT", "WRONG_INVOICE", "DUPLICATE", "OTHER"],
  return: ["WRONG_AMOUNT", "WRONG_STUDENT", "NOT_RETURNED", "DUPLICATE", "OTHER"],
};

export const CREDIT_VOIDS: Record<CreditFlow, readonly CreditVoidReason[]> = {
  application: ["ERROR", "DUPLICATE", "WRONG_STUDENT", "WRONG_INVOICE", "OTHER"],
  return: ["ERROR", "DUPLICATE", "WRONG_STUDENT", "TRANSFER_FAILED", "OTHER"],
};

/** The balances out of which a request can be made: the API's `availableMinor` above zero (the balance when it sends none). */
export const freeBalances = (balances: readonly CreditBalance[]): CreditBalance[] =>
  balances.filter((balance) => (balance.availableMinor ?? balance.balanceMinor) > 0);

export interface UseForm {
  invoiceId: string;
  amount: string;
}

export type UseErrors = Partial<Record<"invoiceId" | "amount", "invoice" | "required" | "amount">>;

/** The request to pay an invoice from the credit. `currency` is the invoice's; the request carries none. */
export function buildUseRequest(
  form: UseForm,
  { studentId, currency }: { studentId: string; currency: string | undefined },
): { request: CreditApplicationRequest; errors: null } | { request: null; errors: UseErrors } {
  if (!form.invoiceId || !currency) return { request: null, errors: { invoiceId: "invoice" } };
  if (form.amount.trim() === "") return { request: null, errors: { amount: "required" } };
  const amountMinor = parseMoney(form.amount, currency);
  if (amountMinor === null || amountMinor <= 0) return { request: null, errors: { amount: "amount" } };
  return { request: { studentId, invoiceId: form.invoiceId, amountMinor }, errors: null };
}

export interface ReturnForm {
  method: CreditReturnMethod;
  amount: string;
  returnedOn: string;
  reference: string;
}

export const emptyReturnForm = (today: string): ReturnForm => ({ method: "MOBILE_MONEY", amount: "", returnedOn: today, reference: "" });

export type ReturnErrors = Partial<Record<"amount" | "returnedOn" | "reference", "required" | "amount" | "date" | "future" | "tooLong">>;

/** The record of money handed back. `currency` is the school's; a reference is required unless it was cash. */
export function buildReturnRequest(
  form: ReturnForm,
  { studentId, currency, today }: { studentId: string; currency: string; today: string },
): { request: CreditReturnRequest; errors: null } | { request: null; errors: ReturnErrors } {
  const errors: ReturnErrors = {};
  const amountMinor = parseMoney(form.amount, currency);
  if (form.amount.trim() === "") errors.amount = "required";
  else if (amountMinor === null || amountMinor <= 0) errors.amount = "amount";
  if (!/^\d{4}-\d{2}-\d{2}$/.test(form.returnedOn)) errors.returnedOn = "date";
  else if (form.returnedOn > today) errors.returnedOn = "future";
  const reference = form.reference.trim();
  if (reference.length > REFERENCE_MAX) errors.reference = "tooLong";
  else if (!reference && form.method !== "CASH") errors.reference = "required";
  if (Object.keys(errors).length > 0 || amountMinor === null) return { request: null, errors };
  return {
    request: { studentId, method: form.method, amountMinor, returnedOn: form.returnedOn, ...(reference ? { reference } : {}) },
    errors: null,
  };
}
