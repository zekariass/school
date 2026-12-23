import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { balanceHasOverdue } from '@/lib/fees/model';
import type { ChildBalance } from '@/lib/fees/types';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

import { useMoney } from './fee-ui';

/**
 * What one child still owes at one school, on a card with a 2 px primary border (red when part of it is late): the API's open amount, the
 * count of open invoices, the next due date and, when the API says part of it is late, that amount. Nothing is added up here.
 */
export function BalanceCard({ balance }: { balance: ChildBalance }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const money = useMoney();
  const formatDate = useFormatCivilDate();
  const amount = money(balance.outstandingMinor, balance.currencyCode);
  const next = balance.nextDueDate ? t('family.fees.nextDue', { date: formatDate(balance.nextDueDate) }) : t('family.fees.noDueDate');
  const overdue = balanceHasOverdue(balance) ? t('mobile.fees.balance.overdue', { amount: money(balance.overdueMinor, balance.currencyCode) }) : null;
  const label = [balance.studentName, balance.schoolName, t('mobile.fees.balance.due'), amount, next, overdue].filter(Boolean).join(', ');
  const late = overdue !== null;
  return (
    <View
      accessible
      accessibilityLabel={label}
      style={{
        backgroundColor: colors.card,
        borderRadius: radiusRoles.card,
        borderWidth: 2,
        borderColor: late ? colors.destructive : colors.primary,
        padding: spacing[4],
        gap: spacing[2],
      }}>
      <Text variant="callout" tone="muted">
        {balance.studentName} · {balance.schoolName}
      </Text>
      <Text variant="caption">{t('mobile.fees.balance.due')}</Text>
      <Text variant="display">{amount}</Text>
      <Text variant="callout" tone="muted">
        {t('mobile.fees.balance.openInvoices', { count: balance.openInvoices })} · {next}
      </Text>
      {overdue ? (
        <Text variant="label" tone="destructive">
          {overdue}
        </Text>
      ) : null}
    </View>
  );
}
