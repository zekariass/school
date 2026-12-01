import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import {
  DEFAULT_CARD_FILTERS,
  RESULT_KEYS,
  cardQuery,
  classSessionBody,
  expiresSoon,
  hasMethod,
  isSuspected,
  limitNotices,
  liveCredential,
  methodsValue,
  parseMethodsText,
  parseSessionForm,
  parseTtlDays,
  qrProblemKind,
  resultKey,
  secondsUntilClose,
  sessionIsOpen,
  staffSessionBody,
  type CredentialView,
} from "./qr";

const problem = (status: number, code: string) => new ApiRequestError(status, { type: "t", title: "t", status, code, detail: "d" } as never);

const card = (over: Partial<CredentialView> = {}): CredentialView => ({
  id: "c1",
  subjectKind: "STUDENT",
  studentId: "s1",
  displayName: "Abebe",
  issuedAt: "2026-01-01T00:00:00Z",
  issuedBy: "u1",
  expiresAt: "2027-01-01T00:00:00Z",
  state: "LIVE",
  ...over,
});

describe("notice of the two known limits", () => {
  it("shows both in the settings, where the methods are switched on", () => {
    expect(limitNotices("settings")).toEqual(["rotating", "static"]);
    expect(limitNotices("settings", ["MANUAL"])).toEqual(["rotating", "static"]);
  });
  it("always shows the card limit on the cards page, and the code limit once rotating codes are on", () => {
    expect(limitNotices("cards", ["MANUAL"])).toEqual(["static"]);
    expect(limitNotices("cards", undefined)).toEqual(["static"]);
    expect(limitNotices("cards", ["MANUAL", "QR_ROTATING"])).toEqual(["static", "rotating"]);
  });
});

describe("the methods setting", () => {
  it("always keeps manual marking, in a fixed order", () => {
    expect(methodsValue(["QR_STATIC", "QR_ROTATING"])).toEqual(["MANUAL", "QR_ROTATING", "QR_STATIC"]);
    expect(methodsValue([])).toEqual(["MANUAL"]);
    expect(methodsValue(["NFC", "QR_STATIC"])).toEqual(["MANUAL", "QR_STATIC"]);
  });
  it("reads the editor's text and falls back to manual only", () => {
    expect(parseMethodsText('["MANUAL","QR_ROTATING"]')).toEqual(["MANUAL", "QR_ROTATING"]);
    expect(parseMethodsText("not json")).toEqual(["MANUAL"]);
    expect(parseMethodsText('{"a":1}')).toEqual(["MANUAL"]);
  });
  it("tells whether a method is on", () => {
    expect(hasMethod(["MANUAL", "QR_STATIC"], "QR_STATIC")).toBe(true);
    expect(hasMethod(undefined, "QR_STATIC")).toBe(false);
  });
});

describe("the form that opens a session", () => {
  it("uses the defaults of the kind for an empty form", () => {
    expect(parseSessionForm("class", "", "")).toEqual({ ok: true, durationMinutes: 15 });
    expect(parseSessionForm("staff", " ", " ")).toEqual({ ok: true, durationMinutes: 60 });
  });
  it("accepts the limits of each kind and refuses the rest", () => {
    expect(parseSessionForm("class", "120", "0")).toEqual({ ok: true, durationMinutes: 120, lateAfterMinutes: 0 });
    expect(parseSessionForm("class", "121", "")).toEqual({ ok: false, errors: { duration: "range" } });
    expect(parseSessionForm("staff", "480", "600")).toEqual({ ok: true, durationMinutes: 480, lateAfterMinutes: 600 });
    expect(parseSessionForm("staff", "481", "")).toEqual({ ok: false, errors: { duration: "range" } });
    expect(parseSessionForm("class", "0", "")).toEqual({ ok: false, errors: { duration: "range" } });
    expect(parseSessionForm("class", "ten", "-1")).toEqual({ ok: false, errors: { duration: "invalid", late: "invalid" } });
    expect(parseSessionForm("class", "15", "601")).toEqual({ ok: false, errors: { late: "range" } });
  });
  it("names a subject only for a period roll", () => {
    const base = { subjectId: "sub1", durationMinutes: 15 };
    expect(classSessionBody({ ...base, slot: "P3" })).toEqual({ slot: "P3", subjectId: "sub1", durationMinutes: 15 });
    expect(classSessionBody({ ...base, slot: "DAY", lateAfterMinutes: 5 })).toEqual({ slot: "DAY", durationMinutes: 15, lateAfterMinutes: 5 });
    expect(classSessionBody({ slot: "P1", subjectId: null, durationMinutes: 10 })).toEqual({ slot: "P1", durationMinutes: 10 });
  });
  it("leaves out an unset campus and late threshold of a staff code", () => {
    expect(staffSessionBody({ campusId: null, durationMinutes: 60 })).toEqual({ durationMinutes: 60 });
    expect(staffSessionBody({ campusId: "c1", durationMinutes: 30, lateAfterMinutes: 10 })).toEqual({ campusId: "c1", durationMinutes: 30, lateAfterMinutes: 10 });
  });
  it("knows when a session is over", () => {
    expect(sessionIsOpen({ open: true, status: "OPEN" })).toBe(true);
    expect(sessionIsOpen({ open: false, status: "OPEN" })).toBe(false);
    expect(sessionIsOpen({ open: true, status: "CLOSED" })).toBe(false);
    expect(secondsUntilClose({ closesAt: "2026-12-01T08:15:00Z" }, Date.parse("2026-12-01T08:14:30.500Z"))).toBe(29);
    expect(secondsUntilClose({ closesAt: "2026-12-01T08:15:00Z" }, Date.parse("2026-12-01T09:00:00Z"))).toBe(0);
  });
});

describe("the API's refusals", () => {
  it("maps the codes the screens act on", () => {
    expect(qrProblemKind(problem(409, "attendance.qr_session_closed"))).toBe("closed");
    expect(qrProblemKind(problem(409, "attendance.checkin_changed"))).toBe("changed");
    expect(qrProblemKind(problem(404, "attendance.checkin_not_found"))).toBe("notFound");
    expect(qrProblemKind(problem(403, "attendance.method_disabled"))).toBe("methodOff");
    expect(qrProblemKind(problem(403, "attendance.school_not_active"))).toBe("schoolInactive");
    expect(qrProblemKind(problem(403, "attendance.feature_disabled"))).toBe("featureOff");
    expect(qrProblemKind(problem(403, "staff_attendance.disabled"))).toBe("featureOff");
    expect(qrProblemKind(problem(409, "attendance.session_locked"))).toBe("locked");
    expect(qrProblemKind(problem(409, "attendance.credential_exists"))).toBe("credentialExists");
    expect(qrProblemKind(problem(429, "attendance.checkin_rate_limited"))).toBe("rateLimited");
  });
  it("falls back to the status for codes it does not know", () => {
    expect(qrProblemKind(problem(403, "something.else"))).toBe("denied");
    expect(qrProblemKind(problem(404, "something.else"))).toBe("notFound");
    expect(qrProblemKind(problem(500, "boom"))).toBe("other");
    expect(qrProblemKind(new Error("network"))).toBe("other");
  });
  it("maps every result code to a message key and never mistakes an unknown one for a success", () => {
    expect(resultKey("ACCEPTED")).toBe("accepted");
    expect(resultKey("REJECTED_REVOKED")).toBe("revoked");
    expect(resultKey("REJECTED_CONFLICT")).toBe("conflict");
    expect(resultKey("REJECTED_SOMETHING_NEW")).toBe("invalid");
    expect(resultKey(undefined)).toBe("invalid");
    expect(Object.keys(RESULT_KEYS)).toHaveLength(8);
  });
});

describe("cards", () => {
  it("accepts an empty validity (the API default) or 1 to 1095 whole days", () => {
    expect(parseTtlDays("")).toEqual({ ok: true, ttlDays: undefined });
    expect(parseTtlDays(" 30 ")).toEqual({ ok: true, ttlDays: 30 });
    expect(parseTtlDays("1095")).toEqual({ ok: true, ttlDays: 1095 });
    for (const bad of ["0", "1096", "-3", "2.5", "abc", "1e3"]) expect(parseTtlDays(bad)).toEqual({ ok: false });
  });
  it("finds the live card and the copy alert", () => {
    const list = [card({ id: "new", state: "LIVE" }), card({ id: "old", state: "REVOKED" })];
    expect(liveCredential(list)?.id).toBe("new");
    expect(liveCredential([card({ state: "EXPIRED" })])).toBeUndefined();
    expect(liveCredential(undefined)).toBeUndefined();
    expect(isSuspected(card({ suspectedCopyAt: "2026-02-01T00:00:00Z" }))).toBe(true);
    expect(isSuspected(card({ suspectedCopyAt: "2026-02-01T00:00:00Z", state: "REVOKED" }))).toBe(false);
    expect(isSuspected(card())).toBe(false);
  });
  it("nudges when a live card ends within 30 days", () => {
    const now = Date.parse("2026-12-01T00:00:00Z");
    expect(expiresSoon(card({ expiresAt: "2026-12-20T00:00:00Z" }), now)).toBe(true);
    expect(expiresSoon(card({ expiresAt: "2027-06-01T00:00:00Z" }), now)).toBe(false);
    expect(expiresSoon(card({ expiresAt: "2026-12-20T00:00:00Z", state: "REVOKED" }), now)).toBe(false);
  });
  it("builds the list query from the filters", () => {
    expect(cardQuery(DEFAULT_CARD_FILTERS)).toEqual({ state: "LIVE" });
    expect(cardQuery({ kind: "STAFF", state: "ALL", suspectedCopy: true })).toEqual({ kind: "STAFF", suspectedCopy: true });
  });
});
