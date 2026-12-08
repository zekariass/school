import { randomUUID } from 'expo-crypto';
import * as WebBrowser from 'expo-web-browser';
import { useCallback, useRef, useState } from 'react';

import type { Payable } from '@/lib/fees/checkout';
import { runPayment } from '@/lib/fees/pay-flow';
import type { InvoiceAtStart } from '@/lib/fees/receipt-watch';
import { readPaymentForCheckout, startPayment } from '@/lib/fees/requests';

export type PayState =
  | { kind: 'idle' }
  /** The payment is being started or the provider's page is open: nothing can be pressed again. */
  | { kind: 'working' }
  | { kind: 'failed'; error: unknown }
  /** The API's link was not an https address: nothing is opened. */
  | { kind: 'unsafe' };

/**
 * The screen's side of `runPayment` (`lib/fees/pay-flow.ts`):
 *  - a second press while one is running does nothing (`busy`, a ref, so even two taps before the screen redraws start one payment);
 *  - the checkout link is used once, in the in-app browser, and never kept (it lives inside one call of `runPayment`);
 *  - when the browser is closed (or on Android, at once: a custom tab gives no "closed" signal) `onStarted` is called with the
 *    payment's id and the app goes to the status screen, which asks the server.
 */
export function usePayFlow(onStarted: (paymentId: string) => void) {
  const busy = useRef(false);
  const [state, setState] = useState<PayState>({ kind: 'idle' });

  const run = useCallback(
    async (payable: Payable, invoice: Omit<InvoiceAtStart, 'since'>) => {
      if (busy.current) return;
      busy.current = true;
      setState({ kind: 'working' });
      try {
        const result = await runPayment(payable, invoice, {
          newKey: randomUUID,
          start: startPayment,
          read: readPaymentForCheckout,
          open: (url) => WebBrowser.openBrowserAsync(url),
        });
        if (result.kind === 'failed') setState({ kind: 'failed', error: result.error });
        else if (result.kind === 'unsafe') setState({ kind: 'unsafe' });
        else {
          setState({ kind: 'idle' });
          if (result.kind === 'started') onStarted(result.paymentId);
        }
      } finally {
        busy.current = false;
      }
    },
    [onStarted],
  );

  return { state, run };
}
