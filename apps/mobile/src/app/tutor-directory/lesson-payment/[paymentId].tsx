import { useLocalSearchParams } from 'expo-router';

import { PaymentStatus, Unknown } from '@/components/fees/payment-status';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/fees/model';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The status of the payment of a held lesson: what the server says, never what the provider's page or a redirect said (the same
 * screen as the school fees' status, with the lesson's words). The app arrives here when the payer is back from the provider's
 * page. Only two ids are in the route.
 */
export default function LessonPaymentScreen() {
  const { spacing } = useAppTheme();
  const { paymentId, bookingId } = useLocalSearchParams<{ paymentId: string; bookingId?: string }>();
  const lessonId = isUuid(bookingId) ? bookingId : null;
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      {isUuid(paymentId) && lessonId ? <PaymentStatus key={paymentId} paymentId={paymentId} invoiceId={null} lessonId={lessonId} /> : <Unknown lesson />}
    </Screen>
  );
}
