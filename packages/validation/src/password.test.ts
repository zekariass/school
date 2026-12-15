import { describe, expect, it } from "vitest";
import { PASSWORD_MAX, PASSWORD_MIN } from "./constants";
import { checkPasswordChange, hasPasswordErrors, passwordProblemField } from "./password";

const GOOD = "river-lamp-orange-7";

describe("checkPasswordChange", () => {
  it("accepts a good change", () => {
    expect(checkPasswordChange({ current: "old-password-123", next: GOOD, confirm: GOOD, needsCurrent: true })).toEqual({});
  });

  it("asks for the current password only when the account has one", () => {
    expect(checkPasswordChange({ current: "", next: GOOD, confirm: GOOD, needsCurrent: true })).toEqual({ current: "required" });
    expect(checkPasswordChange({ current: "", next: GOOD, confirm: GOOD, needsCurrent: false })).toEqual({});
  });

  it("applies the API's minimum and maximum", () => {
    const short = "a".repeat(PASSWORD_MIN - 1);
    const long = "a".repeat(PASSWORD_MAX + 1);
    expect(checkPasswordChange({ current: "x", next: short, confirm: short, needsCurrent: true }).next).toBe("tooShort");
    expect(checkPasswordChange({ current: "x", next: long, confirm: long, needsCurrent: true }).next).toBe("tooLong");
    expect(checkPasswordChange({ current: "x", next: "a".repeat(PASSWORD_MIN), confirm: "a".repeat(PASSWORD_MIN), needsCurrent: true })).toEqual({});
  });

  it("refuses the same password again and a confirmation that differs", () => {
    expect(checkPasswordChange({ current: GOOD, next: GOOD, confirm: GOOD, needsCurrent: true })).toEqual({ next: "sameAsCurrent" });
    expect(checkPasswordChange({ current: "x", next: GOOD, confirm: `${GOOD} `, needsCurrent: true })).toEqual({ confirm: "mismatch" });
  });

  it("says nothing about the confirmation while the new password itself is wrong", () => {
    expect(checkPasswordChange({ current: "x", next: "", confirm: "abc", needsCurrent: true })).toEqual({ next: "required" });
  });

  it("never trims: spaces are part of a password", () => {
    const spaced = ` ${GOOD} `;
    expect(checkPasswordChange({ current: "x", next: spaced, confirm: spaced, needsCurrent: true })).toEqual({});
    expect(checkPasswordChange({ current: "x", next: spaced, confirm: GOOD, needsCurrent: true })).toEqual({ confirm: "mismatch" });
  });

  it("hasPasswordErrors", () => {
    expect(hasPasswordErrors({})).toBe(false);
    expect(hasPasswordErrors({ confirm: "mismatch" })).toBe(true);
  });
});

describe("passwordProblemField", () => {
  it("puts each API refusal beside its field", () => {
    expect(passwordProblemField("password.current_invalid")).toBe("current");
    for (const code of ["password.too_weak", "password.too_long", "password.too_common", "password.contains_personal_info"]) {
      expect(passwordProblemField(code)).toBe("next");
    }
    for (const code of ["auth.reauthentication_required", "rate_limit.exceeded", "", null, undefined]) {
      expect(passwordProblemField(code)).toBeNull();
    }
  });
});
