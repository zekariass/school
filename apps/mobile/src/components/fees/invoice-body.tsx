import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { installmentState } from '@/lib/fees/model';
import type { Invoice } from '@/lib/fees/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { SectionLabel, Text } from '../ui';

import { DividedFrame, useMoney } from './fee-ui';

/**
 * The lines, instalments and totals of one invoice, exactly as the API sent them (no discount reason: the API sends none to a
 * guardian). Nothing is added up here: the subtotal, discounts, total, paid and balance are the API's numbers.
 */
export function InvoiceBody({ invoice }: { invoice: Invoice }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const money = useMoney();
  const formatDate = useFormatCivilDate();
  const currency = invoice.currencyCode;
  const totals: [string, string, boolean][] = [
    [t('school.fees.invoice.subtotal'), money(invoice.subtotalMinor, currency), false],
    ...(invoice.discountMinor > 0 ? ([[t('school.fees.invoice.discounts'), money(invoice.discountMinor, currency), false]] as [string, string, boolean][]) : []),
    [t('school.fees.invoice.total'), money(invoice.totalMinor, currency), false],
    [t('school.fees.invoice.paid'), money(invoice.paidMinor, currency), false],
    [t('school.fees.invoice.balance'), money(invoice.balanceMinor, currency), true],
  ];

  return (
    <View style={{ gap: spacing[4] }}>
      <View style={{ gap: spacing[3] }}>
        <SectionLabel label={t('mobile.fees.invoice.lines')} />
        <DividedFrame>
          {invoice.lines.map((line) => (
            <View
              key={line.id}
              accessible
              accessibilityLabel={[
                line.description,
                line.quantity > 1 ? t('mobile.fees.invoice.lineQuantity', { quantity: line.quantity, unit: money(line.unitAmountMinor, currency) }) : null,
                line.discountMinor > 0 ? t('mobile.fees.invoice.lineDiscount', { amount: money(line.discountMinor, currency) }) : null,
                money(line.totalMinor, currency),
              ]
                .filter(Boolean)
                .join(', ')}
              style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: spacing[3], paddingHorizontal: spacing[4], paddingVertical: spacing[3], minHeight: 48 }}>
              <View style={{ flex: 1, gap: spacing[1] }}>
                <Text>{line.description}</Text>
                {line.quantity > 1 ? (
                  <Text variant="caption">{t('mobile.fees.invoice.lineQuantity', { quantity: line.quantity, unit: money(line.unitAmountMinor, currency) })}</Text>
                ) : null}
                {line.discountMinor > 0 ? <Text variant="caption">{t('mobile.fees.invoice.lineDiscount', { amount: money(line.discountMinor, currency) })}</Text> : null}
              </View>
              <Text variant="heading">{money(line.totalMinor, currency)}</Text>
            </View>
          ))}
        </DividedFrame>
      </View>

      {invoice.installments.length > 0 ? (
        <View style={{ gap: spacing[3] }}>
          <SectionLabel label={t('school.fees.invoice.installments')} />
          <DividedFrame>
            {invoice.installments.map((installment) => {
              const state = installmentState(installment);
              const stateText = t(`mobile.fees.installmentState.${state}`);
              const detail = state === 'partly' ? t('mobile.fees.invoice.installmentPaid', { paid: money(installment.paidMinor, currency), amount: money(installment.amountMinor, currency) }) : null;
              const due = t('family.fees.due', { date: formatDate(installment.dueDate) });
              return (
                <View
                  key={installment.id}
                  accessible
                  accessibilityLabel={[t('mobile.fees.invoice.installment', { number: installment.number }), due, stateText, detail, money(installment.amountMinor, currency)].filter(Boolean).join(', ')}
                  style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[4] }}>
                  <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
                    <SymbolView
                      name={
                        {
                          ios: state === 'paid' ? 'checkmark.circle' : state === 'partly' ? 'circle.lefthalf.filled' : 'calendar',
                          android: state === 'paid' ? 'check_circle' : state === 'partly' ? 'timelapse' : 'calendar_month',
                          web: 'calendar_month',
                        } as SymbolViewProps['name']
                      }
                      size={24}
                      tintColor={state === 'paid' ? colors.success : colors.mutedForeground}
                    />
                  </View>
                  <View style={{ flex: 1, gap: spacing[1] }}>
                    <Text variant="label">{t('mobile.fees.invoice.installment', { number: installment.number })}</Text>
                    <Text variant="caption">
                      {due} · {stateText}
                    </Text>
                    {detail ? <Text variant="caption">{detail}</Text> : null}
                  </View>
                  <Text variant="heading">{money(installment.amountMinor, currency)}</Text>
                </View>
              );
            })}
          </DividedFrame>
        </View>
      ) : null}

      <DividedFrame>
        {totals.map(([label, value, strong]) => (
          <View
            key={label}
            accessible
            accessibilityLabel={`${label}, ${value}`}
            style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: spacing[3], paddingHorizontal: spacing[4], paddingVertical: spacing[3] }}>
            <Text variant={strong ? 'label' : 'callout'} tone={strong ? 'default' : 'muted'}>
              {label}
            </Text>
            <Text variant={strong ? 'heading' : 'label'}>{value}</Text>
          </View>
        ))}
      </DividedFrame>
    </View>
  );
}
