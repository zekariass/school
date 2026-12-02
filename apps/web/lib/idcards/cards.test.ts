import { describe, expect, it } from "vitest";
import {
  DEFAULT_CARD_FILTERS,
  batchRequest,
  canHaveCard,
  cardListQuery,
  defaultTemplate,
  endsSoon,
  isIdCardsPrintPath,
  isPrintable,
  latestCard,
  liveCard,
  printableSheet,
  printedIds,
  sheetFromBatch,
  sheetFromIssued,
  type IdCard,
  type IdCardTemplate,
} from "./cards";

const card = (over: Partial<IdCard> = {}): IdCard => ({
  cardNo: "ID-000001",
  classNames: ["Grade 4A"],
  displayName: "Abebe Kebede",
  hasQr: true,
  id: "c1",
  issuedAt: "2026-12-01T08:00:00Z",
  schoolId: "s1",
  schoolName: "Sunrise",
  state: "ACTIVE",
  subjectType: "STUDENT",
  templateId: "t1",
  ...over,
});

const template = (over: Partial<IdCardTemplate>): IdCardTemplate => ({
  active: true,
  createdAt: "2026-01-01T00:00:00Z",
  id: "t1",
  layout: {},
  name: "T",
  showsPhoto: true,
  showsQr: true,
  subjectType: "STUDENT",
  validityMonths: 12,
  ...over,
});

describe("the live card", () => {
  it("is the active one, else the newest of any state", () => {
    const list = [card({ id: "new", state: "REVOKED" }), card({ id: "live" }), card({ id: "old", state: "REPLACED" })];
    expect(liveCard(list)?.id).toBe("live");
    expect(latestCard(list)?.id).toBe("live");
    expect(latestCard([card({ id: "new", state: "REVOKED" }), card({ id: "old", state: "REPLACED" })])?.id).toBe("new");
    expect(liveCard([])).toBeUndefined();
    expect(latestCard(undefined)).toBeUndefined();
  });
  it("is offered to an active or pending student only", () => {
    expect(canHaveCard("ACTIVE")).toBe(true);
    expect(canHaveCard("PENDING")).toBe(true);
    expect(canHaveCard(undefined)).toBe(true);
    expect(canHaveCard("TRANSFERRED")).toBe(false);
    expect(canHaveCard("WITHDRAWN")).toBe(false);
  });
});

describe("the default template", () => {
  it("is the newest active one of the kind", () => {
    const list = [template({ id: "old" }), template({ id: "new", createdAt: "2026-06-01T00:00:00Z" }), template({ id: "off", active: false, createdAt: "2026-12-01T00:00:00Z" }), template({ id: "staff", subjectType: "STAFF", createdAt: "2026-12-01T00:00:00Z" })];
    expect(defaultTemplate(list, "STUDENT")?.id).toBe("new");
    expect(defaultTemplate(list, "STAFF")?.id).toBe("staff");
    expect(defaultTemplate([], "STUDENT")).toBeUndefined();
  });
});

describe("the batch request", () => {
  it("needs a class and sends the template and the replace flag only when set", () => {
    expect(batchRequest({ classId: "", templateId: "", replaceExisting: false })).toBeNull();
    expect(batchRequest({ classId: "k1", templateId: "", replaceExisting: false })).toEqual({ classId: "k1" });
    expect(batchRequest({ classId: "k1", templateId: "t1", replaceExisting: true })).toEqual({ classId: "k1", templateId: "t1", replaceExisting: true });
  });
});

describe("the printable sheet", () => {
  it("keeps a card with a token and a card without a QR, and drops one that should carry a token and has none", () => {
    const answer = {
      items: [
        { card: card({ id: "a" }), qrPayload: "tok-a", studentId: "s1" },
        { card: card({ id: "b", hasQr: false }), studentId: "s2" },
        { card: card({ id: "c" }), qrPayload: " ", studentId: "s3" },
        { card: card({ id: "d" }), studentId: "s4" },
      ],
      skipped: [{ reason: "ALREADY_ISSUED", studentId: "s5" }],
    };
    const sheet = sheetFromBatch(answer, { title: "Grade 4A", backPath: "/s/x/id-cards" });
    expect(sheet.entries.map((e) => e.card.id)).toEqual(["a", "b"]);
    expect(sheet.entries[0]?.qrPayload).toBe("tok-a");
    expect(sheet.entries[1]?.qrPayload).toBeNull();
    expect(sheet.skipped).toBe(1);
  });
  it("never prints a token on a card that has no QR", () => {
    const sheet = sheetFromIssued({ card: card({ hasQr: false }), qrPayload: "leftover" }, { title: "A", backPath: "/" });
    expect(sheet.entries[0]?.qrPayload).toBeNull();
  });
  it("is printable only with cards", () => {
    expect(printableSheet(null)).toBeNull();
    expect(printableSheet({ title: "", backPath: "/", entries: [], skipped: 0 })).toBeNull();
    expect(printableSheet(sheetFromIssued({ card: card(), qrPayload: "t" }, { title: "A", backPath: "/" }))).not.toBeNull();
    expect(isPrintable({ card: card(), qrPayload: undefined })).toBe(false);
  });
  it("marks printed each live card once", () => {
    const sheet = sheetFromBatch(
      { items: [{ card: card({ id: "a" }), qrPayload: "1", studentId: "s1" }, { card: card({ id: "a" }), qrPayload: "1", studentId: "s1" }, { card: card({ id: "b", state: "REVOKED", hasQr: false }), studentId: "s2" }], skipped: [] },
      { title: "A", backPath: "/" },
    );
    expect(printedIds(sheet)).toEqual(["a"]);
  });
  it("knows its print route, so any other page drops the sheet", () => {
    expect(isIdCardsPrintPath("/s/sunrise/id-cards/print")).toBe(true);
    expect(isIdCardsPrintPath("/s/sunrise/id-cards/print/")).toBe(true);
    expect(isIdCardsPrintPath("/s/sunrise/id-cards")).toBe(false);
    expect(isIdCardsPrintPath("/s/sunrise/attendance-cards/print")).toBe(false);
  });
});

describe("the school's list", () => {
  it("sends only the filters that are set", () => {
    expect(cardListQuery(DEFAULT_CARD_FILTERS)).toEqual({ state: "ACTIVE" });
    expect(cardListQuery({ subjectType: "STAFF", state: "ALL" })).toEqual({ subjectType: "STAFF" });
    expect(cardListQuery({ subjectType: "ALL", state: "ALL" })).toEqual({});
  });
  it("nudges for a card that ends within a month, on the school's own today", () => {
    expect(endsSoon(card({ validUntil: "2026-12-20" }), "2026-12-02")).toBe(true);
    expect(endsSoon(card({ validUntil: "2027-06-01" }), "2026-12-02")).toBe(false);
    expect(endsSoon(card({ validUntil: "2026-12-20", state: "REVOKED" }), "2026-12-02")).toBe(false);
    expect(endsSoon(card({}), "2026-12-02")).toBe(false);
  });
});
