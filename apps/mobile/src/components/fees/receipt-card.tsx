import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { isVoided } from '@/lib/fees/model';
import type { Receipt } from '@/lib/fees/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

import { useMoney } from './fee-ui';

/** One receipt in a list: number, child, school, when it was issued (on the school's clock), how it was paid, the amount and, when voided, that. */
export function ReceiptCard({ receipt, onPress }: { receipt: Receipt; onPress: () => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const money = useMoney();
  const formatInstant = useFormatInstant(usePlaceOfSchool(receipt.schoolId)?.timeZone);
  const voided = isVoided(receipt);
  const amount = money(receipt.amountMinor, receipt.currencyCode);
  const issued = t('school.fees.receipt.issued', { date: formatInstant(receipt.issuedAt) });
  const method = t(`school.fees.methods.${receipt.method}`);
  const label = [receipt.number, receipt.studentName, receipt.schoolName, issued, method, amount, voided ? t('school.fees.receiptStatus.VOIDED') : null].filter(Boolean).join(', ');
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      style={({ pressed }) => ({
        gap: spacing[2],
        padding: spacing[4],
        borderRadius: radiusRoles.card,
        borderWidth: 1,
        borderColor: colors.border,
        backgroundColor: pressed ? colors.pressed : colors.card,
      })}>
      <View style={{ flexDirection: 'row', justifyContent: 'space-between', gap: spacing[3] }}>
        <View style={{ flex: 1, gap: spacing[1] }}>
          <Text variant="heading" numberOfLines={1}>
            {receipt.studentName}
          </Text>
          <Text variant="caption" numberOfLines={1}>
            {receipt.number} · {receipt.schoolName}
          </Text>
          <Text variant="caption">{issued}</Text>
        </View>
        <View style={{ alignItems: 'flex-end', gap: spacing[1] }}>
          <Text variant="heading" style={voided ? { textDecorationLine: 'line-through' } : undefined}>
            {amount}
          </Text>
          <Text variant="caption">{method}</Text>
        </View>
      </View>
      {voided ? (
        <Text variant="label" tone="destructive">
          {t('school.fees.receiptStatus.VOIDED')}
        </Text>
      ) : null}
    </Pressable>
  );
}
