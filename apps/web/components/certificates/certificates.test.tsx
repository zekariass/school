import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { messages } from "@school/i18n";
import { ck } from "@/lib/certificates/queries";
import { buildCertificateTextTable } from "@/lib/certificates/text-table";
import { pk } from "@/lib/points/queries";
import { ClassCertificatesView } from "./class-certificates";
import { CertificatePrint } from "./certificate-print";
import { CertificatesTab } from "./certificates-tab";
import { CertificateTextsProvider } from "./texts-provider";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  useRouter: () => ({ back: () => undefined, replace: () => undefined, push: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({
  MediaImage: ({ variant }: { variant: string }) => <span data-picture data-variant={variant} />,
}));
vi.mock("@/components/school/school-context", () => ({
  useSchool: () => ({ school: { id: "s1", slug: "sunrise", name: "Sunrise School", timezone: "Africa/Addis_Ababa", country: { languageCodes: ["en", "am"] } }, permissions: new Set<string>(["school.points.manage"]) }),
}));

const table = buildCertificateTextTable();

/** A test may replace the templates query's answer (a failure that no seeded cache can show). */
const forced = vi.hoisted(() => ({ templates: null as unknown }));
vi.mock("./use-certificates", async (importOriginal) => {
  const original = await importOriginal<typeof import("./use-certificates")>();
  return { ...original, useTemplates: () => (forced.templates ?? original.useTemplates()) as ReturnType<typeof original.useTemplates> };
});

function cert(studentId: string, studentName: string) {
  return {
    studentId,
    studentName,
    awardedAt: "2026-12-12T21:30:00Z",
    language: "en",
    languages: ["en", "am"],
    badge: { id: "b1", name: "Reading Champion", names: {}, descriptions: {} },
    school: { id: "s1", name: "Sunrise School", logoMediaId: "logo-1", timeZone: "Africa/Addis_Ababa", calendarCode: "GREGORIAN" },
    template: {
      design: "CLASSIC",
      palette: "GRAPE",
      pageSize: "A4",
      orientation: "LANDSCAPE",
      texts: {},
      options: { showLogo: true, showSchoolName: true, showBadgeIcon: true, showBadgeDescription: false, showDate: true },
      backgroundMediaId: "bg-1",
      signatures: [],
    },
    badgeId: "b1",
  };
}

function render(node: React.ReactNode, seed: (client: QueryClient) => void) {
  const client = new QueryClient();
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <CertificateTextsProvider table={table}>{node}</CertificateTextsProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the print page of one certificate", () => {
  const seed = (client: QueryClient) => client.setQueryData(ck.view("s1", "st1", "b1", undefined), { ...cert("st1", "Abebe Kebede"), languages: ["en", "am"] });

  it("draws the certificate with its page size for the printer, a language picker and a Print button that waits for the pictures", () => {
    const html = render(<CertificatePrint schoolId="s1" studentId="st1" badgeId="b1" />, seed);
    expect(html).toContain("Abebe Kebede");
    expect(html).toContain("Awarded on December 13, 2026");
    expect(html).toContain("@page{size:A4 landscape;margin:0}");
    expect(html).toContain('data-testid="certificate-print"');
    expect(html).toMatch(/data-testid="certificate-print"[^>]*disabled|disabled[^>]*data-testid="certificate-print"/);
    expect(html).toContain("Language of the certificate");
    // pictures at print size
    expect(html).toContain('data-variant="LARGE"');
  });

  it("hides the page's own controls when printing and prints the sheet unscaled", () => {
    const html = render(<CertificatePrint schoolId="s1" studentId="st1" badgeId="b1" />, seed);
    expect(html).toContain("print:hidden");
    expect(html).toContain("@media print{.cert-fit{height:auto!important");
    expect(html).toContain("transform:none!important");
  });

  it("offers no language picker when the school has one language", () => {
    const html = render(<CertificatePrint schoolId="s1" studentId="st1" badgeId="b1" />, (client) => client.setQueryData(ck.view("s1", "st1", "b1", undefined), { ...cert("st1", "Abebe Kebede"), languages: ["en"] }));
    expect(html).not.toContain("Language of the certificate");
  });
});

describe("the class sheet", () => {
  function seedSheet(client: QueryClient, over: { truncated?: boolean; certificates?: ReturnType<typeof cert>[] } = {}) {
    client.setQueryData(pk.badges("s1"), [{ id: "b1", name: "Reading Champion", code: "READ", criteria: {}, criteriaType: "MANUAL", names: {}, descriptions: {} }]);
    client.setQueryData(ck.sheet("s1", "c1", "b1", undefined), {
      classId: "c1",
      badgeId: "b1",
      language: "en",
      languages: ["en", "am"],
      truncated: over.truncated ?? false,
      certificates: over.certificates ?? [cert("st1", "Abebe Kebede"), cert("st2", "Hana Negese")],
    });
  }

  it("lists the holders, all ticked, and keeps one certificate per student in the pages that are printed", () => {
    const html = render(<ClassCertificatesView classId="c1" badgeId="b1" />, seedSheet);
    expect(html).toContain("2 students hold this badge");
    expect(html.match(/type="checkbox"[^>]*checked/g)).toHaveLength(2);
    const pages = html.slice(html.indexOf('data-testid="certificate-pages"'));
    expect(pages.match(/class="cert"/g)).toHaveLength(2);
    expect(pages).toContain("Hana Negese");
    expect(html).toContain("print:block");
    // the button waits for the pictures of every chosen certificate
    expect(html).toContain("Getting the pictures ready");
  });

  it("says when more students hold the badge than the sheet holds", () => {
    const html = render(<ClassCertificatesView classId="c1" badgeId="b1" />, (client) => seedSheet(client, { truncated: true }));
    expect(html).toContain('data-testid="certificates-truncated"');
  });

  it("says that nobody holds the badge", () => {
    const html = render(<ClassCertificatesView classId="c1" badgeId="b1" />, (client) => seedSheet(client, { certificates: [] }));
    expect(html).toContain("Nobody in this class holds this badge yet.");
    expect(html).not.toContain('data-testid="certificate-pages"');
  });

  it("shows only the badge picker until a badge is chosen", () => {
    const html = render(<ClassCertificatesView classId="c1" badgeId={undefined} />, seedSheet);
    expect(html).toContain("Choose a badge");
    expect(html).not.toContain('data-testid="certificate-pages"');
  });
});

describe("the Certificates tab", () => {
  it("shows the feature-off notice when the school has not switched certificates on", async () => {
    const { ApiRequestError } = await import("@/lib/api-error");
    const problem = { type: "about:blank", title: "Forbidden", status: 403, code: "certificate.feature_disabled", detail: "off" };
    forced.templates = { isError: true, isPending: false, error: new ApiRequestError(403, problem as never) };
    try {
      const html = render(<CertificatesTab />, () => undefined);
      expect(html).toContain("Certificates are not switched on for your school.");
      expect(html).not.toContain("New template");
    } finally {
      forced.templates = null;
    }
  });

  it("offers an empty school the built-in design and a way to make its own template", () => {
    const html = render(<CertificatesTab />, (client) => {
      client.setQueryData(ck.templates("s1"), []);
      client.setQueryData(ck.art("s1"), []);
    });
    expect(html).toContain("Certificates already print with the built-in design");
    expect(html).toContain("New template");
    expect(html).toContain("No pictures yet.");
    expect(html).toContain('data-testid="certificates-families"');
  });
});
