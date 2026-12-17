import { describe, expect, it } from "vitest";
import { attemptNote, examResultsHref, familyExamsPath, splitExams } from "./model";

const card = (state: "SCHEDULED" | "OPEN" | "CLOSED", opensAt: string) => ({ state, opensAt });

describe("a guardian's exam list", () => {
  it("puts what is still to come first, soonest first, and the past after it, latest first", () => {
    const { upcoming, past } = splitExams([
      card("CLOSED", "2026-12-01T08:00:00Z"),
      card("SCHEDULED", "2026-12-20T08:00:00Z"),
      card("CLOSED", "2026-12-05T08:00:00Z"),
      card("OPEN", "2026-12-15T08:00:00Z"),
    ]);
    expect(upcoming.map((c) => c.opensAt)).toEqual(["2026-12-15T08:00:00Z", "2026-12-20T08:00:00Z"]);
    expect(past.map((c) => c.opensAt)).toEqual(["2026-12-05T08:00:00Z", "2026-12-01T08:00:00Z"]);
  });

  it("does not change the list it was given", () => {
    const input = [card("SCHEDULED", "2026-12-20T08:00:00Z"), card("OPEN", "2026-12-15T08:00:00Z")];
    splitExams(input);
    expect(input.map((c) => c.state)).toEqual(["SCHEDULED", "OPEN"]);
  });

  it("says that an exam which is over and was never started was missed, and otherwise what the API says", () => {
    expect(attemptNote({ attempt: "NOT_STARTED", state: "CLOSED" })).toBe("MISSED");
    expect(attemptNote({ attempt: "NOT_STARTED", state: "SCHEDULED" })).toBe("NOT_STARTED");
    expect(attemptNote({ attempt: "STARTED", state: "OPEN" })).toBe("STARTED");
    expect(attemptNote({ attempt: "HANDED_IN", state: "CLOSED" })).toBe("HANDED_IN");
  });

  it("links the results only when the API says they are published", () => {
    expect(examResultsHref({ resultsPublished: true }, "child-1")).toBe("/family/grades/child-1");
    expect(examResultsHref({ resultsPublished: false }, "child-1")).toBeNull();
  });

  it("keeps only ids in the route", () => {
    expect(familyExamsPath()).toBe("/family/exams");
    expect(familyExamsPath("0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f70")).toBe("/family/exams/0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f70");
  });
});
