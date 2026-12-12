import { ApiRequestError } from '@/lib/api-error';
import type { Payable } from '@/lib/fees/checkout';
import { stepAfterStart, type PayDeps } from '@/lib/fees/pay-flow';
import { settlePayKey, takePayKey } from '@/lib/fees/pay-key';
import { feesEpoch } from '@/lib/fees/session-epoch';

import { rememberLessonPayment } from './pending';

/**
 * Paying a held lesson: the same hand-off as the school fees (`lib/fees/pay-flow.ts`), for the payable type TUTORING_BOOKING. The
 * server starts the payment (no amount, currency or provider is sent), the checkout link is opened once in the in-app browser
 * and never kept, and whatever happens here the status screen asks the server what became of it: nothing in this file ever says
 * that anything was paid. The `Idempotency-Key` of the start is the fees' one (`pay-key.ts`): one key per payable, kept only
 * while whether the request was carried out is not known. A start that ends after sign-out does nothing.
 */
export type LessonPayResult =
  /** Go to the status screen of this payment. */
  | { kind: 'started'; paymentId: string }
  /** The API's link was not an https address: nothing was opened and nothing is remembered. */
  | { kind: 'unsafe' }
  | { kind: 'failed'; error: unknown }
  /** The session ended while this was running: do nothing at all. */
  | { kind: 'ignored' };

export const lessonPayable = (bookingId: string): Payable => ({ payableType: 'TUTORING_BOOKING', payableId: bookingId });

export const runLessonPayment = (bookingId: string, deps: PayDeps): Promise<LessonPayResult> => runPayableFlow(lessonPayable(bookingId), (paymentId) => rememberLessonPayment({ paymentId, bookingId }), deps);

/**
 * The hand-off for any payable of the tutoring marketplace (a held lesson, a held group-class place): `remember` stores the two ids
 * the way back from the provider's page needs, and is called only once the link is known to be safe.
 */
export async function runPayableFlow(payable: Payable, remember: (paymentId: string) => void, deps: PayDeps): Promise<LessonPayResult> {
  const epoch = feesEpoch();
  const signedOut = () => feesEpoch() !== epoch;

  let answer: Awaited<ReturnType<PayDeps['start']>>;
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

  remember(payment.id);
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
