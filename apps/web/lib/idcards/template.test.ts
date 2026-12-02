import { describe, expect, it } from "vitest";
import { EMPTY_TEMPLATE, defaultFields, fieldsFor, formFromTemplate, parseTemplateForm, patchFromForm, readLayout, showsField } from "./template";

describe("the layout vocabulary", () => {
  it("offers the student's class and number only on a student card, and the job title only on a staff card", () => {
    expect(fieldsFor("STUDENT")).toContain("CLASS");
    expect(fieldsFor("STUDENT")).not.toContain("JOB_TITLE");
    expect(fieldsFor("STAFF")).toContain("JOB_TITLE");
    expect(fieldsFor("STAFF")).not.toContain("STUDENT_NUMBER");
  });
  it("reads a stored layout and fills in what the API would", () => {
    expect(readLayout({}, "STUDENT")).toEqual({ size: "CR80", fields: defaultFields("STUDENT"), accent: "PRIMARY", showLogo: true });
    expect(readLayout({ fields: ["NAME", "BOGUS", "NAME", "CARD_NO"], accent: "NEUTRAL", showLogo: false }, "STUDENT")).toEqual({ size: "CR80", fields: ["NAME", "CARD_NO"], accent: "NEUTRAL", showLogo: false });
    expect(readLayout({ accent: "#ff0000" }, "STAFF").accent).toBe("PRIMARY");
    expect(readLayout(undefined, "STAFF").fields).toEqual(["NAME", "JOB_TITLE", "VALID_UNTIL"]);
    expect(showsField(readLayout({ fields: ["NAME"] }, "STUDENT"), "CLASS")).toBe(false);
  });
});

describe("parseTemplateForm", () => {
  const valid = { ...EMPTY_TEMPLATE, name: " Student card " };
  it("builds the request from choices only, with the fields in the vocabulary's order", () => {
    const parsed = parseTemplateForm({ ...valid, fields: ["VALID_UNTIL", "NAME"], accent: "ACCENT", showLogo: false });
    expect(parsed).toEqual({
      ok: true,
      body: { name: "Student card", subjectType: "STUDENT", validityMonths: 12, showsPhoto: true, showsQr: true, layout: { size: "CR80", fields: ["NAME", "VALID_UNTIL"], accent: "ACCENT", showLogo: false } },
    });
  });
  it("needs a name of at most 80 characters and at least one field", () => {
    expect(parseTemplateForm({ ...valid, name: " " })).toEqual({ ok: false, errors: { name: "required" } });
    expect(parseTemplateForm({ ...valid, name: "x".repeat(81) })).toMatchObject({ ok: false, errors: { name: "long" } });
    expect(parseTemplateForm({ ...valid, fields: [] })).toMatchObject({ ok: false, errors: { fields: "none" } });
  });
  it("takes a validity of 1 to 36 months, an empty one as 12", () => {
    for (const bad of ["0", "37", "x", "1.5"]) expect(parseTemplateForm({ ...valid, validityMonths: bad })).toMatchObject({ ok: false, errors: { validityMonths: "range" } });
    const empty = parseTemplateForm({ ...valid, validityMonths: "" });
    expect(empty.ok && empty.body.validityMonths).toBe(12);
    const max = parseTemplateForm({ ...valid, validityMonths: "36" });
    expect(max.ok && max.body.validityMonths).toBe(36);
  });
  it("starts an edit from the stored template and never sends the kind of card again", () => {
    const form = formFromTemplate({ active: true, createdAt: "2026-01-01T00:00:00Z", id: "t", layout: { fields: ["NAME"], accent: "NEUTRAL", showLogo: false }, name: "Staff", showsPhoto: false, showsQr: true, subjectType: "STAFF", validityMonths: 24 });
    expect(form).toMatchObject({ name: "Staff", subjectType: "STAFF", validityMonths: "24", fields: ["NAME"], accent: "NEUTRAL", showLogo: false, showsPhoto: false });
    const parsed = parseTemplateForm(form);
    expect(parsed.ok && patchFromForm(parsed.body)).not.toHaveProperty("subjectType");
  });
});
