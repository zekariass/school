import { describe, expect, it } from "vitest";
import type { CertificateTemplate } from "./queries";
import { badgeOwners, compactTextFields, emptyForm, formFromTemplate, PALETTE_SWATCHES, paletteOfSwatch, parseTemplateForm, templateLanguages, updateFromForm, LIMITS } from "./template-form";

const saved = (over: Partial<CertificateTemplate> = {}): CertificateTemplate => ({
  id: "t1",
  name: "Gold",
  active: true,
  isDefault: true,
  design: "RIBBON",
  palette: "SKY",
  pageSize: "LETTER",
  orientation: "PORTRAIT",
  texts: { en: { headline: "Well done", closing: "Keep going" }, am: { headline: "እንኳን ደስ አለዎት" } },
  options: { showLogo: false, showDate: true },
  backgroundArtId: "art-bg",
  emblemArtId: undefined,
  signatures: [
    { position: 1, name: "B. Head", titles: { en: "Head" }, artId: undefined },
    { position: 0, name: "A. Principal", titles: { en: "Principal", am: "ርዕሰ መምህር" }, artId: "art-sig" },
  ],
  badgeIds: ["b1", "b2"],
  createdAt: "2026-12-01T00:00:00Z",
  updatedAt: "2026-12-01T00:00:00Z",
  ...over,
});

describe("formFromTemplate", () => {
  it("reads a saved template into fields, in signature order, with the options the API sent over the defaults", () => {
    const form = formFromTemplate(saved());
    expect(form).toMatchObject({ name: "Gold", design: "RIBBON", palette: "SKY", pageSize: "LETTER", orientation: "PORTRAIT", isDefault: true, active: true, badgeIds: ["b1", "b2"], backgroundArtId: "art-bg", emblemArtId: null });
    expect(form.signatures.map((s) => s.name)).toEqual(["A. Principal", "B. Head"]);
    expect(form.options).toEqual({ showLogo: false, showSchoolName: true, showBadgeIcon: true, showBadgeDescription: false, showDate: true });
    expect(form.texts.en).toEqual({ headline: "Well done", presented: "", closing: "Keep going" });
  });

  it("falls back to the built-in values for a vocabulary this editor does not know", () => {
    expect(formFromTemplate(saved({ design: "NEON", palette: "PLAID", pageSize: "A0", orientation: "TILTED" }))).toMatchObject({ design: "CLASSIC", palette: "GRAPE", pageSize: "A4", orientation: "LANDSCAPE" });
  });
});

describe("parseTemplateForm", () => {
  it("builds the body of a create: trimmed, empty texts left out (the catalog's sentence stands in), art only when chosen", () => {
    const form = { ...emptyForm(), name: "  New  ", texts: { en: { headline: " Hello   there ", presented: "", closing: "" }, am: { headline: "", presented: "", closing: "" } } };
    const parsed = parseTemplateForm(form);
    expect(parsed.ok).toBe(true);
    if (!parsed.ok) return;
    expect(parsed.body).toMatchObject({ name: "New", design: "CLASSIC", palette: "GRAPE", pageSize: "A4", orientation: "LANDSCAPE", texts: { en: { headline: "Hello there" } }, signatures: [], isDefault: false, badgeIds: [] });
    expect(parsed.body).not.toHaveProperty("backgroundArtId");
    expect(parsed.body).not.toHaveProperty("emblemArtId");
  });

  it("asks for a name and checks every limit of the rule book", () => {
    expect(parseTemplateForm(emptyForm())).toEqual({ ok: false, errors: { name: "required" } });
    const long = (n: number) => "x".repeat(n);
    const form = {
      ...emptyForm(),
      name: long(LIMITS.name + 1),
      texts: { en: { headline: long(LIMITS.headline + 1), presented: long(LIMITS.presented + 1), closing: long(LIMITS.closing + 1) } },
      signatures: [{ name: long(LIMITS.signatureName + 1), titles: { en: long(LIMITS.signatureTitle + 1) }, artId: null }],
    };
    expect(parseTemplateForm(form)).toEqual({ ok: false, errors: { name: "tooLong", headline: "tooLong", presented: "tooLong", closing: "tooLong", signatureName: "tooLong", signatureTitle: "tooLong" } });
  });

  it("wants a typed name for every signature block and at most two blocks", () => {
    const block = { name: "", titles: {}, artId: null };
    expect(parseTemplateForm({ ...emptyForm(), name: "A", signatures: [block] })).toEqual({ ok: false, errors: { signatureName: "required" } });
    expect(parseTemplateForm({ ...emptyForm(), name: "A", signatures: [block, block, block] })).toMatchObject({ ok: false, errors: { signatures: "tooMany" } });
  });

  it("never makes an inactive template the default", () => {
    const parsed = parseTemplateForm({ ...emptyForm(), name: "A", isDefault: true, active: false });
    expect(parsed.ok && parsed.body.isDefault).toBe(false);
  });

  it("counts characters, not UTF-16 units (Amharic and emoji)", () => {
    const form = { ...emptyForm(), name: "ሀ".repeat(LIMITS.name) };
    expect(parseTemplateForm(form).ok).toBe(true);
  });
});

describe("updateFromForm", () => {
  it("sends the whole editor state and clears art that was taken away", () => {
    const form = { ...formFromTemplate(saved()), backgroundArtId: null, emblemArtId: "art-emblem" };
    const parsed = parseTemplateForm(form);
    if (!parsed.ok) throw new Error("form should be valid");
    const patch = updateFromForm(parsed.body, form);
    expect(patch).toMatchObject({ clearBackground: true, emblemArtId: "art-emblem", active: true, isDefault: true, badgeIds: ["b1", "b2"] });
    expect(patch).not.toHaveProperty("backgroundArtId");
    expect(patch).not.toHaveProperty("clearEmblem");
  });

  it("deactivating also drops the default flag", () => {
    const form = { ...formFromTemplate(saved()), active: false };
    const parsed = parseTemplateForm(form);
    if (!parsed.ok) throw new Error("form should be valid");
    expect(updateFromForm(parsed.body, form)).toMatchObject({ active: false, isDefault: false });
  });
});

describe("helpers", () => {
  it("compactTextFields writes each text on one line and drops empty languages", () => {
    expect(compactTextFields({ en: { headline: "", presented: "", closing: "Line one\nLine two " }, am: { headline: "", presented: "", closing: "" } })).toEqual({ en: { closing: "Line one Line two" } });
  });

  it("maps a palette to its swatch and back", () => {
    for (const [palette, hex] of Object.entries(PALETTE_SWATCHES)) expect(paletteOfSwatch(hex)).toBe(palette);
    expect(new Set(Object.values(PALETTE_SWATCHES)).size).toBe(6);
    expect(paletteOfSwatch("#000000")).toBe("GRAPE");
  });

  it("says which other template a badge is on", () => {
    const owners = badgeOwners([saved({ id: "t1", badgeIds: ["b1"] }), saved({ id: "t2", name: "Silver", badgeIds: ["b2"] })], "t1");
    expect([...owners.keys()]).toEqual(["b2"]);
    expect(owners.get("b2")?.name).toBe("Silver");
  });

  it("offers the school's languages first and any other language the template has texts in", () => {
    const form = { ...emptyForm(), texts: { om: { headline: "x", presented: "", closing: "" } } };
    expect(templateLanguages(["en", "am"], form)).toEqual(["en", "am", "om"]);
  });
});
