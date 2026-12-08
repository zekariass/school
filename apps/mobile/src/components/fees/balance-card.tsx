import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { balanceHasOverdue } from '@/lib/fees/model';
import type { ChildBalance } from '@/lib/fees/types';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { BandShapes } from '../band';
import { Text } from '../ui';

import { useMoney } from './fee-ui';

/**
 * What one child still owes at one school, on the brand colour (text by the theme's own foreground): the API's open amount, the
 * count of open invoices, the next due date and, when the API says part of it is late, that amount. Nothing is added up here.
 */
export function BalanceCard({ balance }: { balance: ChildBalance }) {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const money = useMoney();
  const formatDate = useFormatCivilDate();
  const amount = money(balance.outstandingMinor, balance.currencyCode);
  const next = balance.nextDueDate ? t('family.fees.nextDue', { date: formatDate(balance.nextDueDate) }) : t('family.fees.noDueDate');
  const overdue = balanceHasOverdue(balance) ? t('mobile.fees.balance.overdue', { amount: money(balance.overdueMinor, balance.currencyCode) }) : null;
  const label = [balance.studentName, balance.schoolName, t('mobile.fees.balance.due'), amount, next, overdue].filter(Boolean).join(', ');
  return (
    <View
      accessible
      accessibilityLabel={label}
      style={{ backgroundColor: colors.primary, borderRadius: radii['2xl'], overflow: 'hidden', padding: spacing[5], gap: spacing[2] }}>
      <BandShapes color={colors.primaryForeground} />
      <Text variant="caption" style={{ color: colors.primaryForeground }}>
        {balance.studentName} · {balance.schoolName}
      </Text>
      <Text variant="caption" style={{ color: colors.primaryForeground }}>
        {t('mobile.fees.balance.due')}
      </Text>
      <Text variant="title" style={{ color: colors.primaryForeground }}>
        {amount}
      </Text>
      <Text variant="caption" style={{ color: colors.primaryForeground }}>
        {t('mobile.fees.balance.openInvoices', { count: balance.openInvoices })} · {next}
      </Text>
      {overdue ? (
        <Text variant="label" style={{ color: colors.primaryForeground }}>
          {overdue}
        </Text>
      ) : null}
    </View>
  );
}
