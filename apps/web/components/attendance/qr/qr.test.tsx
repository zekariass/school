import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { AttendanceView } from "@/components/attendance/attendance-view";
import { SchoolProvider } from "@/components/school/school-context";
import type { CardSheet } from "@/lib/attendance/cards";
import type { LiveEntry } from "@/lib/attendance/qr-live";
import { CardSheetPrint } from "./card-sheet-print";
import { IssuedCardsProvider } from "./issued-cards-context";
import { LimitsNotice } from "./limits-notice";
import { LiveList } from "./live-list";
import { MethodsEditor } from "./methods-editor";
import { ProgressRing } from "./progress-ring";
import { StudentCardSection } from "./student-card-section";

vi.mock("@/components/calendar-preference", () => ({
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useFormatInstant: () => (instant: string | Date) => String(instant),
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));

vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children }: { href: string; children: React.ReactNode }) => <a href={href}>{children}</a>,
  usePathname: () => "/s/sunrise/attendance-cards/print",
  useRouter: () => ({ push: () => undefined, replace: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise Primary", timezone: "UTC", country: {} as never };

function render(node: React.ReactNode, opts: { locale?: "en" | "am"; permissions?: string[]; teacher?: boolean } = {}) {
  const locale = opts.locale ?? "en";
  return renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]}>
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } })}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={opts.permissions ?? []} isTeacher={!!opts.teacher} isStaff={false}>
          {node}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

const entry = (n: number, over: Partial<LiveEntry> = {}): LiveEntry => ({
  checkinId: `ck${n}`,
  personId: `p${n}`,
  displayName: `Student ${n}`,
  status: "PRESENT",
  checkedInAt: `2026-12-01T08:0${n}:00Z`,
  removed: false,
  ...over,
});

describe("the Cards tab of the attendance page", () => {
  it("is for credential managers only", () => {
    expect(render(<AttendanceView />, { permissions: ["school.attendance.credentials.manage"] })).toContain('data-testid="tab-cards"');
    expect(render(<AttendanceView />, { permissions: ["school.attendance.manage", "school.attendance.read"] })).not.toContain('data-testid="tab-cards"');
    expect(render(<AttendanceView />, { teacher: true })).not.toContain('data-testid="tab-cards"');
  });
});

describe("the notice of the two known limits", () => {
  it("shows both limits in the settings, in English and Amharic", () => {
    for (const locale of ["en", "am"] as const) {
      const html = render(<LimitsNotice context="settings" />, { locale });
      expect(html).toContain('data-testid="limit-rotating"');
      expect(html).toContain('data-testid="limit-static"');
      expect(html).toContain(messages[locale].school.attendanceQr.limits.rotating.title);
    }
  });
  it("shows the card limit alone on the cards page while rotating codes are off", () => {
    const html = render(<LimitsNotice context="cards" methods={["MANUAL"]} />);
    expect(html).toContain('data-testid="limit-static"');
    expect(html).not.toContain('data-testid="limit-rotating"');
    expect(render(<LimitsNotice context="cards" methods={["MANUAL", "QR_ROTATING"]} />)).toContain('data-testid="limit-rotating"');
  });
});

describe("the methods editor", () => {
  it("ticks what the setting lists and never lets manual marking be switched off", () => {
    const html = render(<MethodsEditor text='["MANUAL","QR_STATIC"]' onText={() => undefined} />);
    expect(html.match(/checked=""/g)).toHaveLength(2);
    expect(html).toMatch(/<input[^>]*disabled=""[^>]*>/);
  });
});

describe("the student's card panel", () => {
  const student = { id: "s1", displayName: "Abebe", status: "ACTIVE", classes: [{ id: "c1", name: "4A" }] } as never;
  it("is shown to credential managers and class managers", () => {
    expect(render(<StudentCardSection student={student} />, { permissions: ["school.attendance.credentials.manage"] })).toContain('data-testid="attendance-card-panel"');
    expect(render(<StudentCardSection student={student} />, { permissions: ["class.manage"] })).toContain('data-testid="attendance-card-panel"');
  });
  it("is not shown to other teachers, attendance managers or an administrator of another school", () => {
    expect(render(<StudentCardSection student={student} />, { teacher: true })).not.toContain("attendance-card-panel");
    expect(render(<StudentCardSection student={student} />, { permissions: ["school.attendance.manage", "school.students.manage"] })).not.toContain("attendance-card-panel");
    expect(render(<StudentCardSection student={student} />)).not.toContain("attendance-card-panel");
  });
});

describe("the print sheet of cards", () => {
  const sheet = (count: number): CardSheet => ({
    title: "Class 4A",
    backPath: "/s/sunrise/classes/c1",
    skipped: 0,
    entries: Array.from({ length: count }, (_, i) => ({ studentId: `s${i}`, displayName: `Student ${i}`, qrPayload: `secret-token-${i}`, expiresAt: "2027-01-01T00:00:00Z" })),
  });
  const print = (initial: CardSheet | null) =>
    render(
      <IssuedCardsProvider initial={initial}>
        <CardSheetPrint />
      </IssuedCardsProvider>,
    );

  it("prints a name next to a QR for every card, ten to a page", () => {
    const html = print(sheet(12));
    expect(html.match(/data-testid="attendance-card"/g)).toHaveLength(12);
    expect(html.match(/<section/g)).toHaveLength(2);
    expect(html).toContain("Student 0");
    expect(html).toContain("Sunrise Primary");
    expect(html).toContain("12 cards on 2 pages");
  });
  it("never writes a token as text: the QR is a drawing", () => {
    expect(print(sheet(2))).not.toContain("secret-token");
  });
  it("says the cards are gone when nothing is held (after a reload)", () => {
    const html = print(null);
    expect(html).toContain(messages.en.school.attendanceQr.print.lostTitle);
    expect(html).not.toContain('data-testid="attendance-card"');
  });
});

describe("the live list", () => {
  const list = (entries: LiveEntry[]) => render(<LiveList entries={entries} timeZone="UTC" kind="class" onRemove={() => undefined} />);

  it("is a polite live region plus a list of who checked in, newest first, with a LATE badge", () => {
    const html = list([entry(1), entry(2, { status: "LATE", minutesLate: 7 }), entry(3)]);
    expect(html).toContain('aria-live="polite"');
    expect(html).toContain('data-testid="late-badge"');
    expect(html.indexOf("Student 3")).toBeLessThan(html.indexOf("Student 1"));
    expect(html).toContain("3 students");
  });
  it("gives every entry a button to remove it, named for the student", () => {
    expect(list([entry(1)])).toContain('aria-label="Remove Student 1 from the roll"');
  });
  it("hides removed entries and says nobody is in when the list is empty", () => {
    const html = list([entry(1, { removed: true })]);
    expect(html).not.toContain("Student 1");
    expect(html).toContain(messages.en.school.attendanceQr.live.empty);
  });
});

describe("the progress ring", () => {
  it("is decorative and carries the share left", () => {
    const html = renderToStaticMarkup(<ProgressRing fraction={0.25}>12</ProgressRing>);
    expect(html).toContain('aria-hidden="true"');
    expect(html).toContain('data-fraction="0.25"');
  });
});

describe("the catalogs", () => {
  it("has the Amharic of every QR message in the same shape as the English", () => {
    const keys = (value: unknown, prefix = ""): string[] =>
      typeof value === "string" ? [prefix] : Object.entries(value as Record<string, unknown>).flatMap(([k, v]) => keys(v, prefix ? `${prefix}.${k}` : k));
    expect(keys(messages.am.school.attendanceQr).sort()).toEqual(keys(messages.en.school.attendanceQr).sort());
  });
});
