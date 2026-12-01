import { describe, expect, it } from "vitest";
import { isStudentAccount } from "./student-account";

const membership = (type: string) => ({ type }) as never;

describe("isStudentAccount", () => {
  it("is true only for school memberships that are all STUDENT with no grant anywhere", () => {
    expect(isStudentAccount({ memberships: [membership("STUDENT")], scopes: [] })).toBe(true);
    expect(isStudentAccount({ memberships: [membership("STUDENT"), membership("STUDENT")], scopes: [] })).toBe(true);
  });

  it("is false for nobody-yet accounts (a parent whose link still waits), guardians, staff and mixed accounts", () => {
    expect(isStudentAccount({ memberships: [], scopes: [] })).toBe(false);
    expect(isStudentAccount({ memberships: [membership("GUARDIAN")], scopes: [] })).toBe(false);
    expect(isStudentAccount({ memberships: [membership("STUDENT"), membership("TEACHER")], scopes: [] })).toBe(false);
    expect(isStudentAccount({ memberships: [membership("STUDENT")], scopes: [{ permissions: [] } as never] })).toBe(false);
  });
});
