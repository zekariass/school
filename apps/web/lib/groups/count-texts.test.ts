import { messages } from "@school/i18n";
import { createTranslator } from "next-intl";
import { describe, expect, it } from "vitest";

/** MK class review follow-up: a count of one reads right ("1 seat"), in both languages; the phone's catalog is plural-free on purpose. */
describe("count texts that read wrong for one", () => {
  const ask = (locale: "en" | "am", count: number) =>
    (createTranslator({ locale, messages: messages[locale], namespace: "school.timetable.rooms" }) as unknown as (key: string, values: object) => string)("seats", { count });

  it("says one seat and many seats in English", () => {
    expect(ask("en", 1)).toBe("1 seat");
    expect(ask("en", 30)).toBe("30 seats");
  });

  it("keeps a count in Amharic for one and many", () => {
    expect(ask("am", 1)).toContain("1");
    expect(ask("am", 30)).toContain("30");
  });

  it("keeps the phone's texts free of ICU plurals and with the count", () => {
    for (const locale of ["en", "am"] as const) {
      const mobile = messages[locale].mobile.groups;
      for (const text of [mobile.times.total, mobile.class.upTo, mobile.tutor.section.minimum]) {
        expect(text).not.toMatch(/\{\s*\w+\s*,\s*(plural|select)/);
        expect(text).toContain("{count}");
      }
    }
    expect(messages.en.mobile.groups.times.total).toBe("Total for all classes ({count}): {amount}");
  });
});
