import { describe, expect, it } from "vitest";
import { messages } from "@school/i18n";
import { buildCertificateTextTable } from "./text-table";
import { awardedOnLine, modelOf, textSetFor, type CertificateViewLike } from "./texts";

const table = buildCertificateTextTable();

const view = (over: Partial<CertificateViewLike> = {}): CertificateViewLike => ({
  studentName: "Abebe Kebede",
  badge: { name: "Reading Champion" },
  school: { name: "Sunrise School", timeZone: "Africa/Addis_Ababa", calendarCode: "GREGORIAN" },
  awardedAt: "2026-12-12T21:30:00Z",
  language: "en",
  template: {
    design: "CLASSIC",
    palette: "GRAPE",
    pageSize: "A4",
    orientation: "LANDSCAPE",
    texts: {},
    options: { showLogo: true, showSchoolName: true, showBadgeIcon: true, showBadgeDescription: false, showDate: true },
    signatures: [],
  },
  ...over,
});

describe("the default sentences", () => {
  it("come from the catalog of every language the app has, with all four texts", () => {
    expect(Object.keys(table.byLanguage).sort()).toEqual(["am", "en"]);
    const en = messages.en.certificates.defaults;
    expect(table.byLanguage.en).toEqual({ headline: en.headline, presented: en.presented, earned: en.earned, awardedOn: en.awardedOn, sampleName: messages.en.certificates.sample.studentName });
    expect(table.byLanguage.am?.headline).toBe(messages.am.certificates.defaults.headline);
    expect(table.byLanguage.am?.headline).not.toBe(table.byLanguage.en?.headline);
  });

  it("are the certificate's language, whatever the screen shows", () => {
    expect(modelOf(view({ language: "am" }), table).headline).toBe(messages.am.certificates.defaults.headline);
    expect(modelOf(view({ language: "en" }), table).headline).toBe(messages.en.certificates.defaults.headline);
  });

  it("use the base language for a regional tag and English for a language without a catalog", () => {
    expect(textSetFor(table, "am-ET").headline).toBe(messages.am.certificates.defaults.headline);
    expect(textSetFor(table, "om").headline).toBe(messages.en.certificates.defaults.headline);
    expect(textSetFor({ fallback: "en", byLanguage: {} }, "om").headline).toBe("Certificate of Achievement");
  });

  it("give way to the school's own texts, line by line", () => {
    const v = view();
    v.template.texts = { headline: "Well done!", presented: "  " };
    const m = modelOf(v, table);
    expect(m.headline).toBe("Well done!");
    expect(m.presented).toBe(messages.en.certificates.defaults.presented);
  });
});

describe("the date line", () => {
  it("is the school's day in the certificate's language, put into the language's own sentence", () => {
    expect(modelOf(view(), table).dateLine).toBe("Awarded on December 13, 2026");
    const am = modelOf(view({ language: "am" }), table).dateLine ?? "";
    expect(am.startsWith("የተሰጠበት ቀን፦")).toBe(true);
    expect(am).toContain("2026");
  });

  it("follows the school's calendar", () => {
    const v = view();
    v.school = { ...v.school, calendarCode: "ETHIOPIAN" };
    expect(modelOf(v, table).dateLine).toBe("Awarded on Tahsas 4, 2019 E.C.");
  });

  it("is absent when the template does not show it", () => {
    const v = view();
    v.template.options = { ...v.template.options, showDate: false };
    expect(modelOf(v, table).dateLine).toBeNull();
  });

  it("awardedOnLine puts the date where the message wants it, or after a message without a place for it", () => {
    expect(awardedOnLine("On {date}, well done", "1 May")).toBe("On 1 May, well done");
    expect(awardedOnLine("Awarded", "1 May")).toBe("Awarded 1 May");
  });
});
