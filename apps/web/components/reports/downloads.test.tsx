import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { rk } from "@/lib/reports/queries";
import type { ReportJob, ReportScope, ReportType } from "@/lib/reports/types";
import { DownloadsPanel } from "./downloads-panel";

vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useFormatInstant: () => (instant: string | Date) => String(instant),
}));

const SCOPE: ReportScope = { kind: "school", schoolId: "sch-1" };

const TYPES: ReportType[] = [
  { type: "FEE_ARREARS", scope: "SCHOOL", parameters: [] },
  { type: "FEE_CASH_BOOK", scope: "SCHOOL", parameters: [{ name: "from", kind: "DATE", required: false }, { name: "recorderId", kind: "ID", required: false }] },
];

const job = (patch: Partial<ReportJob>): ReportJob => ({
  id: "job-1",
  scope: "SCHOOL",
  schoolId: "sch-1",
  type: "FEE_ARREARS",
  status: "COMPLETED",
  parameters: {},
  rowsWritten: 120,
  cancelRequested: false,
  createdAt: "2026-12-16T08:00:00Z",
  ...patch,
});

function show(jobs: ReportJob[] | null, types: ReportType[] = TYPES) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  client.setQueryData(rk.types(SCOPE), types);
  if (jobs) client.setQueryData(rk.jobs(SCOPE), { items: jobs });
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <DownloadsPanel scope={SCOPE} />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const FUTURE = new Date(Date.now() + 5 * 86_400_000).toISOString();

describe("the Downloads panel", () => {
  it("offers the reports the API listed and nothing else", () => {
    const html = show([]);
    expect(html).toContain(messages.en.reports.new.title);
    expect(html).toContain(messages.en.reports.new.start);
    expect(html).toContain(messages.en.reports.jobs.empty);
    expect(html).toContain(messages.en.reports.privacyNote);
  });

  it("says so when the person may prepare no report", () => {
    const html = show([], []);
    expect(html).toContain(messages.en.reports.new.none);
    expect(html).not.toContain(messages.en.reports.new.start);
  });

  it("shows a ready file with its expiry and a download button", () => {
    const html = show([job({ mediaId: "media-1", expiresAt: FUTURE, fileName: "fee-arrears.csv" })]);
    expect(html).toContain(messages.en.reports.types.FEE_ARREARS);
    expect(html).toContain(messages.en.reports.jobs.status.COMPLETED);
    expect(html).toContain(messages.en.reports.jobs.download);
    expect(html).toContain(messages.en.reports.jobs.deleteFile);
    expect(html).not.toContain(messages.en.reports.jobs.cancel + "<");
  });

  it("offers no download for a file that is gone, and cancel only while it is waiting or running", () => {
    const expired = show([job({ status: "EXPIRED" })]);
    expect(expired).not.toContain(`>${messages.en.reports.jobs.download}<`);
    expect(expired).toContain(messages.en.reports.jobs.expired);
    const running = show([job({ status: "RUNNING", rowsWritten: 500, progressPercent: 40, rowsTotal: 1250 })]);
    expect(running).toContain(messages.en.reports.jobs.cancel);
    expect(running).not.toContain(messages.en.reports.jobs.remove);
    expect(running).toContain("40%");
    const stopping = show([job({ status: "RUNNING", cancelRequested: true })]);
    expect(stopping).toContain(messages.en.reports.jobs.cancelling);
    expect(stopping).not.toContain(`>${messages.en.reports.jobs.cancel}<`);
  });

  it("shows a failure in the API's words", () => {
    const html = show([job({ status: "FAILED", failureCode: "report.access_lost", failureMessage: "You no longer have access to this report." })]);
    expect(html).toContain("You no longer have access to this report.");
    expect(html).toContain(messages.en.reports.jobs.status.FAILED);
  });

  it("names a report type the catalog does not know by its code", () => {
    const html = show([job({ type: "NEW_REPORT_OF_A_MODULE" })], [{ type: "NEW_REPORT_OF_A_MODULE", scope: "SCHOOL", parameters: [] }]);
    expect(html).toContain("NEW_REPORT_OF_A_MODULE");
  });
});
