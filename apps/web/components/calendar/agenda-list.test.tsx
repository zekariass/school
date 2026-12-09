import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { bucketItems, type CalendarItem } from "@/lib/calendar/items";
import { AgendaList } from "./agenda-list";

const ADDIS = "Africa/Addis_Ababa";
const RANGE = { from: "2026-12-21", to: "2026-12-21" };

function closedDay(id: string, schoolId: string, title: string): CalendarItem {
  return {
    id,
    schoolId,
    source: "EVENT",
    kind: "SCHOOL_EVENT",
    title,
    allDay: true,
    startDate: "2026-12-21",
    endDate: "2026-12-21",
    startAt: "2026-12-20T21:00:00Z",
    endAt: "2026-12-21T21:00:00Z",
    timeZone: ADDIS,
    status: "SCHEDULED",
  };
}

const items = [closedDay("a", "school-sunrise", "Closed day"), closedDay("b", "school-hillview", "Closed day")];

function render(schoolNames?: ReadonlyMap<string, string>) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <AgendaList
        days={["2026-12-21"]}
        buckets={bucketItems(items, RANGE)}
        system="gregorian"
        today="2026-12-09"
        viewerZone={ADDIS}
        onOpenItem={() => undefined}
        schoolNames={schoolNames}
      />
    </NextIntlClientProvider>,
  );
}

describe("the agenda of a person who belongs to several schools", () => {
  it("names the school of each entry when the list mixes schools, so two closed days can be told apart", () => {
    const html = render(new Map([["school-sunrise", "Sunrise Demo Academy"], ["school-hillview", "Hillview Academy"]]));
    expect(html).toContain("Sunrise Demo Academy");
    expect(html).toContain("Hillview Academy");
    // the screen-reader name carries it too
    expect(html).toMatch(/aria-label="Closed day[^"]*, Hillview Academy"/);
  });

  it("shows no school name for one school (nothing to tell apart)", () => {
    const html = render(undefined);
    expect(html).not.toContain("Hillview Academy");
    expect(html).not.toContain('data-testid="entry-school"');
  });
});
