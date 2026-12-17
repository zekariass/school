import { useQueryClient } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { FeesNeedConnection } from '@/components/fees/fee-ui';
import { ReceiptBody } from '@/components/fees/receipt-body';
import { ReceiptPdfButton } from '@/components/fees/receipt-pdf-button';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, EmptyState, Screen } from '@/components/ui';
import { isNothingHere, isUuid, needsConnection } from '@/lib/fees/model';
import { refreshFees, useReceipt } from '@/lib/fees/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * One receipt of a guardian's child, exactly as the API sent it. Opened from the list, from a notification or from the status of a
 * payment. A 404 is "nothing here" (the same answer for an unknown receipt and one this person may not read).
 */
export default function ReceiptScreen() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { receiptId } = useLocalSearchParams<{ receiptId: string }>();
  const id = isUuid(receiptId) ? receiptId : undefined;
  const queryClient = useQueryClient();
  const receipt = useReceipt(id);
  const [refreshing, setRefreshing] = useState(false);

  async function refresh() {
    setRefreshing(true);
    try {
      await refreshFees(queryClient);
    } finally {
      setRefreshing(false);
    }
  }

  const nothing = !id || (receipt.isError && isNothingHere(receipt.error));

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      {nothing ? (
        <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.fees.nothingHere.title')} body={t('mobile.fees.nothingHere.body')}>
          <Button label={t('family.fees.receiptList.backToReceipts')} onPress={() => router.replace('/fees/receipts')} />
        </EmptyState>
      ) : receipt.isPending ? (
        receipt.fetchStatus === 'paused' ? <FeesNeedConnection onRetry={() => void receipt.refetch()} /> : <ActivityIndicator />
      ) : receipt.isError ? (
        needsConnection(receipt.error) ? (
          <FeesNeedConnection onRetry={() => void receipt.refetch()} />
        ) : (
          <ProblemBanner error={receipt.error} fallbackTitle={t('status.errorTitle')} fallbackBody={t('family.fees.receiptList.receiptFailed')} onRetry={() => void receipt.refetch()} />
        )
      ) : receipt.data ? (
        <>
          <ScreenBand title={t('school.fees.receipt.title', { number: receipt.data.number })} subtitle={receipt.data.schoolName} icon={{ ios: 'doc.text', android: 'receipt_long' }} />
          <ReceiptBody receipt={receipt.data} />
          <ReceiptPdfButton receiptId={receipt.data.id} number={receipt.data.number} />
          <Button variant="ghost" label={t('family.fees.receiptList.backToReceipts')} onPress={() => router.replace('/fees/receipts')} />
        </>
      ) : null}
    </Screen>
  );
}
