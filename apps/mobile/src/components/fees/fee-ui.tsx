import { Children, useCallback, type ReactNode } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { formatMoney } from '@/lib/fees/money';
import { useCurrencyUnits } from '@/lib/fees/queries';
import type { InvoiceStatus } from '@/lib/fees/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, EmptyState, Tag } from '../ui';

/** An amount of the API (minor units and the currency's code) in the language of the app. */
export function useMoney() {
  const { locale } = usePreferences();
  const units = useCurrencyUnits();
  return useCallback((minor: number, currency: string) => formatMoney(minor, currency, locale, units), [locale, units]);
}

/** The status of an invoice as a tag: the word carries the meaning, the tone (and the dot) only help. */
export function InvoiceStatusPill({ status }: { status: InvoiceStatus }) {
  const t = useTranslations();
  const tone = status === 'PAID' ? 'success' : status === 'OVERDUE' ? 'danger' : status === 'PARTIALLY_PAID' ? 'warning' : 'neutral';
  return (
    <View style={{ alignSelf: 'flex-start' }}>
      <Tag tone={tone} label={t(`school.fees.invoiceStatus.${status}`)} />
    </View>
  );
}

/**
 * What an offline phone shows instead of any fee list or page: fees are a family's finances and are never kept on the phone, so
 * without a connection there is nothing to show (and nothing old is shown in its place).
 */
export function FeesNeedConnection({ onRetry }: { onRetry?: () => void }) {
  const t = useTranslations();
  return (
    <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.fees.offline.title')} body={t('mobile.fees.offline.body')}>
      {onRetry ? <Button variant="secondary" label={t('common.retry')} onPress={onRetry} /> : null}
    </EmptyState>
  );
}

/** The school has not switched fees on (the API said so, or sent nothing). */
export function FeesOff() {
  const t = useTranslations();
  return <EmptyState icon={{ ios: 'banknote', android: 'payments' }} title={t('mobile.fees.off.title')} body={t('mobile.fees.off.body')} />;
}

/** Rows in one framed surface (the card fill, a hairline, radius 8) with a hairline between them: lines, instalments and totals of an invoice or a receipt. */
export function DividedFrame({ children }: { children: ReactNode }) {
  const { colors, radiusRoles, borderWidths } = useAppTheme();
  const rows = Children.toArray(children);
  return (
    <View style={{ backgroundColor: colors.card, borderRadius: radiusRoles.card, borderWidth: borderWidths.hairline, borderColor: colors.border, overflow: 'hidden' }}>
      {rows.map((row, index) => (
        <View key={index} style={index > 0 ? { borderTopWidth: borderWidths.hairline, borderTopColor: colors.border } : undefined}>
          {row}
        </View>
      ))}
    </View>
  );
}
