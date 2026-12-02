import type { ChildBalance, Invoice, InvoiceStatus, Run, Schedule, FeeStructure } from "./queries";

/**
 * How the fee screens present what the API sent. Pure, so each rule has a test. The buttons these helpers offer follow the
 * state of the record (an invoice that was paid cannot be cancelled); who may press them, and the two-person rule, are the
 * API's: its refusals are shown as it words them.
 */

export type Tone = "neutral" | "good" | "warn" | "bad";

/** The colour family of an invoice status (a soft badge; never red for an invoice that is merely unpaid). */
export function invoiceTone(status: InvoiceStatus): Tone {
  switch (status) {
    case "PAID":
      return "good";
    case "PARTIALLY_PAID":
    case "ISSUED":
      return "neutral";
    case "OVERDUE":
      return "warn";
    default:
      return "neutral";
  }
}

/** Cancel is offered for an ISSUED or OVERDUE invoice nothing was paid on (the API refuses anything else with 409). */
export function invoiceCanCancel(invoice: Pick<Invoice, "status" | "paidMinor">): boolean {
  return (invoice.status === "ISSUED" || invoice.status === "OVERDUE") && invoice.paidMinor === 0;
}

export interface RunSummary {
  considered: number;
  created: number;
  skipped: number;
  exceptions: number;
}

/** The four counts of a run, as the tiles show them (a dry run's "created" is what a real run would bill). */
export function summarizeRun(run: Pick<Run, "studentsConsidered" | "invoicesCreated" | "invoicesSkipped" | "exceptionsCount">): RunSummary {
  return {
    considered: run.studentsConsidered,
    created: run.invoicesCreated,
    skipped: run.invoicesSkipped,
    exceptions: run.exceptionsCount,
  };
}

export type RunStage = "preview" | "awaiting" | "queued" | "running" | "done" | "failed" | "cancelled";

/** The stage of a run in plain terms. */
export function runStage(run: Pick<Run, "dryRun" | "status" | "awaitingApproval">): RunStage {
  if (run.status === "CANCELLED") return "cancelled";
  if (run.status === "FAILED") return "failed";
  if (run.dryRun) return "preview";
  if (run.awaitingApproval) return "awaiting";
  if (run.status === "QUEUED") return "queued";
  if (run.status === "RUNNING") return "running";
  return "done";
}

/** A run that is still moving is refetched until it finishes. */
export function runIsActive(run: Pick<Run, "status">): boolean {
  return run.status === "QUEUED" || run.status === "RUNNING";
}

/** A queued real manual run waits for somebody to approve it (a second person unless the school allows one). */
export function runCanDecide(run: Pick<Run, "dryRun" | "trigger" | "status" | "awaitingApproval">): boolean {
  return !run.dryRun && run.trigger === "MANUAL" && run.status === "QUEUED" && run.awaitingApproval;
}

/** A finished dry run offers "Bill for real" (the API insists on a dry run at most 24 hours old and says so). */
export function runCanBillForReal(run: Pick<Run, "dryRun" | "trigger" | "status">): boolean {
  return run.dryRun && run.trigger === "MANUAL" && run.status === "DONE";
}

export type ScheduleAction = "edit" | "activate" | "pause" | "resume" | "end";

/** The actions a schedule offers in its state. Activate is by a second person: the API says so when it is the creator. */
export function scheduleActions(status: Schedule["status"]): ScheduleAction[] {
  switch (status) {
    case "DRAFT":
      return ["edit", "activate", "end"];
    case "ACTIVE":
      return ["pause", "end"];
    case "PAUSED":
      return ["resume", "end"];
    default:
      return [];
  }
}

export type StructureAction = "edit" | "activate" | "archive";

export function structureActions(status: FeeStructure["status"]): StructureAction[] {
  switch (status) {
    case "DRAFT":
      return ["edit", "activate"];
    case "ACTIVE":
      return ["archive"];
    default:
      return [];
  }
}

export interface CurrencyTotals {
  currencyCode: string;
  outstandingMinor: number;
  overdueMinor: number;
  openInvoices: number;
}

/**
 * What a family owes in total, one line per currency: money of different currencies (children at schools in different
 * countries) is never added together.
 */
export function totalsByCurrency(balances: readonly Pick<ChildBalance, "currencyCode" | "outstandingMinor" | "overdueMinor" | "openInvoices">[]): CurrencyTotals[] {
  const byCode = new Map<string, CurrencyTotals>();
  for (const balance of balances) {
    const row = byCode.get(balance.currencyCode) ?? { currencyCode: balance.currencyCode, outstandingMinor: 0, overdueMinor: 0, openInvoices: 0 };
    row.outstandingMinor += balance.outstandingMinor;
    row.overdueMinor += balance.overdueMinor;
    row.openInvoices += balance.openInvoices;
    byCode.set(balance.currencyCode, row);
  }
  return [...byCode.values()].sort((a, b) => a.currencyCode.localeCompare(b.currencyCode));
}

/** A guardian's balance line is shown calmly: overdue is noted in words, never as an alarm (the notices are never shaming, M31a step 4). */
export function balanceHasOverdue(balance: Pick<ChildBalance, "overdueMinor">): boolean {
  return balance.overdueMinor > 0;
}
