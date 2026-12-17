/**
 * The second factor (U-51), shared by the web and the phone: what a person types when the API asks for it. Either the six digits of
 * an authenticator app (TOTP) or one of the recovery codes shown once at enrolment (ten characters of an alphabet without
 * look-alikes, written `xxxxx-xxxxx`; case, spaces and hyphens do not matter). These helpers only shape the input; the API decides
 * whether a code is right. A code lives in component state only: never in a URL, storage, a query key or a log.
 */

export const TOTP_CODE_LENGTH = 6;
export const RECOVERY_CODE_LENGTH = 10;
const GROUP = 5;
/** The alphabet of recovery codes (the backend's `RecoveryCodes.ALPHABET`). */
export const RECOVERY_CODE_ALPHABET = 'abcdefghjkmnpqrstuvwxyz23456789';

export type SecondFactorCode = { kind: 'totp'; code: string } | { kind: 'recovery'; code: string };

/** Keeps the digits of an app code, at most six. */
export function normalizeTotpCode(input: string): string {
  return input.replace(/\D/g, '').slice(0, TOTP_CODE_LENGTH);
}

/** Keeps the letters and digits of a recovery code, lower-cased, at most ten. */
export function normalizeRecoveryCode(input: string): string {
  return input
    .replace(/[^A-Za-z0-9]/g, '')
    .toLowerCase()
    .slice(0, RECOVERY_CODE_LENGTH);
}

/** As the person types: "abcdefghjk" gives "abcde-fghjk". */
export function formatRecoveryCode(input: string): string {
  const code = normalizeRecoveryCode(input);
  return code.length <= GROUP ? code : `${code.slice(0, GROUP)}-${code.slice(GROUP)}`;
}

/** The code to send, or null while it is incomplete or cannot be one (the API still decides whether it is right). */
export function parseSecondFactorCode(input: string): SecondFactorCode | null {
  const trimmed = input.trim();
  if (/^[\d\s]+$/.test(trimmed)) {
    const digits = normalizeTotpCode(trimmed);
    return digits.length === TOTP_CODE_LENGTH && trimmed.replace(/\s/g, '').length === TOTP_CODE_LENGTH
      ? { kind: 'totp', code: digits }
      : null;
  }
  const recovery = normalizeRecoveryCode(trimmed);
  if (trimmed.replace(/[\s-]/g, '').length !== RECOVERY_CODE_LENGTH || recovery.length !== RECOVERY_CODE_LENGTH) return null;
  if (![...recovery].every((char) => RECOVERY_CODE_ALPHABET.includes(char))) return null;
  return { kind: 'recovery', code: formatRecoveryCode(recovery) };
}

/** What a refusal of the API asks for (U-51): a code for this action, a code for this session, or setting the factor up. */
export type SecondFactorDemand = 'step_up' | 'verify' | 'enrol';

const DEMANDS: Readonly<Record<string, SecondFactorDemand>> = {
  'mfa.step_up_required': 'step_up',
  'mfa.verification_required': 'verify',
  'mfa.enrolment_required': 'enrol',
};

/** The demand in a problem body (`{ code }`), or null for any other answer. */
export function secondFactorDemand(problem: unknown): SecondFactorDemand | null {
  if (typeof problem !== 'object' || problem === null) return null;
  const code = (problem as { code?: unknown }).code;
  return typeof code === 'string' ? (DEMANDS[code] ?? null) : null;
}
