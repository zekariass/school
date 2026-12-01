import { describe, expect, it } from "vitest";
import {
  EMPTY_OVERSIGHT,
  NOTE_MAX,
  REASON_MAX,
  REASON_MIN,
  formatCountdown,
  hasEnded,
  isEnding,
  noteProblem,
  oversightFromDraft,
  reasonProblem,
  secondsLeft,
} from "./support";

const ID = "3f2a9c1e-5b7d-4e8a-9a01-0c2d4e6f8a10";

describe("the reason of a support view", () => {
  it("needs 10 to 500 characters after trimming", () => {
    expect(reasonProblem("")).toBe("short");
    expect(reasonProblem(`  ${"a".repeat(REASON_MIN - 1)}  `)).toBe("short");
    expect(reasonProblem("a".repeat(REASON_MIN))).toBeNull();
    expect(reasonProblem("a".repeat(REASON_MAX))).toBeNull();
    expect(reasonProblem("a".repeat(REASON_MAX + 1))).toBe("long");
  });

  it("allows a lock note to be empty and caps it", () => {
    expect(noteProblem("")).toBeNull();
    expect(noteProblem("a".repeat(NOTE_MAX))).toBeNull();
    expect(noteProblem("a".repeat(NOTE_MAX + 1))).toBe("long");
  });
});

describe("the countdown", () => {
  const expiresAt = "2026-12-01T10:30:00Z";
  const at = (iso: string) => Date.parse(iso);

  it("counts whole seconds up to the end and rounds up", () => {
    expect(secondsLeft(expiresAt, at("2026-12-01T10:00:00Z"))).toBe(1800);
    expect(secondsLeft(expiresAt, at("2026-12-01T10:29:59.200Z"))).toBe(1);
    expect(secondsLeft(expiresAt, at("2026-12-01T10:29:30Z"))).toBe(30);
  });

  it("ends exactly at expiresAt and never goes negative", () => {
    expect(hasEnded(expiresAt, at("2026-12-01T10:29:59.999Z"))).toBe(false);
    expect(hasEnded(expiresAt, at("2026-12-01T10:30:00Z"))).toBe(true);
    expect(secondsLeft(expiresAt, at("2026-12-01T12:00:00Z"))).toBe(0);
  });

  it("treats an unreadable instant as ended", () => {
    expect(hasEnded("soon", Date.now())).toBe(true);
  });

  it("formats minutes and seconds, and hours when needed", () => {
    expect(formatCountdown(1781)).toBe("29:41");
    expect(formatCountdown(59)).toBe("00:59");
    expect(formatCountdown(0)).toBe("00:00");
    expect(formatCountdown(3600)).toBe("1:00:00");
    expect(formatCountdown(-5)).toBe("00:00");
  });

  it("warns in the last minute only", () => {
    expect(isEnding(61)).toBe(false);
    expect(isEnding(60)).toBe(true);
    expect(isEnding(1)).toBe(true);
    expect(isEnding(0)).toBe(false);
  });
});

describe("the oversight filters", () => {
  it("reads picked times on the clock of the display zone", () => {
    expect(
      oversightFromDraft({ agentId: ID.toUpperCase(), targetUserId: "", fromLocal: "2026-12-01T09:00", toLocal: "2026-12-01T18:00" }, "Europe/Berlin"),
    ).toEqual({ ok: true, filters: { agentId: ID, from: "2026-12-01T08:00:00.000Z", to: "2026-12-01T17:00:00.000Z" } });
  });

  it("is empty by default and refuses ids that are not whole, times that do not exist and a reversed range", () => {
    expect(oversightFromDraft(EMPTY_OVERSIGHT, "UTC")).toEqual({ ok: true, filters: {} });
    expect(oversightFromDraft({ ...EMPTY_OVERSIGHT, agentId: "abc", targetUserId: "12" }, "UTC")).toEqual({
      ok: false,
      problems: { agentId: "uuid", targetUserId: "uuid" },
    });
    expect(oversightFromDraft({ ...EMPTY_OVERSIGHT, fromLocal: "2027-03-28T02:30" }, "Europe/Berlin")).toEqual({
      ok: false,
      problems: { fromLocal: "time" },
    });
    expect(oversightFromDraft({ ...EMPTY_OVERSIGHT, fromLocal: "2026-12-02T10:00", toLocal: "2026-12-02T09:00" }, "UTC")).toEqual({
      ok: false,
      problems: { toLocal: "range" },
    });
  });
});
