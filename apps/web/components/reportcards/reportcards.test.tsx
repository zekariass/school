import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { rk, type DocumentCapabilities, type MyDocument, type SchoolDocument } from "@/lib/reportcards/queries";
import { SchoolDocuments } from "./family-documents";
import { IssueResult } from "./issue-view";
import { DocumentRow } from "./registry-view";
import { ReportCardsView } from "./report-cards-view";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children }: { href: string; children: React.ReactNode }) => <a href={href}>{children}</a>,
  usePathname: () => "/s/sunrise/report-cards",
}));
vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useFormatInstant: () => (instant: string | Date) => String(instant),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: {} as never };

function render(ui: React.ReactNode, seed?: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={["school.reportcards.issue"]} isTeacher={false} isStaff>
          {ui}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const caps: DocumentCapabilities = { enabled: true, canIssue: true, canSign: true, canRead: true, readyToIssue: true, languages: ["en"] };
const transcript: SchoolDocument = {
  id: "d1",
  documentType: "TRANSCRIPT",
  status: "PENDING_SIGNATURE",
  serialNo: "TR-000001",
  purpose: "TRANSFER",
  studentId: "s1",
  studentName: "Student One",
  language: "en",
  preparedAt: "2026-12-01T08:00:00Z",
  preparedByMe: true,
  can: { open: false, preview: true, sign: false, cancel: true, replace: false, revoke: false, printData: false },
};

describe("the staff page", () => {
  it("says so while the school has report cards off", () => {
    const html = render(<ReportCardsView />, (c) => c.setQueryData(rk.capabilities("sch-1"), { ...caps, enabled: false }));
    expect(html).toContain("not switched on");
    expect(html).not.toContain("transcript-new");
  });

  it("offers nothing to prepare while the server cannot issue", () => {
    const html = render(<ReportCardsView />, (c) => c.setQueryData(rk.capabilities("sch-1"), { ...caps, readyToIssue: false }));
    expect(html).toContain("cannot be issued on this server");
    expect(html).not.toContain("transcript-new");
    expect(html).toContain("documents-view-issue");
  });

  it("does not let the preparer sign", () => {
    const html = render(<DocumentRow doc={transcript} caps={caps} onAction={() => undefined} />);
    expect(html).toContain("another person must sign");
    expect(html).not.toContain('data-testid="document-sign"');
    expect(html).toContain('data-testid="document-preview"');
    expect(html).not.toContain('data-testid="document-download"');
  });

  it("offers the buttons the document's can names, and no other", () => {
    const can = { open: true, preview: false, sign: false, cancel: false, replace: true, revoke: false, printData: false };
    const html = render(<DocumentRow doc={{ ...transcript, status: "ISSUED", mediaId: "m1", can }} caps={caps} onAction={() => undefined} />);
    expect([...html.matchAll(/data-testid="document-(?!d1)([a-z-]+)"/g)].map((m) => m[1])).toEqual(["download", "replace"]);
  });

  it("names the students of a class run from the roster", () => {
    const html = render(
      <IssueResult
        result={{ items: [{ studentId: "s1", outcome: "ISSUED" }, { studentId: "s2", outcome: "NO_PUBLISHED_RESULT" }] }}
        names={new Map([["s1", "Student One"]])}
      />,
    );
    expect(html).toContain("Student One");
    expect(html).toContain("A student");
    expect(html).toContain("No published result: 1");
  });
});

describe("the family list", () => {
  const mine: MyDocument = { id: "d2", documentType: "REPORT_CARD", periodName: "Term 1", className: "Grade 5", issuedOn: "2026-12-01", mediaId: "media-secret" };

  it("shows the issued documents with a download button and no link of its own", () => {
    const html = render(<SchoolDocuments schoolId="sch-1" schoolName="Sunrise" studentId={undefined} />, (c) => {
      c.setQueryData(rk.mine("sch-1", "self"), [mine]);
      c.setQueryData(rk.myRequests("sch-1", "self"), []);
    });
    expect(html).toContain("Report card · Term 1 · Grade 5");
    expect(html).toContain("Download PDF");
    expect(html).toContain("request-transcript-sch-1");
    expect(html).not.toContain("media-secret");
    expect(html).not.toContain("href=");
  });

  it("offers no second request while one is open", () => {
    const html = render(<SchoolDocuments schoolId="sch-1" schoolName="Sunrise" studentId="s1" />, (c) => {
      c.setQueryData(rk.mine("sch-1", "s1"), []);
      c.setQueryData(rk.myRequests("sch-1", "s1"), [{ id: "r1", studentId: "s1", purpose: "TRANSFER", status: "OPEN", requestedAt: "2026-12-01T08:00:00Z" }]);
    });
    expect(html).toContain("already waiting");
    expect(html).not.toContain("request-transcript-sch-1");
  });
});
