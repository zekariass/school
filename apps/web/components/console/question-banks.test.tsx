import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { P, SECTIONS, visibleSections } from "@/lib/console/permissions";
import { queryKeys } from "@/lib/console/queries";
import { PLATFORM_BANK_SCOPE, exk } from "@/lib/exams/staff/keys";
import type { Bank } from "@/lib/exams/staff/types";
import { ConsoleProvider } from "./console-context";
import { PlatformQuestionBanksView } from "./question-banks-view";
import { SECTION_ICONS, SECTION_TONES } from "./section-icons";

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/platform/question-banks",
  useRouter: () => ({ replace: () => undefined, push: () => undefined }),
}));

const LOCALES = ["en", "am"] as const;
const COUNTRIES = [
  { code: "AA", nameI18n: { en: "Aland", am: "አላንድ" }, languages: [{ code: "en" }] },
  { code: "BB", nameI18n: { en: "Bland" }, languages: [{ code: "en" }, { code: "xx" }] },
];

const bank = (id: string, name: string, over: Partial<Bank> = {}): Bank => ({
  id, platform: true, name, visibility: "SCHOOL", status: "ACTIVE", owned: false, canContribute: true, canManage: true, questionCount: 5, approvedCount: 3,
  createdAt: "2026-12-01T08:00:00Z", ...over,
});

function render(locale: "en" | "am", seed: (client: QueryClient) => void, permissions: string[] = [P.questionBankManage]) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  const errors: string[] = [];
  const html = renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]} timeZone="UTC" onError={(error) => errors.push(error.message)}>
      <QueryClientProvider client={client}>
        <ConsoleProvider permissions={permissions} userId="u-1">
          <PlatformQuestionBanksView />
        </ConsoleProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
  expect(errors).toEqual([]);
  return html;
}

const seeded = (items: Bank[]) => (client: QueryClient) => {
  client.setQueryData(queryKeys.countries, COUNTRIES);
  client.setQueryData(exk.bankList(PLATFORM_BANK_SCOPE), { pages: [{ items, nextCursor: undefined }], pageParams: [undefined] });
};
const count = (html: string, testId: string) => html.split(`data-testid="${testId}"`).length - 1;

describe("the platform console's question bank section", () => {
  it("is a section with an icon and a tone, offered only to holders of platform.questionbank.manage", () => {
    const section = SECTIONS.find((s) => s.id === "questionBanks");
    expect(section?.href).toBe("/platform/question-banks");
    expect(SECTION_ICONS.questionBanks).toBeDefined();
    expect(SECTION_TONES.questionBanks).toBeTruthy();
    expect(visibleSections(new Set([P.questionBankManage])).map((s) => s.id)).toContain("questionBanks");
    expect(visibleSections(new Set([P.curriculumManage, P.settingsManage])).map((s) => s.id)).not.toContain("questionBanks");
  });

  it("has its words in both languages", () => {
    for (const locale of LOCALES) {
      const words = messages[locale].console;
      expect(words.nav.questionBanks).toBeTruthy();
      expect(words.overview.questionBanks).toBeTruthy();
      expect(Object.keys(words.questionBanks).length).toBeGreaterThan(10);
    }
  });
});

describe.each(LOCALES)("the list of platform banks in %s", (locale) => {
  it("is nothing for anyone without the permission", () => {
    const html = render(locale, seeded([bank("b1", "National practice")]), [P.curriculumManage]);
    expect(count(html, "nothing-here")).toBe(1);
    expect(html).not.toContain("National practice");
  });

  it("lists every bank with the audience it is meant for, and a way to add one", () => {
    const html = render(
      locale,
      seeded([
        bank("b1", "Open bank"),
        bank("b2", "Country bank", { countryCode: "AA" }),
        bank("b3", "System bank", { countryCode: "BB", educationSystemId: "00000000-0000-0000-0000-000000000001" }),
        bank("b4", "Old bank", { status: "ARCHIVED" }),
      ]),
    );
    expect(count(html, "platform-bank-row")).toBe(4);
    for (const name of ["Open bank", "Country bank", "System bank", "Old bank"]) expect(html).toContain(name);
    expect(count(html, "platform-bank-new")).toBe(1);
    if (locale === "en") {
      expect(html).toContain("Aland");
      expect(html).toContain("Bland");
      expect(html).toContain("Every country");
    }
    // a school's tools are not offered here
    expect(count(html, "bank-copy")).toBe(0);
  });

  it("says plainly when there is no bank yet", () => {
    const html = render(locale, seeded([]));
    expect(count(html, "platform-bank-row")).toBe(0);
    expect(html).toContain("platform-question-banks");
  });
});
