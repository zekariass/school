import { useQueryClient } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { FeesNeedConnection, InvoiceStatusPill } from '@/components/fees/fee-ui';
import { InvoiceBody } from '@/components/fees/invoice-body';
import { PayCard } from '@/components/fees/pay-card';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, EmptyState, Screen, Text } from '@/components/ui';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { isNothingHere, isUuid, needsConnection } from '@/lib/fees/model';
import { refreshFees, useInvoice } from '@/lib/fees/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * One invoice of a guardian's child: lines, instalments and totals (the API's), and, when the API says this guardian can pay and the
 * invoice is open, the way to pay it. Opened from the list, from a notification or from a receipt. A 404 is "nothing here" (the
 * API answers the same for an unknown invoice and one this person may not read).
 */
export default function InvoiceScreen() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { invoiceId } = useLocalSearchParams<{ invoiceId: string }>();
  const id = isUuid(invoiceId) ? invoiceId : undefined;
  const queryClient = useQueryClient();
  const invoice = useInvoice(id);
  const formatDate = useFormatCivilDate();
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await refreshFees(queryClient);
    } finally {
      setRefreshing(false);
    }
  }

  const nothing = !id || (invoice.isError && isNothingHere(invoice.error));
  const data = invoice.data;

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      {nothing ? (
        <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.fees.nothingHere.title')} body={t('mobile.fees.nothingHere.body')}>
          <Button variant="secondary" label={t('family.fees.back')} onPress={() => router.replace('/fees')} />
        </EmptyState>
      ) : invoice.isPending ? (
        invoice.fetchStatus === 'paused' ? <FeesNeedConnection onRetry={() => void invoice.refetch()} /> : <ActivityIndicator />
      ) : invoice.isError ? (
        needsConnection(invoice.error) ? (
          <FeesNeedConnection onRetry={() => void invoice.refetch()} />
        ) : (
          <ProblemBanner error={invoice.error} fallbackTitle={t('status.errorTitle')} fallbackBody={t('family.fees.invoiceFailed')} onRetry={() => void invoice.refetch()} />
        )
      ) : data ? (
        <>
          <ScreenBand
            title={t('family.fees.invoiceTitle', { number: data.number })}
            subtitle={`${data.studentName} · ${data.schoolName}`}
          />
          <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: spacing[3] }}>
            <InvoiceStatusPill status={data.status} />
            <Text variant="caption">
              {t('family.fees.issued', { date: formatDate(data.issueDate) })} · {t('family.fees.due', { date: formatDate(data.dueDate) })}
            </Text>
          </View>
          <PayCard invoice={data} />
          <InvoiceBody invoice={data} />
          <Button variant="secondary" label={t('family.fees.receipts')} onPress={() => router.push('/fees/receipts')} />
        </>
      ) : null}
    </Screen>
  );
}
