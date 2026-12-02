import { describe, expect, it } from "vitest";
import {
  invoiceCanCancel,
  invoiceTone,
  runCanBillForReal,
  runCanDecide,
  runIsActive,
  runStage,
  scheduleActions,
  structureActions,
  summarizeRun,
  totalsByCurrency,
} from "./view";

describe("invoices", () => {
  it("offers Cancel only for an unpaid ISSUED or OVERDUE invoice", () => {
    expect(invoiceCanCancel({ status: "ISSUED", paidMinor: 0 })).toBe(true);
    expect(invoiceCanCancel({ status: "OVERDUE", paidMinor: 0 })).toBe(true);
    expect(invoiceCanCancel({ status: "ISSUED", paidMinor: 100 })).toBe(false);
    expect(invoiceCanCancel({ status: "PARTIALLY_PAID", paidMinor: 100 })).toBe(false);
    expect(invoiceCanCancel({ status: "PAID", paidMinor: 0 })).toBe(false);
    expect(invoiceCanCancel({ status: "CANCELLED", paidMinor: 0 })).toBe(false);
  });

  it("does not paint an unpaid invoice as an alarm", () => {
    expect(invoiceTone("PAID")).toBe("good");
    expect(invoiceTone("OVERDUE")).toBe("warn");
    expect(["ISSUED", "PARTIALLY_PAID", "VOID", "CANCELLED", "DRAFT"].map((s) => invoiceTone(s as never))).not.toContain("bad");
  });
});

describe("runs", () => {
  const manual = { dryRun: false, trigger: "MANUAL" as const, status: "QUEUED" as const, awaitingApproval: true };

  it("tells the stage of a run", () => {
    expect(runStage({ dryRun: true, status: "DONE", awaitingApproval: false })).toBe("preview");
    expect(runStage(manual)).toBe("awaiting");
    expect(runStage({ ...manual, awaitingApproval: false })).toBe("queued");
    expect(runStage({ ...manual, status: "RUNNING", awaitingApproval: false })).toBe("running");
    expect(runStage({ ...manual, status: "DONE", awaitingApproval: false })).toBe("done");
    expect(runStage({ ...manual, status: "FAILED" })).toBe("failed");
    expect(runStage({ ...manual, status: "CANCELLED" })).toBe("cancelled");
  });

  it("offers Approve and Cancel only to a queued manual run that waits", () => {
    expect(runCanDecide(manual)).toBe(true);
    expect(runCanDecide({ ...manual, awaitingApproval: false })).toBe(false);
    expect(runCanDecide({ ...manual, dryRun: true })).toBe(false);
    expect(runCanDecide({ ...manual, trigger: "SCHEDULE" })).toBe(false);
  });

  it("offers Bill for real on a finished manual dry run", () => {
    expect(runCanBillForReal({ dryRun: true, trigger: "MANUAL", status: "DONE" })).toBe(true);
    expect(runCanBillForReal({ dryRun: false, trigger: "MANUAL", status: "DONE" })).toBe(false);
    expect(runCanBillForReal({ dryRun: true, trigger: "SCHEDULE", status: "DONE" })).toBe(false);
  });

  it("refetches a run until it has finished", () => {
    expect(runIsActive({ status: "QUEUED" })).toBe(true);
    expect(runIsActive({ status: "RUNNING" })).toBe(true);
    expect(runIsActive({ status: "DONE" })).toBe(false);
  });

  it("summarizes the counts", () => {
    expect(summarizeRun({ studentsConsidered: 30, invoicesCreated: 27, invoicesSkipped: 3, exceptionsCount: 2 })).toEqual({
      considered: 30,
      created: 27,
      skipped: 3,
      exceptions: 2,
    });
  });
});

describe("what a schedule and a structure offer", () => {
  it("follows the state", () => {
    expect(scheduleActions("DRAFT")).toEqual(["edit", "activate", "end"]);
    expect(scheduleActions("ACTIVE")).toEqual(["pause", "end"]);
    expect(scheduleActions("PAUSED")).toEqual(["resume", "end"]);
    expect(scheduleActions("ENDED")).toEqual([]);
    expect(structureActions("DRAFT")).toEqual(["edit", "activate"]);
    expect(structureActions("ACTIVE")).toEqual(["archive"]);
    expect(structureActions("ARCHIVED")).toEqual([]);
  });
});

describe("totalsByCurrency", () => {
  it("adds children of one currency and never mixes two", () => {
    const rows = [
      { currencyCode: "USD", outstandingMinor: 1000, overdueMinor: 0, openInvoices: 1 },
      { currencyCode: "EUR", outstandingMinor: 500, overdueMinor: 500, openInvoices: 1 },
      { currencyCode: "USD", outstandingMinor: 250, overdueMinor: 250, openInvoices: 2 },
    ];
    expect(totalsByCurrency(rows)).toEqual([
      { currencyCode: "EUR", outstandingMinor: 500, overdueMinor: 500, openInvoices: 1 },
      { currencyCode: "USD", outstandingMinor: 1250, overdueMinor: 250, openInvoices: 3 },
    ]);
    expect(totalsByCurrency([])).toEqual([]);
  });
});
