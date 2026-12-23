import { useQueryClient } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { useMemo, useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { BalanceCard } from '@/components/fees/balance-card';
import { ChildChips } from '@/components/fees/child-chips';
import { FeesNeedConnection, FeesOff } from '@/components/fees/fee-ui';
import { InvoiceList } from '@/components/fees/lists';
import { ProblemBanner } from '@/components/problem-banner';
import { EmptyState, ListGroup, ListRow, Screen, SectionLabel } from '@/components/ui';
import { childrenWithFeeAccess, isUuid, listState } from '@/lib/fees/model';
import { refreshFees, useBalances, useCredits } from '@/lib/fees/queries';
import { useMyChildren } from '@/lib/family/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * A guardian's fees: what each child still owes (the API's open amounts), then the invoices, newest first, for all children or
 * one. Receipts are one tap away. Paying is on the invoice. Nothing here is kept on the phone and nothing is computed: a child
 * whose link carries no fee access, or whose school has fees off, is simply not there.
 */
export default function Fees() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const params = useLocalSearchParams<{ studentId?: string }>();
  const queryClient = useQueryClient();
  const children = useMyChildren();
  const balances = useBalances();
  // The way to the credit appears only once the API answered that a child has one.
  const credits = useCredits(null);
  const [picked, setPicked] = useState<string | null | undefined>(undefined);
  const [refreshing, setRefreshing] = useState(false);

  const kids = useMemo(() => childrenWithFeeAccess(children.data?.children), [children.data?.children]);
  const fromRoute = isUuid(params.studentId) ? params.studentId : null;
  // One child: no choice to make. Several: what the person picked, else what the entry point named, else all.
  const selected = kids.length > 1 ? (picked === undefined ? fromRoute : picked) : null;
  const shownBalances = (balances.data ?? []).filter((balance) => !selected || balance.studentId === selected);
  const balanceState = listState({
    isPending: balances.isPending,
    isError: balances.isError,
    error: balances.error,
    fetchStatus: balances.fetchStatus,
    hasItems: shownBalances.length > 0,
  });

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([children.refetch(), refreshFees(queryClient)]);
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <ScreenBand title={t('family.fees.title')} subtitle={t('family.fees.subtitle')} />
      <ListGroup>
        <ListRow
          icon={{ ios: 'doc.text', android: 'receipt_long' }}
          title={t('family.fees.receipts')}
          onPress={() => router.push('/fees/receipts')}
        />
        {credits.data && credits.data.length > 0 ? (
          <ListRow
            icon={{ ios: 'banknote', android: 'savings' }}
            title={t('family.fees.credit.link')}
            onPress={() => (selected ? router.push({ pathname: '/fees/credits', params: { studentId: selected } }) : router.push('/fees/credits'))}
          />
        ) : null}
      </ListGroup>

      {children.isError ? (
        <ProblemBanner error={children.error} fallbackTitle={t('status.errorTitle')} fallbackBody={t('family.fees.loadFailed')} onRetry={() => void children.refetch()} />
      ) : (
        <ChildChips kids={kids.map((child) => ({ studentId: child.studentId, name: child.givenName || child.displayName }))} selected={selected} onSelect={setPicked} />
      )}

      <View style={{ gap: spacing[3] }}>
        <SectionLabel label={t('family.fees.open')} />
        {balanceState === 'loading' ? (
          <ActivityIndicator />
        ) : balanceState === 'offline' ? (
          <FeesNeedConnection onRetry={() => void balances.refetch()} />
        ) : balanceState === 'off' ? (
          <FeesOff />
        ) : balanceState === 'error' ? (
          <ProblemBanner error={balances.error} fallbackTitle={t('status.errorTitle')} fallbackBody={t('family.fees.loadFailed')} onRetry={() => void balances.refetch()} />
        ) : balanceState === 'empty' ? (
          <EmptyState icon={{ ios: 'checkmark.circle', android: 'check_circle' }} title={t('family.fees.open')} body={t('family.fees.nothingOpen')} />
        ) : (
          shownBalances.map((balance) => <BalanceCard key={`${balance.studentId}-${balance.schoolId}`} balance={balance} />)
        )}
      </View>

      <View style={{ gap: spacing[3] }}>
        <SectionLabel label={t('family.fees.invoices')} />
        <InvoiceList studentId={selected} />
      </View>
    </Screen>
  );
}
