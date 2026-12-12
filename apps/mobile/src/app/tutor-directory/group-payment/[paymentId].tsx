import { useLocalSearchParams } from 'expo-router';

import { PaymentStatus, Unknown } from '@/components/fees/payment-status';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/fees/model';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The status of the payment of a held group-class place: what the server says, never what the provider's page or a redirect said (the
 * same screen as the school fees' and the lessons' status, with the class's words). The app arrives here when the payer is back from
 * the provider's page. Only two ids are in the route.
 */
export default function GroupPaymentScreen() {
  const { spacing } = useAppTheme();
  const { paymentId, enrolmentId } = useLocalSearchParams<{ paymentId: string; enrolmentId?: string }>();
  const groupId = isUuid(enrolmentId) ? enrolmentId : null;
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      {isUuid(paymentId) && groupId ? <PaymentStatus key={paymentId} paymentId={paymentId} invoiceId={null} groupId={groupId} /> : <Unknown group />}
    </Screen>
  );
}
