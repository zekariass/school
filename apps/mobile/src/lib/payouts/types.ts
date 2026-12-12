import type { components } from '@school/api-client';

type S = components['schemas'];

export type PayoutMethod = S['TutorPayoutMethod'];
export type PayoutAccount = S['TutorPayoutAccount'];
export type PayoutAccountCreate = S['TutorPayoutAccountCreateRequest'];
export type Payout = S['TutorPayout'];
export type PayoutPage = S['CursorPageTutorPayout'];
export type PayoutCreate = S['TutorPayoutCreateRequest'];
export type PayoutAccountStatus = NonNullable<PayoutAccount['status']>;
export type PayoutStatus = NonNullable<Payout['status']>;
/** The terms as the API sends them (every field optional in the generated type) and as the screens use them (all there). */
export type PayoutTermsAnswer = S['TutorPayoutTerms'];
export interface PayoutTerms {
  countryCode: string;
  currencyCode: string;
  minimumMinor: number;
  availableMinor: number;
}

/** The states a payout request goes through, as the API names them (a new one fails `typecheck` until the screens have it). */
export const PAYOUT_STATUSES = ['REQUESTED', 'UNDER_REVIEW', 'APPROVED', 'PAID', 'REJECTED', 'FAILED', 'WITHDRAWN'] as const satisfies readonly PayoutStatus[];
export const ACCOUNT_STATUSES = ['UNVERIFIED', 'VERIFIED', 'REJECTED'] as const satisfies readonly PayoutAccountStatus[];
/** Why finance refused an account or a request, why a transfer came back: closed lists (the catalog has a sentence for each; anything else reads "other"). */
export const ACCOUNT_REJECT_REASONS = ['NAME_MISMATCH', 'ACCOUNT_NOT_FOUND', 'METHOD_NOT_SUPPORTED', 'DOCUMENTS_NEEDED', 'OTHER'] as const;
export const PAYOUT_REJECT_REASONS = ['ACCOUNT_PROBLEM', 'BALANCE_CHANGED', 'UNDER_INVESTIGATION', 'DUPLICATE', 'NOT_TRANSFERRED', 'ACCOUNT_ERASED', 'OTHER'] as const;
export const PAYOUT_FAIL_REASONS = ['RETURNED_BY_BANK', 'ACCOUNT_CLOSED', 'WRONG_ACCOUNT', 'OTHER'] as const;
