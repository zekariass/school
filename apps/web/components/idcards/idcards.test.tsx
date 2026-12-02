import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { StudentCard } from "@/components/school/student-detail";
import { SchoolProvider } from "@/components/school/school-context";
import { ApiRequestError } from "@/lib/api-error";
import { sheetFromBatch, type CardSheet } from "@/lib/idcards/cards";
import { card, format, template } from "@/lib/idcards/fixtures";
import { ik } from "@/lib/idcards/queries";
import { sk } from "@/lib/school/queries";
import { CardsList } from "./cards-list";
import { ChildIdCards, MyIdCards, TransferredNotice } from "./family-cards";
import { IdCardPanel } from "./id-card-panel";
import { IdCardPrint } from "./id-card-print";
import { IdCardsView } from "./id-cards-view";
import { IssuedIdCardsProvider } from "./issued-id-cards-context";
import { StudentNumbersView } from "./student-numbers-view";

vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => `on ${date ?? ""}`,
  useFormatInstant: () => (instant: string | Date) => `at ${String(instant)}`,
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({
  MediaImage: ({ alt, variant }: { alt: string; variant: string }) => (
    <span data-picture data-variant={variant}>
      {alt}
    </span>
  ),
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/s/sunrise/id-cards/print",
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise Primary", timezone: "Africa/Nairobi", country: {} as never };
const MANAGE = ["school.idcards.manage"];

function render(ui: React.ReactNode, opts: { seed?: (client: QueryClient) => void; permissions?: string[]; sheet?: CardSheet | null } = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  opts.seed?.(client);
  const html = renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={opts.permissions ?? MANAGE} isTeacher={false} isStaff={false}>
          <IssuedIdCardsProvider initial={opts.sheet ?? null}>{ui}</IssuedIdCardsProvider>
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
  return html.replace(/&#x27;/g, "'");
}

const cardCount = (html: string): number => (html.match(/data-testid="id-card"/g) ?? []).length;
const pages = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: null }], pageParams: [undefined] });
const problem = (status: number, code: string) => new ApiRequestError(status, { type: "x", title: "t", status, code } as never);

describe("the print page of ID cards", () => {
  const twelve = sheetFromBatch(
    {
      items: Array.from({ length: 12 }, (_, i) => ({ card: card({ id: `c${i}`, displayName: `Student ${i}`, cardNo: `ID-0000${i}` }), qrPayload: `token-${i}`, studentId: `s${i}` })),
      skipped: [{ reason: "ALREADY_ISSUED", studentId: "x" }],
    },
    { title: "Grade 4A", backPath: "/s/sunrise/id-cards" },
  );
  const seed = (client: QueryClient) => client.setQueryData(ik.templates(SCHOOL.id), [template()]);

  it("lays the cards out ten to an A4 page, each with its QR, name and the template's lines", () => {
    const html = render(<IdCardPrint />, { sheet: twelve, seed });
    expect(cardCount(html)).toBe(12);
    expect(html.match(/aria-label="Page \d"/g)).toHaveLength(2);
    expect(html).toContain("QR code of the ID card of Student 3");
    expect(html).toContain("Student 3");
    expect(html).toContain("AAS/26/00001-4");
    expect(html).toContain("on 2027-12-01");
    expect(html).toContain("Sunrise Primary");
    expect(html).toContain("1 student already had a card");
    // The card number is not a line of this template.
    expect(html).not.toContain("ID-00003");
  });
  it("prints only what the template chooses and never a QR for a card that has none", () => {
    const plain = sheetFromBatch({ items: [{ card: card({ hasQr: false }), studentId: "s" }], skipped: [] }, { title: "A", backPath: "/" });
    const html = render(<IdCardPrint />, { sheet: plain, seed: (c) => c.setQueryData(ik.templates(SCHOOL.id), [template({ layout: { fields: ["NAME", "CARD_NO"], accent: "NEUTRAL", showLogo: false }, showsPhoto: false })]) });
    expect(html).toContain("ID-000001");
    expect(html).not.toContain("QR code of the ID card");
    expect(html).not.toContain('data-testid="id-card-photo"');
    expect(html).not.toContain("AAS/26/00001-4");
  });
  it("says the cards are gone after a reload (nothing is kept) and offers the way back", () => {
    const html = render(<IdCardPrint />);
    expect(html).toContain(messages.en.school.idcards.print.lostTitle);
    expect(html).not.toContain("data-testid=\"id-card\"");
    expect(html).toContain('href="/s/sunrise/id-cards"');
  });
  it("says so in Amharic too", () => {
    expect(messages.am.school.idcards.print.lostTitle).not.toBe(messages.en.school.idcards.print.lostTitle);
  });
});

describe("the ID card panel of a student", () => {
  const key = ik.studentCards(SCHOOL.id, "stu-1");
  const subject = { kind: "STUDENT" as const, id: "stu-1" };
  const panel = (status = "ACTIVE") => <IdCardPanel subject={subject} name="Abebe Kebede" backPath="/s/sunrise/students/stu-1" status={status} />;
  const withTemplates = (client: QueryClient) => client.setQueryData(ik.templates(SCHOOL.id), [template()]);

  it("is for card managers only", () => {
    expect(render(panel(), { permissions: [], seed: withTemplates })).toBe("");
    expect(render(panel(), { permissions: ["school.students.manage"], seed: withTemplates })).toBe("");
  });
  it("offers Issue when there is no live card and Replace and Revoke when there is one (never both)", () => {
    const none = render(panel(), { seed: (c) => { c.setQueryData(key, []); withTemplates(c); } });
    expect(none).toContain('data-testid="idcard-issue"');
    expect(none).not.toContain('data-testid="idcard-replace"');
    const live = render(panel(), { seed: (c) => { c.setQueryData(key, [card()]); withTemplates(c); } });
    expect(live).toContain('data-testid="idcard-replace"');
    expect(live).toContain('data-testid="idcard-revoke"');
    expect(live).not.toContain('data-testid="idcard-issue"');
    expect(live).toContain("ID-000001");
    expect(live).toContain("AAS/26/00001-4");
  });
  it("shows an ended card as history and offers a new one", () => {
    const html = render(panel(), { seed: (c) => { c.setQueryData(key, [card({ state: "REVOKED", revokedAt: "2026-12-02T08:00:00Z", revokedReason: "LOST" })]); withTemplates(c); } });
    expect(html).toContain("Revoked");
    expect(html).toContain("lost");
    expect(html).toContain('data-testid="idcard-issue"');
  });
  it("shows a QR nowhere on the page (the token is shown once, in a dialog)", () => {
    const html = render(panel(), { seed: (c) => { c.setQueryData(key, [card()]); withTemplates(c); } });
    expect(html).not.toContain("QR code of the ID card");
    expect(html).not.toContain('role="img"');
  });
  it("sends the person to the templates when there is none", () => {
    const html = render(panel(), { seed: (c) => { c.setQueryData(key, []); c.setQueryData(ik.templates(SCHOOL.id), []); } });
    expect(html).toContain('data-testid="idcard-no-template"');
    expect(html).not.toContain('data-testid="idcard-issue"');
  });
  it("offers no card to a student who has left", () => {
    const html = render(panel("TRANSFERRED"), { seed: (c) => { c.setQueryData(key, [card({ state: "REVOKED" })]); withTemplates(c); } });
    expect(html).toContain(messages.en.school.idcards.card.needsActive);
    expect(html).not.toContain('data-testid="idcard-issue"');
  });
  it("is hidden where the school has not switched the feature on", () => {
    const html = render(panel(), { seed: (c) => c.getQueryCache().build(c, { queryKey: key }).setState({ status: "error", error: problem(403, "idcard.feature_disabled"), data: undefined, errorUpdateCount: 1, fetchStatus: "idle" } as never) });
    expect(html).toBe("");
  });
});

describe("the ID cards page", () => {
  it("is for card managers and says plainly when the school has the feature off", () => {
    expect(render(<IdCardsView />, { permissions: [] })).toContain(messages.en.school.common.noAccessTitle);
    const off = render(<IdCardsView />, { seed: (c) => c.getQueryCache().build(c, { queryKey: ik.templates(SCHOOL.id) }).setState({ status: "error", error: problem(403, "idcard.feature_disabled"), data: undefined, errorUpdateCount: 1, fetchStatus: "idle" } as never) });
    expect(off).toContain('data-testid="idcards-off"');
  });
  it("shows the three sections as tabs once the feature answers", () => {
    const html = render(<IdCardsView />, { seed: (c) => c.setQueryData(ik.templates(SCHOOL.id), [template()]) });
    expect(html).toContain('data-testid="idcards-tab-cards"');
    expect(html).toContain('data-testid="idcards-tab-batch"');
    expect(html).toContain('data-testid="idcards-tab-templates"');
  });
});

describe("the list of all cards", () => {
  it("lists cards with their state and a Revoke button for live ones only, never a QR", () => {
    const html = render(<CardsList />, {
      seed: (c) =>
        c.setQueryData(ik.list(SCHOOL.id, { subjectType: "ALL", state: "ACTIVE" }), pages([card({ id: "a" }), card({ id: "b", displayName: "Old Card", state: "REPLACED", cardNo: "ID-000002" })])),
    });
    expect(html).toContain('data-testid="idcard-row-a"');
    expect(html).toContain('data-testid="idcard-revoke-a"');
    expect(html).not.toContain('data-testid="idcard-revoke-b"');
    expect(html).toContain('href="/s/sunrise/students/stu-1"');
    expect(html).not.toContain('role="img"');
  });
  it("says what to do next when there are none", () => {
    expect(render(<CardsList />, { seed: (c) => c.setQueryData(ik.list(SCHOOL.id, { subjectType: "ALL", state: "ACTIVE" }), pages([])) })).toContain(messages.en.school.idcards.list.empty);
  });
});

describe("student numbers", () => {
  const seed = (client: QueryClient) => client.setQueryData(ik.formats(SCHOOL.id), [format(), format({ id: "old", active: false, prefix: "OLD" })]);
  it("shows the format in use with the next number and the history", () => {
    const html = render(<StudentNumbersView />, { seed });
    expect(html).toContain('data-testid="next-number"');
    expect(html).toContain("AAS/26/00042-7");
    expect(html).toContain("prefix AAS");
    expect(html).toContain("Earlier formats (1)");
    expect(html).toContain('data-testid="format-preview-button"');
    expect(html).toContain('data-testid="bulk-dry-run"');
  });
  it("asks for a format before bulk numbering when there is none", () => {
    const html = render(<StudentNumbersView />, { seed: (c) => c.setQueryData(ik.formats(SCHOOL.id), []) });
    expect(html).toContain(messages.en.school.idcards.numbers.noneActive);
    expect(html).toContain(messages.en.school.idcards.numbers.bulk.needsFormat);
    expect(html).toMatch(/<button[^>]*disabled=""[^>]*data-testid="bulk-dry-run"/);
  });
  it("is for card managers only, and plain when the feature is off", () => {
    expect(render(<StudentNumbersView />, { permissions: [] })).toContain(messages.en.school.common.noAccessTitle);
    const off = render(<StudentNumbersView />, { seed: (c) => c.getQueryCache().build(c, { queryKey: ik.formats(SCHOOL.id) }).setState({ status: "error", error: problem(403, "idcard.feature_disabled"), data: undefined, errorUpdateCount: 1, fetchStatus: "idle" } as never) });
    expect(off).toContain('data-testid="idcards-off"');
  });
});

describe("the transferred status on the student page", () => {
  const student = (status: string, over: Record<string, unknown> = {}) =>
    ({ id: "stu-1", displayName: "Abebe Kebede", accessLevel: "FULL", status, studentNumber: "AAS/26/00001-4", admissionOn: "2025-09-01", classes: [], ...over }) as never;
  const seed = (client: QueryClient) => client.setQueryData(sk.configuration(SCHOOL.id), { settings: [] });

  it("offers Mark as transferred for an active student and Reinstate for a transferred one", () => {
    const active = render(<StudentCard student={student("ACTIVE")} />, { permissions: ["school.students.manage", "school.read"], seed });
    expect(active).toContain('data-testid="student-mark-transferred"');
    expect(active).not.toContain('data-testid="student-reinstate"');
    expect(active).not.toContain('data-testid="transferred-badge"');
    const moved = render(<StudentCard student={student("TRANSFERRED", { leftOn: "2026-11-30" })} />, { permissions: ["school.students.manage", "school.read"], seed });
    expect(moved).toContain('data-testid="student-reinstate"');
    expect(moved).not.toContain('data-testid="student-mark-transferred"');
    expect(moved).toContain('data-testid="transferred-badge"');
    expect(moved).toContain("Transferred");
    expect(moved).toContain("on 2026-11-30");
    // A student who has left has nothing to withdraw.
    expect(moved).not.toContain(messages.en.school.students.detail.withdraw);
  });
  it("shows the badge to people who cannot change it, with no button", () => {
    const html = render(<StudentCard student={student("TRANSFERRED")} />, { permissions: [], seed });
    expect(html).toContain('data-testid="transferred-badge"');
    expect(html).not.toContain('data-testid="student-reinstate"');
    expect(html).not.toContain('data-testid="student-mark-transferred"');
  });
});

describe("what a family and a student see of a card", () => {
  const seedChild = (cards: ReturnType<typeof card>[]) => (client: QueryClient) => client.setQueryData(ik.child("stu-1"), cards);

  it("shows state, number, class, photo and validity of the child's card and never a QR", () => {
    const html = render(<ChildIdCards studentId="stu-1" childName="Abebe" />, { seed: seedChild([card({ photoMediaId: "m1" })]), permissions: [] });
    expect(html).toContain('data-testid="child-idcards"');
    expect(html).toContain("AAS/26/00001-4");
    expect(html).toContain("Grade 4A");
    expect(html).toContain("ID-000001");
    expect(html).toContain("on 2027-12-01");
    expect(html).toContain('data-variant="SMALL"');
    expect(html).not.toMatch(/role="img"|QR code of/);
    expect(html).toContain(messages.en.family.idcards.noQr);
  });
  it("shows nothing when the child has no card, and leaves out a school that marked the child transferred", () => {
    expect(render(<ChildIdCards studentId="stu-1" childName="Abebe" />, { seed: seedChild([]), permissions: [] })).toBe("");
    expect(render(<ChildIdCards studentId="stu-1" childName="Abebe" hideSchoolIds={["sch-1"]} />, { seed: seedChild([card()]), permissions: [] })).toBe("");
  });
  it("shows a student's own cards and an empty sentence when there is none", () => {
    expect(render(<MyIdCards />, { seed: (c) => c.setQueryData(ik.mine, [card()]), permissions: [] })).toContain("AAS/26/00001-4");
    expect(render(<MyIdCards />, { seed: (c) => c.setQueryData(ik.mine, []), permissions: [] })).toContain(messages.en.family.idcards.myEmpty);
  });
  it("tells a family a school marked the child transferred: the school, the word and the day, no destination", () => {
    const html = render(<TransferredNotice schoolName="Sunrise Primary" leftOn="2026-11-30" childName="Abebe" />, { permissions: [] });
    expect(html).toContain("Sunrise Primary");
    expect(html).toContain("Transferred");
    expect(html).toContain("on 2026-11-30");
    expect(html).not.toMatch(/moved to|destination/i);
  });
  it("keeps the family texts free of plurals (the phone shares them) and in both languages", () => {
    for (const locale of ["en", "am"] as const) expect(JSON.stringify(messages[locale].family.idcards)).not.toMatch(/plural/);
  });
});
