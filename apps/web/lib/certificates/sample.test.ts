import { describe, expect, it } from "vitest";
import { sampleView, type SampleContext } from "./sample";
import { emptyForm } from "./template-form";
import { buildCertificateTextTable } from "./text-table";
import { modelOf } from "./texts";

const context = (over: Partial<SampleContext> = {}): SampleContext => ({
  language: "en",
  schoolName: "Sunrise School",
  logoMediaId: "logo",
  timeZone: "Africa/Addis_Ababa",
  calendarCode: "GREGORIAN",
  awardedAt: "2026-12-12T09:00:00Z",
  badge: { name: "Reading Champion", description: "Read a lot", names: { am: "የንባብ ሻምፒዮን" }, descriptions: { am: "ብዙ አነበበ" } },
  studentName: "Sample Student",
  art: [
    { id: "art-bg", mediaId: "media-bg" },
    { id: "art-sig", mediaId: "media-sig" },
  ],
  ...over,
});

describe("sampleView", () => {
  it("draws the form's choices with the school's art as media ids and the typed texts of the language", () => {
    const form = { ...emptyForm(), design: "PLAIN" as const, backgroundArtId: "art-bg", texts: { en: { headline: "Hello", presented: "", closing: "Bye" }, am: { headline: "ሰላም", presented: "", closing: "" } }, signatures: [{ name: "A. Head", titles: { en: "Head", am: "ርዕሰ" }, artId: "art-sig" }] };
    const en = sampleView(form, context());
    expect(en.template).toMatchObject({ design: "PLAIN", backgroundMediaId: "media-bg", emblemMediaId: null, texts: { headline: "Hello", closing: "Bye" }, signatures: [{ name: "A. Head", title: "Head", artMediaId: "media-sig" }] });
    const am = sampleView(form, context({ language: "am" }));
    expect(am.template.texts.headline).toBe("ሰላም");
    expect(am.template.signatures[0]?.title).toBe("ርዕሰ");
    expect(am.badge).toEqual({ name: "የንባብ ሻምፒዮን", description: "ብዙ አነበበ" });
  });

  it("leaves a text empty so the certificate's catalog sentence stands in for it", () => {
    const table = buildCertificateTextTable();
    const model = modelOf(sampleView(emptyForm(), context({ language: "am" })), table);
    expect(model.headline).toBe(table.byLanguage.am?.headline);
  });

  it("ignores art that is not in the library (a deleted or foreign id)", () => {
    expect(sampleView({ ...emptyForm(), emblemArtId: "gone" }, context()).template.emblemMediaId).toBeNull();
  });
});
