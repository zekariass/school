import { router } from 'expo-router';
import { useEffect } from 'react';
import { ActivityIndicator } from 'react-native';

import { Screen } from '@/components/ui';
import { lastStartedKind } from '@/lib/fees/last-started';
import { getLastPayment } from '@/lib/fees/pending';
import { getLastGroupPayment } from '@/lib/groups/pending';
import { getLastLessonPayment } from '@/lib/lessons/pending';

/**
 * Where a link from the payment provider's page lands (`+native-intent` maps `/payments/return` here and drops everything the
 * provider appended). The address is never read: this screen only looks for the payment this phone started last (two ids in
 * memory) and goes to its status, which asks the server. A status screen that is already open is gone back to, never stacked a
 * second time (`dismissTo`). A phone that does not know a payment (the app was restarted, another phone) shows the status
 * screen's honest "we cannot tell which payment this was", never a guess.
 */
export default function Returned() {
  useEffect(() => {
    const payment = getLastPayment();
    const lesson = getLastLessonPayment();
    const group = getLastGroupPayment();
    // The kind of the payment this phone started last decides: a lesson's or a group place's goes back to its own status screen.
    if (lesson && lastStartedKind() === 'lesson') {
      router.dismissTo({ pathname: '/tutor-directory/lesson-payment/[paymentId]', params: { paymentId: lesson.paymentId, bookingId: lesson.bookingId } });
      return;
    }
    // A group-class place's payment goes back to its own status screen (the server confirms, the page never claims success).
    if (group && lastStartedKind() === 'group') {
      router.dismissTo({ pathname: '/tutor-directory/group-payment/[paymentId]', params: { paymentId: group.paymentId, enrolmentId: group.enrolmentId } });
      return;
    }
    router.dismissTo(
      payment
        ? { pathname: '/fees/payment/[paymentId]', params: { paymentId: payment.paymentId, invoiceId: payment.invoiceId } }
        : { pathname: '/fees/payment/[paymentId]', params: { paymentId: 'unknown' } },
    );
  }, []);
  return (
    <Screen>
      <ActivityIndicator />
    </Screen>
  );
}
