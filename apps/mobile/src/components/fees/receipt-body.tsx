import { router } from 'expo-router';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { isVoided, receiptLineKind } from '@/lib/fees/model';
import type { Receipt, ReceiptLine } from '@/lib/fees/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Card, Text } from '../ui';

import { useMoney } from './fee-ui';

/**
 * One receipt as the API sent it: what it paid (an amount on an invoice or an instalment, or the part kept as credit) and the
 * API's totals. Nothing is added up here. A voided receipt says so, with the date, and no reason (the API sends none to a guardian).
 */
export function ReceiptBody({ receipt }: { receipt: Receipt }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const money = useMoney();
  const formatInstant = useFormatInstant(usePlaceOfSchool(receipt.schoolId)?.timeZone);
  const currency = receipt.currencyCode;
  const voided = isVoided(receipt);

  return (
    <View style={{ gap: spacing[4] }}>
      {voided ? (
        <Card accessibilityRole="alert" style={{ borderWidth: 1, borderColor: colors.destructive, boxShadow: undefined }}>
          <Text variant="label" tone="destructive">
            {receipt.voidedAt ? t('school.fees.receipt.voided', { date: formatInstant(receipt.voidedAt) }) : t('school.fees.receipt.voidedNoDate')}
          </Text>
          <Text>{t('family.fees.receiptList.voidedHelp')}</Text>
        </Card>
      ) : null}

      <View style={{ gap: spacing[1] }}>
        <Text variant="caption">
          {receipt.studentName} · {receipt.schoolName}
        </Text>
        <Text variant="caption">{t('school.fees.receipt.issued', { date: formatInstant(receipt.issuedAt) })}</Text>
        <Text variant="caption">{t(`school.fees.methods.${receipt.method}`)}</Text>
      </View>

      <View style={{ gap: spacing[2] }}>
        <Text variant="heading">{t('school.fees.receipt.line')}</Text>
        {receipt.lines.map((line, index) => (
          <LineRow key={index} line={line} currency={currency} />
        ))}
      </View>

      <Card>
        <TotalRow label={t('school.fees.receipt.allocated')} value={money(receipt.allocatedMinor, currency)} />
        {receipt.creditMinor > 0 ? <TotalRow label={t('school.fees.receipt.credit')} value={money(receipt.creditMinor, currency)} /> : null}
        <TotalRow label={t('school.fees.receipt.received')} value={money(receipt.amountMinor, currency)} strong />
      </Card>
    </View>
  );
}

function TotalRow({ label, value, strong = false }: { label: string; value: string; strong?: boolean }) {
  const { spacing } = useAppTheme();
  return (
    <View accessible accessibilityLabel={`${label}, ${value}`} style={{ flexDirection: 'row', justifyContent: 'space-between', gap: spacing[3] }}>
      <Text variant={strong ? 'label' : 'body'} tone={strong ? 'default' : 'muted'}>
        {label}
      </Text>
      <Text variant={strong ? 'heading' : 'body'}>{value}</Text>
    </View>
  );
}

function LineRow({ line, currency }: { line: ReceiptLine; currency: string }) {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const money = useMoney();
  const kind = receiptLineKind(line);
  const text =
    kind === 'credit'
      ? t('school.fees.receipt.creditLine')
      : kind === 'installment'
        ? t('school.fees.receipt.installmentLine', { number: line.invoiceNumber ?? '', installment: line.installmentNo ?? 0 })
        : t('school.fees.receipt.invoiceLine', { number: line.invoiceNumber ?? '' });
  const amount = money(line.amountMinor, currency);
  const body = (
    <>
      <Text style={{ flex: 1 }}>{text}</Text>
      <Text variant="label">{amount}</Text>
    </>
  );
  const style = { flexDirection: 'row', justifyContent: 'space-between', gap: spacing[3], padding: spacing[3], borderRadius: radii.xl, backgroundColor: colors.muted } as const;
  // An invoice line opens the invoice of this guardian's child (the API answers 404 when it may not be read).
  if (line.invoiceId && kind !== 'credit') {
    const invoiceId = line.invoiceId;
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={`${text}, ${amount}`}
        onPress={() => router.push({ pathname: '/fees/invoice/[invoiceId]', params: { invoiceId } })}
        style={style}>
        {body}
      </Pressable>
    );
  }
  return (
    <View accessible accessibilityLabel={`${text}, ${amount}`} style={style}>
      {body}
    </View>
  );
}
