import { router } from 'expo-router';
import { useEffect } from 'react';
import { ActivityIndicator } from 'react-native';

import { Screen } from '@/components/ui';
import { getPendingPayment } from '@/lib/fees/pending';

/**
 * Where a link from the payment provider's page lands (`+native-intent` maps `/payments/return` here and drops everything the
 * provider appended). The address is never read: this screen only looks for the payment this phone started (two ids in memory)
 * and goes to its status, which asks the server. A phone that does not know a payment (the app was restarted, another phone)
 * goes to the status screen's honest "we cannot tell which payment this was", never to a guess.
 */
export default function Returned() {
  useEffect(() => {
    const pending = getPendingPayment();
    if (pending) router.replace({ pathname: '/fees/payment/[paymentId]', params: { paymentId: pending.paymentId, invoiceId: pending.invoiceId } });
    else router.replace('/fees/payment/unknown');
  }, []);
  return (
    <Screen>
      <ActivityIndicator />
    </Screen>
  );
}
