import { describe, expect, it } from "vitest";
import { isGuardianOnly } from "./guardian-only";

const membership = (type: string) => ({ type }) as never;

describe("isGuardianOnly", () => {
  it("is true for a guardian, and for somebody who holds nothing yet (a parent whose link still waits)", () => {
    expect(isGuardianOnly({ memberships: [membership("GUARDIAN")], scopes: [] })).toBe(true);
    expect(isGuardianOnly({ memberships: [], scopes: [] })).toBe(true);
  });

  it("is false as soon as the person is staff, a student or holds a grant anywhere", () => {
    expect(isGuardianOnly({ memberships: [membership("GUARDIAN"), membership("TEACHER")], scopes: [] })).toBe(false);
    expect(isGuardianOnly({ memberships: [membership("STUDENT")], scopes: [] })).toBe(false);
    expect(isGuardianOnly({ memberships: [membership("GUARDIAN")], scopes: [{ permissions: [] } as never] })).toBe(false);
  });
});
