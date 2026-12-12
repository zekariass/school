import { randomUUID } from 'expo-crypto';
import * as WebBrowser from 'expo-web-browser';
import { useCallback, useEffect, useRef, useState } from 'react';

import type { PayDeps } from '@/lib/fees/pay-flow';
import { readPaymentForCheckout, startPayment } from '@/lib/fees/requests';
import { runLessonPayment, type LessonPayResult } from '@/lib/lessons/pay-flow';

export type LessonPayState =
  | { kind: 'idle' }
  /** The payment is being started or the provider's page is open: nothing can be pressed again. */
  | { kind: 'working' }
  | { kind: 'failed'; error: unknown }
  /** The API's link was not an https address: nothing is opened. */
  | { kind: 'unsafe' };

/**
 * The screen's side of `runLessonPayment` (`lib/lessons/pay-flow.ts`): a second press while one is running does nothing, the
 * checkout link is used once in the in-app browser and never kept, and when the browser is closed (on Android at once: a custom tab
 * gives no "closed" signal) `onStarted` is called with the payment's id and the app goes to the status screen, which asks the server.
 * The group-class place's payment is the same hook with `runGroupPayment` as the runner (M47).
 */
export function useLessonPay(onStarted: (paymentId: string) => void, runner: (id: string, deps: PayDeps) => Promise<LessonPayResult> = runLessonPayment) {
  const busy = useRef(false);
  const mounted = useRef(true);
  const [state, setState] = useState<LessonPayState>({ kind: 'idle' });

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const run = useCallback(
    async (bookingId: string) => {
      if (busy.current) return;
      busy.current = true;
      setState({ kind: 'working' });
      try {
        const result = await runner(bookingId, {
          newKey: randomUUID,
          start: startPayment,
          read: readPaymentForCheckout,
          open: (url) => WebBrowser.openBrowserAsync(url),
        });
        if (!mounted.current) return;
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
    [onStarted, runner],
  );

  return { state, run };
}
