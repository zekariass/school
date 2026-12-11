import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { tgk } from "@/lib/tutoring/queries";
import type { ServiceView, ServicesView, TimeOffList } from "@/lib/tutoring/types";
import type { TutorProfile } from "@/lib/tutors/types";
import { ServiceDialog } from "./service-dialog";
import { ServicesTab } from "./services-tab";
import { TimeOffCard } from "./time-off-card";

vi.mock("@/components/calendar-preference", () => ({ useFormatDate: () => (date: string) => date }));
vi.mock("@/i18n/navigation", () => ({ Link: ({ href, children }: { href: string; children: React.ReactNode }) => <a href={href}>{children}</a> }));
// A dialog's content is drawn in a portal that a static render does not reach: its form is drawn in place.
vi.mock("@/components/school/form-dialog", () => ({
  FormDialog: ({ title, error, children }: { title: string; error?: string | null; children: React.ReactNode }) => (
    <form aria-label={title} data-testid="dialog">
      {children}
      {error ? <p role="alert">{error}</p> : null}
    </form>
  ),
}));

const en = messages.en;
const esc = (text: string) => text.replace(/'/g, "&#x27;");
const SUBJECT = "44444444-4444-4444-8444-444444444444";
const PLACE = "55555555-5555-4555-8555-555555555555";

const profile: TutorProfile = {
  tutorId: "t1",
  countryCode: "KE",
  subjects: [{ id: SUBJECT, subjectName: "Maths" }],
  locations: [{ id: PLACE, area: { id: "a", name: { en: "North Ward" } }, neighbourhood: "Old market", primary: true }],
  availability: [{ id: "s", dayOfWeek: 1, startTime: "09:00:00", endTime: "11:00:00", timeZone: "Africa/Nairobi", active: true }],
};
const online: ServiceView = {
  id: "s1",
  deliveryMode: "ONLINE",
  mediaFormat: "VIDEO",
  description: "Maths help",
  status: "ACTIVE",
  subjects: [{ id: SUBJECT, name: "Maths" }],
  ageGroups: ["PRIMARY"],
  minNoticeHours: 12,
  bookingHorizonDays: 30,
  bufferMinutes: 10,
  prices: [
    { durationMinutes: 60, priceMinor: 150000, currencyCode: "KES" },
    { durationMinutes: 30, priceMinor: 90000, currencyCode: "KES" },
  ],
};
const view = (over: Partial<ServicesView> = {}): ServicesView => ({
  bookingOpen: false,
  currencyCode: "KES",
  durations: [30, 60],
  floors: [{ mediaFormat: "VIDEO", durationMinutes: 60, floorMinor: 12000 }],
  homeEnabled: false,
  services: [online],
  ...over,
});

function render(node: React.ReactNode, seed?: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed?.(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>{node}</QueryClientProvider>
    </NextIntlClientProvider>,
  );
}
const seedServices = (data: ServicesView) => (client: QueryClient) => client.setQueryData(tgk.services, data);

describe("the services page", () => {
  it("shows the four switches, the group ones off with the reason", () => {
    const html = render(<ServicesTab profile={profile} />, seedServices(view()));
    const s = en.tutorServices;
    for (const key of ["INDIVIDUAL_ONLINE", "INDIVIDUAL_HOME", "GROUP_ONLINE", "GROUP_HOME"] as const) {
      expect(html).toContain(`data-testid="switch-${key}"`);
      expect(html).toContain(esc(s.switch.label[key]));
    }
    expect(html).toContain(esc(s.switch.groupOnline));
    expect(html).toContain(esc(s.switch.groupHome));
    // Two group rows, both off and disabled.
    const group = html.slice(html.indexOf('data-testid="switch-GROUP_ONLINE"'));
    expect(group.match(/role="switch"[^>]*aria-checked="false"[^>]*disabled/g)?.length ?? group.match(/disabled=""/g)?.length).toBeGreaterThanOrEqual(2);
  });

  it("turns the online switch on for a tutor who has the service, with its details and actions", () => {
    const html = render(<ServicesTab profile={profile} />, seedServices(view()));
    const row = html.slice(html.indexOf('data-testid="switch-INDIVIDUAL_ONLINE"'), html.indexOf('data-testid="switch-INDIVIDUAL_HOME"'));
    expect(row).toContain('aria-checked="true"');
    expect(html).toContain('data-testid="service-card"');
    expect(html).toContain("Maths help");
    expect(html).toContain("1,500.00");
    expect(html).toContain("900.00");
    expect(html).toContain(esc("At least 12 hours ahead, up to 30 days ahead, 10 minutes between lessons"));
    expect(html).toContain(en.tutorServices.card.pause);
    expect(html).toContain(en.tutorServices.card.edit);
    expect(html).toContain(en.tutorServices.card.delete);
  });

  it("says so while families can't book yet", () => {
    expect(render(<ServicesTab profile={profile} />, seedServices(view({ bookingOpen: false })))).toContain('data-testid="services-not-open"');
    expect(render(<ServicesTab profile={profile} />, seedServices(view({ bookingOpen: true })))).not.toContain('data-testid="services-not-open"');
  });

  it("keeps the home switch off and explains why while home lessons are closed, or while there is no place", () => {
    const closed = render(<ServicesTab profile={profile} />, seedServices(view({ services: [] })));
    expect(closed).toContain(esc(en.tutorServices.switch.homeClosed));
    const noPlace = render(<ServicesTab profile={{ ...profile, locations: [] }} />, seedServices(view({ homeEnabled: true, services: [] })));
    expect(noPlace).toContain(esc(en.tutorServices.switch.noPlaces));
    const open = render(<ServicesTab profile={profile} />, seedServices(view({ homeEnabled: true, services: [] })));
    expect(open).not.toContain(esc(en.tutorServices.switch.homeClosed));
    expect(open).not.toContain(esc(en.tutorServices.switch.noPlaces));
  });

  it("offers Resume, not Pause, for a paused service and tells the tutor families don't see it", () => {
    const html = render(<ServicesTab profile={profile} />, seedServices(view({ services: [{ ...online, status: "PAUSED" }] })));
    expect(html).toContain(en.tutorServices.card.resume);
    expect(html).not.toContain(`>${en.tutorServices.card.pause}<`);
    expect(html).toContain(esc(en.tutorServices.switch.paused));
  });

  it("shows nothing but a loading row before the API answered", () => {
    expect(render(<ServicesTab profile={profile} />)).not.toContain('data-testid="tutor-services"');
  });
});

describe("the service form", () => {
  it("names the lowest price of an online lesson, from the floors the API announced, beside the price field", () => {
    const html = render(<ServiceDialog mode="ONLINE" view={view()} profile={profile} onClose={() => undefined} />);
    expect(html).toContain(esc("Offer online lessons"));
    expect(html).toMatch(/At least KES.120\.00/);
    expect(html).toContain(esc("Price of one lesson (KES)"));
    expect(html).toContain("30 minutes");
    expect(html).toContain("60 minutes");
    expect(html).toContain("Maths");
    // No place or travel note for an online service.
    expect(html).not.toContain(en.tutorServices.form.travel);
  });

  it("asks for places and a travel note, and shows no floor, for lessons at home", () => {
    const html = render(<ServiceDialog mode="HOME" view={view({ homeEnabled: true, services: [] })} profile={profile} onClose={() => undefined} />);
    expect(html).toContain(esc("Offer lessons at home"));
    expect(html).toContain("Old market, North Ward");
    expect(html).toContain(en.tutorServices.form.travel);
    expect(html).not.toMatch(/At least KES/);
    expect(html).not.toContain(en.tutorServices.form.media);
  });

  it("fills the form of an existing service and fixes its classroom", () => {
    const html = render(<ServiceDialog mode="ONLINE" service={online} view={view()} profile={profile} onClose={() => undefined} />);
    expect(html).toContain("Maths help");
    expect(html).toContain('value="1500.00"');
    expect(html).toContain('value="900.00"');
    expect(html).toContain(esc(en.tutorServices.form.mediaFixed));
  });

  it("says when the lowest price can't be worked out", () => {
    const html = render(<ServiceDialog mode="ONLINE" view={view({ floors: [], floorsUnavailable: true })} profile={profile} onClose={() => undefined} />);
    expect(html).toContain(esc(en.tutorServices.form.floorsUnavailable));
  });
});

describe("time off", () => {
  const list: TimeOffList = {
    items: [
      { id: "o1", startsOn: "2026-12-20", endsOn: "2026-12-24", timeZone: "Africa/Nairobi" },
      { id: "o2", startsOn: "2026-12-28", endsOn: "2026-12-28", startTime: "09:00:00", endTime: "11:00:00", timeZone: "Africa/Nairobi" },
    ],
  };
  const seed = (data: TimeOffList) => (client: QueryClient) => client.setQueryData(tgk.timeOff, data);

  it("lists the days off with their hours and a remove button for each", () => {
    const html = render(<TimeOffCard profile={profile} today="2026-12-10" />, seed(list));
    expect(html).toContain("2026-12-20 to 2026-12-24");
    expect(html).toContain("2026-12-28");
    expect(html).toContain("09:00 – 11:00");
    expect(html).toContain(esc("Remove time off 2026-12-20 to 2026-12-24"));
  });

  it("has the form beside the list, and says when there is nothing planned", () => {
    const html = render(<TimeOffCard profile={profile} today="2026-12-10" />, seed({ items: [] }));
    expect(html).toContain(esc(en.tutorServices.timeOff.empty));
    expect(html).toContain('type="date"');
    expect(html).toContain('type="time"');
  });
});
