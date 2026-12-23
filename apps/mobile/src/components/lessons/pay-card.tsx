import { router } from 'expo-router';
import { useCallback } from 'react';
import { Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { LAST_MINUTE_MS, formatCountdown, holdRemainingMs, payStepOf } from '@/lib/lessons/rules';
import type { Booking } from '@/lib/lessons/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, Notice, Text } from '../ui';
import { useMoney } from '../fees/fee-ui';

import { useLessonPay } from './use-lesson-pay';
import { useNow } from './use-now';

/**
 * The pay step of a held lesson. The countdown (from `holdExpiresAt`) only informs: the API says `canPay` and decides whether a
 * hold is still alive, and the page reads the booking again while it is held. Pay hands over to the provider's hosted page in the
 * in-app browser (the same hand-off as the school fees: the payer leaves the app, the server confirms on return, the device
 * never decides). A hold that ran out says that nothing was charged and offers to choose a time again.
 */
export function PayCard({ booking }: { booking: Booking }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const money = useMoney();
  const held = booking.status === 'HELD';
  const now = useNow(held);
  const step = payStepOf(booking, now);
  const remaining = holdRemainingMs(booking.holdExpiresAt, now);
  const lastMinute = step === 'pay' && remaining <= LAST_MINUTE_MS;
  useAnnounce(lastMinute ? t('mobile.lessons.pay.lastMinute') : step === 'expired' ? t('mobile.lessons.pay.expiredTitle') : step === 'checking' ? t('mobile.lessons.pay.checking') : null);

  const onStarted = useCallback(
    (paymentId: string) => {
      if (booking.id) router.push({ pathname: '/tutor-directory/lesson-payment/[paymentId]', params: { paymentId, bookingId: booking.id } });
    },
    [booking.id],
  );
  const pay = useLessonPay(onStarted);

  if (step === 'expired') {
    return (
      <Card accessibilityRole="alert" style={{ borderWidth: 2, borderColor: colors.warningFill }}>
        <Text variant="heading">{t('mobile.lessons.pay.expiredTitle')}</Text>
        <Text variant="callout" tone="muted">{t('mobile.lessons.pay.expiredBody')}</Text>
        {booking.tutor?.id ? (
          <Button label={t('mobile.lessons.pay.again')} onPress={() => router.replace({ pathname: '/tutor-directory/[tutorId]', params: { tutorId: booking.tutor!.id! } })} />
        ) : null}
      </Card>
    );
  }
  if (step === 'checking') {
    // The countdown reached zero on this phone, but only the server says whether the hold ran out or a payment arrived.
    return (
      <Card accessibilityRole="alert">
        <Text variant="heading">{t('mobile.lessons.pay.checkingTitle')}</Text>
        <Text>{t('mobile.lessons.pay.checking')}</Text>
      </Card>
    );
  }
  if (step !== 'pay') return null;

  function confirmPay() {
    if (!booking.id) return;
    const id = booking.id;
    Alert.alert(t('mobile.lessons.pay.confirmTitle'), t('mobile.lessons.pay.confirmBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.lessons.pay.continue'), onPress: () => void pay.run(id) },
    ]);
  }

  return (
    <Card style={{ borderWidth: 2, borderColor: colors.primary }}>
      <Text variant="heading">{t('mobile.lessons.pay.title')}</Text>
      <View accessibilityRole="timer" accessible accessibilityLabel={t('mobile.lessons.pay.holdLabel', { time: formatCountdown(remaining) })}>
        <Text variant="title" tone={lastMinute ? 'destructive' : 'default'}>
          {formatCountdown(remaining)}
        </Text>
      </View>
      <Text variant="callout" tone="muted">{t('mobile.lessons.pay.holdHint')}</Text>
      {pay.state.kind === 'failed' ? <ProblemBanner error={pay.state.error} fallbackTitle={t('mobile.lessons.pay.failed')} fallbackBody={t('mobile.lessons.pay.failedBody')} /> : null}
      {pay.state.kind === 'unsafe' ? <Notice tone="danger" accessibilityRole="alert">{t('mobile.lessons.pay.unsafe')}</Notice> : null}
      <View style={{ gap: spacing[2] }}>
        <Button
          label={booking.priceMinor !== undefined && booking.currencyCode ? t('mobile.lessons.pay.payAmount', { amount: money(booking.priceMinor, booking.currencyCode) }) : t('mobile.lessons.pay.pay')}
          loading={pay.state.kind === 'working'}
          disabled={booking.capabilities?.canPay !== true}
          onPress={confirmPay}
        />
      </View>
    </Card>
  );
}
