import { describe, expect, it } from "vitest";
import {
  EMPTY_FORMAT_FORM,
  confirmedRunRequest,
  dryRunRequest,
  formFromFormat,
  parseFormatForm,
  replacesActive,
  splitFormats,
  summarizeGeneration,
  yearOf,
  type Generation,
  type NumberFormat,
} from "./format";

const format = (over: Partial<NumberFormat>): NumberFormat => ({
  active: true,
  checkDigit: true,
  createdAt: "2026-12-01T00:00:00Z",
  id: "f1",
  includeYear: true,
  prefix: "AAS",
  resetPolicy: "NEVER",
  seqWidth: 5,
  ...over,
});

describe("parseFormatForm", () => {
  it("builds the request with an upper-cased prefix and the defaults", () => {
    const parsed = parseFormatForm({ ...EMPTY_FORMAT_FORM, prefix: " aas " });
    expect(parsed).toEqual({ ok: true, body: { prefix: "AAS", includeYear: true, seqWidth: 5, checkDigit: true, resetPolicy: "NEVER" } });
  });
  it("sends the campus only when one is chosen", () => {
    const parsed = parseFormatForm({ ...EMPTY_FORMAT_FORM, campusId: "c1" });
    expect(parsed.ok && parsed.body.campusId).toBe("c1");
  });
  it("refuses a prefix with other characters or more than 12", () => {
    expect(parseFormatForm({ ...EMPTY_FORMAT_FORM, prefix: "A-S" })).toEqual({ ok: false, errors: { prefix: "invalid" } });
    expect(parseFormatForm({ ...EMPTY_FORMAT_FORM, prefix: "ABCDEFGHIJKLM" })).toMatchObject({ ok: false });
  });
  it("takes a width from 3 to 9 and an empty one as the default", () => {
    expect(parseFormatForm({ ...EMPTY_FORMAT_FORM, seqWidth: "2" })).toEqual({ ok: false, errors: { seqWidth: "range" } });
    expect(parseFormatForm({ ...EMPTY_FORMAT_FORM, seqWidth: "10" })).toMatchObject({ ok: false });
    expect(parseFormatForm({ ...EMPTY_FORMAT_FORM, seqWidth: "x" })).toMatchObject({ ok: false });
    const empty = parseFormatForm({ ...EMPTY_FORMAT_FORM, seqWidth: "" });
    expect(empty.ok && empty.body.seqWidth).toBe(5);
    const nine = parseFormatForm({ ...EMPTY_FORMAT_FORM, seqWidth: "9" });
    expect(nine.ok && nine.body.seqWidth).toBe(9);
  });
  it("needs the year in the number for a yearly sequence", () => {
    expect(parseFormatForm({ ...EMPTY_FORMAT_FORM, includeYear: false, resetPolicy: "YEARLY" })).toEqual({ ok: false, errors: { resetPolicy: "needsYear" } });
    expect(parseFormatForm({ ...EMPTY_FORMAT_FORM, includeYear: true, resetPolicy: "YEARLY" }).ok).toBe(true);
  });
});

describe("formats", () => {
  it("lists the school's active format before a campus's and keeps the history apart", () => {
    const list = [format({ id: "old", active: false }), format({ id: "campus", campusId: "c1" }), format({ id: "school" })];
    const { active, history } = splitFormats(list);
    expect(active.map((f) => f.id)).toEqual(["school", "campus"]);
    expect(history.map((f) => f.id)).toEqual(["old"]);
  });
  it("finds the active format a new one would replace, by scope", () => {
    const list = [format({ id: "school" }), format({ id: "campus", campusId: "c1" }), format({ id: "old", active: false })];
    expect(replacesActive(list, "")?.id).toBe("school");
    expect(replacesActive(list, "c1")?.id).toBe("campus");
    expect(replacesActive(list, "c2")).toBeUndefined();
  });
  it("starts a new form from an existing format", () => {
    expect(formFromFormat(format({ prefix: "X1", seqWidth: 6, resetPolicy: "YEARLY", campusId: "c1", checkDigit: false }))).toEqual({
      prefix: "X1",
      includeYear: true,
      seqWidth: "6",
      checkDigit: false,
      resetPolicy: "YEARLY",
      campusId: "c1",
    });
  });
  it("reads the year of a school-local date", () => expect(yearOf("2026-12-02")).toBe(2026));
});

describe("bulk numbering", () => {
  const result = (over: Partial<Generation>): Generation => ({ batch: 3, dryRun: true, first: "AAS/26/00001-4", last: "AAS/26/00003-0", order: [], orderTruncated: false, total: 3, withoutFormat: 0, ...over });
  it("asks for a dry run first and carries the shown count into the run", () => {
    expect(dryRunRequest()).toEqual({ dryRun: true });
    expect(confirmedRunRequest({ total: 480 })).toEqual({ dryRun: false, expectedCount: 480 });
  });
  it("summarizes the dry run", () => {
    expect(summarizeGeneration(result({}))).toEqual({ total: 3, batch: 3, first: "AAS/26/00001-4", last: "AAS/26/00003-0", withoutFormat: 0, needsMoreCalls: false, canRun: true });
  });
  it("says when more than one call is needed and when there is nothing to run", () => {
    expect(summarizeGeneration(result({ total: 6000, batch: 5000 })).needsMoreCalls).toBe(true);
    const none = summarizeGeneration(result({ total: 0, batch: 0, first: undefined, last: undefined }));
    expect(none.canRun).toBe(false);
    expect(none.first).toBeNull();
  });
});
