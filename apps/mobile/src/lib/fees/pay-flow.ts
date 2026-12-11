import { ApiRequestError } from '@/lib/api-error';

import { afterStart, type AfterStart, type Payable } from './checkout';
import { settlePayKey, takePayKey } from './pay-key';
import { rememberPendingPayment } from './pending';
import { noteStarted, type InvoiceAtStart } from './receipt-watch';
import { feesEpoch } from './session-epoch';
import type { Payment } from './types';

/**
 * Starting to pay and handing over to the provider's page. Pure: the network, the browser and the key generator are handed in.
 * It never says anything was paid; whatever happens here, the status screen asks the server.
 */
export interface PayDeps {
  newKey: () => string;
  /** `replayed`: the server answered with the stored response of an earlier request that carried the same key. */
  start: (payable: Payable, idempotencyKey: string) => Promise<{ payment: Payment; replayed: boolean }>;
  /** The payment as stored now, with its link while it is open. */
  read: (paymentId: string) => Promise<Payment>;
  open: (url: string) => Promise<unknown>;
}

export type PayResult =
  /** Go to the status screen of this payment. */
  | { kind: 'started'; paymentId: string }
  /** The API's link was not an https address: nothing was opened and nothing is remembered. */
  | { kind: 'unsafe' }
  | { kind: 'failed'; error: unknown }
  /** The session ended while this was running: do nothing at all. */
  | { kind: 'ignored' };

/**
 * What to do with an answer. A replayed answer is a copy of what was true when it was first sent: the payment is read again and
 * only what it says now counts (nothing is opened for a payment that is no longer open, or that cannot be read).
 */
export async function stepAfterStart(payment: Payment, replayed: boolean, read: PayDeps['read']): Promise<AfterStart> {
  if (!replayed) return afterStart(payment);
  try {
    return afterStart(await read(payment.id));
  } catch {
    return { kind: 'check', outcome: 'pending' };
  }
}

export async function runPayment(payable: Payable, invoice: Omit<InvoiceAtStart, 'since'>, deps: PayDeps): Promise<PayResult> {
  const epoch = feesEpoch();
  const signedOut = () => feesEpoch() !== epoch;

  let answer: { payment: Payment; replayed: boolean };
  try {
    answer = await deps.start(payable, takePayKey(payable, deps.newKey));
  } catch (error) {
    if (signedOut()) return { kind: 'ignored' };
    const failure = error instanceof ApiRequestError ? error : undefined;
    settlePayKey(payable, { ok: false, status: failure?.status, code: failure?.problem?.code });
    return { kind: 'failed', error };
  }
  if (signedOut()) return { kind: 'ignored' };
  settlePayKey(payable, { ok: true });

  const { payment, replayed } = answer;
  const next = await stepAfterStart(payment, replayed, deps.read);
  if (signedOut()) return { kind: 'ignored' };
  if (next.kind === 'unsafe') return { kind: 'unsafe' };

  rememberPendingPayment({ paymentId: payment.id, invoiceId: invoice.invoiceId });
  noteStarted(payment.id, { ...invoice, since: payment.initiatedAt });
  if (next.kind === 'open') {
    try {
      await deps.open(next.url);
    } catch {
      // The page could not be shown: the status screen still asks the server about this payment.
    }
    if (signedOut()) return { kind: 'ignored' };
  }
  return { kind: 'started', paymentId: payment.id };
}
