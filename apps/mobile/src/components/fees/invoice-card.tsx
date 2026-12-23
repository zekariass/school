import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import type { InvoiceSummary } from '@/lib/fees/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

import { InvoiceStatusPill, useMoney } from './fee-ui';

/** One invoice in a list: child, number, school, due date, what is left and what it was of, and its status. All of it the API's. */
export function InvoiceCard({ invoice, onPress }: { invoice: InvoiceSummary; onPress: () => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const money = useMoney();
  const formatDate = useFormatCivilDate();
  const balance = money(invoice.balanceMinor, invoice.currencyCode);
  const of = t('family.fees.ofTotal', { total: money(invoice.totalMinor, invoice.currencyCode) });
  const due = t('family.fees.due', { date: formatDate(invoice.dueDate) });
  const label = [invoice.studentName, invoice.number, invoice.schoolName, due, balance, of, t(`school.fees.invoiceStatus.${invoice.status}`)].join(', ');
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      style={({ pressed }) => ({
        gap: spacing[2],
        padding: spacing[4],
        borderRadius: radiusRoles.card,
        borderWidth: invoice.status === 'OVERDUE' ? 2 : 1,
        borderColor: invoice.status === 'OVERDUE' ? colors.destructive : colors.border,
        backgroundColor: pressed ? colors.pressed : colors.card,
      })}>
      <View style={{ flexDirection: 'row', justifyContent: 'space-between', gap: spacing[3] }}>
        <View style={{ flex: 1, gap: spacing[1] }}>
          <Text variant="heading" numberOfLines={1}>
            {invoice.studentName}
          </Text>
          <Text variant="caption" numberOfLines={1}>
            {invoice.number} · {invoice.schoolName}
          </Text>
          <Text variant="caption">{due}</Text>
        </View>
        <View style={{ alignItems: 'flex-end', gap: spacing[1] }}>
          <Text variant="heading">{balance}</Text>
          <Text variant="caption">{of}</Text>
        </View>
      </View>
      <InvoiceStatusPill status={invoice.status} />
    </Pressable>
  );
}
