import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { messages } from "@school/i18n";
import { pk } from "@/lib/points/queries";
import { StudentPointsView } from "./student-points-view";

vi.mock("@/components/calendar-preference", () => ({ useFormatInstant: () => (instant: string) => `at ${instant}` }));
vi.mock("@/i18n/navigation", () => ({ Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => <a href={href} {...rest}>{children}</a> }));
vi.mock("./home-award-sheet", () => ({ HomeAwardButton: () => null }));

function render(certificatesAvailable: boolean, only?: "badges") {
  const client = new QueryClient();
  client.setQueryData(pk.student("s1", "st1"), {
    studentId: "st1",
    displayName: "Abel Tadesse",
    certificatesAvailable,
    school: { total: 3, categories: [] },
    badges: [{ badgeId: "b1", code: "READ", name: "Reading Champion", awardedAt: "2026-12-12T09:00:00Z" }],
  });
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <StudentPointsView schoolId="s1" studentId="st1" audience="student" only={only} />
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("the certificate link of an earned badge", () => {
  it("is shown for every badge when the API says the caller may print this student's certificates, with ids only in the address", () => {
    const html = render(true, "badges");
    expect(html).toContain('data-testid="badge-certificate"');
    expect(html).toContain('href="/certificates/s1/st1/b1"');
    expect(html).toContain("Certificate for the badge Reading Champion");
  });

  it("is not shown when the API does not allow it (the feature is off, or families may not print)", () => {
    const html = render(false, "badges");
    expect(html).toContain("Reading Champion");
    expect(html).not.toContain("badge-certificate");
    expect(html).not.toContain("/certificates/");
  });
});
