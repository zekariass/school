import { describe, expect, it } from "vitest";
import { allowedStatusChanges, needsConfirmation } from "./school-status";

describe("allowedStatusChanges", () => {
  it("never returns to onboarding and never changes an archived school", () => {
    expect(allowedStatusChanges("ONBOARDING")).toEqual(["ACTIVE", "SUSPENDED", "ARCHIVED"]);
    expect(allowedStatusChanges("ACTIVE")).toEqual(["SUSPENDED", "ARCHIVED"]);
    expect(allowedStatusChanges("SUSPENDED")).toEqual(["ACTIVE", "ARCHIVED"]);
    expect(allowedStatusChanges("ARCHIVED")).toEqual([]);
  });
});

describe("needsConfirmation", () => {
  it("asks before suspending or archiving, not before activating", () => {
    expect(needsConfirmation("SUSPENDED")).toBe(true);
    expect(needsConfirmation("ARCHIVED")).toBe(true);
    expect(needsConfirmation("ACTIVE")).toBe(false);
    expect(needsConfirmation("ONBOARDING")).toBe(false);
  });
});
