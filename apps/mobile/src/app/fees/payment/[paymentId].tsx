import { useLocalSearchParams } from 'expo-router';

import { PaymentStatus, Unknown } from '@/components/fees/payment-status';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/fees/model';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The status of one payment: what the server says, never what the provider's page or a redirect said. The app arrives here when
 * the payer is back from the provider's page (or opens it from the invoice's "check its status"). Only ids are in the route.
 */
export default function PaymentScreen() {
  const { spacing } = useAppTheme();
  const { paymentId, invoiceId } = useLocalSearchParams<{ paymentId: string; invoiceId?: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      {isUuid(paymentId) ? <PaymentStatus key={paymentId} paymentId={paymentId} invoiceId={isUuid(invoiceId) ? invoiceId : null} /> : <Unknown />}
    </Screen>
  );
}
