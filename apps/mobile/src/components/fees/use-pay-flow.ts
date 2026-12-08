import { randomUUID } from 'expo-crypto';
import * as WebBrowser from 'expo-web-browser';
import { useCallback, useRef, useState } from 'react';

import { ApiRequestError } from '@/lib/api-error';
import { afterStart, type Payable } from '@/lib/fees/checkout';
import { settlePayKey, takePayKey } from '@/lib/fees/pay-key';
import { rememberPendingPayment } from '@/lib/fees/pending';
import { startPayment } from '@/lib/fees/requests';

export type PayState =
  | { kind: 'idle' }
  /** The payment is being started or the provider's page is open: nothing can be pressed again. */
  | { kind: 'working' }
  | { kind: 'failed'; error: unknown }
  /** The API's link was not an https address: nothing is opened. */
  | { kind: 'unsafe' };

/**
 * Starting to pay and handing over to the provider's page, as one guarded flow:
 *  - a second press while one is running does nothing (`busy`, a ref, so even two taps before the screen redraws start one payment);
 *  - the `Idempotency-Key` is kept while the same request is retried after a failure that gave no answer, and dropped after any answer
 *    (`lib/fees/pay-key.ts`);
 *  - the checkout link is used once, in the in-app browser, and never kept (it lives in a local variable);
 *  - when the browser is closed (or on Android, at once: a custom tab gives no "closed" signal) `onStarted` is called with the
 *    payment's id and the app goes to the status screen, which asks the server. This flow never says anything was paid.
 */
export function usePayFlow(invoiceId: string, onStarted: (paymentId: string) => void) {
  const busy = useRef(false);
  const [state, setState] = useState<PayState>({ kind: 'idle' });

  const run = useCallback(
    async (payable: Payable) => {
      if (busy.current) return;
      busy.current = true;
      setState({ kind: 'working' });
      try {
        let payment;
        try {
          payment = await startPayment(payable, takePayKey(payable, randomUUID));
        } catch (error) {
          settlePayKey(payable, { ok: false, status: error instanceof ApiRequestError ? error.status : undefined });
          setState({ kind: 'failed', error });
          return;
        }
        settlePayKey(payable, { ok: true });
        rememberPendingPayment({ paymentId: payment.id, invoiceId });
        const next = afterStart(payment);
        if (next.kind === 'unsafe') {
          setState({ kind: 'unsafe' });
          return;
        }
        if (next.kind === 'open') {
          try {
            await WebBrowser.openBrowserAsync(next.url);
          } catch {
            // The page could not be shown: the status screen still asks the server about this payment.
          }
        }
        setState({ kind: 'idle' });
        onStarted(payment.id);
      } finally {
        busy.current = false;
      }
    },
    [invoiceId, onStarted],
  );

  const reset = useCallback(() => setState({ kind: 'idle' }), []);
  return { state, run, reset };
}
