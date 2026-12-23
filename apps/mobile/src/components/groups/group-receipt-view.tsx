import { router } from 'expo-router';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { useGroupReceipt } from '@/lib/groups/queries';
import { groupReferenceOf, isGone, knownEnrolmentStatus } from '@/lib/groups/rules';
import type { GroupReceipt } from '@/lib/groups/types';
import { isReceiptMissing } from '@/lib/lessons/rules';
import { receiptShareText } from '@/lib/tutoring/receipt-share';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { ShareReceiptButton } from '../lessons/share-receipt-button';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { Button, Card, Text } from '../ui';

import { useGroupTimes } from './parts';

/**
 * The receipt of a paid class enrolment (`GRC-` number, `GRP-` reference): the class, the tutor's public name, the first class, how many
 * classes were paid for, the amount, when it was paid and by which provider. It holds no learner's name and no contact. Read once and
 * kept only in memory for the usual three minutes. An enrolment without a payment of its own has no receipt (the API's 404
 * `tutoring.receipt_not_found`, said as such); anybody else's enrolment is "nothing here". Share hands a plain-text receipt (reference,
 * date, amount, currency, tutor) to the system share sheet.
 */
export function GroupReceiptView({ enrolmentId }: { enrolmentId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const query = useGroupReceipt(enrolmentId);
  const retry = () => void query.refetch();
  const back = () => router.replace({ pathname: '/tutor-directory/group-enrolments/[enrolmentId]', params: { enrolmentId } });

  if (isReceiptMissing(query.error)) {
    return (
      <View style={{ gap: spacing[4] }}>
        <Text accessibilityRole="summary">{t('mobile.groups.receipt.none')}</Text>
        <Button variant="secondary" label={t('mobile.groups.receipt.back')} onPress={back} />
      </View>
    );
  }
  if (isGone(query.error)) return <NothingHere />;
  if (query.isError && !query.data) return <Failure error={query.error} fallback={t('mobile.groups.receipt.loadFailed')} onRetry={retry} />;
  if (!query.data) return query.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  return (
    <View style={{ gap: spacing[4] }}>
      <Body receipt={query.data} />
      <ShareGroupReceipt receipt={query.data} />
      <Text variant="caption">{t('mobile.groups.receipt.note')}</Text>
      <Button variant="secondary" label={t('mobile.groups.receipt.back')} onPress={back} />
    </View>
  );
}

function ShareGroupReceipt({ receipt }: { receipt: GroupReceipt }) {
  const t = useTranslations();
  const money = useMoney();
  const times = useGroupTimes();
  const format = useFormatInstant();
  const reference = groupReferenceOf(receipt.enrolmentReference);
  const text = receiptShareText(
    { number: receipt.number, reference, tutor: receipt.tutor, when: receipt.firstSessionAt, amountMinor: receipt.amountMinor, currencyCode: receipt.currencyCode, paidAt: receipt.paidAt },
    {
      title: reference ? t('mobile.groups.receipt.titleWith', { reference }) : t('mobile.groups.receipt.title'),
      labels: {
        number: t('mobile.groups.receipt.fields.number'),
        reference: t('mobile.groups.receipt.fields.reference'),
        tutor: t('mobile.groups.receipt.fields.tutor'),
        when: t('mobile.groups.receipt.fields.first'),
        amount: t('mobile.groups.receipt.fields.amount'),
        currency: t('mobile.groups.receipt.currency'),
        paid: t('mobile.groups.receipt.fields.paid'),
      },
      tutorFallback: t('mobile.lessons.confirm.tutorFallback'),
    },
    // The first class is said in the person's own zone, with the zone named (as on screen); the payment's instant plainly.
    { money, instant: (iso) => (iso === receipt.firstSessionAt ? [times.when(iso), times.yourZone(iso)].filter(Boolean).join(' ') : format(iso)) },
  );
  return <ShareReceiptButton text={text} label={t('mobile.groups.receipt.share')} />;
}

/** The receipt as facts in the order a receipt is read, nothing about the learner. */
function Body({ receipt }: { receipt: GroupReceipt }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const money = useMoney();
  const format = useFormatInstant();
  const times = useGroupTimes();
  const reference = groupReferenceOf(receipt.enrolmentReference);
  const status = knownEnrolmentStatus(receipt.enrolmentStatus);
  const title = reference ? t('mobile.groups.receipt.titleWith', { reference }) : t('mobile.groups.receipt.title');
  const rows: [key: string, label: string, value: string, selectable?: boolean][] = [
    ...(receipt.number ? [['number', t('mobile.groups.receipt.fields.number'), receipt.number, true] as [string, string, string, boolean]] : []),
    ...(reference ? [['reference', t('mobile.groups.receipt.fields.reference'), reference, true] as [string, string, string, boolean]] : []),
    ['class', t('mobile.groups.receipt.fields.class'), receipt.classTitle ?? ''],
    ['tutor', t('mobile.groups.receipt.fields.tutor'), receipt.tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback')],
    ['first', t('mobile.groups.receipt.fields.first'), [times.when(receipt.firstSessionAt), times.yourZone(receipt.firstSessionAt)].filter(Boolean).join('\n')],
    ['sessions', t('mobile.groups.receipt.fields.sessions'), receipt.sessionsPaid === undefined ? '' : String(receipt.sessionsPaid)],
    ['amount', t('mobile.groups.receipt.fields.amount'), receipt.amountMinor !== undefined && receipt.currencyCode ? money(receipt.amountMinor, receipt.currencyCode) : ''],
    ...(receipt.paidAt ? [['paid', t('mobile.groups.receipt.fields.paid'), format(receipt.paidAt)] as [string, string, string]] : []),
    ...(receipt.providerCode ? [['provider', t('mobile.groups.receipt.fields.provider'), receipt.providerCode] as [string, string, string]] : []),
    ...(receipt.providerReference ? [['providerReference', t('mobile.groups.receipt.fields.providerReference'), receipt.providerReference, true] as [string, string, string, boolean]] : []),
    ['status', t('mobile.groups.receipt.fields.status'), status ? t(`mobile.groups.status.enrolment.${status}`) : t('mobile.groups.status.unknown')],
  ];
  return (
    <Card accessibilityLabel={title}>
      <Text variant="heading">{title}</Text>
      <Text variant="caption">{t('mobile.groups.receipt.hint')}</Text>
      {rows.map(([key, label, value, selectable]) => (
        <View key={key} accessible accessibilityLabel={`${label}: ${value.replace(/\n/g, ', ')}`} style={{ gap: spacing[1] }}>
          <Text variant="caption">{label}</Text>
          <Text variant={key === 'amount' ? 'heading' : 'label'} selectable={selectable === true}>
            {value}
          </Text>
        </View>
      ))}
    </Card>
  );
}
