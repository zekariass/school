import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { balanceHasOverdue } from '@/lib/fees/model';
import { useBalances, useHasFees } from '@/lib/fees/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Text } from '../ui';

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
  const { colors, radiusRoles, spacing } = useAppTheme();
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

  const tone = late ? colors.destructive : colors.warning;
  return (
    <Card accessibilityRole="summary" style={{ gap: spacing[3] }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ width: 40, height: 40, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: late ? colors.dangerSoft : colors.warningSoft }}>
          <SymbolView name={{ ios: 'banknote', android: 'payments', web: 'payments' } as SymbolViewProps['name']} size={22} tintColor={tone} />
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
          <View
            key={`${balance.studentId}-${balance.schoolId}`}
            accessible
            accessibilityLabel={[balance.studentName, amount, next, overdue].filter(Boolean).join(', ')}
            style={{ gap: spacing[1], paddingTop: spacing[3], borderTopWidth: 1, borderTopColor: colors.border }}>
            <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: spacing[3] }}>
              <Text variant="label" style={{ flex: 1 }} numberOfLines={1}>
                {balance.studentName}
              </Text>
              <Text variant="heading">{amount}</Text>
            </View>
            <Text variant="caption">
              {next}
              {overdue ? ' · ' : ''}
              {overdue ? <Text variant="caption" style={{ color: colors.destructive }}>{overdue}</Text> : null}
            </Text>
          </View>
        );
      })}
      <Button label={canPay ? t('mobile.fees.home.payNow') : t('mobile.fees.home.view')} onPress={open} />
    </Card>
  );
}

/**
 * Whether a guardian's child page offers the child's fees: the link allows viewing fees and the API answered that the child has an
 * invoice (the one-item read), so a school without fees shows no tile.
 */
export function useChildHasFees(child: { studentId: string; permissions: { canViewFees: boolean } } | undefined): boolean {
  return useHasFees(child?.studentId ?? null, !!child?.permissions.canViewFees);
}
