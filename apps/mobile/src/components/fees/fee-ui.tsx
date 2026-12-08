import { useCallback } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { formatMoney } from '@/lib/fees/money';
import { useCurrencyUnits } from '@/lib/fees/queries';
import type { InvoiceStatus } from '@/lib/fees/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, EmptyState, Text } from '../ui';

/** An amount of the API (minor units and the currency's code) in the language of the app. */
export function useMoney() {
  const { locale } = usePreferences();
  const units = useCurrencyUnits();
  return useCallback((minor: number, currency: string) => formatMoney(minor, currency, locale, units), [locale, units]);
}

/** The status of an invoice as a small pill: the word carries the meaning, the colour only helps. */
export function InvoiceStatusPill({ status }: { status: InvoiceStatus }) {
  const t = useTranslations();
  const { colors, radii } = useAppTheme();
  const tone = status === 'PAID' ? colors.success : status === 'OVERDUE' ? colors.destructive : status === 'PARTIALLY_PAID' ? colors.warning : colors.mutedForeground;
  return (
    <View style={{ alignSelf: 'flex-start', borderRadius: radii.full, borderWidth: 1, borderColor: tone, paddingHorizontal: 10, paddingVertical: 2 }}>
      <Text variant="caption" dense style={{ color: tone }}>
        {t(`school.fees.invoiceStatus.${status}`)}
      </Text>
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
      {onRetry ? <Button variant="ghost" label={t('common.retry')} onPress={onRetry} /> : null}
    </EmptyState>
  );
}

/** The school has not switched fees on (the API said so, or sent nothing). */
export function FeesOff() {
  const t = useTranslations();
  return <EmptyState icon={{ ios: 'banknote', android: 'payments' }} title={t('mobile.fees.off.title')} body={t('mobile.fees.off.body')} />;
}
