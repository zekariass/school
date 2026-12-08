import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { balanceHasOverdue } from '@/lib/fees/model';
import { useBalances, useHasFees } from '@/lib/fees/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Tint } from '../feed/tint';
import { Button, Text } from '../ui';

import { useMoney } from './fee-ui';

/** Most children shown on the home card; the rest are one tap away on the fees screen. */
const HOME_ROWS = 3;

/**
 * The fee reminder on a guardian's home: what the API says each child still owes (open invoices only), with the next due date
 * and, when the API says part of it is late, that. It appears only after the API answered with something open: a school that has
 * not turned fees on, a link without fee access or nothing to pay shows nothing here (and a failed read shows nothing either:
 * the home page never turns a fee problem into an alarm). The button opens the fees screen; paying happens on the invoice.
 */
export function FeeReminderCard() {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const money = useMoney();
  const formatDate = useFormatCivilDate();
  const balances = useBalances();
  const rows = balances.data ?? [];
  if (rows.length === 0) return null;
  const shown = rows.slice(0, HOME_ROWS);
  const canPay = rows.some((balance) => balance.canPay);
  const only = rows.length === 1 ? rows[0] : undefined;
  const open = () => (only ? router.push({ pathname: '/fees', params: { studentId: only.studentId } }) : router.push('/fees'));
  const late = rows.some(balanceHasOverdue);

  return (
    <View
      accessibilityRole="summary"
      style={{ overflow: 'hidden', borderRadius: radii['2xl'], borderWidth: 1, borderColor: late ? colors.destructive : colors.warning, padding: spacing[4], gap: spacing[3], backgroundColor: colors.card }}>
      <Tint color={late ? colors.destructive : colors.warning} opacity={0.12} />
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView name={{ ios: 'creditcard', android: 'payments', web: 'payments' } as SymbolViewProps['name']} size={32} tintColor={late ? colors.destructive : colors.warning} />
        </View>
        <Text variant="heading" style={{ flex: 1 }}>
          {t('mobile.fees.home.title')}
        </Text>
      </View>
      {shown.map((balance) => {
        const amount = money(balance.outstandingMinor, balance.currencyCode);
        const next = balance.nextDueDate ? t('family.fees.nextDue', { date: formatDate(balance.nextDueDate) }) : t('family.fees.noDueDate');
        const overdue = balanceHasOverdue(balance) ? t('mobile.fees.balance.overdue', { amount: money(balance.overdueMinor, balance.currencyCode) }) : null;
        return (
          <View key={`${balance.studentId}-${balance.schoolId}`} accessible accessibilityLabel={[balance.studentName, amount, next, overdue].filter(Boolean).join(', ')} style={{ gap: spacing[1] }}>
            <View style={{ flexDirection: 'row', justifyContent: 'space-between', gap: spacing[3] }}>
              <Text variant="label" style={{ flex: 1 }} numberOfLines={1}>
                {balance.studentName}
              </Text>
              <Text variant="label">{amount}</Text>
            </View>
            <Text variant="caption">{overdue ? `${next} · ${overdue}` : next}</Text>
          </View>
        );
      })}
      <Button label={canPay ? t('mobile.fees.home.payNow') : t('mobile.fees.home.view')} onPress={open} />
    </View>
  );
}

/**
 * Whether a guardian's child page offers the child's fees: the link allows viewing fees and the API answered that the child has an
 * invoice (the one-item read), so a school without fees shows no tile.
 */
export function useChildHasFees(child: { studentId: string; permissions: { canViewFees: boolean } } | undefined): boolean {
  return useHasFees(child?.studentId ?? null, !!child?.permissions.canViewFees);
}
