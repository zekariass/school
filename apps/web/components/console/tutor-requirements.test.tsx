import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { P, visibleSections } from "@/lib/console/permissions";
import { queryKeys } from "@/lib/console/queries";
import { requirementKeys, type Requirement } from "@/lib/console/tutor-requirements";
import { ConsoleProvider } from "./console-context";
import { RequirementRow, TutorRequirementsView } from "./tutor-requirements-view";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/platform/tutor-requirements",
  useRouter: () => ({ replace: () => undefined, push: () => undefined }),
}));

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string) => instant,
}));

const en = messages.en;
const t = en.console.tutorRequirements;

const COUNTRIES = [
  { code: "AA", nameI18n: { en: "Aland" } },
  { code: "BB", nameI18n: { en: "Bland" } },
];

const req = (code: string, sortOrder: number, over: Partial<Requirement> = {}): Requirement => ({
  code,
  name: `Name of ${code}`,
  mandatory: false,
  requiresDocument: true,
  requiredForMinors: false,
  sortOrder,
  validityMonths: null,
  active: true,
  retiredAt: null,
  names: {},
  ...over,
});

function render(ui: React.ReactNode, seed: (client: QueryClient) => void = () => undefined, permissions: string[] = [P.tutorRequirementsManage]) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={en}>
      <QueryClientProvider client={client}>
        <ConsoleProvider permissions={permissions} userId="u-1">
          {ui}
        </ConsoleProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const seeded = (rows: Requirement[]) => (client: QueryClient) => {
  client.setQueryData(queryKeys.countries, COUNTRIES);
  // No country is chosen: the screen opens on the first enabled one.
  client.setQueryData(requirementKeys.list("AA"), rows);
};

describe("the tutor requirements screen", () => {
  it("is nothing for anyone without the permission", () => {
    const html = render(<TutorRequirementsView />, seeded([req("ID", 1)]), [P.tutorsReview, P.settingsManage]);
    expect(html).toContain('data-testid="nothing-here"');
    expect(html).not.toContain(t.title);
  });

  it("lists the first country's requirements in order, with name, document, mandatory and minors switches", () => {
    const html = render(
      <TutorRequirementsView />,
      seeded([
        req("POLICE", 30, { requiredForMinors: true }),
        req("ID", 10, { mandatory: true }),
        req("BIO", 20, { requiresDocument: false }),
      ]),
    );
    expect(html).toContain(t.title);
    expect(html).toContain(t.effect.verified);
    expect(html.indexOf("Name of ID")).toBeLessThan(html.indexOf("Name of BIO"));
    expect(html.indexOf("Name of BIO")).toBeLessThan(html.indexOf("Name of POLICE"));
    expect(html).toContain(t.documentNeeded);
    expect(html).toContain(t.noDocument);
    expect(html).toContain('aria-label="Mandatory: Name of ID"');
    expect(html).toContain('aria-label="Needed before teaching children: Name of POLICE"');
    expect(html).toContain('aria-label="Move Name of BIO up"');
    expect(html).toContain('aria-label="Move Name of BIO down"');
    expect(html).toContain("3 requirements: 1 mandatory, 1 needed before teaching children.");
  });

  it("says what to do for a country without requirements, and offers to add one", () => {
    const html = render(<TutorRequirementsView />, seeded([]));
    expect(html).toContain("has no verification requirements yet");
    expect(html).toContain(t.add.button);
  });

  it("offers adding a requirement and explains validity and retiring", () => {
    const html = render(<TutorRequirementsView />, seeded([req("ID", 10, { mandatory: true })]));
    expect(html).toContain('data-testid="requirement-add"');
    expect(html).toContain(t.effect.validity);
    expect(html).toContain(t.effect.retire);
    expect(html).toContain(t.validity.label);
    expect(html).toContain('aria-label="Retire Name of ID"');
  });

  it("shows a retired requirement apart, with Restore and without switches, and does not count it", () => {
    const html = render(
      <TutorRequirementsView />,
      seeded([req("ID", 10, { mandatory: true }), req("OLD", 20, { mandatory: true, active: false, retiredAt: "2026-12-01T10:00:00Z" })]),
    );
    expect(html).toContain(t.retired.title);
    expect(html).toContain('aria-label="Restore Name of OLD"');
    expect(html).not.toContain('aria-label="Mandatory: Name of OLD"');
    expect(html).not.toContain('aria-label="Retire Name of OLD"');
    expect(html).toContain("1 requirements: 1 mandatory, 0 needed before teaching children.");
    expect(html.indexOf("Name of ID")).toBeLessThan(html.indexOf("Name of OLD"));
  });

  it("shows the validity period of a requirement with a document", () => {
    const html = render(<TutorRequirementsView />, seeded([req("POLICE", 10, { validityMonths: 12 })]));
    expect(html).toMatch(/data-testid="requirement-POLICE-validity"[\s\S]*value="12"/);
  });

  it("opens only for the administrators' permission in the navigation", () => {
    expect(visibleSections(new Set([P.tutorRequirementsManage])).map((s) => s.id)).toEqual(["tutorRequirements"]);
    expect(visibleSections(new Set([P.tutorsReview])).map((s) => s.id)).not.toContain("tutorRequirements");
  });
});

describe("a requirement row", () => {
  const noop = () => undefined;

  it("disables moving up on the first row and down on the last", () => {
    const first = render(<ul><RequirementRow row={req("ID", 1)} position={1} count={2} busy={false} onPatch={noop} onMove={noop} onRetire={noop} /></ul>);
    const up = /<button[^>]*aria-label="Move Name of ID up"[^>]*>/.exec(first)?.[0] ?? "";
    const down = /<button[^>]*aria-label="Move Name of ID down"[^>]*>/.exec(first)?.[0] ?? "";
    expect(up).toContain(`disabled=""`);
    expect(down).not.toContain(`disabled=""`);
    const last = render(<ul><RequirementRow row={req("ID", 1)} position={2} count={2} busy={false} onPatch={noop} onMove={noop} onRetire={noop} /></ul>);
    expect(/<button[^>]*aria-label="Move Name of ID down"[^>]*>/.exec(last)?.[0]).toContain(`disabled=""`);
  });

  it("explains why a requirement without a document cannot be needed before teaching children", () => {
    const html = render(<ul><RequirementRow row={req("BIO", 1, { requiresDocument: false })} position={1} count={1} busy={false} onPatch={noop} onMove={noop} onRetire={noop} /></ul>);
    expect(html).toContain(t.minorsNoDocument);
    expect(/<button[^>]*aria-label="Needed before teaching children: Name of BIO"[^>]*>/.exec(html)?.[0]).toContain(`disabled=""`);
  });

  it("disables everything while a change is being saved", () => {
    const html = render(<ul><RequirementRow row={req("ID", 1)} position={2} count={3} busy onPatch={noop} onMove={noop} onRetire={noop} /></ul>);
    const buttons = html.match(/<button[^>]*>/g) ?? [];
    expect(buttons.length).toBe(5);
    expect(buttons.every((b) => b.includes(`disabled=""`))).toBe(true);
  });
});
