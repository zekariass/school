import { api } from '@/lib/api';
import { assertOk, request, unwrap } from '@/lib/api-error';

import { PAYOUT_PAGE } from './keys';
import type { PayoutAccountCreate, PayoutCreate } from './types';

/**
 * One call per endpoint of the tutor's payouts. Only the payout request carries an `Idempotency-Key` (the caller keeps it for a
 * retry of the same body). Adding an account carries none on purpose: the idempotency store would hash a short account number,
 * and the API refuses a repeat of the same number itself. Withdraw and remove carry none (a repeat is answered by the API).
 */

export const fetchPayoutMethods = () => request(async () => unwrap(await api.GET('/api/v1/tutoring/wallet/payout-methods')));

export const fetchPayoutAccounts = () => request(async () => unwrap(await api.GET('/api/v1/tutoring/wallet/payout-accounts')));

export const fetchPayoutTerms = () => request(async () => unwrap(await api.GET('/api/v1/tutoring/wallet/payout-terms')));

/** The typed number is the body: called only from the account sheet's one-shot mutation (`send.ts`), never from a query. */
export const addPayoutAccount = (body: PayoutAccountCreate) => request(async () => unwrap(await api.POST('/api/v1/tutoring/wallet/payout-accounts', { body })));

export const removePayoutAccount = (accountId: string) =>
  request(async () => assertOk(await api.DELETE('/api/v1/tutoring/wallet/payout-accounts/{accountId}', { params: { path: { accountId } } })));

export const fetchPayouts = (cursor: string | undefined) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/wallet/payouts', { params: { query: { limit: PAYOUT_PAGE, ...(cursor ? { cursor } : {}) } } })));

export const requestPayout = (body: PayoutCreate, idempotencyKey: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/wallet/payouts', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

export const withdrawPayout = (payoutId: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/wallet/payouts/{payoutId}/withdraw', { params: { path: { payoutId } } })));
