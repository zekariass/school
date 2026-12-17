import { describe, expect, it } from "vitest";
import type { ReportType } from "./types";
import { backgroundReportOf, buildParameters, canDownload, daysLeft, formProblem, isActive, pollInterval, progressOf, typedParams } from "./view";

const NOW = Date.parse("2026-12-16T10:00:00Z");

const cashBook: Pick<ReportType, "parameters"> = {
  parameters: [
    { name: "from", kind: "DATE", required: false },
    { name: "to", kind: "DATE", required: false },
    { name: "recorderId", kind: "ID", required: false },
  ],
};
const reconciliation: Pick<ReportType, "parameters"> = {
  parameters: [
    { name: "from", kind: "DATE", required: true },
    { name: "to", kind: "DATE", required: true },
    { name: "providerCode", kind: "CODE", required: false },
  ],
};

describe("polling", () => {
  it("polls while a job is waiting or running and stops when all are over", () => {
    expect(pollInterval([{ status: "COMPLETED" }, { status: "RUNNING" }])).toBe(3_000);
    expect(pollInterval([{ status: "QUEUED" }])).toBe(3_000);
    expect(pollInterval([{ status: "COMPLETED" }, { status: "FAILED" }, { status: "CANCELLED" }, { status: "EXPIRED" }])).toBe(false);
    expect(pollInterval(undefined)).toBe(false);
    expect(isActive({ status: "RUNNING" })).toBe(true);
    expect(isActive({ status: "EXPIRED" })).toBe(false);
  });
});

describe("the file", () => {
  it("is offered only while the API sent it and it has not expired", () => {
    const ready = { status: "COMPLETED", mediaId: "m", expiresAt: "2026-12-20T10:00:00Z" } as const;
    expect(canDownload(ready, NOW)).toBe(true);
    expect(canDownload({ ...ready, mediaId: undefined }, NOW)).toBe(false);
    expect(canDownload({ ...ready, expiresAt: "2026-12-16T09:59:00Z" }, NOW)).toBe(false);
    expect(canDownload({ ...ready, status: "EXPIRED" }, NOW)).toBe(false);
    expect(canDownload({ status: "RUNNING", mediaId: "m", expiresAt: undefined }, NOW)).toBe(false);
  });

  it("counts whole days left, never below zero", () => {
    expect(daysLeft({ expiresAt: "2026-12-23T10:00:00Z" }, NOW)).toBe(7);
    expect(daysLeft({ expiresAt: "2026-12-16T12:00:00Z" }, NOW)).toBe(1);
    expect(daysLeft({ expiresAt: "2026-12-01T00:00:00Z" }, NOW)).toBe(0);
    expect(daysLeft({ expiresAt: undefined }, NOW)).toBeNull();
  });

  it("shows the API's own progress", () => {
    expect(progressOf({ status: "COMPLETED", progressPercent: undefined })).toBe(100);
    expect(progressOf({ status: "RUNNING", progressPercent: 40 })).toBe(40);
    expect(progressOf({ status: "RUNNING", progressPercent: undefined })).toBeNull();
  });
});

describe("the form", () => {
  it("offers dates and years only: ids and codes belong to the screens that start a report with context", () => {
    expect(typedParams(cashBook).map((p) => p.name)).toEqual(["from", "to"]);
    expect(typedParams(reconciliation).map((p) => p.name)).toEqual(["from", "to"]);
  });

  it("sends the typed values that are not blank, trimmed", () => {
    expect(buildParameters(cashBook, { from: " 2026-12-01 ", to: "", recorderId: "x" })).toEqual({ from: "2026-12-01" });
    expect(buildParameters(cashBook, {})).toEqual({});
  });

  it("waits for a required field and for a range that runs forwards", () => {
    expect(formProblem(reconciliation, {})).toBe("missing");
    expect(formProblem(reconciliation, { from: "2026-12-01", to: "" })).toBe("missing");
    expect(formProblem(reconciliation, { from: "2026-12-02", to: "2026-12-01" })).toBe("range");
    expect(formProblem(reconciliation, { from: "2026-12-01", to: "2026-12-01" })).toBeNull();
    expect(formProblem(cashBook, {})).toBeNull();
  });
});

describe("the 413 that points here", () => {
  it("reads the report's code from the problem", () => {
    expect(backgroundReportOf({ code: "fee.report_too_large", backgroundReport: "FEE_ARREARS" })).toBe("FEE_ARREARS");
    expect(backgroundReportOf({ backgroundReport: "<script>" })).toBeNull();
    expect(backgroundReportOf({})).toBeNull();
    expect(backgroundReportOf(null)).toBeNull();
  });
});
