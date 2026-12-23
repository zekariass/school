import { router } from 'expo-router';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { listState } from '@/lib/fees/model';
import { useInvoices, useReceipts } from '@/lib/fees/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, EmptyState } from '../ui';

import { FeesNeedConnection, FeesOff } from './fee-ui';
import { InvoiceCard } from './invoice-card';
import { ReceiptCard } from './receipt-card';

/** The invoices of the caller's children (all, or one child), newest first, a page at a time. Nothing is filtered on the phone. */
export function InvoiceList({ studentId }: { studentId: string | null }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { query, invoices } = useInvoices(studentId);
  const state = listState({ isPending: query.isPending, isError: query.isError, error: query.error, fetchStatus: query.fetchStatus, hasItems: invoices.length > 0 });

  if (state === 'loading') return <ActivityIndicator />;
  if (state === 'offline') return <FeesNeedConnection onRetry={() => void query.refetch()} />;
  if (state === 'off') return <FeesOff />;
  if (state === 'error') {
    return <ProblemBanner error={query.error} fallbackTitle={t('status.errorTitle')} fallbackBody={t('family.fees.loadFailed')} onRetry={() => void query.refetch()} />;
  }
  if (state === 'empty') return <EmptyState icon={{ ios: 'doc.text', android: 'receipt_long' }} title={t('family.fees.invoices')} body={t('family.fees.empty')} />;
  return (
    <View style={{ gap: spacing[3] }}>
      {invoices.map((invoice) => (
        <InvoiceCard key={invoice.id} invoice={invoice} onPress={() => router.push({ pathname: '/fees/invoice/[invoiceId]', params: { invoiceId: invoice.id } })} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.fees.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
      {query.isError && !query.isFetchingNextPage ? <Button variant="ghost" label={t('common.retry')} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

/** The receipts of the caller's children (all, or one child), newest first, a page at a time. */
export function ReceiptList({ studentId }: { studentId: string | null }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { query, receipts } = useReceipts(studentId);
  const state = listState({ isPending: query.isPending, isError: query.isError, error: query.error, fetchStatus: query.fetchStatus, hasItems: receipts.length > 0 });

  if (state === 'loading') return <ActivityIndicator />;
  if (state === 'offline') return <FeesNeedConnection onRetry={() => void query.refetch()} />;
  if (state === 'off') return <FeesOff />;
  if (state === 'error') {
    return <ProblemBanner error={query.error} fallbackTitle={t('status.errorTitle')} fallbackBody={t('family.fees.receiptList.loadFailed')} onRetry={() => void query.refetch()} />;
  }
  if (state === 'empty') return <EmptyState icon={{ ios: 'doc.text', android: 'receipt_long' }} title={t('family.fees.receiptList.title')} body={t('family.fees.receiptList.empty')} />;
  return (
    <View style={{ gap: spacing[3] }}>
      {receipts.map((receipt) => (
        <ReceiptCard key={receipt.id} receipt={receipt} onPress={() => router.push({ pathname: '/fees/receipt/[receiptId]', params: { receiptId: receipt.id } })} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.fees.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
      {query.isError && !query.isFetchingNextPage ? <Button variant="ghost" label={t('common.retry')} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}
