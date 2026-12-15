import { PASSWORD_MAX, PASSWORD_MIN } from "./constants";

/** The fields of the change-password form. `current` is asked only when the account already has a password. */
export interface PasswordChangeInput {
  current: string;
  next: string;
  confirm: string;
  /** From `GET /me.hasPassword`: setting a first password needs no current one. */
  needsCurrent: boolean;
}

export type PasswordField = "current" | "next" | "confirm";

/** What is wrong with a field, as the last part of a message key (`account.password.errors.<reason>`). */
export type PasswordFieldReason = "required" | "tooShort" | "tooLong" | "sameAsCurrent" | "mismatch";

export type PasswordChangeErrors = Partial<Record<PasswordField, PasswordFieldReason>>;

/**
 * The checks the form makes before it calls `PUT /me/password`: the same minimum and maximum as the API (`PasswordPolicy`), a
 * new password different from the current one and typed twice the same. The API checks again and alone decides whether the
 * password is too common or holds the person's name. Passwords are compared exactly as typed (never trimmed).
 */
export function checkPasswordChange(input: PasswordChangeInput): PasswordChangeErrors {
  const errors: PasswordChangeErrors = {};
  if (input.needsCurrent && input.current.length === 0) errors.current = "required";
  if (input.next.length === 0) errors.next = "required";
  else if (input.next.length < PASSWORD_MIN) errors.next = "tooShort";
  else if (input.next.length > PASSWORD_MAX) errors.next = "tooLong";
  else if (input.needsCurrent && input.next === input.current) errors.next = "sameAsCurrent";
  if (!errors.next && input.confirm !== input.next) errors.confirm = "mismatch";
  return errors;
}

export function hasPasswordErrors(errors: PasswordChangeErrors): boolean {
  return Object.keys(errors).length > 0;
}

/**
 * The field a refusal of `PUT /me/password` belongs beside, from the problem's `code`: a wrong current password beside the
 * current one, a password the policy refuses beside the new one; anything else (a rate limit, "sign in again") is shown for the
 * whole form. The API's own sentence (`problem.detail`) is what is shown.
 */
export function passwordProblemField(code: string | null | undefined): Exclude<PasswordField, "confirm"> | null {
  if (!code) return null;
  if (code === "password.current_invalid") return "current";
  if (code.startsWith("password.")) return "next";
  return null;
}
