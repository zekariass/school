import { router } from 'expo-router';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { useReceipt } from '@/lib/lessons/queries';
import { isReceiptMissing, knownStatus, referenceOf, receiptFields, refundLineOf, type ReceiptField } from '@/lib/lessons/rules';
import type { Receipt } from '@/lib/lessons/types';
import { isGone } from '@/lib/tutor-directory/model';
import { KIND_LABEL } from '@/lib/tutoring/labels';
import { serviceKind } from '@/lib/tutoring/lessons';
import { receiptShareText } from '@/lib/tutoring/receipt-share';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { Button, Card, Text } from '../ui';

import { useLessonTime } from './parts';
import { ShareReceiptButton } from './share-receipt-button';

/**
 * The receipt of a paid lesson: the booking reference and receipt number, the tutor's public name, when (in the person's own zone,
 * the tutor's too when it differs), how long, the amount, when it was paid and by which provider, and what became of the lesson.
 * It holds no child's name and no contact. It is read once and kept only in memory for the usual three minutes. A lesson without a
 * verified payment of its own has no receipt (the API's 404 `tutoring.receipt_not_found`, said as such); anybody else's booking is
 * "nothing here".
 */
export function ReceiptView({ bookingId }: { bookingId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const query = useReceipt(bookingId);
  const retry = () => void query.refetch();
  const back = () => router.replace({ pathname: '/tutor-directory/lesson/[bookingId]', params: { bookingId } });

  if (isReceiptMissing(query.error)) {
    return (
      <View style={{ gap: spacing[4] }}>
        <Text accessibilityRole="summary">{t('mobile.lessons.receipt.none')}</Text>
        <Button variant="secondary" label={t('mobile.lessons.receipt.back')} onPress={back} />
      </View>
    );
  }
  if (isGone(query.error)) return <NothingHere />;
  if (query.isError && !query.data) return <Failure error={query.error} fallback={t('mobile.lessons.receipt.loadFailed')} onRetry={retry} />;
  if (!query.data) return query.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  return (
    <View style={{ gap: spacing[4] }}>
      <ReceiptBody receipt={query.data} />
      <ShareLessonReceipt receipt={query.data} />
      <Text variant="caption">{t('mobile.lessons.receipt.note')}</Text>
      <Button variant="secondary" label={t('mobile.lessons.receipt.back')} onPress={back} />
    </View>
  );
}

/** Share: a plain-text receipt of the facts below (reference, date, amount, currency, the tutor's public name), built by `receiptShareText`. */
function ShareLessonReceipt({ receipt }: { receipt: Receipt }) {
  const t = useTranslations();
  const money = useMoney();
  const lessonTime = useLessonTime();
  const format = useFormatInstant();
  const reference = referenceOf(receipt.bookingReference);
  const text = receiptShareText(
    { number: receipt.number, reference, tutor: receipt.tutor, when: receipt.startsAt, amountMinor: receipt.amountMinor, currencyCode: receipt.currencyCode, paidAt: receipt.paidAt },
    {
      title: reference ? t('mobile.lessons.receipt.titleWith', { reference }) : t('mobile.lessons.receipt.title'),
      labels: {
        number: t('mobile.lessons.receipt.fields.number'),
        reference: t('mobile.lessons.receipt.fields.reference'),
        tutor: t('mobile.lessons.receipt.fields.tutor'),
        when: t('mobile.lessons.receipt.fields.when'),
        amount: t('mobile.lessons.receipt.fields.amount'),
        currency: t('mobile.lessons.receipt.currency'),
        paid: t('mobile.lessons.receipt.fields.paid'),
      },
      tutorFallback: t('mobile.lessons.confirm.tutorFallback'),
    },
    {
      money,
      // The lesson's start is said in the person's own zone, with the zone named (the same words as the receipt on screen); the payment's instant plainly.
      instant: (iso) => (iso === receipt.startsAt ? [lessonTime(iso, receipt.timeZone).when, lessonTime(iso, receipt.timeZone).zone].filter(Boolean).join(' ') : format(iso)),
    },
  );
  return <ShareReceiptButton text={text} label={t('mobile.lessons.receipt.share')} />;
}

/** The receipt as facts in the order a receipt is read, nothing about the child. */
export function ReceiptBody({ receipt }: { receipt: Receipt }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const money = useMoney();
  const format = useFormatInstant();
  const lessonTime = useLessonTime();
  const reference = referenceOf(receipt.bookingReference);
  const refund = refundLineOf(receipt.refund);
  const time = lessonTime(receipt.startsAt, receipt.timeZone);
  const kind = serviceKind({ deliveryMode: 'ONLINE', mediaFormat: receipt.mediaFormat === 'AUDIO' ? 'AUDIO' : 'VIDEO' });

  const value = (field: ReceiptField): string => {
    switch (field) {
      case 'number':
        return receipt.number ?? '';
      case 'reference':
        return reference;
      case 'service':
        return t(KIND_LABEL[kind]);
      case 'tutor':
        return receipt.tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback');
      case 'when':
        return [time.when, time.zone, time.tutorZone].filter(Boolean).join('\n');
      case 'length':
        return t('mobile.lessons.confirm.length', { minutes: receipt.durationMinutes ?? 0 });
      case 'amount':
        return receipt.amountMinor !== undefined && receipt.currencyCode ? money(receipt.amountMinor, receipt.currencyCode) : '';
      case 'paid':
        return receipt.paidAt ? format(receipt.paidAt) : '';
      case 'provider':
        return receipt.providerCode ?? '';
      case 'providerReference':
        return receipt.providerReference ?? '';
      case 'status':
        return t(`mobile.lessons.status.${knownStatus(receipt.bookingStatus)}`);
      case 'refund':
        return refund ? [t(`mobile.lessons.refund.${refund}`), receipt.refund?.amountMinor !== undefined && receipt.refund.currencyCode ? money(receipt.refund.amountMinor, receipt.refund.currencyCode) : ''].filter(Boolean).join(' · ') : '';
    }
  };

  return (
    <Card accessibilityLabel={reference ? t('mobile.lessons.receipt.titleWith', { reference }) : t('mobile.lessons.receipt.title')}>
      <Text variant="heading">{reference ? t('mobile.lessons.receipt.titleWith', { reference }) : t('mobile.lessons.receipt.title')}</Text>
      <Text variant="caption">{t('mobile.lessons.receipt.hint')}</Text>
      {receiptFields(receipt).map((field) => (
        <View key={field} accessible accessibilityLabel={`${t(`mobile.lessons.receipt.fields.${field}`)}: ${value(field).replace(/\n/g, ', ')}`} style={{ gap: spacing[1] }}>
          <Text variant="caption">{t(`mobile.lessons.receipt.fields.${field}`)}</Text>
          <Text variant={field === 'amount' ? 'heading' : 'label'} selectable={field === 'number' || field === 'reference' || field === 'providerReference'}>
            {value(field)}
          </Text>
        </View>
      ))}
    </Card>
  );
}
