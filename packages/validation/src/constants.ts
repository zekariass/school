/**
 * Limits shared by the form schemas and the screens. No imports: a screen that only needs a length (the sign-in
 * code field) takes it from here and loads the schemas (zod, the phone-number library) when the person submits.
 */
export const OTP_LENGTH = 6;
export const PASSWORD_MIN = 12;
export const PASSWORD_MAX = 128;
export const NAME_MAX = 100;
